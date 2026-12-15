package app.laftel.extension.player;

import android.content.SharedPreferences;

import app.laftel.extension.bundle.RuntimeBundle;
import app.laftel.extension.settings.PatchSettings;
import app.laftel.extension.shared.Utils;

/**
 * Hold-to-speed-up gesture of the video player (Long press speed patch).
 *
 * The player's {@code useSpeedBoostGesture} module stores two constants when it loads:
 * {@code LoadConstInt 500} (the long press duration in ms) and {@code LoadConstUInt8 2} (the
 * boost rate, passed to the app's own {@code setRate}). The patch registers two runtime bundle
 * edits in group {@link #GROUP}:
 * <ul>
 *   <li>{@code window:<duration>,<rate>}: the module's constant window. {@code duration} is the
 *   offset of the int32 duration, {@code rate} the offset of the uint8 rate.</li>
 *   <li>{@code label:<at>}: the "2배" indicator string (UTF-16, two code units at {@code at}). The
 *   Loop (shorts) player shows the same string and keeps its own 2x boost, so any other value
 *   becomes the generic "배속", which is right for both players.</li>
 * </ul>
 * Off sets the duration to a day, so a long press never starts the boost. A whole rate (1x, 2x,
 * 3x) is written as is. A fractional rate does not fit a uint8, so the bundle sends
 * {@link #SENTINEL} and {@link #remapRate} turns it into the rate on the native side.
 *
 * <p>The app only starts the boost when the episode allows speed control; this patch keeps that
 * check and only changes the rate the app itself asks for.
 */
public final class SpeedBoost {

    /** Runtime bundle group and settings key of the Long press speed patch. */
    public static final String GROUP = "speed_boost";

    private static final String PREF_VALUE = "speed_boost.value";

    /** Setting value: the gesture is off. Otherwise the rate in quarter steps. */
    public static final int OFF = 0;
    /** The app's own boost: 2x. */
    public static final int ORIGINAL = 8;

    /** Rate the bundle sends for a fractional boost. Not a real rate (the player allows 0.25..4). */
    static final int SENTINEL = 200;

    /** A long press of a day: never reached, so the gesture never activates. */
    private static final int OFF_DURATION_MS = 86_400_000;

    /** Boost of the running JS bundle; set when a patched bundle with the edit is prepared. */
    private static volatile int activeValue = ORIGINAL;

    /** Raw rate of the previous {@link #remapRate} call in this process, or NaN before the first. */
    private static double lastRawRate = Double.NaN;
    /** Whether the current run of sentinels started from a real rate in this process. */
    private static boolean sentinelFresh;

    private SpeedBoost() {
    }

    // ---- settings ----

    /** Saved value: {@link #OFF} or quarter steps 1..12; {@link #ORIGINAL} if none or invalid. */
    public static int get() {
        SharedPreferences prefs = PatchSettings.prefs();
        int value = prefs == null ? ORIGINAL : prefs.getInt(PREF_VALUE, ORIGINAL);
        return isValid(value) ? value : ORIGINAL;
    }

    /** @return whether the value was saved. */
    public static boolean set(int value) {
        if (!isValid(value)) throw new IllegalArgumentException("Bad boost value " + value);
        SharedPreferences prefs = PatchSettings.prefs();
        // commit, not apply: the user may restart the process right after this.
        return prefs != null && prefs.edit().putInt(PREF_VALUE, value).commit();
    }

    static boolean isValid(int value) {
        return value == OFF
                || (value >= PlaybackSpeeds.MIN_QUARTERS && value <= PlaybackSpeeds.MAX_QUARTERS);
    }

    /** True if the edit is needed: the gesture is off or its rate is not the app's own. */
    public static boolean isEnabled() {
        return get() != ORIGINAL;
    }

    public static int getActiveValue() {
        return activeValue;
    }

    /** Settings variant for the runtime bundle cache key. */
    public static String variantKey() {
        return String.valueOf(get());
    }

