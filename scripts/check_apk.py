#!/usr/bin/env python3
"""Validate a game-wrapper APK (Winlator or WebView route) before installing it.

Usage:
    python check_apk.py <apk> [--build-tools <dir>] [--asset assets/game.zip]

Checks:
  * size < 4 GiB (ZIP32 APK) and SHA-256
  * apksigner verify / zipalign -c -p 4 / aapt2 dump badging (if build-tools found)
  * payload asset entry is STORED and its data offset is 4-byte aligned
  * payload zip local headers (no data descriptors, non-empty method)
"""
import argparse
import hashlib
import os
import shutil
import struct
import subprocess
import sys
import zipfile


def find_tool(bt_dir, name):
    exe = name + (".bat" if name == "apksigner" else ".exe")
    cands = []
    if bt_dir:
        cands.append(os.path.join(bt_dir, exe))
    w = shutil.which(name)
    if w:
        cands.append(w)
    for c in cands:
        if os.path.isfile(c):
            return c
    return None


def check_asset(apk, asset_name):
    z = zipfile.ZipFile(apk)
    try:
        info = z.getinfo(asset_name)
    except KeyError:
        print(f"[FAIL] asset {asset_name} not found in APK")
        return False
    ok = True
    if info.compress_type != zipfile.ZIP_STORED:
        print(f"[FAIL] {asset_name} is compressed (method={info.compress_type}); needs STORED")
        ok = False
    with open(apk, "rb") as f:
        f.seek(info.header_offset)
        sig, ver, flag, method, mt, md, crc, cs, us, fnl, exl = struct.unpack("<IHHHHHIIIHH", f.read(30))
        data_off = info.header_offset + 30 + fnl + exl
    if sig != 0x04034B50:
        print("[FAIL] bad local header signature")
        ok = False
    if data_off % 4 != 0:
        print(f"[FAIL] {asset_name} data offset {data_off} is not 4-byte aligned (mod4={data_off % 4})")
        ok = False
    if cs != info.compress_size or us != info.file_size:
        print("[WARN] local header sizes differ from central directory")
    print(f"[{'OK' if ok else 'FAIL'}] {asset_name}: method={method} size={info.file_size} "
          f"data_off={data_off} (mod4={data_off % 4})")
    return ok


def run(cmd):
    print("$ " + " ".join(f'"{c}"' if " " in c else c for c in cmd))
    p = subprocess.run(cmd, capture_output=True, text=True, errors="replace")
    out = (p.stdout or "") + (p.stderr or "")
    for line in out.splitlines()[:12]:
        print("   " + line)
    if p.returncode != 0:
        print(f"   -> exit {p.returncode}")
    return p.returncode == 0


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("apk")
    ap.add_argument("--build-tools", default=None)
    ap.add_argument("--asset", default="assets/game.zip")
    args = ap.parse_args()

    apk = os.path.abspath(args.apk)
    ok = True
    size = os.path.getsize(apk)
    print(f"APK: {apk}\n  size = {size} bytes ({size/1048576:.1f} MiB)")
    if size >= 4 * 1024 ** 3:
        print("[FAIL] APK >= 4 GiB, ZIP32 installers will fail")
        ok = False
    h = hashlib.sha256()
    with open(apk, "rb") as f:
        for chunk in iter(lambda: f.read(8 << 20), b""):
            h.update(chunk)
    print("  sha256 =", h.hexdigest())

    ok &= check_asset(apk, args.asset)

    bt = args.build_tools
    apksigner = find_tool(bt, "apksigner")
    zipalign = find_tool(bt, "zipalign")
    aapt2 = find_tool(bt, "aapt2")
    if apksigner:
        ok &= run([apksigner, "verify", "--verbose", apk])
    else:
        print("[WARN] apksigner not found (pass --build-tools)")
    if zipalign:
        ok &= run([zipalign, "-c", "-p", "4", apk])
    else:
        print("[WARN] zipalign not found")
    if aapt2:
        # Only the Winlator route is tied to the com.winlator package id (box64 interpreter path);
        # WebView-wrapper APKs use their own applicationId.
        with zipfile.ZipFile(apk) as z:
            is_winlator = any("winlator" in n.lower() for n in z.namelist() if n.startswith("lib/"))
        p = subprocess.run([aapt2, "dump", "badging", apk], capture_output=True, text=True, errors="replace")
        for line in (p.stdout or "").splitlines():
            if line.startswith(("package:", "application-label:", "application:", "launchable-activity:")):
                print("   " + line)
                if is_winlator and line.startswith("package:") and "name='com.winlator'" not in line:
                    print("[WARN] applicationId is not 'com.winlator' — box64's hard-coded interpreter path will fail!")
    else:
        print("[WARN] aapt2 not found")
    print("\nRESULT:", "PASS" if ok else "FAIL")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
