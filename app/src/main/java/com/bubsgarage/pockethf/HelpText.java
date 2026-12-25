package com.bubsgarage.pockethf;

/**
 * In-app help pages. Same markup as PocketPacket and APRS2TAK:
 *   "# TITLE" heading, "- " bullet, "1. " step, "> " tip, "! " warning,
 *   "@action|Label" button row, "" blank line, anything else is a paragraph.
 */
final class HelpText {

    static final String[] IDS = {"quick", "radio", "tx", "kb", "js8", "pota", "offgrid", "screen", "clock", "check", "about"};
    static final String[] MENU = {"Quick start", "Radio & DigiRig setup", "Transmitting & the log", "CW, RTTY & PSK31", "JS8 chat", "Parks on the Air", "Off grid", "Reading the screen",
            "Clock & DT", "System check", "About"};

    static String title(String id) {
        switch (id) {
            case "quick": return "QUICK START";
            case "radio": return "RADIO SETUP";
            case "tx": return "TRANSMIT";
            case "kb": return "CW, RTTY & PSK31";
            case "js8": return "JS8";
            case "pota": return "PARKS ON THE AIR";
            case "offgrid": return "OFF GRID";
            case "screen": return "THE SCREEN";
            case "clock": return "CLOCK & DT";
            case "about": return "ABOUT";
            default: return "HELP";
        }
    }

    static String desc(String id) {
        switch (id) {
            case "quick": return "From plugged in to decoding";
            case "radio": return "Hooking the radio to the phone";
            case "tx": return "CQ, answering, and the logbook";
            case "kb": return "The keyboard modes";
            case "js8": return "Weak-signal chat and messages";
            case "pota": return "Activating, spotting, uploading";
            case "offgrid": return "Everything that works with no signal";
            case "screen": return "Waterfall, decodes and colours";
            case "clock": return "Why the time has to be right";
            case "about": return "PocketHF by Hamer Radio Labs";
            default: return "";
        }
    }

    static String[] page(String id) {
        switch (id) {
            case "quick": return QUICK;
            case "radio": return RADIO;
            case "tx": return TX;
            case "kb": return KB;
            case "js8": return JS8;
            case "pota": return POTA;
            case "offgrid": return OFFGRID;
            case "screen": return SCREEN;
            case "clock": return CLOCK;
            case "about": return ABOUT;
            default: return new String[]{"Nothing here yet."};
        }
    }

    private static final String[] QUICK = {
            "# WHAT YOU NEED",
            "- An HF radio with USB (upper sideband)",
            "- A DigiRig (or any USB sound card) and its cable to the radio",
            "- A USB-C OTG cable or adapter for the phone",
            "",
            "# FIRST TIME",
            "1. Set your callsign (CONFIG 1). Your grid square fills in from GPS by itself (CONFIG 2 to type one instead).",
            "2. Pick the clock source (CONFIG 3). GPS works anywhere; internet time works with Wi-Fi or data.",
            "3. Pick your band (MODES 1, or tap the band at the top of the waterfall screen). The list shows the frequency to set on the radio.",
            "4. Set the radio to that frequency in USB mode.",
            "5. Plug the DigiRig into the phone. MODES 2 picks FT8, MODES 3 shows the frequency, then MODES 5 opens its screen.",
            "6. Tap START. Decodes appear at the end of each 15-second slot.",
            "",
            "> Seeing signals on the waterfall but no decodes? Check the clock (HELP: Clock & DT).",
            "",
            "@check|Run the system check",
            "@help:radio|Radio & DigiRig setup",
    };

