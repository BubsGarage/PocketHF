# Changelog

## 1.0.1
- JS8: GhostNet frequencies built in. The JS8 band menu has GN 80m (3.575), GN 40m (7.107) and
  GN 20m (14.107), the nets in S2 Underground's GhostNet plan, which aren't the usual JS8 spots.
  On one, @GHOSTNET traffic is highlighted, the top shows GN, and MORE has "Talk to @GHOSTNET".
- Mode menu: JS8's description fits its column instead of running into the frequency.

## 1.0.0 (first public release)
- Everything from the 0.x test builds: FT8, FT4, CW, RTTY and PSK31 receive and transmit, the
  logbook and ADIF export, POTA logging and self-spotting, and off-grid mode.
- JS8, new: weak-signal chat that works with JS8Call, at NORMAL, FAST, TURBO and SLOW speeds.
  Band activity with long messages put back together, stations heard, directed messages,
  CQ and heartbeats, SNR? / GRID? / HEARING? questions, stored messages (MSG), and AUTO
  answers. JS8 contacts log as MFSK / JS8. Built from JS8Call's code and word list, so
  PocketHF is now GPL version 3 (see LICENSE).
- The main screen's NETWORK line says just OFF-GRID in off-grid mode, so it fits.
- Examples in the help, tests and docs use N0CALL and generic grids and places.
- The help's radio page is written for any radio without CAT, not one model.
- The map now remembers the right call for "R FN31" style messages.
- About page, README and release notes brought up to date; old unused code removed.

## 0.6.2
- Map: the colour key (heard, worked, POTA) fits on the line instead of running off the screen.

## 0.6.1
- Startup checks: the Clock line fits (short wording like "waiting for GPS" or "GPS -0.70 s"),
  and waiting for the first GPS fix shows [ -- ] instead of FAIL.

## 0.6 (off grid)
- Off-grid mode (CONFIG 10): turns off the update check, internet time and POTA spotting / park
  download in one switch. Everything else already worked with no signal.
- Tap the FT8/FT4 waterfall to set where you transmit; a red ▲ under it shows the spot.
- FT8/FT4 decodes are marked: P for CQ POTA, * for a grid you haven't worked, ✓ for a station
  already in your log. In CW, RTTY and PSK31 text your call stands out, POTA is red, and worked
  calls are dimmer.
- Buzz when called (CONFIG 11): the phone vibrates when someone calls you, even with the screen
  off. Vibration only, so nothing goes out through the DigiRig.
- Map (MODES 6): stations heard in the last hour plotted from their grids on a map built into the
  app (world or near you), with a list by distance and bearing.
- Log backup: pick a folder on the phone or SD card once; the whole log is copied there as ADIF
  after every contact.
- POTA park list from a file: load all_parks_ext.csv once and Find parks near me works with no
  signal. A list dropped into app/src/main/assets/pota_parks.csv is built into the app.

## 0.5
- Parks on the Air. Set your park (TRANSMIT 7) by typing it or with Find parks near me (GPS and
  POTA's park list). Every contact logs with it, and the main screen counts today's toward the 10.
- SPOT ME on the waterfall screens posts your call, park, frequency and mode to pota.app, after
  showing you what it will send. FT8/FT4 spot the dial; CW, RTTY and PSK31 spot dial + tone.
- CW, RTTY and PSK31: sending 73 offers to log the station in one tap (599/599), or change the
  details first, including their park for park-to-park.
- Logbook: mode column, today's count toward the activation, and Export a POTA activation (one file
  per park per UTC day, named like N0CALL@US-1234-20261208.adi). Export all stays for QRZ and LoTW.
- ADIF carries the parks both ways: MY_SIG/MY_SIG_INFO and MY_POTA_REF, SIG/SIG_INFO and POTA_REF.
- POTA spotting and the park finder are modeled on hConsole's ZBM2 Field Tools by KO6EJV (MIT).

## 0.4
- CW, RTTY and PSK31, receive and send.
- Modes are a pop-up picker showing each mode's dial frequency on your band. The MODES section
  holds Band, Mode, Tune radio to, Receiver and Open (it only opens when you tap Open); the mode ▼ on the waterfall screen switches in place.
- CW decoder ported from ZBM2 CW Tool by Deric Knight KO6EJV: finds the signal by itself, matches the
  sender's speed, and holds back band-noise garbage. CW goes out as a clean keyed tone on USB at your
  chosen speed.
- RTTY: 45.45 baud, 170 Hz shift, with reverse. PSK31 with automatic fine tuning and squelch.
- Tap a signal on the waterfall to lock onto it. A marker under the waterfall shows where it's listening.
- Send box, CQ button and ready-made messages (answer, report, 73, repeat, slower), sent on the tone
  you're copying.
- Log CW, RTTY and PSK31 contacts from the messages menu; the logbook shows the mode and exports it in ADIF.
- Updates download and install inside the app (Download & install on the Update page), the same way
  as APRS2TAK 1.5.3. The browser is kept as a fallback if a download fails.
- New app icon.
- Typing box at the bottom of the CW, RTTY and PSK31 screen: type and SEND. It stays above the keyboard.
- FT8/FT4 free text (up to 13 characters, sent once in your next slot) with the [ TEXT ] button.
- FT8/FT4 show which step a contact is at (STEP 2/3 CALL › R-RPT › 73, and what it's waiting for),
  and each TX line is labelled with its step.
- CW, RTTY and PSK31 stop decoding while you transmit, so your own signal isn't printed back.
- A key over the CW/RTTY/PSK text explains the colours and the * for unreadable characters.
- The audio meter reads in dB (peak, 0 dB = full scale) so quiet audio isn't just "0%". OK runs from
  -50 to -2 dB; only clipping (LOUD) hurts.

## 0.3
- FT8 and FT4 transmit. [ CQ ] on the FT8/FT4 screen calls CQ; tapping a decode answers that station.
- Automatic QSO sequencing like WSJT-X: grid, report, R-report, RR73, 73, then back to CQ.
  Gives up on a silent station after 6 tries, and stops calling CQ after 20.
- PTT through the DigiRig (RTS) or radio VOX. TX level, TX audio frequency and a 10 s tune tone.
- Your transmissions show in red in the decode list.
- Logbook: finished contacts are saved as ADIF; export a .adi file for QRZ, LoTW or a logger.
- New TRANSMIT section on the main screen and a Transmitting help page.

## 0.2
- Band picker is now a pop-up list with the FT8 and FT4 frequencies (main screen RADIO 2, or tap
  the band at the top of the FT8/FT4 screen).
- My grid fills in from GPS automatically (CONFIG 2 to type one instead).
- Daily update check against GitHub releases (BubsGarage/PocketHF), like PocketPacket.
- Band list headings line up with their columns.

## 0.1
- First build: FT8 and FT4 receive, waterfall, GPS / internet / phone clock, band list,
  distance and bearing, HRL themes.
