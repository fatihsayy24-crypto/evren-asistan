package tr.fatihsay.alex;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Process;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Alex'in uygulamaya gömülü, internetsiz sesi (Piper Türkçe sesleri, sherpa-onnx ile). Kalite sabittir, hız için düşürülmez. */
final class YerelSes {
    interface Dinleyen { void basladi(int no); void bitti(int no, String hata); }

    private static final String K = "ses/";
    private static final String[] SES = {"fettah", "fahrettin"};
    private static final String[] OKUNUS = {"phondata", "phonindex", "phontab", "intonations", "tr_dict", "lang/trk/tr"};
    private int yuklu = -1;
    private volatile int secili = 0;
    private final Context c;
    private final Dinleyen d;
    private final ExecutorService uret = Executors.newSingleThreadExecutor();
    private OfflineTts tts;
    private volatile int gecerli = 0;
    private volatile AudioTrack calan;

    YerelSes(Context c, Dinleyen d) { this.c = c.getApplicationContext(); this.d = d; }

    private final AtomicInteger bekleyen = new AtomicInteger();
    private int cekirdek = 0;
    private volatile float oran = 0;   // 1 saniyelik sesi üretmek kaç saniye sürüyor

    private SharedPreferences p() { return c.getSharedPreferences("yerel_ses", Context.MODE_PRIVATE); }

    String bilgi() {
        return oran == 0 ? "" : String.format(new Locale("tr"), "%d çekirdek, 1 saniyelik ses %.2f saniyede hazırlanıyor.", cekirdek, oran);
    }

    /** Modeli önceden yükler. Bir kez de bu telefonda kaç çekirdeğin en hızlı olduğunu ölçer. */
    void hazirla(int ses) {
        secili = ses;
        uret.execute(() -> {
            try {
                if (tts != null) { yukle(cekirdek, secili); return; }
                int kayitli = p().getInt("cekirdek2", 0);
                oran = p().getFloat("oran2", 0);
                yukle(kayitli > 0 ? kayitli : gucluCekirdek(), secili);
                olc();
                if (kayitli > 0) return;
                int en = cekirdek; float enIyi = olc();
                for (int n : new int[]{2, 3, 4}) {
                    if (n == gucluCekirdek() || n > Runtime.getRuntime().availableProcessors()) continue;
                    if (bekleyen.get() > 0) { yukle(en, secili); return; }   // kullanıcı bekliyor, ölçüm sonraki açılışa kalsın
                    yukle(n, secili); olc();
                    float o = olc();
                    if (o < enIyi * 0.92f) { enIyi = o; en = n; }
                }
                yukle(en, secili);
                oran = enIyi;
                p().edit().putInt("cekirdek2", en).putFloat("oran2", enIyi).apply();
            } catch (Throwable ignored) { }
        });
    }

    private float olc() {
        long t0 = System.nanoTime();
        float[] x = uretim("Merhaba, nasılsın bugün? İyi misin?", 1f);
        return (System.nanoTime() - t0) / 1e9f / Math.max(0.1f, x.length / (float) tts.sampleRate());
    }

    /** En yüksek hızdaki çekirdekleri sayar. Yavaş çekirdekler işe katılınca herkes onları bekler. */
    private static int gucluCekirdek() {
        int n = Runtime.getRuntime().availableProcessors(), guclu = 0; long[] f = new long[n]; long en = 0;
        for (int i = 0; i < n; i++) {
            try (BufferedReader b = new BufferedReader(new FileReader("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq"))) { f[i] = Long.parseLong(b.readLine().trim()); } catch (Exception ignored) { }
            en = Math.max(en, f[i]);
        }
        if (en == 0) return Math.max(2, Math.min(4, n / 2));
        for (long x : f) if (x >= en * 0.8) guclu++;
        return Math.max(2, Math.min(4, guclu));
    }

    private float[] uretim(String metin, float hiz) { return tts.generate(metin, 0, hiz).getSamples(); }

    /** Baştaki ve sondaki boşluğu kısaltır; parçalar arasında uzun sessizlik kalmaz. */
    private static short[] kirp(float[] x, int sr, boolean cumleSonu) {
        int a = 0, z = x.length;
        while (a < z && Math.abs(x[a]) < 0.012f) a++;
        while (z > a && Math.abs(x[z - 1]) < 0.012f) z--;
        a = Math.max(0, a - sr / 25);
        int son = Math.min(x.length, z + sr / 25);
        short[] p = new short[son - a + (cumleSonu ? sr / 4 : sr / 12)];
        for (int i = a; i < son; i++) p[i - a] = (short) (Math.max(-1f, Math.min(1f, x[i])) * 32767);
        return p;
    }

    /** Okunuş verisi dosya sisteminden okunmak zorunda; ilk seferde uygulamanın özel alanına kopyalanır. */
    private String okunusVerisi() throws Exception {
        File k = new File(c.getFilesDir(), "okunus1");
        for (String ad : OKUNUS) {
            File f = new File(k, ad);
            if (f.length() > 0) continue;
            f.getParentFile().mkdirs();
            File g = new File(f.getPath() + ".yeni");
            try (InputStream in = c.getAssets().open(K + "okunus/" + ad); OutputStream out = new FileOutputStream(g)) {
                byte[] b = new byte[65536]; int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
            if (!g.renameTo(f)) throw new IllegalStateException("okunuş verisi yazılamadı");
        }
        return k.getPath();
    }

    private void yukle(int n, int ses) throws Exception {
        int hangi = ses == 1 ? 1 : 0;
        if (tts != null) { if (cekirdek == n && yuklu == hangi) return; tts.release(); tts = null; }
        cekirdek = n;
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);   // açılan işçi iplikler de bu önceliği alır
        OfflineTtsVitsModelConfig v = new OfflineTtsVitsModelConfig();
        v.setModel(K + SES[hangi] + ".onnx");
        v.setTokens(K + SES[hangi] + ".txt");
        v.setDataDir(okunusVerisi());
        OfflineTtsConfig a = new OfflineTtsConfig();
        a.getModel().setVits(v);
        a.getModel().setNumThreads(n);
        a.getModel().setProvider("cpu");
        tts = new OfflineTts(c.getAssets(), a);
        yuklu = hangi;
    }

