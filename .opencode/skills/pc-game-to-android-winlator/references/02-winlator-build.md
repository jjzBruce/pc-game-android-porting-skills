# 02 · Winlator build, toolchain, signing & the package-id trap

## 1. Prerequisites (all fast from CN; only GitHub is slow)

| Component | Where to get it (fast) | Notes |
|---|---|---|
| JDK 17 | already installed (`D:\Program Files\Java\jdk-17`) | Gradle 8.14.5 requires 17+ |
| Gradle 8.14.5 | `https://mirrors.huaweicloud.com/gradle/gradle-8.14.5-bin.zip` (138 MB) | project wrapper wants 8.14.5; do not use cached Gradle 9.x |
| Android cmdline-tools | `https://dl.google.com/android/repository/commandlinetools-win-17093898_latest.zip` (~141 MB) | extract to `tools/android-sdk/cmdline-tools/latest` |
| SDK packages | `sdkmanager.bat "platform-tools" "build-tools/35.0.0" "platforms/android-35" "cmake/3.22.1"` | **new CLI uses slash syntax** (`platforms/android-35`), semicolon syntax fails; feed `y` for licenses via stdin |
| NDK r24 | `https://dl.google.com/android/repository/android-ndk-r24-windows.zip` (663 MB) | extract so that `<sdk>/ndk/24.0.8215888/ndk-build.cmd` exists (strip top folder `android-ndk-r24`) |
| Winlator app source | `https://codeload.github.com/brunodev85/winlator-app/tar.gz/refs/heads/main` (~147 MB) | slow on GitHub; use proxy or let user download. Extract with strip-1 (`winlator-app-main/`) |
| Maven deps | Aliyun `https://maven.aliyun.com/repository/google` + `/public`, Tencent mirror | `templates/init.gradle` wires `gradle.beforeSettings` pluginManagement + allprojects repositories |

Download helper: `scripts/curl_dl.py <url> <out> [stall_sec]` — reads the Windows proxy (`ProxyEnable/ProxyServer`), uses `curl -C -`, logs progress every 10 s, kills after `stall_sec` without growth. Measured: GitHub via proxy `127.0.0.1:7897` ≈ 130–200 KB/s (tarball 950 s); direct ≈ 20 KB/s. Gradle/NDK/Google ≈ fast direct.

`sdkmanager` needs the JDK: `JAVA_HOME=D:\Program Files\Java\jdk-17`.

## 2. Project facts (winlator-app main @ 2025)

- AGP `8.4.2`, Gradle `8.14.5`, `compileSdk 35`, `minSdkVersion 26`, `targetSdkVersion 28`, `versionCode 34`, `versionName "11.3"`, NDK `24.0.8215888`, CMake `3.22.1`, `applicationId 'com.winlator'`, `namespace 'com.winlator'`.
- Assets already contain everything needed at runtime: `rootfs.tzst` (62 MB), `container_pattern.tzst`, `box64/box64-0.4.4.tzst`, `graphics_driver/turnip-26.2.0.tzst`, `zink`, `virgl`, `vortek`, `gladio`, `dxwrapper/dxvk-2.4.1.tzst` etc. No separate `wine_addons` MSIs needed.
- Build split: pure Java (`:app:compileDebugJavaWithJavac`) + C/C++ (`:app:externalNativeBuildDebug`, ~25 k lines of CMake, warnings only) both succeed with the stock source once `buildToolsVersion` is fixed.

## 3. Required build patches (see `templates/patch_snippets.md` for exact text)

`app/build.gradle`:
- `buildToolsVersion '35.0.0'` — AGP 8.4.2 otherwise asks for Build Tools 34.0.0 (not installed).
- `androidResources { noCompress += ['game.zip', 'zip'] }` — keep payload STORED.
- `signingConfigs { shanwen { storeFile ...; storePassword ...; keyAlias ...; keyPassword ... } }` and `signingConfig signingConfigs.shanwen` in `buildTypes.debug` — build a signed debug APK directly (debug is debuggable ⇒ `run-as` works on device for debugging, `minifyEnabled` is ignored for debug).
- `tasks.withType(JavaCompile) { options.encoding = 'UTF-8' }` — otherwise Chinese string literals in our class break compilation on GBK Windows console (javac error messages will look garbled; the class just fails on non-ASCII or mis-encodes).
- Do NOT change `applicationId`.

`app/src/main/AndroidManifest.xml`:
- `android:icon="@drawable/game_icon"`, `android:label="@string/app_name"`; `strings.xml` `app_name` → game name (e.g. 山闻).
- `android:requestLegacyExternalStorage="true"` on `<application>` (helps storage permission path with targetSdk 28 on Android 11+).
- Keep `android:authorities="com.winlator.FileProvider"`.
- Register new activity `com.winlator.ShanwenKeysActivity` (`exported=false`, `theme=@style/AppThemeDark`, `screenOrientation=sensorLandscape`, configChanges).

`AppUtils.java`: keep `INTERNAL_STORAGE = "/data/data/com.winlator/storage"`.

`ProcessHelper.java`: catch block in `exec(...)` → `catch (Exception e) { android.util.Log.e("WinlatorExec", "exec failed: " + command, e); }`.

`gradle.properties` (project): `org.gradle.jvmargs=-Xmx4096m -Dfile.encoding=UTF-8`, `org.gradle.caching=true`, the stock androidX flags, `android.builder.sdkDownload=false`.
`local.properties`: `sdk.dir=D:\\...\\tools\\android-sdk`.

