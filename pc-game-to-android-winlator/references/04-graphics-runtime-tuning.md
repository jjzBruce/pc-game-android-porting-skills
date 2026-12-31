# 04 · Graphics & runtime tuning (Unity IL2CPP under Winlator)

## 1. Baseline that worked (Snapdragon 8 Gen 2 / Adreno 740 / Android 15)

| Setting | Value | Where |
|---|---|---|
| Container screen | `1280x720` | `.container` `screenSize` (XServer framebuffer; renderer scales to the 21:9 panel with side bars) |
| Graphics driver | `turnip,gladio` (Turnip 26.2.0 + Gladio 1.2) | `graphicsDriver` |
| DX wrapper | `dxvk` (2.4.1, from assets; VKD3D also extracted for Windows) | `dxwrapper` |
| Box64 preset | `STABILITY` | `box64Preset` (container + shortcut extra) |
| Launch arg | `-force-gfx-direct` | shortcut `execArgs` (Winlator README tip for Unity) |
| Fullscreen windows | `forceFullscreen=1` | shortcut extra (renderer stretches game window) |
| CPU affinity | big cores only, e.g. `7,5,3,6,4` | `cpuList`, `cpuListWoW64` |
| Container env | stock `Container.DEFAULT_ENV_VARS` + `FD_DEV_FEATURES=enable_tp_ubwc_flag_hint=1` | `envVars` |
| Startup selection | ESSENTIAL (1) | `startupSelection` |
| Touch | `move_cursor_to_touchpoint=true` | shared prefs |

With this baseline a Unity 6 IL2CPP x64 title reached its main menu in ~15–20 s after process start and stayed stable (RSS ≈ 700 MB for `<Game>.exe`, plus `wineserver`, `services.exe`, 2× `winedevice.exe`, `explorer.exe`).

## 2. Process / readiness checks

```
adb shell ps -A -o PID,PPID,RSS,NAME | grep -iE 'wine|box64|explorer|Shanwen|services'
```
Healthy start sequence: `wineserver` → `services.exe` → `winedevice.exe` ×2 → `explorer.exe` → `<Game>.exe` (RSS grows to several hundred MB). No `box64` row is normal (it execs into the first wine process). When only `com.winlator` exists and the screen shows "Starting up...", the guest never spawned → look at `ProcessHelper.exec` / package id / box64 interpreter (`02`, `03`).

## 3. The black-flicker fix (Adreno 740 + Turnip)

Symptom: game window alternates with **complete black frames** on the phone (looks like the display "strobing"). Screenshots sampled every ~0.4 s showed brightness alternating content ↔ 0:

```
shot 1 avgBright=64.2 | 2 62.4 | 3 63.1 | 4 0 | 5 62.2 | 6 0
```

(Black frames are all-zero across the sampled grid including the side bars, while legitimate dark scenes like the warning/loading screens still have text or gradients — check min/max or look at the image, not only the mean.)

Cause: Turnip 26.2.0 on Adreno 7xx with UBWC flag-hint handling — known community fix (r/winlator "flickering on Winlator 11.1 … Snapdragon 8 Gen 2 / Adreno 740") is the freedreno env switch:

```
FD_DEV_FEATURES=enable_tp_ubwc_flag_hint=1
```

Apply it in the container `envVars` (append; `EnvVars.putAll` splits tokens on spaces and at the first `=`):
`ZINK_… TU_DEBUG=noconform FD_DEV_FEATURES=enable_tp_ubwc_flag_hint=1`

After applying: 7 samples stable at 55.8–58.7 (no zeros). The game's own blinking prompt ("点击进行交互" toggling) produces a small periodic ±10 brightness change — distinguish by viewing frames, not by mean alone.

Quick on-device experiment without rebuilding: force-stop → edit `files/rootfs/home/xuser-1/.container` JSON (push via `/data/local/tmp` + `run-as … cat > …`) → relaunch. Bake working values into `ShanwenSetup`.

## 4. Other tunables if a title misbehaves

Order of experiments (change one at a time, restart game; each cycle ≈ 20 s + force-stop):

1. **DXVK version** via shortcut `dxwrapperConfig=version=1.10.3` (or `2.3.1`); assets ship `dxvk-2.4.1.tzst` and `dxvk-1.10.3.tzst` — older DXVK is often safer for old/simple Unity scenes; newer needs more driver features.
2. **Graphics driver**: `vortek,gladio` (Winlator's own Vulkan layer) or `turnip` with different `TU_DEBUG` flags. Vortek also needs `graphicsDriverConfig` bottom settings; if Turnip black-screens on a title, Vortek is the standard fallback.
3. **DX wrapper** `wined3d` (slow but tolerant; good diagnostic for "is it DXVK?").
4. **Box64**: preset `CONSERVATIVE` (bigger correctness margin than STABILITY on some games) or `PERFORMANCE`; keep `-force-gfx-direct` unless it causes issues.
5. **Resolution**: `1280x720` is a good 16:9 default on a 21:9 2560×1096 panel; try `960x540` if the GPU thrashes or memory is tight (phone had 12 GB but multi-app load can leave <500 MB free — free RAM before launching).
6. **`TU_DEBUG`**: stock `noconform`; some Unity titles need it, none needed removing here.
7. Check logcat for crashes: `adb logcat -d -v time | grep -iE 'vulkan|turnip|dxvk|egl|FATAL|DEBUG'`; DXVK logs are silenced by `DXVK_LOG_LEVEL=none` in `DXVKConfigDialog.setEnvVars`, so don't expect DXVK stderr in the Winlator log view unless you override env yourself.

## 5. Performance notes observed

- Launch → main menu: ~15–20 s cold (box64 translation + DXVK pipeline compile); menu animations smooth.
- `screencap` itself takes ~0.5–0.8 s per shot; don't use it for fps measurement, use Winlator HUD (`hudMode` in `.container`, or frame rating settings) if needed.
- Memory: game RSS ~640–740 MB; container ~160 MB; free RAM on a loaded 12 GB phone can dip under 500 MB → force-stop other apps if the launcher gets killed in background.
- Battery/thermal: sustained box64 load is heavy; the game runs windowed 1280×720 inside a full-screen surface with pillarbox bars (expected on 21:9).
- Android 15 + targetSdk 28 keeps `WRITE_EXTERNAL_STORAGE`/`requestLegacyExternalStorage` working; `adb install -g` grants the storage permission so users skip the dialog on first launch.

## 6. When "it works on x86 Winlator but not here"

- IL2CPP + Wine often depends on `winhandler.exe`/`winpreexec` (Winlator injects `C:\windows\winhandler.exe /dir C:\<GAME> "<exe>" <args>` through `getWineStartCommand()`); if the shortcut path is wrong you get the desktop or `wfm.exe`, not the game.
- `-force-gfx-direct` is a Unity player flag; if the title still shows a black window, try adding `-screen-fullscreen 0 -screen-width 1280 -screen-height 720` to `execArgs`.
- For the "Bug report / 问题反馈" overlay seen in some Chinese indie builds (drawn by the game itself or an overlay DLL), nothing to do — it's part of the game UI.
