package app.laftel.extension.player;

import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.laftel.extension.shared.Utils;

/**
 * Opens the player's own settings drawer (⋮ at the top right, then a row of the drawer) by clicking
 * its buttons as an accessibility service would, so the app handles the choice as usual: its own
 * checks, upsell and state.
 *
 * <p>The drawer stays mounted (and VISIBLE) while closed; it is moved off screen or faded out. So
 * the drawer counts as open only while its panel is on screen, and rows and its close (X) button
 * are searched only inside the open panel. Drawer rows have no content description of their own
 * and are matched by their text ("화질 설정", "재생 속도", option "x 1.0"). The ⋮ and the X have neither
 * text nor description and are found by place: the rightmost such button near the top, outside
 * the panel (⋮) or inside it (X).
 *
 * <p>Each run is tied to the full screen player it started from (the ⋮ must lie within it) and
 * stops when that player leaves the window or full screen, the drawer closes under it, or a step
 * times out.
 * Evidence: docs/analysis/findings/2026-12-15-player-controls-feasibility.md §8.1 (S1, S3–S5).
 */
final class AppMenu {

    static final String ROW_QUALITY = "화질 설정";
    static final String ROW_SPEED = "재생 속도";

    private static final long POLL_MS = 50;
    private static final long STEP_TIMEOUT_MS = 2500;
    /** Time for the app to act on an option before the drawer is closed (watched meanwhile). */
    private static final long CLOSE_DELAY_MS = 400;

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static Run running;
    /** The drawer panel, once seen. */
    private static WeakReference<View> panelRef = new WeakReference<>(null);

    interface RowMatcher {
        boolean matches(List<String> texts);
    }

    private AppMenu() {
    }

    /** Opens the drawer at the given row's list (for example the speed list) and leaves it open. */
    static void openRow(View from, View player, String row) {
        start(from, player, row, null, "open " + row);
    }

    /** Opens the given row's list, taps the option, and closes the drawer if it still shows that list. */
    static void choose(View from, View player, String row, RowMatcher option, String what) {
        start(from, player, row, option, what);
    }

    /** The speed option for 1x in the speed list ("x 1.0"); not the main list's "재생 속도" row. */
    static boolean isNormalSpeedOption(List<String> texts) {
        if (texts.contains(ROW_SPEED)) return false;
        for (String text : texts) {
            Double rate = speedOf(text);
            if (rate != null && rate == 1.0) return true;
        }
        return false;
    }

    /** A speed list option ("x 1.25"), not the main list row. */
    private static boolean isSpeedOption(List<String> texts) {
        if (texts.contains(ROW_SPEED)) return false;
        for (String text : texts) {
            if (speedOf(text) != null) return true;
        }
        return false;
    }

