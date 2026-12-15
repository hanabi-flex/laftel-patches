package app.laftel.extension.player;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import app.laftel.extension.shared.Utils;

/**
 * Native buttons drawn over Laftel's video player controls.
 *
 * The controls are React Native views (Hermes JS); a same-length bundle edit cannot add buttons.
 * Instead a transparent layer is added on top of the activity's content view, and its buttons
 * follow the JS controller:
 * <ul>
 *   <li>Shown only while the player fills a landscape window (full screen) and the episode
 *       controller's bottom row ("에피소드" and "다음 화" buttons side by side) is on screen. The
 *       controller is unmounted while hidden or locked and while the drawer is open. Premiere and
 *       live TV use their own controllers without that row, so no buttons appear there: the app
 *       does not offer seeking in them.</li>
 *   <li>The layer's alpha follows the controller's fade.</li>
 *   <li>Touches outside the buttons are not consumed and reach the app as before.</li>
 * </ul>
 * Evidence: docs/analysis/findings/2026-12-15-player-controls-feasibility.md §8.
 */
@SuppressWarnings("unused")
public final class PlayerOverlay {

    /**
     * Labels of the episode controller's bottom row buttons (landscape only). The buttons have no
     * content description of their own (RN's accessibility delegate reports their child text), so
     * the label is the text of the button's text view.
     */
    private static final String ANCHOR_DESCRIPTION = "에피소드";
    private static final String ANCHOR_SIBLING_DESCRIPTION = "다음 화";

    private static final List<WeakReference<View>> players = new ArrayList<>();

    private PlayerOverlay() {
    }

    /**
     * Injection point: end of the {@code LaftelPlayerView(Context, AppContext)} constructor.
     *
     * @param player the player view; it implements {@link PlayerAccess}.
     */
    public static void onPlayerCreated(Object player) {
        try {
            if (!(player instanceof View) || !(player instanceof PlayerAccess)) {
                Utils.logException("Player overlay: unexpected player view " + player,
                        new IllegalStateException());
                return;
            }
            final View view = (View) player;
            Utils.runOnMainThread(() -> track(view));
        } catch (Throwable ex) {
            Utils.logException("Player overlay: onPlayerCreated failure", ex);
        }
    }

