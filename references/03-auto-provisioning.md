# 03 · First-launch auto-provisioning (`ShanwenSetup`)

Reference implementation: `templates/ShanwenSetup.java` (class `com.winlator.ShanwenSetup`). It turns a stock Winlator into a one-icon game launcher: the user taps the icon, sees one progress dialog, and lands in the game. No Winlator menus, no manual container setup.

## 1. Lifecycle hooks

`MainActivity.onCreate` (stock flow normally opens ContainersFragment and calls `RootFSInstaller.installIfNeeded(this)`):

```java
        else {
            if (ShanwenSetup.handleIntent(this)) return;   // <-- added: take over launch
            boolean showShortcutsFirst = preferences.getBoolean("show_shortcuts_first", false);
            ...
```

`MainActivity.onRequestPermissionsResult` (storage permission request code 1):

```java
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                ShanwenSetup.handleIntent(this);          // <-- was RootFSInstaller.installIfNeeded(this)
            }
            else finish();
```

`handleIntent(activity)`:
1. re-entrancy guard (`busy`), permission check (READ/WRITE_EXTERNAL_STORAGE; on targetSdk 28 + `requestLegacyExternalStorage` this still works on Android 15), request with code 1 if missing;
2. if `isReady()` → `ensureMobileControls()` → `launchGame()` (XServerDisplayActivity with `container_id` + `shortcut_path`, then `activity.finish()`);
3. else `busy=true` → show `SetupProgress` dialog → single-thread executor → `setupInternal()` → close dialog on UI thread; on exception log + toast (must be on UI thread).

`isReady()` = prefs `shanwen_ready` && `RootFS.isValid()` && `rootFS.getVersion() >= RootFSInstaller.LATEST_VERSION` && container id>0 && shortcut file exists && `<rootfs>/home/xuser-<id>/.wine/drive_c/<GAME>/.shanwen_extracted` exists (marker = resumable extraction).

## 2. Steps in `setupInternal()`

### 2.1 Wine rootfs (UI: 1/3)
```java
RootFS rootFS = RootFS.find(activity);                 // files/rootfs
FileUtils.delete(rootDir); rootDir.mkdirs();
long len = TarCompressorUtils.getContentLength(ZSTD, activity, "rootfs.tzst", rootDir);   // 2 passes like stock RootFSInstaller
TarCompressorUtils.extract(ZSTD, activity, "rootfs.tzst", rootDir, (file, size) -> { progress...; return file; });
rootFS.createRFSVersionFile(RootFSInstaller.LATEST_VERSION);   // 24
SettingsFragment.resetPreferenceVersions(activity);             // box64/graphics pref defaults
```
Reuse the stock `RootFSInstaller.FILENAME`/`LATEST_VERSION` constants so future Winlator updates stay compatible.

### 2.2 Container (UI: 2/3)
```java
ContainerManager manager = new ContainerManager(activity);
JSONObject data = new JSONObject();
data.put("name", SHORTCUT_NAME);
data.put("screenSize", "1280x720");
data.put("graphicsDriver", GraphicsDrivers.TURNIP + "," + GraphicsDrivers.GLADIO);   // "turnip,gladio"
data.put("dxwrapper", "dxvk");
data.put("box64Preset", Box64Preset.STABILITY);        // Unity tip from Winlator README
data.put("startupSelection", Container.STARTUP_SELECTION_ESSENTIAL);
data.put("envVars", Container.DEFAULT_ENV_VARS + " FD_DEV_FEATURES=enable_tp_ubwc_flag_hint=1");
String bigCores = detectBigCores();                    // /sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq >= 85% of max
if (bigCores != null) { data.put("cpuList", bigCores); data.put("cpuListWoW64", bigCores); }
container = manager.createContainer(data);             // make ContainerManager.createContainer(JSONObject) public
manager.activateContainer(container);                  // recreates home/xuser -> xuser-1 symlink
```
- `createContainer` is `private` upstream → change to `public`. It writes `.container` (JSON) and extracts `container_pattern.tzst` + `common_dlls.json` for us.
- On a Snapdragon 8 Gen 2 the frequency heuristic produced `7,5,3,6,4` (X3 prime + 4 gold); fine. If `cpuinfo_max_freq` is missing, leave unset.
- Any env var with `=` in the value is fine: `EnvVars.putAll` splits `name=value` at the first `=`.

### 2.3 Extract bundled game (UI: 3/3)
```java
File gameDir = new File(container.getRootDir(), ".wine/drive_c/" + GAME_DIR);
if (!new File(gameDir, ".shanwen_extracted").isFile()) {
    if (gameDir.isDirectory()) FileUtils.delete(gameDir);
    gameDir.mkdirs();
    AssetFileDescriptor afd = activity.getAssets().openFd("game.zip");        // STORED + aligned required
    try (InputStream raw = afd.createInputStream(); ZipInputStream zin = new ZipInputStream(raw)) {
        byte[] buf = new byte[1024 * 1024];
        long written = 0; int lastPct = 0; ZipEntry e;
        while ((e = zin.getNextEntry()) != null) {
            String name = e.getName();
            if (name.contains("..") || name.startsWith("/")) continue;
            File target = new File(gameDir, name);
            if (e.isDirectory()) target.mkdirs();
            else {
                target.getParentFile().mkdirs();
                try (FileOutputStream out = new FileOutputStream(target)) {
                    int n; while ((n = zin.read(buf)) != -1) { out.write(buf, 0, n); written += n;
                        int pct = (int)(written * 100 / GAME_UNCOMPRESSED_BYTES); ... ui.update(...); }
                }
                FileUtils.chmod(target, 0771);
            }
            zin.closeEntry();
        }
    } finally { afd.close(); }
    if (!new File(gameDir, EXE_NAME).isFile()) throw new Exception("游戏文件不完整");
    FileUtils.writeString(new File(gameDir, ".shanwen_extracted"), "ok");
}
```
- Progress uses the constant uncompressed byte total (e.g. `5031519929L`) to avoid re-scanning; UI text every ~1 %.
- 4.7 GB extraction took ≈ 47 s on Xperia 1 V (UFS); dialog shows "正在解压山闻游戏数据（3/3）xx%".
- Marker file lets a killed app resume (it re-does only this step if missing; earlier steps are skipped by `isReady` checks).

