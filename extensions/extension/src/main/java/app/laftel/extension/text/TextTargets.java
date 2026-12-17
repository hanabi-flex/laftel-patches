package app.laftel.extension.text;

import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import app.laftel.extension.player.PlayerOverlay;

/**
 * Decides which React Native text a long press at a window point is about.
 *
 * <p>React Native gives the native views no ids or tags, so the work title, episode titles and
 * comments are recognized from the layout (device dumps of 3.124.0 under work/test: bm-4 detail
 * screen, bm-1 portrait player page, trim-1 comment sheet):
 * <ul>
 *   <li>Work detail screen: a horizontal tab row with "에피소드" and "사용자 평" or "비슷한 작품".
 *       The work title is the largest text above that row; the same string elsewhere on the screen
 *       (collapsed header, season button) counts too. Episode rows are pressable rows that contain
 *       a running time ("47분 · 2024.01.25"); their topmost text is the title.</li>
 *   <li>Portrait player page: the vertical scroll view right below the player. The two topmost
 *       texts above its "에피소드" header are the work title and the episode title. Episode list
 *       items are rows with a running time ("23분") as above. The comment preview row starts with
 *       "댓글 N".</li>
 *   <li>Comment sheet: a vertical list with a "댓글 N" header above it. Bodies are the texts that
 *       are not inside a pressable (user name, like and reply buttons) and are not a time, "더 보기"
 *       or the spoiler notice (the hidden text of a spoiler is never rendered).</li>
 * </ul>
 * Nothing responds over the video player: a full screen landscape player, the player area of the
 * portrait page (long press speed and the player's own gestures) or texts inside a player view.
 * Collapsed texts ("...더 보기") are one text view per line; their visible lines are joined.
 */
final class TextTargets {

    static final class Result {
        final TextView text;
        /** What the text was recognized as, or why nothing was: for the log. */
        final String reason;
        /** The text to show: the view's text, or the joined lines of a collapsed text. */
        String value;
        /** The text is collapsed ("...더 보기"): value holds only the visible lines. */
        boolean truncated;

        Result(TextView text, String reason) {
            this.text = text;
            this.reason = reason;
        }
    }

    private static final String REACT_TEXT_INTERFACE = "com.facebook.react.uimanager.ReactCompoundView";
    private static final String EPISODES_TAB = "에피소드";
    private static final String[] DETAIL_TABS = {"사용자 평", "비슷한 작품"};
    /** A comment or reply count label ("댓글", "댓글 67"); also the "답글" reply button. */
    private static final Pattern COMMENT_HEADER = Pattern.compile("^(댓글|답글)( [0-9,]+)?$");
    /** The header of a comment list always shows the count ("댓글 67", "답글 3"). */
    private static final Pattern COMMENT_LIST_HEADER = Pattern.compile("^(댓글|답글) [0-9,]+$");
    private static final Pattern RUNNING_TIME = Pattern.compile("^(\\d+시간( \\d+분)?|\\d+분)( · .*)?$");
    private static final Pattern COMMENT_TIME = Pattern.compile(
            "^(방금 ?전|\\d+ ?(초|분|시간|일|주|개월|달|년) ?전|\\d{2,4}[.\\-/]\\d{1,2}[.\\-/]\\d{1,2}\\.?)( \\(수정됨\\))?$");
    private static final Pattern MORE = Pattern.compile("^(\\.\\.\\.|…)?\\s*더 ?보기$");
    private static final String SPOILER_NOTICE = "스포일러가 있어요!";

    private static final Map<Class<?>, Boolean> reactTextClasses = new HashMap<>();

    private TextTargets() {
    }

    static Result find(View root, int x, int y, int scope) {
        if (root.getWidth() == 0 || root.getHeight() == 0) return new Result(null, "no window");
        View hit = hitTest(root, root, x, y, 0, 0);
        if (!(hit instanceof TextView) || !isReactText(hit)) return new Result(null, "not a text");
        TextView text = (TextView) hit;
        if (!hasText(text)) return new Result(null, "empty text");

        // Never over the video player. The work detail screen's trailer is a player too, but its
        // title is drawn over it, so only a player page (or a full screen player) blocks.
        View tabs = detailTabRow(root);
        String blocked = playerBlock(root, text, tabs, x, y);
        if (blocked != null) return new Result(null, blocked);

        Result result;
        if (scope == TextCopy.SCOPE_ALL) {
            result = new Result(text, "text (all texts)");
        } else {
            String kind = targetKind(root, text, tabs);
            if (kind == null) return new Result(null, "not a title or comment");
            result = new Result(text, kind);
        }
        fillValue(result);
        return result;
    }

