// TEMPLATE ? reference implementation from the Shanwen port (see references/03-auto-provisioning.md).
// Reuse: copy to app/src/main/java/com/winlator/, rename the class/identifiers if you like,
// and adapt the constants below (SHORTCUT_NAME, GAME_DIR, EXE_NAME, GAME_UNCOMPRESSED_BYTES,
// TOUCH_PROFILE_ID, TOUCH_PROFILE_VERSION, buildTouchProfile() bindings & coordinates).
// Requires: MainActivity hooks + ContainerManager.createContainer public + noCompress asset
//           + AndroidManifest registration of ShanwenKeysActivity (see templates/patch_snippets.md).
package com.winlator;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.graphics.Color;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import com.winlator.box64.Box64Preset;
import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.container.GraphicsDrivers;
import com.winlator.container.ShortcutCreator;
import com.winlator.core.AppUtils;
import com.winlator.core.FileUtils;
import com.winlator.core.TarCompressorUtils;
import com.winlator.inputcontrols.InputControlsManager;
import com.winlator.xenvironment.RootFS;
import com.winlator.xenvironment.RootFSInstaller;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * One-tap onboarding for the self-contained Shanwen APK.
 * Extracts the Wine rootfs and the bundled game from APK assets on first launch,
 * creates a tuned container + shortcut, and launches the game directly.
 */
public abstract class ShanwenSetup {
    public static final String PREF_READY = "shanwen_ready";
    public static final String PREF_CONTAINER_ID = "shanwen_container_id";
    public static final String PREF_SHORTCUT_PATH = "shanwen_shortcut_path";
    public static final String GAME_ASSET = "game.zip";
    public static final String ROOTFS_ASSET = RootFSInstaller.FILENAME;
    public static final String GAME_DIR = "Shanwen";
    public static final String EXE_NAME = "Shanwen.exe";
    public static final String SHORTCUT_NAME = "山闻";
    private static final long GAME_UNCOMPRESSED_BYTES = 5031519929L;
    private static final byte SETUP_PERMISSION_REQUEST_CODE = 1; // MainActivity.PERMISSION_WRITE_EXTERNAL_STORAGE_REQUEST_CODE
    public static final int TOUCH_PROFILE_ID = 100;
    public static final int TOUCH_PROFILE_VERSION = 4;
    public static final float DEFAULT_OVERLAY_OPACITY = 0.45f;
    private static boolean busy = false;

