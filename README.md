# pc-game-android-porting-skills

Reusable [OpenCode](https://opencode.ai) skills for porting Windows PC games to Android as a **single self-contained APK** running on a customized [Winlator](https://github.com/brunodev85/winlator-app) (Wine + Box64 + Turnip + DXVK) container.

## Skills

| Skill | What it covers |
|---|---|
| [`pc-game-to-android-winlator`](.opencode/skills/pc-game-to-android-winlator/SKILL.md) | Recon & single-APK feasibility → payload build → toolchain on CN mirrors → Winlator customization → first-launch auto-provisioning → Unity/Box64/Turnip/DXVK tuning → touch controls & in-app key mapping page → Windows/Sony ADB debugging → on-device evidence gathering |

## Layout

```
.opencode/skills/pc-game-to-android-winlator/
├── SKILL.md                  # entry point: workflow, hard rules, symptom table
├── references/
│   ├── 01-game-recon-and-payload.md
│   ├── 02-winlator-build.md
│   ├── 03-auto-provisioning.md
│   ├── 04-graphics-runtime-tuning.md
│   ├── 05-touch-controls-mapping.md
│   ├── 06-adb-debugging-windows.md
│   └── case-study-shanwen.md
├── templates/
│   ├── make_payload.py
│   ├── ShanwenSetup.java
│   ├── ShanwenKeysActivity.java
│   ├── patch_snippets.md
│   ├── init.gradle
│   └── gradle.properties
└── scripts/
    ├── curl_dl.py
    └── check_apk.py
```

OpenCode discovers project skills under `.opencode/skills/<skill-id>/SKILL.md` automatically (or point to a directory with the `skills` array in `opencode.json`).

## Provenance

Distilled from a real end-to-end port (Unity 6 IL2CPP x64 narrative game → Sony Xperia 1 V / Snapdragon 8 Gen 2 / Adreno 740 / Android 15, one 1.62 GB APK). See `references/case-study-shanwen.md` for the full case study with numbers, timings and the debugging trail.

## Scope / ethics

- For personal sideloading of games you own on devices you own.
- Winlator is GPLv3: keep the modified Winlator source available if you distribute anything.
- The skill never bundles game assets; payloads are built locally from the user's own copy. `templates/ShanwenSetup.java` and `templates/ShanwenKeysActivity.java` are reference implementations — rename the "Shanwen" identifiers when reusing for another title.
