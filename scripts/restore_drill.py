import datetime
import hashlib
import json
import os
import shutil
import subprocess
import sys

ROOT = os.path.abspath(".")
PY = os.path.join("ai_tests", "venv", "Scripts", "python.exe")
probe_dir = os.path.join(ROOT, "output", "tmp")
os.makedirs(probe_dir, exist_ok=True)
probe = os.path.join(probe_dir, "drill_probe.txt")
with open(probe, "w", encoding="utf-8") as fh:
    fh.write("restore-drill-20261122\n")

before = hashlib.sha256(open(probe, "rb").read()).hexdigest()

proc = subprocess.run([PY, "scripts/safe_delete.py", "output/tmp/drill_probe.txt", "--apply",
                       "--reason", "13.6 季度恢复演练"], cwd=ROOT, capture_output=True, text=True,
                      encoding="utf-8", errors="replace")
if proc.returncode != 0:
    print("[FAIL] safe_delete:", proc.stdout[-300:], proc.stderr[-300:])
    sys.exit(1)

manifest = None
for line in proc.stdout.splitlines():
    if "--restore" in line:
        manifest = line.split("--restore", 1)[1].strip()
if not manifest:
    print("[FAIL] 未从输出中解析到 manifest 路径")
    sys.exit(1)

restore = subprocess.run([PY, "scripts/safe_delete.py", "--restore", manifest], cwd=ROOT,
                         capture_output=True, text=True, encoding="utf-8", errors="replace")
after = hashlib.sha256(open(probe, "rb").read()).hexdigest()
match = before == after and restore.returncode == 0

os.makedirs(os.path.join(ROOT, "output", "audit"), exist_ok=True)
record = {"time": datetime.datetime.now().isoformat(timespec="seconds"),
          "manifest": manifest.replace("\\", "/"), "sha_match": match}
with open(os.path.join(ROOT, "output", "audit", "restore-drill.jsonl"), "a", encoding="utf-8") as fh:
    fh.write(json.dumps(record, ensure_ascii=False) + "\n")
print("[%s] restore drill sha_match=%s manifest=%s" % ("PASS" if match else "FAIL", match, manifest))
shutil.rmtree(probe_dir, ignore_errors=True)
sys.exit(0 if match else 1)