    private static final String[] RADIO = {
            "# THE RADIO",
            "Set the radio to USB (upper sideband) on the frequency PocketHF shows for your band and mode. "
                    + "FT8 on 10 m is 28.074 MHz, FT4 is 28.180 MHz.",
            "",
            "- Turn off noise blankers, noise reduction and speech processors: they smear digital signals.",
            "- Use the radio's widest receive filter (about 2.7 kHz or more).",
            "- Keep RF gain up and AGC on.",
            "",
            "# A RADIO WITHOUT CAT (MANY 10M MOBILES)",
            "- MODE: USB",
            "- Tune by hand to the frequency PocketHF shows, like 28.074.000 (FT8) or 28.180.000 (FT4) on 10m.",
            "- PocketHF can't change the frequency for you, so tune by hand when you switch bands or modes.",
            "- For transmit: FT8 is a steady carrier for 13 seconds. Keep the power down around 15-20 W.",
            "- Transmit needs the DigiRig cable to the radio's mic jack (audio in and PTT), not just the speaker jack.",
            "",
            "# THE DIGIRIG",
            "- Radio audio out goes to the DigiRig's audio input; PocketHF listens to that.",
            "- Plug the DigiRig into the phone before tapping START.",
            "- AUDIO shows the loudest peaks in dB (0 dB = the most the DigiRig can take). Anything from about -50 to -2 dB decodes fine. HOT is a caution; only LOUD (clipping) hurts. If one volume step reads QUIET and the next reads HOT, use the HOT one as long as it doesn't say LOUD.",
            "",
            "! If AUDIO says SILENT, another app has the input. Close PocketPacket, APRSdroid or any recorder.",
    };

    private static final String[] TX = {
            "# BLUETOOTH RADIOS",
            "RADIO 3 picks the radio link: DigiRig / USB, a BTech-family radio over Bluetooth, or Bluetooth headset audio.",
            "BTECH UV-PRO FAMILY (UV-Pro, UV-50Pro, GMRS-Pro, Radioddity GA-5WB, Vero VR-N76):",
            "1. Pair the radio in Android's Bluetooth settings. PocketPacket and PocketRepeater let go of it by themselves; close any other app using it.",
            "2. RADIO 3: pick Bluetooth: (your radio). Allow Nearby devices if Android asks.",
            "3. Set the radio's squelch to 0 (open). It only sends audio while the squelch is open.",
            "4. START. The status shows INPUT BT radio (name). Sending keys the radio by itself: no VOX, no cable.",
            "- Audio and keying both go over the radio's own Bluetooth audio channel (SBC, 32 kHz).",
            "- Bluetooth adds a little delay. If DT on decodes sits off zero, CONFIG 4 lines it up.",
            "- These are VHF/UHF radios: try 2m FT8 (144.174) or 70cm.",
            "OTHER RADIOS (headset audio, experimental):",
            "- Pair the radio as audio, pick Bluetooth headset audio, and turn the radio's VOX on: headset audio can't key it.",
            "- It's phone-call audio (16 kHz, or 8 kHz on older phones): fine for FT8, JS8 and CW, weaker for wide signals.",
            "",
            "# BEFORE THE FIRST TRANSMISSION",
            "1. Set your callsign (CONFIG 1) and check your grid (CONFIG 2).",
            "2. PTT (TRANSMIT 2): DigiRig RTS keys the radio through the cable. Pick radio VOX only if your radio keys itself on audio.",
            "3. Set the radio's power to about 15-20 W.",
            "4. Tap TUNE (on the FT8 screen or TRANSMIT 5). The radio sends a steady tone for 10 seconds.",
            "5. Change TX audio level (TRANSMIT 3) until the radio's ALC barely moves, then go one step lower.",
            "",
            "! Too much audio makes a dirty, wide signal that splatters over other stations. Lower is better.",
            "",
            "# CALLING CQ",
            "Tap [ CQ ] on the FT8/FT4 screen. PocketHF sends CQ with your call and grid every other slot and "
                    + "answers the first station that calls you. It stops after 20 CQs with no answer.",
            "",
            "# ANSWERING A STATION",
            "Tap any decode line and pick Reply. PocketHF transmits in the opposite slot to theirs, at your TX audio freq, "
                    + "and runs the whole exchange for you: grid, report, R-report, RR73, 73.",
            "",
            "- A station that doesn't answer is dropped after 6 tries.",
            "- Your transmissions show in red in the decode list, starting with TX and the step: CQ, CALL, RPT, R-RPT, RR73 or 73.",
            "- While a contact runs, the STEP line shows where it is and what it's waiting for. Answering a CQ: CALL › R-RPT › 73. Calling CQ: CQ › RPT › RR73.",
            "- Free text: tap [ TEXT ], type up to 13 letters (like TNX 73 GL) and SAVE. It goes out once, in your next transmit slot.",
            "- [ HALT ] stops transmitting right away, even in the middle of a message.",
            "",
            "# TX AUDIO FREQ",
            "Where your signal sits on the waterfall (TRANSMIT 4, or tap the TX Hz on the FT8 screen). Pick a quiet gap.",
            "",
            "# THE LOGBOOK",
            "Finished contacts are logged by themselves (TRANSMIT 6). Export ADIF saves a .adi file you can upload "
                    + "to QRZ, LoTW (through TQSL) or any logging program.",
            "",
            "@log|Open the logbook",
    };

