package com.shivarghya.dialer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Home: Keypad, Recents, Contacts, Scam Shield. */
public class MainActivity extends Activity {

    static final int T_KEYPAD = 0, T_RECENTS = 1, T_CONTACTS = 2, T_RECORDINGS = 3, T_SHIELD = 4;
    private static final int REQ_PERMS = 1, REQ_DIALER = 2, REQ_SCREENING = 3;

    private int tab = T_KEYPAD;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Button[] tabButtons = new Button[5];
    private final View[] pages = new View[5];
    private LinearLayout setupBox;
    private Button callBanner;
    private FrameLayout content;
    private ContentObserver logObserver;
    private final Runnable callListener = this::refreshCallBanner;
    private final Runnable reloadRecents = this::loadRecents;

    // keypad
    private TextView typedView, matchView;
    private final StringBuilder typed = new StringBuilder();
    // recents
    private final RowAdapter recentsAdapter = new RowAdapter(o -> recentRow((Recents.Row) o));
    private TextView recentsEmpty;
    private boolean missedOnly;
    private Button allBtn, missedBtn;
    // recordings
    private final RowAdapter recAdapter = new RowAdapter(o -> o instanceof String
            ? dayHeader((String) o) : recordingRow((Recordings.Item) o));
    private List<Recordings.Item> recordings = new ArrayList<>();
    private EditText recSearch;
    private TextView recEmpty, recSummary;
    private LinearLayout playerBar;
    private TextView playerTitle, playerTime;
    private Button playerToggle;
    private android.widget.SeekBar playerSeek;
    private Recordings.Item playing;
    private android.media.MediaPlayer player;
    private final Runnable playerTick = new Runnable() {
        @Override
        public void run() {
            updatePlayer();
            if (player != null) main.postDelayed(this, 250);
        }
    };
    private Set<String> blockedKeys = new HashSet<>();
    // contacts
    private final RowAdapter contactsAdapter = new RowAdapter(o -> contactRow((Contacts.Entry) o));
    private List<Contacts.Entry> contacts = new ArrayList<>();
    private EditText search;
    private TextView contactsEmpty;
    // shield
    private LinearLayout shieldBody;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Notif.channels(this);
        CallAudio.repair(this);       // switch off the old v1.1 "extra loud" mode if it was left on
        if (state != null) tab = state.getInt("tab", T_KEYPAD);

