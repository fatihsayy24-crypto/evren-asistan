package tr.fatihsay.vekil;

import android.Manifest;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.telecom.Call;
import android.telecom.CallScreeningService;
import android.telephony.SmsManager;
import java.util.ArrayList;
import org.json.JSONObject;

/** "Meşgulüm" açıkken çağrıyı kapatır ve arayana SMS yazar. 5 dakika içinde ikinci kez arayan çaldırılır. */
public class CagriKarsilayici extends CallScreeningService {
    @Override
    public void onScreenCall(Call.Details d) {
        CallResponse.Builder r = new CallResponse.Builder();
        try {
            JSONObject a = Depo.ayar(this);
            Uri h = d.getHandle();
            String no = h == null ? "" : h.getSchemeSpecificPart();
            boolean gelen = android.os.Build.VERSION.SDK_INT < 29 || d.getCallDirection() == Call.Details.DIRECTION_INCOMING;
            if (gelen && a.optBoolean("mesgul") && no != null && !no.isEmpty()) {
                long simdi = System.currentTimeMillis(), son = Depo.p(this).getLong("ara_" + no, 0);
                Depo.p(this).edit().putLong("ara_" + no, simdi).apply();
                boolean israr = simdi - son < 300000L;
                if (!israr) {
                    r.setDisallowCall(true).setRejectCall(true).setSkipNotification(false).setSkipCallLog(false);
                    boolean cep = no.replaceAll("[^0-9]", "").matches("(90|0)?5\\d{9}");
                    boolean yazildi = cep && sms(no, a);
                    Depo.ekle(this, new JSONObject().put("id", "c" + simdi).put("uyg", "Çağrı").put("kim", no)
                            .put("metin", "Aradı, meşgul olduğun için kapattım.").put("zaman", simdi)
                            .put("cevap", yazildi ? smsMetni(a) : "").put("neden", yazildi ? "SMS ile cevapladım" : "SMS gönderilmedi")
                            .put("durum", yazildi ? "gonderildi" : "bilgi").put("oto", yazildi));
                    MainActivity.haber();
                }
            }
        } catch (Exception ignored) { r = new CallResponse.Builder(); }
        respondToCall(d, r.build());
    }

    private String smsMetni(JSONObject a) {
        String t = a.optString("cagriSms").trim();
        if (t.isEmpty()) t = a.optString("ad", "Fatih") + " şu an telefona bakamıyor. Konuyu buraya yazarsanız görür görmez döner. Acilse tekrar arayın, telefon çalacak.";
        return t + " (Vekil, yapay zekâ asistanı)";
    }
    private boolean sms(String no, JSONObject a) {
        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return false;
        try {
            SmsManager m = SmsManager.getDefault();
            ArrayList<String> p = m.divideMessage(smsMetni(a));
            m.sendMultipartTextMessage(no, null, p, null, null);
            return true;
        } catch (Exception e) { return false; }
    }
}
