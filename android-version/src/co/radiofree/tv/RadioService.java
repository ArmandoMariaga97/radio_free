package co.radiofree.tv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.browse.MediaBrowser.MediaItem;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.service.media.MediaBrowserService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reproductor de radio nativo. Lo usan la app (celular y TV), la notificación,
 * los audífonos y Android Auto, que arma su menú a partir de onLoadChildren().
 */
public class RadioService extends MediaBrowserService {

    static final String PREFS = "radiofree";
    static final String KEY_FAVS = "favs";
    static final String KEY_LAST = "last";

    static final String ACTION_PLAY = "co.radiofree.PLAY";       // extra "mount"
    static final String ACTION_TOGGLE = "co.radiofree.TOGGLE";
    static final String ACTION_STOP = "co.radiofree.STOP";
    static final String ACTION_NEXT = "co.radiofree.NEXT";
    static final String ACTION_PREV = "co.radiofree.PREV";
    static final String ACTION_DISMISS = "co.radiofree.DISMISS"; // se deslizó la notificación

    // Menú de Android Auto
    private static final String ROOT = "root";
    private static final String RECENT = "recent";   // "reanudar" en los controles de Android
    private static final String NODE_FAVS = "favs";
    private static final String NODE_CITIES = "cities";
    private static final String NODE_BRANDS = "brands";
    private static final String CITY = "city:";
    private static final String BRAND = "brand:";

    private static final String CHANNEL = "playback";
    private static final int NOTIF_ID = 1;

    /** Último estado, para que la web lo lea al abrir (JSON). */
    static volatile String lastStateJson = null;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaSession session;
    private MediaPlayer player;          // respaldo (MP3)
    private AacStreamPlayer aac;         // principal (AAC/AAC+)
    private AudioManager audio;
    private AudioFocusRequest focusRequest;
    private WifiManager.WifiLock wifiLock;
    private SharedPreferences prefs;

    private Stations.Station current;
    private boolean wantPlaying;
    private boolean resumeOnFocusGain;
    private boolean noisyRegistered;
    private boolean foreground;
    private boolean notified;   // hay notificación visible
    private int urlIndex;
    private int retries;
    private int state = PlaybackState.STATE_NONE;

