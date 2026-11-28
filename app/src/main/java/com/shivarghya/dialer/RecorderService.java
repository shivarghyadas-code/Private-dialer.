package com.shivarghya.dialer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.Settings;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Records a call quietly in the background (no beep, the call is not touched).
 * Saved as .m4a in Recordings/Call Recordings (Music/Call Recordings on Android 10–11).
 *
 * Android does not let ordinary apps record the phone line, so this records the microphone:
 * the father's voice is always clear, the other person is clear on speaker.
 * During a call Android gives apps silence unless the "recording helper" accessibility
 * service (RecordHelper) is turned on.
 */
public class RecorderService extends Service {
    static final String FOLDER = "Call Recordings";
    private static final String CH = "recording";
    private static final int NID = 3;

    static volatile boolean running;
    static volatile long startedAt;
    /** Recording is on but only silence is coming in (helper off / phone blocks it). */
    static volatile boolean silent;
    private static RecorderService instance;

    private MediaRecorder rec;
    private CleanRecorder clean;
    private ParcelFileDescriptor pfd;
    private Uri uri;
    private final Handler h = new Handler(Looper.getMainLooper());
    private int ticks, loudTicks;

    static boolean canRecord(Context c) {
        return c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** Returns false if it could not start (no microphone permission / Android refused). */
    static boolean start(Context c, String number) {
        if (running) return true;
        if (!canRecord(c)) return false;
        Intent i = new Intent(c, RecorderService.class).putExtra("number", number);
        try {
            c.startForegroundService(i);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static void stop() {
        RecorderService s = instance;
        if (s != null) {
            s.finish();
            s.stopForeground(STOP_FOREGROUND_REMOVE);
            s.stopSelf();
        }
    }

    static boolean helperOn(Context c) {
        try {
            String s = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return s != null && s.contains(c.getPackageName() + "/");
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        instance = this;
        goForeground();
        if (running) return START_NOT_STICKY;
        String number = intent == null ? null : intent.getStringExtra("number");
        if (!begin(number)) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void goForeground() {
        Notification n = notification();
        try {
            startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } catch (RuntimeException e) {
            startForeground(NID, n);
        }
    }

    @Override
    public void onDestroy() {
        finish();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH, "Call recording", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        PendingIntent open = PendingIntent.getActivity(this, 40,
                new Intent(this, CallActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat_call)
                .setContentTitle("Recording call")
                .setContentText("Tap to open the call screen")
                .setColor(Ui.RED)
                .setOngoing(true)
                .setContentIntent(open)
                .build();
    }

    private static String safe(String s) {
        return s.replaceAll("[\\\\/:*?\"<>|]", " ").replaceAll("\\s+", " ").trim();
    }

    private boolean begin(String number) {
        ContentResolver cr = getContentResolver();
        try {
            String who = number == null ? "Private number" : Contacts.name(this, number);
            String when = new SimpleDateFormat("dd-MM-yyyy hh.mm a", Locale.ENGLISH).format(new Date());
            ContentValues v = new ContentValues();
            v.put(MediaStore.Audio.Media.DISPLAY_NAME, safe(who + " " + when) + ".m4a");
            v.put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4");
            v.put(MediaStore.Audio.Media.TITLE, safe("Call · " + who + " · " + when));
            String top = Build.VERSION.SDK_INT >= 31 ? Environment.DIRECTORY_RECORDINGS : Environment.DIRECTORY_MUSIC;
            v.put(MediaStore.Audio.Media.RELATIVE_PATH, top + "/" + FOLDER);
            v.put(MediaStore.Audio.Media.IS_PENDING, 1);
            Uri coll = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            uri = cr.insert(coll, v);
            if (uri == null) return false;
            pfd = cr.openFileDescriptor(uri, "w");
            if (pfd == null) return false;

            if (CallAudio.prefs(this).getBoolean(CallAudio.K_CLEAN_REC, true)) {
                // Noise-cleaned recording (rumble filter + background-noise removal)
                try {
                    CleanRecorder cleaner = new CleanRecorder(1);
                    cleaner.start(pfd.getFileDescriptor());
                    clean = cleaner;
                    startedOk();
                    return true;
                } catch (java.io.IOException | RuntimeException e) {
                    clean = null;    // fall back to the plain recorder below
                }
            }
            rec = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(this) : newRecorderOld();
            rec.setAudioSource(MediaRecorder.AudioSource.MIC);
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            rec.setAudioChannels(1);
            rec.setAudioSamplingRate(44100);
            rec.setAudioEncodingBitRate(96000);
            rec.setOutputFile(pfd.getFileDescriptor());
            rec.prepare();
            rec.start();
            startedOk();
            return true;
        } catch (RuntimeException | java.io.IOException e) {
            cleanupFailed();
            return false;
        }
    }

    private void startedOk() {
        running = true;
        silent = false;
        startedAt = System.currentTimeMillis();
        ticks = 0;
        loudTicks = 0;
        h.postDelayed(this::poll, 1000);
        CallManager.changed();
    }

    @SuppressWarnings("deprecation")
    private static MediaRecorder newRecorderOld() {
        return new MediaRecorder();
    }

    /** Watch the input level: if it stays at zero, Android is feeding silence. */
    private void poll() {
        if (!running || (rec == null && clean == null)) return;
        try {
            int amp = clean != null ? clean.takePeak() : rec.getMaxAmplitude();
            ticks++;
            if (amp > 0) loudTicks++;
            boolean nowSilent = ticks >= 5 && loudTicks == 0;
            if (nowSilent != silent) {
                silent = nowSilent;
                CallManager.changed();
            }
        } catch (RuntimeException ignored) {
        }
        h.postDelayed(this::poll, 1000);
    }

    private synchronized void finish() {
        h.removeCallbacksAndMessages(null);
        if (rec == null && clean == null) return;
        boolean ok = true;
        if (clean != null) {
            ok = clean.stop();
            clean = null;
        } else {
            try {
                rec.stop();
            } catch (RuntimeException e) {
                ok = false;           // stopped too soon: nothing was recorded
            }
            try {
                rec.release();
            } catch (RuntimeException ignored) {
            }
            rec = null;
        }
        closePfd();
        if (uri != null) {
            try {
                if (ok) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Audio.Media.IS_PENDING, 0);
                    getContentResolver().update(uri, v, null, null);
                } else {
                    getContentResolver().delete(uri, null, null);
                }
            } catch (RuntimeException ignored) {
            }
        }
        uri = null;
        running = false;
        silent = false;
        CallManager.changed();
    }

    private void cleanupFailed() {
        try {
            if (rec != null) rec.release();
        } catch (RuntimeException ignored) {
        }
        rec = null;
        closePfd();
        if (uri != null) {
            try {
                getContentResolver().delete(uri, null, null);
            } catch (RuntimeException ignored) {
            }
        }
        uri = null;
        running = false;
    }

    private void closePfd() {
        if (pfd != null) {
            try {
                pfd.close();
            } catch (java.io.IOException ignored) {
            }
            pfd = null;
        }
    }
}
