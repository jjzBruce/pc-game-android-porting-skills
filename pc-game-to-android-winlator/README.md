# pc-game-to-android-winlator

**Port Windows PC games to Android as single self-contained APKs** — an AI-agent skill (`SKILL.md` format) for two proven routes. Works with OpenCode, Claude Code, or any AI agent that can read files and run commands (see [Platform compatibility](#platform-compatibility)):

1. **Winlator container route** — Unity IL2CPP / DirectX x64 games packaged on a customized [Winlator](https://github.com/brunodev85/winlator-app) 11.x container (Wine + Box64 + Turnip + DXVK), with first-launch auto-provisioning, touch-as-mouse controls (tap / hold-drag / right-click), a gamepad-style overlay, an in-app key-mapping page and adb-based debugging.
2. **Native WebView route** — NW.js / RPG Maker MV/MZ HTML5 games (`www/`, `rpg_core.js`, `*.rpgmvp`) wrapped in a tiny Android WebView APK: native Chromium speed, instant start, no Wine/Box64, virtual gamepad + key mapping.

Built for personal sideloading on your own Snapdragon/Adreno phone (verified on Sony Xperia 1 V, Android 15). No game assets are included in this repository.

**License:** [MIT](LICENSE)

## Keywords

`AI agent skill` · `Agent Skills` · `SKILL.md` · `Android game porting` · `PC game to Android` · `Winlator` · `Wine` · `Box64` · `Turnip` · `DXVK` · `Unity IL2CPP` · `single APK` · `self-contained APK` · `APK wrapper` · `RPG Maker MV` · `RPG Maker MZ` · `NW.js` · `WebView` · `HTML5 game Android` · `gamepad overlay` · `touch controls` · `key mapping` · `adb` · `Sony Xperia` · `Snapdragon` · `Adreno` · `sideload`

## Quick start

This repository **is** the skill folder: clone it and use `pc-game-to-android-winlator/SKILL.md` as the entry point. Install it into whatever location your AI tool scans for skills:

- **OpenCode** — copy/symlink the `pc-game-to-android-winlator` folder into your project's skills directory (project or global), or add that folder to the `skills` array in `opencode.json`.
- **Claude Code** — copy/symlink it to `.claude/skills/pc-game-to-android-winlator/`.
- **AGENTS.md-aware agents** (Codex, etc.) — point the agent at `pc-game-to-android-winlator/AGENTS.md`.
- **Other agents / IDEs** (Cursor, Windsurf, Copilot, Gemini CLI, self-hosted agents, …) — reference `pc-game-to-android-winlator/SKILL.md` from the tool's rules file (`.cursorrules`, `.windsurfrules`, `GEMINI.md`, …) or paste it as context.
- **Chat AI without file access** — paste `SKILL.md`; copy the referenced template/script files manually when needed.

Trigger it by describing the task, e.g. *"port this PC game to a single Android APK"* / *"把这个 PC 游戏移植成单 APK 安卓版"*. The agent picks the route from `SKILL.md` and loads details from `references/` on demand.

## Platform compatibility

| Platform | How to load the skill |
|---|---|
| OpenCode | put the `pc-game-to-android-winlator` folder in a project/global skills directory OpenCode scans, or add its path to `"skills"` in `opencode.json` |
| Claude Code | project `.claude/skills/pc-game-to-android-winlator/` |
| Codex / AGENTS.md-aware agents | read `AGENTS.md` in this folder, which points to `SKILL.md` |
| Cursor / Windsurf / Copilot / Gemini CLI etc. | reference `SKILL.md` from the tool's rules file or attach it as context |
| Any chat AI without file access | paste `SKILL.md`; copy the referenced template/script files manually |

The content is tool-agnostic: Markdown instructions + code templates + Python/Gradle helpers; only the discovery path differs per platform.

## Skill interface

| Item | Value |
|---|---|
| Skill id | `pc-game-to-android-winlator` |
| When it triggers | Porting a Windows game to one Android APK (Unity IL2CPP / DirectX via Winlator, or NW.js / RPG Maker MV via WebView); or debugging a wrapper APK (stuck on "Starting up..." / loading screen, black flicker, adb device not detected, touch or key-mapping problems) |
| Inputs | Game directory; target phone/SoC; app name & icon; optional key-mapping requirements |
| Outputs | Signed + aligned single APK per game, APK check report, on-device screenshot verification, install guide; modified Winlator source kept locally (GPLv3) |
| Hard constraints | Winlator route: `applicationId` must stay `com.winlator`, `assets/game.zip` STORED + 4-byte aligned, APK < 4 GB. WebView route: keep Android mobile UA (MV stretch), case-insensitive static file resolution, patch `main.js` / `KJ_Ignore.js` |
| Phases | Recon → payload → toolchain → customize Winlator or WebView wrapper → sign/verify → install/first run → graphics/runtime tuning → touch & mapping → device debugging |

## Script & template interfaces

| File | Usage |
|---|---|
| `templates/make_payload.py` | `python make_payload.py <game_dir> <out_zip> [--level 6] [--force]` — Winlator/Unity payload `game.zip` (ZIP_DEFLATED, Zip64 off) + uncompressed byte total |
| `templates/make_rpg_payload.py` | `python make_rpg_payload.py <yanhuo\|sanfu> <www_dir> <out_zip>` — RPG Maker MV payload: excludes `save/`, patches viewport meta, injects `window.__mvKey` + `nw` stub, fixes `main.js` (Firework), re-enables touch (`KJ_Ignore.js`) |
| `scripts/curl_dl.py` | `python curl_dl.py <url> <out_path> [stall_seconds=180]` — Windows proxy aware, resumable downloader with stall detection |
| `scripts/check_apk.py` | `python check_apk.py <apk> [--build-tools DIR] [--asset assets/game.zip]` — size/SHA-256, apksigner verify, zipalign check, aapt2 badging, payload STORED + 4-byte alignment → `PASS`/`FAIL` |
| `templates/ShanwenSetup.java` | Winlator route: first-launch provisioning (rootfs, tuned container, unzip game, shortcut + touch profile, versioned migrations) |
| `templates/ShanwenKeysActivity.java` | Winlator route: in-app key-mapping page (remap, add/delete keys, restore defaults, layout editor, hot reload) |
| `templates/patch_snippets.md`, `templates/init.gradle`, `templates/gradle.properties` | Winlator source patches (build.gradle, manifest, MainActivity, floating buttons, editor exit button, touch fixes, ProcessHelper logging) + CN mirror config |
| `templates/rpgmv-MainActivity.java`, `templates/rpgmv-app-build.gradle`, `templates/rpgmv-wrapper-gradle.properties` | WebView route: complete wrapper activity (extractor, virtual-origin server with Range + case-insensitive paths, overlay gamepad, mapping panel) and multi-flavor Gradle build |

## Repository layout

```
pc-game-to-android-winlator/          # the skill folder (this repo's single top-level folder)
├── AGENTS.md                 # pointer for AGENTS.md-aware agents
├── LICENSE                   # MIT
├── README.md                 # this file
├── SKILL.md                  # entry point: route picker, workflow, hard rules, symptom → fix table
├── references/
│   ├── 01-game-recon-and-payload.md
│   ├── 02-winlator-build.md          # includes the com.winlator package-id trap
│   ├── 03-auto-provisioning.md
│   ├── 04-graphics-runtime-tuning.md # includes the Adreno/Turnip flicker fix
│   ├── 05-touch-controls-mapping.md
│   ├── 06-adb-debugging-windows.md
│   ├── 07-rpgmaker-mv-webview.md     # NW.js / RPG Maker MV → WebView wrapper route
│   └── case-study-shanwen.md         # real end-to-end ports with numbers (山闻, 烟火, 三伏)
├── templates/  (java, python, gradle, markdown snippets)
└── scripts/    (curl_dl.py, check_apk.py)
```

## Notes

- Winlator is GPLv3; game copyrights belong to their owners. Use only with games you own, on devices you own.
- Skill contents © 2026 jjzBruce, MIT licensed.
