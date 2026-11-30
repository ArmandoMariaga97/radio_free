package co.radiofree.tv;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Reproductor de radio por internet en formato AAC/AAC+ (ADTS).
 *
 * MediaPlayer tarda minutos en arrancar con streams de baja velocidad porque
 * intenta llenar un caché grande. Aquí se separa en dos hilos:
 *  - red: descarga, separa los cuadros ADTS y los guarda en una cola (~20 s);
 *  - audio: espera ~2 s de colchón, decodifica con MediaCodec y reproduce con
 *    AudioTrack. Si la red se corta un momento, sigue sonando con el colchón.
 */
final class AacStreamPlayer {

    interface Listener {
        void onPlaying();
        void onBuffering();
        void onError(Exception e);   // se llama una sola vez; luego el reproductor queda detenido
    }

    private static final String TAG = "RadioFree";
    private static final int QUEUE_FRAMES = 450;     // ~20 s a 64 kbps
    private static final int PREBUFFER_FRAMES = 40;  // ~2 s antes de empezar a sonar
    private static final int STALL_TIMEOUT_MS = 15000;

    private final String url;
    private final AudioAttributes attrs;
    private final Listener listener;
    private final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(QUEUE_FRAMES);

    private volatile boolean running;
    private volatile boolean errored;
    private volatile float volume = 1f;
    private volatile HttpURLConnection conn;
    private volatile boolean networkDone;
    private Thread netThread, audioThread;
    private AudioTrack track;

    AacStreamPlayer(String url, AudioAttributes attrs, Listener listener) {
        this.url = url;
        this.attrs = attrs;
        this.listener = listener;
    }

    void start() {
        running = true;
        netThread = new Thread(this::networkLoop, "radio-net");
        audioThread = new Thread(this::audioLoop, "radio-audio");
        netThread.start();
        audioThread.start();
    }

    void stop() {
        running = false;
        HttpURLConnection c = conn;
        if (c != null) try { c.disconnect(); } catch (Exception ignored) { }
        if (netThread != null) netThread.interrupt();
        if (audioThread != null) audioThread.interrupt();
    }

    void setVolume(float v) {
        volume = v;
        AudioTrack t = track;
        if (t != null) try { t.setVolume(v); } catch (Exception ignored) { }
    }

    private void fail(Exception e) {
        if (!running || errored) return;
        errored = true;
        running = false;
        stop();
        listener.onError(e);
    }

    // ---------- Hilo de red ----------

