package tr.fatihsay.alex;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Process;
import com.k2fsa.sherpa.onnx.GenerationConfig;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig;
import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Alex'in uygulamaya gömülü, internetsiz sesi (Supertonic 3, sherpa-onnx ile). */
final class YerelSes {
    interface Dinleyen { void basladi(int no); void bitti(int no, String hata); }

    private static final String K = "ses/";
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
        return oran == 0 ? "" : String.format(new Locale("tr"), "%d çekirdek, %d adım, 1 saniyelik ses %.1f saniyede hazırlanıyor.", cekirdek, adim(), oran);
    }
    /** Yavaş telefonda bir adım eksilir; 3'ün altı anlaşılmaz olduğu için inilmez. */
    private int adim() { return oran > 1.1f ? 3 : oran > 0 && oran < 0.45f ? 5 : 4; }

    /** Modeli önceden yükler. Bir kez de bu telefonda kaç çekirdeğin en hızlı olduğunu ölçer. */
    void hazirla() {
        uret.execute(() -> {
            try {
                if (tts != null) return;
                int kayitli = p().getInt("cekirdek", 0);
                oran = p().getFloat("oran", 0);
                yukle(kayitli > 0 ? kayitli : gucluCekirdek());
                olc();
                if (kayitli > 0) return;
                int en = cekirdek; float enIyi = olc();
                for (int n : new int[]{2, 3, 4}) {
                    if (n == gucluCekirdek() || n > Runtime.getRuntime().availableProcessors()) continue;
                    if (bekleyen.get() > 0) { yukle(en); return; }   // kullanıcı bekliyor, ölçüm sonraki açılışa kalsın
                    yukle(n); olc();
                    float o = olc();
                    if (o < enIyi * 0.92f) { enIyi = o; en = n; }
                }
                yukle(en);
                oran = enIyi;
                p().edit().putInt("cekirdek", en).putFloat("oran", enIyi).apply();
            } catch (Throwable ignored) { }
        });
    }

    private float olc() {
        long t0 = System.nanoTime();
        float[] x = uretim("Merhaba, nasılsın bugün?", 9, 1.05f, "tr", 4);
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

    private float[] uretim(String metin, int ses, float hiz, String dil, int adim) {
        GenerationConfig g = new GenerationConfig();
        g.setSid(ses); g.setSpeed(hiz); g.setNumSteps(adim);
        g.setExtra(Collections.singletonMap("lang", dil));
        return tts.generateWithConfig(metin, g).getSamples();
    }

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

    private void yukle(int n) {
        if (tts != null) { if (cekirdek == n) return; tts.release(); tts = null; }
        cekirdek = n;
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);   // açılan işçi iplikler de bu önceliği alır
        OfflineTtsSupertonicModelConfig s = new OfflineTtsSupertonicModelConfig();
        s.setDurationPredictor(K + "duration_predictor.int8.onnx");
        s.setTextEncoder(K + "text_encoder.int8.onnx");
        s.setVectorEstimator(K + "vector_estimator.int8.onnx");
        s.setVocoder(K + "vocoder.int8.onnx");
        s.setTtsJson(K + "tts.json");
        s.setUnicodeIndexer(K + "unicode_indexer.bin");
        s.setVoiceStyle(K + "voice.bin");
        OfflineTtsConfig a = new OfflineTtsConfig();
        a.getModel().setSupertonic(s);
        a.getModel().setNumThreads(n);
        a.getModel().setProvider("cpu");
        tts = new OfflineTts(c.getAssets(), a);
    }

    /** Parça parça üretir. Telefon yetişiyorsa ilk parçayla, yetişemiyorsa arada susmayacak kadar biriktirip başlar. */
    void oku(final int no, final String[] parcalar, final int ses, final float hiz, final String dil) {
        sus();
        gecerli = no;
        bekleyen.incrementAndGet();
        uret.execute(() -> {
            AudioTrack t = null; String hata = null; long yazilan = 0; int sr = 44100; boolean caliyor = false;
            double uretSn = 0, sesSn = 0; int harf = 0, toplam = 0;
            for (String x : parcalar) toplam += x.length();
            try {
                if (gecerli != no) return;
                if (tts == null) { int k = p().getInt("cekirdek", 0); yukle(k > 0 ? k : gucluCekirdek()); }
                sr = tts.sampleRate();
                final int adim = adim();
                for (int k = 0; k < parcalar.length && gecerli == no; k++) {
                    long t0 = System.nanoTime();
                    float[] x = uretim(parcalar[k], ses, hiz, dil, adim);
                    if (gecerli != no) break;
                    if (x.length == 0) continue;
                    short[] p = kirp(x, sr, parcalar[k].trim().matches(".*[.!?…]$"));
                    uretSn += (System.nanoTime() - t0) / 1e9; sesSn += p.length / (double) sr; harf += parcalar[k].length();
                    if (t == null) {
                        t = new AudioTrack.Builder()
                                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                                .setBufferSizeInBytes(sr * 2 * 30).setTransferMode(AudioTrack.MODE_STREAM).build();
                        calan = t;
                    }
                    if (!caliyor) {
                        double kalanSes = sesSn / harf * (toplam - harf), acik = kalanSes * (uretSn / sesSn - 1);
                        if (k == parcalar.length - 1 || acik <= sesSn * 0.8 || sesSn + p.length / (double) sr > 20) { t.play(); caliyor = true; d.basladi(no); }
                    }
                    int y = 0;
                    while (y < p.length && gecerli == no) {
                        int n = t.write(p, y, Math.min(4096, p.length - y));
                        if (n < 0) throw new IllegalStateException("ses yazılamadı " + n);
                        y += n; yazilan += n;
                    }
                }
                if (sesSn > 1.5) { float o = (float) (uretSn / sesSn); oran = oran == 0 ? o : oran * 0.6f + o * 0.4f; p().edit().putFloat("oran", oran).apply(); }
                if (t != null && gecerli == no) {
                    long kalan = Math.max(0, yazilan - (t.getPlaybackHeadPosition() & 0xffffffffL));
                    t.stop();   // tampondaki ses sonuna kadar çalar
                    long son = System.currentTimeMillis() + kalan * 1000 / sr + 150;
                    while (gecerli == no && System.currentTimeMillis() < son) Thread.sleep(30);
                }
                if (t == null && gecerli == no) hata = "ses üretilemedi";
            } catch (Throwable e) {
                hata = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
            } finally {
                bekleyen.decrementAndGet();
                calan = null;
                if (t != null) try { t.release(); } catch (Exception ignored) { }
                if (gecerli == no) d.bitti(no, hata);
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
