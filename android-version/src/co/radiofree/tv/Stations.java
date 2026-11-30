package co.radiofree.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lista de emisoras. Se lee de stations.json publicado en GitHub Pages (la
 * misma lista que usa la web), con una copia en caché y otra dentro del APK
 * para cuando no hay internet.
 */
final class Stations {

    static final String URL_JSON = MainActivity.SITE + "stations.json";

    static final class Brand {
        final String key, name;
        final int color;
        Brand(String key, String name, int color) { this.key = key; this.name = name; this.color = color; }
    }

    static final class Station {
        final Brand brand;
        final String city, freq, mount;
        Station(Brand brand, String city, String freq, String mount) {
            this.brand = brand; this.city = city; this.freq = freq; this.mount = mount;
        }
        String title() { return brand.name + " " + city; }
        String subtitle() { return freq.isEmpty() ? "En vivo" : freq + " FM · En vivo"; }
        String badgeText() {
            if (!freq.isEmpty()) return freq;
            StringBuilder sb = new StringBuilder();
            for (String w : brand.name.split("\\s+")) if (!w.isEmpty() && sb.length() < 2) sb.append(Character.toUpperCase(w.charAt(0)));
            return sb.toString();
        }
    }

    private static Stations instance;

    final Map<String, Brand> brands = new LinkedHashMap<>();
    final List<Station> list = new ArrayList<>();
    String streamBase = "https://playerservices.streamtheworld.com/api/livestream-redirect/";

    static synchronized Stations get(Context ctx) {
        if (instance == null) {
            instance = new Stations();
            String json = readCache(ctx);
            if (json == null || !instance.parse(json)) instance.parse(readAsset(ctx));
        }
        return instance;
    }

    /** Descarga la lista actual; si cambió, la guarda y avisa en el hilo principal. */
    static void refreshAsync(Context ctx, Runnable onChanged) {
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(URL_JSON).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setUseCaches(false);
                if (c.getResponseCode() != 200) return;
                String json = readAll(c.getInputStream());
                Stations fresh = new Stations();
                if (!fresh.parse(json) || fresh.list.isEmpty()) return;
                try (FileOutputStream out = new FileOutputStream(cacheFile(app))) {
                    out.write(json.getBytes("UTF-8"));
                }
                synchronized (Stations.class) { instance = fresh; }
                new Handler(Looper.getMainLooper()).post(onChanged);
            } catch (Exception ignored) {
                // Sin internet: se sigue usando la copia guardada.
            }
        }, "stations-refresh").start();
    }

    private boolean parse(String json) {
        if (json == null) return false;
        try {
            JSONObject root = new JSONObject(json);
            streamBase = root.optString("streamBase", streamBase);
            JSONObject b = root.getJSONObject("brands");
            JSONArray keys = b.names();
            // Conserva el orden del archivo (JSONObject no lo garantiza): se
            // toma el orden en que aparecen las marcas en la lista de emisoras.
            JSONArray st = root.getJSONArray("stations");
            for (int i = 0; i < st.length(); i++) {
                String key = st.getJSONObject(i).getString("brand");
                if (!brands.containsKey(key) && b.has(key)) {
                    JSONObject o = b.getJSONObject(key);
                    brands.put(key, new Brand(key, o.getString("name"), Color.parseColor(o.optString("color", "#e4002b"))));
                }
            }
            for (int i = 0; keys != null && i < keys.length(); i++) {
                String key = keys.getString(i);
                if (!brands.containsKey(key)) {
                    JSONObject o = b.getJSONObject(key);
                    brands.put(key, new Brand(key, o.getString("name"), Color.parseColor(o.optString("color", "#e4002b"))));
                }
            }
            for (int i = 0; i < st.length(); i++) {
                JSONObject o = st.getJSONObject(i);
                Brand br = brands.get(o.getString("brand"));
                if (br == null) continue;
                list.add(new Station(br, o.getString("city"), o.optString("freq", ""), o.getString("mount")));
            }
            return !list.isEmpty();
        } catch (Exception e) {
            brands.clear();
            list.clear();
            return false;
        }
    }

    Station byMount(String mount) {
        if (mount == null) return null;
        for (Station s : list) if (s.mount.equals(mount)) return s;
        return null;
    }

    /** URLs a probar en orden: AAC y, si falla, MP3. */
    String[] streamUrls(Station s) {
        String mp3 = s.mount.endsWith("AAC") ? s.mount.substring(0, s.mount.length() - 3) : s.mount;
        return new String[] { streamBase + s.mount + ".aac", streamBase + mp3 + ".mp3" };
    }

    /** Busca la emisora que mejor coincide con lo dicho (búsqueda por voz). */
    Station search(String query) {
        if (query == null || query.trim().isEmpty()) return null;
        String[] words = norm(query).split("\\s+");
        Station best = null;
        int bestScore = 0;
        for (Station s : list) {
            String hay = norm(s.brand.name + " " + s.city + " " + s.freq);
            int score = 0;
            for (String w : words) if (w.length() > 1 && hay.contains(w)) score += w.length();
            if (score > bestScore) { bestScore = score; best = s; }
        }
        return best;
    }

    static String norm(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase();
    }

    // ---------- Imagen de cada emisora (cuadro de color con la frecuencia) ----------
    private static final Map<String, Bitmap> badges = new HashMap<>();

    static Bitmap badge(Station s, int size) {
        String k = s.mount + "@" + size;
        Bitmap cached = badges.get(k);
        if (cached != null) return cached;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(s.brand.color);
        float r = size * 0.18f;
        c.drawRoundRect(new RectF(0, 0, size, size), r, r, p);
        p.setColor(Color.WHITE);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        String text = s.badgeText();
        p.setTextSize(size * (text.length() > 3 ? 0.30f : 0.38f));
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(text, size / 2f, size / 2f - (fm.ascent + fm.descent) / 2f, p);
        badges.put(k, bmp);
        return bmp;
    }

    // ---------- Archivos ----------
    private static File cacheFile(Context ctx) { return new File(ctx.getFilesDir(), "stations.json"); }

    private static String readCache(Context ctx) {
        try (InputStream in = new java.io.FileInputStream(cacheFile(ctx))) { return readAll(in); }
        catch (Exception e) { return null; }
    }

    private static String readAsset(Context ctx) {
        try (InputStream in = ctx.getAssets().open("stations.json")) { return readAll(in); }
        catch (Exception e) { return null; }
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toString("UTF-8");
    }
}
