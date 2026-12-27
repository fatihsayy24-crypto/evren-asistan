package tr.fatihsay.alex;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/** Telefonun yerini bulur, koordinatı adrese çevirir, fotoğrafın içindeki konum kaydını okur. */
final class Konum {
    interface Sonuc { void geldi(JSONObject k); }
    private Konum() {}

    /** İzin önceden alınmış olmalı. 12 saniyede en iyi sonucu verir; bulunamazsa null. */
    static void bul(final Context c, final Sonuc s) {
        final LocationManager m = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        final Handler h = new Handler(Looper.getMainLooper());
        final Location[] en = {null};
        final boolean[] bitti = {false};
        final LocationListener[] d = {null};
        final Runnable bitir = () -> {
            if (bitti[0]) return;
            bitti[0] = true;
            h.removeCallbacksAndMessages(null);
            try { m.removeUpdates(d[0]); } catch (Exception ignored) { }
            final Location l = en[0];
            new Thread(() -> s.geldi(l == null ? null : json(c, l.getLatitude(), l.getLongitude(), Math.round(l.getAccuracy())))).start();
        };
        d[0] = new LocationListener() {
            @Override public void onLocationChanged(Location l) {
                if (en[0] == null || l.getAccuracy() < en[0].getAccuracy()) en[0] = l;
                if (l.getAccuracy() <= 40) bitir.run();
                else h.postDelayed(bitir, 2500);   // kaba konum geldi, daha iyisi için kısa süre bekle
            }
            @Override public void onStatusChanged(String p, int i, Bundle b) { }
            @Override public void onProviderEnabled(String p) { }
            @Override public void onProviderDisabled(String p) { }
        };
        h.post(() -> {
            boolean var = false;
            try {
                for (String p : m.getProviders(true)) {
                    Location l = null;
                    try { l = m.getLastKnownLocation(p); } catch (SecurityException ignored) { }
                    if (l != null && System.currentTimeMillis() - l.getTime() < 90000L && (en[0] == null || l.getAccuracy() < en[0].getAccuracy())) en[0] = l;
                }
                if (en[0] != null && en[0].getAccuracy() <= 60) { bitir.run(); return; }
                for (String p : new String[]{LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER}) {
                    try { if (m.isProviderEnabled(p)) { m.requestLocationUpdates(p, 0, 0, d[0], Looper.getMainLooper()); var = true; } } catch (Exception ignored) { }
                }
            } catch (Exception ignored) { }
            h.postDelayed(bitir, var ? 12000 : 0);
        });
    }

    static JSONObject json(Context c, double lat, double lon, int dogruluk) {
        try {
            return new JSONObject().put("lat", Math.round(lat * 1e5) / 1e5).put("lon", Math.round(lon * 1e5) / 1e5).put("dogruluk", dogruluk).put("adres", adres(c, lat, lon));
        } catch (Exception e) { return null; }
    }

    /** Sokak, mahalle, ilçe, il. Kapı numarası bilerek alınmaz. */
    @SuppressWarnings("deprecation")
    private static String adres(Context c, double lat, double lon) {
        try {
            if (!Geocoder.isPresent()) return "";
            List<Address> l = new Geocoder(c, new Locale("tr", "TR")).getFromLocation(lat, lon, 1);
            if (l == null || l.isEmpty()) return "";
            Address a = l.get(0);
            LinkedHashSet<String> p = new LinkedHashSet<>();
            for (String x : new String[]{a.getThoroughfare(), a.getSubLocality(), a.getLocality(), a.getSubAdminArea(), a.getAdminArea()}) if (x != null && !x.trim().isEmpty()) p.add(x.trim());
            if (!"TR".equals(a.getCountryCode()) && a.getCountryName() != null) p.add(a.getCountryName());
            return android.text.TextUtils.join(", ", p);
        } catch (Exception e) { return ""; }
    }

    /** {resim: base64 jpeg, konum: {...} ya da yok, tarih} */
    static JSONObject foto(Context c, Uri u) throws Exception {
        ContentResolver r = c.getContentResolver();
        float[] ll = new float[2]; boolean var = false; int yon = ExifInterface.ORIENTATION_NORMAL; String tarih = "";
        // Android fotoğraftaki konumu varsayılan olarak gizler; önce aslını iste, olmazsa seçilen kopyayı oku
        Uri[] dene = {null, u};
        if (Build.VERSION.SDK_INT >= 29) try { dene[0] = MediaStore.setRequireOriginal(MediaStore.getMediaUri(c, u)); } catch (Exception ignored) { }
        for (Uri x : dene) {
            if (x == null || var) continue;
            try (InputStream in = r.openInputStream(x)) {
                ExifInterface e = new ExifInterface(in);
                yon = e.getAttributeInt(ExifInterface.TAG_ORIENTATION, yon);
                String t = e.getAttribute(ExifInterface.TAG_DATETIME); if (t != null) tarih = t;
                var = e.getLatLong(ll) && (ll[0] != 0 || ll[1] != 0);
            } catch (Exception ignored) { }
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = r.openInputStream(u)) { BitmapFactory.decodeStream(in, null, o); }
        int buyuk = Math.max(o.outWidth, o.outHeight);
        if (buyuk <= 0) throw new Exception("Fotoğraf okunamadı");
        o.inJustDecodeBounds = false; o.inSampleSize = 1;
        while (buyuk / (o.inSampleSize * 2) >= 1200) o.inSampleSize *= 2;
        Bitmap b;
        try (InputStream in = r.openInputStream(u)) { b = BitmapFactory.decodeStream(in, null, o); }
        if (b == null) throw new Exception("Fotoğraf okunamadı");
        Matrix m = new Matrix();
        float k = Math.min(1f, 1200f / Math.max(b.getWidth(), b.getHeight())); m.postScale(k, k);
        if (yon == ExifInterface.ORIENTATION_ROTATE_90) m.postRotate(90);
        else if (yon == ExifInterface.ORIENTATION_ROTATE_180) m.postRotate(180);
        else if (yon == ExifInterface.ORIENTATION_ROTATE_270) m.postRotate(270);
        b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 78, out);
        JSONObject j = new JSONObject().put("resim", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)).put("tarih", tarih);
        if (var) j.put("konum", json(c, ll[0], ll[1], 0));
        return j;
    }
}
