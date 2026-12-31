# Case study · 山闻 (Shanwen) → single Android APK

Real port done end-to-end on 2026-12-31 in one working session. Target: **Sony Xperia 1 V (XQ-DQ72)**, Snapdragon 8 Gen 2, Adreno 740, Android 15 (build 67.2.A.3.178), 12 GB RAM, 2560×1096 panel, `/data` 454 GB with 213 GB free at the end.

## Input

- `D:\Game\Shanwen` — Chinese narrative game (visual-novel/adventure, mouse-first; movement keys + Shift run + Q/E switch used by player).
- Unity **6000.2.14f1**, IL2CPP x64: `Shanwen.exe` 667 KB, `UnityPlayer.dll` 34 MB, `GameAssembly.dll` 50.3 MB, `Shanwen_Data/il2cpp_data/Metadata/global-metadata.dat` 11.4 MB, `D3D12Core.dll`, `baselib.dll`, offline Steam emu (`steam_api64.dll(.bak)`, `steam_settings/`), 148 files, **4.69 GiB**; repack `.url` files with Chinese names.

## Payload

- `payload/game.zip`: **1,540,636,532 bytes (1.43 GiB / 1469.3 MiB)**, 148 entries, ZIP_DEFLATED level 6, `allowZip64=False`; flags `{0, 2048}`, methods `{8}`, zero data-descriptor entries; uncompressed total **5,031,519,929 bytes** (constant used for progress).
- Built in ~3 min (large `.resS` files first).

## Toolchain & source

- Gradle 8.14.5 (Huawei mirror, 131.7 MiB in 26 s), cmdline-tools 17093898 (141.5 MB in 2.6 s), `platform-tools 37.0.3`, `build-tools/35.0.0`, `platforms/android-35`, `cmake/3.22.1` (15.4 MB), NDK r24 zip 663 MB (13 s from dl.google.com) → `sdk/ndk/24.0.8215888`.
- Winlator app source tarball 147.2 MB via proxy `127.0.0.1:7897` in 950 s (≈150–200 KB/s; direct GitHub was 20 KB/s, git clone stalled at 0). Aliyun/Tencent Maven mirrors resolved everything in 11–38 s.
- Build: first full `assembleDebug` 2 m 12 s (CMake + package); incremental 28–58 s. APK 1,698,992,137 bytes (1,620.3 MiB).

## Timeline (what happened, in order)

1. Recon + payload + toolchains (incl. long GitHub download) — background jobs with stall monitors.
2. Stock build **failed**: `Failed to find Build Tools revision 34.0.0` → `buildToolsVersion '35.0.0'`. C/C++ built OK (908 warnings in Vortek generated serializer, harmless). Java compile failed on Chinese literals → `tasks.withType(JavaCompile){ options.encoding='UTF-8' }` + missing `AppUtils` import in our class.
3. First custom APK (package `com.shanwen.wrapper`): installed 72 s, setup completed (rootfs v24, container "山闻", game extracted, shortcut written, prefs saved) and **hung forever on "Starting up..."** with no wine processes and no logcat errors.
   - On-device evidence: `run-as` showed `files/installed_components/box64` empty but `rootfs/usr/local/bin/box64` present, `.desktop` + `.container` OK, XServerDisplayActivity focused, 33 threads all sleeping, no executor thread; GL thread waiting on GLThreadManager.
   - `kill -3` + `adb bugreport` → `FS/data/anr/trace_00` confirmed no setup thread.
   - Root cause found by inspecting ELF `PT_INTERP` inside `assets/box64/box64-0.4.4.tzst` → `/data/data/com.winlator/files/rootfs/lib/ld-linux-aarch64.so.1`; our package put rootfs under `com.shanwen.wrapper`. `run-as … box64 --version` → `No such file or directory`. `ProcessHelper.exec()` has `catch (Exception e) {}` → silent pid=-1.
   - Fix: revert `applicationId` → `com.winlator`, FileProvider authority, `INTERNAL_STORAGE`; add `Log.e` in `ProcessHelper.exec`; rebuild/sign (`0FC546…` later builds) and install. Old `com.shanwen.wrapper` could not be uninstalled via adb (`DELETE_FAILED_INTERNAL_ERROR`) but disappeared from `pm list packages` anyway.
