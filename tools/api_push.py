import base64
import json
import os
import subprocess
import sys
import urllib.request

OWNER = "tiancongyun1"
REPO = "tianyun-reader"
BRANCH = "main"
API = f"https://api.github.com/repos/{OWNER}/{REPO}"


def token():
    out = subprocess.run(
        ["git", "credential", "fill"],
        input="protocol=https\nhost=github.com\n\n",
        capture_output=True, text=True, check=True,
    ).stdout
    for line in out.splitlines():
        if line.startswith("password="):
            return line.split("=", 1)[1].strip()
    sys.exit("no token")


TOKEN = token()


def call(method, url, payload=None):
    data = json.dumps(payload).encode() if payload is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Authorization", f"Bearer {TOKEN}")
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("X-GitHub-Api-Version", "2022-11-28")
    req.add_header("Content-Type", "application/json")
    req.add_header("User-Agent", "tianyun-ci")
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        sys.exit(f"HTTP {e.code} {method} {url}: {e.read().decode()[:500]}")


def changed_files():
    out = subprocess.run(
        ["git", "diff", "--name-only", "origin/main", "HEAD"],
        capture_output=True, text=True, check=True,
    ).stdout
    return [n.strip() for n in out.splitlines() if n.strip()]


ref = call("GET", f"{API}/git/ref/heads/{BRANCH}")
parent = ref["object"]["sha"]
base_tree = call("GET", f"{API}/git/commits/{parent}")["tree"]["sha"]
print("parent", parent)

files = changed_files()
print("files:", len(files))

entries = []
for path in files:
    if not os.path.exists(path):
        # 本地已删除：base_tree 里 sha=null 表示移除该条目
        entries.append({"path": path, "mode": "100644", "type": "blob", "sha": None})
        print("  delete", path)
        continue
    with open(path, "rb") as f:
        b64 = base64.b64encode(f.read()).decode()
    blob = call("POST", f"{API}/git/blobs", {"content": b64, "encoding": "base64"})
    entries.append({"path": path, "mode": "100644", "type": "blob", "sha": blob["sha"]})
    print("  blob", path, blob["sha"][:8])

tree = call("POST", f"{API}/git/trees", {"base_tree": base_tree, "tree": entries})
msg = subprocess.run(["git", "log", "-1", "--pretty=%s"], capture_output=True, text=True).stdout.strip()
commit = call("POST", f"{API}/git/commits", {"message": msg, "tree": tree["sha"], "parents": [parent]})
print("commit", commit["sha"])

call("PATCH", f"{API}/git/refs/heads/{BRANCH}", {"sha": commit["sha"], "force": False})
print("OK pushed")
