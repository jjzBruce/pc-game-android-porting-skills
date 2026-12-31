# 06 · Windows ADB debugging & on-device evidence (Sony Xperia / Android 15)

Two things are covered: (A) getting `adb devices` to show the phone on Windows, (B) getting evidence out of a debuggable Winlator wrapper APK.

## A. "USB connected but `adb devices` is empty"

### A1. Enumerate what Windows sees (read-only)

```powershell
Get-PnpDevice -PresentOnly | Where-Object { $_.InstanceId -match 'VID_0FCE' } | Select Status,Class,FriendlyName,InstanceId
# e.g. OK USBDevice XQ-DQ72  USB\VID_0FCE&PID_320D\QV7701AVJ7     (Sony vendor 0FCE)
Get-PnpDeviceProperty -InstanceId "USB\VID_0FCE&PID_320D\QV7701AVJ7" | Where-Object { $_.KeyName -match 'CompatibleIds|Service|ProblemCode|DriverInfPath' }
```
- Compatible ID `USB\COMPAT_VID_0FCE&Class_FF&SubClass_42&Prot_01` ⇒ **ADB interface is exposed** (USB debugging is on); SubClass 42 = Android debug, Prot 01 = adb (03 = fastboot).
- `Service = WINUSB`, `DriverInfPath = winusb.inf`, DeviceDesc "WinUSB 设备" ⇒ Windows bound the **generic** WinUSB driver.
- Check the Android interface GUID presence:
  ```powershell
  pnputil /enum-interfaces | Select-String -Pattern '0FCE'
  # good: ...#{f72fe0d4-cbcb-407d-8814-9ed673d0dd6b}  (AndroidUsbDeviceClass / ADB GUID)
  # bad : only {a5dcbf10-...} (standard USB device interface) → adb (inhouse/GUID backend) cannot match
  Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Enum\USB\VID_0FCE&PID_520D&MI_01\...\Device Parameters'
  # DeviceInterfaceGUID = {F72FE0D4-...}
  ```

### A2. The Sony lesson: USB mode changes the PID

| Phone USB preference | Enumerates as | Result |
|---|---|---|
| Charge only + USB debugging | `PID_320D` single ADB interface (FF/42/01) | Windows binds generic winusb.inf, **no Android ADB GUID** → `adb devices` empty. adb with `ADB_LIBUSB=1` sees it briefly then dies (`LIBUSB_ERROR_PIPE` after auth/CNXN) |
| **File transfer (MTP) + USB debugging** | `PID_520D` composite: MI_00 MTP (WPD "XQ-DQ72"), MI_01 "ADB Interface" | MI_01 carries the Android GUID; **adb enumerates it** |

Fix: on the phone pull down notifications → "Charging via USB" → **File transfer / MTP**; keep screen unlocked; tap **Allow USB debugging** (RSA dialog; check "Always allow"). The user's PC key is `~/.android/adbkey(.pub)`.

- Older platform-tools can behave differently: adb 34.0.1 showed `authorizing` → `offline`; 35.0.2 empty; 37.0.3 (installed) `offline` until authorization/USB reset. Kill stray adb servers first: MuMu Player's `adb.exe` (34.0.1) and scrcpy's (35.0.2) may exist on PATH-like folders; `Get-Process adb | Select Id,Path`; `adb kill-server`; check `$env:TEMP\adb.log` for server logs.
- `ADB_LIBUSB=1` forces the libusb backend (logs `usb_libusb.cpp`), default on Windows 37.x is the in-house WinUSB backend (`windows.cpp`, `adb_usb_connection.cpp`). `ADB_TRACE=usb` + `adb -P 5099 nodaemon server` gives detailed traces.
- MTP/WPD "正在连接设备…" in Explorer (ProblemCode 10, `WUDFWpdMtp`) is a separate Windows MTP quirk — ignore; adb still works once the ADB interface is right.

### A3. `(no serial number) offline` and mid-transfer drops

Seen after the phone was connected through a USB hub chain (`USB\VID_174C&PID_2074` ASMedia hub on Intel xHCI). Symptoms: `adb devices` → `(no serial number) offline`; trace: `Failed to get BOS header / string descriptor … Error [31]`; a 1.6 GB `adb install` hangs > 10 min; `adb shell` commands hang. It can come back after replugging.

Playbook:
1. Kill adb (`Get-Process adb | Stop-Process -Force`), unplug/replug **both ends**, preferable a rear native port (no hub/dock), keep phone unlocked, Allow debugging again.
2. Restart server: `adb kill-server; adb start-server; adb devices -l` → expect `QV7701AVJ7 device product:XQ-DQ72 model:XQ_DQ72 device:XQ-DQ72`.
3. `pnputil /restart-device "USB\VID_0FCE&PID_520D\QV7701AVJ7"` needs an **elevated** shell (our session was medium-IL, denied); don't rely on it.
4. Wireless debugging as the robust fallback (same Wi-Fi): phone Settings → Developer options → Wireless debugging → "Pair device with pairing code" → `adb pair <ip:port> <6-digit code>` then `adb connect <ip:port2>` (the port on the Wireless debugging screen). Works even if USB is hopeless; 1.6 GB install takes 1–3 min over Wi-Fi 6.

