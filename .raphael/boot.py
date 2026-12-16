#!/usr/bin/env python3
# Raphael CS: boot sirrinden (RPH_CS_BOOT) token + gist ayarini uretir. Idempotent: her start'ta calisir.
# Cikti: "CHANGED" (token degisti -> sunucu yeniden baslatilmali) veya "OK" / "NOBOOT"
import os, json, hashlib
B = os.path.expanduser("~/.raphael-cs")
os.makedirs(B, exist_ok=True)

def get_cs():
    v = os.environ.get("CODESPACE_NAME", "").strip()
    if v: return v
    try:
        md = json.load(open("/workspaces/.codespaces/shared/merged_devcontainer.json", encoding="utf-8"))
        return str((md.get("remoteEnv") or {}).get("CODESPACE_NAME") or "").strip()
    except Exception:
        return ""

def get_boot():
    raw = os.environ.get("RPH_CS_BOOT", "").strip()
    if not raw:
        for p in ("/workspaces/.codespaces/shared/user-secrets-envs.json", "/workspaces/.codespaces/shared/environment-variables.json"):
            if os.path.isfile(p):
                try:
                    raw = str(json.load(open(p, encoding="utf-8")).get("RPH_CS_BOOT") or "").strip()
                except Exception:
                    raw = ""
                if raw: break
    if not raw: return {}
    try: return json.loads(raw)
    except Exception: return {}

boot = get_boot(); cs = get_cs()
seed = str(boot.get("seed") or "").strip()
gid = str(boot.get("gist_id") or "").strip()
pat = str(boot.get("pat") or "").strip()
if not (seed and cs):
    print("NOBOOT seed=%s cs=%s" % (bool(seed), bool(cs)))
    raise SystemExit(0)
tok = hashlib.sha256((seed + ":" + cs).encode("utf-8")).hexdigest()[:32]
kf = os.path.join(B, "secret.key")
old = ""
try: old = open(kf, encoding="utf-8").read().strip()
except Exception: pass
changed = old != tok
if changed:
    with open(kf, "w", encoding="utf-8") as f: f.write(tok)
    os.chmod(kf, 0o600)
if gid and pat:
    gf = os.path.join(B, "gist.json")
    with open(gf, "w", encoding="utf-8") as f: f.write(json.dumps({"gist_id": gid, "pat": pat, "cs": cs}))
    os.chmod(gf, 0o600)
M = os.path.expanduser("~/.raphael-mcp")
os.makedirs(M, exist_ok=True)
mtok = hashlib.sha256((seed + ":mcp:" + cs).encode("utf-8")).hexdigest()[:32]
mkf = os.path.join(M, "mcp.key")
mold = ""
try: mold = open(mkf, encoding="utf-8").read().strip()
except Exception: pass
if mold != mtok:
    with open(mkf, "w", encoding="utf-8") as f: f.write(mtok)
    os.chmod(mkf, 0o600)
print("CHANGED" if changed else "OK")
