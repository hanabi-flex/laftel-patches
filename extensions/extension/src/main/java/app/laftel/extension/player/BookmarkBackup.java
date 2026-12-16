package app.laftel.extension.player;

import android.app.Activity;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import app.laftel.extension.shared.Utils;

/**
 * Backup and restore of the playback bookmarks (patch settings screen): the JSON document of
 * {@link Bookmarks#toJson} through the clipboard or a file the user picks. Restore merges; it
 * never removes bookmarks.
 *
 * <p>Files go through the system document picker. Its result comes back to a headless platform
 * fragment ({@link ResultFragment}) of the current activity, so no activity of the app is changed
 * and no manifest entry is needed. The fragment is not restored when the activity is recreated
 * while the picker is open (MainActivity calls {@code super.onCreate(null)}), and the result is
 * then lost: the user repeats the action. File reads and writes run on a background thread
 * (cloud providers may block on the network).
 */
@SuppressWarnings("deprecation") // Platform fragments: still present, and need no AndroidX.
public final class BookmarkBackup {

    private static final String FRAGMENT_TAG = "app.laftel.extension.bookmark_backup";
    private static final int REQUEST_EXPORT = 0x4C42;
    private static final int REQUEST_IMPORT = 0x4C43;
    /** Backups are small; a larger file is not a bookmark backup. */
    private static final int MAX_FILE_BYTES = 4 * 1024 * 1024;

    /** Called after a restore or export finished (the settings screen updates its count). */
    public interface Listener {
        void onFinished();
    }

    /** Weak: the settings screen keeps its listener while it is open. */
    private static java.lang.ref.WeakReference<Listener> listener = new java.lang.ref.WeakReference<>(null);

    private BookmarkBackup() {
    }

    public static void setListener(Listener value) {
        listener = new java.lang.ref.WeakReference<>(value);
    }

    private static void finished() {
        Listener current = listener.get();
        if (current != null) current.onFinished();
    }

    // ---- clipboard ----

    public static void copyToClipboard(Context context) {
        try {
            ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("라프텔 북마크", Bookmarks.toJson()));
            int[] counts = Bookmarks.counts();
            Utils.logInfo("Bookmarks: copied " + counts[1] + " bookmarks to the clipboard");
            toast(context, "북마크 " + counts[1] + "개를 JSON으로 복사했습니다.");
        } catch (Throwable ex) {
            Utils.logException("Bookmarks: copy failure", ex);
            toast(context, "복사하지 못했습니다.");
        }
    }

    public static void pasteFromClipboard(Context context) {
        try {
            ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = clipboard.getPrimaryClip();
            CharSequence text = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).coerceToText(context);
            if (text == null || text.toString().trim().isEmpty()) {
                toast(context, "클립보드가 비어 있습니다.");
                return;
            }
            restore(context, text.toString(), "clipboard");
        } catch (Throwable ex) {
            Utils.logException("Bookmarks: paste failure", ex);
            toast(context, "클립보드를 읽지 못했습니다.");
        }
    }

    private static void restore(Context context, String json, String from) {
        try {
            int added = Bookmarks.merge(json);
            Utils.logInfo("Bookmarks: restored from " + from + ", " + added + " added");
            toast(context, added == 0 ? "새로 추가된 북마크가 없습니다." : "북마크 " + added + "개를 복원했습니다.");
        } catch (JSONException ex) {
            Utils.logDebug("Bookmarks: not a backup (" + ex.getMessage() + ")");
            toast(context, "북마크 백업 JSON이 아닙니다.");
        }
        finished();
    }

    // ---- files ----

    public static void exportFile(Activity activity) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        String date = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
        intent.putExtra(Intent.EXTRA_TITLE, "laftel-bookmarks-" + date + ".json");
        start(activity, intent, REQUEST_EXPORT);
    }

    public static void importFile(Activity activity) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // Providers label .json files differently (application/json, text/plain, octet-stream).
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/json", "text/plain", "text/json", "application/octet-stream"});
        start(activity, intent, REQUEST_IMPORT);
    }

    private static void start(Activity activity, Intent intent, int request) {
        try {
            FragmentManager manager = activity.getFragmentManager();
            Fragment fragment = manager.findFragmentByTag(FRAGMENT_TAG);
            if (!(fragment instanceof ResultFragment)) {
                fragment = new ResultFragment();
                manager.beginTransaction().add(fragment, FRAGMENT_TAG).commitNow();
            }
            fragment.startActivityForResult(intent, request);
        } catch (android.content.ActivityNotFoundException ex) {
            Utils.logException("Bookmarks: no document picker", ex);
            toast(activity, "파일 선택 화면을 열 수 없습니다. JSON 복사·붙여넣기를 써 주세요.");
        } catch (Throwable ex) {
            Utils.logException("Bookmarks: document picker failure", ex);
            toast(activity, "파일 선택 화면을 열 수 없습니다. JSON 복사·붙여넣기를 써 주세요.");
        }
    }

    static void onResult(Context context, int request, int result, Intent data) {
        Uri uri = data == null ? null : data.getData();
        if (result != Activity.RESULT_OK || uri == null) return; // Cancelled.
        Context app = context.getApplicationContext();
        if (request == REQUEST_EXPORT) {
            String json = Bookmarks.toJson();
            int count = Bookmarks.counts()[1];
            background(() -> writeFile(app, uri, json, count));
        } else if (request == REQUEST_IMPORT) {
            background(() -> readFile(app, uri));
        }
    }

    private static void background(Runnable work) {
        Thread thread = new Thread(() -> {
            try {
                work.run();
            } catch (Throwable ex) {
                Utils.logException("Bookmarks: backup file failure", ex);
            }
        }, "LaftelPatches-bookmarks");
        thread.start();
    }

    /** Background thread. */
    private static void writeFile(Context context, Uri uri, String json, int count) {
        try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IllegalStateException("no output stream");
            out.write(json.getBytes(StandardCharsets.UTF_8));
            Utils.logInfo("Bookmarks: exported " + count + " bookmarks to a file");
            toast(context, "북마크 " + count + "개를 파일로 내보냈습니다.");
        } catch (Throwable ex) {
            Utils.logException("Bookmarks: export failure", ex);
            toast(context, "파일에 쓰지 못했습니다.");
        }
        Utils.runOnMainThread(BookmarkBackup::finished);
    }

    /** Background thread; the merge and its messages go back to the main thread. */
    private static void readFile(Context context, Uri uri) {
        String json;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("no input stream");
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
                if (buffer.size() > MAX_FILE_BYTES) {
                    toast(context, "북마크 백업 파일이 아닙니다 (너무 큼).");
                    return;
                }
            }
            json = new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable ex) {
            Utils.logException("Bookmarks: import read failure", ex);
            toast(context, "파일을 읽지 못했습니다.");
            return;
        }
        String text = json;
        Utils.runOnMainThread(() -> restore(context, text, "file"));
    }

    /** From any thread. */
    private static void toast(Context context, String text) {
        Context app = context.getApplicationContext();
        Utils.runOnMainThread(() -> Toast.makeText(app, text, Toast.LENGTH_LONG).show());
    }

    /** Receives the document picker's result. Public with a no-argument constructor: the platform recreates it. */
    public static final class ResultFragment extends Fragment {
        public ResultFragment() {
        }

        @Override
        public void onActivityResult(int requestCode, int resultCode, Intent data) {
            try {
                Context context = getActivity() != null ? getActivity() : Utils.getContext();
                if (context != null) onResult(context, requestCode, resultCode, data);
            } catch (Throwable ex) {
                Utils.logException("Bookmarks: picker result failure", ex);
            }
        }
    }
}
