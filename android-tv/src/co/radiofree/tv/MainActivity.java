package co.radiofree.tv;

import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * Envoltura de Radio Free para Android TV: abre la app web publicada en
 * modo TV (?tv=1) dentro de un WebView a pantalla completa.
 * Al cambiar emisoras en GitHub, la TV se actualiza sola (no hay que
 * reinstalar el APK).
 */
public class MainActivity extends Activity {

    static final String HOST = "armandomariaga97.github.io";
    static final String APP_URL = "https://" + HOST + "/radio_free/?tv=1";

    private WebView web;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#14110f"));
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // favoritas y última emisora
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(s.getUserAgentString() + " RadioFreeTV");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // Solo se navega dentro de la propia app.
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

        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else web.loadUrl(APP_URL);
    }

    private void showOffline() {
        String html = "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width'>"
            + "<style>body{margin:0;height:100vh;display:grid;place-items:center;background:#14110f;color:#f5efe9;"
            + "font-family:sans-serif;text-align:center}h1{font-size:28px;margin:0 0 8px}p{color:#a89f97;margin:0 0 24px}"
            + "button{font-size:20px;padding:12px 28px;border-radius:999px;border:0;background:#f5efe9;color:#14110f}"
            + "button:focus{outline:3px solid #e4002b;outline-offset:3px}</style></head><body><div>"
            + "<h1>Sin conexión</h1><p>Revisa el internet de la TV.</p>"
            + "<button id='r' autofocus onclick=\"location.href='" + APP_URL + "'\">Reintentar</button>"
            + "</div><script>document.getElementById('r').focus()</script></body></html>";
        web.loadDataWithBaseURL("about:blank", html, "text/html", "utf-8", null);
    }

    /** Envía una tecla a la página como evento keydown. */
    private void sendKey(String key) {
        web.evaluateJavascript(
            "document.dispatchEvent(new KeyboardEvent('keydown',{key:'" + key + "',bubbles:true,cancelable:true}))",
            null);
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
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.loadUrl("about:blank");
            web.destroy();
        }
        super.onDestroy();
    }
}
