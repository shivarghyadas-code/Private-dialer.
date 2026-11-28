package com.shivarghya.dialer;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;

import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Microphone → (phone's own noise suppressor + auto gain, where available)
 * → {@link Denoiser} (rumble filter + spectral noise removal) → AAC .m4a file.
 */
final class CleanRecorder {
    private static final int RATE = Denoiser.RATE;

    private final Denoiser den;
    private AudioRecord ar;
    private NoiseSuppressor ns;
    private AutomaticGainControl agc;
    private MediaCodec enc;
    private MediaMuxer mux;
    private int track = -1;
    private boolean muxStarted;
    private Thread thread;
    private volatile boolean run, failed;
    private volatile int peak;
    private long samples;

    CleanRecorder(int strength) {
        den = new Denoiser(strength);
    }

    void start(FileDescriptor fd) throws IOException {
        try {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            ar = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, Denoiser.HOP * 2 * 16));
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("microphone not available");
            try {
                if (NoiseSuppressor.isAvailable()) {
                    ns = NoiseSuppressor.create(ar.getAudioSessionId());
                    if (ns != null) ns.setEnabled(true);
                }
            } catch (RuntimeException ignored) {
            }
            try {
                if (AutomaticGainControl.isAvailable()) {
                    agc = AutomaticGainControl.create(ar.getAudioSessionId());
                    if (agc != null) agc.setEnabled(true);
                }
            } catch (RuntimeException ignored) {
            }

            MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1);
            f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            f.setInteger(MediaFormat.KEY_BIT_RATE, 48000);
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();
            mux = new MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            ar.startRecording();
            run = true;
            thread = new Thread(this::loop, "call-recorder");
            thread.start();
        } catch (IOException | RuntimeException e) {
            releaseAll();
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
    }

    /** Loudest raw sample since the last call (0 = silence). */
    int takePeak() {
        int p = peak;
        peak = 0;
        return p;
    }

    private void loop() {
        short[] blk = new short[Denoiser.HOP];
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        try {
            while (run) {
                int got = 0;
                while (got < blk.length && run) {
                    int r = ar.read(blk, got, blk.length - got);
                    if (r < 0) throw new IOException("read error " + r);
                    got += r;
                }
                if (got < blk.length) break;
                int p = 0;
                for (short s : blk) p = Math.max(p, Math.abs((int) s));
                if (p > peak) peak = p;
                den.process(blk, 0);
                feed(blk, info);
            }
            endStream(info);
        } catch (Exception e) {
            failed = true;
        }
    }

    private void feed(short[] pcm, MediaCodec.BufferInfo info) {
        int idx;
        int guard = 0;
        while ((idx = enc.dequeueInputBuffer(10_000)) < 0) {
            drain(info, false);
            if (++guard > 500) throw new IllegalStateException("encoder stuck");
        }
        ByteBuffer b = enc.getInputBuffer(idx);
        b.clear();
        b.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm);
        enc.queueInputBuffer(idx, 0, pcm.length * 2, samples * 1_000_000L / RATE, 0);
        samples += pcm.length;
        drain(info, false);
    }

    private void endStream(MediaCodec.BufferInfo info) {
        int idx;
        int guard = 0;
        while ((idx = enc.dequeueInputBuffer(10_000)) < 0) {
            drain(info, false);
            if (++guard > 200) return;
        }
        enc.queueInputBuffer(idx, 0, 0, samples * 1_000_000L / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
        drain(info, true);
    }

    private void drain(MediaCodec.BufferInfo info, boolean untilEnd) {
        int idle = 0;
        while (true) {
            int o = enc.dequeueOutputBuffer(info, untilEnd ? 10_000 : 0);
            if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!untilEnd || ++idle > 300) return;
            } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (!muxStarted) {
                    track = mux.addTrack(enc.getOutputFormat());
                    mux.start();
                    muxStarted = true;
                }
            } else if (o >= 0) {
                ByteBuffer ob = enc.getOutputBuffer(o);
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
                if (info.size > 0 && muxStarted && ob != null) {
                    ob.position(info.offset);
                    ob.limit(info.offset + info.size);
                    mux.writeSampleData(track, ob, info);
                }
                enc.releaseOutputBuffer(o, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
            }
        }
    }

    /** Stops and finishes the file. Returns true if a playable recording was written. */
    boolean stop() {
        run = false;
        if (thread != null) {
            try {
                thread.join(4000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        boolean ok = muxStarted && samples > RATE / 2 && !failed;
        releaseAll();
        return ok;
    }

    private void releaseAll() {
        try {
            if (ar != null) {
                try {
                    ar.stop();
                } catch (RuntimeException ignored) {
                }
                ar.release();
            }
        } catch (RuntimeException ignored) {
        }
        ar = null;
        try {
            if (ns != null) ns.release();
            if (agc != null) agc.release();
        } catch (RuntimeException ignored) {
        }
        ns = null;
        agc = null;
        try {
            if (enc != null) {
                try {
                    enc.stop();
                } catch (RuntimeException ignored) {
                }
                enc.release();
            }
        } catch (RuntimeException ignored) {
        }
        enc = null;
        try {
            if (mux != null) {
                if (muxStarted) {
                    try {
                        mux.stop();
                    } catch (RuntimeException ignored) {
                    }
                }
                mux.release();
            }
        } catch (RuntimeException ignored) {
        }
        mux = null;
    }
}