    public static boolean handleIntent(final MainActivity activity) {
        if (busy) return true;
        if (!hasPermissions(activity)) {
            ActivityCompat.requestPermissions(activity,
                new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE},
                SETUP_PERMISSION_REQUEST_CODE);
            return true;
        }
        if (isReady(activity)) {
            ensureMobileControls(activity, new File(prefs(activity).getString(PREF_SHORTCUT_PATH, "")));
            launchGame(activity);
            return true;
        }
        busy = true;
        runSetup(activity);
        return true;
    }

    private static boolean hasPermissions(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            && ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private static SharedPreferences prefs(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context);
    }

    private static boolean isReady(Context context) {
        SharedPreferences p = prefs(context);
        if (!p.getBoolean(PREF_READY, false)) return false;
        RootFS rootFS = RootFS.find(context);
        if (!rootFS.isValid() || rootFS.getVersion() < RootFSInstaller.LATEST_VERSION) return false;
        int containerId = p.getInt(PREF_CONTAINER_ID, 0);
        String shortcutPath = p.getString(PREF_SHORTCUT_PATH, "");
        if (containerId <= 0 || shortcutPath == null || !new File(shortcutPath).isFile()) return false;
        return new File(rootFS.getRootDir(), "/home/" + RootFS.USER + "-" + containerId + "/.wine/drive_c/" + GAME_DIR + "/.shanwen_extracted").isFile();
    }

    private static final class SetupProgress implements ProgressUI {
        final MainActivity activity;
        final Dialog dialog;
        final TextView status;
        final ProgressBar bar;

        SetupProgress(final MainActivity activity) {
            this.activity = activity;
            AppUtils.keepScreenOn(activity);
            LinearLayout root = new LinearLayout(activity);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setGravity(Gravity.CENTER);
            root.setBackgroundColor(Color.rgb(16, 16, 22));
            int pad = (int) (activity.getResources().getDisplayMetrics().density * 32);
            root.setPadding(pad, pad, pad, pad);

            TextView title = new TextView(activity);
            title.setText("山闻 · 正在准备运行环境");
            title.setTextColor(Color.WHITE);
            title.setTextSize(20);
            title.setGravity(Gravity.CENTER);
            root.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            status = new TextView(activity);
            status.setText("正在解压系统文件…");
            status.setTextColor(Color.rgb(180, 190, 205));
            status.setTextSize(14);
            status.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams stParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            stParams.topMargin = pad / 2;
            root.addView(status, stParams);

            bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            LinearLayout.LayoutParams bParams = new LinearLayout.LayoutParams(
                (int) (activity.getResources().getDisplayMetrics().density * 300), ViewGroup.LayoutParams.WRAP_CONTENT);
            bParams.topMargin = pad;
            root.addView(bar, bParams);

            dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
            dialog.setCancelable(false);
            dialog.setCanceledOnTouchOutside(false);
            dialog.setContentView(root);
            dialog.show();
        }

        @Override
        public void update(final String text, final int percent) {
            activity.runOnUiThread(() -> {
                try {
                    status.setText(text);
                    bar.setProgress(percent);
                } catch (Exception ignored) {}
            });
        }

        void close() {
            activity.runOnUiThread(() -> {
                try { dialog.dismiss(); } catch (Exception ignored) {}
            });
        }
    }

    private interface ProgressUI {
        void update(String text, int percent);
    }

    private static void runSetup(final MainActivity activity) {
        final SetupProgress ui = new SetupProgress(activity);
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                setupInternal(activity, ui);
            } catch (Exception e) {
                android.util.Log.e("ShanwenSetup", "setup failed", e);
                activity.runOnUiThread(() -> AppUtils.showToast(activity, "安装失败：" + e.getMessage()));
            } finally {
                busy = false;
                ui.close();
            }
        });
    }

    private static void setupInternal(MainActivity activity, ProgressUI ui) throws Exception {
        RootFS rootFS = RootFS.find(activity);
        File rootDir = rootFS.getRootDir();

        // Step 1: Wine rootfs
        if (!rootFS.isValid() || rootFS.getVersion() < RootFSInstaller.LATEST_VERSION) {
            ui.update("正在安装 Wine 运行环境（1/3）…", 0);
            FileUtils.delete(rootDir);
            rootDir.mkdirs();
            final long contentLength = TarCompressorUtils.getContentLength(TarCompressorUtils.Type.ZSTD, activity, ROOTFS_ASSET, rootDir);
            final long[] done = {0};
            final int[] lastPct = {-1};
            boolean ok = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity, ROOTFS_ASSET, rootDir, (file, size) -> {
                if (size > 0) {
                    long total = done[0] + size;
                    done[0] = total;
                    if (contentLength > 0) {
                        int pct = (int) ((total * 100) / contentLength);
                        if (pct != lastPct[0] && pct >= 0 && pct <= 100) {
                            lastPct[0] = pct;
                            ui.update("正在安装 Wine 运行环境（1/3） " + pct + "%", pct / 3);
                        }
                    }
                }
                return file;
            });
            if (!ok) throw new Exception("无法解压 rootfs.tzst");
            rootFS.createRFSVersionFile(RootFSInstaller.LATEST_VERSION);
            SettingsFragment.resetPreferenceVersions(activity);
        }

        // Step 2: create container
        ui.update("正在创建容器（2/3）…", 34);
        ContainerManager manager = new ContainerManager(activity);
        Container container;
        if (manager.getContainers().isEmpty()) {
            JSONObject data = new JSONObject();
            data.put("name", SHORTCUT_NAME);
            data.put("screenSize", "1280x720");
            data.put("graphicsDriver", GraphicsDrivers.TURNIP + "," + GraphicsDrivers.GLADIO);
            data.put("dxwrapper", "dxvk");
            data.put("box64Preset", Box64Preset.STABILITY);
            data.put("startupSelection", Container.STARTUP_SELECTION_ESSENTIAL);
            // FD_DEV_FEATURES workaround fixes full-screen black flicker with Turnip on Adreno 7xx
            data.put("envVars", Container.DEFAULT_ENV_VARS + " FD_DEV_FEATURES=enable_tp_ubwc_flag_hint=1");
            String bigCores = detectBigCores();
            if (bigCores != null) {
                data.put("cpuList", bigCores);
                data.put("cpuListWoW64", bigCores);
            }
            container = manager.createContainer(data);
            if (container == null) throw new Exception("无法创建容器");
        } else {
            container = manager.getContainers().get(0);
        }
        manager.activateContainer(container);

        // Step 3: extract bundled game
        File gameDir = new File(container.getRootDir(), ".wine/drive_c/" + GAME_DIR);
        File marker = new File(gameDir, ".shanwen_extracted");
        if (!marker.isFile()) {
            ui.update("正在解压山闻游戏数据（3/3） 0%…", 35);
            if (gameDir.isDirectory()) FileUtils.delete(gameDir);
            gameDir.mkdirs();
            AssetFileDescriptor afd = activity.getAssets().openFd(GAME_ASSET);
            try (InputStream raw = afd.createInputStream(); ZipInputStream zin = new ZipInputStream(raw)) {
                byte[] buffer = new byte[1024 * 1024];
                long totalWritten = 0;
                int lastPct = 0;
                ZipEntry entry;
                while ((entry = zin.getNextEntry()) != null) {
                    String name = entry.getName();
                    if (name.contains("..") || name.startsWith("/")) continue;
                    File target = new File(gameDir, name);
                    if (entry.isDirectory()) {
                        target.mkdirs();
                    } else {
                        File parent = target.getParentFile();
                        if (parent != null && !parent.isDirectory()) parent.mkdirs();
                        try (FileOutputStream fout = new FileOutputStream(target)) {
                            int n;
                            while ((n = zin.read(buffer)) != -1) {
                                fout.write(buffer, 0, n);
                                totalWritten += n;
                                int pct = (int) ((totalWritten * 100) / GAME_UNCOMPRESSED_BYTES);
                                if (pct > lastPct + 1) {
                                    lastPct = pct;
                                    ui.update("正在解压山闻游戏数据（3/3） " + Math.min(pct, 100) + "%", 35 + Math.min(pct, 100) * 64 / 100);
                                }
                            }
                        }
                        FileUtils.chmod(target, 0771);
                    }
                    zin.closeEntry();
                }
            } finally {
                afd.close();
            }
            if (!new File(gameDir, EXE_NAME).isFile()) throw new Exception("游戏文件不完整");
            FileUtils.writeString(marker, "ok");
        }

        // Step 4: shortcut + icon
        ui.update("正在创建快捷方式…", 99);
        File desktopDir = new File(container.getUserDir(), "Desktop");
        desktopDir.mkdirs();
        String dosPath = "C:\\" + GAME_DIR + "\\" + EXE_NAME;
        String content = ShortcutCreator.buildDesktopEntry(SHORTCUT_NAME, dosPath, null, EXE_NAME.toLowerCase(), "-force-gfx-direct");
        content += "box64Preset=" + Box64Preset.STABILITY + "\n"
            + "graphicsDriver=" + GraphicsDrivers.TURNIP + "," + GraphicsDrivers.GLADIO + "\n"
            + "dxwrapper=dxvk\n"
            + "screenSize=1280x720\n"
            + "forceFullscreen=1\n";
        File shortcutFile = new File(desktopDir, SHORTCUT_NAME + ".desktop");
        FileUtils.writeString(shortcutFile, content);

        // Copy game icon into Winlator icon dir (optional)
        try (InputStream iconIn = activity.getAssets().open("game_icon.png")) {
            File iconsDir = container.getIconsDir(128);
            iconsDir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(new File(iconsDir, "shanwen.png"))) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = iconIn.read(buf)) != -1) out.write(buf, 0, n);
            }
            content = content.replace("[Desktop Entry]\n", "[Desktop Entry]\nIcon=shanwen\n");
            FileUtils.writeString(shortcutFile, content);
        } catch (Exception ignored) {}

        prefs(activity).edit()
            .putBoolean(PREF_READY, true)
            .putInt(PREF_CONTAINER_ID, container.id)
            .putString(PREF_SHORTCUT_PATH, shortcutFile.getPath())
            .apply();
        ensureMobileControls(activity, shortcutFile);

        ui.update("启动山闻…", 100);
        launchGame(activity, container.id, shortcutFile.getPath());
    }

    /**
     * Mobile-friendly controls:
     *  - absolute touch: tap = move cursor to finger + left click, drag = cursor follows finger
     *  - floating semi-transparent key-mapping buttons (Winlator InputControls profile "山闻按键")
     *  - shortcut launched with that profile pre-selected
     */
    private static void ensureMobileControls(MainActivity activity, File shortcutFile) {
        SharedPreferences p = prefs(activity);
        SharedPreferences.Editor editor = p.edit();
        editor.putBoolean("move_cursor_to_touchpoint", true);
        editor.putFloat("overlay_opacity", p.getFloat("overlay_opacity", DEFAULT_OVERLAY_OPACITY));
        // finger down = hold left mouse button (drag while held); only defaulted once, the mapping page can toggle it
        if (!p.contains("touch_left_button_hold")) editor.putBoolean("touch_left_button_hold", true);
        editor.apply();

        try {
            File profilesDir = InputControlsManager.getProfilesDir(activity);
            File profileFile = new File(profilesDir, "controls-" + TOUCH_PROFILE_ID + ".icp");
            if (!profileFile.isFile() || p.getInt("shanwen_touch_profile_version", 0) != TOUCH_PROFILE_VERSION) {
                FileUtils.writeString(profileFile, buildTouchProfile());
                p.edit().putInt("shanwen_touch_profile_version", TOUCH_PROFILE_VERSION).apply();
            }
        } catch (Exception e) {
            android.util.Log.e("ShanwenSetup", "failed to write touch profile", e);
        }

        try {
            if (shortcutFile != null && shortcutFile.isFile()) {
                String content = FileUtils.readString(shortcutFile);
                if (content.contains("controlsProfile=")) {
                    content = content.replaceAll("controlsProfile=[0-9]+", "controlsProfile=" + TOUCH_PROFILE_ID);
                }
                else {
                    if (!content.contains("[Extra Data]")) content += "\n[Extra Data]\n";
                    content += "controlsProfile=" + TOUCH_PROFILE_ID + "\n";
                }
                FileUtils.writeString(shortcutFile, content);
            }
        } catch (Exception e) {
            android.util.Log.e("ShanwenSetup", "failed to patch shortcut", e);
        }
    }

    private static JSONObject touchButton(String text, String binding, double x, double y, double scale, boolean toggle) throws Exception {
        JSONObject o = new JSONObject();
        o.put("type", "BUTTON");
        o.put("shape", "CIRCLE");
        o.put("bindings", new JSONArray().put(binding).put("NONE").put("NONE").put("NONE"));
        o.put("scale", scale);
        o.put("x", x);
        o.put("y", y);
        o.put("toggleSwitch", toggle);
        o.put("text", text);
        o.put("iconId", 0);
        return o;
    }

    private static JSONObject touchButton(String text, String binding, double x, double y, boolean toggle) throws Exception {
        return touchButton(text, binding, x, y, 0.9, toggle);
    }

    /**
     * Default Switch-style gamepad layout:
     *  - Left: D-Pad (Up/Right/Down/Left arrows)
     *  - Right: ABXY diamond: X=mouse left click, Y=Q, A=E, B=Shift (hold to run)
     *  - Center-top: Start=Enter, Option=Esc
     * All bindings can be changed and new keys added in ShanwenKeysActivity.
     */
    public static String buildTouchProfile() throws Exception {
        JSONArray elements = new JSONArray();

        // LEFT: D-Pad, bindings order is UP, RIGHT, DOWN, LEFT
        JSONObject dPad = new JSONObject();
        dPad.put("type", "D_PAD");
        dPad.put("shape", "CIRCLE");
        dPad.put("bindings", new JSONArray().put("KEY_UP").put("KEY_RIGHT").put("KEY_DOWN").put("KEY_LEFT"));
        dPad.put("scale", 1.0);
        dPad.put("x", 0.133);
        dPad.put("y", 0.721);
        dPad.put("toggleSwitch", false);
        dPad.put("text", "");
        dPad.put("iconId", 0);
        elements.put(dPad);

        // RIGHT: ABXY diamond in Nintendo Switch positions (X top, Y left, A right, B bottom)
        elements.put(touchButton("X", "MOUSE_LEFT_BUTTON", 0.871, 0.602, 1.1, false));
        elements.put(touchButton("Y", "KEY_Q", 0.8125, 0.739, 1.1, false));
        elements.put(touchButton("A", "KEY_E", 0.930, 0.739, 1.1, false));
        elements.put(touchButton("B", "KEY_SHIFT_L", 0.871, 0.876, 1.1, false));

        // CENTER-TOP: Start / Option
        elements.put(touchButton("Start", "KEY_ENTER", 0.42, 0.105, 0.8, false));
        elements.put(touchButton("Option", "KEY_ESC", 0.58, 0.105, 0.8, false));

        JSONObject profile = new JSONObject();
        profile.put("id", TOUCH_PROFILE_ID);
        profile.put("name", "山闻按键");
        profile.put("cursorSpeed", 1.0f);
        profile.put("elements", elements);
        return profile.toString();
    }

    private static void launchGame(MainActivity activity) {
        SharedPreferences p = prefs(activity);
        launchGame(activity, p.getInt(PREF_CONTAINER_ID, 0), p.getString(PREF_SHORTCUT_PATH, ""));
    }

    private static void launchGame(MainActivity activity, int containerId, String shortcutPath) {
        Intent intent = new Intent(activity, XServerDisplayActivity.class);
        intent.putExtra("container_id", containerId);
        intent.putExtra("shortcut_path", shortcutPath);
        activity.startActivity(intent);
        activity.finish();
    }

    private static String detectBigCores() {
        try {
            File cpuDir = new File("/sys/devices/system/cpu");
            File[] files = cpuDir.listFiles((d, name) -> name.matches("cpu[0-9]+"));
            if (files == null || files.length == 0) return null;
            List<int[]> freqs = new ArrayList<>();
            int maxFreq = 0;
            for (File f : files) {
                int core = Integer.parseInt(f.getName().substring(3));
                File maxFile = new File(f, "cpufreq/cpuinfo_max_freq");
                if (!maxFile.isFile()) continue;
                String s = FileUtils.readLines(maxFile).get(0).trim();
                int khz = Integer.parseInt(s);
                freqs.add(new int[]{core, khz});
                if (khz > maxFreq) maxFreq = khz;
            }
            if (maxFreq == 0) return null;
            StringBuilder sb = new StringBuilder();
            for (int[] item : freqs) {
                if (item[1] >= maxFreq * 0.85) {
                    if (sb.length() > 0) sb.append(",");
                    sb.append(item[0]);
                }
            }
            return sb.length() > 0 ? sb.toString() : null;
        } catch (Exception e) {
            return null;
        }
    }
}
