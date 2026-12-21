# Third-party notices

PocketHF includes work from these projects. Their licenses are kept in `docs/`.

## ft8_lib
- Used for: the FT8 and FT4 decoder and encoder (waterfall, sync search, LDPC decoding, CRC,
  77-bit message packing), ported to Java in `app/src/main/java/com/bubsgarage/pockethf/core/`.
- Copyright (c) 2018 Kārlis Goba. MIT License.
- https://github.com/kgoba/ft8_lib. License: `docs/ft8_lib-LICENSE.txt`.
- ft8_lib follows the FT8/FT4 protocols designed by Joe Taylor (K1JT), Steve Franke (K9AN) and
  the WSJT-X team.

## JS8Call / JS8Call-improved
- Used for: the JS8 mode. `core/Js8Tables.java` (LDPC 174,87 parity and check tables, the
  64-character frame alphabet) is generated from `JS8_Mode/JS8.cpp`; `core/Js8.java` follows its
  encoder, CRC-12 and Costas arrays; the JS8 message layer follows JS8Call's message format.
- Copyright (C) Jordan Sherer KN4CRD and the JS8Call-improved contributors. GPL-3.0-or-later.
- https://github.com/JS8Call-improved/JS8Call-improved (commit a455f08). License: `docs/GPL-3.0.txt`.
- JS8Call builds on WSJT-X by Joe Taylor K1JT and the WSJT-X team (GPL-3.0).

## js8core
- Used for: JS8's deeper decode passes in `core/Js8.java` (soft likelihoods, erasure retries) and
  `core/Osd.java` (ordered statistics decoding, reliability refinement, and js8core's acceptance
  limits), ported to Java.
- Copyright (c) 2025 js8core contributors (Kelly-Shane Fuller). MIT License.
- https://github.com/JS8Call-improved/JS8Core. License: `docs/js8core-LICENSE.txt`.

## GPS UTC Clock + WWV Decoder
- Used for: the WWV / WWVH clock (`core/WwvDecoder.java`, a Java port of `lib/wwv/wwv_decoder.dart`
  and the path delay from `wwv_signal.dart`).
- Copyright (c) 2026 Robert Russo (Doodle comms). MIT License.
- https://github.com/doodlecomms/gps_utc_clock. License: `docs/gps_utc_clock-LICENSE.txt`.

## HTCommander and benlink
- Used for: the BTech UV-Pro / GA-5WB / VR-N76 Bluetooth audio link (`BtRadio.java`: the audio
  channel, framing and connect order) and the SBC codec (`core/Sbc.java`, a Java port of
  HTCommander's `radio_audio_codec.cpp` and its tables). Test vectors in `tools/sbc_google_vectors.txt`
  come from HTCommander's tests (originally Google's libsbc).
- HTCommander: Copyright Ylian Saint-Hilaire. Apache License 2.0. https://github.com/Ylianst/HTCommander.
  License: `docs/HTCommander-LICENSE.txt`.
- benlink: Copyright Kyle Husmann. Apache License 2.0. https://github.com/khusmann/benlink.
  License: `docs/benlink-LICENSE.txt`.

## ZBM2 CW Tool
- Used for: the CW decoder (`core/CwDecoder.java`, a Java port of `decoder.py`) and the Morse
  tables (`core/Morse.java`, from `morse.py`).
- Copyright (c) 2026 Deric Knight (KO6EJV) / ZBM2 Industries. MIT License.
- https://github.com/ko6ejv/zbm2-cw-tool. License: `docs/zbm2-cw-tool-LICENSE.txt`.

## PSK31 Varicode
- The Varicode table in `core/Psk31.java` is Peter Martinez G3PLX's PSK31 standard, checked entry
  by entry against fldigi's `pskvaricode.cxx`. No fldigi code is used.

## DejaVu Sans Mono
- Used for: the app's font (`app/src/main/res/font/`).
- Bitstream Vera / DejaVu license. License: `docs/DejaVu-fonts-LICENSE.txt`.

## hConsole (ZBM2 Field Tools)
- Used for: the POTA self-spot (posting to api.pota.app/spot) and the nearest-park finder (POTA's
  all_parks_ext.csv) in `core/Pota.java` follow hConsole's `zbm2_field.py`. Rewritten in Java; no
  code copied verbatim.
- Copyright (c) 2026 KO6EJV and hConsole contributors. MIT License.
- https://github.com/ko6ejv/hConsole

## world.geo.json (map outlines)
- Used for: `app/src/main/assets/world.bin`, country outlines for the offline map, simplified from
  `countries.geo.json`, which is derived from Natural Earth (public domain).
- The Unlicense (public domain). https://github.com/johan/world.geo.json.
  License: `docs/world-geo-json-UNLICENSE.txt`.
