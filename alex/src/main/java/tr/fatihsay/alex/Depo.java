package tr.fatihsay.alex;

// Alex — Hazırlayan: Fatih Say
import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

/** Ayarlar ve gelen kutusu. Her şey yalnızca bu telefonda, uygulamanın özel alanında durur. */
final class Depo {
    private static final int EN_COK = 120;
    private Depo() {}

    static SharedPreferences p(Context c) { return c.getSharedPreferences("alex_depo", Context.MODE_PRIVATE); }

    static JSONObject ayar(Context c) {
        try { return new JSONObject(p(c).getString("ayar", "{}")); } catch (Exception e) { return new JSONObject(); }
    }
    static void ayarYaz(Context c, String json) { p(c).edit().putString("ayar", json).apply(); }

    static synchronized JSONArray kutu(Context c) {
        try { return new JSONArray(p(c).getString("kutu", "[]")); } catch (Exception e) { return new JSONArray(); }
    }
    private static void kutuYaz(Context c, JSONArray a) { p(c).edit().putString("kutu", a.toString()).apply(); }

    static synchronized void ekle(Context c, JSONObject o) {
        JSONArray eski = kutu(c), yeni = new JSONArray();
        yeni.put(o);
        for (int i = 0; i < eski.length() && i < EN_COK - 1; i++) yeni.put(eski.opt(i));
        kutuYaz(c, yeni);
    }

    static synchronized void guncelle(Context c, String id, JSONObject fark) {
        JSONArray a = kutu(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || !id.equals(o.optString("id"))) continue;
            java.util.Iterator<String> k = fark.keys();
            while (k.hasNext()) { String s = k.next(); try { o.put(s, fark.get(s)); } catch (Exception ignored) {} }
        }
        kutuYaz(c, a);
    }
    static synchronized void kutuSil(Context c) { kutuYaz(c, new JSONArray()); }
}