4. ADB connection saga (all documented in `06`): phone enumerated as `USB\VID_0FCE&PID_320D` (charge-only + debugging) bound to generic winusb → empty `adb devices`; switching phone to MTP → `PID_520D` composite with MI_01 Android ADB GUID; user tapped "Allow"; adb showed `online`. Then instability via ASMedia hub (`(no serial number) offline`, 1.6 GB install hung 679 s) → unplug/replug → `adb install -r` 57–72 s works reliably.
5. New APK launch → **wineserver, services.exe, 2× winedevice.exe, explorer.exe, Shanwen.exe (~700 MB RSS) running; screenshot showed the game's main menu** ("山闻 SHANWEN / New Game / Setting / Exit") in the centre of a 2560×1096 black frame (1280×720 content pillarboxed).
6. **Screen flicker**: 6-screenshot brightness sampling gave `64.2, 62.4, 63.1, 0, 62.2, 0` (alternating full black). Fix via container env `FD_DEV_FEATURES=enable_tp_ubwc_flag_hint=1` (Turnip UBWC on Adreno 740); after: `57.4, 55.8, 57.8, 58, 58.7, 56.7, 57.9` stable. Gameplay/screenshots showed normal intro scenes ("点击进行交互", blinking prompt is game UI, not a rendering bug).
7. **Touch feel**: default `move_cursor_to_touchpoint=false` meant `input tap` clicked at the stale cursor position (it had accidentally hovered "New Game", later taps on the bag did nothing). Setting it `true` made tap = move cursor to point + left click (verified: warning page → main menu, menu items clickable).
8. **Overlay evolution** driven by user feedback:
   - v1 (mine): plain columns — F5/F9/Q/E left, ESC/空格/回车/Ctrl/Tab right, 滚上/滚下/右/左 bottom; plus ☰ and ⌨ floating Android buttons (☰ opens Winlator drawer despite LOCK_MODE_LOCKED_CLOSED; ⌨ toggles IME).
   - v2 "左边方向，右边功能": D-pad left + Q/E above it; top-right row 回车/Tab/F9/F5; right edge ESC/Ctrl/滚上/滚下; bottom-right 左/空格/右. Verified with screenshot; 空格 button advanced to main menu.
   - v3 "Switch 风格": D-pad, ABXY diamond (X=F5, Y=F9, A=mouse-left, B=mouse-right), Q/E shoulders, F9/F5 top-right; A button verified (click advanced to main menu).
   - v4 (current, after user: "B = Shift 可以实现奔跑", "Y = Q，A = E", "要有个映射页面… 默认左边上下左右、右边 ABXY、中间 Start 和 Option，其他允许手动添加"): defaults **D-Pad arrows; X=mouse-left click; A=E; B=Shift; Y=Q; Start=Enter; Option=Esc**; no extra Q/E/F5/F9 elements.
9. **Mapping page** `ShanwenKeysActivity`: Chinese list (D-pad 4 slots + every BUTTON) with 改键/删除, ＋添加按键 (~90 bindings picker), 调整布局 → Winlator `ControlsEditorActivity` (drag/resize), 恢复默认, 完成 (hot reload). Entered via third floating button `键` (icon_input_controls, 114 dp). Verified on device: open page; change X to 鼠标右键 → JSON updated; change back; add 中键 → 8 elements with `text:"中键", x:0.3, y:0.94`; delete → 7 elements; open layout editor; back; 完成 → focus back to XServerDisplayActivity, overlay still works, tapping X advanced the warning screen.
10. Final APK: **`D:\workspace\aiwork\Shanwen.apk`, 1,620.3 MiB / 1,698,992,137 bytes, SHA-256 `0FC546C67B77A640C088AD55AF09E21D12BAC945AFCCE7C94852656F54277AFD`** (after last change; earlier 1,620.3 MiB builds differed by hash per iteration). Guide `安装说明.txt` updated with controls.

