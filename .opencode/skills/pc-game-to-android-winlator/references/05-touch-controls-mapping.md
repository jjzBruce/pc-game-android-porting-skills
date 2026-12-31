# 05 · Touch controls & in-app key-mapping page

Goal: a mouse+keyboard PC game must feel native on a phone:
- **Touch = mouse** (tap = cursor moves to the touched point and left-clicks; drag = cursor follows finger).
- **Overlay** = semi-transparent gamepad: D-Pad left, ABXY diamond right, Start/Option centre-top (Nintendo-Switch-style positions).
- **In-app mapping page** to remap any button, add/remove keys, drag/resize the layout, restore defaults, hot-reload into the running game.

## 1. Touch = mouse (Winlator `TouchpadView`)

Relevant preference: `move_cursor_to_touchpoint` (default **false**!).

| Pref | Tap (1 finger down/up, short, no travel) | Drag (1 finger move) | 2-finger tap | 2-finger vertical drag |
|---|---|---|---|---|
| `false` (stock) | left-click **at current cursor position** (tap does not move cursor) | relative cursor move (`sensitivity`) | right-click | scroll up/down (accumulated ±100) |
| `true` (**ours**) | cursor jumps to finger point, then left-click | absolute: cursor follows finger (`injectPointerMove(finger.x, finger.y)`) | right-click | scroll up/down |

Implementation facts (`TouchpadView.java`):
- `Finger.isTap()` = touch duration `< MAX_TAP_MILLISECONDS` && travel `< MAX_TAP_TRAVEL_DISTANCE`; on `ACTION_UP` tap → `if (moveCursorToTouchpoint) injectPointerMove(x,y); pressPointerButtonLeft();` release is posted with 30 ms delay.
- In absolute mode a long press that moves is *only* cursor movement, no button hold. For "hold left button + drag" (sliders, drag items) the overlay offers a button bound to `MOUSE_LEFT_BUTTON` (press-and-hold); while it is held, other fingers' moves drive the cursor, so one thumb holds the button, the other drags.
- 4-finger tap opens the Winlator drawer (`setFourFingersTapCallback` in `XServerDisplayActivity.setupUI`).
- External mouse events are handled separately (`onExternalMouseEvent`).
- Set `move_cursor_to_touchpoint=true` from `ShanwenSetup.ensureMobileControls()` (every launch) and in the mapping page's save.

### 1.1 Upstream bug: tap only hovers when the overlay has a mouse-left button

`InputControlsView.onTouchEvent` (ACTION_DOWN / ACTION_POINTER_DOWN) does:

```java
touchpadView.setPointerButtonLeftEnabled(true);
for (ControlElement element : profile.getElements()) {
    if (element.handleTouchDown(pointerId, x, y)) handled = true;
    if (element.getBindingAt(0) == Binding.MOUSE_LEFT_BUTTON && element.getLastBindingIndex() == 0) {
        touchpadView.setPointerButtonLeftEnabled(false);
    }
}
```

`ControlElement.getLastBindingIndex()` returns the highest index whose binding is not `NONE`. For a normal button whose only binding is `MOUSE_LEFT_BUTTON` (X/Y/A/B in our layout, "左" in earlier layouts) that is always `0`, so the condition is true on **every** touch down — even on empty screen — and the touchpad's own left click is disabled. Net effect: a plain tap only moves the cursor (absolute mode) and never clicks; clicking works only via the overlay button (which injects `BUTTON_LEFT` itself). This was reported by the user ("点击后还需要按下X") and is independent of `move_cursor_to_touchpoint`.

Fix (see `templates/patch_snippets.md` §7c): add `ControlElement.isPressed()` (`propertyFlags.isSet(FLAG_PRESSED)`) and extend the condition with `&& element.isPressed()`. Then:
- empty-area tap → cursor moves + left-click (verified: one plain tap advanced the warning page to main menu, next plain tap on "新游戏" started the game);
- holding the overlay mouse-left button still disables the touchpad click while held, so the second finger only moves the cursor (drag);
- overlay mouse-left buttons themselves are unaffected.

### 1.2 Finger down = hold left button (`touch_left_button_hold`, default ON in our setup)

User request: "手指按住屏幕就是左键按住的效果". Winlator's stock touchpad only clicks on a short tap (`isTap()` = < 200 ms and < 10 px); holding or dragging does not press the button at all. Added to `TouchpadView` (see `templates/patch_snippets.md` §7d):

