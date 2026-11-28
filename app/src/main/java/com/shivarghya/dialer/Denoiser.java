package com.shivarghya.dialer;

/**
 * Noise remover for call recordings. Pure Java (no Android), so it is unit-tested off the phone.
 *
 * 1. High-pass filter at 100 Hz: removes truck-engine / road rumble (the voice is above it).
 * 2. Spectral noise suppression: the sound is split into 256 frequency bands every 16 ms.
 *    In each band the steady background noise level is tracked (it is the quietest the band gets),
 *    and the band is turned down by how much it is noise (Wiener gain, "decision-directed").
 *    Voice, which rises well above the noise, passes through; fan / traffic / wind hiss is cut
 *    by up to ~16 dB. A floor on the gain keeps the result natural (no "underwater" sound).
 * 3. Soft limiter: no clipping.
 *
 * Works on blocks of {@link #HOP} samples at {@link #RATE} Hz; output is delayed by HOP samples.
 */
final class Denoiser {
    static final int RATE = 16000;
    static final int N = 512;          // 32 ms window
    static final int HOP = N / 2;      // 16 ms step
    private static final int BINS = N / 2 + 1;

    private final float floorGain;
    private final boolean enabled;

    // high-pass biquad
    private final float b0, b1, b2, a1, a2;
    private float x1, x2, y1, y2;

    private final float[] win = new float[N];
    private final float[] inBuf = new float[N];
    private final float[] outBuf = new float[N];
    private final float[] re = new float[N], im = new float[N];
    private final float[] noise = new float[BINS];
    private final float[] smoothP = new float[BINS];
    private final float[] prevGain = new float[BINS];
    private final float[] prevPost = new float[BINS];
    private int frames;

    /** @param strength 0 = off (filter + limiter only), 1 = normal, 2 = strong */
    Denoiser(int strength) {
        enabled = strength > 0;
        floorGain = strength >= 2 ? 0.10f : 0.18f;
        // sqrt-Hann: analysis × synthesis = Hann, which sums to 1 at 50 % overlap
        for (int i = 0; i < N; i++) win[i] = (float) Math.sqrt(0.5 - 0.5 * Math.cos(2 * Math.PI * i / N));
        // 2nd-order Butterworth high-pass, 100 Hz
        double w0 = 2 * Math.PI * 100.0 / RATE, cos = Math.cos(w0), alpha = Math.sin(w0) / (2 * Math.sqrt(0.5));
        double a0 = 1 + alpha;
        b0 = (float) ((1 + cos) / 2 / a0);
        b1 = (float) (-(1 + cos) / a0);
        b2 = b0;
        a1 = (float) (-2 * cos / a0);
        a2 = (float) ((1 - alpha) / a0);
        for (int k = 0; k < BINS; k++) prevGain[k] = 1f;
    }

    /** The rumble filter alone (used by tests to build a reference). */
    float highPass(float x) {
        float y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
        x2 = x1;
        x1 = x;
        y2 = y1;
        y1 = y;
        return y;
    }

    /** Process exactly HOP samples in place (16-bit PCM). */
    void process(short[] pcm, int off) {
        // shift input, high-pass the new samples into the end
        System.arraycopy(inBuf, HOP, inBuf, 0, N - HOP);
        for (int i = 0; i < HOP; i++) {
            inBuf[N - HOP + i] = highPass(pcm[off + i] / 32768f);
        }

        for (int i = 0; i < N; i++) {
            re[i] = inBuf[i] * win[i];
            im[i] = 0f;
        }
        fft(re, im, false);
        if (enabled) suppress();
        fft(re, im, true);

        // overlap-add
        System.arraycopy(outBuf, HOP, outBuf, 0, N - HOP);
        for (int i = N - HOP; i < N; i++) outBuf[i] = 0f;
        for (int i = 0; i < N; i++) outBuf[i] += re[i] * win[i];

        for (int i = 0; i < HOP; i++) {
            float v = limit(outBuf[i]);
            pcm[off + i] = (short) Math.max(-32768, Math.min(32767, Math.round(v * 32767f)));
        }
        frames++;
    }

    private void suppress() {
        final int warmup = 12;                       // ~0.2 s to learn the noise
        for (int k = 0; k < BINS; k++) {
            int j = k;                                 // real FFT: bins 0..N/2 (mirror handled below)
            float p = re[j] * re[j] + im[j] * im[j];
            smoothP[k] = frames == 0 ? p : 0.7f * smoothP[k] + 0.3f * p;
            if (frames < warmup) {
                noise[k] = frames == 0 ? smoothP[k] : noise[k] + (smoothP[k] - noise[k]) / (frames + 1);
            } else if (smoothP[k] < noise[k]) {
                noise[k] = 0.85f * noise[k] + 0.15f * smoothP[k];   // fall quickly to the quiet level
            } else {
                noise[k] *= 1.006f;                                  // rise slowly (≈1.6 dB/s)
            }
            float n = Math.max(noise[k], 1e-10f);
            float post = p / n;
            float prio = 0.96f * prevGain[k] * prevGain[k] * prevPost[k] + 0.04f * Math.max(post - 1f, 0f);
            float g = prio / (1f + prio);
            if (g < floorGain) g = floorGain;
            if (frames < warmup) g = Math.max(g, 0.6f);
            prevGain[k] = g;
            prevPost[k] = post;
            re[j] *= g;
            im[j] *= g;
            if (j != 0 && j != N / 2) {             // mirror bin
                re[N - j] *= g;
                im[N - j] *= g;
            }
        }
    }

    private static float limit(float v) {
        float a = Math.abs(v);
        if (a <= 0.8f) return v;
        float s = 0.8f + 0.2f * (float) Math.tanh((a - 0.8f) / 0.2f);
        return Math.copySign(s, v);
    }

    /** In-place radix-2 complex FFT; inverse includes the 1/N scale. */
    static void fft(float[] re, float[] im, boolean inverse) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                float t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = 2 * Math.PI / len * (inverse ? 1 : -1);
            float wr = (float) Math.cos(ang), wi = (float) Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                float cr = 1f, ci = 0f;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = a + len / 2;
                    float xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr;
                    im[b] = im[a] - xi;
                    re[a] += xr;
                    im[a] += xi;
                    float t = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = t;
                }
            }
        }
        if (inverse) for (int i = 0; i < n; i++) {
            re[i] /= n;
            im[i] /= n;
        }
    }
}
