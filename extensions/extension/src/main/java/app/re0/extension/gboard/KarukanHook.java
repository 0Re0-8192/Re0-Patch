package app.re0.extension.gboard;

import android.content.Context;
import android.inputmethodservice.InputMethodService;
import android.os.SystemClock;
import android.util.Log;
import android.view.inputmethod.InputConnection;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

import org.json.JSONObject;

/**
 * Japanese input by karukan instead of Mozc.
 * <p>
 * The patch replaces the call {@code MozcJni.evalCommand(bytes)} in Gboard with
 * {@link #evalCommand(byte[])}. The bytes are a serialized Mozc {@code Command}. The karukan
 * engine answers the typing of romaji (a composition belongs to one engine from its first key
 * until it is empty again). The other keyboards (flick, 12 keys) are composed by Mozc, and the
 * engine converts the kana Mozc composed: its candidates come before Mozc's. Everything else,
 * and the case that karukan is not set up, go to Mozc, so Gboard keeps working.
 * <p>
 * Files are in the app's external files directory, {@code Android/data/<package>/files/karukan}:
 * <pre>
 * models/v3/g6-500-q8_0.gguf                               (main model, Q8_0)
 * models/v3/g6-lqat4-6000-q4_k_m.gguf                      (light model, Q4_K_M)
 * models/v3/t310-1500-q4_k_m.gguf                          (selective 2-stage rerank model, optional)
 * models/v3/tokenizer.json                                 (shared v3 tokenizer)
 * data/dict.bin                                            (system dictionary, optional)
 * config/config.toml                                       (written on the first run)
 * dump.flag                                                (create to log every command to logcat)
 * off.flag                                                 (create to turn karukan off)
 * nohybrid.flag                                            (create to leave out the Mozc candidates)
 * light_model_only.flag                                    (create to use only the lightweight Q4_K_M model)
 * norerank.flag                                            (create to disable the 2-stage rerank model)
 * nodownload.flag                                          (create to keep the first-run fetch off)
 * download_metered.flag                                    (create to allow the fetch on mobile data)
 * keepconfig.flag                                          (create to keep a hand-edited config.toml)
 * </pre>
 * The models and the dictionary are fetched on the first run when they are missing ({@link KarukanDownload}).
 */
@SuppressWarnings("unused")
public final class KarukanHook {
    private static final String TAG = "GboardKarukan";
    private static final String MOZC_JNI = "com.google.android.apps.inputmethod.libs.mozc.session.MozcJni";
    private static final long FLAG_POLL_MS = 5000L;

    /** 0: not tried yet, 1: running, -1: not available. */
    private static volatile int state; // read outside the lock; the download thread resets it
    private static Method mozcEval;
    private static File root;
    private static volatile long flagsCheckedAt;
    private static volatile boolean offFlag;
    private static volatile boolean dumpFlag;

    /** The input method service, for the text before the cursor. Set when the service is created. */
    private static volatile InputMethodService service;

    private KarukanHook() {
    }

    public static void setService(InputMethodService inputMethodService) {
        service = inputMethodService;
    }

    static InputMethodService service() {
        return service;
    }

    private static void refreshFlags() {
        File dir = root;
        if (dir == null) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long last = flagsCheckedAt;
        if (last != 0 && now - last < FLAG_POLL_MS) {
            return;
        }
        flagsCheckedAt = now == 0 ? 1L : now;
        offFlag = new File(dir, "off.flag").exists();
        dumpFlag = new File(dir, "dump.flag").exists();
    }

    public static byte[] evalCommand(byte[] command) {
        KarukanNotice.flush();
        byte[] reply = null;
        if (state >= 0) {
            synchronized (KarukanHook.class) {
                if (state == 0) {
                    setUp();
                }
            }
        }
        if (state > 0) {
            refreshFlags();
        }
        if (state > 0 && !offFlag) {
            try {
                byte[] withContext = withContext(command);
                if (withContext != command && dumpFlag) {
                    log("ctx", withContext);
                }
                reply = KarukanNative.handle(withContext);
                if (reply != null && hybrid) {
                    reply = addMozcCandidates(command, reply);
                }
            } catch (Throwable t) {
                fail("handle", t);
            }
        }
        boolean dump = state > 0 && dumpFlag;
        if (dump) {
            log("in ", command);
        }
        if (reply == null) {
            if (state > 0 && hybrid) {
                clearMozcComposition(command);
            }
            reply = callMozc(command);
            if (state > 0) {
                try {
                    byte[] amended = KarukanNative.observe(command, reply);
                    if (amended != null) {
                        reply = amended;
                    }
                } catch (Throwable t) {
                    fail("observe", t);
                }
            }
            if (dump) {
                log("mozc", reply);
            }
        } else if (dump) {
            log("karukan", reply);
        }
        return reply;
    }