| Single finger on empty screen (absolute mode `move_cursor_to_touchpoint=true`) | Behaviour with `leftButtonHold=true` |
|---|---|
| finger down | cursor jumps to finger + **left button pressed immediately** (`injectPointerMove`, `pressPointerButtonLeft`) |
| finger held still | left button stays pressed (no 200 ms tap limit) |
| finger moves | cursor follows finger while button stays pressed → **hold-drag** |
| finger up | left button released (same 30 ms delayed release) |
| quick tap | down/up ≈ click (down = press, up = release) |

- Second finger down cancels replay of the two-finger gestures: `releasePointerButtonLeft(fingerPointerButtonLeft)` fires first, then the existing two-finger tap → right click / two-finger vertical drag → scroll logic runs unchanged.
- When an overlay mouse-left button is held (e.g. `X`), `pointerButtonLeftEnabled` is false at finger-down, so no extra press happens — the second finger only moves the cursor (drag with the overlay button).
- `handleFingerUp` case 1 skips the old "press on tap" branch while `leftButtonHold && moveCursorToTouchpoint`, because press already happened on down.
- Pref `touch_left_button_hold` is defaulted to `true` once by `ShanwenSetup.ensureMobileControls()` (`if (!p.contains(...))`) and can be toggled in the mapping page: top CheckBox "按住屏幕 = 按住鼠标左键（按住拖动即拖拽；关闭则恢复为仅轻点单击）". `XServerDisplayActivity` applies it in `setupUI()` and re-applies it in `onActivityResult(SHANWEN_KEYS_REQUEST_CODE)` so toggling takes effect when returning to the game.
- Verification logs (debug build): `TouchpadView: left button DOWN (hold=true)` / `left button UP`. Measured: `input swipe x y x y 1500` → UP ≈1.52 s after DOWN; `input swipe 1200 760 1600 640 900` → held 0.94 s; `input tap` → DOWN→UP ≈31 ms and still advances the game menu.

## 2. InputControls profile (`files/profiles/controls-<id>.icp`)

`InputControlsManager.getProfilesDir(context) = files/profiles`; `ControlsProfile.getProfileFile(context,id) = controls-<id>.icp`. JSON schema:

```json
{
  "id": 100,
  "name": "山闻按键",
  "cursorSpeed": 1.0,
  "elements": [
    {
      "type": "D_PAD", "shape": "CIRCLE",
      "bindings": ["KEY_UP", "KEY_RIGHT", "KEY_DOWN", "KEY_LEFT"],
      "scale": 1.0, "x": 0.133, "y": 0.721,
      "toggleSwitch": false, "text": "", "iconId": 0
    },
    {
      "type": "BUTTON", "shape": "CIRCLE",
      "bindings": ["KEY_E", "NONE", "NONE", "NONE"],
      "scale": 1.1, "x": 0.930, "y": 0.739,
      "toggleSwitch": false, "text": "A", "iconId": 0
    }
  ]
}
```

- `x`,`y` are **normalised centre coordinates** (× `InputControlsView.getMaxWidth()/getMaxHeight()`); both are rounded to a snapping grid.
- **Sizes** (pixels): `snappingSize = width / 100` (e.g. 25.6 px at 2560). `BUTTON` circle: `half = snappingSize * 3 * scale` (so scale 1.1 ⇒ radius 84.5 px, diameter 169 px ≈ 6.6 % of width); `ROUND_RECT`/`RECT`: half 4×2 × snapping; `D_PAD`: `half = snappingSize * 7 * scale` (≈ 179 px at 2560 — large; keep scale 1.0).
- `bindings` array: BUTTON uses index 0 (`NONE` padded to 4 entries); **D_PAD and STICK (virtual joystick) order is UP, RIGHT, DOWN, LEFT** (Winlator defaults KEY_W, KEY_D, KEY_S, KEY_A; our D-Pad defaults to arrows); `toggleSwitch=true` makes a key sticky (press once = held until pressed again) — use it for Ctrl/Shift-like toggles; `text` is the label drawn in the circle (if empty, the binding name is shown); `iconId` 0 = none.
- Users can add other element types in the layout editor (e.g. a `STICK` replacing the D-Pad for WASD movement). `ShanwenKeysActivity` treats both `D_PAD` and `STICK` as 4-direction rows (`方向键 · …` / `摇杆 · 上/右/下/左`) so every binding stays remappable.
- Binding names are `Binding` enum names: `MOUSE_LEFT_BUTTON`, `MOUSE_RIGHT_BUTTON`, `MOUSE_MIDDLE_BUTTON`, `MOUSE_SCROLL_UP/DOWN`, `KEY_SPACE`, `KEY_ENTER`, `KEY_ESC`, `KEY_TAB`, `KEY_BKSP`, `KEY_SHIFT_L/R`, `KEY_CTRL_L/R`, `KEY_ALT_L/R`, `KEY_UP/DOWN/LEFT/RIGHT`, `KEY_F1..F12`, `KEY_A..Z`, `KEY_0..9`, `KEY_INSERT/DEL/HOME/END/PG_UP/PG_DOWN`, punctuation `KEY_MINUS/COMMA/PERIOD/SEMICOLON/APOSTROPHE/SLASH/BACKSLASH/BRACKET_LEFT/RIGHT`, `GAMEPAD_*` (avoid). `ControlsProfile` loading uses `Binding.fromString(name)`; invalid names silently become NONE (actually the JSON loader catches JSONException — keep names exact).
- `InputControlsView.onTouchEvent`: touches on an element are consumed by it; everything else is forwarded to `touchpadView.onTouchEvent`, so empty areas keep working as touch-as-mouse. When a `MOUSE_LEFT_BUTTON` element is pressed the view disables touchpad's own left-click until release.
- Auto-load: shortcut extra `controlsProfile=<id>` → in `XServerDisplayActivity.setupUI()`:
  ```java
  String controlsProfile = shortcut.getExtra("controlsProfile");
  if (!controlsProfile.isEmpty()) {
      ControlsProfile profile = inputControlsManager.getProfile(Integer.parseInt(controlsProfile));
      if (profile != null) showInputControls(profile);   // sets visibility, profile, cursor visibility, disables touchpad right-click (use overlay instead)
  }
  ```
