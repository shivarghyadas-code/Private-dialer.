# Private Dialer

A private phone app for Baba's Poco M3: keypad, call history, contacts, its own call screen, and **Scam Shield**.

## Scam Shield: the "money sent by mistake" scam

1. A stranger calls: "I sent you ₹10,000 by mistake."
2. Then an SMS comes **from a mobile number**: "₹20,000 credited to your A/c XX1234 …"
3. He asks for money back, but no money ever arrived.

Real bank SMS always come from a sender **name** (VM-SBIUPI-S, JD-PNBSMS …), never from a 10-digit number.
Private Dialer checks every incoming SMS (offline, nothing leaves the phone). When it finds a fake credit message, it:

- blocks the sender's number (in Android's own block list, so calls never ring),
- also blocks strangers who called in the 30 minutes before the SMS (can be switched off),
- shows an alert with an **Unblock** button and speaks a warning (English / বাংলা / हिन्दी),
- shows a red warning on the call screen for unknown callers for 3 hours afterwards.

Saved contacts are never blocked automatically.
There's also a "Check a message" box, a 30-day SMS scan, and a list of blocked numbers.

## Setup on the phone

1. Install `Private-Dialer.apk`.
2. Open it → **Set as phone app** → **Allow** permissions → **Turn on call blocking**.
3. Xiaomi/Poco: turn on **Autostart**, **Show on Lock screen**, and **Display pop-up windows while running in background**.

Private Messages stays the SMS app. Private Dialer only reads a copy of each SMS.

## Build

GitHub Actions builds the APK on every push (`.github/workflows/build.yml`).
The detector's tests are in `tests/` (`javac` + `java`, no Android needed).
