package com.shivarghya.dialer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spots the "I sent you money by mistake" scam.
 *
 * The trick: a stranger calls and says "I sent ₹10,000 to you by mistake", then sends an SMS
 * from his own mobile number made to look like a bank message ("Rs 20,000 credited to your
 * A/c XX1234 …") and asks for money back. No money ever arrived.
 *
 * The key fact: real bank SMS in India always come from a sender NAME (VM-SBIUPI-S, AD-PNBSMS,
 * JD-HDFCBK …), never from a 10-digit mobile number. So a "money credited" SMS from a mobile
 * number is fake.
 *
 * Pure Java (no Android), so it is unit-tested off the phone.
 */
final class ScamDetector {
    private ScamDetector() {}

    /** Nothing suspicious. */
    static final int NONE = 0;
    /** Mentions money sent, from an unknown number. Only a gentle "check your bank app" note. */
    static final int WARN = 1;
    /** Looks like a credit message but not bank-styled. Becomes FAKE if a stranger called just before. */
    static final int SUSPECT = 2;
    /** Fake bank-credit message / "sent by mistake, return it" message. Block. */
    static final int FAKE = 3;

    static final class Verdict {
        final int level;
        final long paise;
        final String why;

        Verdict(int level, long paise, String why) {
            this.level = level;
            this.paise = paise;
            this.why = why;
        }

        boolean fake() { return level == FAKE; }
    }

    private static final Verdict NOTHING = new Verdict(NONE, -1, null);

    private static final int F = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final String NUM = "([0-9][0-9,]*(?:\\.[0-9]{1,2})?)";

    /** ₹20,000 · Rs.20000 · Rs 20,000.00 · INR 20000 */
    private static final Pattern CUR_BEFORE = Pattern.compile(
            "(?:₹|(?<![a-z])rs\\.?|(?<![a-z])inr\\.?|(?<![a-z])rupees?)\\s*:?\\s*" + NUM, F);
    /** 20000 rupees · 20,000 Rs · 20000/- · 20000 taka · ২০০০০ is not handled (Bengali digits are rare in SMS) */
    private static final Pattern CUR_AFTER = Pattern.compile(
            NUM + "\\s*(?:rupees?\\b|rs\\b|inr\\b|/-|taka\\b|tk\\b|টাকা|রুপি|रुपये|रुपए|रुपया|रु)", F);
    /** "credited by 20000.00" (SBI style) · "sent 10000 by mistake" */
    private static final Pattern MOVED = Pattern.compile(
            "(?:credited|deposited|received|sent|send|transferred|transfer|paid|pay|gave|given)"
                    + "\\s+(?:with|by|for|of|you|to you|u)?\\s*:?\\s*" + NUM + "(?![0-9/:\\-])", F);
    /** "10000 bhej diya" · "10000 sent" */
    private static final Pattern MOVED_AFTER = Pattern.compile(
            "(?<![0-9/:\\-])" + NUM + "\\s+(?:bhej|bheja|sent|transferred|credited|pathiye|pathal|পাঠি|भेज)", F);

    /** "Avl Bal Rs 20,540.00" — removed before looking for the credited amount. */
    private static final Pattern BALANCE = Pattern.compile(
            "(?:avl\\.?\\s*bal(?:ance)?|available\\s+bal(?:ance)?|clear\\s+bal(?:ance)?|\\bbal(?:ance)?)"
                    + "\\b[^0-9]{0,20}[0-9][0-9,]*(?:\\.[0-9]{1,2})?", F);

    /** How a bank says money came in. */
    private static final Pattern CREDIT_FORMAL = Pattern.compile(
            "\\bcredited\\b|\\bdeposited\\b|\\bcredit(?:ed)?\\s+(?:to|in|into|of)\\b|\\bcr\\.?\\s+(?:to|in)\\b"
                    + "|\\b(?:added|received)\\s+(?:to|in|into)\\s+your\\s+(?:a/c|ac|acct|account|bank)"
                    + "|জমা|जमा", F);

    /** How a person says money was sent. */
    private static final Pattern SENT_STORY = Pattern.compile(
            "\\b(?:sent|send|transferred|transfer|paid|pay|credited|deposited|received|gave|given|bheja|bhej|pathiyechi|pathalam)\\b"
                    + "|পাঠিয়েছি|পাঠালাম|भेजा|भेजे|भेज", F);

    /** The scam story itself. */
    private static final Pattern MISTAKE = Pattern.compile(
            "\\bby\\s+mistake\\b|\\bmistaken(?:ly)?\\b|\\bmistake\\b|\\bwrongly\\b|\\bwrong\\s+(?:number|account|a/c|upi|transfer|person)"
                    + "|\\bgal[a]?ti\\b|\\bbh[o]?ol\\b|\\bbhul\\b|ভুল|गलती|गलत"
                    + "|\\b(?:please|pls|plz|kindly)\\s+(?:return|send\\s+(?:it\\s+)?back|refund)"
                    + "|\\breturn\\s+(?:it|the|my|back|money|amount|that|this)\\b|\\bsend\\s+(?:it\\s+|the\\s+money\\s+|money\\s+)?back\\b"
                    + "|\\bwap[a]?s\\b|\\bferot\\b|ফেরত|वापस", F);

    /** Things only a bank message has: masked account, balance, reference number, bank name. */
    private static final Pattern BANK_STRONG = Pattern.compile(
            "x{2,}\\s?\\d{2,}|\\*{2,}\\s?\\d{2,}|\\b(?:a/c|ac|acct|account)\\s*(?:no\\.?|number)?\\s*:?\\s*[x*]+\\d+"
                    + "|\\bavl\\.?\\s*bal|\\bavailable\\s+bal|\\bclear\\s+bal|\\bbal(?:ance)?\\s*(?:is|:)?\\s*(?:rs|inr|₹)"
                    + "|\\bref(?:\\.|erence)?\\s*(?:no|num|number|id)?\\b|\\butr\\b|\\btxn\\b|\\btrxn\\b|\\btransaction\\s+(?:id|no)"
                    + "|\\bimps\\b|\\bneft\\b|\\brtgs\\b|\\bupi\\b"
                    + "|\\b(?:sbi|pnb|hdfc|icici|axis|kotak|baroda|bob|canara|boi|idbi|uco|iob|indusind|federal|ippb)\\b"
                    + "|\\b(?:union|yes|indian|central|punjab national|state)\\s+bank\\b|\\bbank\\s+of\\s+(?:india|baroda)\\b"
                    + "|\\bdear\\s+(?:customer|user|sir/madam|account\\s+holder)", F);

    /** Loosely bank-ish words a person might also use. */
    private static final Pattern BANK_WEAK = Pattern.compile(
            "\\b(?:a/c|acct|account|bank|phonepe|phone\\s+pe|gpay|google\\s+pay|paytm|bhim|upi)\\b", F);

    private static final Pattern DEBIT = Pattern.compile(
            "\\b(?:debited|withdrawn|withdrawal|spent|deducted|debit\\s+of)\\b", F);

    /** OTPs, offers, loans: not this scam. */
    private static final Pattern OTHER = Pattern.compile(
            "\\b(?:otp|one\\s+time\\s+password|verification\\s+code|loan\\s+approved|cashback|lottery|recharge)\\b", F);

    static Verdict check(String sender, String body) {
        if (body == null || body.trim().isEmpty()) return NOTHING;
        if (!Num.isPersonal(sender)) return NOTHING;           // bank / company name or short code → not this scam
        String t = body.replace('\n', ' ').replace('\u00A0', ' ').replaceAll("\\s+", " ");

        long paise = amount(t);
        if (paise <= 0) return NOTHING;
        if (OTHER.matcher(t).find()) return NOTHING;

        boolean credit = CREDIT_FORMAL.matcher(t).find();
        boolean story = SENT_STORY.matcher(t).find();
        boolean mistake = MISTAKE.matcher(t).find();
        boolean strong = BANK_STRONG.matcher(t).find();
        boolean weak = BANK_WEAK.matcher(t).find();
        boolean debit = DEBIT.matcher(t).find();

        if (debit && !credit) return NOTHING;                     // a debit alert copy — a different trick

        if (credit && strong) {
            return new Verdict(FAKE, paise, "It looks like a bank \"money credited\" message, but it came from a "
                    + "mobile number. Real bank messages always come from a bank name like VM-SBIUPI.");
        }
        if (mistake && (story || credit)) {
            return new Verdict(FAKE, paise, "It says money was sent \"by mistake\" and asks for it back. "
                    + "This is the well-known wrong-transfer scam.");
        }
        if (credit && weak) {
            return new Verdict(SUSPECT, paise, "It says money was credited to your account, but it came from a "
                    + "mobile number, not from your bank.");
        }
        if ((story || credit) && weak) {
            return new Verdict(WARN, paise, "It says money was sent to you. Check your bank app before believing it.");
        }
        return NOTHING;
    }

    /** The money amount in the text (balance ignored), in paise. -1 if none. */
    static long amount(String text) {
        if (text == null) return -1;
        String t = BALANCE.matcher(text).replaceAll(" ");
        Matcher m = CUR_BEFORE.matcher(t);
        if (m.find()) return toPaise(m.group(1));
        m = CUR_AFTER.matcher(t);
        if (m.find()) return toPaise(m.group(1));
        m = MOVED.matcher(t);
        while (m.find()) {
            long p = toPaise(m.group(1));
            if (p >= 100 * 100) return p;    // a bare number after "sent" must be at least ₹100 (not a date / time)
        }
        m = MOVED_AFTER.matcher(t);
        while (m.find()) {
            long p = toPaise(m.group(1));
            if (p >= 100 * 100) return p;
        }
        return -1;
    }

    private static long toPaise(String s) {
        try {
            String clean = s.replace(",", "");
            if (clean.endsWith(".")) clean = clean.substring(0, clean.length() - 1);
            long p = new BigDecimal(clean).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
            return p > 0 ? p : -1;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** ₹20,000 · ₹1,25,000.50 (Indian grouping) */
    static String rupees(long paise) {
        if (paise <= 0) return "money";
        long r = paise / 100;
        int p = (int) (paise % 100);
        String s = Long.toString(r);
        String grouped;
        if (s.length() <= 3) {
            grouped = s;
        } else {
            String last3 = s.substring(s.length() - 3);
            String rest = s.substring(0, s.length() - 3);
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < rest.length(); i++) {
                if (i > 0 && (rest.length() - i) % 2 == 0) b.append(',');
                b.append(rest.charAt(i));
            }
            grouped = b + "," + last3;
        }
        return "₹" + grouped + (p > 0 ? "." + String.format(Locale.US, "%02d", p) : "");
    }
}