- Global overlay transparency: preference `overlay_opacity` (default 0.4; we use 0.45).
- Native visual editor: `ControlsEditorActivity` with extra `profile_id=<id>` (drag to move, toolbox: add/remove element, element settings ↔ bindings, sizing/rotating, saves on every change). Built-in entry: drawer → Input controls → Settings.

## 3. Final default layout (profile v4, Switch style)

Designed for 2560×1096 landscape (21:9) with the 16:9 game centred; buttons hug the edges so the game's menu (right-centre) and text (centre) stay readable.

| Element | text | binding | scale | x | y | notes |
|---|---|---|---|---|---|---|
| D_PAD | — | KEY_UP, KEY_RIGHT, KEY_DOWN, KEY_LEFT | 1.0 | 0.133 | 0.721 | left-bottom, radius 179 px (x 161–519, y 611–969) |
| X | X | `MOUSE_LEFT_BUTTON` | 1.1 | 0.871 | 0.602 | top of ABXY diamond |
| Y | Y | `KEY_Q` | 1.1 | 0.8125 | 0.739 | left of diamond |
| A | A | `KEY_E` | 1.1 | 0.930 | 0.739 | right of diamond |
| B | B | `KEY_SHIFT_L` | 1.1 | 0.871 | 0.876 | bottom of diamond (hold to run) |
| Start | Start | `KEY_ENTER` | 0.8 | 0.42 | 0.105 | centre-top, left of centre |
| Option | Option | `KEY_ESC` | 0.8 | 0.58 | 0.105 | centre-top, right of centre |

- Switch positions: **X top, Y left, A right, B bottom** (Nintendo layout). Diamond spacing: ±150 px in x and y around (2230, 810) → adjacent centre distance 212 px > 2×radius 169 px.
- Start/Option at x=0.42/0.58 (1075/1485 px) flank the centre title area (0.5 ± ~60 px) and sit below the top-left floating buttons.
- History (kept for context): v1 plain columns F5/F9/Q/E + ESC/Space/Enter/Ctrl/Tab + bottom row; v2 "left D-pad, right functions" with Q/E shoulder-style, top-right utility row, right-edge ESC/Ctrl/scroll; v3 Switch layout with X=F5, Y=F9, Q/E shoulders; **v4 = current**: only D-Pad, ABXY (A=E, B=Shift, Y=Q, X=left-click), Start/Option; everything else is user-added via the mapping page. Bump `TOUCH_PROFILE_VERSION` on every change and let `ensureMobileControls()` rewrite the profile (see `03`).

## 4. Floating system buttons (Android views, not profile elements)

Added in `XServerDisplayActivity.setupUI()` right after `rootView.addView(inputControlsView)` so they sit on top of the overlay (FrameLayout z-order) and stay clickable:

```java
addFloatingTouchButton(rootView, R.drawable.icon_action_bar_menu, 10, 10, (v) -> {
    if (drawerLayout.isDrawerOpen(GravityCompat.START)) drawerLayout.closeDrawer(GravityCompat.START);
    else drawerLayout.openDrawer(GravityCompat.START);          // works even with LOCK_MODE_LOCKED_CLOSED
});
addFloatingTouchButton(rootView, R.drawable.icon_keyboard, 62, 10, (v) -> AppUtils.showKeyboard(this));
addFloatingTouchButton(rootView, R.drawable.icon_input_controls, 114, 10, (v) ->
    startActivityForResult(new Intent(this, ShanwenKeysActivity.class), SHANWEN_KEYS_REQUEST_CODE));
```