    private static final String[] KB = {
            "# GETTING STARTED",
            "1. MODES 2 picks CW, RTTY or PSK31 and MODES 5 opens it. On the waterfall screen, the mode ▼ at the top left switches straight away.",
            "2. Tap the band at the top right for the usual dial frequency, and tune the radio there in USB.",
            "3. Tap a signal on the waterfall. PocketHF finds it, locks on, and the text appears below.",
            "",
            "- The ▲ under the waterfall shows where it's listening (two for RTTY: mark and space).",
            "- The line under the mode shows what it's copying: the tone (like 700 Hz), the sender's speed (CW) or signal quality (RTTY, PSK), and signal-to-noise once it's sure.",
            "- In the text, red lines starting with » are what you sent. Plain lines are what it copied. * is a character it couldn't read.",
            "- Your call stands out in the copied text, POTA is in red, and calls already in your log are dimmer.",
            "- It stops listening while you transmit, so your own signal isn't printed.",
            "- [LOCK] means it stays on the signal you tapped. Tap it to go back to [AUTO].",
            "- ●COPY lights up while it's reading a real signal.",
            "",
            "# CW",
            "- On AUTO it finds the strongest CW signal by itself and matches its speed (5-60 WPM).",
            "- The status line shows the tone, their speed and signal-to-noise.",
            "- Good copy needs about +3 dB S/N or better. Below that, letters start to drop.",
            "- The decoder holds back the E-T-I noise you get on an empty band until it hears real keying.",
            "- Bad copy from a station you can hear fine? Tap the WPM, pick Record CW audio (60 s), and have them send a known message. "
                    + "The WAV goes to Android/data/com.bubsgarage.pockethf/files/cw for replaying on a computer.",
            "",
            "# RTTY",
            "- Standard amateur RTTY: 45.45 baud, 170 Hz shift.",
            "- Garbage on a clean-looking RTTY signal? Tap the status line (or NOR/REV) to reverse mark and space.",
            "",
            "# PSK31",
            "- PSK31 signals are narrow (about 31 Hz). Tap right on the trace; it pulls in the last few Hz itself.",
            "- Q is signal quality. Above about 40% the text comes through.",
            "",
            "# SENDING",
            "- Type in the box at the bottom and tap SEND (or the keyboard's send key). [ CQ ] calls CQ. [ MSGS ] has ready-made answers, a report, 73, and Log this contact.",
            "- You transmit on the same tone you're copying, so you land right on the other station.",
            "- CW goes out as a clean keyed tone on USB. Leave the radio in USB; its CW mode and key jack aren't used.",
            "- CW speed: tap the WPM on the send line. Send no faster than you can copy.",
            "- [ HALT ] stops right away.",
            "",
            "! RTTY is a full carrier the whole time it's sending. Keep the power down (10-20 W is plenty), like FT8.",
            "",
            "# LOGGING",
            "Keyboard-mode contacts aren't logged automatically. MSGS > Log this contact saves the call and reports.",
            "",
            "@log|Open the logbook",
    };

