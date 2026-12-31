# pc-game-android-porting-skills

An [OpenCode](https://opencode.ai) skill that ports a Windows PC game into a **single self-contained Android APK** running on a customized [Winlator](https://github.com/brunodev85/winlator-app) 11.x container (Wine + Box64 + Turnip + DXVK): first-launch auto-provisioning, touch-as-mouse controls, a gamepad-style overlay with an in-app key-mapping page, and adb-based on-device debugging.

Built for personal sideloading on your own phone. No game assets are included in this repository.

**License:** [MIT](LICENSE)

## Quick start

- Put this repository in your OpenCode project (or clone it anywhere). OpenCode automatically discovers `.opencode/skills/pc-game-to-android-winlator/SKILL.md`; alternatively add the directory to the `skills` array in `opencode.json`.
- Trigger it by describing the task, e.g. *"port this PC game to a single Android APK"* / *"package <game> with Winlator for my Snapdragon phone"*. The agent follows the 8-phase workflow in `SKILL.md` and loads details from `references/` on demand.

## Skill interface

| Item | Value |
|---|---|
| Skill id | `pc-game-to-android-winlator` |
| When it triggers | Porting a Windows game (Unity IL2CPP / DirectX, mouse+keyboard) to one APK; or debugging a Winlator wrapper APK (stuck on "Starting up...", black flicker, adb device not detected, touch/key mapping) |
| Inputs | Game directory; target phone/SoC; app name & icon; optional key-mapping requirements |
| Outputs | Signed + aligned single APK, APK check report, on-device screenshot verification, install guide; modified Winlator source kept locally (GPLv3) |
| Hard constraints | `applicationId` must stay `com.winlator`; `assets/game.zip` must be STORED and 4-byte aligned; APK < 4 GB; phone needs ≥ 10 GB free |
| Phases | Recon → payload → toolchain → customize Winlator → sign/verify → install/first run → graphics tuning → touch & mapping → device debugging |

## Script & template interfaces

| File | Usage |
|---|---|
| `templates/make_payload.py` | `python make_payload.py <game_dir> <out_zip> [--level 6] [--force]` — builds `game.zip` (ZIP_DEFLATED, Zip64 off) and prints the uncompressed byte total for the progress bar |
| `scripts/curl_dl.py` | `python curl_dl.py <url> <out_path> [stall_seconds=180]` — Windows proxy aware, resumable (`curl -C -`), logs progress, stops on stalled transfers |
| `scripts/check_apk.py` | `python check_apk.py <apk> [--build-tools DIR] [--asset assets/game.zip]` — size/SHA-256, apksigner verify, zipalign check, aapt2 badging, package-id warning, payload STORED + 4-byte alignment; prints `PASS`/`FAIL` |
| `templates/ShanwenSetup.java` | First-launch provisioning: extract rootfs, create tuned container, unzip game, write shortcut + touch profile, versioned migrations on update |
| `templates/ShanwenKeysActivity.java` | In-app key-mapping page: remap any button, add/delete keys, restore defaults, open the visual layout editor, hot-reload |
| `templates/patch_snippets.md`, `templates/init.gradle`, `templates/gradle.properties` | Exact Winlator source patches (build.gradle, manifest, MainActivity, floating buttons, editor exit button, …) and CN mirror configuration |

## Repository layout

```
.opencode/skills/pc-game-to-android-winlator/
├── SKILL.md                  # entry point: workflow, hard rules, symptom → fix table
├── references/
│   ├── 01-game-recon-and-payload.md
│   ├── 02-winlator-build.md          # includes the com.winlator package-id trap
│   ├── 03-auto-provisioning.md
│   ├── 04-graphics-runtime-tuning.md # includes the Adreno/Turnip flicker fix
│   ├── 05-touch-controls-mapping.md
│   ├── 06-adb-debugging-windows.md
│   └── case-study-shanwen.md         # real end-to-end port with numbers
├── templates/  (java, python, gradle, markdown snippets)
└── scripts/    (curl_dl.py, check_apk.py)
LICENSE
```

## Notes

- Winlator is GPLv3; game copyrights belong to their owners. Use only with games you own, on devices you own.
- Skill contents © 2026 jjzBruce, MIT licensed.