`addFloatingTouchButton`: `ImageView` 44 dp square, padding 9 dp, `GradientDrawable.OVAL` bg `0xB014141C` + 1 dp stroke `0x80FFFFFF`, `setAlpha(0.55f)`, not focusable, `FrameLayout.LayoutParams` with left/top margins in dp (convert with `getResources().getDisplayMetrics().density`). Icons: `icon_action_bar_menu` (drawable-xxhdpi), `icon_keyboard` / `icon_input_controls` (drawable-hdpi).

`AppUtils.showKeyboard(activity)` toggles the IME (`IMM.toggleSoftInput(SHOW_FORCED,0)` delayed 500 ms); Winlator's `observeSoftKeyboardVisibility` shifts the rendered screen up while typing.

## 5. `ShanwenKeysActivity` — in-app mapping page

Chinese, landscape, `AppThemeDark`, registered in manifest. Pure programmatic `ScrollView`/`LinearLayout` (no XML). Talks to `controls-100.icp` directly with `org.json`.

UI top→bottom:
- Title `山闻 · 按键映射`, hint: "手指点击屏幕空白处 = 鼠标左键（指哪点哪）…改动会立即保存，点「完成」返回游戏后生效（编辑期间游戏自动暂停）".
- Rows rebuilt from profile JSON on every change:
  - `D_PAD` → 4 rows `方向键 · 上/右/下/左` with bindings[0..3], each `改键`.
  - every `BUTTON` → row `name (= text or binding label) | binding label | 改键 | 删除`.
- `＋ 添加按键`: same picker; appends `BUTTON {shape:CIRCLE, scale:0.9, x:0.30+0.055*(n%8), y:0.94-0.09*(n/8), text:shortLabel(binding)}` where `n = max(0, buttonCount-6)` (first 6 buttons are the defaults); user can drag it afterwards.
- `调整布局（拖动位置 / 大小）`: saves, then `startActivityForResult(new Intent(this, ControlsEditorActivity.class).putExtra("profile_id", 100), REQUEST_LAYOUT_EDITOR)`; on return reload file + rebuild rows.
- `恢复默认`: confirm dialog → `profile = new JSONObject(ShanwenSetup.buildTouchProfile())` → save/rebuild.
- `完成`: save, `setResult(RESULT_OK)`, `finish()`.

