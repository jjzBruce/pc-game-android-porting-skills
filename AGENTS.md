# AGENTS.md

This repository ships an AI-agent skill for porting Windows PC games to Android single APKs.

**Skill entry point:** [`.opencode/skills/pc-game-to-android-winlator/SKILL.md`](.opencode/skills/pc-game-to-android-winlator/SKILL.md)

Read that file when the user asks to:
- port / package a Windows PC game (Unity IL2CPP, DirectX, RPG Maker MV/MZ, NW.js, …) to a single self-contained Android APK, or
- debug such a wrapper APK (stuck on "Starting up..." / loading screen, black flicker, adb device not detected, touch / key-mapping problems).

The skill uses progressive disclosure: `SKILL.md` has the route picker, workflow and symptom table; detailed steps are in `references/`, copy-paste code in `templates/`, and helper scripts in `scripts/` (paths relative to the skill directory).

Also compatible with OpenCode (`.opencode/skills/`) and Claude Code (`.claude/skills/`).
