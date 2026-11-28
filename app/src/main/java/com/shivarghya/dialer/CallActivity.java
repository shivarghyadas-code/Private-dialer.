package com.shivarghya.dialer;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.telecom.Call;
import android.telecom.DisconnectCause;
import android.telecom.PhoneAccountHandle;
import android.telecom.VideoProfile;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** The call screen: incoming (Answer / Decline), calling, talking (mute, speaker, keypad, hold, record, loud). */
public class CallActivity extends Activity {

    /** True while this screen is on top, so the incoming-call notification doesn't cover it. */
    static volatile boolean visible;

    private static final int TOP = 0xFF0F4250, BOTTOM = 0xFF06161D, DANGER_TOP = 0xFF5A1414;
    private static final int GLASS = 0x24FFFFFF, GLASS_ON = 0xFFFFFFFF, SOFT = 0xB3FFFFFF;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable listener = this::refresh;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            h.postDelayed(this, 1000);
        }
    };

    private Call call;
    private View rootBg;
    private TextView chip, recChip, stateView, nameView, numberView, warnView, dtmfView, otherText, recInfo, blockLink;
    private FrameLayout avatarBox;
    private View ring1, ring2;
    private LinearLayout warnBox, incomingBox, controls, simBox, dtmfBox, otherBox;
    private Round mute, speaker, keypad, hold, record, loud, end;
    private Button blockBtn;
    private boolean finishing, danger;
    // Locked-phone ("pocket") mode: iPhone-style slide to answer, volume button declines
    private LinearLayout lockedBox;
    private FrameLayout slideTrack, knob;
    private TextView slideText;
    private float downX;
    private boolean lockedShown;
    private ValueAnimator shimmer;
    private PowerManager.WakeLock prox;
    private String avatarFor;
    private ValueAnimator pulse;
    private Call simFor;
    private static final int REQ_MIC = 7;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(TOP);
        getWindow().setNavigationBarColor(BOTTOM);
        build();
        handleAnswer(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAnswer(intent);
    }

    private void handleAnswer(Intent i) {
        if (i != null && i.getBooleanExtra("answer", false)) {
            i.removeExtra("answer");
            Call r = CallManager.ringing();
            if (r != null) r.answer(VideoProfile.STATE_AUDIO_ONLY);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        Notif.updateCalls(this);
        CallManager.listen(listener);
        h.removeCallbacks(tick);
        h.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        Notif.updateCalls(this);
        CallManager.unlisten(listener);
        h.removeCallbacks(tick);
    }

    @Override
    protected void onDestroy() {
        proximity(false);
        stopPulse();
        stopShimmer();
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        moveTaskToBack(true);     // the call keeps going; tap the notification to come back
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    // ================================================================ layout

    /** A round button with an icon and a label under it. */
    private final class Round {
        final LinearLayout root;
        final TextView circle, label;
        final int bg;
        final int sizePx;

        Round(String icon, String text, int sizeDp, int bg, Runnable click) {
            this.bg = bg;
            sizePx = dp(sizeDp);
            root = new LinearLayout(CallActivity.this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setGravity(Gravity.CENTER_HORIZONTAL);
            circle = new TextView(CallActivity.this);
            circle.setText(icon);
            circle.setGravity(Gravity.CENTER);
            circle.setTextSize(sizeDp * 0.36f);
            circle.setTextColor(Color.WHITE);
            setBg(bg);
            circle.setOnClickListener(v -> click.run());
            root.addView(circle, new LinearLayout.LayoutParams(sizePx, sizePx));
            label = Ui.text(CallActivity.this, text, 13, SOFT);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, dp(6), 0, 0);
            root.addView(label, new LinearLayout.LayoutParams(-2, -2));
        }

        void setBg(int color) {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(color);
            circle.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x33FFFFFF), g, null));
        }

        void on(boolean active) {
            setBg(active ? GLASS_ON : bg);
            circle.setTextColor(active ? TOP : Color.WHITE);
        }

        void enabled(boolean e) {
            root.setAlpha(e ? 1f : 0.35f);
            circle.setEnabled(e);
        }
    }

    private Round iconRound(int iconRes, String text, int sizeDp, int bg, Runnable click) {
        Round r = new Round("", text, sizeDp, bg, click);
        // Put a white vector icon on top of the circle.
        FrameLayout f = new FrameLayout(this);
        r.root.removeView(r.circle);
        f.addView(r.circle, new FrameLayout.LayoutParams(r.sizePx, r.sizePx));
        ImageView img = new ImageView(this);
        img.setImageResource(iconRes);
        img.setColorFilter(Color.WHITE);
        int pad = Math.round(r.sizePx * 0.28f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(r.sizePx - 2 * pad, r.sizePx - 2 * pad, Gravity.CENTER);
        img.setClickable(false);
        f.addView(img, lp);
        r.root.addView(f, 0, new LinearLayout.LayoutParams(r.sizePx, r.sizePx));
        return r;
    }

    private void build() {
        FrameLayout frame = new FrameLayout(this);
        rootBg = frame;
        setGradient(false);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        frame.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(22), dp(28), dp(22), dp(26));
        scroll.addView(root, new ViewGroup.LayoutParams(-1, -1));

        // Top chips: "Incoming call · SIM 1" and "● REC 00:42"
        LinearLayout chips = new LinearLayout(this);
        chips.setGravity(Gravity.CENTER);
        chip = pill("", GLASS, Color.WHITE);
        chips.addView(chip);
        recChip = pill("", 0xFFD32F2F, Color.WHITE);
        recChip.setVisibility(View.GONE);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
        rl.setMargins(dp(8), 0, 0, 0);
        chips.addView(recChip, rl);
        root.addView(chips);

        // Avatar with two pulsing rings
        avatarBox = new FrameLayout(this);
        int box = dp(190);
        ring1 = ring();
        ring2 = ring();
        avatarBox.addView(ring1, new FrameLayout.LayoutParams(dp(130), dp(130), Gravity.CENTER));
        avatarBox.addView(ring2, new FrameLayout.LayoutParams(dp(130), dp(130), Gravity.CENTER));
        root.addView(avatarBox, Ui.margins(this, box, box, 0, 8, 0, 0));

        nameView = Ui.bold(this, "", 32, Color.WHITE);
        nameView.setGravity(Gravity.CENTER);
        nameView.setMaxLines(2);
        root.addView(nameView);
        numberView = Ui.text(this, "", 18, SOFT);
        numberView.setGravity(Gravity.CENTER);
        numberView.setLetterSpacing(0.04f);
        root.addView(numberView, Ui.margins(this, -2, -2, 0, 4, 0, 0));
        stateView = Ui.text(this, "", 17, 0xFF80CBC4);
        stateView.setGravity(Gravity.CENTER);
        stateView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        root.addView(stateView, Ui.margins(this, -2, -2, 0, 10, 0, 0));

        warnBox = new LinearLayout(this);
        warnBox.setOrientation(LinearLayout.VERTICAL);
        warnBox.setBackground(Ui.round(0xFFD32F2F, dp(18)));
        warnBox.setPadding(dp(16), dp(14), dp(16), dp(14));
        warnView = Ui.bold(this, "", 17, Color.WHITE);
        warnBox.addView(warnView);
        warnBox.setVisibility(View.GONE);
        root.addView(warnBox, Ui.margins(this, -1, -2, 0, 18, 0, 0));

        View spacer = new View(this);
        root.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));

        // SIM chooser
        simBox = new LinearLayout(this);
        simBox.setOrientation(LinearLayout.VERTICAL);
        simBox.setVisibility(View.GONE);
        root.addView(simBox, Ui.margins(this, -1, -2, 0, 12, 0, 0));

        // Keypad for "press 1 for …"
        dtmfBox = new LinearLayout(this);
        dtmfBox.setOrientation(LinearLayout.VERTICAL);
        dtmfBox.setVisibility(View.GONE);
        dtmfView = Ui.bold(this, "", 26, Color.WHITE);
        dtmfView.setGravity(Gravity.CENTER);
        dtmfBox.addView(dtmfView, new LinearLayout.LayoutParams(-1, dp(40)));
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"};
        for (int r = 0; r < 4; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER);
            for (int k = 0; k < 3; k++) {
                final String key = keys[r * 3 + k];
                Round b = new Round(key, "", 62, GLASS, () -> dtmf(key.charAt(0)));
                b.circle.setTextSize(26);
                b.label.setVisibility(View.GONE);
                row.addView(b.root, cell());
            }
            dtmfBox.addView(row);
        }
        root.addView(dtmfBox, Ui.margins(this, -1, -2, 0, 12, 0, 0));

        // Another call on hold
        otherBox = new LinearLayout(this);
        otherBox.setGravity(Gravity.CENTER_VERTICAL);
        otherBox.setBackground(Ui.round(GLASS, dp(18)));
        otherBox.setPadding(dp(16), dp(10), dp(10), dp(10));
        otherText = Ui.text(this, "", 16, Color.WHITE);
        otherBox.addView(otherText, new LinearLayout.LayoutParams(0, -2, 1f));
        Button swap = Ui.button(this, "Switch", Ui.GREEN, Color.WHITE);
        swap.setOnClickListener(v -> {
            Call other = CallManager.secondary(call);
            if (other != null && CallManager.state(other) == Call.STATE_HOLDING) other.unhold();
        });
        otherBox.addView(swap);
        otherBox.setVisibility(View.GONE);
        root.addView(otherBox, Ui.margins(this, -1, -2, 0, 12, 0, 0));

        // In-call controls: 2 rows of round buttons
        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        mute = new Round("🎙", "Mute", 66, GLASS, () -> CallManager.setMuted(!CallManager.muted()));
        speaker = new Round("🔊", "Speaker", 66, GLASS, () -> CallManager.setSpeaker(!CallManager.onSpeaker()));
        keypad = new Round("⌨", "Keypad", 66, GLASS, () -> {
            dtmfBox.setVisibility(dtmfBox.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            refresh();
        });
        hold = new Round("⏸", "Hold", 66, GLASS, () -> {
            if (call == null) return;
            if (CallManager.state(call) == Call.STATE_HOLDING) call.unhold();
            else call.hold();
        });
        record = new Round("⏺", "Record", 66, GLASS, this::toggleRecord);
        loud = new Round("📢", "Loud", 66, GLASS, () -> {
            CallAudio.maxVolume(this, true);
            Toast.makeText(this, "Call volume at maximum", Toast.LENGTH_SHORT).show();
            h.postDelayed(this::refresh, 300);
        });
        LinearLayout r1 = new LinearLayout(this);
        r1.addView(mute.root, cell());
        r1.addView(speaker.root, cell());
        r1.addView(keypad.root, cell());
        LinearLayout r2 = new LinearLayout(this);
        r2.addView(hold.root, cell());
        r2.addView(record.root, cell());
        r2.addView(loud.root, cell());
        controls.addView(r1);
        controls.addView(r2, Ui.margins(this, -1, -2, 0, 14, 0, 0));
        recInfo = Ui.bold(this, "", 14, Color.WHITE);
        recInfo.setBackground(Ui.round(Ui.ORANGE, dp(14)));
        recInfo.setPadding(dp(14), dp(10), dp(14), dp(10));
        recInfo.setOnClickListener(v -> openAccessibility());
        recInfo.setVisibility(View.GONE);
        controls.addView(recInfo, Ui.margins(this, -1, -2, 0, 12, 0, 0));
        root.addView(controls, Ui.margins(this, -1, -2, 0, 12, 0, 0));

        // Incoming: big round Decline / Answer
        incomingBox = new LinearLayout(this);
        incomingBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout ans = new LinearLayout(this);
        ans.setGravity(Gravity.CENTER);
        Round decline = iconRound(R.drawable.ic_stat_end, "Decline", 80, 0xFFE53935, () -> {
            Call r = CallManager.ringing();
            if (r != null) r.reject(false, null);
        });
        Round answer = iconRound(R.drawable.ic_stat_call, "Answer", 80, 0xFF22B573, () -> {
            Call r = CallManager.ringing();
            if (r != null) r.answer(VideoProfile.STATE_AUDIO_ONLY);
        });
        decline.label.setTextSize(15);
        answer.label.setTextSize(15);
        ans.addView(decline.root, new LinearLayout.LayoutParams(0, -2, 1f));
        ans.addView(answer.root, new LinearLayout.LayoutParams(0, -2, 1f));
        incomingBox.addView(ans);
        blockLink = Ui.bold(this, "⛔  Block this number", 15, 0xFFFFCDD2);
        blockLink.setGravity(Gravity.CENTER);
        blockLink.setPadding(dp(12), dp(18), dp(12), dp(4));
        blockLink.setOnClickListener(v -> askBlock());
        incomingBox.addView(blockLink);
        root.addView(incomingBox, Ui.margins(this, -1, -2, 0, 16, 0, 0));

        // Locked phone: only "slide to answer" (no buttons a pocket can press by mistake)
        lockedBox = new LinearLayout(this);
        lockedBox.setOrientation(LinearLayout.VERTICAL);
        lockedBox.setGravity(Gravity.CENTER_HORIZONTAL);
        lockedBox.addView(buildSlider(), new LinearLayout.LayoutParams(-1, dp(80)));
        TextView hint = Ui.text(this, "Press a volume button to decline", 14, SOFT);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(14), 0, dp(4));
        lockedBox.addView(hint);
        lockedBox.setVisibility(View.GONE);
        root.addView(lockedBox, Ui.margins(this, -1, -2, 6, 16, 6, 0));
        // Gentle bounce on the Answer button
        answerBounce(answer.root);

        // End call + block (while talking)
        end = iconRound(R.drawable.ic_stat_end, "End call", 76, 0xFFE53935, () -> {
            if (call != null) call.disconnect();
        });
        root.addView(end.root, Ui.margins(this, -2, -2, 0, 22, 0, 0));
        blockBtn = Ui.button(this, "⛔  Block this number", GLASS, 0xFFFFCDD2);
        blockBtn.setOnClickListener(v -> askBlock());
        root.addView(blockBtn, Ui.margins(this, -1, dp(46), 20, 14, 20, 0));

        setContentView(frame);
    }

    private TextView pill(String s, int bg, int fg) {
        TextView t = Ui.bold(this, s, 13, fg);
        t.setBackground(Ui.round(bg, dp(16)));
        t.setPadding(dp(14), dp(6), dp(14), dp(6));
        return t;
    }

    /** iPhone-style track with a white knob you drag to the right. */
    private View buildSlider() {
        slideTrack = new FrameLayout(this);
        slideTrack.setBackground(Ui.round(0x2EFFFFFF, dp(40)));
        final int knobSize = dp(68), pad = dp(6);

        slideText = new TextView(this);
        slideText.setText("slide to answer");
        slideText.setTextSize(21);
        slideText.setTextColor(Color.WHITE);
        slideText.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        slideText.setGravity(Gravity.CENTER);
        slideText.setPadding(knobSize, 0, dp(10), 0);
        slideTrack.addView(slideText, new FrameLayout.LayoutParams(-1, -1));

        knob = new FrameLayout(this);
        GradientDrawable kg = new GradientDrawable();
        kg.setShape(GradientDrawable.OVAL);
        kg.setColor(Color.WHITE);
        knob.setBackground(kg);
        knob.setElevation(dp(4));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_stat_call);
        icon.setColorFilter(0xFF22B573);
        int ip = Math.round(knobSize * 0.24f);
        knob.addView(icon, new FrameLayout.LayoutParams(knobSize - 2 * ip, knobSize - 2 * ip, Gravity.CENTER));
        FrameLayout.LayoutParams kl = new FrameLayout.LayoutParams(knobSize, knobSize, Gravity.START | Gravity.CENTER_VERTICAL);
        kl.setMargins(pad, 0, 0, 0);
        slideTrack.addView(knob, kl);

        knob.setOnTouchListener((v, ev) -> {
            float max = Math.max(1, slideTrack.getWidth() - knobSize - 2 * pad);
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    v.animate().cancel();
                    v.getParent().requestDisallowInterceptTouchEvent(true);   // don't let the page scroll steal the slide
                    downX = ev.getRawX() - v.getTranslationX();
                    return true;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float x = Math.max(0, Math.min(max, ev.getRawX() - downX));
                    v.setTranslationX(x);
                    slideText.setAlpha(1f - Math.min(1f, x / (max * 0.6f)));
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (v.getTranslationX() >= max * 0.78f) {
                        v.animate().translationX(max).setDuration(90).start();
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                        Call r = CallManager.ringing();
                        if (r != null) r.answer(VideoProfile.STATE_AUDIO_ONLY);
                    } else {
                        v.animate().translationX(0).setDuration(260)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(1.2f)).start();
                        slideText.animate().alpha(1f).setDuration(260).start();
                    }
                    return true;
                default:
                    return false;
            }
        });
        return slideTrack;
    }

    /** The light sweeping across "slide to answer". */
    private void startShimmer() {
        if (shimmer != null) return;
        shimmer = ValueAnimator.ofFloat(0f, 1f);
        shimmer.setDuration(2200);
        shimmer.setRepeatCount(ValueAnimator.INFINITE);
        shimmer.addUpdateListener(an -> {
            float w = slideText.getWidth();
            if (w <= 0) return;
            float f = (float) an.getAnimatedValue();
            float x = -w * 0.5f + w * 1.5f * f;
            slideText.getPaint().setShader(new android.graphics.LinearGradient(x - w * 0.25f, 0, x + w * 0.25f, 0,
                    new int[]{0x80FFFFFF, 0xFFFFFFFF, 0x80FFFFFF}, null, android.graphics.Shader.TileMode.CLAMP));
            slideText.invalidate();
        });
        shimmer.start();
    }

    private void stopShimmer() {
        if (shimmer != null) {
            shimmer.cancel();
            shimmer = null;
        }
    }

    private View ring() {
        View v = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0x2280CBC4);
        g.setStroke(dp(2), 0x6680CBC4);
        v.setBackground(g);
        v.setAlpha(0f);
        return v;
    }

    private LinearLayout.LayoutParams cell() {
        return new LinearLayout.LayoutParams(0, -2, 1f);
    }

    private void setGradient(boolean warn) {
        danger = warn;
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{warn ? DANGER_TOP : TOP, BOTTOM});
        rootBg.setBackground(g);
        getWindow().setStatusBarColor(warn ? DANGER_TOP : TOP);
    }

    private void answerBounce(View v) {
        ValueAnimator a = ValueAnimator.ofFloat(1f, 1.08f);
        a.setDuration(700);
        a.setRepeatMode(ValueAnimator.REVERSE);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.addUpdateListener(an -> {
            float s = (float) an.getAnimatedValue();
            v.setScaleX(s);
            v.setScaleY(s);
        });
        a.start();
    }

    private void startPulse() {
        if (pulse != null) return;
        pulse = ValueAnimator.ofFloat(0f, 1f);
        pulse.setDuration(1800);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.setInterpolator(new AccelerateDecelerateInterpolator());
        pulse.addUpdateListener(an -> {
            float f = (float) an.getAnimatedValue();
            wave(ring1, f);
            wave(ring2, (f + 0.5f) % 1f);
        });
        pulse.start();
    }

    private static void wave(View r, float f) {
        float s = 1f + f * 0.42f;
        r.setScaleX(s);
        r.setScaleY(s);
        r.setAlpha(1f - f);
    }

    private void stopPulse() {
        if (pulse != null) {
            pulse.cancel();
            pulse = null;
        }
        ring1.setAlpha(0f);
        ring2.setAlpha(0f);
    }

    // ================================================================ state

    private void refresh() {
        Call c = CallManager.primary();
        if (c == null) {
            ended(call);
            return;
        }
        finishing = false;
        call = c;
        int s = CallManager.state(c);
        String num = CallManager.number(c);
        String saved = num == null ? null : Contacts.lookup(this, num);
        String name = num == null ? "Private number" : saved != null ? saved : Num.pretty(num);
        nameView.setText(name);
        numberView.setText(saved != null ? Num.pretty(num) : num == null ? "" : "Not in your contacts");

        String warn = Shield.warningFor(this, num);
        boolean isWarn = warn != null;
        if (isWarn != danger) setGradient(isWarn);
        String key = name + "|" + isWarn;
        if (!key.equals(avatarFor)) {
            avatarFor = key;
            if (avatarBox.getChildCount() > 2) avatarBox.removeViewAt(2);
            TextView av = Ui.avatar(this, name, isWarn, 116);
            av.setLayoutParams(new FrameLayout.LayoutParams(dp(116), dp(116), Gravity.CENTER));
            av.setElevation(dp(6));
            avatarBox.addView(av);
        }
        warnBox.setVisibility(isWarn ? View.VISIBLE : View.GONE);
        if (isWarn) warnView.setText("⚠  " + warn);

        boolean ringing = s == Call.STATE_RINGING;
        boolean talking = s == Call.STATE_ACTIVE || s == Call.STATE_HOLDING;
        boolean dialing = s == Call.STATE_DIALING || s == Call.STATE_CONNECTING || s == Call.STATE_NEW;
        boolean select = s == Call.STATE_SELECT_PHONE_ACCOUNT;

        String sim = simLabel(c);
        String top = ringing ? "📞  Incoming call" : dialing ? "📞  Calling" : talking ? "📞  On call" : "📞  Call";
        chip.setText(sim.isEmpty() ? top : top + "  ·  " + sim);
        stateView.setText(stateText(c, s));
        if (ringing || dialing) startPulse();
        else stopPulse();

        boolean locked = ringing && CallManager.phoneLocked(this)
                && CallAudio.prefs(this).getBoolean(CallAudio.K_LOCK_SLIDE, true);
        incomingBox.setVisibility(ringing && !locked ? View.VISIBLE : View.GONE);
        lockedBox.setVisibility(locked ? View.VISIBLE : View.GONE);
        if (locked && !lockedShown) {
            knob.setTranslationX(0);
            slideText.setAlpha(1f);
            startShimmer();
        } else if (!locked && lockedShown) {
            stopShimmer();
        }
        lockedShown = locked;
        end.root.setVisibility(ringing ? View.GONE : View.VISIBLE);
        controls.setVisibility(talking || dialing ? View.VISIBLE : View.GONE);
        if (!talking && !dialing) dtmfBox.setVisibility(View.GONE);
        boolean stranger = num != null && saved == null;
        blockLink.setVisibility(stranger ? View.VISIBLE : View.GONE);
        blockBtn.setVisibility(stranger && !ringing ? View.VISIBLE : View.GONE);

        hold.enabled(talking);
        hold.on(s == Call.STATE_HOLDING);
        hold.label.setText(s == Call.STATE_HOLDING ? "Resume" : "Hold");
        mute.on(CallManager.muted());
        mute.label.setText(CallManager.muted() ? "Muted" : "Mute");
        speaker.on(CallManager.onSpeaker());
        keypad.on(dtmfBox.getVisibility() == View.VISIBLE);
        loud.on(CallAudio.atMax(this));
        boolean canRec = talking || RecorderService.running;
        record.enabled(canRec);
        if (RecorderService.running) {
            String t = Ui.timer(System.currentTimeMillis() - RecorderService.startedAt);
            record.setBg(0xFFE53935);
            record.circle.setTextColor(Color.WHITE);
            record.circle.setText("⏹");
            record.label.setText("Stop " + t);
            recChip.setText("●  REC  " + t);
            recChip.setVisibility(View.VISIBLE);
        } else {
            record.on(false);
            record.circle.setText("⏺");
            record.label.setText("Record");
            recChip.setVisibility(View.GONE);
        }
        if (RecorderService.running && RecorderService.silent) {
            recInfo.setText("⚠  The recording is getting no sound. Tap here and turn on "
                    + "\"Private Dialer call recording\" in Accessibility.");
            recInfo.setVisibility(View.VISIBLE);
        } else {
            recInfo.setVisibility(View.GONE);
        }

        showSimChooser(select ? c : null);

        Call other = CallManager.secondary(c);
        if (other != null && !ringing) {
            String on = CallManager.number(other);
            otherText.setText((on == null ? "Private number" : Contacts.name(this, on))
                    + (CallManager.state(other) == Call.STATE_HOLDING ? "  ·  on hold" : ""));
            otherBox.setVisibility(View.VISIBLE);
        } else {
            otherBox.setVisibility(View.GONE);
        }

        proximity((talking || dialing) && !CallManager.onSpeaker() && !CallManager.onBluetooth()
                && dtmfBox.getVisibility() != View.VISIBLE && s != Call.STATE_HOLDING);
    }

    private String stateText(Call c, int s) {
        switch (s) {
            case Call.STATE_RINGING: return "is calling you…";
            case Call.STATE_NEW:
            case Call.STATE_DIALING:
            case Call.STATE_CONNECTING: return "Calling…";
            case Call.STATE_SELECT_PHONE_ACCOUNT: return "Choose a SIM";
            case Call.STATE_HOLDING: return "On hold";
            case Call.STATE_DISCONNECTING: return "Ending…";
            case Call.STATE_DISCONNECTED: return endedText(c);
            case Call.STATE_ACTIVE: {
                long t = c.getDetails().getConnectTimeMillis();
                return t > 0 ? Ui.timer(System.currentTimeMillis() - t) : "Connected";
            }
            default: return "";
        }
    }

    private String endedText(Call c) {
        try {
            DisconnectCause d = c == null ? null : c.getDetails().getDisconnectCause();
            if (d != null && d.getCode() == DisconnectCause.BUSY) return "Busy";
            if (d != null && d.getLabel() != null && d.getLabel().length() > 0) return d.getLabel().toString();
        } catch (RuntimeException ignored) {
        }
        return "Call ended";
    }

    private String simLabel(Call c) {
        try {
            List<PhoneAccountHandle> sims = Dial.sims(this);
            if (sims.size() < 2) return "";
            PhoneAccountHandle ph = c.getDetails().getAccountHandle();
            for (int i = 0; i < sims.size(); i++) if (sims.get(i).equals(ph)) return Dial.simLabel(this, ph, i);
        } catch (RuntimeException ignored) {
        }
        return "";
    }

    private void showSimChooser(Call c) {
        if (c == null) {
            simBox.setVisibility(View.GONE);
            simFor = null;
            return;
        }
        simBox.setVisibility(View.VISIBLE);
        if (simFor == c) return;
        simFor = c;
        simBox.removeAllViews();
        List<PhoneAccountHandle> sims = Dial.sims(this);
        for (int i = 0; i < sims.size(); i++) {
            final PhoneAccountHandle sim = sims.get(i);
            Button b = Ui.button(this, "📞  " + Dial.simLabel(this, sim, i), 0xFF22B573, Color.WHITE);
            b.setTextSize(19);
            b.setOnClickListener(v -> c.phoneAccountSelected(sim, false));
            simBox.addView(b, Ui.margins(this, -1, dp(60), 6, 6, 6, 6));
        }
        if (sims.isEmpty()) {
            Button b = Ui.button(this, "📞  Call", 0xFF22B573, Color.WHITE);
            b.setOnClickListener(v -> c.phoneAccountSelected(null, false));
            simBox.addView(b, Ui.margins(this, -1, dp(60), 6, 6, 6, 6));
        }
    }

    private void ended(Call last) {
        proximity(false);
        stopPulse();
        incomingBox.setVisibility(View.GONE);
        lockedBox.setVisibility(View.GONE);
        stopShimmer();
        controls.setVisibility(View.GONE);
        dtmfBox.setVisibility(View.GONE);
        simBox.setVisibility(View.GONE);
        otherBox.setVisibility(View.GONE);
        end.root.setVisibility(View.GONE);
        blockBtn.setVisibility(View.GONE);
        recChip.setVisibility(View.GONE);
        chip.setText("📞  Call ended");
        stateView.setText(last == null ? "Call ended" : endedText(last));
        if (!finishing) {
            finishing = true;
            h.postDelayed(() -> {
                if (CallManager.primary() == null) finishAndRemoveTask();
                else finishing = false;
            }, 1500);
        }
    }

    // ================================================================ actions

    private void dtmf(char key) {
        if (call == null) return;
        call.playDtmfTone(key);
        h.postDelayed(() -> {
            if (call != null) call.stopDtmfTone();
        }, 160);
        dtmfView.append(String.valueOf(key));
    }

    private void toggleRecord() {
        if (RecorderService.running) {
            RecorderService.stop();
            Toast.makeText(this, "Recording saved — see the Recordings tab", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!RecorderService.canRecord(this)) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        if (!RecorderService.helperOn(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("Turn on call recording once")
                    .setMessage("During a call, Android gives apps silence instead of sound. To record, turn on "
                            + "\"Private Dialer call recording\" in Settings → Accessibility "
                            + "(on Xiaomi: Accessibility → Downloaded apps). You only do this once.")
                    .setPositiveButton("Open Accessibility", (d, w) -> openAccessibility())
                    .setNeutralButton("Record anyway", (d, w) -> startRec())
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        startRec();
    }

    private void startRec() {
        if (call == null) return;
        if (!CallManager.startRecording(this, call)) {
            Toast.makeText(this, "Could not start recording", Toast.LENGTH_LONG).show();
        }
        h.postDelayed(this::refresh, 600);
    }

    private void openAccessibility() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == REQ_MIC && RecorderService.canRecord(this)) toggleRecord();
    }

    private void askBlock() {
        final Call c = call;
        final String num = CallManager.number(c);
        if (num == null) return;
        new AlertDialog.Builder(this)
                .setTitle("Block " + Num.pretty(num) + "?")
                .setMessage("The call will end and this number can never call you again. "
                        + "You can unblock it later in Scam Shield.")
                .setPositiveButton("Block & end call", (d, w) -> {
                    final android.content.Context app = getApplicationContext();
                    new Thread(() -> Shield.block(app, num, "Blocked by you during a call · "
                            + Ui.full(System.currentTimeMillis()))).start();
                    if (CallManager.state(c) == Call.STATE_RINGING) c.reject(false, null);
                    else c.disconnect();
                    Toast.makeText(this, "Blocked", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void proximity(boolean want) {
        try {
            if (want) {
                if (prox == null) {
                    PowerManager pm = getSystemService(PowerManager.class);
                    if (pm != null && pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                        prox = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "dialer:proximity");
                        prox.setReferenceCounted(false);
                    }
                }
                if (prox != null && !prox.isHeld()) prox.acquire(3 * 3600_000L);
            } else if (prox != null && prox.isHeld()) {
                prox.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY);
            }
        } catch (RuntimeException ignored) {
        }
    }
}
