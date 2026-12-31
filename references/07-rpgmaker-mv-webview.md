# 07 · Second route: NW.js / RPG Maker MV games → native Android WebView APK

Some "PC games" are actually HTML5: **RPG Maker MV/MZ games packaged with NW.js** (`Game.exe`, `nw.dll`, `node.dll`, `package.json` with `"main": "www/index.html"`, `www/` with `rpg_*.js`, `*.rpgmvp` images, `*.rpgmvo` audio, `greenworks.js`, `steam_appid.txt`). Running Chromium x64 under Wine + Box64 is slow and fragile; wrapping `www/` in an Android **WebView** is native-speed, instant-start and much smaller.

Real cases: 《烟火》 (`Firework/www`, 876 MiB, 1766 files → APK 797 MB) and 《三伏》 (`www`, 990 MiB, 2724 files → APK 900 MB). Both RPG Maker MV 1.6.1, 1366×768 / 816×624 canvas, encrypted assets (`System.json` → `encryptionKey` is the MD5 of empty string `d41d8cd9…` = default key; the JS `Decrypter` decrypts `.rpgmvp/.rpgmvo` at runtime, so ship files unchanged).

## 1. Recon (minutes)

| Look for | Meaning |
|---|---|
| `Game.exe` + `nw.dll` + `node.dll` + `resources.pak` + `package.json` (`"main": "www/index.html"`, `chromium-args`) | NW.js app |
| `www/js/rpg_core.js` (`RPGMAKER_VERSION = 1.6.1`), `rpg_managers.js`, `rpg_scenes.js`, `js/libs/pixi.js 4.x` | RPG Maker MV |
| `www/data/System.json` → `gameTitle`, `hasEncryptedImages/Audio`, `encryptionKey` | encryption / title |
| `www/img/**/*.rpgmvp`, `www/audio/**/*.rpgmvo` | encrypted assets (decrypted by JS, keep as-is) |
| `www/greenworks.js`, `steam_appid.txt`, plugin `MK_SimpleGreenworks.js` | Steam achievements via greenworks (optional, must degrade gracefully) |
| `www/save/*` | saves left by the repacker → **exclude from payload** |
| `www/js/plugins.js` (JSON array of `{name,status,parameters}`) | plugin list & parameters; look for key-config / splash / screen-size plugins |
| `www/icon/icon.png` | launcher icon source (usually 128×128) |

Check compressibility quickly with `zlib.compress(sample, 6)`: `.rpgmvp/.rpgmvo` ≈ 0.93 ratio → payload zip ≈ 0.93 × `www` size; APK ≈ zip + 2 MB (wrapper is tiny).

## 2. Things that break in a browser/WebView and their fixes (payload patches)

Apply inside the payload builder (`templates/make_rpg_payload.py`), never to the user's original folder:

