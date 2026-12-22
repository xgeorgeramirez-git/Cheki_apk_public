#!/usr/bin/env python3
"""Снимки экранов from a CI run log (tag WWSHOT): shots.py <run_id> <outdir>. Uses `gh run view --log`."""
import base64, os, re, subprocess, sys

run, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)
log = subprocess.run(["gh", "run", "view", run, "-R", "xgeorgeramirez-git/Cheki_apk_public", "--log"],
                     capture_output=True, text=True).stdout
parts = {}
for m in re.finditer(r"WWSHOT\s*: ([^|]+)\|(\d+)\|(\d+)\|(\S+)", log):
    parts.setdefault(m.group(1), {})[int(m.group(2))] = (int(m.group(3)), m.group(4))
for name, ch in parts.items():
    n = next(iter(ch.values()))[0]
    if len(ch) != n:
        print("incomplete", name, len(ch), n)
        continue
    open(f"{out}/{name}.jpg", "wb").write(base64.b64decode("".join(ch[i][1] for i in range(n))))
    print("ok", name)
if not parts:
    print("no pictures in the log")
