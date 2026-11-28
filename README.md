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

## Locked phone (iPhone style)

- Phone locked / in the pocket: the call screen shows only **slide to answer** — no buttons a pocket can press by mistake.
- Pressing a volume button while it rings on a locked phone **declines** the call. Unlocked: normal Answer / Decline buttons, and volume just silences the ringtone.
- Both can be switched off in Shield → Call sound & recording.

## Call sound & recording

- Full call volume and the phone's noise reduction switched on when a call connects; **Loud** button pushes the call volume to maximum.
  (The v1.1 hearing-aid boost cut the audio on the Poco M3, so it was removed; every call switches it off again.)
- **Record** button on the call screen (no beep, the call is not touched), optional auto-record. Saved in Recordings/Call Recordings; listed in the 🎙 Recordings tab (search, grouped by day, built-in player, share, delete).
- **Noise-cleaned recordings** (`Denoiser.java`, tested in `tests/DenoiserTest.java`): 100 Hz rumble filter for engine/road noise, then spectral noise suppression (Wiener gain per frequency band, tracked noise floor). On test audio: background noise ~22 dB quieter, voice ~12 dB clearer, voice level kept. Plus the phone's own NoiseSuppressor / AutomaticGainControl where available.
- Live calls: Android gives apps no access to the call's microphone path, so the app re-applies the phone's own noise reduction whenever the sound moves between earpiece / speaker / headset.
- Android only allows recording the microphone, and only with "Private Dialer call recording" turned on in Accessibility. His voice records clearly; the other person is clear on speaker.

Saved contacts are never blocked automatically.
There's also a "Check a message" box, a 30-day SMS scan, and a list of blocked numbers.

## Setup on the phone

1. Install `Private-Dialer.apk`.
2. Open it → **Set as phone app** → **Allow** permissions → **Turn on call blocking**.
3. Xiaomi/Poco: turn on **Autostart**, **Show on Lock screen**, and **Display pop-up windows while running in background**.

Private Messages stays the SMS app. Private Dialer only reads a copy of each SMS.

## Build

GitHub Actions builds the APK on every push (`.github/workflows/build.yml`).
The signing key is `signing/release.jks.enc`, unlocked by the `KEYSTORE_PASS` repo secret, so every build is signed the same way and installs as an update.
Latest APK: https://github.com/shivarghyadas-code/Private-dialer./releases/latest/download/Private-Dialer.apk
The detector's tests are in `tests/` (`javac` + `java`, no Android needed).