    /**
     * Hybrid: while karukan composes, Mozc gets the same keys in the background and its candidates (symbols,
     * emoji, ...) are added after karukan's. Off when the library is too old to have it, after an error in it,
     * or when {@code nohybrid.flag} exists.
     */
    private static volatile boolean hybrid;

    private static byte[] addMozcCandidates(byte[] command, byte[] reply) {
        try {
            byte[] shadow = KarukanNative.shadowCommand(command);
            if (shadow == null) {
                return reply;
            }
            byte[] merged = KarukanNative.shadowReply(callMozc(shadow));
            return merged != null ? merged : reply;
        } catch (Throwable t) {
            hybridOff();
            Log.e(TAG, "The Mozc candidates are off after an error", t);
            return reply;
        }
    }

    /**
     * The library is told too: it follows a flick composition only while the hybrid exchange runs, since that
     * exchange reverts Mozc's kana after a karukan candidate is committed.
     */
    private static void hybridOff() {
        hybrid = false;
        try {
            KarukanNative.setHybrid(false);
        } catch (Throwable ignored) {
            // the flag above is what matters here
        }
    }

    /** Before a command goes to Mozc for real: clears the composition that Mozc holds in the background. */
    private static void clearMozcComposition(byte[] command) {
        try {
            byte[] revert = KarukanNative.shadowRevert(command);
            if (revert != null) {
                callMozc(revert);
            }
        } catch (Throwable t) {
            hybridOff();
            Log.e(TAG, "The Mozc candidates are off after an error", t);
        }
    }

    /** How many characters before the cursor are given to the engine. The engine keeps the tail of it. */
    private static final int CONTEXT_LENGTH = 200;

    private static final int TYPE_SEND_KEY = 3;

