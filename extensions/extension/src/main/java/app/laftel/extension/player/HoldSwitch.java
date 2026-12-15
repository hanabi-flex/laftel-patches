package app.laftel.extension.player;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import app.laftel.extension.shared.Utils;

/**
 * In-player switch of the press-and-hold speed-up (Long press speed patch), on the bottom-left row
 * of {@link PlayerOverlay}: "길게 2배 켬" / "길게 2배 끔". It changes the gesture's hold time at
 * once (see {@link SpeedBoost}); a press already in progress is not affected.
 */
final class HoldSwitch {

    private HoldSwitch() {
    }

    static View create(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        TextView view = new TextView(context);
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
        show(view);
        view.setOnClickListener(v -> {
            try {
                boolean on = !SpeedBoost.isHoldOn();
                if (!SpeedBoost.setHoldOn(on)) {
                    Toast.makeText(view.getContext(), "설정을 저장하지 못했습니다.", Toast.LENGTH_SHORT).show();
                }
                show(view);
            } catch (Throwable ex) {
                Utils.logException("Hold switch failure", ex);
            }
        });
        // The value may change while the row is not on screen.
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                show(view);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
            }
        });
        return view;
    }

    private static void show(TextView view) {
        boolean on = SpeedBoost.isHoldOn();
        String speed = SpeedBoost.activeLabel();
        view.setText("길게 " + speed + (on ? " 켬" : " 끔"));
        view.setTextColor(on ? 0xFFFFFFFF : 0x99FFFFFF);
        view.setContentDescription("길게 눌러 " + speed + "속 " + (on ? "켜짐" : "꺼짐"));
    }
}
