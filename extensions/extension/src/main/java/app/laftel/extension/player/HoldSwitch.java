package app.laftel.extension.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import app.laftel.extension.shared.Utils;

/**
 * In-player switch of the press-and-hold speed-up (Long press speed patch), on the bottom-right
 * row of {@link PlayerOverlay}: the label "길게 눌러 배속" and a small on/off switch. It changes the
 * gesture's hold time at once (see {@link SpeedBoost}); a press already in progress is not affected.
 */
final class HoldSwitch {

    static final String LABEL = "길게 눌러 배속";

    private HoldSwitch() {
    }

    static View create(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        TextView view = MenuButtons.button(context);
        view.setText(LABEL);
        SwitchDrawable track = new SwitchDrawable(density);
        // Absolute (right), not relative: a relative drawable is left out of the width until the
        // layout direction is resolved, and the row was then placed 36dp too far right (menu-3).
        view.setCompoundDrawablesWithIntrinsicBounds(null, null, track, null);
        view.setCompoundDrawablePadding(Math.round(6 * density));
        show(view, track);
        // Announced as a switch with its state.
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Switch");
                info.setCheckable(true);
                info.setChecked(SpeedBoost.isHoldOn());
            }
        });
        view.setOnClickListener(v -> {
            try {
                if (!MenuButtons.isVisible(v)) return;
                boolean on = !SpeedBoost.isHoldOn();
                if (!SpeedBoost.setHoldOn(on)) {
                    Toast.makeText(view.getContext(), "설정을 저장하지 못했습니다.", Toast.LENGTH_SHORT).show();
                }
                show(view, track);
            } catch (Throwable ex) {
                Utils.logException("Hold switch failure", ex);
            }
        });
        // The value may change while the row is not on screen.
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                show(view, track);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
            }
        });
        return view;
    }

    private static void show(TextView view, SwitchDrawable track) {
        boolean on = SpeedBoost.isHoldOn();
        track.setOn(on);
        view.setTextColor(on ? 0xFFFFFFFF : 0xB3FFFFFF);
        view.setContentDescription(LABEL + ", " + SpeedBoost.activeLabel() + (on ? ", 켜짐" : ", 꺼짐"));
    }

    /** A small switch: a rounded track with a round thumb, right and accent-colored when on. */
    static final class SwitchDrawable extends Drawable {
        private static final int ON_TRACK = 0xFF816BFF;
        private static final int OFF_TRACK = 0x66FFFFFF;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int width;
        private final int height;
        private final float inset;
        private boolean on;
        private int offTrack = OFF_TRACK;

        SwitchDrawable(float density) {
            width = Math.round(30 * density);
            height = Math.round(18 * density);
            inset = 2.5f * density;
        }

        /** Track color when off (default: light, for the video). */
        void setOffColor(int color) {
            if (offTrack == color) return;
            offTrack = color;
            invalidateSelf();
        }

        void setOn(boolean value) {
            if (on == value) return;
            on = value;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            android.graphics.Rect bounds = getBounds();
            rect.set(bounds);
            float radius = rect.height() / 2f;
            paint.setColor(on ? ON_TRACK : offTrack);
            canvas.drawRoundRect(rect, radius, radius, paint);
            float thumb = radius - inset;
            float cx = on ? rect.right - radius : rect.left + radius;
            paint.setColor(0xFFFFFFFF);
            canvas.drawCircle(cx, rect.centerY(), thumb, paint);
        }

        @Override
        public int getIntrinsicWidth() {
            return width;
        }

        @Override
        public int getIntrinsicHeight() {
            return height;
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
            paint.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