    private static final String[] POTA = {
            "# SETTING UP AT THE PARK",
            "1. TRANSMIT 7 (POTA park): type the park, like US-1234, or Find parks near me (GPS).",
            "2. The park list: Load park list from a file (works offline, see Off grid), or Download the park list on Wi-Fi.",
            "3. While a park is set, every contact logs with it, and the main screen shows how many you have today.",
            "4. Done? TRANSMIT 7 > Done: not in a park, so home contacts don't get the park.",
            "",
            "! An activation needs 10 contacts from the park in one UTC day. The UTC day starts at 4 pm Pacific in winter (5 pm in summer), so an evening activation can split into two.",
            "",
            "# SPOT ME",
            "While a park is set, the waterfall screens show POTA US-1234 3/10 [ SPOT ME ].",
            "- SPOT ME posts your call, park, frequency and mode to pota.app, so hunters can find you. It shows you what it will send first.",
            "- FT8 and FT4 spot the dial frequency. CW, RTTY and PSK31 spot the dial plus the tone you're on.",
            "- Not on the usual frequency? Change the frequency in the SPOT ME menu. Add a comment like CQ POTA or QRP 10W.",
            "- It needs cell signal. No bars? It says so; try again when you have one.",
            "",
            "# LOGGING",
            "- FT8 and FT4 contacts log themselves, with your park.",
            "- CW, RTTY and PSK31: send 73 (or tap Thanks and 73) and PocketHF offers to log the station. One tap logs it at 599/599; Change the details lets you fix the reports and add their park for park-to-park.",
            "",
            "# UPLOADING",
            "Logbook > Export a POTA activation saves one file per park per day, named like N0CALL@US-1234-20261208.adi. Upload it on pota.app.",
            "Export all is for QRZ and LoTW.",
            "",
            "@log|Open the logbook",
    };

    private static final String[] OFFGRID = {
            "# OFF-GRID MODE (CONFIG 10)",
            "Turns off the only things in PocketHF that use the internet: the update check, internet time and POTA spotting / park download. Everything else works with no signal at all.",
            "",
            "- Clock: use GPS (CONFIG 3). It needs a view of the sky, not signal.",
            "- Grid: from GPS (CONFIG 2).",
            "- POTA parks: load the park list from a file once (below), then Find parks near me works anywhere.",
            "",
            "# PARK LIST WITHOUT SIGNAL",
            "1. On a computer, download all_parks_ext.csv from pota.app.",
            "2. Copy it to the phone (USB cable, SD card).",
            "3. TRANSMIT 7 > Load park list from a file, and pick it.",
            "",
            "# BUZZ WHEN CALLED (CONFIG 11)",
            "The phone vibrates when an FT8/FT4 station calls you, or your call shows up in CW, RTTY or PSK31 text, even with the screen off. Vibration only: a beep would go out through the DigiRig into the radio.",
            "",
            "# LOG BACKUP",
            "Logbook > Pick a backup folder (the phone or an SD card). After every contact the whole log is copied there as PocketHF-log-backup.adi.",
            "",
            "# MAP (MODES 6)",
            "Stations heard on FT8/FT4 in the last hour, plotted from their grid squares on a map built into the app. WORLD or NEAR ME, with a list by distance. + is you.",
            "",
            "@log|Open the logbook",
    };

