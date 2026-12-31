---
name: pc-game-to-android-winlator
description: Port a Windows PC game into a single self-contained Android APK for sideloading on a Snapdragon/Adreno phone. Two routes — (1) Unity IL2CPP / DirectX games on a customized Winlator 11.x container (Wine + Box64 + Turnip + DXVK) with first-launch auto-provisioning, touch-as-mouse controls, in-app key-mapping page and adb debugging; (2) NW.js / RPG Maker MV HTML5 games (www/, rpg_core.js, *.rpgmvp) wrapped in a native Android WebView APK (no Wine, native speed). Use when asked to package/port a PC game to Android, or when debugging a wrapper APK that hangs on "Starting up...", flickers black, is stuck on a loading screen, is not detected by adb, or needs touch/gamepad key mapping.
---

# PC game → Android single APK (Winlator container or WebView wrapper)

## Pick the route first

| Game looks like | Route | Read |
|---|---|---|
| `GameAssembly.dll` + `*_Data/il2cpp_data`, `UnityPlayer.dll`, `D3D12Core.dll` (Unity IL2CPP / DirectX x64) | **Winlator container**: Wine + Box64 + Turnip + DXVK in one APK | this file + `references/01`–`06` |
| `Game.exe` + `nw.dll` + `node.dll` + `package.json` (`"main": "www/index.html"`) + `www/js/rpg_core.js` + `*.rpgmvp`/`*.rpgmvo` (NW.js / RPG Maker MV/MZ) | **Native WebView wrapper** (HTML5 runs directly in Android System WebView; no Wine) | `references/07-rpgmaker-mv-webview.md` + `templates/make_rpg_payload.py`, `templates/rpgmv-MainActivity.java`, `templates/rpgmv-app-build.gradle` |
| Godot `.pck`, Ren'Py, Electron, raw DirectX engine | Evaluate case by case; Winlator route usually | `references/01`, `02` |

Both routes share: single self-contained signed APK, `assets/game.zip` STORED + 4-byte aligned + first-launch extraction with progress, semi-transparent on-screen gamepad (D-pad left, ABXY right, Start/Option centre) + in-app Chinese key-mapping page (slots unbound until configured), floating ☰ menu / 键 mapping buttons, `adb install -r` verification loop.

## What this produces

A single self-contained, self-signed APK (personal sideload, no store):

- Winlator 11.3 app code + native libs + `rootfs.tzst` (Wine environment) + **the game itself** compressed into `assets/game.zip` and stored **uncompressed** in the APK.
- On first launch: a progress dialog extracts Wine rootfs, creates a tuned container, extracts the game into `drive_c/<GAME>`, writes a `.desktop` shortcut and a touch-control profile, then jumps straight into `XServerDisplayActivity`. Later launches go straight to the game.
- Touch = mouse: tap = move cursor + left click; **finger down = left button held** (`touch_left_button_hold`, so holding drags / press-and-hold works, release = up); two-finger tap = right click; two-finger slide = wheel. Plus a semi-transparent gamepad-style overlay (D-Pad/Stick left, ABXY right, Start/Option centre) and an in-app Chinese key-mapping page.

## Hard rules (learned the painful way)

1. **Never change `applicationId` from `com.winlator`.** Binaries in `assets/rootfs.tzst` / `box64-*.tzst` have the ELF interpreter hard-coded to `/data/data/com.winlator/files/rootfs/lib/ld-linux-aarch64.so.1`. Another package id ⇒ `box64` exec fails with ENOENT ⇒ `ProcessHelper.exec()` swallows it and the UI hangs forever at "Starting up..." (see `references/02-winlator-build.md`). Keep `com.winlator.FileProvider` authority and `/data/data/com.winlator/storage` too. Brand via app label/icon only.
2. **`assets/game.zip` must be STORED (no compression) and 4-byte aligned in the APK** (`androidResources { noCompress += ['game.zip','zip'] }`, then `zipalign -p -f 4` followed by `apksigner`). App reads it with `getAssets().openFd("game.zip")` → `createInputStream()` → `ZipInputStream`.
3. **APK < 4 GB** (ZIP32). Measure compressed game size before committing to one APK; if too big, split or refuse. Phone needs ≈ APK size + extracted game size + runtime, recommend ≥ 10 GB free.
4. **Patch `ProcessHelper.exec()`'s empty `catch (Exception e) {}`** to log (`Log.e("WinlatorExec", ...)`). Otherwise any exec failure is invisible.
5. **Verify on the real phone via adb**; record `screencap` evidence at every gate. Do not claim "working" without seeing the game's own window in a screenshot.
6. Keep the modified Winlator source tree in the workspace (GPLv3); never commit game binaries or APKs to the skills repo.

## Architecture at a glance