    private void networkLoop() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            conn = c;
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(10000);
            c.setReadTimeout(STALL_TIMEOUT_MS);
            c.setRequestProperty("User-Agent", "RadioFree/2.0 (Android)");
            int code = c.getResponseCode();
            Log.i(TAG, "HTTP " + code + " " + c.getContentType() + " " + c.getURL());
            if (code != 200) throw new IOException("HTTP " + code);
            InputStream in = new BufferedInputStream(c.getInputStream(), 16384);
            byte[] hdr = new byte[7];
            int synced = 0;
            long scanned = 0;
            while (running) {
                // Busca la palabra de sincronía ADTS (0xFFF)
                int b = in.read();
                if (b < 0) throw new IOException("Fin del stream");
                if (b != 0xFF) { if (++scanned > 65536 && synced == 0) throw new IOException("No es AAC"); continue; }
                int b2 = in.read();
                if (b2 < 0) throw new IOException("Fin del stream");
                if ((b2 & 0xF6) != 0xF0) { scanned++; continue; }
                hdr[0] = (byte) b; hdr[1] = (byte) b2;
                readFully(in, hdr, 2, 5);
                int frameLen = ((hdr[3] & 0x03) << 11) | ((hdr[4] & 0xFF) << 3) | ((hdr[5] & 0xE0) >> 5);
                if (frameLen < 7 || frameLen > 8192) { scanned += 7; continue; }
                byte[] frame = new byte[frameLen];
                System.arraycopy(hdr, 0, frame, 0, 7);
                readFully(in, frame, 7, frameLen - 7);
                synced++;
                // Si la cola está llena (no debería), se descarta lo más viejo.
                while (!queue.offer(frame)) queue.poll();
            }
        } catch (Exception e) {
            Log.w(TAG, "red: " + e);
            if (running) fail(e);
        } finally {
            networkDone = true;
            HttpURLConnection c = conn;
            if (c != null) try { c.disconnect(); } catch (Exception ignored) { }
        }
    }

    private static void readFully(InputStream in, byte[] buf, int off, int len) throws IOException {
        while (len > 0) {
            int n = in.read(buf, off, len);
            if (n < 0) throw new IOException("Fin del stream");
            off += n;
            len -= n;
        }
    }

    // ---------- Hilo de audio ----------

    private void audioLoop() {
        MediaCodec codec = null;
        try {
            // Colchón inicial
            if (!waitForFrames(PREBUFFER_FRAMES)) return;
            byte[] first = queue.peek();
            if (first == null) throw new IOException("Sin datos");
            int sfIndex = (first[2] & 0x3C) >> 2;
            int channels = ((first[2] & 0x01) << 2) | ((first[3] & 0xC0) >> 6);
            int sampleRate = sampleRate(sfIndex);
            int profile = (first[2] & 0xC0) >> 6;            // 1 = AAC-LC
            MediaFormat fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, Math.max(channels, 1));
            // AudioSpecificConfig: tipo de objeto (5 bits), frecuencia (4), canales (4)
            int asc = ((profile + 1) << 11) | (sfIndex << 7) | (channels << 3);
            fmt.setByteBuffer("csd-0", ByteBuffer.wrap(new byte[] { (byte) (asc >> 8), (byte) asc }));
            codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            codec.configure(fmt, null, null, 0);
            codec.start();
            Log.i(TAG, "decodificador " + codec.getName() + " sr=" + sampleRate + " ch=" + channels);

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean playingReported = false;
            boolean buffering = false;
            while (running) {
                // Entrada: siguiente cuadro de la cola
                int inIdx = codec.dequeueInputBuffer(10000);
                if (inIdx >= 0) {
                    byte[] frame = queue.poll(200, TimeUnit.MILLISECONDS);
                    if (frame == null) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0, 0);
                        // Se acabó el colchón: esperar a que la red se recupere
                        if (!buffering) { buffering = true; listener.onBuffering(); }
                        if (networkDone) throw new IOException("Conexión perdida");
                        if (!waitForFrames(PREBUFFER_FRAMES / 2)) return;
                        buffering = false;
                        listener.onPlaying();
                        continue;
                    }
                    // Se quita la cabecera ADTS (7 bytes, o 9 si trae CRC)
                    int hl = (frame[1] & 0x01) == 0 ? 9 : 7;
                    ByteBuffer ib = codec.getInputBuffer(inIdx);
                    ib.clear();
                    ib.put(frame, hl, frame.length - hl);
                    codec.queueInputBuffer(inIdx, 0, frame.length - hl, 0, 0);
                }
                // Salida: PCM al AudioTrack (write bloquea y marca el ritmo)
                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    createTrack(of.getInteger(MediaFormat.KEY_SAMPLE_RATE), of.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                } else if (outIdx >= 0) {
                    if (track == null) createTrack(sampleRate, Math.max(channels, 1));
                    ByteBuffer ob = codec.getOutputBuffer(outIdx);
                    if (info.size > 0 && ob != null) {
                        byte[] pcm = new byte[info.size];
                        ob.position(info.offset);
                        ob.get(pcm, 0, info.size);
                        int off = 0;
                        while (off < pcm.length && running) {
                            int n = track.write(pcm, off, pcm.length - off);
                            if (n < 0) throw new IOException("AudioTrack " + n);
                            off += n;
                        }
                        if (!playingReported) { playingReported = true; Log.i(TAG, "sonando"); listener.onPlaying(); }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                }
            }
        } catch (InterruptedException ignored) {
            // detenido
        } catch (Exception e) {
            Log.w(TAG, "audio: " + e);
            fail(e);
        } finally {
            if (codec != null) try { codec.stop(); } catch (Exception ignored) { }
            if (codec != null) try { codec.release(); } catch (Exception ignored) { }
            AudioTrack t = track;
            track = null;
            if (t != null) {
                try { t.pause(); t.flush(); } catch (Exception ignored) { }
                t.release();
            }
        }
    }

    /** Espera a tener n cuadros en cola. Devuelve false si se detuvo; error si la red no responde. */
    private boolean waitForFrames(int n) throws Exception {
        long deadline = System.currentTimeMillis() + STALL_TIMEOUT_MS;
        while (running && queue.size() < n) {
            if (networkDone) throw new IOException("Conexión perdida");
            if (System.currentTimeMillis() > deadline) throw new IOException("La emisora no responde");
            Thread.sleep(50);
        }
        return running;
    }

    private void createTrack(int sampleRate, int channels) {
        AudioTrack old = track;
        if (old != null) { try { old.stop(); } catch (Exception ignored) { } old.release(); }
        int mask = channels >= 2 ? AudioFormat.CHANNEL_OUT_STEREO : AudioFormat.CHANNEL_OUT_MONO;
        AudioFormat af = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(mask).build();
        int min = AudioTrack.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT);
        int size = Math.max(min * 4, sampleRate * (channels >= 2 ? 4 : 2) / 2); // ~0,5 s
        AudioTrack t = new AudioTrack(attrs, af, size, AudioTrack.MODE_STREAM, android.media.AudioManager.AUDIO_SESSION_ID_GENERATE);
        t.setVolume(volume);
        t.play();
        track = t;
    }

    private static int sampleRate(int idx) {
        int[] rates = { 96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350 };
        return idx >= 0 && idx < rates.length ? rates[idx] : 44100;
    }
}