    /** Why a long press at (x, y) is over the video, or null when it is not. */
    private static String playerBlock(View root, TextView text, View tabs, int x, int y) {
        int width = root.getWidth();
        int height = root.getHeight();
        boolean landscape = width > height;
        for (View player : PlayerOverlay.shownPlayers(root)) {
            // Landscape full screen (insets for a cutout or the navigation bar allowed).
            if (landscape && player.getWidth() >= width * 0.85f && player.getHeight() >= height * 0.85f) {
                return "full screen player";
            }
            if (isDescendant(text, player)) return "inside the player";
            if (tabs != null) continue; // The work detail screen: the trailer.
            if (!contains(player, x, y)) continue;
            // A comment sheet dragged over the video still counts as the sheet.
            View list = scrollAncestor(text, ScrollView.class);
            if (list != null && hasCommentHeaderAbove(list)) continue;
            return "over the player";
        }
        return null;
    }

    /**
     * Collapsed texts ("...더 보기": synopsis, long comments) are laid out by JS one line per text
     * view, and the hidden part is not in the view tree. Join the visible lines and say so.
     */
    private static void fillValue(Result result) {
        TextView text = result.text;
        View container = collapsedContainer(text);
        if (container == null) {
            result.value = text.getText().toString().trim();
            return;
        }
        List<TextView> lines = new ArrayList<>();
        collectTexts(container, lines);
        TextView[] sorted = lines.toArray(new TextView[0]);
        Arrays.sort(sorted, (a, b) -> top(a) != top(b) ? Integer.compare(top(a), top(b))
                : Integer.compare(left(a), left(b)));
        StringBuilder joined = new StringBuilder();
        for (TextView line : sorted) {
            String value = line.getText().toString();
            if (MORE.matcher(value.trim()).matches()) continue;
            joined.append(value);
        }
        result.value = joined.toString().trim();
        result.truncated = true;
    }

    /**
     * The view (up to three levels up) that holds text's line views and a "...더 보기" text,
     * or null when text is not part of a collapsed text.
     */
    private static View collapsedContainer(TextView text) {
        View current = text;
        for (int level = 0; level < 3; level++) {
            ViewParent parent = current.getParent();
            if (!(parent instanceof ViewGroup)) return null;
            ViewGroup group = (ViewGroup) parent;
            // Only a block of a few lines (collapsed comments show up to 6), not a whole screen
            // section that happens to contain a synopsis.
            if (group.getHeight() > Math.max(1, text.getHeight()) * 8) return null;
            TextView more = findTextMatching(group, MORE, 2);
            if (more != null) {
                if (more == text || top(more) + more.getHeight() <= top(text)) return null;
                return isLineBlock(group, text, more) ? group : null;
            }
            current = group;
        }
        return null;
    }

    // ---- recognition ----

    private static String targetKind(View root, TextView text, View tabs) {
        String value = text.getText().toString().trim();

        // Comment sheet (over the player page, or anywhere a comment list has its header).
        View list = scrollAncestor(text, ScrollView.class);
        if (list != null && hasCommentHeaderAbove(list)) {
            if (COMMENT_HEADER.matcher(value).matches()) return null;
            if (isCommentChrome(value)) return null;
            // User names and buttons are pressable; a collapsed comment may be pressable too
            // (tap to expand), which is fine.
            View pressable = clickableAncestor(text, list);
            if (pressable != null && collapsedContainer(text) == null) return null;
            return "comment";
        }

        // Portrait player page (the work detail screen, when visible, is never one).
        View page = tabs == null ? pageScroll(root, text) : null;
        if (page != null) {
            View header = findText(page, EPISODES_TAB);
            if (header != null && top(text) < top(header) && isTopTwo(page, text, top(header))) {
                return "player page title";
            }
            if (isEpisodeTitle(text, page)) return "player page episode";
            View row = clickableAncestor(text, page);
            if (row != null && isCommentPreview(row, text)) return "comment preview";
            return null;
        }

        // Work detail screen.
        if (tabs != null) {
            View screen = screenAncestor(tabs, root);
            if (screen != null) {
                // The same title elsewhere (collapsed top bar, season button) counts too, so the
                // title is compared by text, wherever that text is.
                TextView title = largestTextAbove(screen, top(tabs));
                if (title != null && (title == text || value.equals(title.getText().toString().trim()))) {
                    return "work title";
                }
                if (isDescendant(text, screen) && isEpisodeTitle(text, screen)) return "episode title";
            }
        }
        return null;
    }