```
APK (com.winlator, label "GameName", signed v1+v2+v3)
├── classes.dex / lib/arm64-v8a/*.so   ← Winlator 11.3 + our 2-3 classes
├── assets/rootfs.tzst (62 MB)          ← Wine rootfs (extracted on first launch)
├── assets/box64/, graphics_driver/, dxwrapper/, container_pattern.tzst, ... (stock)
├── assets/game.zip (STORED, aligned)   ← user's game, ZIP_DEFLATED level 6
└── res/drawable/game_icon.png          ← game exe icon (upscaled)

Runtime data: /data/data/com.winlator/files/
├── rootfs/                              ← extracted rootfs + .wine (container xuser-1)
│   └── home/xuser-1/.wine/drive_c/<GAME>/...
├── profiles/controls-100.icp            ← touch overlay profile ("GameName按键")
└── shared_prefs/com.winlator_preferences.xml  ← our prefs (ready, ids, touch settings)

Flow: MainActivity.onCreate → ShanwenSetup.handleIntent()
  first run : permission → progress dialog → rootfs → container → unzip game → shortcut+profile → XServerDisplayActivity
  next runs : ensureMobileControls() → XServerDisplayActivity(container_id, shortcut_path)
```

## Workflow

Run the phases in order; each has a gate before moving on.

| Phase | Do | Read / use | Gate |
|---|---|---|---|
| 0 Recon | Identify engine/DirectX level/size, measure zip ratio, check single-APK feasibility | `references/01-game-recon-and-payload.md` | compressed size + APK estimate < 4 GB |
| 1 Payload | Build `payload/game.zip` (ZIP_DEFLATED 6, `allowZip64=False`, entries relative to game root, exe at root) | `templates/make_payload.py` | local headers flag/method verified; `game.exe` present |
| 2 Toolchain | JDK17, Gradle 8.14.5, Android SDK 35 + build-tools 35.0.0, NDK 24.0.8215888, CMake 3.22.1, Maven mirrors | `templates/init.gradle`, `templates/gradle.properties`, `references/02-winlator-build.md` | `gradle.bat --version` OK; warm-up dependency resolve succeeds |
| 3 Customize Winlator | `noCompress`, signingConfig, UTF-8 javac, `buildToolsVersion`, ProcessHelper log, MainActivity hooks, floating buttons, ShanwenSetup + ShanwenKeysActivity, manifest | `references/02`, `references/03`, `references/05`, `templates/patch_snippets.md`, `templates/ShanwenSetup.java`, `templates/ShanwenKeysActivity.java` | `:app:assembleDebug` BUILD SUCCESSFUL |
| 4 Sign & verify | `zipalign -p -f 4` → `apksigner sign` → `verify`, `zipalign -c -p 4`, `aapt2 dump badging`, check `game.zip` offset % 4 == 0 | `scripts/check_apk.py` | all exit 0, label/icon/package right |
| 5 Install & first run | `adb install -r`; launch; watch focus/procs/files/logcat | `references/03`, `references/06` | game window in screenshot |
| 6 Runtime tuning | Unity/Box64 flags, Turnip/DXVK, flicker fix | `references/04`, `references/case-study-shanwen.md` | no black flicker over 6-8 screenshot samples |
| 7 Touch & mapping | absolute touch, overlay profile, floating ☰/⌨/键 buttons, mapping page | `references/05` | profile JSON on device, hot reload verified |
| 8 Device debugging | USB driver/PID modes, wireless fallback, run-as, bugreport traces | `references/06` | `adb devices -l` shows `device` |

## Symptom → cause → fix quick table

