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
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.app.role.RoleManager;
import android.os.Build;
import android.content.Context;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.provider.AlarmClock;
import android.provider.ContactsContract;
import android.provider.Settings;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.Locale;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int MIC_REQ = 51, KAM_REQ = 53, SMS_REQ = 54, ROL_REQ = 55, KONUM_REQ = 56, FOTO_IZIN_REQ = 57, FOTO_REQ = 58;
    private static java.lang.ref.WeakReference<MainActivity> ben = new java.lang.ref.WeakReference<>(null);
    private PermissionRequest kameraIstegi;

    /** Arka plan servisleri gelen kutusu değişince ekrana haber verir. */
    static void haber() { MainActivity a = ben.get(); if (a != null) a.js("window.__alex&&window.__alex.kutu()"); }

    private boolean var(String izin) { return checkSelfPermission(izin) == PackageManager.PERMISSION_GRANTED; }
    /** Hafif sürümde mesaj ve arama servisleri yoktur. */
    private boolean mesajVar() {
        try { getPackageManager().getServiceInfo(new android.content.ComponentName(this, MesajDinleyici.class), 0); return true; } catch (PackageManager.NameNotFoundException e) { return false; }
    }
    private boolean dinleyiciAcik() {
        String l = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return l != null && l.contains(getPackageName() + "/");
    }
    private boolean cagriRolu() {
        if (Build.VERSION.SDK_INT < 29) return false;
        RoleManager r = getSystemService(RoleManager.class);
        return r != null && r.isRoleHeld(RoleManager.ROLE_CALL_SCREENING);
    }
    private WebView web;
    private SpeechRecognizer sr;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private YerelSes yerel;
    private boolean wantListen = false;
    private boolean recognizing = false;
    private String lang = "tr-TR";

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
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(final PermissionRequest r) {
                runOnUiThread(() -> {
                    boolean kamera = false;
                    for (String k : r.getResources()) if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(k)) kamera = true;
                    if (!kamera || !"file".equals(r.getOrigin().getScheme())) { r.deny(); return; }
                    if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                        r.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                    else { kameraIstegi = r; requestPermissions(new String[]{Manifest.permission.CAMERA}, KAM_REQ); }
                });
            }
        });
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

        ben = new java.lang.ref.WeakReference<>(this);
        yerel = new YerelSes(this, new YerelSes.Dinleyen() {
            @Override public void basladi(int no) { js("window.__alex&&window.__alex.yerel(" + no + ",'basladi')"); }
            @Override public void bitti(int no, String hata) { js("window.__alex&&window.__alex.yerel(" + no + "," + (hata == null ? "'bitti'" : "'hata'," + JSONObject.quote(hata)) + ")"); }
        });
        if (state != null) web.restoreState(state);
        else web.loadUrl("file:///android_asset/index.html");
    }

    private void js(final String code) {
        runOnUiThread(() -> web.evaluateJavascript(code, null));
    }

    private void muteBeep(int ms) {
        final AudioManager am0 = (AudioManager) getSystemService(AUDIO_SERVICE);
        final int[] muteSt = {AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_ALARM, AudioManager.STREAM_VOICE_CALL};
        final boolean[] did = new boolean[muteSt.length];
        for (int k = 0; k < muteSt.length; k++) {
            try {
                if (!am0.isStreamMute(muteSt[k])) { am0.adjustStreamVolume(muteSt[k], AudioManager.ADJUST_MUTE, 0); did[k] = true; }
            } catch (Exception ignored) { }
        }
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            for (int k = 0; k < muteSt.length; k++) {
                if (did[k]) { try { am0.adjustStreamVolume(muteSt[k], AudioManager.ADJUST_UNMUTE, 0); } catch (Exception ignored) { } }
            }
        }, ms);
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
                @Override public void onEndOfSpeech() { muteBeep(900); }
                @Override public void onEvent(int t, Bundle b) {}
                @Override public void onError(int code) { recognizing = false; js("window.__alex&&window.__alex.end(" + code + ")"); }
                @Override public void onResults(Bundle r) {
                    muteBeep(700);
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
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        muteBeep(1000);
        sr.startListening(i);
    }

    private void doSpeak(String text, double rate) {
        if (!ttsReady || tts == null) { js("window.__alex&&window.__alex.ttsDone()"); return; }
        tts.setSpeechRate((float) rate);
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "alex");
    }


    private String norm(String s) {
        return s == null ? "" : s.toLowerCase(new Locale("tr", "TR")).replace('â', 'a').replace('î', 'i').replace('û', 'u').trim();
    }

    private String go(final Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { runOnUiThread(() -> { try { startActivity(i); } catch (Exception ignored) {} }); return "ok"; }
        catch (Exception e) { return "hata:açılamadı"; }
    }

    private String resolveNumber(String to) {
        if (to == null) return null;
        String digits = to.replaceAll("[^0-9+]", "");
        if (digits.replaceAll("[^0-9]", "").length() >= 7) return digits;
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            runOnUiThread(() -> requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, 52));
            return "!izin";
        }
        String want = norm(to), best = null;
        Cursor c = getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME}, null, null, null);
        if (c != null) {
            try {
                int n = 0;
                while (c.moveToNext() && n++ < 8000) {
                    String name = norm(c.getString(1));
                    if (name.equals(want)) { best = c.getString(0); break; }
                    if (best == null && name.contains(want)) best = c.getString(0);
                }
            } finally { c.close(); }
        }
        return best;
    }


    private String http(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(2500);
        c.setReadTimeout(3500);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36");
        c.setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9,en;q=0.5");
        InputStream in = c.getInputStream();
        BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        int n = 0;
        while ((line = br.readLine()) != null && n < 600000) { sb.append(line).append('\n'); n += line.length(); }
        br.close();
        return sb.toString();
    }

    private String strip(String s) {
        return s.replaceAll("<[^>]+>", "").replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replaceAll("\\s+", " ").trim();
    }

    private String doSearch(String q) {
        final String[] part = new String[]{"", "", ""};
        String e0;
        try { e0 = URLEncoder.encode(q, "UTF-8"); } catch (Exception e) { return ""; }
        final String enc = e0;
        Thread t1 = new Thread(() -> {
            try {
                String h = http("https://html.duckduckgo.com/html/?kl=tr-tr&q=" + enc);
                Matcher a = Pattern.compile("class=\"result__a\"[^>]*>(.*?)</a>", Pattern.DOTALL).matcher(h);
                Matcher b = Pattern.compile("class=\"result__snippet\"[^>]*>(.*?)</a>", Pattern.DOTALL).matcher(h);
                StringBuilder sb = new StringBuilder();
                int i = 0;
                while (a.find() && i < 6) {
                    String title = strip(a.group(1));
                    String snip = b.find() ? strip(b.group(1)) : "";
                    sb.append(++i).append(". ").append(title).append(snip.isEmpty() ? "" : " — " + snip).append('\n');
                }
                part[0] = sb.toString();
            } catch (Exception ignored) { }
        });
        Thread t2 = new Thread(() -> {
            try {
                String j = http("https://tr.wikipedia.org/w/api.php?action=query&list=search&srlimit=3&format=json&utf8=1&srsearch=" + enc);
                JSONArray arr = new JSONObject(j).getJSONObject("query").getJSONArray("search");
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    sb.append("- ").append(o.getString("title")).append(" — ").append(strip(o.getString("snippet"))).append('\n');
                }
                part[1] = sb.toString();
            } catch (Exception ignored) { }
        });
        Thread t3 = new Thread(() -> {
            try {
                String x = http("https://news.google.com/rss/search?hl=tr&gl=TR&ceid=TR:tr&q=" + enc);
                Matcher m = Pattern.compile("<item>.*?<title>(.*?)</title>.*?<pubDate>(.*?)</pubDate>", Pattern.DOTALL).matcher(x);
                StringBuilder sb = new StringBuilder();
                int i = 0;
                while (m.find() && i < 5) { sb.append("- ").append(strip(m.group(1))).append(" (").append(m.group(2).trim()).append(")\n"); i++; }
                part[2] = sb.toString();
            } catch (Exception ignored) { }
        });
        t1.start(); t2.start(); t3.start();
        // Üçü birden en çok 4 saniye beklenir; yetişen sonuçlarla cevap verilir.
        long son = System.currentTimeMillis() + 4000;
        try { for (Thread t : new Thread[]{t1, t2, t3}) t.join(Math.max(1, son - System.currentTimeMillis())); } catch (InterruptedException ignored) { }
        StringBuilder out = new StringBuilder();
        if (!part[0].isEmpty()) out.append("Web sonuçları:\n").append(part[0]);
        if (!part[2].isEmpty()) out.append("Haberler (tarihli):\n").append(part[2]);
        if (!part[1].isEmpty()) out.append("Vikipedi:\n").append(part[1]);
        String r = out.toString();
        return r.length() > 3000 ? r.substring(0, 3000) : r;
    }

    private boolean konumIzniVar() { return var(Manifest.permission.ACCESS_FINE_LOCATION) || var(Manifest.permission.ACCESS_COARSE_LOCATION); }

    private void fotoAc() {
        try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), FOTO_REQ); }
        catch (Exception e) { js("window.__alex&&window.__alex.foto(null,'Galeri açılamadı.')"); }
    }

    @Override
    protected void onActivityResult(int req, int sonuc, Intent veri) {
        super.onActivityResult(req, sonuc, veri);
        if (req != FOTO_REQ) return;
        final Uri u = sonuc == RESULT_OK && veri != null ? veri.getData() : null;
        if (u == null) { js("window.__alex&&window.__alex.foto(null,'')"); return; }
        new Thread(() -> {
            try { js("window.__alex&&window.__alex.foto(" + Konum.foto(this, u) + ",'')"); }
            catch (Exception e) { js("window.__alex&&window.__alex.foto(null," + JSONObject.quote("Fotoğrafı okuyamadım.") + ")"); }
        }).start();
    }

    private class Bridge {
        /** Sonuç __alex.konum(json ya da null, sebep) ile döner. */
        @JavascriptInterface public void konumAl() {
            if (!konumIzniVar()) { js("window.__alex&&window.__alex.konum(null,'izin')"); return; }
            Konum.bul(MainActivity.this, k -> js("window.__alex&&window.__alex.konum(" + k + "," + (k == null ? "'kapali'" : "''") + ")"));
        }
        @JavascriptInterface public boolean konumIzni() { return konumIzniVar(); }
        @JavascriptInterface public void konumIzniIste() {
            runOnUiThread(() -> requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, KONUM_REQ));
        }
        @JavascriptInterface public void fotoSec() {
            runOnUiThread(() -> {
                if (Build.VERSION.SDK_INT >= 29 && !var(Manifest.permission.ACCESS_MEDIA_LOCATION)) requestPermissions(new String[]{Manifest.permission.ACCESS_MEDIA_LOCATION}, FOTO_IZIN_REQ);
                else fotoAc();
            });
        }
        @JavascriptInterface public void yerelHazirla(int ses) { yerel.hazirla(ses); }
        @JavascriptInterface public void yerelOku(int no, String cumleler, int ses, double hiz) {
            try {
                JSONArray a = new JSONArray(cumleler);
                String[] c = new String[a.length()];
                for (int i = 0; i < c.length; i++) c[i] = a.getString(i);
                yerel.oku(no, c, ses, (float) hiz);
            } catch (Exception e) { js("window.__alex&&window.__alex.yerel(" + no + ",'hata'," + JSONObject.quote(String.valueOf(e.getMessage())) + ")"); }
        }
        @JavascriptInterface public String yerelBilgi() { return yerel.bilgi(); }
        @JavascriptInterface public void yerelSus() { yerel.sus(); }
        @JavascriptInterface public String ayarOku() { return Depo.ayar(MainActivity.this).toString(); }
        @JavascriptInterface public void ayarYaz(String j) { Depo.ayarYaz(MainActivity.this, j); }
        @JavascriptInterface public String kutuOku() { return Depo.kutu(MainActivity.this).toString(); }
        @JavascriptInterface public void kutuSil() { Depo.kutuSil(MainActivity.this); }
        @JavascriptInterface public boolean cevapAcik(String id) { return MesajDinleyici.acikMi(id); }
        @JavascriptInterface public boolean cevapla(String id, String metin) {
            boolean ok = MesajDinleyici.gonder(MainActivity.this, id, metin);
            if (ok) try { Depo.guncelle(MainActivity.this, id, new JSONObject().put("durum", "gonderildi").put("cevap", metin).put("oto", false)); } catch (Exception ignored) {}
            return ok;
        }
        @JavascriptInterface public void gizle(String id) {
            try { Depo.guncelle(MainActivity.this, id, new JSONObject().put("durum", "kapandi")); } catch (Exception ignored) {}
        }
        @JavascriptInterface public String izinler() {
            try { return new JSONObject().put("mesajVar", mesajVar()).put("bildirim", dinleyiciAcik()).put("cagri", cagriRolu()).put("sms", var(Manifest.permission.SEND_SMS))
                    .put("rehber", var(Manifest.permission.READ_CONTACTS)).put("cagriVar", Build.VERSION.SDK_INT >= 29).toString(); } catch (Exception e) { return "{}"; }
        }
        @JavascriptInterface public void izinIste(final String ne) {
            runOnUiThread(() -> {
                try {
                    if (ne.equals("bildirim")) startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
                    else if (ne.equals("uygulama")) startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
                    else if (ne.equals("sms")) requestPermissions(new String[]{Manifest.permission.SEND_SMS}, SMS_REQ);
                    else if (ne.equals("rehber")) requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, 52);
                    else if (ne.equals("cagri") && Build.VERSION.SDK_INT >= 29)
                        startActivityForResult(getSystemService(RoleManager.class).createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), ROL_REQ);
                } catch (Exception ignored) { }
            });
        }
        @JavascriptInterface public void startListen() { runOnUiThread(() -> beginListen()); }
        @JavascriptInterface public void stopListen() { runOnUiThread(() -> { recognizing = false; if (sr != null) sr.cancel(); }); }
        @JavascriptInterface public void speak(String text, double rate) { runOnUiThread(() -> doSpeak(text, rate)); }

        @JavascriptInterface public String act(String json) {
            try {
                JSONObject o = new JSONObject(json);
                String t = o.optString("t");
                switch (t) {
                    case "app": {
                        String want = norm(o.optString("name"));
                        if (want.equals("settings") || want.equals("ayarlar") || want.equals("ayar")) return go(new Intent(Settings.ACTION_SETTINGS));
                        if (want.equals("camera")) want = "kamera";
                        else if (want.equals("clock")) want = "saat";
                        else if (want.equals("calculator")) want = "hesap makinesi";
                        else if (want.equals("gallery") || want.equals("photos")) want = "galeri";
                        else if (want.equals("phone") || want.equals("dialer")) want = "telefon";
                        else if (want.equals("messages") || want.equals("messaging")) want = "mesajlar";
                        else if (want.equals("contacts")) want = "kisiler";
                        else if (want.equals("browser")) want = "chrome";
                        PackageManager pm = getPackageManager();
                        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                        String best = null;
                        for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
                            String lab = norm(String.valueOf(ri.loadLabel(pm)));
                            if (lab.equals(want)) { best = ri.activityInfo.packageName; break; }
                            if (best == null && (lab.contains(want) || want.contains(lab)) && lab.length() > 2) best = ri.activityInfo.packageName;
                        }
                        if (best == null) return "hata:" + o.optString("name") + " uygulamasını bulamadım";
                        Intent li = pm.getLaunchIntentForPackage(best);
                        if (li == null) return "hata:açamadım";
                        return go(li);
                    }
                    case "call": case "sms": case "wa": {
                        String num = resolveNumber(o.optString("to"));
                        if (num == null) return "hata:" + o.optString("to") + " rehberde yok";
                        if (num.equals("!izin")) return "!izin";
                        String text = o.optString("text");
                        if (t.equals("call")) return go(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", num, null)));
                        if (t.equals("sms")) { Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(num))); i.putExtra("sms_body", text); return go(i); }
                        String d = num.replaceAll("[^0-9]", "");
                        if (d.startsWith("0")) d = "90" + d.substring(1);
                        else if (d.length() == 10) d = "90" + d;
                        Uri u = Uri.parse("https://wa.me/" + d + "?text=" + Uri.encode(text));
                        Intent i = new Intent(Intent.ACTION_VIEW, u); i.setPackage("com.whatsapp");
                        String r = go(i);
                        if (!r.equals("ok")) r = go(new Intent(Intent.ACTION_VIEW, u));
                        return r;
                    }
                    case "alarm": {
                        Intent i = new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, o.optInt("h")).putExtra(AlarmClock.EXTRA_MINUTES, o.optInt("m")).putExtra(AlarmClock.EXTRA_MESSAGE, o.optString("label", "Alex")).putExtra(AlarmClock.EXTRA_SKIP_UI, true);
                        return go(i);
                    }
                    case "alarms": return go(new Intent(AlarmClock.ACTION_SHOW_ALARMS));
                    case "timer": {
                        Intent i = new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, o.optInt("sec", 60)).putExtra(AlarmClock.EXTRA_SKIP_UI, true);
                        return go(i);
                    }
                    case "torch": {
                        CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                        for (String id : cm.getCameraIdList()) {
                            Boolean f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                            if (f != null && f) { cm.setTorchMode(id, o.optBoolean("on", true)); return "ok"; }
                        }
                        return "hata:telefonda fener bulamadım";
                    }
                    case "vol": {
                        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                        String dir = o.optString("dir");
                        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                        if (dir.equals("up")) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
                        else if (dir.equals("down")) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                        else if (dir.equals("max")) am.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI);
                        else if (dir.equals("mute")) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI);
                        else am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(0, Math.min(max, max * o.optInt("level", 50) / 100)), AudioManager.FLAG_SHOW_UI);
                        return "ok";
                    }
                    case "settings": {
                        String pg = o.optString("page");
                        String a = Settings.ACTION_SETTINGS;
                        if (pg.equals("wifi")) a = Settings.ACTION_WIFI_SETTINGS;
                        else if (pg.equals("bluetooth")) a = Settings.ACTION_BLUETOOTH_SETTINGS;
                        else if (pg.equals("display")) a = Settings.ACTION_DISPLAY_SETTINGS;
                        else if (pg.equals("sound")) a = Settings.ACTION_SOUND_SETTINGS;
                        else if (pg.equals("location")) a = Settings.ACTION_LOCATION_SOURCE_SETTINGS;
                        else if (pg.equals("airplane")) a = Settings.ACTION_AIRPLANE_MODE_SETTINGS;
                        else if (pg.equals("battery")) a = Settings.ACTION_BATTERY_SAVER_SETTINGS;
                        else if (pg.equals("data")) a = Settings.ACTION_DATA_ROAMING_SETTINGS;
                        return go(new Intent(a));
                    }
                    case "url": { String u = o.optString("u"); if (!u.startsWith("http")) u = "https://" + u; return go(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); }
                    case "search": return go(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(o.optString("q")))));
                    case "yt": return go(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(o.optString("q")))));
                    case "maps": return go(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(o.optString("q")))));
                    default: return "hata:bilinmeyen eylem";
                }
            } catch (SecurityException e) {
                return "hata:izin yok";
            } catch (Exception e) {
                return "hata:" + e.getClass().getSimpleName();
            }
        }
        @JavascriptInterface public void setLang(String tag) {
            runOnUiThread(() -> { lang = tag; if (tts != null && ttsReady) { try { tts.setLanguage(Locale.forLanguageTag(tag)); } catch (Exception ignored) {} } });
        }
        @JavascriptInterface public void night(boolean on) {
            runOnUiThread(() -> { WindowManager.LayoutParams lp = getWindow().getAttributes(); lp.screenBrightness = on ? 0.04f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE; getWindow().setAttributes(lp); });
        }
        @JavascriptInterface public void searchAsync(final String id, final String q) {
            new Thread(() -> {
                String out = "";
                try { out = doSearch(q); } catch (Exception ignored) { }
                final String o = out;
                runOnUiThread(() -> js("window.__alex&&window.__alex.searchDone(" + JSONObject.quote(id) + "," + JSONObject.quote(o) + ")"));
            }).start();
        }
        @JavascriptInterface public void quit() { runOnUiThread(() -> finishAndRemoveTask()); }
        @JavascriptInterface public void stopSpeak() { runOnUiThread(() -> { if (tts != null) tts.stop(); }); }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == KAM_REQ && kameraIstegi != null) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) kameraIstegi.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
            else kameraIstegi.deny();
            kameraIstegi = null;
            return;
        }
        if (req == KONUM_REQ) { js("window.__alex&&window.__alex.konumIzin()"); return; }
        if (req == FOTO_IZIN_REQ) { fotoAc(); return; }   // izin verilmese de fotoğraf seçilebilir, yalnızca konumu okunamaz
        if (req != MIC_REQ) { js("window.__alex&&window.__alex.izin()"); return; }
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
        yerel.sus();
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
        yerel.kapat();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() { moveTaskToBack(true); }
}
