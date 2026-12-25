# PocketHF

HF digital modes on an Android phone, by **Hamer Radio Labs** (Bub's Garage).
The phone does everything: radio audio goes through a DigiRig to PocketHF, and PocketHF
decodes it and transmits back. No computer in the chain, and no internet needed.

**Version 1.1.0**: FT8, FT4, JS8, CW, RTTY and PSK31, receive and transmit, with POTA logging. Works off grid.

## What it does

**FT8 and FT4**
- Decodes every 15 s (FT8) or 7.5 s (FT4) slot, with SNR, DT and frequency for each signal
- Call CQ, or tap a decode to answer: PocketHF runs the whole exchange (grid, report, RR73, 73)
  like WSJT-X, and shows which step it's at
- Free text (up to 13 characters), tap-the-waterfall to pick where you transmit
- Decodes are marked: P = CQ POTA, * = a grid you haven't worked, ✓ = already in your log

**Radio connection**
- DigiRig or any USB sound card, with DigiRig PTT or the radio's VOX
- BTech UV-Pro, UV-50Pro, GMRS-Pro, Radioddity GA-5WB and Vero VR-N76 over Bluetooth: audio
  and keying, no cable, no VOX
- Other Bluetooth radios (experimental): audio over the Bluetooth headset link, keyed by VOX

**JS8**
- Weak-signal keyboard chat that works with JS8Call: NORMAL, FAST, TURBO and SLOW speeds
- Band activity with long messages put back together, a list of stations heard with SNR and grid
- Pick a station and type to it, or tap CQ, heartbeat, SNR?, GRID?, HEARING?, ACK, 73
- Stored messages (MSG, checksummed like JS8Call) and AUTO answers to SNR?, GRID? and HEARING?
- Messages to you are highlighted and buzz the phone; contacts log as MFSK / JS8
- GhostNet presets: 80m 3.575, 40m 7.107 and 20m 14.107, with @GHOSTNET traffic highlighted

**CW, RTTY and PSK31**
- Tap a signal on the waterfall to copy it; CW finds the strongest signal and matches its speed by itself
- Type a message or pick a ready-made one (CQ, answer, report, 73); it goes out on the tone you're copying
- CW goes out as a clean keyed tone on USB, so it works with radios that have no key jack

**Logging and Parks on the Air**
- Finished FT8/FT4 contacts log themselves; CW, RTTY and PSK31 offer a one-tap log when you send 73
- ADIF export for QRZ, LoTW or any logger, plus one file per POTA activation named the way POTA wants
- Set your park and every contact logs with it; the screen counts toward the 10 for an activation
- SPOT ME posts your call, park, frequency and mode to pota.app (when you have signal)
- Find parks near you from GPS and POTA's park list, even with no signal once the list is on the phone

**Off grid**
- Off-grid mode turns off everything that uses the internet in one switch
- Clock from GPS (no signal needed) or from WWV / WWVH by radio, grid square from GPS
- Map of stations heard (built in, no downloads), with distance and bearing
- The phone buzzes when someone calls you, even with the screen off
- Log backup to a folder on the phone or an SD card after every contact

**The rest**
- Scrolling waterfall, 0 to 3000 Hz
- Band and mode pickers with the usual frequencies (you tune the radio; no CAT control yet)
- PTT through the DigiRig (RTS line) or the radio's VOX; adjustable TX level; 10 s tune tone
- In-app updates from GitHub releases (off in off-grid mode)
- The HRL look from PocketPacket, Go Bag Command and APRS2TAK: 44-column screens, themes and CRT lines

## What you need

- An Android phone with Android 8.0 or newer and USB-C (OTG)
- An HF radio with SSB, and a DigiRig (or any USB sound card) with the cable for your radio.
  Transmitting needs the cable to the radio's mic jack (audio and PTT).
- An amateur radio license to transmit. Receiving needs no license.

## Install

Download the APK from the [Releases](../../releases) page, open it on the phone, and allow
installing from that source when Android asks. After that, PocketHF updates itself
(CONFIG 8).

## Build from source

With Android Studio: open this folder and press Run. From the command line (needs the
Android SDK, which Android Studio installs):

    ./gradlew assembleDebug
    adb install -r app/build/outputs/apk/debug/app-debug.apk

To have the POTA park list built in (for finding parks with no signal on a fresh install),
put POTA's `all_parks_ext.csv` (from pota.app) at `app/src/main/assets/pota_parks.csv`
before building. Otherwise, load it on the phone with TRANSMIT 7 > Load park list from a file.

## Desktop tests

The radio code (`app/src/main/java/.../core`) has no Android code in it, so it can be tested on
any computer with Java 17:

    git clone https://github.com/kgoba/ft8_lib /tmp/ft8_lib
    javac -d /tmp/hf app/src/main/java/com/bubsgarage/pockethf/core/*.java tools/*.java
    java -cp /tmp/hf FtxTest /tmp/ft8_lib/test/wav
    java -cp /tmp/hf QsoTest
    java -cp /tmp/hf TxLoopTest
    java -cp /tmp/hf CwTest      # add the path to a CW .wav to decode it too
    java -cp /tmp/hf KbTest
    java -cp /tmp/hf PotaTest
    java -cp /tmp/hf UpdateTest
    java -cp /tmp/hf Js8Test
    java -cp /tmp/hf Js8MsgTest
    java -cp /tmp/hf Js8ChatTest
    java -cp /tmp/hf BtRateTest
    java -cp /tmp/hf SbcTest
    java -cp /tmp/hf WwvTest

Replay a CW recording from the app (CW speed menu > Record CW audio) into the decoder:

    adb pull /sdcard/Android/data/com.bubsgarage.pockethf/files/cw/ .
    java -cp /tmp/hf CwReplay cw/cw-YYYYMMDD-HHMMSS.wav "TEXT THAT WAS SENT"

- **FtxTest**: message packing, FT8/FT4 encode-decode round trips in noise, tones matching
  ft8_lib, and the 22 real WSJT-X recordings in ft8_lib (PocketHF decodes exactly what
  ft8_lib's own C decoder does).
- **QsoTest**: two simulated stations through full contacts, with lost messages.
- **TxLoopTest**: every kind of message through the transmit audio path and back.
- **CwTest** and **KbTest**: CW, RTTY and PSK31 through noise and mistuning.
- **PotaTest**: park references, the spot message, the park finder and the POTA log fields.
- **Js8Test**: the JS8 encoder against JS8Call's parity-check tables, and all four speeds
  through noise with several stations at once.
- **Js8MsgTest**: typed text to JS8 frames and back (heartbeats, directed commands, compound
  calls, Huffman and dictionary data, MSG checksums), plus JS8Call's desktop behaviour.
- **Js8ChatTest**: stations sending over several periods through the radio path; messages
  come back whole and commands get JS8Call's answers.
- **BtRateTest**: FT8 still decodes when the audio arrives at Bluetooth's 16 kHz or 8 kHz.
- **SbcTest**: the SBC codec matches Google's libsbc test vectors bit for bit, tones survive a
  round trip, and FT8 decodes after going through SBC at 32 kHz.
- **WwvTest**: the WWV clock finds a phone clock that's fast or slow (by milliseconds or seconds)
  from simulated WWV audio with noise, and reports nothing on noise alone.

## Releases

See `RELEASING.md`: signing key, version bump, and publishing the APK on GitHub so the
in-app update finds it.

## Credits

- FT8/FT4: a Java port of [ft8_lib](https://github.com/kgoba/ft8_lib) by Karlis Goba (MIT),
  which follows WSJT-X by K1JT and team
- CW decoder: a Java port of [ZBM2 CW Tool](https://github.com/ko6ejv/zbm2-cw-tool) by
  Deric Knight KO6EJV (MIT)
- POTA spotting and park finder: modeled on [hConsole](https://github.com/ko6ejv/hConsole)
  by KO6EJV (MIT)
- JS8: frame format, code tables and protocol from [JS8Call](https://js8call.com) by Jordan Sherer
  KN4CRD, via [JS8Call-improved](https://github.com/JS8Call-improved/JS8Call-improved) (GPL-3.0)
- JS8 deeper decoding (soft likelihoods, ordered statistics decoding): from
  [js8core](https://github.com/JS8Call-improved/JS8Core) by Kelly-Shane Fuller (MIT)
- WWV clock: a Java port of the WWV decoder in [GPS UTC Clock](https://github.com/doodlecomms/gps_utc_clock)
  by Robert Russo, Doodle comms (MIT)
- Bluetooth radio audio and SBC codec: from [HTCommander](https://github.com/Ylianst/HTCommander) by
  Ylian Saint-Hilaire and [benlink](https://github.com/khusmann/benlink) by Kyle Husmann (Apache-2.0)
- Map outlines: [world.geo.json](https://github.com/johan/world.geo.json) (public domain, from Natural Earth)
- Font: DejaVu Sans Mono

## License

GPL version 3 or later. See `LICENSE` and `THIRD-PARTY-NOTICES.md`. The JS8 mode is built from
JS8Call, which is GPL, so the app as a whole is GPL. Code that came from MIT projects keeps its MIT
notice.