Key picker: `AlertDialog` with static arrays `KEY_IDS[]/KEY_LABELS[]` (~90 entries, order: mouse left/right/middle, scroll up/down, space, enter, esc, tab, bksp, shift/ctrl/alt, arrows, insert/del/home/end/pgup/pgdn, F1–F12, A–Z, 0–9, `- , . ; ' / \`). `shortLabel(id)` gives the circle text (鼠标左键→"左键", KEY_Q→"Q", KEY_F5→"F5", KEY_SPACE→"空格", KEY_SHIFT_L→"Shift", arrows→"↑↓←→", default `id.substring(4)`).

Persistence & version interplay:
- `saveProfile()` writes the JSON and sets pref `shanwen_touch_profile_version = ShanwenSetup.TOUCH_PROFILE_VERSION` (plus `move_cursor_to_touchpoint=true`) so the next launch's `ensureMobileControls()` does **not** overwrite the user's edits.
- `buildTouchProfile()` in `ShanwenSetup` must be `public static` so the activity can restore defaults.

Hot reload without restarting the game (`XServerDisplayActivity.onActivityResult`, new constant `SHANWEN_KEYS_REQUEST_CODE = 102`):

```java
else if (requestCode == SHANWEN_KEYS_REQUEST_CODE) {
    inputControlsManager.loadProfiles(true);                       // drop cached profiles
    ControlsProfile profile = inputControlsManager.getProfile(ShanwenSetup.TOUCH_PROFILE_ID);
    if (profile != null) showInputControls(profile);              // setProfile reloads elements from file
}
```
`showInputControls(profile)` re-runs `touchpadView.setSensitivity(profile.getCursorSpeed()*globalCursorSpeed)`, `setPointerButtonRightEnabled(false)`, `setEnabled(!disableMouseInput)` and re-enables cursor visibility. The game was auto-paused by `XServerDisplayActivity.onPause()` (`environment.onPause()` suspends guest processes) while the mapping activity was in front, and resumes on return.

Gotchas:
- `inputControlsManager.getProfile(id)` returns cached objects; always `loadProfiles(true)` after editing files or launching `ControlsEditorActivity`.
- `ControlsEditorActivity` rewrites the JSON via `ControlsProfile.save()` (same schema, may reorder keys) — keep parsing tolerant (`optString`/`optJSONArray`).
- Do not label added buttons with long text (>3 CJK chars) — circle text auto-shrinks but becomes unreadable; `shortLabel` handles it.
- In `ControlsEditorActivity` the toolbox overlays top-centre elements (Start/Option); drag the toolbox aside to edit them.

## 6. Never trap the user: visible exits

Two UX traps found in practice:

1. **`ControlsEditorActivity` (Winlator's grid editor) has no exit button** and runs fullscreen immersive (`AppUtils.hideSystemUI`), so the system back gesture is hidden — users get stuck after rearranging the layout. Add a visible pill button to the editor's `FLContainer` right after `container.addView(inputControlsView, 0);`:
   ```java
   float density = getResources().getDisplayMetrics().density;
   TextView exitButton = new TextView(this);
   exitButton.setText("✓ 完成");
   exitButton.setTextColor(0xFFFFFFFF);
   exitButton.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
   exitButton.setGravity(android.view.Gravity.CENTER);
   exitButton.setPadding((int)(16 * density), 0, (int)(16 * density), 0);
   GradientDrawable exitBg = new GradientDrawable();
   exitBg.setShape(GradientDrawable.RECTANGLE);
   exitBg.setCornerRadius(20 * density);
   exitBg.setColor(0xD01B5E20);
   exitBg.setStroke(Math.max(1, (int)density), 0xCCFFFFFF);
   exitButton.setBackground(exitBg);
   exitButton.setAlpha(0.9f);
   exitButton.setClickable(true);
   exitButton.setFocusable(false);
   exitButton.setOnClickListener((v) -> finish());
   FrameLayout.LayoutParams exitLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (int)(40 * density));
   exitLp.leftMargin = (int)(10 * density);
   exitLp.topMargin = (int)(10 * density);
   container.addView(exitButton, exitLp);      // added after inputControlsView → on top, receives clicks
   ```
   (Editor already saves on every change, so `finish()` loses nothing; it returns to the mapping page and reloads the JSON.)
   If a user is already stuck in the editor: `adb shell input keyevent 4` (KEYCODE_BACK) exits; on-device an inward swipe from the screen edge reveals the transient navigation bar, then back.
2. **The mapping page's action buttons must not scroll away.** With several custom keys the list gets long and the bottom "恢复默认 / 完成" used to be at the end of the ScrollView. Structure the page as: outer vertical `LinearLayout` → `ScrollView` (weight 1) holding title/hint/list/`＋添加按键`/`调整布局`, plus a **fixed footer** row `[恢复默认][完成]` added to the outer layout with `MATCH_PARENT / WRAP_CONTENT` (background `0xFF1B1E21`, padding 20 dp sides). "完成" is always on screen.

## 7. Testing overlay & mapping without playing

- Verify overlay presence: `screencap` and look at the PNG (expected circle positions; 45 % alpha).
- Verify a keyboard key: tap the button with `input tap cx cy`; for X=MOUSE_LEFT_BUTTON, click advances the warning/main menu if the cursor is over/anywhere clickable — the cursor stays where the last touch was.
- Verify remap: in mapping page tap `改键` on X → choose 鼠标右键 → `run-as cat files/profiles/controls-100.icp` shows `MOUSE_RIGHT_BUTTON` for X → change back.
- Verify add/delete: add 中键 → JSON gets a 8th element with `"text":"中键"`, `x:0.3,y:0.94` → 删除 shrinks back to 7 elements (D_PAD + 6 buttons).
- Verify layout editor: `调整布局` → focus becomes `com.winlator/.ControlsEditorActivity`; the green `✓ 完成` pill is visible top-left → tap it → back to keys page (focus `ShanwenKeysActivity`); the fixed footer `完成` stays visible even after scrolling → tap it → focus `XServerDisplayActivity`, the overlay reflects the edited layout (e.g. user-added `STICK` joystick at bottom-left) and still responds.
- Verify user edits survive updates: `adb install -r` keeps `files/profiles/controls-100.icp` as long as `shanwen_touch_profile_version` already equals `TOUCH_PROFILE_VERSION` (observed: STICK + 6 BUTTONs preserved after updating the APK).
- Fresh-install test: `pm clear com.winlator` then relaunch to verify the first-run path also produces the v4 profile and prefs.