        getWindow().setStatusBarColor(Ui.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.WHITE);
        bar.setPadding(dp(18), dp(12), dp(12), dp(12));
        bar.addView(Ui.bold(this, "Phone", 26, Ui.DARK), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView badge = Ui.bold(this, "🛡 Scam Shield", 14, Ui.GREEN);
        badge.setOnClickListener(v -> select(T_SHIELD));
        bar.addView(badge);
        root.addView(bar);

        setupBox = new LinearLayout(this);
        setupBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(setupBox);

        callBanner = Ui.button(this, "📞  Call in progress — tap to go back to it", Ui.GREEN, Ui.WHITE);
        callBanner.setOnClickListener(v -> CallManager.openScreen(this));
        callBanner.setVisibility(View.GONE);
        root.addView(callBanner, Ui.margins(this, -1, dp(50), 12, 8, 12, 0));

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));
        pages[T_KEYPAD] = buildKeypad();
        pages[T_RECENTS] = buildRecents();
        pages[T_CONTACTS] = buildContacts();
        pages[T_RECORDINGS] = buildRecordings();
        pages[T_SHIELD] = buildShield();
        for (View p : pages) {
            p.setVisibility(View.GONE);
            content.addView(p, new FrameLayout.LayoutParams(-1, -1));
        }

        LinearLayout tabs = new LinearLayout(this);
        tabs.setBackgroundColor(Ui.WHITE);
        tabs.setPadding(dp(4), dp(4), dp(4), dp(6));
        String[] names = {"⌨\nKeypad", "🕘\nRecents", "👤\nContacts", "🎙\nRecordings", "🛡\nShield"};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Button b = Ui.button(this, names[i], Ui.WHITE, Ui.GREY);
            b.setTextSize(12);
            b.setPadding(0, dp(4), 0, dp(4));
            b.setOnClickListener(v -> select(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(62), 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            tabs.addView(b, lp);
            tabButtons[i] = b;
        }
        root.addView(tabs);

        setContentView(root);
        handleIntent(getIntent());
        select(tab);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
        select(tab);
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        if (i.hasExtra("tab")) tab = i.getIntExtra("tab", tab);
        String a = i.getAction();
        Uri data = i.getData();
        if ((Intent.ACTION_DIAL.equals(a) || Intent.ACTION_VIEW.equals(a)) && data != null
                && "tel".equals(data.getScheme())) {
            typed.setLength(0);
            String n = data.getSchemeSpecificPart();
            if (n != null) typed.append(n.trim());
            tab = T_KEYPAD;
        } else if (Intent.ACTION_VIEW.equals(a) && CallLog.Calls.CONTENT_TYPE.equals(i.getType())) {
            tab = T_RECENTS;
        } else if (Intent.ACTION_DIAL.equals(a)) {
            tab = T_KEYPAD;
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSetup();
        load(tab);
        CallManager.listen(callListener);
        refreshCallBanner();
        if (Recents.canRead(this) && logObserver == null) {
            logObserver = new ContentObserver(main) {
                @Override
                public void onChange(boolean selfChange) {
                    if (tab == T_RECENTS) {
                        main.removeCallbacks(reloadRecents);
                        main.postDelayed(reloadRecents, 400);
                    }
                }
            };
            try {
                getContentResolver().registerContentObserver(CallLog.Calls.CONTENT_URI, true, logObserver);
            } catch (RuntimeException e) {
                logObserver = null;
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        CallManager.unlisten(callListener);
        if (logObserver != null) {
            getContentResolver().unregisterContentObserver(logObserver);
            logObserver = null;
        }
    }

    @Override
    protected void onDestroy() {
        stopPlayer();
        io.shutdown();
        super.onDestroy();
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private void select(int t) {
        tab = t;
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == t ? View.VISIBLE : View.GONE);
            boolean on = i == t;
            tabButtons[i].setBackground(Ui.ripple(on ? Ui.GREEN_BG : Ui.WHITE, dp(18)));
            tabButtons[i].setTextColor(on ? Ui.GREEN : Ui.GREY);
        }
        load(t);
    }

    private void load(int t) {
        if (t == T_RECENTS) loadRecents();
        else if (t == T_CONTACTS) loadContacts();
        else if (t == T_SHIELD) refreshShield();
        else if (t == T_RECORDINGS) loadRecordings();
        else updateTyped();
    }

    private void refreshCallBanner() {
        callBanner.setVisibility(CallManager.hasLiveCall() ? View.VISIBLE : View.GONE);
    }

    // ================================================================ setup

    private boolean isDialer() {
        try {
            RoleManager rm = getSystemService(RoleManager.class);
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER)) return rm.isRoleHeld(RoleManager.ROLE_DIALER);
            TelecomManager tm = getSystemService(TelecomManager.class);
            return tm != null && getPackageName().equals(tm.getDefaultDialerPackage());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean screeningOk() {
        try {
            RoleManager rm = getSystemService(RoleManager.class);
            if (rm == null || !rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) return true;
            return rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING);
        } catch (RuntimeException e) {
            return true;
        }
    }

    private String[] wantedPerms() {
        List<String> p = new ArrayList<>();
        p.add(Manifest.permission.CALL_PHONE);
        p.add(Manifest.permission.READ_PHONE_STATE);
        p.add(Manifest.permission.READ_CALL_LOG);
        p.add(Manifest.permission.READ_CONTACTS);
        p.add(Manifest.permission.RECEIVE_SMS);
        p.add(Manifest.permission.READ_SMS);
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS);
        return p.toArray(new String[0]);
    }

    private List<String> missingPerms() {
        List<String> out = new ArrayList<>();
        for (String p : wantedPerms()) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) out.add(p);
        return out;
    }

    private boolean has(String perm) {
        return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    private static boolean isXiaomi() {
        String m = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(Locale.ROOT);
        return m.contains("xiaomi") || m.contains("poco") || m.contains("redmi");
    }

    private SharedPreferences setupPrefs() {
        return getSharedPreferences("setup", MODE_PRIVATE);
    }

    private void refreshSetup() {
        setupBox.removeAllViews();
        int step = 1;
        if (!isDialer()) {
            addStep(step++, "Make Private Dialer the phone app",
                    "Needed for the call screen and for blocking scam numbers.", "Set as phone app", this::askDialer);
        }
        List<String> missing = missingPerms();
        if (!missing.isEmpty()) {
            addStep(step++, "Allow permissions",
                    "Calls, contacts, call history, and SMS (only to catch fake money messages — nothing leaves the phone).",
                    "Allow", this::askPerms);
        }
        if (isDialer() && !screeningOk() && !setupPrefs().getBoolean("screening_asked", false)) {
            addStep(step++, "Turn on call blocking", "Stops scam numbers before the phone even rings.",
                    "Turn on", this::askScreening);
        }
        if (isXiaomi() && !setupPrefs().getBoolean("miui_done", false)) {
            addStep(step, "Xiaomi / Poco settings",
                    "Turn ON Autostart, Show on Lock screen and Display pop-up windows. Otherwise MIUI can hide the call screen and stop the SMS check.",
                    "Open", this::miuiSettings);
        }
        setupBox.setVisibility(setupBox.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private void addStep(int n, String title, String text, String button, Runnable action) {
        LinearLayout card = Ui.card(this, Ui.YELLOW_BG);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(Ui.bold(this, n + ". " + title, 16, Ui.DARK));
        texts.addView(Ui.text(this, text, 13, Ui.GREY));
        card.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        Button b = Ui.button(this, button, Ui.ORANGE, Ui.WHITE);
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, dp(44));
        bl.setMargins(dp(8), 0, 0, 0);
        card.addView(b, bl);
        setupBox.addView(card, Ui.margins(this, -1, -2, 12, 8, 12, 0));
    }

    private void askDialer() {
        try {
            RoleManager rm = getSystemService(RoleManager.class);
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER), REQ_DIALER);
                return;
            }
        } catch (RuntimeException ignored) {
        }
        openDefaultApps();
    }

    private void openDefaultApps() {
        Toast.makeText(this, "Tap \"Phone app\" and choose Private Dialer", Toast.LENGTH_LONG).show();
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        } catch (RuntimeException e) {
            openAppInfo();
        }
    }

    private void askScreening() {
        setupPrefs().edit().putBoolean("screening_asked", true).apply();
        try {
            RoleManager rm = getSystemService(RoleManager.class);
            if (rm != null) startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), REQ_SCREENING);
        } catch (RuntimeException ignored) {
        }
    }

    private void askPerms() {
        List<String> missing = missingPerms();
        if (missing.isEmpty()) return;
        boolean asked = setupPrefs().getBoolean("perms_asked", false);
        boolean canAsk = false;
        for (String p : missing) if (shouldShowRequestPermissionRationale(p)) canAsk = true;
        if (asked && !canAsk) {
            Toast.makeText(this, "Open Permissions and allow everything", Toast.LENGTH_LONG).show();
            openAppInfo();
            return;
        }
        setupPrefs().edit().putBoolean("perms_asked", true).apply();
        requestPermissions(missing.toArray(new String[0]), REQ_PERMS);
    }

    private void openAppInfo() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (RuntimeException ignored) {
        }
    }

    private void miuiSettings() {
        setupPrefs().edit().putBoolean("miui_done", true).apply();
        new AlertDialog.Builder(this)
                .setTitle("Xiaomi / Poco settings")
                .setMessage("1. Autostart: turn ON for Private Dialer.\n\n"
                        + "2. Other permissions: turn ON \"Show on Lock screen\" and "
                        + "\"Display pop-up windows while running in the background\".\n\n"
                        + "This keeps the call screen and the fake-SMS check working.")
                .setPositiveButton("Other permissions", (d, w) -> {
                    Intent i = new Intent("miui.intent.action.APP_PERM_EDITOR")
                            .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                            .putExtra("extra_pkgname", getPackageName());
                    if (!tryStart(i)) openAppInfo();
                })
                .setNeutralButton("Autostart", (d, w) -> {
                    Intent i = new Intent().setComponent(new ComponentName("com.miui.securitycenter",
                            "com.miui.permcenter.autostart.AutoStartManagementActivity"));
                    if (!tryStart(i)) openAppInfo();
                })
                .setNegativeButton("Close", null)
                .show();
        refreshSetup();
    }

    private boolean tryStart(Intent i) {
        try {
            startActivity(i);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_DIALER && !isDialer()) openDefaultApps();
        refreshSetup();
        load(tab);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        Contacts.clear();
        refreshSetup();
        load(tab);
    }

    // ================================================================ keypad

    private View buildKeypad() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.BOTTOM);
        page.setPadding(dp(14), dp(8), dp(14), dp(8));

        typedView = Ui.bold(this, "", 34, Ui.DARK);
        typedView.setGravity(Gravity.CENTER);
        typedView.setSingleLine(true);
        typedView.setEllipsize(TextUtils.TruncateAt.START);
        typedView.setAutoSizeTextTypeUniformWithConfiguration(18, 36, 1, TypedValue.COMPLEX_UNIT_SP);
        typedView.setOnLongClickListener(v -> {
            paste();
            return true;
        });
        page.addView(typedView, new LinearLayout.LayoutParams(-1, dp(56)));
        matchView = Ui.text(this, "", 16, Ui.GREY);
        matchView.setGravity(Gravity.CENTER);
        page.addView(matchView, new LinearLayout.LayoutParams(-1, dp(26)));

        String[][] keys = {{"1", " "}, {"2", "ABC"}, {"3", "DEF"}, {"4", "GHI"}, {"5", "JKL"}, {"6", "MNO"},
                {"7", "PQRS"}, {"8", "TUV"}, {"9", "WXYZ"}, {"*", " "}, {"0", "+"}, {"#", " "}};
        for (int r = 0; r < 4; r++) {
            LinearLayout row = new LinearLayout(this);
            for (int k = 0; k < 3; k++) {
                final String[] key = keys[r * 3 + k];
                Button b = Ui.button(this, "", Ui.WHITE, Ui.DARK);
                SpannableString s = new SpannableString(key[0] + "\n" + key[1]);
                s.setSpan(new RelativeSizeSpan(0.42f), key[0].length(), s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setText(s);
                b.setTextSize(28);
                b.setTypeface(Typeface.DEFAULT);
                b.setPadding(0, dp(2), 0, dp(2));
                b.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    type(key[0]);
                });
                if ("0".equals(key[0])) {
                    b.setOnLongClickListener(v -> {
                        type("+");
                        return true;
                    });
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(66), 1f);
                lp.setMargins(dp(5), dp(4), dp(5), dp(4));
                row.addView(b, lp);
            }
            page.addView(row);
        }

        LinearLayout callRow = new LinearLayout(this);
        callRow.setGravity(Gravity.CENTER_VERTICAL);
        Button add = Ui.button(this, "👤+", Ui.BG, Ui.BLUE);
        add.setTextSize(18);
        add.setOnClickListener(v -> addContact(typed.toString()));
        Button call = Ui.button(this, "📞  Call", Ui.GREEN, Ui.WHITE);
        call.setTextSize(22);
        call.setOnClickListener(v -> callTyped());
        Button del = Ui.button(this, "⌫", Ui.BG, Ui.DARK);
        del.setTextSize(24);
        del.setOnClickListener(v -> {
            if (typed.length() > 0) typed.setLength(typed.length() - 1);
            updateTyped();
        });
        del.setOnLongClickListener(v -> {
            typed.setLength(0);
            updateTyped();
            return true;
        });
        LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(0, dp(64), 1f);
        side.setMargins(dp(5), dp(8), dp(5), dp(4));
        LinearLayout.LayoutParams mid = new LinearLayout.LayoutParams(0, dp(64), 2f);
        mid.setMargins(dp(5), dp(8), dp(5), dp(4));
        callRow.addView(add, side);
        callRow.addView(call, mid);
        LinearLayout.LayoutParams side2 = new LinearLayout.LayoutParams(0, dp(64), 1f);
        side2.setMargins(dp(5), dp(8), dp(5), dp(4));
        callRow.addView(del, side2);
        page.addView(callRow);
        return page;
    }

    private void type(String s) {
        if (typed.length() >= 40) return;
        typed.append(s);
        updateTyped();
    }

    private void paste() {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm == null || !cm.hasPrimaryClip()) return;
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return;
        CharSequence t = clip.getItemAt(0).coerceToText(this);
        if (t == null) return;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if ((ch >= '0' && ch <= '9') || ch == '+' || ch == '*' || ch == '#') b.append(ch);
        }
        if (b.length() == 0) return;
        typed.setLength(0);
        typed.append(b);
        updateTyped();
    }

    private void updateTyped() {
        if (typedView == null) return;
        String t = typed.toString();
        typedView.setText(t);
        String match = "";
        int color = Ui.GREY;
        if (Num.digits(t).length() >= 6) {
            Store.Blocked b = null;
            try {
                b = Store.get(this).blocked(t);
            } catch (RuntimeException ignored) {
            }
            String name = Contacts.lookup(this, t);
            if (b != null) {
                match = "⛔ Blocked scam number";
                color = Ui.RED;
            } else if (name != null) {
                match = name;
                color = Ui.GREEN;
            }
        }
        matchView.setText(match);
        matchView.setTextColor(color);
    }

    private void callTyped() {
        String t = typed.toString().trim();
        if (!t.isEmpty()) {
            Dial.call(this, t);
            return;
        }
        // Empty keypad + Call = bring back the last number dialled.
        io.execute(() -> {
            String last = null;
            for (Recents.Row r : Recents.load(this, 30, false)) {
                if (r.type == CallLog.Calls.OUTGOING_TYPE && !r.number.isEmpty()) {
                    last = r.number;
                    break;
                }
            }
            final String l = last;
            main.post(() -> {
                if (l == null) return;
                typed.setLength(0);
                typed.append(l);
                updateTyped();
            });
        });
    }

    // ================================================================ recents

    private View buildRecents() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        LinearLayout filters = new LinearLayout(this);
        filters.setPadding(dp(12), dp(8), dp(12), dp(4));
        allBtn = Ui.button(this, "All calls", Ui.WHITE, Ui.DARK);
        allBtn.setOnClickListener(v -> {
            missedOnly = false;
            loadRecents();
        });
        missedBtn = Ui.button(this, "Missed", Ui.WHITE, Ui.DARK);
        missedBtn.setOnClickListener(v -> {
            missedOnly = true;
            loadRecents();
        });
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(0, dp(44), 1f);
        fl.setMargins(dp(4), 0, dp(4), 0);
        filters.addView(allBtn, fl);
        LinearLayout.LayoutParams fl2 = new LinearLayout.LayoutParams(0, dp(44), 1f);
        fl2.setMargins(dp(4), 0, dp(4), 0);
        filters.addView(missedBtn, fl2);
        page.addView(filters);

        FrameLayout box = new FrameLayout(this);
        ListView list = list();
        list.setAdapter(recentsAdapter);
        list.setOnItemClickListener((p, v, pos, id) -> Dial.call(this, ((Recents.Row) recentsAdapter.getItem(pos)).number));
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            options(((Recents.Row) recentsAdapter.getItem(pos)).number);
            return true;
        });
        box.addView(list);
        recentsEmpty = emptyText("No calls yet");
        box.addView(recentsEmpty);
        page.addView(box, new LinearLayout.LayoutParams(-1, 0, 1f));
        return page;
    }

    private ListView list() {
        ListView l = new ListView(this);
        l.setDivider(null);
        l.setPadding(dp(8), dp(4), dp(8), dp(8));
        l.setClipToPadding(false);
        return l;
    }

    private TextView emptyText(String s) {
        TextView t = Ui.text(this, s, 17, Ui.GREY);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(30), dp(60), dp(30), 0);
        t.setVisibility(View.GONE);
        return t;
    }

    private void loadRecents() {
        allBtn.setBackground(Ui.ripple(missedOnly ? Ui.WHITE : Ui.GREEN_BG, dp(22)));
        allBtn.setTextColor(missedOnly ? Ui.DARK : Ui.GREEN);
        missedBtn.setBackground(Ui.ripple(missedOnly ? Ui.RED_BG : Ui.WHITE, dp(22)));
        missedBtn.setTextColor(missedOnly ? Ui.RED : Ui.DARK);
        if (!Recents.canRead(this)) {
            recentsAdapter.set(new ArrayList<>());
            recentsEmpty.setText("Allow \"Call logs\" permission to see your calls (step at the top).");
            recentsEmpty.setVisibility(View.VISIBLE);
            return;
        }
        final boolean missed = missedOnly;
        io.execute(() -> {
            List<Recents.Row> rows = Recents.load(this, 400, missed);
            Set<String> keys = new HashSet<>();
            try {
                keys = Store.get(this).blockedKeys();
            } catch (RuntimeException ignored) {
            }
            for (Recents.Row r : rows) Contacts.lookup(this, r.number);   // warm the name cache off the main thread
            final Set<String> k = keys;
            main.post(() -> {
                blockedKeys = k;
                recentsAdapter.set(rows);
                recentsEmpty.setText(missed ? "No missed calls" : "No calls yet");
                recentsEmpty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
            });
        });
        try {
            TelecomManager tm = getSystemService(TelecomManager.class);
            if (tm != null && isDialer()) tm.cancelMissedCallsNotification();
        } catch (RuntimeException ignored) {
        }
    }

    private View recentRow(Recents.Row r) {
        boolean blocked = blockedKeys.contains(Num.key(r.number)) || Recents.isBlocked(r.type);
        String name = r.number.isEmpty() ? "Private number" : Contacts.name(this, r.number);
        StringBuilder sub = new StringBuilder(Recents.label(r.type));
        if (r.times > 1) sub.append(" (").append(r.times).append(")");
        sub.append("  ·  ").append(Ui.when(r.date));
        if (r.duration > 0) sub.append("  ·  ").append(Ui.duration(r.duration));
        String extra = blockedKeys.contains(Num.key(r.number)) ? "⛔ Blocked by Scam Shield" : null;
        return personRow(name, sub.toString(), Recents.color(r.type), extra, r.number,
                Recents.isMissed(r.type) ? Ui.RED : Ui.DARK, blocked);
    }

    private View personRow(String title, String sub, int subColor, String extra, String number, int titleColor,
                           boolean warn) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.round(Ui.WHITE, dp(14)));
        row.setPadding(dp(12), dp(10), dp(8), dp(10));
        row.addView(Ui.avatar(this, title, warn));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, dp(6), 0);
        TextView t = Ui.bold(this, title, 18, titleColor);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(t);
        TextView s = Ui.text(this, sub, 14, subColor);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(s);
        if (extra != null) texts.addView(Ui.bold(this, extra, 13, Ui.RED));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        if (number != null && !number.isEmpty()) {
            Button call = Ui.button(this, "📞", Ui.GREEN_BG, Ui.GREEN);
            call.setTextSize(20);
            call.setFocusable(false);
            call.setOnClickListener(v -> Dial.call(this, number));
            row.addView(call, new LinearLayout.LayoutParams(dp(56), dp(48)));
        }
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(0, dp(4), 0, dp(4));
        wrap.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return wrap;
    }

    // ================================================================ recordings

    private View buildRecordings() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(18), dp(16), dp(18), dp(16));
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR, new int[]{0xFF0F4250, 0xFF1B8A5A});
        g.setCornerRadius(dp(20));
        head.setBackground(g);
        head.addView(Ui.bold(this, "🎙  Call recordings", 21, Ui.WHITE));
        recSummary = Ui.text(this, "", 14, 0xDDFFFFFF);
        head.addView(recSummary);
        TextView where = Ui.text(this, "Saved on the phone in  Recordings › Call Recordings", 13, 0xB3FFFFFF);
        where.setPadding(0, dp(4), 0, 0);
        head.addView(where);
        page.addView(head, Ui.margins(this, -1, -2, 12, 10, 12, 4));

        recSearch = new EditText(this);
        recSearch.setHint("🔍  Search by name");
        recSearch.setSingleLine(true);
        recSearch.setTextSize(16);
        recSearch.setBackground(Ui.round(Ui.WHITE, dp(22)));
        recSearch.setPadding(dp(16), 0, dp(16), 0);
        recSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                filterRecordings();
            }
        });
        page.addView(recSearch, Ui.margins(this, -1, dp(46), 12, 8, 12, 4));

        FrameLayout box = new FrameLayout(this);
        ListView list = list();
        list.setAdapter(recAdapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            Object o = recAdapter.getItem(pos);
            if (o instanceof Recordings.Item) play((Recordings.Item) o);
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            Object o = recAdapter.getItem(pos);
            if (o instanceof Recordings.Item) recordingOptions((Recordings.Item) o);
            return true;
        });
        box.addView(list);
        recEmpty = emptyText("No recorded calls yet.\n\nDuring a call, tap ⏺ Record.\nRecordings will appear here.");
        box.addView(recEmpty);
        page.addView(box, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Player bar (shown while playing)
        playerBar = new LinearLayout(this);
        playerBar.setOrientation(LinearLayout.VERTICAL);
        playerBar.setBackground(Ui.round(0xFF0F2F38, dp(20)));
        playerBar.setPadding(dp(16), dp(12), dp(12), dp(10));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        playerTitle = Ui.bold(this, "", 15, Ui.WHITE);
        playerTitle.setSingleLine(true);
        playerTitle.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(playerTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        Button shareBtn = Ui.button(this, "📤", 0x33FFFFFF, Ui.WHITE);
        shareBtn.setOnClickListener(v -> {
            if (playing != null) share(playing);
        });
        top.addView(shareBtn, new LinearLayout.LayoutParams(dp(48), dp(40)));
        Button close = Ui.button(this, "✕", 0x33FFFFFF, Ui.WHITE);
        close.setOnClickListener(v -> stopPlayer());
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(dp(48), dp(40));
        cl.setMargins(dp(6), 0, 0, 0);
        top.addView(close, cl);
        playerBar.addView(top);
        LinearLayout bottom = new LinearLayout(this);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        playerToggle = Ui.button(this, "⏸", Ui.GREEN, Ui.WHITE);
        playerToggle.setTextSize(20);
        playerToggle.setOnClickListener(v -> {
            if (player == null) return;
            if (player.isPlaying()) player.pause();
            else {
                player.start();
                main.post(playerTick);
            }
            updatePlayer();
        });
        bottom.addView(playerToggle, new LinearLayout.LayoutParams(dp(56), dp(48)));
        playerSeek = new android.widget.SeekBar(this);
        playerSeek.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(android.widget.SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && player != null) player.seekTo(progress);
            }

            @Override
            public void onStartTrackingTouch(android.widget.SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(android.widget.SeekBar sb) {
            }
        });
        bottom.addView(playerSeek, new LinearLayout.LayoutParams(0, -2, 1f));
        playerTime = Ui.text(this, "", 13, 0xCCFFFFFF);
        bottom.addView(playerTime);
        playerBar.addView(bottom, Ui.margins(this, -1, -2, 0, 6, 0, 0));
        playerBar.setVisibility(View.GONE);
        page.addView(playerBar, Ui.margins(this, -1, -2, 10, 4, 10, 8));
        return page;
    }

    private void loadRecordings() {
        io.execute(() -> {
            List<Recordings.Item> items = Recordings.list(this);
            main.post(() -> {
                recordings = items;
                long total = 0, size = 0;
                for (Recordings.Item r : items) {
                    total += r.durationMs;
                    size += r.size;
                }
                recSummary.setText(items.size() + " recording" + (items.size() == 1 ? "" : "s")
                        + (total > 0 ? "  ·  " + Ui.duration(total / 1000) : "")
                        + (size > 0 ? "  ·  " + String.format(Locale.US, "%.1f MB", size / 1048576.0) : ""));
                filterRecordings();
            });
        });
    }

    private void filterRecordings() {
        String q = recSearch == null ? "" : recSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
        List<Object> rows = new ArrayList<>();
        String lastDay = null;
        for (Recordings.Item r : recordings) {
            if (!q.isEmpty() && (r.who == null || !r.who.toLowerCase(Locale.ROOT).contains(q))) continue;
            String day = dayLabel(r.date);
            if (!day.equals(lastDay)) {
                rows.add(day);
                lastDay = day;
            }
            rows.add(r);
        }
        recAdapter.set(rows);
        recEmpty.setText(recordings.isEmpty()
                ? "No recorded calls yet.\n\nDuring a call, tap ⏺ Record.\nRecordings will appear here."
                : "No recording matches \"" + q + "\"");
        recEmpty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private static String dayLabel(long ms) {
        java.util.Calendar t = java.util.Calendar.getInstance();
        t.setTimeInMillis(ms);
        java.util.Calendar now = java.util.Calendar.getInstance();
        if (t.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR)
                && t.get(java.util.Calendar.DAY_OF_YEAR) == now.get(java.util.Calendar.DAY_OF_YEAR)) return "Today";
        now.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (t.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR)
                && t.get(java.util.Calendar.DAY_OF_YEAR) == now.get(java.util.Calendar.DAY_OF_YEAR)) return "Yesterday";
        return new java.text.SimpleDateFormat("EEEE, d MMM yyyy", Locale.ENGLISH).format(new java.util.Date(ms));
    }

    private View dayHeader(String day) {
        TextView t = Ui.bold(this, day.toUpperCase(Locale.ROOT), 13, Ui.GREY);
        t.setLetterSpacing(0.06f);
        t.setPadding(dp(10), dp(14), dp(6), dp(4));
        return t;
    }

    private View recordingRow(Recordings.Item r) {
        boolean now = playing != null && playing.uri.equals(r.uri);
        String time = new java.text.SimpleDateFormat("h:mm a", Locale.ENGLISH).format(new java.util.Date(r.date));
        String sub = time + (r.durationMs > 0 ? "  ·  " + Ui.timer(r.durationMs) : "")
                + (r.size > 0 ? "  ·  " + String.format(Locale.US, "%.1f MB", r.size / 1048576.0) : "");
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.round(now ? 0xFFE6F4EA : Ui.WHITE, dp(16)));
        row.setPadding(dp(12), dp(10), dp(8), dp(10));
        row.addView(Ui.avatar(this, r.who, false));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, dp(6), 0);
        TextView t = Ui.bold(this, r.who, 17, Ui.DARK);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(t);
        texts.addView(Ui.text(this, "🎙 " + sub, 14, Ui.GREY));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        Button p = Ui.button(this, now ? "♫" : "▶", now ? Ui.GREEN : 0xFFE6F4EA, now ? Ui.WHITE : Ui.GREEN);
        p.setTextSize(20);
        p.setFocusable(false);
        p.setOnClickListener(v -> play(r));
        row.addView(p, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(0, dp(4), 0, dp(4));
        wrap.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return wrap;
    }

    private void stopPlayer() {
        main.removeCallbacks(playerTick);
        if (player != null) {
            try {
                player.release();
            } catch (RuntimeException ignored) {
            }
            player = null;
        }
        playing = null;
        if (playerBar != null) playerBar.setVisibility(View.GONE);
        recAdapter.notifyDataSetChanged();
    }

    private void play(Recordings.Item r) {
        stopPlayer();
        try {
            player = new android.media.MediaPlayer();
            player.setDataSource(this, r.uri);
            player.prepare();
            player.setOnCompletionListener(mp -> updatePlayer());
            player.start();
        } catch (Exception e) {
            stopPlayer();
            Toast.makeText(this, "Could not play this recording", Toast.LENGTH_LONG).show();
            return;
        }
        playing = r;
        playerTitle.setText("▶  " + r.who + "  ·  " + dayLabel(r.date));
        playerSeek.setMax(Math.max(1, player.getDuration()));
        playerBar.setVisibility(View.VISIBLE);
        recAdapter.notifyDataSetChanged();
        main.post(playerTick);
    }

    private void updatePlayer() {
        if (player == null) return;
        try {
            int pos = player.getCurrentPosition(), dur = player.getDuration();
            playerSeek.setProgress(pos);
            playerTime.setText("  " + Ui.timer(pos) + " / " + Ui.timer(dur));
            playerToggle.setText(player.isPlaying() ? "⏸" : "▶");
        } catch (RuntimeException ignored) {
        }
    }

    private void share(Recordings.Item r) {
        Intent i = new Intent(Intent.ACTION_SEND).setType("audio/mp4")
                .putExtra(Intent.EXTRA_STREAM, r.uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        tryStart(Intent.createChooser(i, "Share recording"));
    }

    private void recordingOptions(Recordings.Item r) {
        new AlertDialog.Builder(this)
                .setTitle(r.who + "  ·  " + dayLabel(r.date))
                .setItems(new String[]{"▶  Play", "📤  Share (WhatsApp…)", "🗑  Delete"}, (d, which) -> {
                    if (which == 0) play(r);
                    else if (which == 1) share(r);
                    else new AlertDialog.Builder(this)
                                .setTitle("Delete this recording?")
                                .setMessage("It will be removed from the phone.")
                                .setPositiveButton("Delete", (d2, w2) -> {
                                    if (playing != null && playing.uri.equals(r.uri)) stopPlayer();
                                    io.execute(() -> {
                                        Recordings.delete(this, r.uri);
                                        main.post(this::loadRecordings);
                                    });
                                })
                                .setNegativeButton("Cancel", null)
                                .show();
                })
                .show();
    }

    private void options(String number) {
        if (number == null || number.isEmpty()) return;
        final boolean known = Contacts.isKnown(this, number);
        boolean blocked;
        try {
            blocked = Store.get(this).isBlocked(number);
        } catch (RuntimeException e) {
            blocked = false;
        }
        final boolean isBlocked = blocked;
        String[] items = {"📞  Call", "💬  Send message", known ? "👤  Open contact" : "👤  Add to contacts",
                isBlocked ? "✅  Unblock" : "⛔  Block as scam", "📋  Copy number"};
        new AlertDialog.Builder(this)
                .setTitle(Contacts.name(this, number))
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: Dial.call(this, number); break;
                        case 1: tryStart(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)))); break;
                        case 2: if (known) openContact(number); else addContact(number); break;
                        case 3: if (isBlocked) unblock(number); else askBlock(number); break;
                        default: copy(number);
                    }
                })
                .show();
    }

    private void copy(String number) {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("number", number));
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
    }

    private void addContact(String number) {
        Intent i = new Intent(Intent.ACTION_INSERT).setType(ContactsContract.Contacts.CONTENT_TYPE);
        if (number != null && !number.trim().isEmpty()) i.putExtra(ContactsContract.Intents.Insert.PHONE, number.trim());
        if (!tryStart(i)) Toast.makeText(this, "No contacts app found", Toast.LENGTH_SHORT).show();
        Contacts.clear();
    }

    private void openContact(String number) {
        Uri u = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
        long id = -1;
        try (android.database.Cursor c = getContentResolver().query(u,
                new String[]{ContactsContract.PhoneLookup._ID}, null, null, null)) {
            if (c != null && c.moveToFirst()) id = c.getLong(0);
        } catch (RuntimeException ignored) {
        }
        if (id < 0) {
            addContact(number);
            return;
        }
        tryStart(new Intent(Intent.ACTION_VIEW,
                Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, Long.toString(id))));
    }

    private void askBlock(String number) {
        new AlertDialog.Builder(this)
                .setTitle("Block " + Num.pretty(number) + "?")
                .setMessage("This number will not be able to call you. You can unblock it in Scam Shield.")
                .setPositiveButton("Block", (d, w) -> io.execute(() -> {
                    Shield.block(this, number, "Blocked by you · " + Ui.full(System.currentTimeMillis()));
                    main.post(() -> {
                        Toast.makeText(this, "Blocked", Toast.LENGTH_SHORT).show();
                        load(tab);
                    });
                }))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void unblock(String number) {
        io.execute(() -> {
            Shield.unblock(this, number);
            main.post(() -> {
                Toast.makeText(this, "Unblocked " + Num.pretty(number), Toast.LENGTH_SHORT).show();
                load(tab);
            });
        });
    }

    // ================================================================ contacts

    private View buildContacts() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), dp(8), dp(12), dp(4));
        search = new EditText(this);
        search.setHint("🔍  Search name or number");
        search.setSingleLine(true);
        search.setTextSize(17);
        search.setBackground(Ui.round(Ui.WHITE, dp(22)));
        search.setPadding(dp(16), 0, dp(16), 0);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                filterContacts();
            }
        });
        top.addView(search, new LinearLayout.LayoutParams(0, dp(46), 1f));
        Button nu = Ui.button(this, "＋ New", Ui.BLUE, Ui.WHITE);
        nu.setOnClickListener(v -> addContact(null));
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, dp(46));
        nl.setMargins(dp(8), 0, 0, 0);
        top.addView(nu, nl);
        page.addView(top);

        FrameLayout box = new FrameLayout(this);
        ListView list = list();
        list.setAdapter(contactsAdapter);
        list.setFastScrollEnabled(true);
        list.setOnItemClickListener((p, v, pos, id) -> Dial.call(this, ((Contacts.Entry) contactsAdapter.getItem(pos)).number));
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            options(((Contacts.Entry) contactsAdapter.getItem(pos)).number);
            return true;
        });
        box.addView(list);
        contactsEmpty = emptyText("No contacts");
        box.addView(contactsEmpty);
        page.addView(box, new LinearLayout.LayoutParams(-1, 0, 1f));
        return page;
    }

    private void loadContacts() {
        if (!Contacts.canRead(this)) {
            contacts = new ArrayList<>();
            filterContacts();
            contactsEmpty.setText("Allow \"Contacts\" permission to see your contacts (step at the top).");
            return;
        }
        io.execute(() -> {
            List<Contacts.Entry> all = Contacts.all(this);
            main.post(() -> {
                contacts = all;
                filterContacts();
            });
        });
    }

    private void filterContacts() {
        String q = search == null ? "" : search.getText().toString().trim().toLowerCase(Locale.ROOT);
        String qd = Num.digits(q);
        List<Contacts.Entry> out = new ArrayList<>();
        for (Contacts.Entry e : contacts) {
            if (q.isEmpty() || e.name.toLowerCase(Locale.ROOT).contains(q)
                    || (qd.length() >= 3 && Num.digits(e.number).contains(qd))) out.add(e);
        }
        contactsAdapter.set(out);
        contactsEmpty.setText(q.isEmpty() ? "No contacts" : "No match for \"" + q + "\"");
        contactsEmpty.setVisibility(out.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private View contactRow(Contacts.Entry e) {
        String sub = Num.pretty(e.number) + (e.type == null || e.type.isEmpty() ? "" : "  ·  " + e.type);
        return personRow(e.name, sub, Ui.GREY, null, e.number, Ui.DARK, false);
    }

    // ================================================================ scam shield

    private View buildShield() {
        ScrollView sv = new ScrollView(this);
        shieldBody = new LinearLayout(this);
        shieldBody.setOrientation(LinearLayout.VERTICAL);
        shieldBody.setPadding(dp(12), dp(8), dp(12), dp(24));
        sv.addView(shieldBody, new ViewGroup.LayoutParams(-1, -2));
        return sv;
    }

    private void refreshShield() {
        io.execute(() -> {
            List<Store.Blocked> bl;
            List<Store.Fake> fk;
            try {
                bl = Store.get(this).blockedList();
                fk = Store.get(this).fakes(30);
            } catch (RuntimeException e) {
                bl = new ArrayList<>();
                fk = new ArrayList<>();
            }
            final List<Store.Blocked> b = bl;
            final List<Store.Fake> f = fk;
            main.post(() -> drawShield(b, f));
        });
    }

    private void drawShield(List<Store.Blocked> blocked, List<Store.Fake> fakes) {
        shieldBody.removeAllViews();
        SharedPreferences p = Shield.prefs(this);

        boolean on = has(Manifest.permission.RECEIVE_SMS);
        boolean full = on && isDialer();
        LinearLayout status = Ui.card(this, full ? Ui.GREEN_BG : Ui.YELLOW_BG);
        status.addView(Ui.bold(this, full ? "🛡  Scam Shield is ON" : on ? "🛡  Scam Shield is partly ON"
                : "🛡  Scam Shield needs setup", 20, full ? Ui.GREEN : Ui.ORANGE));
        status.addView(Ui.text(this, full
                ? "Every SMS is checked for fake \"money credited\" messages. Scam numbers are blocked automatically, even without internet."
                : on ? "Fake SMS are caught, but make Private Dialer the phone app (step at the top) so scam numbers can be blocked."
                : "Finish the steps at the top of the screen.", 14, Ui.DARK));
        if (!fakes.isEmpty() || !blocked.isEmpty()) {
            status.addView(Ui.bold(this, "Caught so far: " + fakes.size() + " fake message" + (fakes.size() == 1 ? "" : "s")
                    + " · " + blocked.size() + " number" + (blocked.size() == 1 ? "" : "s") + " blocked", 14, Ui.DARK));
        }
        shieldBody.addView(status, Ui.margins(this, -1, -2, 0, 4, 0, 8));

        LinearLayout how = Ui.card(this, Ui.WHITE);
        how.addView(Ui.bold(this, "How this scam works", 17, Ui.DARK));
        how.addView(Ui.text(this, "1. A stranger calls: \"I sent you ₹10,000 by mistake.\"\n"
                + "2. Then an SMS comes from a mobile number: \"₹20,000 credited to your A/c…\"\n"
                + "3. He begs you to send money back. But no money ever came — the SMS is fake.\n\n"
                + "✅ Real bank SMS always come from a bank name like VM-SBIUPI or JD-PNBSMS, never from a 10-digit number.\n"
                + "✅ Always check YONO SBI / PNB ONE before sending anyone money back.", 15, Ui.DARK));
        shieldBody.addView(how, Ui.margins(this, -1, -2, 0, 0, 0, 8));

        LinearLayout set = Ui.card(this, Ui.WHITE);
        set.addView(Ui.bold(this, "Settings", 17, Ui.DARK));
        set.addView(toggle("Block the number that sends a fake money SMS", Shield.K_BLOCK_SENDER, true, p));
        set.addView(toggle("Also block strangers who called in the 30 minutes before it", Shield.K_BLOCK_CALLERS, true, p));
        set.addView(toggle("Speak a warning aloud", Shield.K_SPEAK, true, p));
        set.addView(Ui.text(this, "Warning language", 15, Ui.DARK));
        LinearLayout langs = new LinearLayout(this);
        String cur = p.getString(Shield.K_LANG, "en");
        String[][] l = {{"en", "English"}, {"bn", "বাংলা"}, {"hi", "हिन्दी"}};
        for (String[] x : l) {
            boolean sel = x[0].equals(cur);
            Button b = Ui.button(this, x[1], sel ? Ui.GREEN : Ui.LIGHT, sel ? Ui.WHITE : Ui.DARK);
            b.setOnClickListener(v -> {
                p.edit().putString(Shield.K_LANG, x[0]).apply();
                Speaker.warn(this, x[0], 2000000);
                refreshShield();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1f);
            lp.setMargins(dp(3), dp(4), dp(3), dp(4));
            langs.addView(b, lp);
        }
        set.addView(langs);
        shieldBody.addView(set, Ui.margins(this, -1, -2, 0, 0, 0, 8));

        LinearLayout snd = Ui.card(this, Ui.WHITE);
        snd.addView(Ui.bold(this, "Call sound & recording", 17, Ui.DARK));
        snd.addView(toggle("Full call volume at the start of every call", CallAudio.K_MAX_VOL, true, p));
        snd.addView(toggle("Clear voice: phone's noise reduction on (re-applied when you switch speaker/headset)",
                CallAudio.K_NOISE, true, p));
        snd.addView(toggle("Locked phone: \"slide to answer\" only (safe in the pocket)", CallAudio.K_LOCK_SLIDE, true, p));
        snd.addView(toggle("Locked phone: volume button declines a ringing call", CallAudio.K_VOL_REJECT, true, p));
        snd.addView(toggle("Record every call automatically", CallAudio.K_AUTO_REC, false, p));
        snd.addView(toggle("Remove background noise from recordings (engine rumble, traffic, fan)",
                CallAudio.K_CLEAN_REC, true, p));
        snd.addView(toggle("Turn speaker on when recording (records the other person clearly)",
                CallAudio.K_REC_SPEAKER, false, p));
        boolean mic = has(Manifest.permission.RECORD_AUDIO), helper = RecorderService.helperOn(this);
        snd.addView(Ui.text(this, (mic ? "✅" : "❌") + " Microphone permission\n"
                + (helper ? "✅" : "❌") + " \"Private Dialer call recording\" in Accessibility", 14,
                mic && helper ? Ui.GREEN : Ui.ORANGE));
        if (!mic || !helper) {
            Button fix = Ui.button(this, mic ? "Open Accessibility" : "Allow microphone", Ui.ORANGE, Ui.WHITE);
            fix.setOnClickListener(v -> {
                if (!has(Manifest.permission.RECORD_AUDIO)) {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERMS);
                } else {
                    tryStart(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    Toast.makeText(this, "Downloaded apps → Private Dialer call recording → ON", Toast.LENGTH_LONG).show();
                }
            });
            snd.addView(fix, Ui.margins(this, -1, dp(46), 0, 8, 0, 0));
        }
        snd.addView(Ui.text(this, "Android lets apps record the microphone only, not the phone line. "
                + "His own voice is recorded clearly; the other person is clear on speaker and quieter on the earpiece. "
                + "Recordings are in the 🎙 Recordings tab.", 13, Ui.GREY));
        shieldBody.addView(snd, Ui.margins(this, -1, -2, 0, 0, 0, 8));

        shieldBody.addView(wide("🔍  Check a message", Ui.BLUE, Ui.WHITE, this::checkMessage));
        shieldBody.addView(wide("📩  Scan my SMS (last 30 days)", Ui.LIGHT, Ui.BLUE, this::scanInbox));
        shieldBody.addView(wide("⛔  Block a number", Ui.LIGHT, Ui.RED, this::blockNumberDialog));
        shieldBody.addView(wide("🔊  Test the warning voice", Ui.LIGHT, Ui.DARK,
                () -> Speaker.warn(this, p.getString(Shield.K_LANG, "en"), 2000000)));
        if (isXiaomi()) shieldBody.addView(wide("⚙  Xiaomi / Poco settings", Ui.LIGHT, Ui.DARK, this::miuiSettings));

        if (!fakes.isEmpty()) {
            shieldBody.addView(header("Fake messages caught"));
            for (Store.Fake f : fakes) {
                LinearLayout c = Ui.card(this, Ui.RED_BG);
                c.addView(Ui.bold(this, "Fake " + ScamDetector.rupees(f.paise) + " from " + Num.pretty(f.raw), 16, Ui.RED));
                c.addView(Ui.text(this, Ui.full(f.at), 13, Ui.GREY));
                TextView body = Ui.text(this, f.body, 14, Ui.DARK);
                body.setMaxLines(4);
                body.setEllipsize(TextUtils.TruncateAt.END);
                c.addView(body);
                shieldBody.addView(c, Ui.margins(this, -1, -2, 0, 0, 0, 6));
            }
        }

        shieldBody.addView(header("Blocked numbers (" + blocked.size() + ")"));
        if (blocked.isEmpty()) {
            shieldBody.addView(Ui.text(this, "None yet.", 15, Ui.GREY));
        }
        for (Store.Blocked b : blocked) {
            LinearLayout c = Ui.card(this, Ui.WHITE);
            c.setOrientation(LinearLayout.HORIZONTAL);
            c.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout t = new LinearLayout(this);
            t.setOrientation(LinearLayout.VERTICAL);
            t.addView(Ui.bold(this, Contacts.name(this, b.raw), 17, Ui.DARK));
            t.addView(Ui.text(this, b.reason, 13, Ui.GREY));
            c.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            Button un = Ui.button(this, "Unblock", Ui.LIGHT, Ui.BLUE);
            un.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Unblock " + Num.pretty(b.raw) + "?")
                    .setMessage("Only unblock if you are sure this is not a scammer.")
                    .setPositiveButton("Unblock", (d, w) -> unblock(b.raw))
                    .setNegativeButton("Cancel", null)
                    .show());
            c.addView(un);
            shieldBody.addView(c, Ui.margins(this, -1, -2, 0, 0, 0, 6));
        }
    }

    private View toggle(String label, String key, boolean def, SharedPreferences p) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(15);
        s.setTextColor(Ui.DARK);
        s.setChecked(p.getBoolean(key, def));
        s.setPadding(0, dp(10), 0, dp(10));
        s.setOnCheckedChangeListener((b, checked) -> p.edit().putBoolean(key, checked).apply());
        return s;
    }

    private View wide(String label, int bg, int fg, Runnable r) {
        Button b = Ui.button(this, label, bg, fg);
        b.setOnClickListener(v -> r.run());
        b.setLayoutParams(Ui.margins(this, -1, dp(52), 0, 0, 0, 8));
        return b;
    }

    private TextView header(String s) {
        TextView t = Ui.bold(this, s, 18, Ui.DARK);
        t.setPadding(dp(4), dp(14), 0, dp(6));
        return t;
    }

    private void checkMessage() {
        EditText in = new EditText(this);
        in.setHint("Paste the SMS here");
        in.setMinLines(4);
        in.setGravity(Gravity.TOP);
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(in);
        new AlertDialog.Builder(this)
                .setTitle("Check a message")
                .setMessage("Long-press the SMS in Messages → Copy, then paste it here.")
                .setView(wrap)
                .setPositiveButton("Check", (d, w) -> showVerdict(in.getText().toString()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showVerdict(String text) {
        ScamDetector.Verdict v = ScamDetector.check("+919999999999", text);   // as if from an unknown mobile number
        String title, msg;
        if (v.level == ScamDetector.FAKE) {
            title = "❌ FAKE — do not send money";
            msg = v.why;
        } else if (v.level == ScamDetector.SUSPECT) {
            title = "⚠ Very likely FAKE";
            msg = v.why + "\n\nIf it came from a 10-digit mobile number, it is fake.";
        } else if (v.level == ScamDetector.WARN) {
            title = "⚠ Check your bank app first";
            msg = v.why;
        } else {
            title = "No money claim found";
            msg = "This message does not say that money was sent or credited.";
        }
        msg += "\n\nIf the sender is a bank name like VM-SBIUPI or JD-PNBSMS, it came from the bank. "
                + "If it is a mobile number, it did not.";
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show();
    }

    private void scanInbox() {
        if (!Shield.canReadSms(this)) {
            askPerms();
            return;
        }
        Toast.makeText(this, "Checking your messages…", Toast.LENGTH_SHORT).show();
        io.execute(() -> {
            List<Shield.Found> found = Shield.scan(this, 30);
            main.post(() -> showScan(found));
        });
    }

    private void showScan(List<Shield.Found> found) {
        if (found.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("All clear")
                    .setMessage("No fake money messages from unknown mobile numbers in the last 30 days.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        StringBuilder b = new StringBuilder();
        Set<String> numbers = new HashSet<>();
        for (Shield.Found f : found) {
            numbers.add(Num.key(f.sender));
            b.append("• ").append(ScamDetector.rupees(f.verdict.paise)).append(" from ").append(Num.pretty(f.sender))
                    .append("  (").append(Ui.full(f.at)).append(")\n");
        }
        new AlertDialog.Builder(this)
                .setTitle("Found " + found.size() + " fake money message" + (found.size() == 1 ? "" : "s"))
                .setMessage(b.toString().trim())
                .setPositiveButton("Block " + numbers.size() + " number" + (numbers.size() == 1 ? "" : "s"), (d, w) ->
                        io.execute(() -> {
                            for (Shield.Found f : found) {
                                Shield.block(this, f.sender, "Sent a fake " + ScamDetector.rupees(f.verdict.paise)
                                        + " credit SMS · " + Ui.full(f.at));
                                if (!Store.get(this).hasFake(f.sender, f.at)) {
                                    Store.get(this).addFake(f.sender, f.verdict.paise, f.body, f.at);
                                }
                            }
                            main.post(this::refreshShield);
                        }))
                .setNegativeButton("Not now", null)
                .show();
    }

    private void blockNumberDialog() {
        EditText in = new EditText(this);
        in.setHint("Phone number");
        in.setInputType(InputType.TYPE_CLASS_PHONE);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(in);
        new AlertDialog.Builder(this)
                .setTitle("Block a number")
                .setView(wrap)
                .setPositiveButton("Block", (d, w) -> {
                    String n = in.getText().toString().trim();
                    if (Num.digits(n).length() < 5) return;
                    io.execute(() -> {
                        Shield.block(this, n, "Blocked by you · " + Ui.full(System.currentTimeMillis()));
                        main.post(this::refreshShield);
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ================================================================ list adapter

    interface Binder {
        View bind(Object item);
    }

    static final class RowAdapter extends BaseAdapter {
        private final Binder binder;
        private List<Object> items = new ArrayList<>();

        RowAdapter(Binder b) {
            binder = b;
        }

        void set(List<?> l) {
            items = new ArrayList<>(l);
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int i) {
            return items.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            return binder.bind(items.get(i));
        }
    }
}
