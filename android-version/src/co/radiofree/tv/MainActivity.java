package co.radiofree.tv;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

/**
 * Radio Free para Android (celular y TV). Muestra la app web publicada y le
 * da un reproductor nativo (RadioService), el mismo que usa Android Auto.
 * Al cambiar emisoras en GitHub, la app se actualiza sola.
 */
public class MainActivity extends Activity {

    static final String HOST = "armandomariaga97.github.io";
    static final String SITE = "https://" + HOST + "/radio_free/";

    private WebView web;
    private boolean tv;
    private MediaBrowser browser;
    private MediaController controller;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiModeManager ui = (UiModeManager) getSystemService(UI_MODE_SERVICE);
        tv = ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;

        getWindow().setStatusBarColor(Color.parseColor("#14110f"));
        getWindow().setNavigationBarColor(Color.parseColor("#14110f"));

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#14110f"));
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(s.getUserAgentString() + (tv ? " RadioFreeTV" : " RadioFreeApp"));

        web.addJavascriptInterface(new Bridge(), "RadioFreeNative");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                return !HOST.equals(u.getHost()) && !"about".equals(u.getScheme());
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) showOffline();
            }
        });

        setContentView(web);
        web.requestFocus();
        web.loadUrl(appUrl());

        // Android 13+: permiso para mostrar la notificación con los controles.
        if (Build.VERSION.SDK_INT >= 33 && !tv
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" }, 1);
        }

        browser = new MediaBrowser(this, new ComponentName(this, RadioService.class), connection, null);
        browser.connect();
    }

    private String appUrl() { return SITE + (tv ? "?tv=1" : ""); }

    // ---------- Puente JavaScript → app ----------

    final class Bridge {
        // Por la sesión multimedia (funciona aunque la app esté en segundo plano);
        // si aún no está conectada, se arranca el servicio directamente.
        @JavascriptInterface public void play(String mount) {
            runOnUiThread(() -> {
                if (controller != null) controller.getTransportControls().playFromMediaId(mount, null);
                else send(new Intent(RadioService.ACTION_PLAY).putExtra("mount", mount));
            });
        }
        @JavascriptInterface public void stop() {
            runOnUiThread(() -> {
                if (controller != null) controller.getTransportControls().stop();
                else send(new Intent(RadioService.ACTION_STOP));
            });
        }

        @JavascriptInterface public void setFavorites(String json) {
            getSharedPreferences(RadioService.PREFS, MODE_PRIVATE).edit().putString(RadioService.KEY_FAVS, json).apply();
        }

        @JavascriptInterface public String getState() {
            String st = RadioService.lastStateJson;
            if (st != null) return st;
            try {
                JSONObject o = new JSONObject();
                o.put("state", "stopped");
                o.put("mount", getSharedPreferences(RadioService.PREFS, MODE_PRIVATE).getString(RadioService.KEY_LAST, null));
                return o.toString();
            } catch (Exception e) { return "{}"; }
        }

        private void send(Intent i) {
            i.setClass(MainActivity.this, RadioService.class);
            try { startService(i); } catch (Exception ignored) { } // solo se usa con la app visible
        }
    }

    // ---------- Estado del reproductor → JavaScript ----------

    private final MediaBrowser.ConnectionCallback connection = new MediaBrowser.ConnectionCallback() {
        @Override public void onConnected() {
            controller = new MediaController(MainActivity.this, browser.getSessionToken());
            controller.registerCallback(controllerCallback);
            setMediaController(controller); // teclas de volumen y multimedia
        }
    };

    private final MediaController.Callback controllerCallback = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState state) { pushState(); }
        @Override public void onMetadataChanged(MediaMetadata metadata) { pushState(); }
    };

    private void pushState() {
        if (controller == null || controller.getPlaybackState() == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("state", RadioService.stateName(controller.getPlaybackState().getState()));
            MediaMetadata md = controller.getMetadata();
            o.put("mount", md != null ? md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID) : JSONObject.NULL);
            web.evaluateJavascript("window.rfNativeState && window.rfNativeState(" + o + ")", null);
        } catch (Exception ignored) { }
    }

    // ---------- Sin conexión ----------

    private void showOffline() {
        String html = "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width'>"
            + "<style>body{margin:0;height:100vh;display:grid;place-items:center;background:#14110f;color:#f5efe9;"
            + "font-family:sans-serif;text-align:center}h1{font-size:28px;margin:0 0 8px}p{color:#a89f97;margin:0 0 24px}"
            + "button{font-size:20px;padding:12px 28px;border-radius:999px;border:0;background:#f5efe9;color:#14110f}"
            + "button:focus{outline:3px solid #e4002b;outline-offset:3px}</style></head><body><div>"
            + "<h1>Sin conexión</h1><p>Revisa el internet.</p>"
            + "<button id='r' autofocus onclick=\"location.href='" + appUrl() + "'\">Reintentar</button>"
            + "</div><script>document.getElementById('r').focus()</script></body></html>";
        web.loadDataWithBaseURL("about:blank", html, "text/html", "utf-8", null);
    }

    // ---------- Control remoto (TV) ----------

    private void sendKey(String key) {
        web.evaluateJavascript(
            "document.dispatchEvent(new KeyboardEvent('keydown',{key:'" + key + "',bubbles:true,cancelable:true}))", null);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
                web.evaluateJavascript("window.rfToggle && window.rfToggle()", null);
                return true;
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                sendKey("MediaTrackNext");
                return true;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                sendKey("MediaTrackPrevious");
                return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onBackPressed() {
        // En el celular, "atrás" deja la radio sonando y vuelve al inicio.
        if (!tv) { moveTaskToBack(true); return; }
        // En la TV, salir de la app apaga la radio.
        if (controller != null) controller.getTransportControls().stop();
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (controller != null) controller.unregisterCallback(controllerCallback);
        if (browser != null) browser.disconnect();
        if (web != null) { web.loadUrl("about:blank"); web.destroy(); }
        super.onDestroy();
    }
}