    private static final String[] SCREEN = {
            "# WATERFALL",
            "The picture at the top is the last 13 seconds of audio, 0 to 3000 Hz left to right, newest at the top. "
                    + "Each FT8 signal is a short stack of dashes about 50 Hz wide; FT4 ones are about 90 Hz wide.",
            "",
            "# DECODE LINES",
            "-12 +0.1 1234 CQ W9XYZ EN52",
            "- First: signal-to-noise in dB (like WSJT-X; -24 is very weak, +10 is loud).",
            "- Second: DT, how late the signal started in seconds. Near 0 means your clock is right.",
            "- Third: the audio frequency in Hz.",
            "- Then the message itself.",
            "",
            "# COLOURS",
            "- Messages with your callsign stand out in inverse colours.",
            "- CQ calls are highlighted: those stations are looking for a contact.",
            "- Tap any line to answer that station, or for its distance and bearing from your grid.",
            "- Marks before a message: P = CQ POTA (a park activator), * = a grid square you haven't worked, ✓ = a station already in your log.",
            "- Tap the waterfall to transmit there. The red ▲ under it shows your TX frequency.",
            "- Red TX lines are your own transmissions.",
    };

    private static final String[] CLOCK = {
            "# WHY IT MATTERS",
            "FT8 and FT4 run in fixed time slots: FT8 every 15 seconds, FT4 every 7.5. "
                    + "If the phone's clock is more than about 1 second off, nothing decodes.",
            "",
            "# CLOCK SOURCES (CONFIG 3)",
            "- GPS: uses the satellite time. Works in the field with no signal. Needs location permission and a view of the sky.",
            "- INTERNET: asks a time server. Needs Wi-Fi or data, and is off in off-grid mode.",
            "- WWV: sets PocketHF's clock from WWV or WWVH by radio (2.5, 5, 10, 15 or 20 MHz). Tune in, USB or AM, START, and pick WWV. "
                    + "It listens up to 2.5 minutes for the second ticks and the minute tone. Only PocketHF's clock changes, never the phone's.",
            "- PHONE: trusts the phone's own clock (fine when it has a cell signal).",
            "",
            "# DT",
            "Every decode shows DT. If most of them are around +1.0 or -1.0, your clock is off by that much. "
                    + "CONFIG 4 lines the clock up with the decodes in one tap.",
            "",
            "> PocketHF re-checks GPS and internet time every 30 minutes while it's open. WWV holds for 6 hours; pick it again to re-listen.",
    };

    private static final String[] JS8 = {
            "# WHAT JS8 IS",
            "Keyboard chat that gets through almost as well as FT8. Each message goes out in pieces, one per period "
                    + "(15 s at NORMAL speed), so a long message takes a minute or two. It talks to JS8Call on a computer.",
            "",
            "# GETTING ON",
            "1. MODES 2: pick JS8. Set the radio to the JS8 frequency (MODES 3: 28.078 MHz USB on 10 m).",
            "2. MODES 5 opens the JS8 screen. Tap START if it isn't listening.",
            "3. Your clock has to be right, same as FT8 (CONFIG 3).",
            "4. Speed: tap NORMAL ▼ at the top. Everyone you talk to must be on the same speed; NORMAL is where people are.",
            "",
            "# THE SCREEN",
            "- HEARD: stations heard lately, with how strong (dB), where (Hz on the waterfall), grid and how long ago.",
            "- BAND: every message, put back together. A line that is still arriving ends in ▌.",
            "- Messages to you are highlighted, and the phone buzzes (CONFIG 11).",
            "- Tap a station or a line: talk to them, ask SNR?, GRID? or HEARING?, send ACK or 73, log the contact.",
            "",
            "# SENDING",
            "- Tap the waterfall where it's quiet: that's where you send (▲).",
            "- Pick a station (TO ...): what you type goes to them. With nobody picked it goes to everyone, with your call in front.",
            "- [ CQ ] calls CQ with your grid. [ HB ] sends a heartbeat in the 500-1000 Hz area, so others know you're there.",
            "- [ MORE ]: ask everyone for reports, send a stored message (MSG), your messages, speed.",
            "- [ HALT ] stops a message part way. The rest is dropped.",
            "",
            "# GHOSTNET",
            "S2 Underground's GhostNet runs JS8 nets away from the usual JS8 spots. In the band menu (tap the band at the top of the JS8 screen) "
                    + "pick GN 80m (3.575), GN 40m (7.107, the main net) or GN 20m (14.107, data bridges). Tune the radio there.",
            "- The top of the screen shows GN while you're on one. @GHOSTNET messages are highlighted like messages to you.",
            "- MORE, Talk to @GHOSTNET sends what you type to the group. Heartbeats already go out below 1000 Hz, as the plan asks.",
            "- Pick a normal band in the menu to go back to the regular JS8 frequencies.",
            "",
            "# AUTO",
            "With AUTO on, PocketHF answers like JS8Call does: SNR? gets your report of them, GRID? gets your grid, "
                    + "HEARING? gets the last few calls heard, and a MSG sent to you is saved and ACKed. Groups like @ALLCALL get no automatic answer.",
            "! AUTO transmits without you touching it. Only leave it on where your license allows automatic replies, and stay near the radio.",
            "",
            "# GOOD TO KNOW",
            "- Calls with 4 letters after the number (like N0CALL) and calls with / go out as an extra frame, same as JS8Call.",
            "- JS8 contacts go in the logbook as MFSK / JS8.",
            "- This decoder is simpler than JS8Call's: it copies down to about -18 dB at NORMAL, where JS8Call digs a few dB deeper.",
    };

