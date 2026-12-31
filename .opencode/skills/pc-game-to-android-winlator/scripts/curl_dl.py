import os, sys, time, subprocess, winreg, urllib.parse

# Usage: python curl_dl.py <url> <out_path> [stall_seconds]
url = sys.argv[1]
out = sys.argv[2]
stall_limit = int(sys.argv[3]) if len(sys.argv) > 3 else 180
log = out + ".log"
os.makedirs(os.path.dirname(out), exist_ok=True)

proxy = None
try:
    k = winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Microsoft\Windows\CurrentVersion\Internet Settings")
    if winreg.QueryValueEx(k, "ProxyEnable")[0] == 1:
        proxy = winreg.QueryValueEx(k, "ProxyServer")[0]
except Exception:
    pass

def note(msg):
    line = time.strftime("%Y-%m-%d %H:%M:%S") + " " + msg
    print(line, flush=True)
    with open(log, "a", encoding="utf-8") as f:
        f.write(line + "\n")

note(f"START proxy={proxy} url={url} out={out}")
cmd = ["curl.exe", "-L", "-sS", "--connect-timeout", "20", "--speed-limit", "1000", "--speed-time", str(stall_limit), "-C", "-"]
if proxy:
    cmd += ["-x", "http://" + proxy]
cmd += ["-o", out, url]

last_size = os.path.getsize(out) if os.path.exists(out) else 0
last_change = time.time()
start = time.time()
for attempt in range(1, 20):
    before = os.path.getsize(out) if os.path.exists(out) else 0
    p = subprocess.Popen(cmd)
    while p.poll() is None:
        time.sleep(10)
        sz = os.path.getsize(out) if os.path.exists(out) else 0
        now = time.time()
        if sz > last_size:
            note(f"PROGRESS {sz/1048576:.1f} MB (+{(sz-before)/1048576:.1f} MB in {now-start:.0f}s)")
            last_size = sz
            last_change = now
        elif now - last_change > stall_limit:
            note(f"STALLED no growth for {stall_limit}s -> stopping")
            p.kill()
            sys.exit(2)
    rc = p.wait()
    sz = os.path.getsize(out) if os.path.exists(out) else 0
    note(f"ATTEMPT {attempt} exit={rc} size={sz/1048576:.1f} MB")
    if rc == 0:
        note(f"DONE {sz/1048576:.1f} MB in {time.time()-start:.0f}s")
        sys.exit(0)
    if sz == before:
        note("no progress this attempt, retrying after 5s")
    time.sleep(5)
note("FAILED too many attempts")
sys.exit(1)