    /** A list whose header ("댓글 67") sits above it, within a few levels up. */
    /**
     * Whether every text of group except "더 보기" is a line of one text: same left edge as text,
     * about the same height, stacked without gaps, with "더 보기" on the last line. A header block
     * (rating, title, genres, buttons, synopsis) is not.
     */
    private static boolean isLineBlock(View group, TextView text, TextView more) {
        List<TextView> texts = new ArrayList<>();
        collectTexts(group, texts);
        int slack = dp(group, 4);
        List<TextView> lines = new ArrayList<>();
        for (TextView t : texts) {
            if (t == more) continue;
            if (Math.abs(left(t) - left(text)) > slack) return false;
            if (Math.abs(t.getHeight() - text.getHeight()) > slack) return false;
            lines.add(t);
        }
        if (lines.isEmpty() || !lines.contains(text)) return false;
        TextView[] sorted = lines.toArray(new TextView[0]);
        Arrays.sort(sorted, (a, b) -> Integer.compare(top(a), top(b)));
        for (int i = 1; i < sorted.length; i++) {
            int gap = top(sorted[i]) - (top(sorted[i - 1]) + sorted[i - 1].getHeight());
            if (Math.abs(gap) > slack) return false;
        }
        TextView last = sorted[sorted.length - 1];
        int moreCenter = top(more) + more.getHeight() / 2;
        return moreCenter >= top(last) && moreCenter <= top(last) + last.getHeight();
    }

