#!/usr/bin/env python3
"""Build the single-APK game payload.

Usage:
    python make_payload.py <game_dir> <out_zip> [--level 6] [--force]

Creates a ZIP with entries relative to <game_dir> (the game exe ends up at the
zip root), ZIP_DEFLATED, Zip64 disabled (the payload must stay a plain ZIP32
that Java's ZipInputStream on Android can stream sequentially).
Large files are written first so progress grows quickly.
"""
import argparse
import os
import sys
import time
import zipfile


def note(log_path, msg):
    line = time.strftime("%Y-%m-%d %H:%M:%S") + " " + msg
    print(line, flush=True)
    if log_path:
        with open(log_path, "a", encoding="utf-8") as f:
            f.write(line + "\n")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("game_dir")
    ap.add_argument("out_zip")
    ap.add_argument("--level", type=int, default=6)
    ap.add_argument("--force", action="store_true")
    args = ap.parse_args()

    src = os.path.abspath(args.game_dir)
    out = os.path.abspath(args.out_zip)
    tmp = out + ".part"
    log_path = out + ".log"
    os.makedirs(os.path.dirname(out), exist_ok=True)

    if not os.path.isdir(src):
        sys.exit("game_dir not found: " + src)
    if os.path.exists(out) and not args.force:
        note(log_path, "already exists, skip (use --force to rebuild): " + out)
        return

    files = []
    for root, _dirs, names in os.walk(src):
        for n in names:
            p = os.path.join(root, n)
            files.append((p, os.path.relpath(p, src).replace("\\", "/")))
    files.sort(key=lambda x: -os.path.getsize(x[0]))
    total_in = sum(os.path.getsize(p) for p, _ in files)
    note(log_path, f"START {len(files)} files, {total_in/2**30:.3f} GiB ({total_in} bytes)")

    start = time.time()
    done_in = 0
    with zipfile.ZipFile(tmp, "w", compression=zipfile.ZIP_DEFLATED,
                         compresslevel=args.level, allowZip64=False) as z:
        for i, (p, arc) in enumerate(files, 1):
            if arc.startswith("/") or ".." in arc.split("/"):
                raise SystemExit("unsafe entry name: " + arc)
            z.write(p, arc)
            done_in += os.path.getsize(p)
            if i % 10 == 0 or i == len(files):
                note(log_path, f"{i}/{len(files)} in={done_in/2**30:.2f} GiB "
                               f"zip={os.path.getsize(tmp)/2**30:.2f} GiB "
                               f"elapsed={time.time()-start:.0f}s")

    os.replace(tmp, out)
    note(log_path, f"DONE zip={os.path.getsize(out)} bytes "
                   f"({os.path.getsize(out)/2**30:.3f} GiB) in {time.time()-start:.0f}s")
    note(log_path, f"REMEMBER: put GAME_UNCOMPRESSED_BYTES = {total_in}L in the setup class for progress %")


if __name__ == "__main__":
    main()