| Symptom | Likely cause | Fix |
|---|---|---|
| `Starting up...` forever, no wine/box64 process | package id ≠ `com.winlator` (box64 interpreter path hard-coded) or another swallowed exception in `ProcessHelper.exec` | keep `com.winlator`; add `Log.e` to catch; inspect via `run-as`/bugreport trace |
| Screen alternates game ↔ full black on Adreno 740, Turnip 26.2.0 | Turnip UBWC flag-hint issue | add `FD_DEV_FEATURES=enable_tp_ubwc_flag_hint=1` to container `envVars` |
| `adb devices` empty while Device Manager shows Xperia/WinUSB with code 0 | phone in "Charge only + debugging" (PID `320D`) bound to generic winusb.inf, no Android ADB GUID | switch phone to File transfer/MTP (PID `520D`, MI_01 ADB interface with GUID `{f72fe0d4-…}`), tap "Allow USB debugging" |
| `adb devices` shows `(no serial number) offline`, 1.6 GB `adb install` hangs mid-stream | flaky USB hub/cable | replug directly to rear port, keep unlocked, allow debugging; fallback wireless `adb pair`+`connect` |
| Touch tap clicks somewhere else | `move_cursor_to_touchpoint` default false (tap = click at old cursor) | set pref `move_cursor_to_touchpoint=true` (our setup does) |
| Touch tap only hovers; clicking only works via the overlay mouse-left button | upstream `InputControlsView` bug: `getLastBindingIndex()==0` is always true for a single-binding `MOUSE_LEFT_BUTTON` element, so it disables touchpad left click on every finger-down | add `ControlElement.isPressed()` and require `&& element.isPressed()` (patch_snippets §7c) |
| Holding the finger does nothing / cannot drag with touch | stock touchpad only presses left button on a short tap (<200 ms, <10 px) | add `leftButtonHold` in `TouchpadView`: press on finger-down, release on finger-up, cancel on 2nd finger (patch_snippets §7d) |
| Overlay layout changes not applied | profile version gate (`shanwen_touch_profile_version`) | bump `TOUCH_PROFILE_VERSION`; shortcut `controlsProfile=100` |
| Mapping page edits not visible after return | InputControlsManager caches profiles | `loadProfiles(true)` + `showInputControls(profile)` in `onActivityResult` |
| `adb exec-out screencap > x.png` yields corrupt image (PowerShell) | PowerShell text redirection | `adb shell screencap -p /sdcard/x.png` + `adb pull` |
| RPG Maker MV WebView stuck on loading picture ("加载中…") | font CSS asks `SIMKAI.ttf`, file is `SIMKAI.TTF`; Android is case-sensitive → 404 → GameFont never loads | resolve static paths case-insensitively in the WebView HTTP handler (ref 07 §3) |
| RPG Maker MV in WebView exits/black immediately | `js/main.js` calls `require('./greenworks')` and `SceneManager.terminate()` on failure | rewrite `main.js` to `SceneManager.run(Scene_Boot)` (ref 07 §2) |
| Tapping the screen does nothing in RPG Maker MV | author plugin `KJ_Ignore.js` replaces `TouchInput.initialize` and comments out `_setupEventHandlers()` (PC keyboard-only) | payload patch re-enables `this._setupEventHandlers();` (ref 07 §2/§5) |
| Overlay key taps ignored by RPG Maker | MV polls input per frame; synthetic keydown+keyup within one frame (8 ms) never seen | enforce ≥ 80 ms hold before sending keyup (ref 07 §3) |
| Bound overlay key does nothing in an RPG Maker title | custom `MK_KeyConfig`/`MK_Sanfu_KeyConfig` replace `Input.keyMapper` (e.g. Enter 13 unmapped in 烟火; Z 90 unmapped in 三伏 WASD mapper) | dump live `Input.keyMapper`, bind Z/F/Space/arrows/WASD accordingly (ref 07 §4) |
| `adb shell input tap` doesn't register on WebView page | tap down/up ~2 ms apart, missed by per-frame `TouchInput.isTriggered()` | test with `adb shell input swipe x y x y 120` (120 ms press) |
| RPG Maker MV WebView runs but has **no sound** (no console error) | mobile UA → `Utils.isMobileDevice()` true → `AudioManager.audioFileExt()` asks `.m4a` (`.rpgmvm`), but Windows builds only ship `.ogg` (`.rpgmvo`) → 404 silently ignored by `WebAudio._load` | payload patch `AudioManager.audioFileExt = () => '.ogg'` before `</body>`; resume `WebAudio._context` if suspended (ref 07 §2.7) |
| GitHub/clone/downloads crawl | direct GitHub throttled | proxy (`curl -x`), mirrors for Gradle/Maven/Google, or ask user to download the tarball |

## References

- `references/01-game-recon-and-payload.md` — recon checklist, engine fingerprints, compression math, ZIP streaming constraints.
- `references/02-winlator-build.md` — toolchain & mirrors, exact build.gradle/manifest patches, signing/alignment, package-id trap.
- `references/03-auto-provisioning.md` — `ShanwenSetup` lifecycle (hooks, rootfs, container JSON, unzip, shortcut, migration on update).
- `references/04-graphics-runtime-tuning.md` — Unity under Box64, Turnip/DXVK/Gladio, flicker diagnosis via brightness sampling.
- `references/05-touch-controls-mapping.md` — InputControls profile schema/geometry, touchpad semantics, floating buttons, `ShanwenKeysActivity`, hot reload.
- `references/06-adb-debugging-windows.md` — Windows/Sony ADB troubleshooting, on-device introspection (run-as, logcat, bugreport traces), input injection.
- `references/07-rpgmaker-mv-webview.md` — second route: NW.js / RPG Maker MV → native WebView wrapper APK (recon, payload patches, WebView server, overlay keys, per-game keyMapper, splash flow, verification).
- `references/case-study-shanwen.md` — real numbers, timeline, commits of every fix (now incl. 烟火 / 三伏).
- `templates/` — drop-in files (Winlator: `ShanwenSetup.java`, `ShanwenKeysActivity.java`, `patch_snippets.md`, `make_payload.py`, `init.gradle`, `gradle.properties`; WebView: `make_rpg_payload.py`, `rpgmv-MainActivity.java`, `rpgmv-app-build.gradle`, `rpgmv-wrapper-gradle.properties`); `scripts/` — monitored downloader + APK checker.

## Maintaining this skill

- Bump `TOUCH_PROFILE_VERSION` in `templates/ShanwenSetup.java` whenever default overlay layout changes; document the new layout in `references/05`.
- Add new device-specific quirks to the symptom table and to `references/04`/`06`; add per-game numbers to a case-study file.
- Keep `SKILL.md` short; push detail into references.