    private static boolean hasCommentHeaderAbove(View list) {
        int listTop = top(list);
        int slack = dp(list, 24);
        View current = list;
        for (int level = 0; level < 4; level++) {
            ViewParent parent = current.getParent();
            if (!(parent instanceof ViewGroup)) return false;
            ViewGroup group = (ViewGroup) parent;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child == current) continue;
                TextView header = findTextMatching(child, COMMENT_LIST_HEADER, 3);
                if (header != null && top(header) + header.getHeight() <= listTop + slack
                        && top(header) >= listTop - dp(list, 200)) {
                    return true;
                }
            }
            current = group;
        }
        return false;
    }

    private static boolean isCommentChrome(String value) {
        return COMMENT_TIME.matcher(value).matches() || MORE.matcher(value).matches()
                || value.startsWith(SPOILER_NOTICE) || value.matches("^[0-9,]+$") || "답글".equals(value);
    }

    /** The preview row of the player page: "댓글 67" and the latest comment in one pressable. */
    private static boolean isCommentPreview(View row, TextView text) {
        List<TextView> texts = new ArrayList<>();
        collectTexts(row, texts);
        boolean header = false;
        for (TextView t : texts) {
            if (COMMENT_HEADER.matcher(t.getText().toString().trim()).matches()) header = true;
        }
        String value = text.getText().toString().trim();
        return header && !COMMENT_HEADER.matcher(value).matches() && !isCommentChrome(value);
    }

    /** The topmost text of a pressable row that shows a running time ("23분", "47분 · 2024.01.25"). */
    private static boolean isEpisodeTitle(TextView text, View within) {
        View row = clickableAncestor(text, within);
        if (row == null) return false;
        List<TextView> texts = new ArrayList<>();
        collectTexts(row, texts);
        boolean hasTime = false;
        TextView topmost = null;
        for (TextView t : texts) {
            String value = t.getText().toString().trim();
            if (RUNNING_TIME.matcher(value).matches()) {
                hasTime = true;
                continue;
            }
            if (topmost == null || top(t) < top(topmost)
                    || (top(t) == top(topmost) && left(t) < left(topmost))) {
                topmost = t;
            }
        }
        return hasTime && topmost == text;
    }

    /** Whether text is one of the two topmost texts of the page above y (work title, episode title). */
    private static boolean isTopTwo(View page, TextView text, int above) {
        List<TextView> texts = new ArrayList<>();
        collectTexts(page, texts);
        List<TextView> candidates = new ArrayList<>();
        for (TextView t : texts) {
            if (top(t) < above) candidates.add(t);
        }
        TextView[] sorted = candidates.toArray(new TextView[0]);
        Arrays.sort(sorted, (a, b) -> top(a) != top(b) ? Integer.compare(top(a), top(b))
                : Integer.compare(left(a), left(b)));
        for (int i = 0; i < Math.min(2, sorted.length); i++) {
            if (sorted[i] == text) return true;
        }
        return false;
    }

    /** The portrait player page: a vertical scroll view starting right below a full-width player. */
    private static View pageScroll(View root, TextView text) {
        if (root.getWidth() >= root.getHeight()) return null;
        for (View player : PlayerOverlay.shownPlayers(root)) {
            if (player.getWidth() < root.getWidth() - 2) continue;
            int bottom = top(player) + player.getHeight();
            for (View scroll = scrollAncestor(text, ScrollView.class); scroll != null;
                    scroll = scrollAncestor(scroll, ScrollView.class)) {
                if (Math.abs(top(scroll) - bottom) <= dp(root, 8) && findText(scroll, EPISODES_TAB) != null) {
                    return scroll;
                }
            }
        }
        return null;
    }

    /**
     * The tab row of the work detail screen ("에피소드", "사용자 평", "비슷한 작품"), when it is the
     * visible screen (the topmost view at its first tab belongs to it).
     */
    private static View detailTabRow(View root) {
        List<View> rows = new ArrayList<>();
        collectHorizontalScrolls(root, rows);
        for (View row : rows) {
            View episodes = findText(row, EPISODES_TAB);
            if (episodes == null) continue;
            boolean other = false;
            for (String tab : DETAIL_TABS) {
                if (findText(row, tab) != null) other = true;
            }
            if (!other) continue;
            int cx = left(episodes) + episodes.getWidth() / 2;
            int cy = top(episodes) + episodes.getHeight() / 2;
            View hit = hitTest(root, root, cx, cy, 0, 0);
            if (hit != null && isDescendant(hit, row)) return row;
        }
        return null;
    }

    /** The first ancestor of view that is nearly as tall as the window: the screen. */
    private static View screenAncestor(View view, View root) {
        ViewParent parent = view.getParent();
        while (parent instanceof View) {
            View p = (View) parent;
            if (p.getHeight() >= root.getHeight() * 0.85f) return p;
            parent = p.getParent();
        }
        return null;
    }

    /** The largest text (by font size, then line height) of screen laid out above window y. */
    private static TextView largestTextAbove(View screen, int above) {
        List<TextView> texts = new ArrayList<>();
        collectTexts(screen, texts);
        TextView best = null;
        float bestSize = 0;
        float bestLine = 0;
        for (TextView t : texts) {
            if (top(t) + t.getHeight() > above) continue;
            // Buttons ("5화 재생하기") and the synopsis are pressable; the title is not. A long
            // title is shrunk to fit (adjustsFontSizeToFit), so it may not be the largest otherwise.
            if (clickableAncestor(t, screen) != null) continue;
            float size = fontSize(t);
            float line = t.getHeight() / (float) Math.max(1, t.getLineCount());
            if (best == null || size > bestSize + 0.5f || (Math.abs(size - bestSize) <= 0.5f && line > bestLine)) {
                best = t;
                bestSize = size;
                bestLine = line;
            }
        }
        return best;
    }

    /**
     * Font size in pixels. React Native sets the size with AbsoluteSizeSpan on the text, not with
     * setTextSize, so the largest span size wins over the view's own size.
     */
    private static float fontSize(TextView view) {
        float size = view.getTextSize();
        CharSequence text = view.getText();
        if (text instanceof Spanned) {
            AbsoluteSizeSpan[] spans = ((Spanned) text).getSpans(0, text.length(), AbsoluteSizeSpan.class);
            float density = view.getResources().getDisplayMetrics().scaledDensity;
            float largest = 0;
            for (AbsoluteSizeSpan span : spans) {
                float px = span.getDip() ? span.getSize() * density : span.getSize();
                if (px > largest) largest = px;
            }
            if (largest > 0) size = largest;
        }
        return size;
    }

    // ---- view tree helpers ----

    static boolean isReactText(View view) {
        Class<?> cls = view.getClass();
        Boolean cached = reactTextClasses.get(cls);
        if (cached == null) {
            cached = implementsInterface(cls, REACT_TEXT_INTERFACE);
            reactTextClasses.put(cls, cached);
        }
        return cached;
    }

    private static boolean implementsInterface(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            for (Class<?> i : c.getInterfaces()) {
                if (name.equals(i.getName()) || implementsInterface(i, name)) return true;
            }
        }
        return false;
    }

    private static boolean hasText(TextView view) {
        CharSequence text = view.getText();
        return text != null && text.toString().trim().length() > 0;
    }

    private static <T> View scrollAncestor(View view, Class<T> type) {
        ViewParent parent = view.getParent();
        while (parent instanceof View) {
            if (type.isInstance(parent)) return (View) parent;
            parent = parent.getParent();
        }
        return null;
    }

    /** The nearest clickable ancestor of view below stop (exclusive), or null. */
    private static View clickableAncestor(View view, View stop) {
        ViewParent parent = view.getParent();
        while (parent instanceof View && parent != stop) {
            View p = (View) parent;
            if (p.isClickable()) return p;
            parent = p.getParent();
        }
        return null;
    }

    private static void collectTexts(View view, List<TextView> out) {
        if (view.getVisibility() != View.VISIBLE || out.size() >= 400) return;
        if (view instanceof TextView) {
            if (isReactText(view) && hasText((TextView) view)) out.add((TextView) view);
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectTexts(group.getChildAt(i), out);
        }
    }

    private static void collectHorizontalScrolls(View view, List<View> out) {
        if (view.getVisibility() != View.VISIBLE) return;
        if (view instanceof HorizontalScrollView && view.isShown()) out.add(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectHorizontalScrolls(group.getChildAt(i), out);
        }
    }

    private static TextView findText(View view, String expected) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            return text != null && expected.contentEquals(text.toString().trim()) ? (TextView) view : null;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findText(group.getChildAt(i), expected);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static TextView findTextMatching(View view, Pattern pattern, int depth) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            return text != null && pattern.matcher(text.toString().trim()).matches() ? (TextView) view : null;
        }
        if (depth > 0 && view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findTextMatching(group.getChildAt(i), pattern, depth - 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean isDescendant(View view, View ancestor) {
        View current = view;
        while (current != null) {
            if (current == ancestor) return true;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    private static boolean contains(View view, int x, int y) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return x >= at[0] && y >= at[1] && x < at[0] + view.getWidth() && y < at[1] + view.getHeight();
    }

    private static int top(View view) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return at[1];
    }

    private static int left(View view) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return at[0];
    }

    private static int dp(View view, float value) {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }

    // ---- hit test (as in PlayerOverlay: topmost view that paints at the point) ----

    /** The topmost view that draws something at window (x, y); (parentX, parentY) is its parent's origin. */
    private static View hitTest(View root, View view, int x, int y, float parentX, float parentY) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() <= 0.01f) return null;
        float left = view == root ? 0 : parentX + view.getLeft() + view.getTranslationX();
        float top = view == root ? 0 : parentY + view.getTop() + view.getTranslationY();
        if (x < left || y < top || x >= left + view.getWidth() || y >= top + view.getHeight()) return null;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            float childX = left - view.getScrollX();
            float childY = top - view.getScrollY();
            int[] order = drawingOrder(group);
            for (int position = order.length - 1; position >= 0; position--) {
                View hit = hitTest(root, group.getChildAt(order[position]), x, y, childX, childY);
                if (hit != null) return hit;
            }
        }
        return paints(view) || (view instanceof TextView && hasText((TextView) view)) ? view : null;
    }

    private static boolean paints(View view) {
        Drawable background = view.getBackground();
        if (background != null && background.getOpacity() != PixelFormat.TRANSPARENT) return true;
        if (view instanceof ImageView) return ((ImageView) view).getDrawable() != null;
        return view instanceof android.view.SurfaceView || view instanceof android.view.TextureView;
    }

    private static boolean customOrder(ViewGroup group) throws Exception {
        Method method = ViewGroup.class.getDeclaredMethod("isChildrenDrawingOrderEnabled");
        method.setAccessible(true);
        return (Boolean) method.invoke(group);
    }

    /** Child indices in drawing order: Z first, then the group's custom order, else index order. */
    private static int[] drawingOrder(ViewGroup group) {
        int count = group.getChildCount();
        Integer[] order = new Integer[count];
        for (int i = 0; i < count; i++) order[i] = i;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                for (int position = 0; position < count; position++) {
                    int index = group.getChildDrawingOrder(position);
                    if (index < 0 || index >= count) throw new IllegalStateException("bad order");
                    order[position] = index;
                }
            } else if (customOrder(group)) {
                // Before API 29 only the protected getChildDrawingOrder(int, int) exists.
                Method method = ViewGroup.class.getDeclaredMethod("getChildDrawingOrder", int.class, int.class);
                method.setAccessible(true);
                for (int position = 0; position < count; position++) {
                    int index = (Integer) method.invoke(group, count, position);
                    if (index < 0 || index >= count) throw new IllegalStateException("bad order");
                    order[position] = index;
                }
            }
        } catch (Throwable ex) {
            for (int i = 0; i < count; i++) order[i] = i;
        }
        Arrays.sort(order, (a, b) -> Float.compare(group.getChildAt(a).getZ(), group.getChildAt(b).getZ()));
        int[] result = new int[count];
        for (int i = 0; i < count; i++) result[i] = order[i];
        return result;
    }
}
