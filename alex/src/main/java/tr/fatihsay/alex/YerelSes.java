package tr.fatihsay.alex;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import com.k2fsa.sherpa.onnx.GenerationConfig;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig;
import java.util.Collections;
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

    void hazirla() { uret.execute(() -> { try { yukle(); } catch (Throwable ignored) { } }); }

    private void yukle() {
        if (tts != null) return;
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
        a.getModel().setNumThreads(Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
        a.getModel().setProvider("cpu");
        tts = new OfflineTts(c.getAssets(), a);
    }

    /** Cümle cümle üretir; ilk cümle hazır olur olmaz çalmaya başlar. */
    void oku(final int no, final String[] cumleler, final int ses, final float hiz, final String dil) {
        sus();
        gecerli = no;
        uret.execute(() -> {
            AudioTrack t = null; String hata = null; long yazilan = 0;
            try {
                if (gecerli != no) return;
                yukle();
                int sr = tts.sampleRate();
                for (String cumle : cumleler) {
                    if (gecerli != no) break;
                    GenerationConfig g = new GenerationConfig();
                    g.setSid(ses); g.setSpeed(hiz); g.setNumSteps(5);
                    g.setExtra(Collections.singletonMap("lang", dil));
                    float[] x = tts.generateWithConfig(cumle, g).getSamples();
                    if (gecerli != no || x.length == 0) continue;
                    if (t == null) {
                        // Tampon 30 saniye: sonraki cümle üretilirken önceki kesintisiz çalar.
                        t = new AudioTrack.Builder()
                                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                                .setBufferSizeInBytes(sr * 2 * 30).setTransferMode(AudioTrack.MODE_STREAM).build();
                        calan = t;
                        t.play();
                        d.basladi(no);
                    }
                    short[] p = new short[x.length + sr / 8];   // cümle arasında kısa nefes
                    for (int i = 0; i < x.length; i++) p[i] = (short) (Math.max(-1f, Math.min(1f, x[i])) * 32767);
                    int y = 0;
                    while (y < p.length && gecerli == no) {
                        int n = t.write(p, y, Math.min(4096, p.length - y));
                        if (n < 0) throw new IllegalStateException("ses yazılamadı " + n);
                        y += n; yazilan += n;
                    }
                }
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
