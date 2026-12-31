# patch_snippets.md — exact edits to the Winlator source tree

All paths are relative to the extracted `winlator-app` source root (called `winlator-src/` in the case study). Only the listed lines are added/changed; leave the rest stock.

## 1. `app/build.gradle`

```groovy
android {
    namespace 'com.winlator'
    compileSdk 35
    buildToolsVersion '35.0.0'                       // ADD: otherwise AGP asks for Build Tools 34.0.0

    androidResources {                               // ADD: keep the payload STORED (uncompressed)
        noCompress += ['game.zip', 'zip']
    }

    signingConfigs {                                 // ADD
        shanwen {
            storeFile new File('D:/workspace/aiwork/shanwen-android/tools/shanwen.jks')
            storePassword 'shanwen2026'
            keyAlias 'shanwen'
            keyPassword 'shanwen2026'
        }
    }

    defaultConfig {
        applicationId 'com.winlator'                 // DO NOT CHANGE (see references/02)
        minSdkVersion 26
        targetSdkVersion 28
        versionCode 34
        versionName "11.3"
    }

    buildTypes {
        debug {
            signingConfig signingConfigs.shanwen      // ADD
            minifyEnabled true
            proguardFiles getDefaultProguardFile('proguard-android.txt'), 'proguard-rules.pro'
            ndk { abiFilters 'arm64-v8a' }
        }
    }
    ...
}

// ADD at the end of the file: Chinese string literals in our classes
tasks.withType(JavaCompile) { options.encoding = 'UTF-8' }
```

## 2. `app/src/main/AndroidManifest.xml`

```xml
    <application
        android:icon="@drawable/game_icon"                 <!-- was @mipmap/ic_launcher -->
        android:appCategory="game"
        android:isGame="true"
        android:extractNativeLibs="true"
        android:allowAudioPlaybackCapture="true"
        android:label="@string/app_name"
        android:requestLegacyExternalStorage="true">       <!-- ADD -->

        ... existing activities ...
        <activity android:name="com.winlator.ControlsEditorActivity" ... />

        <!-- ADD: in-app key-mapping page -->
        <activity android:name="com.winlator.ShanwenKeysActivity"
            android:exported="false"
            android:theme="@style/AppThemeDark"
            android:screenOrientation="sensorLandscape"
            android:configChanges="keyboard|keyboardHidden|orientation|screenSize|screenLayout|smallestScreenSize|density|navigation" />

        <!-- KEEP authority: android:authorities="com.winlator.FileProvider" -->
```

`app/src/main/res/values/strings.xml`:

```xml
    <string name="app_name">山闻</string>   <!-- game name -->
```

`app/src/main/res/drawable/game_icon.png` — launcher icon (432×432 recommended; upscale exe icon with HighQualityBicubic).

## 3. `app/src/main/java/com/winlator/MainActivity.java`

```java
        if (editInputControls) { ... }
        else {
            if (ShanwenSetup.handleIntent(this)) return;        // ADD (first line of else)
            boolean showShortcutsFirst = preferences.getBoolean("show_shortcuts_first", false);
            ...
            if (!requestAppPermissions()) RootFSInstaller.installIfNeeded(this);
        }
```

`onRequestPermissionsResult`:

```java
        if (requestCode == PERMISSION_WRITE_EXTERNAL_STORAGE_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                ShanwenSetup.handleIntent(this);               // was RootFSInstaller.installIfNeeded(this)
            }
            else finish();
        }
```

## 4. `app/src/main/java/com/winlator/container/ContainerManager.java`

```java
    public Container createContainer(JSONObject data) {        // was private
```

## 5. `app/src/main/java/com/winlator/core/ProcessHelper.java`

```java
        try {
            ...
        }
        catch (Exception e) {
            android.util.Log.e("WinlatorExec", "exec failed: " + command, e);   // was: catch (Exception e) {}
        }
        return pid;
```

## 6. `app/src/main/java/com/winlator/core/AppUtils.java`

Keep `public static final String INTERNAL_STORAGE = "/data/data/com.winlator/storage";` (matches `applicationId`).

## 7. `app/src/main/java/com/winlator/XServerDisplayActivity.java`

Imports to add:

```java
import android.graphics.drawable.GradientDrawable;
import android.widget.ImageView;
```

Inside `setupUI()`, right after `rootView.addView(inputControlsView);` (so buttons sit above the overlay and below later HUD views):

```java
        // Floating touch buttons: Winlator drawer / Android soft keyboard / in-app key mapping page
        addFloatingTouchButton(rootView, R.drawable.icon_action_bar_menu, 10, 10, (v) -> {
            if (drawerLayout.isDrawerOpen(GravityCompat.START)) drawerLayout.closeDrawer(GravityCompat.START);
            else drawerLayout.openDrawer(GravityCompat.START);
        });
        addFloatingTouchButton(rootView, R.drawable.icon_keyboard, 62, 10, (v) -> AppUtils.showKeyboard(this));
        addFloatingTouchButton(rootView, R.drawable.icon_input_controls, 114, 10, (v) ->
            startActivityForResult(new Intent(this, ShanwenKeysActivity.class), SHANWEN_KEYS_REQUEST_CODE));
```

