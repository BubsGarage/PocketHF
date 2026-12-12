package com.bubsgarage.pockethf.core;

/**
 * The slotted weak-signal modes PocketHF decodes. FT8 and FT4 share the 77-bit message and LDPC code;
 * the JS8 speeds use JS8Call's 75-bit frames and LDPC (174,87), with the same 79-symbol 8-FSK layout as FT8.
 */
public enum Mode {
    FT8("FT8", 0.160f, 15.0f, 8, 79),
    FT4("FT4", 0.048f, 7.5f, 4, 105),
    JS8("JS8", 0.160f, 15.0f, 8, 79),         // JS8Call "Normal"
    JS8_FAST("JS8 FAST", 0.100f, 10.0f, 8, 79),
    JS8_TURBO("JS8 TURBO", 0.050f, 6.0f, 8, 79),
    JS8_SLOW("JS8 SLOW", 0.320f, 30.0f, 8, 79);

    public final String label;
    public final float symbolPeriod;   // seconds
    public final float slotTime;       // seconds
    public final int numTones;
    public final int numSymbols;

    Mode(String label, float symbolPeriod, float slotTime, int numTones, int numSymbols) {
        this.label = label;
        this.symbolPeriod = symbolPeriod;
        this.slotTime = slotTime;
        this.numTones = numTones;
        this.numSymbols = numSymbols;
    }

    /** Tone spacing in Hz (equals the symbol rate). */
    public float toneSpacing() {
        return 1.0f / symbolPeriod;
    }

    public long slotMillis() {
        return (long) (slotTime * 1000);
    }

    /** Transmissions start this long after the slot boundary. */
    public float txDelay() {
        switch (this) {
            case JS8_FAST: return 0.2f;
            case JS8_TURBO: return 0.1f;
            default: return 0.5f;   // FT8, FT4, JS8 Normal and Slow
        }
    }

    public boolean isJs8() {
        return this == JS8 || this == JS8_FAST || this == JS8_TURBO || this == JS8_SLOW;
    }
}
