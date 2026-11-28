package com.shivarghya.dialer;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;

/** Speaks the scam warning aloud (English, Bengali or Hindi). */
final class Speaker {
    private Speaker() {}

    private static TextToSpeech tts;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static String text(String lang, long paise) {
        long r = Math.max(0, paise / 100);
        String amt = r > 0 ? Long.toString(r) : "";
        switch (lang) {
            case "bn":
                return "সাবধান! টাকার মেসেজটি ভুয়ো। কেউ মিথ্যে মেসেজ পাঠিয়েছে যে " + amt + " টাকা জমা হয়েছে। "
                        + "এটা প্রতারণা। কাউকে টাকা ফেরত পাঠাবেন না। নম্বরটি ব্লক করা হয়েছে।";
            case "hi":
                return "सावधान! पैसे का यह मैसेज नकली है। किसी ने झूठा मैसेज भेजा है कि " + amt + " रुपये जमा हुए हैं। "
                        + "यह धोखा है। किसी को पैसे वापस मत भेजिए। नंबर ब्लॉक कर दिया गया है।";
            default:
                return "Warning! Fake money message. Someone sent a fake message saying " + amt + " rupees credited. "
                        + "This is a scam. Do not send any money back. The number is blocked.";
        }
    }

    static void warn(Context c, String lang, long paise) {
        say(c, lang, text(lang, paise));
    }

    static void say(Context c, String lang, String text) {
        final Context app = c.getApplicationContext();
        MAIN.post(() -> start(app, lang, text));
    }

    private static Locale locale(String lang) {
        switch (lang) {
            case "bn": return new Locale("bn", "IN");
            case "hi": return new Locale("hi", "IN");
            default: return new Locale("en", "IN");
        }
    }

    private static void start(Context app, String lang, String text) {
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (RuntimeException ignored) {
            }
            tts = null;
        }
        final TextToSpeech[] holder = new TextToSpeech[1];
        holder[0] = new TextToSpeech(app, status -> {
            TextToSpeech t = holder[0];
            if (t == null || status != TextToSpeech.SUCCESS) return;
            String say = text;
            int r = t.setLanguage(locale(lang));
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                // Bengali / Hindi voice not installed: fall back to English.
                t.setLanguage(new Locale("en", "IN"));
                if (!"en".equals(lang)) say = text("en", 0).replace("saying  rupees", "saying money was");
            }
            t.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            t.setSpeechRate(0.9f);
            t.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String id) {
                }

                @Override
                public void onDone(String id) {
                    MAIN.postDelayed(() -> stop(t), 500);
                }

                @Override
                public void onError(String id) {
                    MAIN.post(() -> stop(t));
                }
            });
            t.speak(say, TextToSpeech.QUEUE_FLUSH, new Bundle(), "warn");
            t.speak(say, TextToSpeech.QUEUE_ADD, new Bundle(), "warn2");   // said twice so it is not missed
        });
        tts = holder[0];
    }

    private static void stop(TextToSpeech t) {
        if (t != tts) return;
        if (t.isSpeaking()) return;
        try {
            t.shutdown();
        } catch (RuntimeException ignored) {
        }
        tts = null;
    }
}