Helper + constant in the class:

```java
    private static final int SHANWEN_KEYS_REQUEST_CODE = 102;

    private void addFloatingTouchButton(FrameLayout rootView, int iconResId, int leftDp, int topDp, View.OnClickListener listener) {
        float density = getResources().getDisplayMetrics().density;
        ImageView button = new ImageView(this);
        button.setImageResource(iconResId);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int size = (int)(44 * density);
        int pad = (int)(9 * density);
        button.setPadding(pad, pad, pad, pad);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xB014141C);
        bg.setStroke(Math.max(1, (int)density), 0x80FFFFFF);
        button.setBackground(bg);
        button.setAlpha(0.55f);
        button.setFocusable(false);
        button.setClickable(true);
        button.setOnClickListener(listener);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        lp.leftMargin = (int)(leftDp * density);
        lp.topMargin = (int)(topDp * density);
        rootView.addView(button, lp);
    }
```

`onActivityResult` (hot-reload the edited touch profile; no game restart):

```java
        else if (requestCode == SHANWEN_KEYS_REQUEST_CODE) {
            inputControlsManager.loadProfiles(true);
            ControlsProfile profile = inputControlsManager.getProfile(ShanwenSetup.TOUCH_PROFILE_ID);
            if (profile != null) showInputControls(profile);
        }
```

## 7b. `app/src/main/java/com/winlator/ControlsEditorActivity.java` (visible exit from the fullscreen layout editor)

Imports: add `import android.graphics.drawable.GradientDrawable;` (TextView/Gravity helpers below are fully qualified or already imported).

In `onCreate`, right after `container.addView(inputControlsView, 0);`:

```java
        // Visible "Done" button — the editor is fullscreen immersive, so the system back gesture is hidden.
        {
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
            container.addView(exitButton, exitLp);      // on top of inputControlsView; editor saves on every change
        }
```

If a device is already stuck in the old editor: `adb shell input keyevent 4` (KEYCODE_BACK).

## 7c. Touch = left click (fix upstream bug when an overlay button is bound to `MOUSE_LEFT_BUTTON`)

Symptom: tapping the empty screen only moves the cursor (hover); the click only happens when pressing the overlay mouse-left button (e.g. `X`).
Cause: `InputControlsView.onTouchEvent` ACTION_DOWN disables the touchpad's own left click whenever it sees an element with `getBindingAt(0) == MOUSE_LEFT_BUTTON && getLastBindingIndex() == 0`. `getLastBindingIndex()` returns the highest non-NONE binding index, which is `0` for every single-binding button — so the check fires on **every** finger down, pressed or not.

`app/src/main/java/com/winlator/inputcontrols/ControlElement.java` — add:

```java
    public boolean isPressed() {
        return propertyFlags.isSet(FLAG_PRESSED);
    }
```

`app/src/main/java/com/winlator/widget/InputControlsView.java` — in `onTouchEvent` ACTION_DOWN / ACTION_POINTER_DOWN loop:

```java
                        // only suppress touchpad left click while that mouse-left button is actually held
                        if (element.getBindingAt(0) == Binding.MOUSE_LEFT_BUTTON && element.getLastBindingIndex() == 0 && element.isPressed()) {
                            touchpadView.setPointerButtonLeftEnabled(false);
                        }
```

After the fix: single tap on any empty area = cursor moves to the point + left click (with `move_cursor_to_touchpoint=true`); holding the overlay mouse-left button still suppresses the tap click so it can be used for drag.

## 7d. 按住屏幕 = 按住鼠标左键（`TouchpadView.java`，开关 `touch_left_button_hold`）

Goal: finger down on an empty screen area = left button pressed immediately (hold, drag while held, release on up); a quick tap is still a click. Default off in stock Winlator; our setup defaults the pref to `true` once, and the mapping page has a CheckBox to toggle it.

`app/src/main/java/com/winlator/widget/TouchpadView.java`:

```java
    private boolean leftButtonHold = false;          // field next to moveCursorToTouchpoint

    public boolean isLeftButtonHold() { return leftButtonHold; }
    public void setLeftButtonHold(boolean leftButtonHold) { this.leftButtonHold = leftButtonHold; }
```

In `onTouchEvent`, ACTION_DOWN / ACTION_POINTER_DOWN after the `simTouchScreen` block:

```java
                else if (leftButtonHold && moveCursorToTouchpoint) {
                    if (numFingers == 1) {
                        if (isEnabled() && pointerButtonLeftEnabled && !xServer.pointer.isButtonPressed(Pointer.Button.BUTTON_LEFT)) {
                            xServer.injectPointerMove(fingers[pointerId].x, fingers[pointerId].y);
                            pressPointerButtonLeft(fingers[pointerId]);
                        }
                    }
                    else if (numFingers == 2 && fingerPointerButtonLeft != null) {
                        // second finger down: release the hold from the first finger so two-finger gestures don't leave it stuck
                        releasePointerButtonLeft(fingerPointerButtonLeft);
                    }
                }
```