11. **Post-delivery fixes** (user feedback after playing): user added a `STICK` joystick (WASD) in the layout editor, moved buttons, and got stuck inside `ControlsEditorActivity` (fullscreen immersive, no exit control; `adb shell input keyevent 4` rescued it). Fixes: green `✓ 完成` pill added top-left of the editor's `FLContainer` (→ `finish()`), mapping page rebuilt with a **fixed footer** `[恢复默认][完成]` (ScrollView weight 1 above it) so `完成` never scrolls away, mapping rows support `STICK` (`摇杆 · 上/右/下/左`) in addition to `D_PAD`. Verified: user's edited profile (`STICK` + 6 BUTTONs) survived `adb install -r`; editor `✓ 完成` → mapping page → footer `完成` → game overlay shows the joystick.
12. Skill repo `jjzBruce/pc-game-android-porting-skills` was trimmed to contain only `.opencode/skills/pc-game-to-android-winlator/**` + MIT `LICENSE` (root README/.gitignore/.gitattributes removed).

13. **Tap-to-click fix** (user: "点击直接给鼠标左键的效果，当前点击后还需要按下 X"): upstream `InputControlsView` disabled the touchpad's left click on every ACTION_DOWN whenever the profile contained a `MOUSE_LEFT_BUTTON` element with only index 0 bound (`getLastBindingIndex() == 0`). Fixed with `ControlElement.isPressed()` and `&& element.isPressed()` in the condition. Verified on device without touching X: one plain `input tap` advanced the warning page to the main menu, another plain tap on 新游戏 loaded the first interactive scene; user's edited layout (STICK + X/Y/A/B + Start/Option at bottom + added `B`=KEY_B at top-right) preserved. Repo gained a root `README.md` describing the skill interface.

14. **Hold = left button held** (user: "手指按住屏幕就是左键按住的效果"): stock touchpad ignores holds/drags; added `TouchpadView.leftButtonHold` (press on finger-down at touch point, absolute move while held, release on up, release early when a 2nd finger lands so two-finger gestures stay clean), pref `touch_left_button_hold` defaulted true once in `ensureMobileControls`, refreshed in `onActivityResult`, plus a CheckBox on the mapping page ("按住屏幕 = 按住鼠标左键"). Verified via logcat `TouchpadView: left button DOWN/UP`: `input swipe x y x y 1500` held 1.52 s, 900 ms drag held 0.94 s, `input tap` 31 ms and still clicks (menu → new game worked). Debug logs added guarded by `leftButtonHold`.

## Facts worth remembering

- Container JSON ended up with `"cpuList":"7,5,3,6,4"`, `screenSize 1280x720`, `turnip,gladio`, `dxvk`, `STABILITY`; `extraData` after first launch: `appVersion 34`, `rfsVersion 24`, `dxwrapper "dxvk-2.4.1-vkd3d-2.14.1-wined3d"`, `desktopTheme "LIGHT,IMAGE,#0277bd,1280x720"`.
- Fresh setup timing on device: 12:16:51 app start → 12:17:38 XServerDisplayActivity (≈47 s: rootfs 4.3 GB total container+game, game extraction ~30 s). `du -sh files/rootfs` = 4.3 GB right after extraction.
- Game launch latency after restart: ~15–20 s to main menu.
- `adb install -r` over a healthy USB: 57–72 s; over flaky hub: never finishes.
- Screen menu positions (for test taps, 2560×1096 px): "New Game/继续" around (1840, 650–700); warning page advances on click anywhere (test via overlay X at (2230, 660)); main-menu items x≈1700–1920 px, y≈480–960 px, which is why ABXY at x≥1996 px doesn't cover them.
- Old package name attempt `com.shanwen.wrapper` is the canonical negative example for the package-id rule.
