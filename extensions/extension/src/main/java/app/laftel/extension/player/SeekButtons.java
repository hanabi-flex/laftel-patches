package app.laftel.extension.player;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.laftel.extension.settings.PatchSettings;
import app.laftel.extension.shared.Utils;

/**
 * Seek buttons: 1 second and 1 frame back and forward, at the bottom left of the full screen
 * player (see {@link PlayerOverlay}). They call the player's own seek, the one JS uses, so the
 * app's controls follow through their usual progress events.
 *
 * A frame step moves the position by 1/24 s (about 42 ms): anime is 24 (23.976) fps, and the
 * frame rate of the stream is not readable without obfuscated Media3 calls. The step starts from
 * the playback position, not from the timestamp of the frame on screen, so it is usually one
 * frame but may now and then show the same or skip one.
 */
@SuppressWarnings("unused")
public final class SeekButtons {

    /** Name the patch registers on the patch settings screen (Seek buttons patch). */
    public static final String PATCH_NAME = "Seek buttons";

    private static final String PREF = "player.seek_buttons";

    static final double SECOND_MS = 1000;
    static final double FRAME_MS = 1000.0 / 24.0;

    /** Holding a button repeats the step after this delay, at these intervals. */
    private static final long REPEAT_DELAY_MS = 400;
    private static final long REPEAT_SECOND_MS = 250;
    private static final long REPEAT_FRAME_MS = 100;

    private static volatile Boolean available;

    interface PlayerSupplier {
        PlayerAccess get();
    }

    private SeekButtons() {
    }

    /** Whether the Seek buttons patch was applied to this app. */
    public static boolean isAvailable() {
        Boolean value = available;
        if (value == null) {
            value = PatchSettings.getAppliedPatchList().contains(PATCH_NAME);
            available = value;
        }
        return value;
    }

    /** The setting on the patch settings screen. On by default. */
    public static boolean isOn() {
        SharedPreferences prefs = PatchSettings.prefs();
        return prefs == null || prefs.getBoolean(PREF, true);
    }

    /** Saves the setting and updates open players right away. */
    public static boolean setOn(boolean on) {
        SharedPreferences prefs = PatchSettings.prefs();
        if (prefs == null) return false;
        boolean saved = prefs.edit().putBoolean(PREF, on).commit();
        if (!saved) {
            // commit() changes the in-memory value even when the write fails; keep the old one.
            prefs.edit().putBoolean(PREF, !on).apply();
            return false;
        }
        PlayerOverlay.refreshAll();
        return true;
    }

    static void addButtons(LinearLayout row, PlayerSupplier supplier) {
        Context context = row.getContext();
        row.addView(button(context, "-1초", "1초 뒤로", supplier, -SECOND_MS, REPEAT_SECOND_MS));
        row.addView(button(context, "-1프레임", "1프레임 뒤로", supplier, -FRAME_MS, REPEAT_FRAME_MS));
        row.addView(button(context, "+1프레임", "1프레임 앞으로", supplier, FRAME_MS, REPEAT_FRAME_MS));
        row.addView(button(context, "+1초", "1초 앞으로", supplier, SECOND_MS, REPEAT_SECOND_MS));
    }

    @SuppressLint("ClickableViewAccessibility")
    private static View button(Context context, String label, String description,
                               PlayerSupplier supplier, double deltaMs, long repeatMs) {
        float density = context.getResources().getDisplayMetrics().density;
        TextView view = new TextView(context);
        view.setText(label);
        view.setContentDescription(description);
        view.setTextColor(0xFFFFFFFF);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setShadowLayer(4 * density, 0, 0, 0x99000000);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        int horizontal = Math.round(10 * density);
        view.setPadding(horizontal, 0, horizontal, 0);
        view.setMinHeight(Math.round(40 * density));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, null));
        view.setClickable(true);

        view.setOnClickListener(v -> step(supplier, deltaMs, description));

        // Hold to repeat. A short tap goes through performClick so accessibility clicks work alike.
        Handler handler = new Handler(Looper.getMainLooper());
        boolean[] repeated = new boolean[1];
        Runnable repeat = new Runnable() {
            @Override
            public void run() {
                // The controller may hide or fade out while the button is held; no UP event comes then.
                if (!isVisible(view)) {
                    view.setPressed(false);
                    return;
                }
                repeated[0] = true;
                step(supplier, deltaMs, description);
                handler.postDelayed(this, repeatMs);
            }
        };
        boolean[] cancelled = new boolean[1];
        int slop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
        view.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    repeated[0] = false;
                    cancelled[0] = false;
                    v.setPressed(true);
                    handler.postDelayed(repeat, REPEAT_DELAY_MS);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    // Sliding off the button stops it, like a normal button.
                    if (!cancelled[0] && (event.getX() < -slop || event.getY() < -slop
                            || event.getX() > v.getWidth() + slop || event.getY() > v.getHeight() + slop)) {
                        cancelled[0] = true;
                        handler.removeCallbacks(repeat);
                        v.setPressed(false);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    handler.removeCallbacks(repeat);
                    v.setPressed(false);
                    if (!repeated[0] && !cancelled[0] && isVisible(v)) v.performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(repeat);
                    v.setPressed(false);
                    return true;
                default:
                    return true;
            }
        });
        return view;
    }

    /** Shown and not faded out with the controller. */
    private static boolean isVisible(View view) {
        if (!view.isShown()) return false;
        float alpha = 1f;
        for (View current = view; current != null; ) {
            alpha *= current.getAlpha();
            current = current.getParent() instanceof View ? (View) current.getParent() : null;
        }
        return alpha > 0.5f;
    }

    private static void step(PlayerSupplier supplier, double deltaMs, String description) {
        try {
            PlayerAccess player = supplier.get();
            if (player == null) return;
            long position = player.patch_getPositionMs();
            long duration = player.patch_getDurationMs();
            // Nothing loaded yet (episode change, loading): do not seek.
            if (duration <= 0 || position < 0) return;
            double target = Math.min(Math.max(0, position + deltaMs), duration - 1);
            player.patch_seekToMs(target);
            Utils.logDebug("Seek button " + description + ": " + position + " -> " + (long) target + " ms");
        } catch (Throwable ex) {
            Utils.logException("Seek button failure", ex);
        }
    }
}
