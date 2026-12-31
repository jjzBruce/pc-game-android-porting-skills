#!/usr/bin/env python3
"""Build payload game.zip for the two RPG Maker MV (NW.js) games.

Usage: python make_rpg_payload.py <yanhuo|sanfu> <www_dir> <out_zip>

- excludes www/save/* (repack leftovers)
- patches index.html: viewport meta (width=device-width), injects JS helper
  window.__mvKey(type, code) that dispatches keydown/keyup with keyCode, a
  minimal window.nw stub (SANFU's MKP_LogWriter touches nw.* / NW.js absent),
  and an audio fix forcing AudioManager.audioFileExt() to '.ogg' (the mobile UA
  makes MV ask for .m4a/.rpgmvm, which these builds do not ship)
- Firework: rewrites js/main.js so it no longer needs greenworks at startup
- entries are relative to www/ (index.html at zip root), ZIP_DEFLATED, no Zip64
"""
import os
import re
import sys
import time
import zipfile


HELPER = r"""<script>
(function(){
  window.__mvResumeAudio = function() {
    try {
      if (window.WebAudio && WebAudio._context && WebAudio._context.state === 'suspended'
          && typeof WebAudio._context.resume === 'function') {
        WebAudio._context.resume();
      }
    } catch (err) {}
  };
  if (typeof window.__mvKey !== 'function') {
    window.__mvKey = function(type, code) {
      window.__mvResumeAudio();
      var e = new KeyboardEvent(type, {bubbles:true, cancelable:true});
      try { Object.defineProperty(e, 'keyCode', {get: function(){ return code; }}); } catch(err) {}
      try { Object.defineProperty(e, 'which', {get: function(){ return code; }}); } catch(err) {}
      try { Object.defineProperty(e, 'charCode', {get: function(){ return 0; }}); } catch(err) {}
      document.dispatchEvent(e);
    };
  }
  if (typeof window.nw === 'undefined') {
    window.nw = { __dirname: '', App: { dataPath: '', argv: [] },
      Shell: { showItemInFolder: function(){}, openItem: function(){} },
      Window: { get: function(){ return { focus: function(){}, on: function(){}, show: function(){}, hide: function(){} }; } } };
  }
})();
</script>
"""

# The Android WebView keeps a mobile UA ("Android"), so MV's Utils.isMobileDevice() is true and
# AudioManager.audioFileExt() picks ".m4a" (encrypted: .rpgmvm). These Windows builds only ship
# ".ogg" audio (encrypted: .rpgmvo), so every BGM/ME/SE request 404s and WebAudio._load silently
# ignores status >= 400 (no console error, just silence). Force ".ogg" after the engine scripts load.
AUDIO_FIX = r"""<script>
(function(){
  function fixAudioExt() {
    try {
      if (window.AudioManager) {
        AudioManager.audioFileExt = function() { return '.ogg'; };
      }
    } catch (err) {}
  }
  fixAudioExt();
  window.addEventListener('load', fixAudioExt);
})();
</script>
"""

MAIN_FIREWORK = """//=============================================================================
// main.js  (patched for Android WebView: no greenworks / NW.js at startup)
//=============================================================================

PluginManager.setup($plugins);

window.onload = function() {
    SceneManager.run(Scene_Boot);
};
"""

VIEWPORT = '<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">'


def patch_index(html):
    html = re.sub(r'<meta\s+name="viewport"[^>]*>', VIEWPORT, html, count=1)
    if VIEWPORT not in html:
        html = html.replace("</head>", VIEWPORT + "\n</head>", 1)
    html = html.replace("</head>", HELPER + "</head>", 1)
    if "</body>" in html:
        html = html.replace("</body>", AUDIO_FIX + "</body>", 1)
    else:
        html += AUDIO_FIX
    return html


def main():
    if len(sys.argv) < 4:
        sys.exit(__doc__)
    game, src, out = sys.argv[1], os.path.abspath(sys.argv[2]), os.path.abspath(sys.argv[3])
    tmp = out + ".part"
    os.makedirs(os.path.dirname(out), exist_ok=True)

    entries = []
    for root, dirs, names in os.walk(src):
        rel_root = os.path.relpath(root, src).replace("\\", "/")
        if rel_root == ".":
            dirs[:] = [d for d in dirs if d.lower() != "save"]
        for n in names:
            p = os.path.join(root, n)
            arc = os.path.relpath(p, src).replace("\\", "/")
            entries.append((p, arc))
    entries.sort(key=lambda x: x[1].lower())  # index.html, js/* first

    total_in = 0
    start = time.time()
    with zipfile.ZipFile(tmp, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6, allowZip64=False) as z:
        for i, (p, arc) in enumerate(entries, 1):
            low = arc.lower()
            data = None
            if low == "index.html":
                data = patch_index(open(p, encoding="utf-8").read()).encode("utf-8")
                z.writestr(arc, data)
            elif game == "yanhuo" and low == "js/main.js":
                data = MAIN_FIREWORK.encode("utf-8")
                z.writestr(arc, data)
            elif low == "js/plugins/kj_ignore.js":
                # The author's KJ_Ignore plugin disables TouchInput handlers (PC keyboard/gamepad only).
                # Re-enable them so tapping the screen works as a mouse click (menus, dialogue, map clicks).
                src_txt = open(p, encoding="utf-8", errors="replace").read()
                patched = re.sub(r"//\s*this\._setupEventHandlers\(\);", "this._setupEventHandlers();", src_txt)
                data = patched.encode("utf-8")
                z.writestr(arc, data)
                print("patched KJ_Ignore:", "enabled" if patched != src_txt else "NO CHANGE")
            else:
                z.write(p, arc)
            total_in += len(data) if data is not None else os.path.getsize(p)
            if i % 200 == 0 or i == len(entries):
                print("%4d/%d  in=%.1f MiB  zip=%.1f MiB  %.0fs" % (
                    i, len(entries), total_in / 1048576, os.path.getsize(tmp) / 1048576, time.time() - start), flush=True)
    os.replace(tmp, out)
    print("DONE %s: files=%d unzipped=%d bytes (%.3f GiB) zip=%d bytes (%.1f MiB) in %.0fs" % (
        game, len(entries), total_in, total_in / 2 ** 30, os.path.getsize(out), os.path.getsize(out) / 1048576, time.time() - start))


if __name__ == "__main__":
    main()