    private static final String[] ABOUT = {
            "# POCKETHF",
            "HF digital modes on your phone, from Hamer Radio Labs (Bub's Garage).",
            "",
            "- FT8 and FT4: receive and transmit, with automatic contacts and an ADIF logbook",
            "- JS8: weak-signal chat with JS8Call stations, stored messages and AUTO answers",
            "- CW, RTTY and PSK31: receive and send, with ready-made messages",
            "- Parks on the Air: log from a park, export each activation, spot yourself",
            "- Works off grid: map of stations heard, buzz when called, log backup to the phone or SD card",
            "",
            "# UPDATES",
            "PocketHF asks GitHub once a day for a newer release (CONFIG 9 turns that off, and so does off-grid mode). "
                    + "When there is one, the main screen says so; CONFIG 8 downloads and installs it. Nothing about you or your phone is sent.",
            "",
            "# CREDITS",
            "- FT8/FT4 decoder: a Java port of ft8_lib by Karlis Goba (MIT License), which follows WSJT-X by K1JT and team.",
            "- JS8: built from JS8Call by Jordan Sherer KN4CRD, via JS8Call-improved (GPL-3.0).",
            "- CW decoder: a Java port of the classic decoder in ZBM2 CW Tool by Deric Knight KO6EJV / ZBM2 Industries (MIT License).",
            "- JS8 deeper decoding (soft likelihoods, ordered statistics decoding): from js8core by Kelly-Shane Fuller (MIT License).",
            "- WWV clock: a Java port of the WWV decoder in GPS UTC Clock by Robert Russo, Doodle comms (MIT License).",
            "- Bluetooth radio audio (BTech UV-Pro family): protocol and SBC codec from HTCommander by Ylian Saint-Hilaire "
                    + "and benlink by Kyle Husmann (Apache License 2.0).",
            "- PSK31 Varicode: G3PLX's table (checked against fldigi).",
            "- POTA self-spot and park finder: modeled on ZBM2 Field Tools in hConsole by KO6EJV (MIT License).",
            "- Map outlines: world.geo.json (public domain, from Natural Earth).",
            "- Font: DejaVu Sans Mono.",
            "",
            "# LICENSE",
            "GPL version 3 or later (because JS8 comes from JS8Call). Free to use, share and change; "
                    + "if you share a changed version, share its source too. Full text in the LICENSE file on GitHub.",
            "",
            "@github|Hamer Radio Labs on GitHub",
    };
}