    /**
     * Gboard sends the Mozc input with an empty context. The text that is already in the field before the cursor
     * is the context of the conversion, so it is read from the input connection and put into the context of the
     * input (Command.input.context.preceding_text). Only for a key that is sent, and only when the context is empty.
     * The original command is returned when anything is not as expected.
     */
    private static byte[] withContext(byte[] command) {
        try {
            InputMethodService ime = service;
            if (ime == null) {
                return command;
            }
            byte[] input = null;
            int inputStart = -1;
            int inputEnd = -1;
            int position = 0;
            while (position < command.length) {
                int fieldStart = position;
                int afterTag = varintEnd(command, position);
                if (afterTag < 0) {
                    return command;
                }
                long tag = readVarint(command, position);
                position = afterTag;
                int field = (int) (tag >>> 3);
                int wire = (int) (tag & 7);
                if (wire == 0) {
                    position = varintEnd(command, position);
                    if (position < 0) {
                        return command;
                    }
                } else if (wire == 2) {
                    int afterLen = varintEnd(command, position);
                    if (afterLen < 0) {
                        return command;
                    }
                    long rawLen = readVarint(command, position);
                    if (rawLen < 0 || rawLen > command.length - afterLen) {
                        return command;
                    }
                    int length = (int) rawLen;
                    position = afterLen;
                    if (field == 1 && input == null) {
                        input = java.util.Arrays.copyOfRange(command, position, position + length);
                        inputStart = fieldStart;
                        inputEnd = position + length;
                    }
                    position += length;
                } else if (wire == 1) {
                    if (position > command.length - 8) {
                        return command;
                    }
                    position += 8;
                } else if (wire == 5) {
                    if (position > command.length - 4) {
                        return command;
                    }
                    position += 4;
                } else {
                    return command;
                }
            }
            if (input == null) {
                return command;
            }

            ByteArrayOutputStream rebuilt = new ByteArrayOutputStream(input.length + 64);
            boolean sendKey = false;
            boolean hasContext = false;
            position = 0;
            while (position < input.length) {
                int fieldStart = position;
                int afterTag = varintEnd(input, position);
                if (afterTag < 0) {
                    return command;
                }
                long tag = readVarint(input, position);
                position = afterTag;
                int field = (int) (tag >>> 3);
                int wire = (int) (tag & 7);
                int end;
                if (wire == 0) {
                    end = varintEnd(input, position);
                    if (end < 0) {
                        return command;
                    }
                    long value = readVarint(input, position);
                    if (field == 1 && value == TYPE_SEND_KEY) {
                        sendKey = true;
                    }
                } else if (wire == 2) {
                    int body = varintEnd(input, position);
                    if (body < 0) {
                        return command;
                    }
                    long rawLen = readVarint(input, position);
                    if (rawLen < 0 || rawLen > input.length - body) {
                        return command;
                    }
                    int length = (int) rawLen;
                    end = body + length;
                    if (field == 6) {
                        if (length > 0) {
                            hasContext = true;
                        } else {
                            // An empty context is replaced below.
                            position = end;
                            continue;
                        }
                    }
                } else if (wire == 1) {
                    if (position > input.length - 8) {
                        return command;
                    }
                    end = position + 8;
                } else if (wire == 5) {
                    if (position > input.length - 4) {
                        return command;
                    }
                    end = position + 4;
                } else {
                    return command;
                }
                rebuilt.write(input, fieldStart, end - fieldStart);
                position = end;
            }
            if (!sendKey || hasContext) {
                return command;
            }

            InputConnection connection = ime.getCurrentInputConnection();
            CharSequence before = connection == null ? null : connection.getTextBeforeCursor(CONTEXT_LENGTH, 0);
            if (before == null || before.length() == 0) {
                return command;
            }
            byte[] text = before.toString().getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream context = new ByteArrayOutputStream(text.length + 8);
            writeVarint(context, (1 << 3) | 2);
            writeVarint(context, text.length);
            context.write(text, 0, text.length);
            writeVarint(rebuilt, (6 << 3) | 2);
            writeVarint(rebuilt, context.size());
            rebuilt.write(context.toByteArray(), 0, context.size());

            byte[] newInput = rebuilt.toByteArray();
            ByteArrayOutputStream result = new ByteArrayOutputStream(command.length + newInput.length);
            result.write(command, 0, inputStart);
            writeVarint(result, (1 << 3) | 2);
            writeVarint(result, newInput.length);
            result.write(newInput, 0, newInput.length);
            result.write(command, inputEnd, command.length - inputEnd);
            return result.toByteArray();
        } catch (Throwable t) {
            Log.w(TAG, "No context", t);
            return command;
        }
    }

    private static long readVarint(byte[] bytes, int position) {
        long value = 0;
        int shift = 0;
        while (position < bytes.length && shift < 64) {
            int b = bytes[position++];
            value |= (long) (b & 0x7f) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
            shift += 7;
        }
        return value;
    }

    private static int varintEnd(byte[] bytes, int position) {
        if (position < 0 || position >= bytes.length) {
            return -1;
        }
        int limit = Math.min(bytes.length, position + 10);
        while (position < limit) {
            if ((bytes[position++] & 0x80) == 0) {
                return position;
            }
        }
        return -1;
    }

    private static void writeVarint(ByteArrayOutputStream out, long value) {
        while ((value & ~0x7fL) != 0) {
            out.write((int) ((value & 0x7f) | 0x80));
            value >>>= 7;
        }
        out.write((int) value);
    }

    private static byte[] callMozc(byte[] command) {
        try {
            if (mozcEval == null) {
                mozcEval = Class.forName(MOZC_JNI).getMethod("evalCommand", byte[].class);
            }
            return (byte[]) mozcEval.invoke(null, (Object) command);
        } catch (Exception ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new IllegalStateException(cause);
        }
    }

    /** The files of karukan: {@code Android/data/<package>/files/karukan}. */
    static File rootDir(Context context) {
        File base = context.getExternalFilesDir(null);
        if (base == null) {
            base = context.getFilesDir();
        }
        return new File(base, "karukan");
    }

    /** Whether the switch file {@code name} is there. */
    static boolean hasFlag(Context context, String name) {
        return new File(rootDir(context), name).exists();
    }

