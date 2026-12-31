package app.laftel.extension.clipboard;

import android.app.Activity;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.laftel.extension.settings.PatchSettings;
import app.laftel.extension.shared.Utils;

/**
 * Title clipboard patch: works are added to a list from their detail screen ({@link ClipboardButton},
 * left of the share button). While a comment or 신작톡 input has focus, a movable and resizable window
 * ({@link ClipboardPanel}) shows the list; a tap puts the title into the input.
 *
 * <p>The list is the patch's own, kept in the app's private preferences. It is not the system
 * clipboard. A work is known by its title: the screens' native views hold no work id.
 * Evidence: docs/analysis/findings/2026-12-31-title-clipboard.md.
 */
public final class TitleClipboard {

    /** Must match PATCH_NAME in TitleClipboardPatch.kt. */
    private static final String PATCH_NAME = "Title clipboard";

    private static final String PREF_ON = "clipboard.on";
    private static final String PREF_LISTS = "clipboard.lists";
    private static final String PREF_TITLES = "clipboard.titles";
    private static final int MAX_TITLES = 300;

    private static volatile Boolean available;
    private static volatile int version;

    private TitleClipboard() {
    }

    // ---- settings ----

    /** Whether the Title clipboard patch was applied to this app. */
    public static boolean isAvailable() {
        Boolean value = available;
        if (value == null) {
            value = PatchSettings.getAppliedPatchList().contains(PATCH_NAME);
            available = value;
        }
        return value;
    }

    public static boolean isOn() {
        return get(PREF_ON);
    }

    public static boolean setOn(boolean on) {
        return set(PREF_ON, on);
    }

    /** Whether the window also shows the 시청 기록, 보고싶다 and 다 본 작품 lists. */
    public static boolean isListsOn() {
        return get(PREF_LISTS);
    }

    /** Switching the lists off also deletes the titles kept of them. */
    public static boolean setListsOn(boolean on) {
        if (!set(PREF_LISTS, on)) return false;
        if (!on) WatchLists.clear();
        return true;
    }

    /** The window's default place and size. */
    public static boolean resetWindow() {
        return ClipboardPanel.resetWindow();
    }

    private static boolean get(String key) {
        SharedPreferences prefs = PatchSettings.prefs();
        return prefs == null || prefs.getBoolean(key, true);
    }

    private static boolean set(String key, boolean on) {
        SharedPreferences prefs = PatchSettings.prefs();
        if (prefs == null) return false;
        boolean previous = prefs.getBoolean(key, true);
        if (prefs.edit().putBoolean(key, on).commit()) return true;
        // commit() changes the in-memory value even when the write fails; keep the old one.
        prefs.edit().putBoolean(key, previous).apply();
        return false;
    }

    // ---- titles ----

    /** A title on one line. */
    static String clean(String title) {
        return title.replaceAll("\\s+", " ").trim();
    }

    /** Changes whenever the titles do. */
    static int version() {
        return version;
    }

    /** The saved titles, the one added last first. */
    static List<String> titles() {
        SharedPreferences prefs = PatchSettings.prefs();
        String raw = prefs == null ? null : prefs.getString(PREF_TITLES, null);
        if (raw == null) return Collections.emptyList();
        try {
            JSONArray array = new JSONArray(raw);
            List<String> titles = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) titles.add(array.getString(i));
            return titles;
        } catch (JSONException ex) {
            Utils.logException("Title clipboard: saved titles are broken", ex);
            return Collections.emptyList();
        }
    }

    static boolean contains(String title) {
        return titles().contains(title);
    }

    /** @return whether it was saved. */
    static boolean add(String title) {
        List<String> titles = new ArrayList<>(titles());
        titles.remove(title);
        titles.add(0, title);
        while (titles.size() > MAX_TITLES) titles.remove(titles.size() - 1);
        return save(titles);
    }

    /** @return whether it was saved. */
    static boolean remove(String title) {
        List<String> titles = new ArrayList<>(titles());
        return !titles.remove(title) || save(titles);
    }

    private static boolean save(List<String> titles) {
        SharedPreferences prefs = PatchSettings.prefs();
        if (prefs == null) return false;
        prefs.edit().putString(PREF_TITLES, new JSONArray(titles).toString()).apply();
        version++;
        Utils.logDebug("Title clipboard: " + titles.size() + " titles");
        return true;
    }

    // ---- install ----

    /** Called by ActivityTracker on every activity resume. */
    public static void onActivityResumed(Activity activity) {
        try {
            if (!isAvailable() || !activity.getClass().getName().startsWith("laftel.net.")) return;
            Window window = activity.getWindow();
            View root = window == null ? null : window.getDecorView();
            View content = root == null ? null : root.findViewById(android.R.id.content);
            if (!(content instanceof ViewGroup)) return;
            ClipboardHost host = ClipboardHost.find(root);
            if (host == null) host = new ClipboardHost(activity, (ViewGroup) content, root);
            host.update();
        } catch (Throwable ex) {
            Utils.logException("Title clipboard: install failure", ex);
        }
        try {
            if (isAvailable()) WatchListReader.install();
        } catch (Throwable ex) {
            Utils.logException("Title clipboard: list reader install failure", ex);
        }
    }
}
