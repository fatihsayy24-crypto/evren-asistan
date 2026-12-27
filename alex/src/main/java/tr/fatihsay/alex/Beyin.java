package tr.fatihsay.alex;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;

/** Uygulama kapalıyken de çalışan düşünme parçası: Claude ya da Gemini. */
final class Beyin {
    static final String[] GEMINI = {"gemini-flash-latest", "gemini-flash-lite-latest", "gemini-2.5-flash"};
    private Beyin() {}

    static String sor(Context c, String talimat, String metin) throws Exception {
        JSONObject a = Depo.ayar(c);
        String ck = a.optString("claudeKey"), gk = a.optString("geminiKey");
        boolean once = "claude".equals(a.optString("beyin")) && !ck.isEmpty();
        Exception son = new Exception("Anahtar yazılmamış");
        if (once) { try { return claude(ck, a.optString("claudeModel", "claude-haiku-5-5"), talimat, metin); } catch (Exception e) { son = e; } }
        if (!gk.isEmpty()) {
            for (String m : GEMINI) { try { return gemini(gk, m, talimat, metin); } catch (Exception e) { son = e; } }
        }
        if (!a.optString("oaKey").isEmpty() && a.optString("oaUrl").startsWith("https://")) return openai(a, talimat, metin);
        throw son;
    }

    /** Groq, OpenRouter gibi OpenAI uyumlu servisler. */
    private static String openai(JSONObject a, String talimat, String metin) throws Exception {
        JSONObject b = new JSONObject().put("model", a.optString("oaModel")).put("max_tokens", 1500).put("messages", new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", talimat))
                .put(new JSONObject().put("role", "user").put("content", metin)));
        JSONObject r = post(a.optString("oaUrl"), b, new String[][]{{"Authorization", "Bearer " + a.optString("oaKey")}});
        return dolu(new StringBuilder(r.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
                .replaceAll("(?s)<think>.*?</think>", "")));
    }

    private static String claude(String key, String model, String talimat, String metin) throws Exception {
        JSONObject b = new JSONObject().put("model", model).put("max_tokens", 2000).put("system", talimat)
                .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", metin)));
        JSONObject r = post("https://api.anthropic.com/v1/messages", b,
                new String[][]{{"x-api-key", key}, {"anthropic-version", "2023-06-01"}});
        StringBuilder s = new StringBuilder();
        JSONArray p = r.getJSONArray("content");
        for (int i = 0; i < p.length(); i++) if ("text".equals(p.getJSONObject(i).optString("type"))) s.append(p.getJSONObject(i).optString("text"));
        return dolu(s);
    }

    private static String gemini(String key, String model, String talimat, String metin) throws Exception {
        JSONObject b = new JSONObject()
                .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", talimat))))
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", new JSONArray().put(new JSONObject().put("text", metin)))))
                .put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));
        JSONObject r = post("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent", b,
                new String[][]{{"x-goog-api-key", key}});
        StringBuilder s = new StringBuilder();
        JSONArray p = r.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        for (int i = 0; i < p.length(); i++) if (!p.getJSONObject(i).optBoolean("thought")) s.append(p.getJSONObject(i).optString("text"));
        return dolu(s);
    }

    private static String dolu(StringBuilder s) throws Exception {
        String t = s.toString().trim();
        if (t.isEmpty()) throw new Exception("Boş cevap");
        return t;
    }

    private static JSONObject post(String u, JSONObject b, String[][] basliklar) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        try {
            c.setConnectTimeout(10000); c.setReadTimeout(45000); c.setRequestMethod("POST"); c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            for (String[] h : basliklar) c.setRequestProperty(h[0], h[1]);
            c.getOutputStream().write(b.toString().getBytes("UTF-8"));
            int kod = c.getResponseCode();
            InputStream in = kod < 400 ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while (in != null && (n = in.read(buf)) > 0) o.write(buf, 0, n);
            if (kod >= 400) throw new Exception("Sunucu hatası " + kod);
            return new JSONObject(o.toString("UTF-8"));
        } finally { c.disconnect(); }
    }

    /** Modelin cevabındaki ilk { ile son } arasını okur. */
    static JSONObject json(String t) throws Exception {
        int a = t.indexOf('{'), z = t.lastIndexOf('}');
        if (a < 0 || z < a) throw new Exception("Cevap okunamadı");
        return new JSONObject(t.substring(a, z + 1));
    }
}
