# 01 · Game recon & single-APK payload

Goal: quickly characterise the PC game, decide whether one APK is feasible, and build `assets/game.zip` in a form Android can stream-extract.

## 1. Recon checklist (read-only, minutes)

Run on the game folder (e.g. `D:\Game\<Title>`):

```powershell
# size & file count
$f = Get-ChildItem -Recurse -File; ($f | Measure-Object Length -Sum).Sum / 1GB; $f.Count
# top-level layout
Get-ChildItem | Select Name,Length
# engine fingerprints
Get-ChildItem -Recurse -Include *.exe,*.dll,*.json,*.info | Select FullName,Length
```

Record:

| Question | How to answer | Why it matters |
|---|---|---|
| Engine | `*_Data/`, `UnityPlayer.dll`, `GameAssembly.dll`, `*_Data/il2cpp_data/Metadata/global-metadata.dat`, `app.info` ⇒ **Unity IL2CPP**; `renpy/`, `www/` ⇒ Ren'Py; Godot `.pck` ⇒ Godot; `*.exe + d3dcompiler_47.dll` ⇒ generic DX | Predicts API path, runtime flags, input model |
| Architecture | x64 (`GameAssembly.dll`/`UnityPlayer.dll` 64-bit PE) | Box64 preset/args, Wine arch |
| DirectX level | presence of `D3D12Core.dll`, `dxgi.dll`, game settings; Unity default = D3D11 unless forced | DXVK (d3d9/10/11) vs VKD3D (d3d12); default DXVK is right for Unity |
| DRM / Steam | `steam_api64.dll`, `steam_api64.dll.bak`, `steam_settings/`, `steam_appid.txt`, `.url` from repack | Offline Steam emu works under Wine; no extra steps |
| Input model | narrative/point-and-click ⇒ mostly left click; check for run key (Shift), switch keys (Q/E), F5/F9 | Drives overlay defaults |
| Save location | `%USERPROFILE%\AppData\LocalLow\<Company>\<Game>` or `*_Data` | Lives inside container drive_c, persists with app |

Example (Shanwen): Unity `6000.2.14f1`, IL2CPP x64, `GameAssembly.dll` 50.3 MB, `global-metadata.dat` 11.4 MB, `UnityPlayer.dll` 34 MB, `Shanwen.exe` 667 KB, `D3D12Core.dll`, `steam_settings/`; 148 files, 4.69 GiB.

## 2. Single-APK feasibility math

- Android APK is a ZIP; ZIP32 limit = 4 GB total file size (entries may use Zip64 only if the installer supports it — do not rely on it; keep the outer APK < 4 GB, ideally < 2.5 GB for installer sanity).
- Game must sit **inside the APK uncompressed** (`STORED`) because first-launch extraction uses `AssetManager.openFd()` → `AssetFileDescriptor.createInputStream()`, which requires an uncompressed, aligned asset. (A compressed asset would have to be inflated through `AssetManager.open()` and >2 GB streams are risky/slow.)
- So the size budget is: `APK ≈ base app (~150 MB) + compressed_game_zip + margin`.
- Measure: compress the folder with Deflate level 6 (see `templates/make_payload.py`) or estimate from asset compressibility. Real example: 4.69 GiB → 1.54 GB (`1,540,636,532` bytes, 32.8 %) ⇒ APK 1.62 GB. Comfortable.
- If compressed game zip > ~3.2 GB → APK still under 4 GB but installer/extraction is risky; > 3.6 GB → not viable as one APK; tell the user and propose alternatives (split payload as OBB-like zip downloaded/sideloaded to Download folder, or trimmed asset pack).
- Phone storage: APK (~1.6 GB) + installed copy (~1.6 GB while installing) + extracted game (~5 GB) + rootfs (~1.5 GB) ⇒ recommend **≥ 10 GB free**. Check inside the game dir if `.resS` files dominate (they compress well: 4.69 GiB of assets → 1.43 GiB zip).

## 3. Build `payload/game.zip`

Use `templates/make_payload.py` (CLI: `python make_payload.py <game_dir> <out_zip>`). Key requirements:

- `zipfile.ZipFile(out, "w", compression=ZIP_DEFLATED, compresslevel=6, allowZip64=False)`
- Entries are **relative to the game root** (game exe at zip root: `Game.exe`, `Game_Data/...`), `/` separators, no drive letters, no `..`.
- Write large files first (nice progress and avoids fragmented small writes), no data descriptors needed (Python `z.write` writes sizes in local headers; flags seen `{0, 2048}` only for UTF-8 names, no flag bit 3). Java `ZipInputStream` copes with data descriptors too, but local headers must exist in order — do **not** create the payload with tools that produce ZIP64 extra fields or weird streaming output.
- Verify after build:

```python
import zipfile, struct
z = zipfile.ZipFile("payload/game.zip")
print(len(z.namelist()), sum(i.file_size for i in z.infolist())/2**30)   # 148, 4.686 GiB
print([i.filename for i in z.infolist() if i.filename.lower().endswith("game.exe")])
f = open("payload/game.zip","rb")
flags=set(); methods=set(); dd=0
for i in z.infolist():
    f.seek(i.header_offset); h=struct.unpack("<IHHHHHIIIHH", f.read(30))
    flags.add(h[2]); methods.add(h[3]); dd += bool(h[2] & 8)
print("flags",flags,"methods",methods,"data-descriptors",dd)   # {0, 2048} {8} 0
```

- Record `GAME_UNCOMPRESSED_BYTES` (exact sum) as a constant in the provisioning code for progress %.
- The payload zip is **not** committed to git; it lives in the working folder (`payload/`) and is excluded via `.gitignore` in the port workspace.

## 4. Assets needed from the game

- **Icon**: `System.Drawing.Icon.ExtractAssociatedIcon("Game.exe").ToBitmap()` gives a small (often 32×32) icon → save PNG (`assets/game_icon.png`), upscale to 432×432 with `HighQualityBicubic` for the APK launcher icon (`res/drawable/game_icon.png`). Keep the small one for the in-container shortcut icon if desired.
- **Names**: app label (Chinese OK — see UTF-8 javac note), shortcut name, export dir under `drive_c`, profile name.
- **Launch args**: start with `-force-gfx-direct` for Unity (Winlator README tip), adjust later.

## 5. What can go wrong at this phase

- Game folder contains a second copy or redistributables (`_CommonRedist`, DirectX setup) → exclude or keep (they cost space only); do not exclude DLLs needed by the game (`baselib.dll`, `D3D12/`).
- Repack `.url` files with Chinese names → zip must store UTF-8 names (Python sets flag 0x800 automatically); Java `ZipInputStream` on Android decodes UTF-8 names fine.
- Game uses a launcher exe that spawns the real exe → inspect; point the shortcut at the real exe if launcher is just a config dialog.
- Path with spaces in exe name → `ShortcutCreator.buildDesktopEntry` escapes spaces as `\ `; prefer the actual exe path and let Winlator handle quoting (test via `Get-Content` of the `.desktop` file on device).