## 4. THE package-id trap (why you must keep `com.winlator`)

Evidence (read-only inspection of assets):

```
rootfs.tzst     ./usr/lib/libc.so.6        PT_INTERP = /data/data/com.winlator/files/rootfs/lib/ld-linux-aarch64.so.1
                ./usr/bin/locale, localedef, getconf/*  → same interpreter
box64-0.4.4.tzst ./usr/local/bin/box64      PT_INTERP = /data/data/com.winlator/files/rootfs/lib/ld-linux-aarch64.so.1
rootfs_patches   ./usr/local/bin/winpreexec PT_INTERP = /lib64/ld-linux-x86-64.so.2  (x86_64, runs under box64)
opt/wine/bin/*   x86_64, PT_INTERP = /lib64/ld-linux-x86-64.so.2
```

Inspect an ELF interpreter without readelf:

```python
import struct, tarfile
tf = tarfile.open("assets/box64/box64-0.4.4.tzst", "r:zst")   # Python 3.14 compression.zstd
data = tf.extractfile("./usr/local/bin/box64").read()
phoff, phentsize, phnum = struct.unpack_from("<Q", data, 32)[0], struct.unpack_from("<H", data, 54)[0], struct.unpack_from("<H", data, 56)[0]
for i in range(phnum):
    p_type, _, p_offset, _, _, p_filesz, _, _ = struct.unpack_from("<IIQQQQQQ", data, phoff + i*phentsize)
    if p_type == 3: print("PT_INTERP:", data[p_offset:p_offset+p_filesz].split(b"\0")[0])
```

Symptom if `applicationId` is changed (we tried `com.shanwen.wrapper`): app data lands in `/data/data/com.shanwen.wrapper/files/rootfs`, the interpreter path above doesn't exist ⇒ any `ProcessBuilder.start()` on box64 throws `IOException: error=2, No such file or directory`; `ProcessHelper.exec()` catches `Exception` and returns `pid=-1`; the environment thread dies; `XServerDisplayActivity` stays forever on the "Starting up..." preloader with **zero logcat output** and no wine processes. On a retail phone you cannot create `/data/data/com.winlator` as a symlink (no root).

Keep branding in `android:label` + icon; the package id stays `com.winlator`. (If a distinct id is mandatory, you would have to binary-patch every aarch64 ELF's PT_INTERP — not worth it.)

## 5. Build, align, sign, verify

```powershell
# 1) build (incremental ~30-60 s, full first build ~2 min; outputs ~1.6 GB APK)
$env:WATCH_LOG="...\logs\assemble.log"
python watchdog.py <outputs_dir> 300 cmd /c "gradle.bat -I init.gradle -p winlator-src :app:assembleDebug --no-daemon --console=plain"
# output: winlator-src/app/build/outputs/apk/debug/app-debug.apk

# 2) align then re-sign (zipalign invalidates the AGP signature)
$bt="...\tools\android-sdk\build-tools\35.0.0"
& "$bt\zipalign.exe" -p -f 4 app-debug.apk aligned.apk
& "$bt\apksigner.bat" sign --ks shanwen.jks --ks-key-alias shanwen `
    --ks-pass pass:shanwen2026 --key-pass pass:shanwen2026 `
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true `
    --out ..\..\..\Shanwen.apk aligned.apk

# 3) verify
& "$bt\apksigner.bat" verify --verbose Shanwen.apk      # v2/v3 true (v1 may report false when minSdk>=24; OK)
& "$bt\zipalign.exe" -c -p 4 Shanwen.apk                # "Verification succesful"
& "$bt\aapt2.exe" dump badging Shanwen.apk | findstr "package: application-label:"
```

`scripts/check_apk.py <apk> <build-tools-dir>` automates the above plus the `assets/game.zip` STORED + `data offset % 4 == 0` check.

Keystore (self-signed, keep it — same key required for `adb install -r` updates):

```powershell
keytool -genkeypair -keystore shanwen.jks -alias shanwen -keyalg RSA -keysize 2048 -validity 10000 `
  -storepass shanwen2026 -keypass shanwen2026 -dname "CN=Personal, OU=Personal, O=Personal, L=Local, ST=Local, C=CN"
```

Notes:
- `zipalign` aligns `assets/game.zip` data start to 4 bytes (`-p` also page-aligns `.so`); check with local-header parsing, not Python's `ZipInfo.extra` (local extra length differs from central). Example: `game.zip` data offset `32881428` (mod 4 = 0).
- `assembleDebug` re-runs packaging of the 1.43 GB asset every time (~25-35 s of the build) — expected.
- Source lives on a disk with ≥ 15 GB free (source ~1 GB, build outputs ~5 GB, aligned copies ~1.7 GB each; delete `tools/build/aligned*.apk` after signing).

## 6. Reproducible error messages seen

| Error | Fix |
|---|---|
| `Failed to find Build Tools revision 34.0.0` | add `buildToolsVersion '35.0.0'` |
| `Could not get unknown property 'compileJava'` | use `tasks.withType(JavaCompile) { options.encoding = 'UTF-8' }` |
| javac "找不到符号 AppUtils" in our class | missing import (UTF-8 encoding issue hides real message; fix encoding first) |
| `Package … is not a valid zip` during AGP | no; use `--no-daemon` and enough RAM (`-Xmx4096m`) |
| `assembleDebug` "BUILD FAILED" with garbled Chinese | console codepage GBK; inspect `logs/assemble.log`, output is UTF-8 |