    // ---------- Ciclo de vida ----------

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        prefs.registerOnSharedPreferenceChangeListener(prefsListener);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wm != null) {
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "radiofree");
            wifiLock.setReferenceCounted(false);
        }

        session = new MediaSession(this, "RadioFree");
        session.setCallback(sessionCallback);
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setSessionActivity(PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        setSessionToken(session.getSessionToken());

        Stations st = Stations.get(this);
        current = st.byMount(prefs.getString(KEY_LAST, null));
        if (current == null && !st.list.isEmpty()) current = st.list.get(0);
        updateMetadata();
        setState(PlaybackState.STATE_STOPPED, null);

        Stations.refreshAsync(this, () -> {
            if (current != null) {
                Stations.Station fresh = Stations.get(this).byMount(current.mount);
                if (fresh != null) current = fresh;
            }
            notifyChildrenChanged(ROOT);
            notifyChildrenChanged(NODE_FAVS);
            notifyChildrenChanged(NODE_CITIES);
            notifyChildrenChanged(NODE_BRANDS);
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_PLAY.equals(action)) {
            Stations.Station s = Stations.get(this).byMount(intent.getStringExtra("mount"));
            if (s != null) play(s);
        } else if (ACTION_TOGGLE.equals(action)) {
            if (wantPlaying) stop(); else if (current != null) play(current);
        } else if (ACTION_STOP.equals(action)) {
            stop();
        } else if (ACTION_DISMISS.equals(action)) {
            notified = false;
            stop();
        } else if (ACTION_NEXT.equals(action)) {
            skip(1);
        } else if (ACTION_PREV.equals(action)) {
            skip(-1);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (!wantPlaying) stopSelf();
    }

    @Override
    public void onDestroy() {
        notified = false;
        stop();
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancel(NOTIF_ID);
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener);
        session.release();
        super.onDestroy();
    }

    // ---------- Menú (Android Auto) ----------

    @Override
    public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        if (rootHints != null && rootHints.getBoolean(BrowserRoot.EXTRA_RECENT)) {
            Bundle e = new Bundle();
            e.putBoolean(BrowserRoot.EXTRA_RECENT, true);
            return new BrowserRoot(RECENT, e);
        }
        Bundle extras = new Bundle();
        extras.putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true);
        extras.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1); // lista
        extras.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1);  // lista
        return new BrowserRoot(ROOT, extras);
    }

    @Override
    public void onLoadChildren(String parentId, Result<List<MediaItem>> result) {
        Stations st = Stations.get(this);
        List<MediaItem> items = new ArrayList<>();
        if (RECENT.equals(parentId)) {
            if (current != null) items.add(playable(current, current.title(), current.subtitle()));
        } else if (ROOT.equals(parentId)) {
            items.add(folder(NODE_FAVS, "Favoritas", "Las que marcaste con ★"));
            items.add(folder(NODE_CITIES, "Ciudades", "Elige una ciudad"));
            items.add(folder(NODE_BRANDS, "Emisoras", "Por nombre de emisora"));
        } else if (NODE_FAVS.equals(parentId)) {
            Set<String> favs = favorites();
            for (Stations.Station s : st.list) if (favs.contains(s.mount)) items.add(playable(s, s.title(), s.subtitle()));
        } else if (NODE_CITIES.equals(parentId)) {
            TreeMap<String, Integer> cities = new TreeMap<>(Collator.getInstance(new Locale("es", "CO")));
            for (Stations.Station s : st.list) cities.merge(s.city, 1, Integer::sum);
            for (String c : cities.keySet()) {
                int n = cities.get(c);
                items.add(folder(CITY + c, c, n == 1 ? "1 emisora" : n + " emisoras"));
            }
        } else if (parentId.startsWith(CITY)) {
            String city = parentId.substring(CITY.length());
            for (Stations.Station s : st.list) if (s.city.equals(city)) items.add(playable(s, s.brand.name, s.subtitle()));
        } else if (NODE_BRANDS.equals(parentId)) {
            for (Stations.Brand b : st.brands.values()) {
                int n = 0;
                for (Stations.Station s : st.list) if (s.brand == b) n++;
                items.add(folder(BRAND + b.key, b.name, n == 1 ? "1 ciudad" : n + " ciudades"));
            }
        } else if (parentId.startsWith(BRAND)) {
            String key = parentId.substring(BRAND.length());
            for (Stations.Station s : st.list) if (s.brand.key.equals(key)) items.add(playable(s, s.city, s.subtitle()));
        }
        result.sendResult(items);
    }

    private MediaItem folder(String id, String title, String subtitle) {
        MediaDescription d = new MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(subtitle).build();
        return new MediaItem(d, MediaItem.FLAG_BROWSABLE);
    }

    private MediaItem playable(Stations.Station s, String title, String subtitle) {
        MediaDescription d = new MediaDescription.Builder()
                .setMediaId(s.mount).setTitle(title).setSubtitle(subtitle)
                .setIconBitmap(Stations.badge(s, 128)).build();
        return new MediaItem(d, MediaItem.FLAG_PLAYABLE);
    }

    private Set<String> favorites() {
        Set<String> out = new HashSet<>();
        try {
            JSONArray a = new JSONArray(prefs.getString(KEY_FAVS, "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) { }
        return out;
    }

    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener = (p, key) -> {
        if (KEY_FAVS.equals(key)) notifyChildrenChanged(NODE_FAVS);
    };

    // ---------- Controles (carro, notificación, audífonos, app) ----------

    private final MediaSession.Callback sessionCallback = new MediaSession.Callback() {
        @Override public void onPlay() { Stations.Station s = current; if (s != null) play(s); }
        @Override public void onPause() { stop(); }
        @Override public void onStop() { stop(); }
        @Override public void onSkipToNext() { skip(1); }
        @Override public void onSkipToPrevious() { skip(-1); }

        @Override public void onPlayFromMediaId(String mediaId, Bundle extras) {
            Stations.Station s = Stations.get(RadioService.this).byMount(mediaId);
            if (s != null) play(s);
        }

        // "Ok Google, pon Radio Tiempo Cali en Radio Free"
        @Override public void onPlayFromSearch(String query, Bundle extras) {
            Stations.Station s = Stations.get(RadioService.this).search(query);
            if (s == null) s = current;
            if (s != null) play(s);
        }
    };

    /** Siguiente/anterior: entre favoritas si la actual es favorita; si no, en la misma ciudad... o en toda la lista. */
    private void skip(int step) {
        List<Stations.Station> all = Stations.get(this).list;
        if (all.isEmpty()) return;
        List<Stations.Station> pool = new ArrayList<>();
        Set<String> favs = favorites();
        if (current != null && favs.contains(current.mount)) {
            for (Stations.Station s : all) if (favs.contains(s.mount)) pool.add(s);
        }
        if (pool.size() < 2) pool = all;
        int i = 0;
        for (int k = 0; k < pool.size(); k++) if (current != null && pool.get(k).mount.equals(current.mount)) i = k;
        play(pool.get((i + step + pool.size()) % pool.size()));
    }

    // ---------- Reproducción ----------

    private void play(Stations.Station s) {
        handler.removeCallbacks(retryRunnable);
        if (current == null || !current.mount.equals(s.mount)) retries = 0;
        current = s;
        prefs.edit().putString(KEY_LAST, s.mount).apply();
        if (!requestFocus()) { setState(PlaybackState.STATE_STOPPED, null); return; }
        wantPlaying = true;
        resumeOnFocusGain = false;
        urlIndex = 0;
        session.setActive(true);
        updateMetadata();
        registerNoisy();
        if (wifiLock != null) wifiLock.acquire();
        startStream();
    }

    private void startStream() {
        releasePlayer();
        setState(PlaybackState.STATE_BUFFERING, null);
        goForeground();
        String url = Stations.get(this).streamUrls(current)[urlIndex];
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        if (urlIndex == 0) {
            final AacStreamPlayer[] self = new AacStreamPlayer[1];
            self[0] = new AacStreamPlayer(url, attrs, new AacStreamPlayer.Listener() {
                @Override public void onPlaying() {
                    handler.post(() -> { if (aac == self[0] && wantPlaying) { retries = 0; setState(PlaybackState.STATE_PLAYING, null); } });
                }
                @Override public void onBuffering() {
                    handler.post(() -> { if (aac == self[0] && wantPlaying) setState(PlaybackState.STATE_BUFFERING, null); });
                }
                @Override public void onError(Exception e) {
                    handler.post(() -> { if (aac == self[0]) recover(); });
                }
            });
            aac = self[0];
            aac.start();
            return;
        }
        MediaPlayer mp = new MediaPlayer();
        player = mp;
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            mp.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            mp.setOnPreparedListener(p -> {
                if (p != player || !wantPlaying) return;
                p.start();
                retries = 0;
                setState(PlaybackState.STATE_PLAYING, null);
            });
            mp.setOnInfoListener((p, what, extra) -> {
                if (p != player) return false;
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) setState(PlaybackState.STATE_BUFFERING, null);
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) setState(PlaybackState.STATE_PLAYING, null);
                return false;
            });
            mp.setOnErrorListener((p, what, extra) -> { if (p == player) recover(); return true; });
            mp.setOnCompletionListener(p -> { if (p == player) recover(); });
            mp.setDataSource(url);
            mp.prepareAsync();
        } catch (Exception e) {
            recover();
        }
    }

    private final Runnable retryRunnable = this::startStream;

    /** Prueba MP3 si falla AAC; luego reintenta con espera creciente. */
    private void recover() {
        if (!wantPlaying || current == null) return;
        releasePlayer();
        if (urlIndex < 1) { urlIndex++; startStream(); return; }
        if (retries < 5) {
            retries++;
            urlIndex = 0;
            setState(PlaybackState.STATE_BUFFERING, null);
            handler.postDelayed(retryRunnable, Math.min(2000L * retries, 10000L));
            return;
        }
        wantPlaying = false;
        abandonFocus();
        setState(PlaybackState.STATE_ERROR, "No se pudo conectar con la emisora");
        leaveForeground(true);
    }

    private void stop() {
        wantPlaying = false;
        handler.removeCallbacks(retryRunnable);
        releasePlayer();
        abandonFocus();
        unregisterNoisy();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        setState(PlaybackState.STATE_STOPPED, null);
        leaveForeground(true);
    }

    private void releasePlayer() {
        if (aac != null) {
            AacStreamPlayer a = aac;
            aac = null;
            a.stop();
        }
        if (player != null) {
            MediaPlayer p = player;
            player = null;
            try { p.reset(); } catch (Exception ignored) { }
            p.release();
        }
    }

    // ---------- Foco de audio (navegación del GPS, llamadas, otras apps) ----------

    private final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS:
                stop();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT: // llamada, asistente
                if (wantPlaying) { stop(); resumeOnFocusGain = true; }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK: // indicación del GPS
                if (player != null) player.setVolume(0.25f, 0.25f);
                if (aac != null) aac.setVolume(0.25f);
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                if (player != null) player.setVolume(1f, 1f);
                if (aac != null) aac.setVolume(1f);
                if (resumeOnFocusGain && current != null) { resumeOnFocusGain = false; play(current); }
                break;
        }
    };

    private boolean requestFocus() {
        int r;
        if (Build.VERSION.SDK_INT >= 26) {
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                        .setOnAudioFocusChangeListener(focusListener, handler)
                        .setWillPauseWhenDucked(false)
                        .build();
            }
            r = audio.requestAudioFocus(focusRequest);
        } else {
            r = audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        return r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonFocus() {
        if (Build.VERSION.SDK_INT >= 26) { if (focusRequest != null) audio.abandonAudioFocusRequest(focusRequest); }
        else audio.abandonAudioFocus(focusListener);
    }

    // Se desconectan los audífonos / Bluetooth → pausa
    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { stop(); }
    };

    private void registerNoisy() {
        if (noisyRegistered) return;
        registerReceiver(noisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        noisyRegistered = true;
    }

    private void unregisterNoisy() {
        if (!noisyRegistered) return;
        try { unregisterReceiver(noisyReceiver); } catch (Exception ignored) { }
        noisyRegistered = false;
    }

    // ---------- Estado, metadatos y notificación ----------

    private void setState(int st, String error) {
        state = st;
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID
                | PlaybackState.ACTION_PLAY_FROM_SEARCH;
        PlaybackState.Builder b = new PlaybackState.Builder()
                .setActions(actions)
                .setState(st, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f);
        if (error != null) b.setErrorMessage(error);
        session.setPlaybackState(b.build());

        try {
            JSONObject o = new JSONObject();
            o.put("state", stateName(st));
            o.put("mount", current != null ? current.mount : JSONObject.NULL);
            lastStateJson = o.toString();
        } catch (Exception ignored) { }

        if (notified) updateNotification();
    }

    static String stateName(int st) {
        switch (st) {
            case PlaybackState.STATE_PLAYING: return "playing";
            case PlaybackState.STATE_BUFFERING:
            case PlaybackState.STATE_CONNECTING: return "loading";
            case PlaybackState.STATE_ERROR: return "error";
            default: return "stopped";
        }
    }

    private void updateMetadata() {
        if (current == null) return;
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, current.mount)
                .putString(MediaMetadata.METADATA_KEY_TITLE, current.title())
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, current.title())
                .putString(MediaMetadata.METADATA_KEY_ARTIST, current.subtitle())
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, current.subtitle())
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "Radio Free")
                .putBitmap(MediaMetadata.METADATA_KEY_ART, Stations.badge(current, 320))
                .putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, Stations.badge(current, 128))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, -1)
                .build());
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            if (nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "Reproducción", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        boolean playing = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING;
        String text = state == PlaybackState.STATE_BUFFERING ? "Conectando…"
                : state == PlaybackState.STATE_ERROR ? "No se pudo conectar"
                : playing ? current.subtitle() : "En pausa";
        b.setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(current != null ? current.title() : "Radio Free")
                .setContentText(text)
                .setLargeIcon(current != null ? Stations.badge(current, 256) : null)
                .setContentIntent(session.getController().getSessionActivity())
                .setDeleteIntent(service(ACTION_DISMISS, 4))
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(playing)
                .setShowWhen(false)
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_previous, "Anterior", service(ACTION_PREV, 1)).build())
                .addAction(playing
                        ? new Notification.Action.Builder(android.R.drawable.ic_media_pause, "Pausar", service(ACTION_TOGGLE, 2)).build()
                        : new Notification.Action.Builder(android.R.drawable.ic_media_play, "Reproducir", service(ACTION_TOGGLE, 2)).build())
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_next, "Siguiente", service(ACTION_NEXT, 3)).build())
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        return b.build();
    }

    private PendingIntent service(String action, int code) {
        Intent i = new Intent(this, RadioService.class).setAction(action);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void goForeground() {
        if (current == null) return;
        Notification n = buildNotification();
        try {
            if (!foreground) {
                // Mantiene el servicio vivo aunque se cierre la app (o se use solo desde el carro).
                Intent self = new Intent(this, RadioService.class);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(self); else startService(self);
            }
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(NOTIF_ID, n);
            foreground = true;
            notified = true;
        } catch (Exception e) {
            // Android 12+ puede negarlo si la app está en segundo plano; la radio sigue sonando.
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTIF_ID, n);
            notified = true;
        }
    }

    private void leaveForeground(boolean keepNotification) {
        if (foreground) {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(keepNotification ? STOP_FOREGROUND_DETACH : STOP_FOREGROUND_REMOVE);
            else stopForeground(!keepNotification);
            foreground = false;
        }
        if (keepNotification && notified) updateNotification();
        stopSelf(); // sigue vivo mientras la app o el carro estén conectados
    }

    private void updateNotification() {
        if (current == null || !notified) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (state == PlaybackState.STATE_NONE) return;
        // En pausa la notificación queda, pero se puede deslizar para quitarla.
        try { nm.notify(NOTIF_ID, buildNotification()); } catch (Exception ignored) { }
    }
}