    /** Creates or removes the switch file {@code name}; the running keyboard takes it up at once. */
    static void setFlag(Context context, String name, boolean present) {
        File file = new File(rootDir(context), name);
        try {
            if (present) {
                //noinspection ResultOfMethodCallIgnored
                file.getParentFile().mkdirs();
                //noinspection ResultOfMethodCallIgnored
                file.createNewFile();
            } else {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        } catch (Exception ex) {
            Log.e(TAG, "Could not change " + name, ex);
        }
        flagsCheckedAt = 0; // off.flag is read again at the next key
        // nohybrid.flag is read once at the start, so the library is told here
        if ("nohybrid.flag".equals(name) && state > 0) {
            try {
                KarukanNative.setHybrid(!present);
                hybrid = !present;
            } catch (Throwable t) {
                hybridOff();
            }
        }
    }

    /**
     * Runs a learning request (see {@code karukan-imserver}'s {@code learning_*} methods) in the engine,
     * starting it first when no key has yet. Null when karukan is not running or the request failed.
     */
    static JSONObject learning(String method, JSONObject params) {
        synchronized (KarukanHook.class) {
            if (state == 0) {
                setUp();
            }
        }
        if (state <= 0) {
            return null;
        }
        try {
            byte[] request = new JSONObject().put("method", method).put("params", params)
                    .toString().getBytes(StandardCharsets.UTF_8);
            byte[] result = KarukanNative.learning(request);
            return result == null ? null : new JSONObject(new String(result, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            Log.e(TAG, method + " failed", t);
            return null;
        }
    }

    /** Starts a background fetch when model switches require a file that is not on disk yet. */
    static void onModelSettingChanged(Context context) {
        File dir = rootDir(context);
        if (!KarukanDownload.complete(dir)) {
            KarukanDownload.start(context.getApplicationContext(), dir, KarukanHook::retrySetUp);
        }
    }

    private static void setUp() {
        state = -1;
        try {
            Context context = AppContext.get();
            if (context == null) {
                return;
            }
            root = rootDir(context);
            flagsCheckedAt = 0;
            refreshFlags();
            boolean hasV3Tok = new File(root, KarukanDownload.TOKENIZER_PATH).isFile();
            boolean lightOnly = new File(root, "light_model_only.flag").exists();
            boolean noRerank = new File(root, "norerank.flag").exists();
            // v3 models (only usable once v3 tokenizer.json is also on disk), falling back to legacy models
            File v3Main = hasV3Tok ? new File(root, KarukanDownload.MAIN_PATH) : null;
            File v3Light = hasV3Tok ? new File(root, KarukanDownload.LIGHT_PATH) : null;
            File v3Rerank = (hasV3Tok && !noRerank) ? new File(root, KarukanDownload.RERANK_PATH) : null;
            File mainModel = (v3Main != null && v3Main.isFile()) ? v3Main
                    : firstPresent(root, KarukanDownload.LEGACY_SMALL_PATHS);
            File lightModel = (v3Light != null && v3Light.isFile()) ? v3Light
                    : firstPresent(root, KarukanDownload.LEGACY_XSMALL_PATHS);
            File rerankModel = (v3Rerank != null && v3Rerank.isFile()) ? v3Rerank : null;
            if (!KarukanDownload.complete(root)) {
                // fetch what is missing (Mozc answers meanwhile), then set up again
                KarukanDownload.start(context, root, KarukanHook::retrySetUp);
            }
            if (mainModel == null && lightModel == null) {
                Log.i(TAG, "No model in " + root + " yet, Mozc is used");
                return;
            }
            File config = new File(root, "config");
            File data = new File(root, "data");
            config.mkdirs();
            data.mkdirs();
            File toml = new File(config, "config.toml");
            // written at every start from the files there are (a model fetched since the last start is
            // picked up); keepconfig.flag keeps a hand-edited one
            if (!toml.exists() || !new File(root, "keepconfig.flag").exists()) {
                writeConfig(toml, mainModel, lightModel, rerankModel, lightOnly);
            }
            System.load(installLibrary(context).getAbsolutePath());
            KarukanNative.init(data.getAbsolutePath(), config.getAbsolutePath());
            try {
                hybrid = !new File(root, "nohybrid.flag").exists();
                KarukanNative.setHybrid(hybrid);
            } catch (UnsatisfiedLinkError e) {
                hybrid = false; // a library without the Mozc candidates
            }
            state = 1;
            Log.i(TAG, "karukan is on, files in " + root);
        } catch (Throwable t) {
            fail("setUp", t);
        }
    }

    /**
     * Copies the native library out of the assets (the patch put it there) when this build of the
     * app has not copied it yet. The file is read only, as Android requires for loaded code.
     */
    private static File installLibrary(Context context) throws Exception {
        File lib = new File(context.getFilesDir(), "libkarukan_jni.so");
        File stamp = new File(context.getFilesDir(), "libkarukan_jni.stamp");
        // A libkarukan_jni.so next to the models wins over the one in the app (for trying a new
        // build without patching again).
        File override = new File(root, "libkarukan_jni.so");
        String version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime
                + (override.isFile() ? ":" + override.length() + ":" + override.lastModified() : "");
        String copied = stamp.isFile() ? new String(java.nio.file.Files.readAllBytes(stamp.toPath()),
                StandardCharsets.UTF_8) : "";
        if (!lib.isFile() || !version.equals(copied)) {
            //noinspection ResultOfMethodCallIgnored
            lib.setWritable(true);
            //noinspection ResultOfMethodCallIgnored
            lib.delete();
            try (java.io.InputStream in = override.isFile() ? new java.io.FileInputStream(override)
                    : context.getAssets().open("karukan_jni.so");
                 FileOutputStream out = new FileOutputStream(lib)) {
                byte[] buffer = new byte[1 << 16];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    out.write(buffer, 0, n);
                }
            }
            //noinspection ResultOfMethodCallIgnored
            lib.setReadOnly();
            try (FileOutputStream out = new FileOutputStream(stamp)) {
                out.write(version.getBytes(StandardCharsets.UTF_8));
            }
        }
        return lib;
    }

    /** After the first-run fetch: set up again, unless karukan already runs (then the new files wait for a restart). */
    static void retrySetUp() {
        synchronized (KarukanHook.class) {
            if (state < 0) {
                state = 0;
            }
        }
    }

    /** Returns the first path under {@code root} that exists as a file, or null. */
    private static File firstPresent(File root, String[] paths) {
        for (String path : paths) {
            File f = new File(root, path);
            if (f.isFile()) {
                return f;
            }
        }
        return null;
    }

    private static void writeConfig(File toml, File mainModel, File lightModel, File rerankModel, boolean lightOnly)
            throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("# written by the karukan patch at every start (keepconfig.flag keeps a hand-edited one)\n");
        sb.append("[models]\n");
        boolean hasMain = mainModel != null && mainModel.isFile();
        boolean hasLight = lightModel != null && lightModel.isFile();
        boolean hasRerank = rerankModel != null && rerankModel.isFile();
        if (hasMain) {
            sb.append("karukan-main = \"").append(mainModel.getAbsolutePath()).append("\"\n");
        }
        if (hasLight) {
            sb.append("karukan-light = \"").append(lightModel.getAbsolutePath()).append("\"\n");
        }
        if (hasRerank) {
            sb.append("karukan-rerank = \"").append(rerankModel.getAbsolutePath()).append("\"\n");
        }
        String chosenMain;
        String chosenLight;
        if (lightOnly) {
            chosenMain = hasLight ? "karukan-light" : "karukan-main";
            chosenLight = chosenMain;
        } else {
            chosenMain = hasMain ? "karukan-main" : "karukan-light";
            chosenLight = hasLight ? "karukan-light" : chosenMain;
        }
        sb.append("\n[conversion]\n");
        sb.append("model = \"").append(chosenMain).append("\"\n");
        sb.append("light_model = \"").append(chosenLight).append("\"\n");
        if (hasRerank) {
            sb.append("rerank_model = \"karukan-rerank\"\n");
            sb.append("rerank_mode = \"space\"\n");
        } else {
            sb.append("rerank_model = \"\"\n");
            sb.append("rerank_mode = \"off\"\n");
        }
        sb.append("n_threads = 4\n");
        // the engine's default; written out so a library built before it was raised from 10 uses it too
        sb.append("context_chars = 25\n");
        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        File tmp = new File(toml.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
        }
        if (!tmp.renameTo(toml)) {
            try (FileOutputStream out = new FileOutputStream(toml)) {
                out.write(bytes);
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    private static void fail(String where, Throwable t) {
        state = -1;
        Log.e(TAG, "karukan is off after an error in " + where, t);
        KarukanNotice.show(KarukanNotice.STOPPED);
    }

    private static void log(String tag, byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes == null ? 4 : bytes.length * 2);
        if (bytes == null) {
            sb.append("null");
        } else {
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
        }
        String s = sb.toString();
        for (int i = 0; i < s.length(); i += 3000) {
            Log.d(TAG, tag + " " + s.substring(i, Math.min(s.length(), i + 3000)));
        }
    }
}