In `handleFingerUp`, case 1 (do not press on release again — the press happened on DOWN):

```java
            case 1:
                if (leftButtonHold && moveCursorToTouchpoint) {
                    // left button was already pressed on ACTION_DOWN; releasePointerButtonLeft below sends the release
                }
                else if (finger1.isTap()) {
                    if (moveCursorToTouchpoint) xServer.injectPointerMove(finger1.x, finger1.y);
                    pressPointerButtonLeft(finger1);
                }
                break;
```

Single-finger ACTION_MOVE already does `injectPointerMove(finger.x, finger.y)` absolute when `moveCursorToTouchpoint` is on, so the button stays held while the cursor follows the finger (= drag). Two-finger tap = right click and two-finger vertical drag = scroll are unchanged (the second finger down releases the left hold first).

`XServerDisplayActivity.setupUI()` (next to `setMoveCursorToTouchpoint`):

```java
        touchpadView.setLeftButtonHold(preferences.getBoolean("touch_left_button_hold", false));
```

and in `onActivityResult` for `SHANWEN_KEYS_REQUEST_CODE` refresh both live:

```java
            touchpadView.setMoveCursorToTouchpoint(preferences.getBoolean("move_cursor_to_touchpoint", true));
            touchpadView.setLeftButtonHold(preferences.getBoolean("touch_left_button_hold", false));
```

`ShanwenSetup.ensureMobileControls()`: `if (!p.contains("touch_left_button_hold")) editor.putBoolean("touch_left_button_hold", true);` (only defaulted once; the CheckBox in `ShanwenKeysActivity` — "按住屏幕 = 按住鼠标左键（按住拖动即拖拽；关闭则恢复为仅轻点单击）" — writes the same pref).

Optional debug logs used to verify timing: `Log.d("TouchpadView", "left button DOWN (hold=" + leftButtonHold + ")")` in `pressPointerButtonLeft` and `"left button UP"` inside the delayed release runnable, guarded by `if (leftButtonHold)`.
Expected `adb logcat` when testing: `adb shell input swipe 1280 700 1280 700 1500` → DOWN at start, UP ~1.5 s later; `input swipe 1200 760 1600 640 900` → DOWN … ~0.9 s … UP; `input tap` → DOWN/UP ~30 ms apart.

## 8. New classes to copy in

- `app/src/main/java/com/winlator/ShanwenSetup.java` ← `templates/ShanwenSetup.java`
- `app/src/main/java/com/winlator/ShanwenKeysActivity.java` ← `templates/ShanwenKeysActivity.java`

Adapt identifiers (`SHORTCUT_NAME`, `GAME_DIR`, `EXE_NAME`, `GAME_UNCOMPRESSED_BYTES`, `TOUCH_PROFILE_ID`, `TOUCH_PROFILE_VERSION`, `buildTouchProfile()` bindings/coordinates) to the title being ported.

## 9. Build / sign / verify commands

```powershell
# toolchain layout used
#   <work>\tools\android-sdk\cmdline-tools\latest\bin\sdkmanager.bat
#   <work>\tools\android-sdk\build-tools\35.0.0\zipalign.exe | apksigner.bat | aapt2.exe
#   <work>\tools\android-sdk\platform-tools\adb.exe
#   <work>\tools\gradle\gradle-8.14.5\bin\gradle.bat
#   <work>\tools\winlator-src\  (extracted source, strip winlator-app-main/)
#   <work>\tools\init.gradle

gradle.bat -I tools\init.gradle -p tools\winlator-src :app:assembleDebug --no-daemon --console=plain

$bt = "tools\android-sdk\build-tools\35.0.0"
& "$bt\zipalign.exe" -p -f 4 tools\winlator-src\app\build\outputs\apk\debug\app-debug.apk tools\build\aligned.apk
& "$bt\apksigner.bat" sign --ks tools\shanwen.jks --ks-key-alias shanwen --ks-pass pass:shanwen2026 --key-pass pass:shanwen2026 `
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --out Shanwen.apk tools\build\aligned.apk
& "$bt\apksigner.bat" verify Shanwen.apk
& "$bt\zipalign.exe" -c -p 4 Shanwen.apk
& "$bt\aapt2.exe" dump badging Shanwen.apk | Select-String "^package:|^application-label:"
```

## 10. On-device install & launch

```powershell
$adb = "tools\android-sdk\platform-tools\adb.exe"
& $adb devices -l
& $adb install -r -g Shanwen.apk                 # ~60-70 s for 1.6 GB; keeps data
& $adb shell am force-stop com.winlator
& $adb shell am start -n com.winlator/com.winlator.MainActivity
& $adb shell "dumpsys window | grep mCurrentFocus"
& $adb shell "ps -A -o PID,PPID,RSS,NAME | grep -iE 'com.winlator|wine|explorer|box64|Shanwen'"
```
