package com.shivarghya.dialer;

public class DetectorTest {
    static int fails = 0, n = 0;

    static void expect(int level, long rupees, String sender, String body) {
        n++;
        ScamDetector.Verdict v = ScamDetector.check(sender, body);
        boolean ok = v.level == level && (rupees < 0 || v.paise == rupees * 100);
        if (!ok) {
            fails++;
            System.out.println("FAIL want=" + level + "/" + rupees + " got=" + v.level + "/" + v.paise + "  [" + sender + "] " + body);
        }
    }

    public static void main(String[] a) {
        int FAKE = ScamDetector.FAKE, SUS = ScamDetector.SUSPECT, WARN = ScamDetector.WARN, NONE = ScamDetector.NONE;
        // --- fake bank-style credit messages from mobile numbers ---
        expect(FAKE, 20000, "+919812345678", "Dear Customer, Your A/c XX4521 is credited with Rs.20,000.00 on 28-11-26 by UPI Ref no 433212345678. Avl Bal Rs.20,540.00 -SBI");
        expect(FAKE, 20000, "9812345678", "Rs 20000 credited to your account. Txn id 87654321");
        expect(FAKE, 20000, "+91 98123 45678", "INR 20,000.00 deposited to A/c No. XXXXXXXX1234 on 28-Nov-2026 through IMPS. -PNB");
        expect(FAKE, 20000, "09812345678", "Your a/c no. XX1234 is credited by Rs.20000.00 on 28Nov26 transfer from RAHUL KUMAR Ref No 512345678901 -SBI");
        expect(FAKE, 20000, "+919812345678", "Dear SBI User, your A/c X7788-credited by Rs.20000 on 28Nov26 transfer from 9876543210 Ref No 434512345678 -SBI");
        expect(FAKE, 20000, "+919812345678", "₹20,000 credited to your account **1234 via UPI.");
        expect(FAKE, 20000, "+919812345678", "Rs.20,000/- has been credited to your bank account. Ref 99887766");
        expect(FAKE, 10000, "+917001234567", "Sir I sent 10000 rupees by mistake to your number please return");
        expect(FAKE, 10000, "+917001234567", "bhai galti se 10000 bhej diya, please wapas kar do");
        expect(FAKE, 20000, "+917001234567", "Dada 20000 taka bhul kore pathiyechi, ferot din please");
        expect(FAKE, 20000, "+917001234567", "I have transferred Rs 20000 wrongly, kindly return 10000 to my number");
        expect(FAKE, 5000, "+917001234567", "Rs 5000 sent by mistake please send back");
        expect(FAKE, 20000, "+917001234567", "आपके खाते में 20000 रुपये जमा हुए हैं। Ref 4455");
        expect(FAKE, 20000, "+917001234567", "Dear customer Rs 20000 credited in your a/c");
        // --- suspect (crude, no bank details) ---
        expect(SUS, 20000, "+919812345678", "20000 rupees credited to your account");
        // --- gentle warning ---
        expect(WARN, 5000, "+919812345678", "Sir booking amount Rs 5000 sent on PhonePe");
        expect(WARN, 2000, "+919812345678", "paid 2000 rs by gpay, check");
        // --- real bank messages (sender name) → never flagged ---
        expect(NONE, -1, "VM-SBIUPI-S", "Dear SBI User, your A/c X4521-credited by Rs.20000 on 28Nov26 transfer from RAHUL Ref No 434512345678 -SBI");
        expect(NONE, -1, "JD-PNBSMS-S", "INR 20,000.00 deposited to A/c No. XX1234 through IMPS -PNB");
        expect(NONE, -1, "AD-HDFCBK", "Rs 500 credited to a/c **1234");
        expect(NONE, -1, "56161", "Rs 500 credited to a/c **1234");
        // --- normal personal messages → not flagged ---
        expect(NONE, -1, "+919812345678", "Hi, call me when free");
        expect(NONE, -1, "+919812345678", "Truck will reach at 5 pm, 2 drivers");
        expect(NONE, -1, "+919812345678", "Pay Rs 200 for the trip tomorrow");
        expect(NONE, -1, "+919812345678", "Rs 500 debited from your a/c XX1234");
        expect(NONE, -1, "+919812345678", "Your OTP is 123456 for Rs 500 credit");
        expect(NONE, -1, "+919812345678", "Meet me on 28/11 at 10:30");
        expect(NONE, -1, "+919812345678", "I sent the photo by mistake, ignore");
        expect(NONE, -1, null, "Rs 20000 credited to your a/c XX12");
        expect(NONE, -1, "+919812345678", "");

        // Num helpers
        n++; if (!Num.same("+91 98123-45678", "09812345678")) { fails++; System.out.println("FAIL Num.same"); }
        n++; if (!"+91 98123 45678".equals(Num.pretty("9812345678"))) { fails++; System.out.println("FAIL pretty " + Num.pretty("9812345678")); }
        n++; if (!"+919812345678".equals(Num.e164("098123 45678"))) { fails++; System.out.println("FAIL e164"); }
        n++; if (Num.isPersonal("VM-SBIUPI")) { fails++; System.out.println("FAIL isPersonal"); }
        n++; if (!"₹1,25,000.50".equals(ScamDetector.rupees(12500050))) { fails++; System.out.println("FAIL rupees " + ScamDetector.rupees(12500050)); }

        System.out.println((n - fails) + "/" + n + " passed");
        System.exit(fails == 0 ? 0 : 1);
    }
}