1. **`js/main.js` requires greenworks and terminates on failure** (Firework):
   ```js
   window.onload = function() { try { var greenworks = require('./greenworks'); if (greenworks.init()) { … SceneManager.run(Scene_Boot); } } catch (error) { SceneManager.terminate(); } };
   ```
   In WebView `require` is undefined → `SceneManager.terminate()` → never starts. Rewrite `main.js` to:
   ```js
   PluginManager.setup($plugins);
   window.onload = function() { SceneManager.run(Scene_Boot); };
   ```
   (SANFU's `main.js` already is just `SceneManager.run(Scene_Boot);`.) Plugins calling `require('./greenworks')` inside `try/catch` (MK_SimpleGreenworks, MKP_LogWriter) print "Greenworks failed to load" and continue with `window.greenworks = null`.
2. **`nw` undefined** — some plugins touch `nw.__dirname`, `nw.App.dataPath`, `nw.Shell.showItemInFolder` unguarded (SANFU `MKP_LogWriter.js`). Inject a minimal stub before game scripts:
   ```js
   window.nw = { __dirname:'', App:{dataPath:'', argv:[]}, Shell:{showItemInFolder:function(){}, openItem:function(){}}, Window:{get:function(){return {focus:function(){},on:function(){},show:function(){},hide:function(){}};}} };
   ```
3. **Viewport meta** — original is `<meta name="viewport" content="user-scalable=no">` (no width). With Android WebView this gives a 980 px layout viewport → MV's stretch logic computes a tiny scale. Replace with
   `<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">`.
4. **MV stretch depends on mobile UA**: `Graphics._defaultStretchMode = Utils.isNwjs() || Utils.isMobileDevice()`; keep the WebView's default Android UA (do NOT set a desktop UA) so `isMobileDevice()` is true → `_realScale = min(innerW/canvasW, innerH/canvasH)`, canvas is centred with JS-computed `offsetLeft` and `pageToCanvasX/Y` divide by `_realScale`. 20:9 phone → height fills the screen, bars left/right (e.g., 1366×768 canvas → 741.7×417 CSS px at 975×417 CSS viewport, `offsetLeft=117`, `realScale=0.543`).
5. **Inject synthetic keyboard helper** before `</head>`:
   ```js
   window.__mvKey = function(type, code) {
     var e = new KeyboardEvent(type, {bubbles:true, cancelable:true});
     Object.defineProperty(e, 'keyCode', {get: function(){ return code; }});
     Object.defineProperty(e, 'which',   {get: function(){ return code; }});
     document.dispatchEvent(e);   // rpg_core: document.addEventListener('keydown', Input._onKeyDown)
   };
   ```
   `KeyboardEvent` init ignores `keyCode` in Chromium; define the property on the instance.
6. **Case-insensitive filesystem**: `fonts/gamefont.css` asks for `SIMKAI.ttf` while the file is `SIMKAI.TTF`; 404 on Android → `GameFont` never loads → **stuck on the loading picture ("加载中…")**. The wrapper's HTTP layer must resolve path segments case-insensitively (see §3).
7. **No sound at all (silent, no console error)** — the mobile UA trap. `WebAudio.canPlayOgg()` is true, but `AudioManager.audioFileExt()` is
   ```js
   if (WebAudio.canPlayOgg() && !Utils.isMobileDevice()) return '.ogg'; else return '.m4a';
   ```
   Keeping the Android WebView UA (needed for stretch) makes `Utils.isMobileDevice()` true → the engine requests `audio/…/xxx.m4a` → `Decrypter.extToEncryptExt` turns that into `.rpgmvm`. Windows builds (both 烟火 and 三伏) ship **only `.rpgmvo`** (OGG encrypted; 344 / 752 files, zero `.rpgmvm`), so every BGM/ME/SE request 404s. The modified engine's `WebAudio._load` ignores `xhr.status >= 400` in `onload` and `AudioManager.checkErrors()` is never called → **no error in console, game runs, just silence**. Fix in the payload (`templates/make_rpg_payload.py` → `AUDIO_FIX`): after `js/main.js` and before `</body>`, override
   ```js
   AudioManager.audioFileExt = function() { return '.ogg'; };
   ```
   Then `audio/bgm/x.ogg` → decrypter → `x.rpgmvo` → XHR `arraybuffer` → `decryptArrayBuffer` → `decodeAudioData` (WebView decodes Ogg Vorbis natively). Also nudge `WebAudio._context.resume()` when suspended (`window.__mvResumeAudio()` called in `onPageFinished`, after 1.5 s, and on every `__mvKey`), and call `setVolumeControlStream(STREAM_MUSIC)` so hardware volume keys control media. Verify on device: no `404 audio/` in logcat and `adb shell dumpsys audio` / `dumpsys media.audio_flinger` shows an active AudioTrack for the app UID. Video ext has the same mobile-UA logic (`videoFileExt()` picks `.mp4` when mobile) — check `www/movies/` if a game has cutscenes.

## 3. Wrapper app (pure Java, no AndroidX, APK shell a few hundred KB)

One Gradle project with `productFlavors` (e.g. `yanhuo` → `applicationId com.jjzbruce.yanhuo`, label 烟火, `UNZIPPED_BYTES`; `sanfu` → `com.jjzbruce.sanfu`, 三伏); each flavor carries `src/<flavor>/assets/game.zip` (hardlink to payload), `src/<flavor>/res/drawable/ic_launcher.png` (game icon upscaled 432 px), and `resValue "string","app_name"`. `androidResources { noCompress += ['game.zip','zip'] }`; `targetSdk 34`, `minSdk 26`, `Theme.Black.NoTitleBar.Fullscreen`.

`MainActivity` (template `templates/rpgmv-MainActivity.java`):

- **First run**: extract `assets/game.zip` with `ZipInputStream` to `files/game/` (progress dialog, `.ready_v1` marker; 990 MB in ~10 s), then create the WebView.
- **Virtual origin** `https://game.local/…` served in `shouldInterceptRequest` from `files/game/`:
  - resolve exact path; if missing, walk segments with `equalsIgnoreCase` (directory scan + cache) → fixes `SIMKAI.ttf` vs `SIMKAI.TTF`; canonical-path check prevents `..`;
  - MIME by extension (html/js/css/json/png/jpg/ogg/m4a/mp3/wav/webm/mp4/ttf/otf/woff/woff2/svg/ico/wasm);
  - `Content-Length`, `Accept-Ranges: bytes`, `Access-Control-Allow-Origin: *`; implement `Range: bytes=a-b` → `206` with `Content-Range` and a `LimitedInputStream` (audio/video seeking);
  - 404 logs the path with `Log.w(TAG, "404 " + path)` — very useful to spot missing/case-mismatched assets.
- **WebSettings**: JS, DOM storage, database, `setMediaPlaybackRequiresUserGesture(false)` (WebAudio/BGM), `setAllowFileAccess(false)`, zoom off, `setUseWideViewPort(true)`, `setLoadWithOverviewMode(true)`, hardware acceleration on (default), default (mobile) UA. `WebView.requestFocus()` + `focusableInTouchMode` after load. `WebChromeClient.onConsoleMessage` → `Log.i("MVConsole", …)`.
- **Immersive**: `SYSTEM_UI_FLAG_IMMERSIVE_STICKY` + all hide flags, `layoutInDisplayCutoutMode = SHORT_EDGES`, `FLAG_KEEP_SCREEN_ON`; `onWindowFocusChanged` re-hides; `configChanges` all + `sensorLandscape`; rebuild overlay on `onConfigurationChanged`.
- **Overlay gamepad** (semi-transparent circles over the WebView, `FrameLayout` children; touches outside buttons fall through to WebView because the overlay container is not clickable):
  - left D-pad ▲▼◀▶ (56 dp, cross at ~104 dp from left, bottom ~140 dp), right ABXY diamond (60 dp, offset 58 dp, centre w−150 dp / h−152 dp; Switch positions X top / Y left / A right / B bottom), top-centre Start / Option (46 dp), top-left `☰` menu + `键` mapping panel; overlay `View` alpha ≈ 0.7, pressed 1.0.
  - **Button press → `evaluateJavascript("window.__mvKey('keydown',code)")`; release → `keyup`.** RPG Maker polls input once per frame (60 Hz); a fast tap can press+release inside one frame and be missed (observed: down/up 8 ms apart → `Input._currentState.ok` never seen by `Input.update`). Therefore enforce a **minimum hold of 80 ms**: on ACTION_UP, if `held < 80 ms`, `postDelayed(keyup, 80-held)`; the next ACTION_DOWN cancels the pending keyup.
  - Default bindings: **ABXY / Start / Option unbound** (`-1`, shown as "未设置") unless the game's controls are known; D-pad defaults to arrows ↑↓←→ (code 38/40/37/39). Mapping panel: scroll list of slots (方向键 上/下/左/右, A, B, X, Y, Start, Option) with 改键 → AlertDialog list of key codes ((未设置), arrows, Enter 13, Space 32, Esc 27, Tab 9, Backspace 8, Shift 16, Ctrl 17, Alt 18, PageUp 33, PageDown 34, Insert 45, Delete 46, Home 36, End 35, F1–F12 111+i, A–Z 65–90, 0–9 48–57); stored in `SharedPreferences("rpgmv")` as `key_<slot>`; fixed footer `恢复默认 / 完成`; opening the panel calls `webView.onPause(); webView.pauseTimers();` and closing resumes (`resumeTimers(); onResume();`). `☰` menu: 继续游戏 / 按键映射 / 退出游戏; `onBackPressed`: close panel or show exit dialog.
  - `onRenderProcessGone` → recreate WebView (don't crash the app).
- **Touch on the page** works natively: taps/clicks arrive as `touchstart/touchend` (+ synthetic `mousedown/mouseup`); MV `TouchInput._onTouchStart` maps via `Graphics.pageToCanvasX(offsetLeft, _realScale)`. Note `adb shell input tap` sends down/up ~2 ms apart → MV's per-frame `TouchInput.isTriggered()` misses it; test with `input swipe x y x y 120` (120 ms press) instead of `input tap`.

## 4. Per-game key reality (RPG Maker keyMapper is NOT the MV default)

Both titles load `MK_KeyConfig` / `MK_Sanfu_KeyConfig`, which **replace `Input.keyMapper`** with the plugin's parameters. Do not assume Enter/Esc work. Dump the live table from the running page (debug eval `JSON.stringify(Input.keyMapper)`) or read `plugins.js` parameters `KeyboardMapper`/`KeyboardMapper2`.

| Game | Active mapper (as shipped) | ok | escape / cancel / menu | movement | shift | other |
|---|---|---|---|---|---|---|
| 烟火 Firework | `MK_KeyConfig.Heads` | Z 90, Space 32, F 70 | X 88, Q 81, Insert 45, numpad0 96 | arrows 37–40 (numpad 4/6/8) | Shift 16 | S 83 = PageDown, Tab 9, F9 120 debug; **Enter 13 NOT mapped** |
| 三伏 SANFU | `MK_Sanfu_KeyConfig.KeyboardMapper2` (WASD) when `ConfigManager.wasdMoveKeyConfig` true, else `KeyboardMapper` | F 70, Enter 13, Space 32, Z 90 (mapper1 only) | Q 81, X 88, Esc 27, Insert 45, numpad0 96 | W 87/A 65/S 83/D 68 (mapper2) or arrows (both) | Shift 16 | Q=escape, Tab 9, 1/2 PageUp/PageDown (mapper2), F9 debug |

Consequences seen: binding the overlay A to Enter (13) does nothing in 烟火; binding it to Z (90) does nothing in 三伏's WASD mapper; F (70) works as ok in both. The in-app mapping page with all letter keys (W/A/S/D/F/Q/Z/X/Space/arrows) lets the player match whatever the game shows on its title/control-help splash ("移动 WASD / 互动 F / 取消 Q" etc.).

## 5. Splash / title flow

Both start in `Scene_Splash_Screen` (`MOG_TitleSplashScreen` + `MKP_Expand_MOG_TitleSplashScreen`): pictures fade in/hold 25 frames/fade out, pictures 3 & 4 are **confirm pictures** with a condition (`ConfigManager.wasdMoveKeyConfig` selects the WASD guide vs the arrow-key guide) and wait for `Input.isTriggered("ok") || TouchInput.isTriggered()` (`confirm: opacity>=255 && triggered` → fade). So the player must confirm the control-help picture(s) (a tap or the mapped ok key) before the title screen (`KJ_Title`: 新游戏/继续游戏/退出, driven by `Input.isTriggered('ok')`/`up`/`down`) appears. A real finger tap (≈100 ms) or the overlay's ok key both work; a 2 ms `adb input tap` does not.

## 6. Verification checklist

- `adb logcat | grep -E "MVConsole|RpgMvWrapper"`: expect `onPageFinished`, no `Uncaught` except known harmless ones (e.g., `Skill_Sequencer is not defined` from an unused QuasiABS patch plugin in both titles; `MK_InvestigateMap_PluginParam` in SANFU's TempFix; "Greenworks failed to load").
- 404 lines: benign leftovers (e.g. `img/pictures/KEY_*.png`, `slot.png` minigame assets absent in repack); `fonts/SIMKAI.ttf` 404 means the case-insensitive resolver is missing → stuck at 加载中.
- screenshots: splash → title; `input swipe x y x y 140` to confirm splash; overlay key (after binding e.g. A=90 for 烟火 or A=70 for 三伏) advances splash & title menu; 10 min idle → no crash; save (title menu → 新游戏 → save) then force-stop → relaunch → "继续游戏" present (localStorage persists).
- `pm clear` / reinstall to test first-run extraction.

## 7. Sizes & timings (measured)

| | 烟火 | 三伏 |
|---|---|---|
| `www` files / size | 1734 / 841 MiB | 2724 / 945 MiB |
| `game.zip` (deflate 6) | 835,762,088 B (797 MiB) | 943,247,349 B (900 MiB) |
| APK | 797.2 MiB | 899.8 MiB |
| payload build | 20 s | 20 s |
| `adb install` | 43 s | 31 s |
| first-run extract | ~10 s | ~10 s |
| wrapper build (both flavors) | ~15 s incremental | |
