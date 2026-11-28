package com.shivarghya.dialer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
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
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** The call screen: incoming (Answer / Decline), calling, talking (mute, speaker, keypad, hold, block). */
public class CallActivity extends Activity {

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
    private TextView stateView, nameView, numberView, simView, warnView, dtmfView, otherText;
    private LinearLayout avatarSlot, warnBox, incomingRow, controls, simBox, dtmfBox, otherBox;
    private Button mute, speaker, keypad, hold, block, end, blockIncoming, record, loud;
    private TextView recInfo;
    private static final int REQ_MIC = 7;
    private boolean finishing;
    private PowerManager.WakeLock prox;
    private String avatarFor;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Ui.NIGHT);
        getWindow().setNavigationBarColor(Ui.NIGHT);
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
        CallManager.listen(listener);
        h.removeCallbacks(tick);
        h.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        CallManager.unlisten(listener);
        h.removeCallbacks(tick);
    }

    @Override
    protected void onDestroy() {
        proximity(false);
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

    // ---------------------------------------------------------------- layout

    private void build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Ui.NIGHT);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(20), dp(36), dp(20), dp(28));
        scroll.addView(root, new ViewGroup.LayoutParams(-1, -1));

        stateView = Ui.text(this, "", 18, 0xFFB0BEC5);
        root.addView(stateView);

        avatarSlot = new LinearLayout(this);
        avatarSlot.setGravity(Gravity.CENTER);
        root.addView(avatarSlot, Ui.margins(this, -2, -2, 0, 18, 0, 10));

        nameView = Ui.bold(this, "", 30, Ui.WHITE);
        nameView.setGravity(Gravity.CENTER);
        root.addView(nameView);
        numberView = Ui.text(this, "", 18, 0xFFCFD8DC);
        numberView.setGravity(Gravity.CENTER);
        root.addView(numberView);
        simView = Ui.text(this, "", 14, 0xFF90A4AE);
        root.addView(simView, Ui.margins(this, -2, -2, 0, 4, 0, 0));

        warnBox = Ui.card(this, Ui.RED);
        warnView = Ui.bold(this, "", 18, Ui.WHITE);
        warnBox.addView(warnView);
        warnBox.setVisibility(View.GONE);
        root.addView(warnBox, Ui.margins(this, -1, -2, 0, 18, 0, 0));

        View spacer = new View(this);
        root.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));

        // SIM chooser (two SIMs and "ask every time")
        simBox = new LinearLayout(this);
        simBox.setOrientation(LinearLayout.VERTICAL);
        simBox.setVisibility(View.GONE);
        root.addView(simBox, Ui.margins(this, -1, -2, 0, 12, 0, 0));

        // Keypad for "press 1 for …"
        dtmfBox = new LinearLayout(this);
        dtmfBox.setOrientation(LinearLayout.VERTICAL);
        dtmfBox.setVisibility(View.GONE);
        dtmfView = Ui.bold(this, "", 26, Ui.WHITE);
        dtmfView.setGravity(Gravity.CENTER);
        dtmfBox.addView(dtmfView, new LinearLayout.LayoutParams(-1, dp(40)));
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"};
        for (int r = 0; r < 4; r++) {
            LinearLayout row = new LinearLayout(this);
            for (int k = 0; k < 3; k++) {
                final String key = keys[r * 3 + k];
                Button b = Ui.button(this, key, 0xFF1F3E49, Ui.WHITE);
                b.setTextSize(24);
                b.setOnClickListener(v -> dtmf(key.charAt(0)));
                row.addView(b, weighted(56));
            }
            dtmfBox.addView(row);
        }
        root.addView(dtmfBox, Ui.margins(this, -1, -2, 0, 12, 0, 0));

        // Another call on hold
        otherBox = Ui.card(this, 0xFF1F3E49);
        otherBox.setOrientation(LinearLayout.HORIZONTAL);
        otherBox.setGravity(Gravity.CENTER_VERTICAL);
        otherText = Ui.text(this, "", 16, Ui.WHITE);
        otherBox.addView(otherText, new LinearLayout.LayoutParams(0, -2, 1f));
        Button swap = Ui.button(this, "Switch", Ui.GREEN, Ui.WHITE);
        swap.setOnClickListener(v -> {
            Call other = CallManager.secondary(call);
            if (other != null && CallManager.state(other) == Call.STATE_HOLDING) other.unhold();
        });
        otherBox.addView(swap);
        otherBox.setVisibility(View.GONE);
        root.addView(otherBox, Ui.margins(this, -1, -2, 0, 12, 0, 0));

        // In-call buttons
        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        LinearLayout r1 = new LinearLayout(this);
        mute = control("🎤  Mute");
        mute.setOnClickListener(v -> CallManager.setMuted(!CallManager.muted()));
        speaker = control("🔊  Speaker");
        speaker.setOnClickListener(v -> CallManager.setSpeaker(!CallManager.onSpeaker()));
        keypad = control("⌨  Keypad");
        keypad.setOnClickListener(v -> {
            dtmfBox.setVisibility(dtmfBox.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            refresh();
        });
        r1.addView(mute, weighted(64));
        r1.addView(speaker, weighted(64));
        r1.addView(keypad, weighted(64));
        LinearLayout r2 = new LinearLayout(this);
        hold = control("⏸  Hold");
        hold.setOnClickListener(v -> {
            if (call == null) return;
            if (CallManager.state(call) == Call.STATE_HOLDING) call.unhold();
            else call.hold();
        });
        record = control("⏺  Record");
        record.setOnClickListener(v -> toggleRecord());
        loud = control("📢  Extra loud");
        loud.setOnClickListener(v -> {
            boolean on = !CallAudio.loud(this);
            CallAudio.setLoud(this, on);
            Toast.makeText(this, on ? "Extra loud ON (stays on for next calls)" : "Extra loud OFF",
                    Toast.LENGTH_SHORT).show();
            refresh();
        });
        r2.addView(hold, weighted(64));
        r2.addView(record, weighted(64));
        r2.addView(loud, weighted(64));
        LinearLayout r3 = new LinearLayout(this);
        block = control("⛔  Block this number");
        block.setOnClickListener(v -> askBlock());
        r3.addView(block, weighted(56));
        controls.addView(r1);
        controls.addView(r2);
        controls.addView(r3);
        recInfo = Ui.bold(this, "", 15, Ui.WHITE);
        recInfo.setBackground(Ui.round(Ui.ORANGE, dp(12)));
        recInfo.setPadding(dp(12), dp(10), dp(12), dp(10));
        recInfo.setOnClickListener(v -> openAccessibility());
        recInfo.setVisibility(View.GONE);
        controls.addView(recInfo, Ui.margins(this, -1, -2, 5, 6, 5, 0));
        root.addView(controls, Ui.margins(this, -1, -2, 0, 12, 0, 0));

        // Incoming: Decline / Answer
        LinearLayout incoming = new LinearLayout(this);
        incoming.setOrientation(LinearLayout.VERTICAL);
        incomingRow = incoming;
        LinearLayout ans = new LinearLayout(this);
        Button decline = Ui.button(this, "✕  Decline", Ui.RED, Ui.WHITE);
        decline.setTextSize(20);
        decline.setOnClickListener(v -> {
            Call r = CallManager.ringing();
            if (r != null) r.reject(false, null);
        });
        Button answer = Ui.button(this, "📞  Answer", Ui.GREEN, Ui.WHITE);
        answer.setTextSize(20);
        answer.setOnClickListener(v -> {
            Call r = CallManager.ringing();
            if (r != null) r.answer(VideoProfile.STATE_AUDIO_ONLY);
        });
        ans.addView(decline, weighted(72));
        ans.addView(answer, weighted(72));
        incoming.addView(ans);
        blockIncoming = Ui.button(this, "⛔  Block this number", 0xFF1F3E49, 0xFFFFCDD2);
        blockIncoming.setOnClickListener(v -> askBlock());
        incoming.addView(blockIncoming, Ui.margins(this, -1, dp(50), 6, 10, 6, 0));
        root.addView(incoming, Ui.margins(this, -1, -2, 0, 16, 0, 0));

        end = Ui.button(this, "End call", Ui.RED, Ui.WHITE);
        end.setTextSize(22);
        end.setOnClickListener(v -> {
            if (call != null) call.disconnect();
        });
        root.addView(end, Ui.margins(this, -1, dp(68), 6, 18, 6, 0));

        setContentView(scroll);
    }

    private Button control(String label) {
        Button b = Ui.button(this, label, 0xFF1F3E49, Ui.WHITE);
        b.setTextSize(15);
        return b;
    }

    private LinearLayout.LayoutParams weighted(int heightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(heightDp), 1f);
        lp.setMargins(dp(5), dp(5), dp(5), dp(5));
        return lp;
    }

    private void toggled(Button b, boolean on) {
        b.setBackground(Ui.ripple(on ? Ui.GREEN : 0xFF1F3E49, dp(22)));
    }

    // ---------------------------------------------------------------- state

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
        String key = name + (saved == null);
        if (!key.equals(avatarFor)) {
            avatarFor = key;
            avatarSlot.removeAllViews();
            avatarSlot.addView(Ui.avatar(this, name, false, 96));
        }
        simView.setText(simLabel(c));
        stateView.setText(stateText(c, s));

        String warn = Shield.warningFor(this, num);
        warnBox.setVisibility(warn == null ? View.GONE : View.VISIBLE);
        if (warn != null) warnView.setText("⚠ " + warn);

        boolean ringing = s == Call.STATE_RINGING;
        boolean talking = s == Call.STATE_ACTIVE || s == Call.STATE_HOLDING;
        boolean dialing = s == Call.STATE_DIALING || s == Call.STATE_CONNECTING || s == Call.STATE_NEW;
        boolean select = s == Call.STATE_SELECT_PHONE_ACCOUNT;

        incomingRow.setVisibility(ringing ? View.VISIBLE : View.GONE);
        end.setVisibility(ringing ? View.GONE : View.VISIBLE);
        controls.setVisibility(talking || dialing ? View.VISIBLE : View.GONE);
        if (!talking && !dialing) dtmfBox.setVisibility(View.GONE);
        boolean stranger = num != null && saved == null;
        blockIncoming.setVisibility(stranger ? View.VISIBLE : View.GONE);
        block.setVisibility(stranger ? View.VISIBLE : View.GONE);
        hold.setEnabled(talking);
        hold.setAlpha(talking ? 1f : 0.4f);
        boolean canRec = talking || RecorderService.running;
        record.setEnabled(canRec);
        record.setAlpha(canRec ? 1f : 0.4f);
        hold.setText(s == Call.STATE_HOLDING ? "▶  Resume" : "⏸  Hold");
        toggled(hold, s == Call.STATE_HOLDING);
        toggled(mute, CallManager.muted());
        mute.setText(CallManager.muted() ? "🎤  Muted" : "🎤  Mute");
        toggled(speaker, CallManager.onSpeaker());
        toggled(keypad, dtmfBox.getVisibility() == View.VISIBLE);
        toggled(loud, CallAudio.loud(this));
        if (RecorderService.running) {
            record.setText("⏹  " + Ui.timer(System.currentTimeMillis() - RecorderService.startedAt));
            record.setBackground(Ui.ripple(Ui.RED, dp(22)));
        } else {
            record.setText("⏺  Record");
            toggled(record, false);
        }
        if (RecorderService.running && RecorderService.silent) {
            recInfo.setText("⚠ The recording is getting no sound. Tap here and turn on "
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
                    + (CallManager.state(other) == Call.STATE_HOLDING ? " · on hold" : ""));
            otherBox.setVisibility(View.VISIBLE);
        } else {
            otherBox.setVisibility(View.GONE);
        }

        proximity((talking || dialing) && !CallManager.onSpeaker() && !CallManager.onBluetooth()
                && dtmfBox.getVisibility() != View.VISIBLE && s != Call.STATE_HOLDING);
    }

    private String stateText(Call c, int s) {
        switch (s) {
            case Call.STATE_RINGING: return "Incoming call";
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
            PhoneAccountHandle h = c.getDetails().getAccountHandle();
            for (int i = 0; i < sims.size(); i++) if (sims.get(i).equals(h)) return Dial.simLabel(this, h, i);
        } catch (RuntimeException ignored) {
        }
        return "";
    }

    private Call simFor;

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
            Button b = Ui.button(this, "📞  " + Dial.simLabel(this, sim, i), Ui.GREEN, Ui.WHITE);
            b.setTextSize(19);
            b.setOnClickListener(v -> c.phoneAccountSelected(sim, false));
            simBox.addView(b, Ui.margins(this, -1, dp(60), 6, 6, 6, 6));
        }
        if (sims.isEmpty()) {
            Button b = Ui.button(this, "📞  Call", Ui.GREEN, Ui.WHITE);
            b.setOnClickListener(v -> c.phoneAccountSelected(null, false));
            simBox.addView(b, Ui.margins(this, -1, dp(60), 6, 6, 6, 6));
        }
    }

    private void ended(Call last) {
        proximity(false);
        incomingRow.setVisibility(View.GONE);
        controls.setVisibility(View.GONE);
        dtmfBox.setVisibility(View.GONE);
        simBox.setVisibility(View.GONE);
        otherBox.setVisibility(View.GONE);
        end.setVisibility(View.GONE);
        stateView.setText(last == null ? "Call ended" : endedText(last));
        if (!finishing) {
            finishing = true;
            h.postDelayed(() -> {
                if (CallManager.primary() == null) finishAndRemoveTask();
                else finishing = false;
            }, 1500);
        }
    }

    // ---------------------------------------------------------------- actions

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
            Toast.makeText(this, "Recording saved", Toast.LENGTH_SHORT).show();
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