    private static Double speedOf(String text) {
        if (!text.startsWith("x ")) return null;
        try {
            return Double.parseDouble(text.substring(2).trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * Whether the app's drawer is on screen in this window. Cheap once the panel was seen; the
     * overlay hides its buttons meanwhile.
     */
    static boolean isDrawerOpen(View root) {
        View panel = panel(root);
        return panel != null && isOnScreen(panel);
    }

    /** Like {@link #isDrawerOpen} but without searching for the panel: cheap enough for every frame. */
    static boolean isKnownDrawerOpen(View root) {
        View panel = panelRef.get();
        return panel != null && panel.isAttachedToWindow() && panel.getRootView() == root && isOnScreen(panel);
    }

    private static void start(View from, View player, String row, RowMatcher option, String what) {
        try {
            if (running != null) {
                Utils.logDebug("App menu: busy, ignored " + what);
                return;
            }
            View root = from.getRootView();
            if (player == null || !player.isAttachedToWindow() || player.getRootView() != root) {
                Utils.logDebug("App menu: no player for " + what);
                return;
            }
            if (isDrawerOpen(root)) {
                Utils.logDebug("App menu: drawer already open, ignored " + what);
                return;
            }
            View menu = findTopRightButton(root, true);
            if (menu != null && !isWithin(menu, player)) menu = null;
            if (menu == null) {
                Utils.logDebug("App menu: no menu button for " + what);
                return;
            }
            running = new Run(root, player, row, option, what);
            running.begin(menu);
        } catch (Throwable ex) {
            running = null;
            Utils.logException("App menu: start failure", ex);
        }
    }

    /** Whether the view lies within the player's area (the ⋮ belongs to the player's controller). */
    private static boolean isWithin(View view, View player) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        int[] playerAt = new int[2];
        player.getLocationInWindow(playerAt);
        return at[0] >= playerAt[0] && at[1] >= playerAt[1]
                && at[0] + view.getWidth() <= playerAt[0] + player.getWidth()
                && at[1] + view.getHeight() <= playerAt[1] + player.getHeight();
    }

    /** One drawer action, step by step on the main thread. */
    private static final class Run {
        private final View root;
        private final WeakReference<View> player;
        private final String row;
        private final RowMatcher option;
        private final String what;
        private boolean finished;

        Run(View root, View player, String row, RowMatcher option, String what) {
            this.root = root;
            this.player = new WeakReference<>(player);
            this.row = row;
            this.option = option;
            this.what = what;
        }

        interface Finder {
            View find();
        }

        interface Found {
            void on(View view);
        }

        void begin(View menu) {
            tap(menu, "menu");
            // Step 1: the drawer's main list shows the row.
            waitFor(() -> findInOpenPanel(texts -> texts.contains(row)), rowView -> {
                tap(rowView, row);
                if (option == null) {
                    // Step 2: the row's list shows (its main row is gone from the open panel).
                    waitFor(() -> isDrawerOpen(root) && findInOpenPanel(texts -> texts.contains(row)) == null
                            ? root : null, ignored -> finish("done"));
                    return;
                }
                // Step 2: the option shows in the row's list.
                waitFor(() -> findInOpenPanel(option), optionView -> {
                    tap(optionView, "option");
                    waitForClose(SystemClock.uptimeMillis());
                });
            });
        }

        /**
         * Gives the app {@link #CLOSE_DELAY_MS} to act on the option, then closes the drawer if it
         * still shows the speed list. The drawer is watched meanwhile: once it closes (the app or
         * the user closed it), the run ends and a drawer opened again later is left alone.
         */
        private void waitForClose(long pickedAt) {
            handler.postDelayed(() -> {
                if (finished) return;
                try {
                    if (!alive()) {
                        finish("player gone");
                        return;
                    }
                    View panel = panel(root);
                    if (panel == null || !isOnScreen(panel)) {
                        finish("done");
                        return;
                    }
                    if (SystemClock.uptimeMillis() - pickedAt < CLOSE_DELAY_MS) {
                        waitForClose(pickedAt);
                        return;
                    }
                    if (findInOpenPanel(AppMenu::isSpeedOption) == null) {
                        finish("done, drawer left as the app shows it");
                        return;
                    }
                    View close = findTopRightButton(panel, false);
                    if (close == null) {
                        finish("done, no close button");
                        return;
                    }
                    tap(close, "close");
                    waitFor(() -> isDrawerOpen(root) ? null : root, ignored -> finish("done, drawer closed"));
                } catch (Throwable ex) {
                    fail("close failure", ex);
                }
            }, POLL_MS);
        }

        private View findInOpenPanel(RowMatcher matcher) {
            View panel = panel(root);
            if (panel == null || !isOnScreen(panel)) return null;
            return findRowView(panel, matcher);
        }

        /** The player is still in this window and still the full screen player. */
        private boolean alive() {
            View view = player.get();
            if (!root.isAttachedToWindow() || view == null || !view.isAttachedToWindow() || view.getRootView() != root) {
                return false;
            }
            int width = root.getWidth();
            return width > root.getHeight() && view.getWidth() >= width - 2;
        }

        /** Polls for the next step's view until it shows or the step times out. */
        private void waitFor(Finder finder, Found found) {
            long startedAt = SystemClock.uptimeMillis();
            Runnable poll = new Runnable() {
                @Override
                public void run() {
                    if (finished) return;
                    try {
                        if (!alive()) {
                            finish("player gone");
                            return;
                        }
                        View view = finder.find();
                        if (view != null) {
                            found.on(view);
                            return;
                        }
                        if (SystemClock.uptimeMillis() - startedAt > STEP_TIMEOUT_MS) {
                            finish("timed out");
                            return;
                        }
                        handler.postDelayed(this, POLL_MS);
                    } catch (Throwable ex) {
                        fail("step failure", ex);
                    }
                }
            };
            handler.postDelayed(poll, POLL_MS);
        }

        /**
         * Clicks the view as an accessibility service would (performClick). React Native turns this
         * into the Pressable's onPress; touch events synthesized on the window did not reach it
         * (device test menu-1).
         */
        private void tap(View view, String target) {
            // A false result is only logged: the next step's wait decides whether the click worked.
            if (!view.performClick()) Utils.logDebug("App menu: " + what + ": click on " + target + " not handled");
        }

        private void fail(String message, Throwable ex) {
            Utils.logException("App menu: " + what + ": " + message, ex);
            finish("failed");
        }

        private void finish(String result) {
            if (finished) return;
            finished = true;
            Utils.logDebug("App menu: " + what + ": " + result);
            if (running == this) running = null;
        }
    }

    /**
     * The drawer panel: the window-high, narrow ancestor of the row "화질 설정" or "재생 속도".
     * Searched once (the rows stay mounted while the drawer is closed), then kept weakly.
     */
    private static View panel(View root) {
        View cached = panelRef.get();
        if (cached != null && cached.isAttachedToWindow() && cached.getRootView() == root) return cached;
        View row = findRowView(root, texts -> texts.contains(ROW_QUALITY) || texts.contains(ROW_SPEED));
        if (row == null) return null;
        int height = root.getHeight();
        int width = root.getWidth();
        for (ViewParent parent = row.getParent(); parent instanceof View; parent = parent.getParent()) {
            View view = (View) parent;
            if (view.getHeight() >= height * 9 / 10 && view.getWidth() <= width / 2) {
                panelRef = new WeakReference<>(view);
                Utils.logDebug("App menu: drawer panel found, open " + isOnScreen(view));
                return view;
            }
        }
        return null;
    }

    /** Shown, not faded out, and at least half of it within the window. */
    private static final Rect visibleRect = new Rect();

    static boolean isOnScreen(View view) {
        if (view == null || !view.isAttachedToWindow() || !view.isShown()) return false;
        float alpha = 1f;
        for (View current = view; current != null; ) {
            alpha *= current.getAlpha();
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        if (alpha <= 0.5f) return false;
        Rect visible = visibleRect; // Main thread only.
        if (!view.getGlobalVisibleRect(visible)) return false;
        return visible.width() * 2 >= view.getWidth() && visible.height() * 2 >= view.getHeight();
    }

    /** A clickable view on screen (not ours) whose texts match. */
    private static View findRowView(View view, RowMatcher matcher) {
        if (view.getVisibility() != View.VISIBLE || view.getTag() instanceof PlayerOverlay.Host) return null;
        if (view.isClickable()) {
            List<String> texts = new ArrayList<>();
            collectTexts(view, texts, 3);
            if (!texts.isEmpty() && matcher.matches(texts) && isOnScreen(view)) return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View hit = findRowView(group.getChildAt(i), matcher);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private static void collectTexts(View view, List<String> out, int depth) {
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null && text.length() > 0) out.add(text.toString().trim());
            return;
        }
        if (!(view instanceof ViewGroup) || depth == 0) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            collectTexts(group.getChildAt(i), out, depth - 1);
        }
    }

    /**
     * The rightmost clickable button on screen without text or description in the top fifth of
     * the window, under {@code scope}: the player's ⋮ (scope = window, outside the drawer panel)
     * or the drawer's X (scope = the open panel).
     */
    private static View findTopRightButton(View scope, boolean outsidePanel) {
        View root = scope.getRootView();
        View panel = outsidePanel ? panel(root) : null;
        View[] best = new View[1];
        int[] bestRight = {Integer.MIN_VALUE};
        scanTop(scope, root.getHeight() / 5, panel, best, bestRight);
        return best[0];
    }

    private static void scanTop(View view, int limit, View skip, View[] best, int[] bestRight) {
        if (view == skip || view.getVisibility() != View.VISIBLE
                || view.getTag() instanceof PlayerOverlay.Host) {
            return;
        }
        if (view.isClickable() && view.getWidth() > 0) {
            CharSequence description = view.getContentDescription();
            int[] at = new int[2];
            view.getLocationInWindow(at);
            int centerY = at[1] + view.getHeight() / 2;
            int right = at[0] + view.getWidth();
            if ((description == null || description.length() == 0) && centerY < limit && right > bestRight[0]) {
                List<String> texts = new ArrayList<>();
                collectTexts(view, texts, 3);
                if (texts.isEmpty() && isOnScreen(view)) {
                    best[0] = view;
                    bestRight[0] = right;
                }
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                scanTop(group.getChildAt(i), limit, skip, best, bestRight);
            }
        }
    }
}
