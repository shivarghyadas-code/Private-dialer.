package com.shivarghya.dialer;

/** Phone-number helpers. Pure Java (no Android), so it is unit-tested off the phone. */
final class Num {
    private Num() {}

    static String digits(String n) {
        if (n == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char ch = n.charAt(i);
            if (ch >= '0' && ch <= '9') b.append(ch);
        }
        return b.toString();
    }

    static boolean hasLetter(String n) {
        if (n == null) return false;
        for (int i = 0; i < n.length(); i++) if (Character.isLetter(n.charAt(i))) return true;
        return false;
    }

    /**
     * A real person's mobile / landline number (10+ digits, no letters).
     * Banks send from names like "VM-SBIUPI-S", never from a number like this.
     */
    static boolean isPersonal(String n) {
        return n != null && !hasLetter(n) && digits(n).length() >= 10;
    }

    /** Key used to compare numbers: last 10 digits (+91 98123 45678 == 098123 45678 == 9812345678). */
    static String key(String n) {
        if (n == null) return "";
        String d = digits(n);
        if (d.length() >= 10) return d.substring(d.length() - 10);
        if (!d.isEmpty() && !hasLetter(n)) return d;
        return n.trim().toLowerCase(java.util.Locale.ROOT);
    }

    static boolean same(String a, String b) {
        if (a == null || b == null) return false;
        String x = key(a);
        return !x.isEmpty() && x.equals(key(b));
    }

    /** "+919812345678" for Indian numbers, otherwise the number as given. */
    static String e164(String n) {
        if (n == null) return "";
        String d = digits(n);
        if (hasLetter(n)) return n.trim();
        if (d.length() == 10) return "+91" + d;
        if (d.length() == 11 && d.startsWith("0")) return "+91" + d.substring(1);
        if (d.length() == 12 && d.startsWith("91")) return "+" + d;
        return n.trim();
    }

    /** "+91 98123 45678" */
    static String pretty(String n) {
        if (n == null || n.trim().isEmpty()) return "Private number";
        String e = e164(n);
        if (e.startsWith("+91") && e.length() == 13) {
            return "+91 " + e.substring(3, 8) + " " + e.substring(8);
        }
        return n.trim();
    }
}
