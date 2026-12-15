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
 * follow the JS controller. A left row (seek buttons) sits before the controller's "에피소드" button,
 * a right row (long press switch, quality, speed) between its last button and the full screen
 * button, and a top row (subtitle) left of the top bar's icons (lock, ⋮; also cast when shown):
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
            if (!SeekButtons.isAvailable() && !SpeedBoost.isAvailable() && !MenuButtons.isAvailable()
                    && !SubtitleButton.isAvailable()) {
                return;
            }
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

    /**
     * Called when a button showed or hid itself (subtitle, quality): its row is placed again. A row
     * whose only button was hidden is itself GONE, so its width cannot tell that the button came
     * back (sub-3 D2: the subtitle button stayed away after a toggle until the drawer was opened).
     */
    static void requestUpdate(View button) {
        button.post(() -> {
            Host host = Host.find(button.getRootView());
            if (host != null) host.update();
        });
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
        /** Between the controller's bottom row buttons ("모먼트") and its full screen button. */
        private final LinearLayout bottomRight;
        /** In the top bar, ending left of its icons (lock, ⋮) and starting after the title. */
        private final LinearLayout topRight;

        /** The player that the buttons act on, while they are shown. */
        private WeakReference<View> activePlayer = new WeakReference<>(null);
        private WeakReference<View> anchor = new WeakReference<>(null);
        private boolean loggedShown;
        /** The settings the rows were built with ({@link #layoutKey}). */
        private int builtLayout;
        /** The long press speed switch in the right row, or null. Hidden first when the row does not fit. */
        private View holdSwitch;
        /** {@link #lineBounds} cache. */
        private WeakReference<View> lineAnchor = new WeakReference<>(null);
        private long lineAt;
        /** Player and anchor window positions and player width the cache was computed for. */
        private int lineGeometry;
        private int[] lineCache;
        /** {@link #topBounds} cache. */
        private long topAt;
        private int topGeometry;
        private int[] topCache;
        private boolean topMissing;
        /** A {@link #retryTop} is posted; retries left before giving up until the top bar is found. */
        private boolean topRetryPosted;
        private int topRetriesLeft = TOP_RETRIES;
        private static final int TOP_RETRIES = 20;
        private final Runnable retryTop = () -> {
            topRetryPosted = false;
            update();
        };
        /** Hidden because the app's drawer is open; checked every frame until it closes. */
        private boolean hiddenForDrawer;
        /** The last {@link #position} hid a row because it was wider than its room. */
        private boolean tooWide;
        /**
         * Laid-out widths the rows had at the last check; a row whose width changed (label change)
         * is placed again, once per change.
         */
        private int seenLeftWidth = -1;
        private int seenRightWidth = -1;
        private int seenTopWidth = -1;
        private boolean loggedNoAnchor;
        private boolean loggedNoRoom;

        /** What the rows are built from; they are rebuilt when this changes. */
        private static int layoutKey() {
            int seek = SeekButtons.isAvailable() ? SeekButtons.layoutKey() : 0;
            int menu = MenuButtons.layoutKey() | (SubtitleButton.isShown() ? 4 : 0);
            return (seek * 8 + menu) * 2 + (SpeedBoost.isPlayerButtonShown() ? 1 : 0);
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
            bottomRight = new LinearLayout(context);
            bottomRight.setOrientation(LinearLayout.HORIZONTAL);
            bottomRight.setGravity(Gravity.CENTER_VERTICAL);
            layer.addView(bottomRight, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.START));
            topRight = new LinearLayout(context);
            topRight.setOrientation(LinearLayout.HORIZONTAL);
            topRight.setGravity(Gravity.CENTER_VERTICAL);
            layer.addView(topRight, new FrameLayout.LayoutParams(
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
            bottomRight.removeAllViews();
            topRight.removeAllViews();
            builtLayout = layoutKey();
            if (SeekButtons.isAvailable() && SeekButtons.isOn()) {
                SeekButtons.addButtons(bottomLeft, this::currentPlayer);
            }
            holdSwitch = null;
            if (SpeedBoost.isPlayerButtonShown()) {
                holdSwitch = HoldSwitch.create(bottomRight.getContext());
                bottomRight.addView(holdSwitch);
            }
            MenuButtons.addButtons(bottomRight, this::currentPlayer);
            SubtitleButton.addButton(topRight, this::currentPlayer);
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
                    int leftWidth = shownWidth(bottomLeft);
                    int rightWidth = shownWidth(bottomRight);
                    int topWidth = shownWidth(topRight);
                    boolean resized = leftWidth != seenLeftWidth || rightWidth != seenRightWidth
                            || topWidth != seenTopWidth;
                    seenLeftWidth = leftWidth;
                    seenRightWidth = rightWidth;
                    seenTopWidth = topWidth;
                    if (a == null || !a.isAttachedToWindow() || AppMenu.isKnownDrawerOpen(root) || resized) {
                        update();
                    } else {
                        layer.setAlpha(effectiveAlpha(a));
                    }
                } else if (hiddenForDrawer && !AppMenu.isKnownDrawerOpen(root)) {
                    // The drawer slides away without a layout pass.
                    update();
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
                if ((hasShownChild(bottomLeft) || hasShownChild(bottomRight) || hasShownChild(topRight))
                        && !isInPictureInPicture()) {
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
                // The app's settings drawer stays mounted while closed; the controller under an
                // open drawer may stay mounted too. The buttons must not draw over the drawer.
                if (AppMenu.isDrawerOpen(root)) {
                    hide();
                    hiddenForDrawer = true;
                    return;
                }
                activePlayer = new WeakReference<>(player);
                anchor = new WeakReference<>(found);
                if (content.getChildAt(content.getChildCount() - 1) != layer) {
                    layer.bringToFront();
                }
                if (!position(player, found)) {
                    // (Not when the rows are only empty: buttons that hide themselves, such as the
                    // subtitle button for an episode without subtitles.)
                    if (!loggedNoRoom && tooWide) {
                        loggedNoRoom = true;
                        Utils.logDebug("Player overlay: no room beside the controller row");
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

        /**
         * Looks for the top bar again in half a second. Its icons may not be there yet when the rows
         * are placed (the controller remounts after the drawer closes), and showing or hiding the
         * controls is a fade without a layout pass, so nothing else would place the row (sub-2 D2).
         * Not frame-driven: the layer may be hidden meanwhile when the top row is the only one.
         * Only while a top row button is shown, and at most {@link #TOP_RETRIES} times in a row.
         */
        private void scheduleTopRetry() {
            if (topRetryPosted || topRetriesLeft <= 0) return;
            boolean shown = false;
            for (int i = 0; i < topRight.getChildCount(); i++) {
                if (topRight.getChildAt(i).getVisibility() != View.GONE) shown = true;
            }
            if (!shown) return;
            topRetriesLeft--;
            topRetryPosted = true;
            layer.postDelayed(retryTop, 500);
        }

        /**
         * Whether the row has a button that may show. The switch hidden for lack of room counts, and
         * so do buttons with a label update ({@link MenuButtons#refreshing}): some hide themselves
         * for an episode (subtitle without subtitles, quality for a downloaded episode) and learn
         * about the next episode only while the rows are being placed.
         */
        private boolean hasShownChild(LinearLayout row) {
            for (int i = 0; i < row.getChildCount(); i++) {
                View child = row.getChildAt(i);
                if (child == holdSwitch || child.getTag() instanceof Runnable || child.getVisibility() != View.GONE) {
                    return true;
                }
            }
            return false;
        }

        private static int shownWidth(View row) {
            return row.getVisibility() == View.VISIBLE ? row.getWidth() : -1;
        }

        private void hide() {
            hiddenForDrawer = false;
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
         * A shown, clickable "에피소드" button in the lower half of the player, with a "다음 화" button
         * in the same row (the episode controller's bottom row). "다음 화" is disabled (not
         * clickable) on a title's last episode, so only its presence counts (sub-4: no buttons on
         * the latest episode of a weekly new series).
         */
        private boolean isAnchor(View view, View player) {
            if (!view.isAttachedToWindow() || !view.isShown()) return false;
            if (!hasDescription(view, ANCHOR_DESCRIPTION)) return false;
            if (!view.isClickable()) {
                logRejected("에피소드 not clickable");
                return false;
            }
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
                if (sibling != view && sibling.isShown() && hasDescription(sibling, ANCHOR_SIBLING_DESCRIPTION)) {
                    return true;
                }
            }
            StringBuilder seen = new StringBuilder("no 다음 화 beside 에피소드:");
            for (int i = 0; i < row.getChildCount(); i++) {
                View sibling = row.getChildAt(i);
                seen.append(" [").append(sibling.getClass().getSimpleName()).append(' ')
                        .append(sibling.getContentDescription()).append(sibling.isShown() ? " shown" : " hidden")
                        .append(sibling.isClickable() ? " clickable" : "").append(sibling.isEnabled() ? "" : " disabled")
                        .append(']');
            }
            logRejected(seen.toString());
            return false;
        }

        /** Why an "에피소드" button was not taken as the anchor, logged once per reason (diagnostics). */
        private String lastRejected;

        private void logRejected(String reason) {
            if (reason.equals(lastRejected)) return;
            lastRejected = reason;
            Utils.logDebug("Player overlay: " + reason);
        }

        private static boolean hasAnyText(View view, int depth) {
            if (view instanceof TextView) {
                CharSequence text = ((TextView) view).getText();
                return text != null && text.toString().trim().length() > 0;
            }
            if (!(view instanceof ViewGroup) || depth == 0) return false;
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasAnyText(group.getChildAt(i), depth - 1)) return true;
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
         * Puts the rows on the anchor's line: the left row from the player's left edge up to the
         * anchor ("에피소드"), the right row ending at the controller's full screen button and
         * starting after its last button ("모먼트"); the top row on the line of the top bar's icons,
         * ending left of them. A row that does not fit is hidden; the long press switch goes first.
         * Returns false when no row is shown.
         */
        private boolean position(View player, View found) {
            tooWide = false;
            int[] layerAt = new int[2];
            layer.getLocationInWindow(layerAt);
            int[] playerAt = new int[2];
            player.getLocationInWindow(playerAt);
            int[] anchorAt = new int[2];
            found.getLocationInWindow(anchorAt);
            float centerY = anchorAt[1] - layerAt[1] + found.getHeight() / 2f;
            boolean shown = false;

            if (bottomLeft.getChildCount() > 0) {
                measure(bottomLeft);
                float x = playerAt[0] - layerAt[0] + dp(2);
                float limit = anchorAt[0] - layerAt[0] - dp(8);
                shown |= place(bottomLeft, x, limit - x, centerY, false);
            } else {
                bottomLeft.setVisibility(View.GONE);
            }

            if (bottomRight.getChildCount() > 0) {
                // Current labels before the fit check: a row hidden for lack of room does not refresh.
                MenuButtons.refreshLabels(bottomRight);
                int[] bounds = lineBounds(player, found, playerAt, anchorAt);
                int lastRight = bounds[0];
                int fullScreenLeft = bounds[1];
                float left = lastRight - layerAt[0] + dp(8);
                float right = fullScreenLeft - layerAt[0] - dp(4);
                measure(bottomRight);
                shown |= place(bottomRight, left, right - left, centerY, true);
            } else {
                bottomRight.setVisibility(View.GONE);
            }

            if (topRight.getChildCount() > 0) {
                MenuButtons.refreshLabels(topRight);
                int[] top = topBounds(player, playerAt);
                if (top == null) {
                    topRight.setVisibility(View.GONE);
                    scheduleTopRetry();
                } else {
                    topRetriesLeft = TOP_RETRIES;
                    float left = top[0] - layerAt[0] + dp(8);
                    float right = top[1] - layerAt[0] - dp(4);
                    measure(topRight);
                    shown |= place(topRight, left, right - left, top[2] - layerAt[1], true);
                }
            } else {
                topRight.setVisibility(View.GONE);
            }
            return shown;
        }

        /**
         * Shows the row within [x, x + room] (right-aligned if asked), dropping the long press
         * switch first when the row is too wide.
         */
        private boolean place(LinearLayout row, float x, float room, float centerY, boolean alignRight) {
            if (holdSwitch != null && holdSwitch.getParent() == row) {
                int switchWidth = childWidth(holdSwitch);
                int others = contentWidth(row) - (holdSwitch.getVisibility() == View.GONE ? 0 : switchWidth);
                int wanted = others + switchWidth <= room || others == 0 ? View.VISIBLE : View.GONE;
                if (holdSwitch.getVisibility() != wanted) {
                    holdSwitch.setVisibility(wanted);
                    measure(row);
                }
            }
            // The laid-out width when the row's layout is current (exact); else the estimate.
            int width = row.getVisibility() == View.VISIBLE && !row.isLayoutRequested() && row.getWidth() > 0
                    ? row.getWidth() : contentWidth(row);
            if (width == 0 || width > room) {
                if (width > room) tooWide = true;
                if (row.getVisibility() != View.GONE) row.setVisibility(View.GONE);
                return false;
            }
            if (row.getVisibility() != View.VISIBLE) row.setVisibility(View.VISIBLE);
            row.setTranslationX(alignRight ? x + room - width : x);
            row.setTranslationY(centerY - row.getMeasuredHeight() / 2f);
            return true;
        }

        private static void measure(View view) {
            int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            view.measure(spec, spec);
        }

        /**
         * The width the row takes at its next layout, from its children's text. Not from
         * measure(): a view keeps measure results per spec, and one cached while a label was
         * shorter ("속도 -") was returned after the label grew, until the row was rebuilt; the row
         * was then placed 32dp too far right, over the full screen button (menu-2, menu-3).
         */
        private static int contentWidth(LinearLayout row) {
            int width = row.getPaddingLeft() + row.getPaddingRight();
            for (int i = 0; i < row.getChildCount(); i++) {
                View child = row.getChildAt(i);
                if (child.getVisibility() == View.GONE) continue;
                ViewGroup.LayoutParams params = child.getLayoutParams();
                if (params instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
                    width += margins.leftMargin + margins.rightMargin;
                }
                width += childWidth(child);
            }
            return width;
        }

        private static int childWidth(View view) {
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (params != null && params.width >= 0) return params.width; // fixed (position readout)
            if (view instanceof TextView) {
                TextView text = (TextView) view;
                int wanted = (int) Math.ceil(android.text.Layout.getDesiredWidth(text.getText(), text.getPaint()))
                        + text.getCompoundPaddingLeft() + text.getCompoundPaddingRight();
                return Math.max(wanted, text.getMinimumWidth());
            }
            measure(view);
            return view.getMeasuredWidth();
        }

        /**
         * The free part of the anchor's line for the right row, in window x: {last right, end}.
         * The end is the left edge of the full screen button: an icon button (no text) at least
         * 32dp wide that ends at the player's right edge. Without one, its usual room stays free.
         * Recomputed when the anchor changes and at most once a second otherwise (the scan covers
         * the window).
         */
        private int[] lineBounds(View player, View found, int[] playerAt, int[] anchorAt) {
            long now = android.os.SystemClock.uptimeMillis();
            int geometry = java.util.Arrays.hashCode(new int[]{playerAt[0], playerAt[1], player.getWidth(), anchorAt[0], anchorAt[1]});
            if (lineAnchor.get() == found && lineGeometry == geometry && now - lineAt < 1000 && lineCache != null) {
                return lineCache;
            }
            // (A result without the full screen button is not kept: the controller may be mid fade-in.)
            int top = anchorAt[1];
            int bottom = anchorAt[1] + found.getHeight();
            int playerRight = playerAt[0] + player.getWidth();
            List<int[]> line = new ArrayList<>();
            collectLine(root, top, bottom, line);
            int end = playerRight - dp(56);
            int[] fullScreen = null;
            for (int[] item : line) {
                boolean icon = item[2] == 0 && item[1] - item[0] >= dp(32) && item[1] >= playerRight - dp(24);
                if (icon && (fullScreen == null || item[1] - item[0] > fullScreen[1] - fullScreen[0])) fullScreen = item;
            }
            if (fullScreen != null) end = fullScreen[0];
            int lastRight = anchorAt[0] + found.getWidth();
            for (int[] item : line) {
                if (item[2] == 1 && item[1] <= end && item[1] > lastRight) lastRight = item[1];
            }
            int[] result = {lastRight, end};
            if (lineCache == null || lineCache[0] != result[0] || lineCache[1] != result[1]) {
                Utils.logDebug("Player overlay: right row room " + result[0] + ".." + result[1]
                        + (fullScreen == null ? " (no full screen button)" : ""));
            }
            lineAnchor = new WeakReference<>(fullScreen != null ? found : null);
            lineAt = now;
            lineGeometry = geometry;
            lineCache = result;
            return result;
        }

        /**
         * The top bar's free part for the top row, in window coordinates: {start, end, center y}.
         * The end is the left edge of the leftmost icon button (no text, 20 to 64dp wide) in the
         * right half of the player's top fifth: the lock, or cast when it is shown; the center is
         * that icon's. The start is the right edge of anything else on that line left of it (the
         * title, the close button). The drawer's own X is not counted. Null without such an icon
         * (not kept: the controller may be mid fade-in); otherwise kept for a second.
         * The icons are exactly 24dp; RN snaps each edge to the pixel grid, so at a density where
         * 24dp is not whole pixels one can come out a pixel narrower: hence 20dp, not 24.
         * Evidence: device dumps sub-1 02-row (lock 2156..2204, ⋮ 2260..2308, title ..510).
         */
        private int[] topBounds(View player, int[] playerAt) {
            long now = android.os.SystemClock.uptimeMillis();
            int geometry = java.util.Arrays.hashCode(new int[]{playerAt[0], playerAt[1], player.getWidth(), player.getHeight()});
            if (topGeometry == geometry && now - topAt < 1000 && topCache != null) return topCache;
            int bandTop = playerAt[1];
            int bandBottom = playerAt[1] + player.getHeight() / 5;
            int middle = playerAt[0] + player.getWidth() / 2;
            List<int[]> items = new ArrayList<>();
            collectTop(root, AppMenu.drawerPanel(root), bandTop, bandBottom, items);
            int[] icon = null;
            for (int[] item : items) {
                int width = item[1] - item[0];
                boolean isIcon = item[4] == 0 && width >= dp(20) && width <= dp(64) && (item[0] + item[1]) / 2 > middle;
                if (isIcon && (icon == null || item[0] < icon[0])) icon = item;
            }
            if (icon == null) {
                if (!topMissing) Utils.logDebug("Player overlay: no top bar icons");
                topMissing = true;
                topCache = null;
                topAt = 0;
                return null;
            }
            int centerY = (icon[2] + icon[3]) / 2;
            int start = playerAt[0];
            for (int[] item : items) {
                if (item[1] <= icon[0] && item[2] <= centerY && item[3] >= centerY && item[1] > start) start = item[1];
            }
            topMissing = false;
            int[] result = {start, icon[0], centerY};
            if (topCache == null || !java.util.Arrays.equals(topCache, result)) {
                Utils.logDebug("Player overlay: top row room " + result[0] + ".." + result[1] + " at y " + result[2]);
            }
            topAt = now;
            topGeometry = geometry;
            topCache = result;
            return result;
        }

        /**
         * Window {left, right, top, bottom, hasText} of clickable views and text views on screen
         * (not ours, not in {@code skip}) centered within [bandTop, bandBottom].
         */
        private void collectTop(View view, View skip, int bandTop, int bandBottom, List<int[]> out) {
            if (view == layer || view == skip || view.getVisibility() != View.VISIBLE) return;
            boolean text = view instanceof TextView && hasAnyText(view, 0);
            if ((view.isClickable() || text) && view.getWidth() > 0) {
                int[] at = new int[2];
                view.getLocationInWindow(at);
                int center = at[1] + view.getHeight() / 2;
                android.graphics.Rect visible = new android.graphics.Rect();
                if (center >= bandTop && center <= bandBottom && view.isShown() && view.getGlobalVisibleRect(visible)) {
                    out.add(new int[]{at[0], at[0] + view.getWidth(), at[1], at[1] + view.getHeight(),
                            text || hasAnyText(view, 3) ? 1 : 0});
                }
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    collectTop(group.getChildAt(i), skip, bandTop, bandBottom, out);
                }
            }
        }

        /**
         * Window {left, right, hasText} of clickable views on screen (not ours) centered within
         * [top, bottom].
         */
        private void collectLine(View view, int top, int bottom, List<int[]> out) {
            if (view == layer || view.getVisibility() != View.VISIBLE) return;
            if (view.isClickable() && view.getWidth() > 0) {
                int[] at = new int[2];
                view.getLocationInWindow(at);
                int center = at[1] + view.getHeight() / 2;
                // Not by alpha: the controller fades in, and its buttons count while it does.
                android.graphics.Rect visible = new android.graphics.Rect();
                if (center >= top && center <= bottom && view.isShown() && view.getGlobalVisibleRect(visible)) {
                    out.add(new int[]{at[0], at[0] + view.getWidth(), hasAnyText(view, 3) ? 1 : 0});
                }
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    collectLine(group.getChildAt(i), top, bottom, out);
                }
            }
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
