package com.shivarghya.dialer;

import java.util.Random;

/** Checks the call-recording noise remover on synthetic "voice + truck + hiss" audio. */
public class DenoiserTest {
    static final int R = Denoiser.RATE;

    static float[] run(Denoiser d, float[] in) {
        short[] pcm = new short[in.length];
        for (int i = 0; i < in.length; i++) pcm[i] = (short) Math.round(Math.max(-1, Math.min(1, in[i])) * 32767);
        for (int off = 0; off + Denoiser.HOP <= pcm.length; off += Denoiser.HOP) d.process(pcm, off);
        float[] out = new float[in.length];
        for (int i = 0; i < in.length; i++) out[i] = pcm[i] / 32768f;
        return out;
    }

    static float[] hp(float[] x) {
        Denoiser f = new Denoiser(0);
        float[] y = new float[x.length];
        for (int i = 0; i < x.length; i++) y[i] = f.highPass(x[i]);
        return y;
    }

    static double energy(float[] x, int from, int to) {
        double e = 0;
        for (int i = Math.max(0, from); i < Math.min(x.length, to); i++) e += x[i] * x[i];
        return e;
    }

    /** SNR of `out` against reference `ref`, best gain-matched, with out delayed by `lag`. */
    static double snr(float[] ref, float[] out, int lag, int from, int to) {
        double rr = 0, ro = 0;
        for (int i = from; i < to; i++) { rr += ref[i] * ref[i]; ro += ref[i] * out[i + lag]; }
        double g = ro / rr, err = 0, sig = 0;
        for (int i = from; i < to; i++) { double e = out[i + lag] - g * ref[i]; err += e * e; sig += (g * ref[i]) * (g * ref[i]); }
        return 10 * Math.log10(sig / err);
    }

    public static void main(String[] a) {
        int fails = 0;
        int n = R * 8;
        // "voice": harmonics of 130 Hz (up to 3.4 kHz) with syllable-rate swell, talking in bursts
        float[] voice = new float[n];
        Random rnd = new Random(7);
        for (int i = 0; i < n; i++) {
            double t = (double) i / R;
            boolean talking = (t > 1.5 && t < 3.5) || (t > 4.5 && t < 7.0);
            if (!talking) continue;
            double f0 = 130 + 20 * Math.sin(2 * Math.PI * 0.7 * t);
            double env = 0.5 + 0.5 * Math.sin(2 * Math.PI * 4 * t);
            double s = 0;
            for (int h = 1; h * 130 < 3400; h++) s += Math.sin(2 * Math.PI * f0 * h * t + h) / h;
            voice[i] = (float) (0.18 * env * s);
        }
        // noise: truck engine rumble (35 Hz + harmonics) + road hiss
        float[] noise = new float[n];
        for (int i = 0; i < n; i++) {
            double t = (double) i / R;
            double eng = 0.12 * Math.sin(2 * Math.PI * 35 * t) + 0.08 * Math.sin(2 * Math.PI * 70 * t) + 0.04 * Math.sin(2 * Math.PI * 105 * t);
            noise[i] = (float) (eng + 0.035 * rnd.nextGaussian());
        }
        float[] noisy = new float[n];
        for (int i = 0; i < n; i++) noisy[i] = voice[i] + noise[i];

        // 1. Pass-through check: a clean 1 kHz tone comes out unchanged (find the delay)
        float[] tone = new float[n];
        for (int i = 0; i < n; i++) tone[i] = (float) (0.3 * Math.sin(2 * Math.PI * 1000 * i / R));
        float[] tOut = run(new Denoiser(0), tone);
        int bestLag = 0; double best = -1e9;
        for (int lag = 0; lag <= Denoiser.N; lag++) {   // (a 1 kHz tone repeats every 16 samples; check the true delay below)
            double s = snr(hp(tone), tOut, lag, R, R * 2);
            if (s > best) { best = s; bestLag = lag; }
        }
        bestLag = Denoiser.HOP;
        best = snr(hp(tone), tOut, bestLag, R, R * 2);
        System.out.printf("pass-through: delay %d samples (%.1f ms), tone SNR %.1f dB%n", bestLag, bestLag * 1000.0 / R, best);
        if (best < 35) { fails++; System.out.println("FAIL pass-through not clean"); }

        // 2. Noise removal (strength 1 and 2)
        for (int strength = 1; strength <= 2; strength++) {
            float[] out = run(new Denoiser(strength), noisy);
            int lag = bestLag;
            // noise-only stretch 3.6–4.4 s: how much quieter
            double before = energy(noisy, (int) (3.6 * R), (int) (4.4 * R));
            double after = energy(out, (int) (3.6 * R) + lag, (int) (4.4 * R) + lag);
            double cut = 10 * Math.log10(before / after);
            // speech stretch 5–6.5 s: SNR improvement against the clean voice
            int s0 = 5 * R, s1 = (int) (6.5 * R);
            float[] ref = hp(voice);              // the voice as it should come out (rumble filter applied)
            double inSnr = snr(voice, noisy, 0, s0, s1);
            double outSnr = snr(ref, out, lag, s0, s1);
            // voice level kept?
            double keep = 10 * Math.log10(energy(out, s0 + lag, s1 + lag) / energy(voice, s0, s1));
            System.out.printf("strength %d: noise cut %.1f dB · voice SNR %.1f → %.1f dB (+%.1f) · voice level %.1f dB%n",
                    strength, cut, inSnr, outSnr, outSnr - inSnr, keep);
            if (cut < 10) { fails++; System.out.println("FAIL noise not reduced enough"); }
            if (outSnr - inSnr < 5) { fails++; System.out.println("FAIL voice not clearer"); }
            if (keep < -4) { fails++; System.out.println("FAIL voice too quiet"); }
        }
        // 3. Loud input does not clip
        float[] loud = new float[R];
        for (int i = 0; i < R; i++) loud[i] = (float) (0.99 * Math.sin(2 * Math.PI * 300 * i / R));
        float[] lo = run(new Denoiser(1), loud);
        float mx = 0; for (float v : lo) mx = Math.max(mx, Math.abs(v));
        System.out.printf("loud input peak out: %.3f%n", mx);
        if (mx > 1.0f) fails++;

        // 4. Speed: 1 hour of audio
        Denoiser d = new Denoiser(1);
        short[] blk = new short[Denoiser.HOP];
        long t0 = System.nanoTime();
        int blocks = R * 600 / Denoiser.HOP;
        for (int i = 0; i < blocks; i++) { for (int k = 0; k < blk.length; k++) blk[k] = (short) (rnd.nextGaussian() * 3000); d.process(blk, 0); }
        double secs = (System.nanoTime() - t0) / 1e9;
        System.out.printf("speed: 10 min of audio processed in %.2f s here%n", secs);

        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