Install timing: `adb install -r Shanwen.apk` (1.62 GB) ≈ 57–72 s when healthy ("Performing Streamed Install / Success"); `-g` also grants runtime permissions (storage). `adb install -r` keeps app data (no re-extraction); uninstall/`pm clear` resets.

## B. On-device evidence from the wrapper APK

Debug build is debuggable ⇒ **`run-as com.winlator`** lets you read/write the app's private dir as the app uid (no root needed).

```powershell
$adb = "...\platform-tools\adb.exe"
& $adb shell "dumpsys window | grep mCurrentFocus"              # MainActivity / XServerDisplayActivity / ShanwenKeysActivity / ControlsEditorActivity
& $adb shell "ps -A -o PID,PPID,RSS,NAME | grep -iE 'com.winlator|wine|box64|explorer|Shanwen|services'"
& $adb shell run-as com.winlator ls -la files files/rootfs files/profiles
& $adb shell run-as com.winlator cat shared_prefs/com.winlator_preferences.xml
& $adb shell run-as com.winlator cat files/rootfs/home/xuser-1/.container
& $adb shell 'run-as com.winlator sh -c "cat files/rootfs/home/xuser-1/.wine/drive_c/users/xuser/Desktop/*.desktop"'
& $adb logcat -d -v time --pid=$((& $adb shell pidof com.winlator).Trim())   # (PowerShell: $pid is reserved; use variable name $ap)
```

- **Screenshots**: `& $adb shell screencap -p /sdcard/x.png; & $adb pull /sdcard/x.png $env:TEMP\x.png; & $adb shell rm /sdcard/x.png`. Do **not** use `adb exec-out screencap -p > file.png` in PowerShell — redirection corrupts binary (produces an unreadable/oversized file). Downscale with `System.Drawing` (`HighQualityBicubic`) before viewing; 2560×1096 raw ≈ 2–3 MB.
- **Brightness sampling** for flicker: load bitmap, sample every 120 px, mean RGB; run 6–8 shots ~0.3–0.5 s apart. Full-black frames give 0; blinking game UI gives small swings only.
- **Silent exceptions** (the "Starting up..." hang): the setup thread dies inside an `Executor` FutureTask/`ProcessHelper.exec` catch; logcat shows nothing. Trigger a Java thread dump with signal 3:
  ```
  & $adb shell 'run-as com.winlator kill -3 <app_pid>'
  & $adb shell echo --- ; & $adb bugreport $env:TEMP\bugreport.zip       # ~18 MB, ~30-60 s
  # unzip: FS/data/anr/trace_00  ← contains all thread stacks (main, GLThread, pool-N-thread-1, ...)
  ```
  `trace_00` is also visible in logcat as "Wrote stack traces to tombstoned / trace_00". `debuggerd -b <pid>` on a retail phone returns "root is required".
- **On-device config experiments without rebuilding**: force-stop app, pull/edit/push text files through `/data/local/tmp`:
  ```
  adb push local.json /data/local/tmp/x.json
  adb shell "run-as com.winlator sh -c 'cat /data/local/tmp/x.json > files/rootfs/home/xuser-1/.container'"
  ```
  Edit container/shortcut/prefs this way (force-stop first; SharedPreferences are cached in memory; profile JSON and `.container` are read on activity start).
- **Input injection for tests**: `adb shell input tap x y` (physical pixels 0..2559/0..1095); with `move_cursor_to_touchpoint=true` a tap also moves the cursor to that point. `input swipe x1 y1 x2 y2 ms` for scrolling lists.
- `adb logcat -c` before each launch to isolate logs; filter for `ShanwenSetup`, `WinlatorExec`, `FATAL`, `AndroidRuntime`.
- **Checking what version is installed**: `adb shell dumpsys package com.winlator | grep -E 'lastUpdateTime|versionName|firstInstallTime'`.
- Phone storage: `adb shell "df -h /data | tail -1"`.

## C. Git/remote notes from the same environment

- GitHub via SSH (`git@github.com:…`) works directly when key auth is set up; HTTPS API/clone is reachable via local proxy `127.0.0.1:7897` (`curl -x http://127.0.0.1:7897`). `git ls-remote` on an empty repo exits 0 with no output.
- `ssh -T git@github.com` prints "Hi <user>! You've successfully authenticated…" and exits non-zero/empty in some shells — the message is what matters.