    /** Called by RuntimeBundle once a patched bundle with this value is going to load. */
    public static void markActive(String variant) {
        try {
            int value = Integer.parseInt(variant);
            if (isValid(value)) activeValue = value;
        } catch (NumberFormatException ex) {
            Utils.logException("Bad boost variant " + variant, ex);
        }
    }

    /** "끄기", "2배", "1.5배". */
    public static String describe(int value) {
        return value == OFF ? "끄기" : PlaybackSpeeds.label(value) + "배";
    }

    // ---- bundle edits ----

    /** Returns {@code edit} rewritten for {@code variant}. Called by RuntimeBundle. */
    public static RuntimeBundle.Edit apply(RuntimeBundle.Edit edit, String variant) {
        int value = Integer.parseInt(variant);
        if (!isValid(value)) throw new IllegalArgumentException("Bad boost value " + variant);
        String params = edit.params == null ? "" : edit.params;
        byte[] out = edit.original.clone();

        if (params.startsWith("window:")) {
            String[] parts = params.substring(7).split(",");
            if (parts.length != 2) throw new IllegalArgumentException("Bad boost params " + params);
            int durationAt = Integer.parseInt(parts[0]);
            int rateAt = Integer.parseInt(parts[1]);
            if (durationAt < 0 || durationAt + 4 > out.length || rateAt < 0 || rateAt >= out.length) {
                throw new IllegalArgumentException("Boost params out of range " + params);
            }
            if (value == OFF) {
                putInt(out, durationAt, OFF_DURATION_MS);
            } else {
                out[rateAt] = (byte) (value % 4 == 0 ? value / 4 : SENTINEL);
            }
            return edit.withReplacement(out);
        }

        if (params.startsWith("label:")) {
            int at = Integer.parseInt(params.substring(6));
            if (at < 0 || at + 4 > out.length) throw new IllegalArgumentException("Bad label params " + params);
            // Two UTF-16 code units, shared with the Loop indicator (still 2x there): "배속" fits both.
            if (value != OFF && value != ORIGINAL) {
                putChar(out, at, '배');
                putChar(out, at + 2, '속');
            }
            return edit.withReplacement(out);
        }
        throw new IllegalArgumentException("Unknown boost edit params " + params);
    }

    private static void putInt(byte[] out, int at, int value) {
        out[at] = (byte) value;
        out[at + 1] = (byte) (value >> 8);
        out[at + 2] = (byte) (value >> 16);
        out[at + 3] = (byte) (value >> 24);
    }

    private static void putChar(byte[] out, int at, char c) {
        out[at] = (byte) c;
        out[at + 1] = (byte) (c >> 8);
    }

    // ---- native ----

    /**
     * Injection point: return value of {@code PlaybackConfig.getPlaybackRate()}, which
     * {@code LaftelPlayerView.setPlaybackConfig} reads once per config to set the player speed.
     *
     * <p>Only {@link #SENTINEL} changes. It becomes the fractional boost of the running bundle when
     * the app switched to it from a real rate in this process, which is what the boost gesture does.
     * The app also saves the rate it sets, so a process that died during a boost starts with a saved
     * sentinel; that one (no real rate before it in this process) plays at 1x instead of staying
     * boosted. Picking a speed in the app's menu replaces it.
     */
    public static synchronized double remapRate(double rate) {
        try {
            double previous = lastRawRate;
            lastRawRate = rate;
            if (rate != SENTINEL) {
                sentinelFresh = false;
                return rate;
            }
            if (previous != SENTINEL) {
                // Start of a run of sentinels: fresh only if it follows a real rate.
                sentinelFresh = !Double.isNaN(previous);
            }
            int value = activeValue;
            if (sentinelFresh && value != OFF && value % 4 != 0) return value / 4.0;
            Utils.logInfo("Ignoring a saved long press speed, playing at 1x");
            return 1.0;
        } catch (Throwable ex) {
            Utils.logException("remapRate failure", ex);
            return rate == SENTINEL ? 1.0 : rate;
        }
    }
}
