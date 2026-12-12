package tr.fatihsay.alex;

// Alex — Hazırlayan: Fatih Say
import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.util.ArrayList;
import java.util.Locale;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int MIC_REQ = 51;
    private WebView web;
    private SpeechRecognizer sr;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean wantListen = false;
    private boolean recognizing = false;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#04050f"));
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMediaPlaybackRequiresUserGesture(false);

        web.addJavascriptInterface(new Bridge(), "AlexNative");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
                return true;
            }
        });

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(new Locale("tr", "TR"));
                tts.setPitch(0.85f);
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {}
                    @Override public void onDone(String id) { js("window.__alex&&window.__alex.ttsDone()"); }
                    @Override public void onError(String id) { js("window.__alex&&window.__alex.ttsDone()"); }
                    @Override public void onStop(String id, boolean interrupted) { js("window.__alex&&window.__alex.ttsDone()"); }
                });
                ttsReady = true;
            }
        });

        if (state != null) web.restoreState(state);
        else web.loadUrl("file:///android_asset/index.html");
    }

    private void js(final String code) {
        runOnUiThread(() -> web.evaluateJavascript(code, null));
    }

    private void beginListen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            wantListen = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_REQ);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            js("window.__alex&&window.__alex.end(9)");
            return;
        }
        if (recognizing) return;
        recognizing = true;
        if (tts != null) tts.stop();
        if (sr == null) {
            sr = SpeechRecognizer.createSpeechRecognizer(this);
            sr.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle p) {}
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float v) {}
                @Override public void onBufferReceived(byte[] b) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onEvent(int t, Bundle b) {}
                @Override public void onError(int code) { recognizing = false; js("window.__alex&&window.__alex.end(" + code + ")"); }
                @Override public void onResults(Bundle r) {
                    recognizing = false;
                    ArrayList<String> l = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String t = (l != null && !l.isEmpty()) ? l.get(0) : "";
                    js("window.__alex&&window.__alex.result(" + JSONObject.quote(t) + ")");
                }
                @Override public void onPartialResults(Bundle r) {
                    ArrayList<String> l = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (l != null && !l.isEmpty())
                        js("window.__alex&&window.__alex.partial(" + JSONObject.quote(l.get(0)) + ")");
                }
            });
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        sr.startListening(i);
    }

    private void doSpeak(String text, double rate) {
        if (!ttsReady || tts == null) { js("window.__alex&&window.__alex.ttsDone()"); return; }
        tts.setSpeechRate((float) rate);
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "alex");
    }

    private class Bridge {
        @JavascriptInterface public void startListen() { runOnUiThread(() -> beginListen()); }
        @JavascriptInterface public void stopListen() { runOnUiThread(() -> { recognizing = false; if (sr != null) sr.cancel(); }); }
        @JavascriptInterface public void speak(String text, double rate) { runOnUiThread(() -> doSpeak(text, rate)); }
        @JavascriptInterface public void quit() { runOnUiThread(() -> finishAndRemoveTask()); }
        @JavascriptInterface public void stopSpeak() { runOnUiThread(() -> { if (tts != null) tts.stop(); }); }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req != MIC_REQ) return;
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED && wantListen) {
            wantListen = false;
            beginListen();
        } else {
            wantListen = false;
            js("window.__alex&&window.__alex.end(9)");
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        recognizing = false;
        if (sr != null) sr.cancel();
        if (tts != null) tts.stop();
        js("window.__alex&&window.__alex.pause&&window.__alex.pause()");
    }

    @Override
    protected void onResume() {
        super.onResume();
        js("window.__alex&&window.__alex.resume&&window.__alex.resume()");
    }

    @Override
    protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

    @Override
    protected void onDestroy() {
        if (sr != null) sr.destroy();
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() { moveTaskToBack(true); }
}