### 2.4 Shortcut (Winlator config)
```java
String content = ShortcutCreator.buildDesktopEntry(SHORTCUT_NAME, "C:\\" + GAME_DIR + "\\" + EXE_NAME,
        null, EXE_NAME.toLowerCase(), "-force-gfx-direct");
content += "box64Preset=STABILITY\n"
         + "graphicsDriver=turnip,gladio\n"
         + "dxwrapper=dxvk\n"
         + "screenSize=1280x720\n"
         + "forceFullscreen=1\n";
File shortcutFile = new File(container.getUserDir(), "Desktop/" + SHORTCUT_NAME + ".desktop");
FileUtils.writeString(shortcutFile, content);
```
- `ShortcutCreator.buildDesktopEntry(name, dosPath, iconName, wmClass, execArgs)` produces `Exec=env WINEPREFIX="/home/xuser/.wine" wine C:\\\\<GAME>\\\\<exe>.exe`; `Shortcut` parses it back to `path = C:\<GAME>\<exe>.exe`. `-force-gfx-direct` goes into `execArgs`.
- Extra Data keys understood by `XServerDisplayActivity`/`Shortcut`: `execArgs`, `box64Preset`, `graphicsDriver`, `dxwrapper`, `dxwrapperConfig`, `screenSize`, `forceFullscreen` (=1), `envVars`, `controlsProfile` (id), `simTouchScreen`, `wincomponents`, `audioDriver`, `dinputMapperType`.
- `buildDesktopEntry`'s `Exec` line only accepts the **exe** path; arguments go in `execArgs`.
- Optional shortcut icon: copy `assets/game_icon.png` to `.local/share/icons/hicolor/128x128/apps/shanwen.png` and add `Icon=shanwen` to `[Desktop Entry]` (image can be 32 px; `Shortcut` decodes whatever PNG is there).

### 2.5 Prefs & launch
```
shanwen_ready=true, shanwen_container_id=<id>, shanwen_shortcut_path=<desktop path>
move_cursor_to_touchpoint=true, overlay_opacity=0.45
```
Then `ensureMobileControls(activity, shortcutFile)` (writes profile + patches shortcut `controlsProfile=100`, see `05-touch-controls-mapping.md`) and `launchGame(activity, id, path)`.

## 3. `ensureMobileControls()` — migrations on every launch

Called both from `setupInternal()` and from the `isReady()` fast path. It is idempotent and version-gated:

- prefs: `move_cursor_to_touchpoint=true`, `overlay_opacity` default 0.45.
- if `files/profiles/controls-100.icp` missing **or** pref `shanwen_touch_profile_version != TOUCH_PROFILE_VERSION` → write `buildTouchProfile()` and store version. **Bump `TOUCH_PROFILE_VERSION` whenever the default layout changes** so existing installs get the new layout on next update, while later user edits in the mapping page persist (version already equal).
- shortcut: replace `controlsProfile=<n>` via regex with `controlsProfile=100`, or append under `[Extra Data]`.

This is what lets `adb install -r` (data kept) upgrade layouts without re-extracting 4.7 GB.

## 4. Debugging checklist for the provisioning phase

On device (debuggable build):
```
adb shell run-as com.winlator sh -c 'ls files files/rootfs; cat files/rootfs/.winlator/.rfs_version'
adb shell run-as com.winlator cat shared_prefs/com.winlator_preferences.xml
adb shell run-as com.winlator cat files/rootfs/home/xuser-1/.container
adb shell run-as com.winlator sh -c 'cat files/rootfs/home/xuser-1/.wine/drive_c/users/xuser/Desktop/*.desktop'
adb shell run-as com.winlator sh -c 'ls files/profiles; cat files/profiles/controls-100.icp'
adb shell dumpsys window | grep mCurrentFocus        # MainActivity (setup dialog) vs XServerDisplayActivity (game)
adb shell ps -A -o PID,PPID,RSS,NAME | grep -iE 'wine|box64|explorer|Shanwen'
```
Terminal state markers of "setup OK but stuck": rootfs extracted, `.container` has `extraData.appVersion/rfsVersion/...`, `.shanwen_extracted` exists, XServerDisplayActivity focused with "Starting up..." and no wine processes ⇒ see `references/04` / `references/02` (exec/box64 failure, usually swallowed exception). Enable `Log.e` in `ProcessHelper.exec` before debugging; also `run-as com.winlator kill -3 <pid>` + `adb bugreport` gives Java thread stacks (`references/06`).

If the first-run path needs retesting, `pm clear com.winlator` (or uninstall) then relaunch; otherwise `adb install -r` keeps data and only runs `ensureMobileControls`.