    private static void track(View player) {
        try {
            synchronized (players) {
                players.add(new WeakReference<>(player));
            }
            player.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    install(v);
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    Host host = Host.find(v.getRootView());
                    if (host != null) host.update();
                }
            });
            if (player.isAttachedToWindow()) install(player);
        } catch (Throwable ex) {
            Utils.logException("Player overlay: track failure", ex);
        }
    }

    private static void install(View player) {
        try {
            if (!SeekButtons.isAvailable() && !SpeedBoost.isAvailable()) return;
            View root = player.getRootView();
            View content = root.findViewById(android.R.id.content);
            if (!(content instanceof ViewGroup)) {
                Utils.logException("Player overlay: no content view", new IllegalStateException());
                return;
            }
            Host host = Host.find(root);
            if (host == null) {
                host = new Host((ViewGroup) content, root);
                Utils.logInfo("Player overlay installed");
            }
            host.update();
        } catch (Throwable ex) {
            Utils.logException("Player overlay: install failure", ex);
        }
    }

    /** Called when a setting that changes the overlay was saved. */
    public static void refreshAll() {
        Utils.runOnMainThread(() -> {
            for (View player : attachedPlayers()) {
                Host host = Host.find(player.getRootView());
                if (host != null) {
                    host.rebuild();
                } else if (player.isAttachedToWindow()) {
                    install(player);
                }
            }
        });
    }

    private static List<View> attachedPlayers() {
        List<View> result = new ArrayList<>();
        synchronized (players) {
            Iterator<WeakReference<View>> it = players.iterator();
            while (it.hasNext()) {
                View view = it.next().get();
                if (view == null) {
                    it.remove();
                } else if (view.isAttachedToWindow()) {
                    result.add(view);
                }
            }
        }
        return result;
    }

    /** The overlay of one window: a transparent layer over android.R.id.content. */
    static final class Host implements ViewTreeObserver.OnGlobalLayoutListener,
            ViewTreeObserver.OnPreDrawListener {

        private final View root;
        private final ViewGroup content;
        private final FrameLayout layer;
        private final LinearLayout bottomLeft;

        /** The player that the buttons act on, while they are shown. */
        private WeakReference<View> activePlayer = new WeakReference<>(null);
        private WeakReference<View> anchor = new WeakReference<>(null);
        private boolean loggedShown;
        /** The seek buttons settings the row was built with ({@link SeekButtons#layoutKey}). */
        private int builtLayout;
        /** The long press speed switch in the row, or null. Hidden first when the row does not fit. */
        private View holdSwitch;
        private boolean loggedNoAnchor;
        private boolean loggedNoRoom;

        /** What the bottom-left row is built from; the row is rebuilt when this changes. */
        private static int layoutKey() {
            int seek = SeekButtons.isAvailable() ? SeekButtons.layoutKey() : 0;
            return seek * 2 + (SpeedBoost.isPlayerButtonShown() ? 1 : 0);
        }

        /** The host whose layer is a child of the window's content view, or null. */
        static Host find(View root) {
            View content = root == null ? null : root.findViewById(android.R.id.content);
            if (!(content instanceof ViewGroup)) return null;
            ViewGroup group = (ViewGroup) content;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                Object tag = group.getChildAt(i).getTag();
                if (tag instanceof Host) return (Host) tag;
            }
            return null;
        }

        Host(ViewGroup content, View root) {
            this.root = root;
            this.content = content;
            Context context = content.getContext();

            layer = new TouchGateLayout(context);
            // The layer is how the host is found again; nothing static keeps the window alive.
            layer.setTag(this);
            layer.setClipChildren(false);
            layer.setVisibility(View.GONE);
            // Not clickable: touches outside the buttons fall through to the app.
            layer.setClickable(false);
            layer.setFocusable(false);
            layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

            bottomLeft = new LinearLayout(context);
            bottomLeft.setOrientation(LinearLayout.HORIZONTAL);
            bottomLeft.setGravity(Gravity.CENTER_VERTICAL);
            layer.addView(bottomLeft, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.START));
            buildButtons();

            content.addView(layer, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            ViewTreeObserver observer = root.getViewTreeObserver();
            observer.addOnGlobalLayoutListener(this);
            observer.addOnPreDrawListener(this);
        }

        /** Detaches the listeners and the layer when the content view was replaced or removed. */
        private void dispose() {
            hide();
            ViewTreeObserver observer = root.getViewTreeObserver();
            observer.removeOnGlobalLayoutListener(this);
            observer.removeOnPreDrawListener(this);
            ViewParent parent = layer.getParent();
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(layer);
        }

        private void buildButtons() {
            bottomLeft.removeAllViews();
            builtLayout = layoutKey();
            if (SeekButtons.isAvailable() && SeekButtons.isOn()) {
                SeekButtons.addButtons(bottomLeft, this::currentPlayer);
            }
            holdSwitch = null;
            if (SpeedBoost.isPlayerButtonShown()) {
                holdSwitch = HoldSwitch.create(bottomLeft.getContext());
                bottomLeft.addView(holdSwitch);
            }
        }

        void rebuild() {
            buildButtons();
            update();
        }

        PlayerAccess currentPlayer() {
            View player = activePlayer.get();
            if (player == null || !player.isAttachedToWindow()) return null;
            return (PlayerAccess) player;
        }

        @Override
        public void onGlobalLayout() {
            update();
        }

        @Override
        public boolean onPreDraw() {
            try {
                if (layer.getVisibility() == View.VISIBLE) {
                    View a = anchor.get();
                    if (a == null || !a.isAttachedToWindow()) {
                        update();
                    } else {
                        layer.setAlpha(effectiveAlpha(a));
                    }
                }
            } catch (Throwable ex) {
                Utils.logException("Player overlay: pre-draw failure", ex);
            }
            return true;
        }

        /** Decides visibility and position. Runs on every layout of the window. */
        void update() {
            try {
                if (layer.getParent() != content || content.getParent() == null) {
                    dispose();
                    return;
                }
                // The setting may have changed while no player was on screen.
                if (layoutKey() != builtLayout) buildButtons();
                View player = null;
                View found = null;
                if (bottomLeft.getChildCount() > 0 && !isInPictureInPicture()) {
                    player = fullScreenPlayer();
                    if (player != null) {
                        View cached = anchor.get();
                        found = cached != null && activePlayer.get() == player && isAnchor(cached, player)
                                ? cached : findAnchor(root, player);
                    }
                }
                if (player != null && found == null && !loggedNoAnchor) {
                    loggedNoAnchor = true;
                    Utils.logDebug("Player overlay: full screen player without the episode controller row");
                }
                if (player == null || found == null) {
                    hide();
                    return;
                }
                activePlayer = new WeakReference<>(player);
                anchor = new WeakReference<>(found);
                if (content.getChildAt(content.getChildCount() - 1) != layer) {
                    layer.bringToFront();
                }
                if (!position(player, found)) {
                    if (!loggedNoRoom) {
                        loggedNoRoom = true;
                        Utils.logDebug("Player overlay: no room left of the controller row");
                    }
                    hide();
                    return;
                }
                layer.setAlpha(effectiveAlpha(found));
                if (layer.getVisibility() != View.VISIBLE) {
                    layer.setVisibility(View.VISIBLE);
                    if (!loggedShown) {
                        loggedShown = true;
                        Utils.logInfo("Player overlay shown");
                    }
                }
            } catch (Throwable ex) {
                Utils.logException("Player overlay: update failure", ex);
                hide();
            }
        }

        private void hide() {
            if (layer.getVisibility() != View.GONE) layer.setVisibility(View.GONE);
            anchor = new WeakReference<>(null);
            activePlayer = new WeakReference<>(null);
        }

        /** A player in this window that fills a landscape window, or null. */
        private View fullScreenPlayer() {
            int width = root.getWidth();
            int height = root.getHeight();
            if (width <= height || width == 0) return null;
            for (View player : attachedPlayers()) {
                if (player.getRootView() != root || !player.isShown()) continue;
                if (player.getWidth() >= width - 2 && player.getHeight() >= height - 2) return player;
            }
            return null;
        }

        /** The controller's "에피소드" button (see {@link #isAnchor}), or null. */
        private View findAnchor(View view, View player) {
            if (view == layer || view.getVisibility() != View.VISIBLE) return null;
            if (isAnchor(view, player)) return view;
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = group.getChildCount() - 1; i >= 0; i--) {
                    View hit = findAnchor(group.getChildAt(i), player);
                    if (hit != null) return hit;
                }
            }
            return null;
        }

        /**
         * A shown, clickable "에피소드" button in the lower half of the player, with a clickable
         * "다음 화" button in the same row (the episode controller's bottom row).
         */
        private boolean isAnchor(View view, View player) {
            if (!view.isAttachedToWindow() || !view.isShown() || !view.isClickable()) return false;
            if (!hasDescription(view, ANCHOR_DESCRIPTION)) return false;
            int[] at = new int[2];
            view.getLocationInWindow(at);
            int[] playerAt = new int[2];
            player.getLocationInWindow(playerAt);
            int centerY = at[1] + view.getHeight() / 2;
            if (centerY <= playerAt[1] + player.getHeight() / 2) return false;
            ViewParent parent = view.getParent();
            if (!(parent instanceof ViewGroup)) return false;
            ViewGroup row = (ViewGroup) parent;
            for (int i = 0; i < row.getChildCount(); i++) {
                View sibling = row.getChildAt(i);
                if (sibling != view && sibling.isShown() && sibling.isClickable()
                        && hasDescription(sibling, ANCHOR_SIBLING_DESCRIPTION)) {
                    return true;
                }
            }
            return false;
        }

        /** The view's content description, else the text of a text view inside it (two levels). */
        private static boolean hasDescription(View view, String expected) {
            CharSequence description = view.getContentDescription();
            if (description != null) return expected.contentEquals(description);
            return hasChildText(view, expected, 2);
        }

        private static boolean hasChildText(View view, String expected, int depth) {
            if (!(view instanceof ViewGroup) || depth == 0) return false;
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child instanceof TextView) {
                    CharSequence text = ((TextView) child).getText();
                    if (text != null && expected.contentEquals(text.toString().trim())) return true;
                } else if (hasChildText(child, expected, depth - 1)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Puts the bottom-left buttons on the anchor's row, from the player's left edge, and
         * returns false when they would overlap the anchor.
         */
        private boolean position(View player, View found) {
            int[] layerAt = new int[2];
            layer.getLocationInWindow(layerAt);
            int[] playerAt = new int[2];
            player.getLocationInWindow(playerAt);
            int[] anchorAt = new int[2];
            found.getLocationInWindow(anchorAt);

            if (bottomLeft.getMeasuredWidth() == 0) {
                int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
                bottomLeft.measure(spec, spec);
            }
            float x = playerAt[0] - layerAt[0] + dp(2);
            float limit = anchorAt[0] - layerAt[0] - dp(8);
            // When everything does not fit, drop the switch first so the seek buttons stay.
            if (holdSwitch != null) {
                int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
                holdSwitch.measure(spec, spec);
                int switchWidth = holdSwitch.getMeasuredWidth();
                int others = bottomLeft.getMeasuredWidth()
                        - (holdSwitch.getVisibility() == View.GONE ? 0 : switchWidth);
                boolean fits = x + others + switchWidth <= limit || others == 0;
                int wanted = fits ? View.VISIBLE : View.GONE;
                if (holdSwitch.getVisibility() != wanted) {
                    holdSwitch.setVisibility(wanted);
                    bottomLeft.measure(spec, spec);
                }
            }
            int width = bottomLeft.getMeasuredWidth();
            int height = bottomLeft.getMeasuredHeight();
            float y = anchorAt[1] - layerAt[1] + found.getHeight() / 2f - height / 2f;
            if (x + width > limit) return false;
            bottomLeft.setTranslationX(x);
            bottomLeft.setTranslationY(y);
            return true;
        }

        private float effectiveAlpha(View view) {
            float alpha = 1f;
            View current = view;
            while (current != null && current != content) {
                alpha *= current.getAlpha();
                ViewParent parent = current.getParent();
                current = parent instanceof View ? (View) parent : null;
            }
            return alpha;
        }

        private boolean isInPictureInPicture() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
            Activity activity = activityOf(content.getContext());
            return activity != null && activity.isInPictureInPictureMode();
        }

        private int dp(float value) {
            return Math.round(value * content.getResources().getDisplayMetrics().density);
        }
    }

    /**
     * The overlay layer. While the controller is faded out (it can stay mounted at opacity 0),
     * the buttons are invisible and must not take touches meant for the video.
     */
    private static final class TouchGateLayout extends FrameLayout {
        TouchGateLayout(Context context) {
            super(context);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            if (getAlpha() < 0.5f) return false;
            return super.dispatchTouchEvent(event);
        }
    }

    static Activity activityOf(Context context) {
        Context current = context;
        while (current instanceof ContextWrapper) {
            if (current instanceof Activity) return (Activity) current;
            current = ((ContextWrapper) current).getBaseContext();
        }
        return null;
    }
}