    /** Çalma ayrı iplikte ve küçük tamponla yapılır. Android, akış tamponu dolmadan sesi başlatmaz; büyük tampon konuşmayı sona kadar bekletir. */
    private final class Calar extends Thread {
        final int no, sr;
        final LinkedBlockingQueue<short[]> sira = new LinkedBlockingQueue<>();
        volatile boolean tamam = false;
        volatile String hata = null;

        Calar(int no, int sr) { super("alex-ses"); this.no = no; this.sr = sr; }

        @Override public void run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
            AudioTrack t = null;
            try {
                int enAz = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                t = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                        .setBufferSizeInBytes(Math.max(enAz, sr * 3 / 10 * 2)).setTransferMode(AudioTrack.MODE_STREAM).build();   // 0,3 saniye
                calan = t;
                t.play();
                boolean bildirildi = false; long yazilan = 0;
                while (gecerli == no) {
                    short[] p = sira.poll(30, TimeUnit.MILLISECONDS);
                    if (p == null) { if (tamam && sira.isEmpty()) break; continue; }
                    for (int y = 0; y < p.length && gecerli == no; ) {
                        int n = t.write(p, y, Math.min(1024, p.length - y));
                        if (n < 0) throw new IllegalStateException("ses yazılamadı " + n);
                        y += n; yazilan += n;
                        if (!bildirildi && t.getPlaybackHeadPosition() > 0) { bildirildi = true; d.basladi(no); }   // gerçekten duyulmaya başladı
                    }
                }
                if (gecerli == no && yazilan > 0) {
                    long kalan = Math.max(0, yazilan - (t.getPlaybackHeadPosition() & 0xffffffffL));
                    t.stop();
                    if (!bildirildi) d.basladi(no);
                    long son = System.currentTimeMillis() + kalan * 1000 / sr + 150;
                    while (gecerli == no && System.currentTimeMillis() < son) Thread.sleep(20);
                }
                if (yazilan == 0 && hata == null) hata = "ses üretilemedi";
            } catch (Throwable e) {
                hata = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
            } finally {
                if (calan == t) calan = null;
                if (t != null) try { t.release(); } catch (Exception ignored) { }
                if (gecerli == no) d.bitti(no, hata);
            }
        }
    }

    /** Parça parça üretir. Telefon yetişiyorsa ilk parçayla, yetişemiyorsa en çok birkaç saniyelik ses biriktirip başlar. */
    void oku(final int no, final String[] parcalar, final int ses, final float hiz) {
        sus();
        gecerli = no;
        bekleyen.incrementAndGet();
        uret.execute(() -> {
            Calar calar = null; double uretSn = 0, sesSn = 0; int harf = 0, toplam = 0; boolean basladi = false;
            for (String x : parcalar) toplam += x.length();
            try {
                if (gecerli != no) return;
                if (tts == null) { int k = p().getInt("cekirdek2", 0); cekirdek = k > 0 ? k : gucluCekirdek(); }
                yukle(cekirdek, ses);
                final int sr = tts.sampleRate();
                calar = new Calar(no, sr);
                for (int k = 0; k < parcalar.length && gecerli == no; k++) {
                    long t0 = System.nanoTime();
                    float[] x = uretim(parcalar[k], hiz);
                    if (gecerli != no) break;
                    if (x.length == 0) continue;
                    short[] p = kirp(x, sr, parcalar[k].trim().matches(".*[.!?…]$"));
                    uretSn += (System.nanoTime() - t0) / 1e9; sesSn += p.length / (double) sr; harf += parcalar[k].length();
                    calar.sira.add(p);
                    if (!basladi) {
                        double acik = sesSn / harf * (toplam - harf) * (uretSn / sesSn - 1);
                        if (k == parcalar.length - 1 || acik <= sesSn * 0.8 || sesSn > 3) { calar.start(); basladi = true; }
                    }
                }
                if (sesSn > 1.5) { float o = (float) (uretSn / sesSn); oran = oran == 0 ? o : oran * 0.6f + o * 0.4f; p().edit().putFloat("oran2", oran).apply(); }
            } catch (Throwable e) {
                String h = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
                if (!basladi && gecerli == no) d.bitti(no, h);
                calar = basladi ? calar : null;
            } finally {
                bekleyen.decrementAndGet();
                if (calar != null) {
                    calar.tamam = true;
                    if (!basladi && gecerli == no) calar.start();   // hiç ses çıkmadıysa hatayı bildirir
                }
            }
        });
    }

    void sus() {
        gecerli = -1;
        AudioTrack t = calan;
        if (t != null) try { t.pause(); t.flush(); } catch (Exception ignored) { }
    }

    void kapat() {
        sus();
        uret.execute(() -> { if (tts != null) { tts.release(); tts = null; } });
        uret.shutdown();
    }
}
