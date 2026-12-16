#!/usr/bin/env python3
"""Raphael Codespaces Universal MCP Server (Streamable HTTP + Legacy SSE, pure Python stdlib)."""
import os, json, time, hmac, uuid, signal, shutil, base64, secrets, zipfile, hashlib, threading, subprocess
from urllib.parse import urlparse, parse_qs, unquote
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
from queue import Queue, Empty

M = os.path.expanduser("~/.raphael-mcp")
CS_B = os.path.expanduser("~/.raphael-cs")
JD = os.path.join(M, "jobs")
UD = os.path.join(M, "undo")
for d in (M, JD, UD):
    os.makedirs(d, exist_ok=True)

KF = os.path.join(M, "mcp.key")
if not os.path.isfile(KF):
    with open(KF, "w", encoding="utf-8") as f:
        f.write(secrets.token_hex(16))
    os.chmod(KF, 0o600)

TK = open(KF, encoding="utf-8").read().strip()
ST = time.time()
LK = threading.Lock()
JOBS = {}
SEQ = 0
SSE_QUEUES = {}
SSE_LOCK = threading.Lock()

RD_MAX_LINES = 1000
RD_MAX_CHARS = 120000
RD_FILE_MAX = 8 * 1048576
OUT_MAX = 64000
SYNC_SH_MAX = 45
SKIP = {".git", ".gradle", "build", "node_modules", ".raphael-cs", ".raphael-mcp", ".raphael_undo"}
CS_REAL = os.path.realpath(CS_B)
M_REAL = os.path.realpath(M)
UM = os.path.join(UD, "meta.json")

INSTRUCTIONS = (
    "You are connected to a remote GitHub Codespaces (Ubuntu Linux) environment via Raphael Codespaces MCP.\n"
    "Rules:\n"
    "1. Prefer tree, list, read, search, write, patch, mkdir, move, delete, zip, and undo tools over sh for inspecting and editing files.\n"
    "2. read returns up to 1000 lines (~120 KB) with line numbers. Use start/end ranges to read large files incrementally.\n"
    "3. Prefer patch over write when making targeted edits to existing files.\n"
    "4. Never touch ~/.raphael-cs or ~/.raphael-mcp.\n"
    "5. sh runs non-interactively (no vim/nano/less) and clips output at ~64 KB. For long builds/tests (>45s), sh automatically continues in the background and returns a job_id; poll with job_status or redirect verbose output to a file and inspect with read.\n"
    "6. Use read_media to inspect images or small binary/PDF files directly."
)

def def_cwd():
    try:
        md = json.load(open("/workspaces/.codespaces/shared/merged_devcontainer.json", encoding="utf-8"))
        wf = str(md.get("workspaceFolder") or "").strip()
        if wf and os.path.isdir(wf):
            return wf
    except Exception:
        pass
    try:
        rp = os.environ.get("GITHUB_REPOSITORY", "").strip()
        if not rp and os.path.isfile("/workspaces/.codespaces/shared/user-secrets-envs.json"):
            rp = str(json.load(open("/workspaces/.codespaces/shared/user-secrets-envs.json", encoding="utf-8")).get("GITHUB_REPOSITORY") or "").strip()
        if rp and "/" in rp:
            cand = os.path.join("/workspaces", rp.split("/")[-1])
            if os.path.isdir(cand):
                return cand
    except Exception:
        pass
    try:
        ds = [os.path.join("/workspaces", x) for x in sorted(os.listdir("/workspaces")) if not x.startswith(".") and os.path.isdir(os.path.join("/workspaces", x))]
        if len(ds) == 1:
            return ds[0]
    except Exception:
        pass
    return os.getcwd()

CWD = def_cwd()

def get_cs():
    v = os.environ.get("CODESPACE_NAME", "").strip()
    if v:
        return v
    try:
        md = json.load(open("/workspaces/.codespaces/shared/merged_devcontainer.json", encoding="utf-8"))
        v = str((md.get("remoteEnv") or {}).get("CODESPACE_NAME") or "").strip()
        if v:
            return v
    except Exception:
        pass
    try:
        return str(json.load(open("/workspaces/.codespaces/shared/user-secrets-envs.json", encoding="utf-8")).get("CODESPACE_NAME") or "").strip()
    except Exception:
        return ""

def rpath(p):
    with LK:
        b = CWD
    q = (p or "").strip()
    rp = os.path.realpath(b if not q or q == "." else (q if os.path.isabs(q) else os.path.join(b, q)))
    if rp == CS_REAL or rp.startswith(CS_REAL + os.sep) or rp == M_REAL or rp.startswith(M_REAL + os.sep):
        raise PermissionError("~/.raphael-cs ve ~/.raphael-mcp dizinlerine erisim engelli")
    return rp

def rdisp(p):
    with LK:
        b = os.path.realpath(CWD)
    if p == b:
        return "."
    if p.startswith(b + os.sep):
        return p[len(b) + 1:].replace(os.sep, "/")
    return p

def is_txt(p):
    try:
        with open(p, "rb") as f:
            return b"\x00" not in f.read(2048)
    except Exception:
        return False

def szs(n):
    return "%.1f MB" % (n / 1048576.0) if n >= 1048576 else "%d KB" % max(1, n // 1024)

def ltag(p):
    try:
        if os.path.getsize(p) > 262144 or not is_txt(p):
            return ""
        with open(p, "r", encoding="utf-8", errors="replace") as f:
            return ", %d sat" % sum(1 for _ in f)
    except Exception:
        return ""

def uread():
    try:
        if os.path.isfile(UM):
            return json.load(open(UM, encoding="utf-8"))
    except Exception:
        pass
    return []

def uwrite(a):
    with open(UM, "w", encoding="utf-8") as f:
        f.write(json.dumps(a, ensure_ascii=False))

def ucnt():
    with LK:
        return len(uread())

def uback(op, t, s=None):
    with LK:
        a = uread()
        ex = os.path.isfile(t)
        e = {"op": op, "t": t, "s": s, "ex": ex}
        if ex and os.path.getsize(t) <= 5 * 1048576:
            bk = "bk_%d" % time.time_ns()
            shutil.copy2(t, os.path.join(UD, bk))
            e["bk"] = bk
        a.append(e)
        while len(a) > 12:
            o = a.pop(0)
            if o.get("bk"):
                try:
                    os.remove(os.path.join(UD, o["bk"]))
                except Exception:
                    pass
        uwrite(a)

def undo_last():
    with LK:
        a = uread()
        if not a:
            return False, "Geri alinacak islem yok"
        e = a.pop()
        uwrite(a)
    t = e.get("t", "")
    op = e.get("op", "")
    try:
        if op == "MOVE":
            s = e.get("s", "")
            os.makedirs(os.path.dirname(s), exist_ok=True)
            shutil.move(t, s)
            return True, "Geri alindi: " + rdisp(s)
        if not e.get("ex"):
            if os.path.isfile(t):
                os.remove(t)
            return True, "Yeni dosya silindi: " + rdisp(t)
        bk = e.get("bk", "")
        if bk:
            bf = os.path.join(UD, bk)
            if os.path.isfile(bf):
                os.makedirs(os.path.dirname(t), exist_ok=True)
                shutil.copy2(bf, t)
                os.remove(bf)
                return True, "Geri yuklendi: " + rdisp(t)
    except Exception as ex:
        return False, "Geri alma hatasi: " + str(ex)
    return False, "Yedek bulunamadi"

def sdir(d):
    return sorted(os.listdir(d), key=lambda x: (0 if os.path.isdir(os.path.join(d, x)) else 1, 0 if x == "RAPHAEL.md" else 1, x.lower()))

def fs_tree(p="", max_dep=6, max_items=250):
    d = rpath(p)
    if not os.path.isdir(d):
        return False, "HATA: Klasor bulunamadi: " + str(p)
    ls = []
    max_dep = max(1, min(10, int(max_dep or 6)))
    max_items = max(10, min(500, int(max_items or 250)))
    def wk(dp, dep):
        if dep > max_dep or len(ls) >= max_items:
            return
        try:
            ks = sdir(dp)
        except Exception:
            return
        for x in ks:
            if len(ls) >= max_items:
                break
            if x in SKIP:
                continue
            fp = os.path.join(dp, x)
            if os.path.isdir(fp):
                ls.append("D " + rdisp(fp) + "/")
                wk(fp, dep + 1)
            elif os.path.isfile(fp):
                ls.append("F " + rdisp(fp) + " (" + szs(os.path.getsize(fp)) + ltag(fp) + ")")
    wk(d, 0)
    md = "  [* RAPHAEL.md]" if os.path.isfile(os.path.join(d, "RAPHAEL.md")) else ""
    h = "DIZIN: " + rdisp(d) + md + " (%d oge)" % len(ls)
    out = h + "\n" + "\n".join(ls) + (("\n... (%d oge siniri)" % max_items) if len(ls) >= max_items else "")
    return True, out.strip()

def fs_list(p=""):
    d = rpath(p)
    if not os.path.isdir(d):
        return False, "HATA: Klasor bulunamadi: " + str(p)
    ls = []
    for x in sdir(d):
        if x in SKIP:
            continue
        fp = os.path.join(d, x)
        ls.append("D " + rdisp(fp) + "/" if os.path.isdir(fp) else "F " + rdisp(fp) + " (" + szs(os.path.getsize(fp)) + ltag(fp) + ")")
    h = "KLASOR: " + rdisp(d) + " (%d oge)" % len(ls)
    return True, (h + "\n" + "\n".join(ls)).strip()

def fs_read(p, sL=0, eL=0):
    f = rpath(p)
    if not os.path.isfile(f):
        return False, "HATA: Dosya yok: " + str(p)
    if os.path.getsize(f) > RD_FILE_MAX:
        return False, "HATA: 8 MB sinirini asiyor; sh ile sed -n kullanin"
    if not is_txt(f):
        return False, "HATA: Ikili dosya (%s); gorsel/PDF icin read_media kullanin" % szs(os.path.getsize(f))
    with open(f, "r", encoding="utf-8", errors="replace") as fh:
        ls = fh.read().splitlines()
    tot = len(ls)
    rp = rdisp(f)
    if tot == 0:
        return True, "DOSYA: " + rp + " (0 satir)"
    a = min(max(1, int(sL)), tot) if sL and int(sL) > 0 else 1
    b = min(tot, int(eL)) if eL and int(eL) > 0 else min(tot, a + RD_MAX_LINES - 1)
    b = max(a, min(b, a + RD_MAX_LINES - 1))
    out = []
    ch = 0
    last = a - 1
    for i in range(a, b + 1):
        ln = "%d| %s" % (i, ls[i - 1])
        if len(ln) > 2000:
            ln = ln[:2000] + " ...[satir kisaltildi]"
        if ch + len(ln) + 1 > RD_MAX_CHARS and last >= a:
            break
        ch += len(ln) + 1
        out.append(ln)
        last = i
    b = last
    out.insert(0, "DOSYA: " + rp + " [satir %d-%d / %d]" % (a, b, tot))
    if b < tot:
        out.append("--- Devami icin: read(path=%s, start=%d, end=%d) ---" % (json.dumps(rp), b + 1, min(tot, b + RD_MAX_LINES)))
    return True, "\n".join(out)

def fs_search(q, p=""):
    q = (q or "").strip()
    if not q:
        return False, "HATA: Arama kelimesi bos"
    d = rpath(p)
    if not os.path.isdir(d):
        return False, "HATA: Klasor yok: " + str(p)
    nl = q.lower()
    hits = []
    for rt, ds, fs in os.walk(d):
        ds[:] = [x for x in sorted(ds) if x not in SKIP]
        for fn in sorted(fs):
            if len(hits) >= 60:
                break
            fp = os.path.join(rt, fn)
            try:
                if os.path.getsize(fp) > 524288 or not is_txt(fp):
                    continue
                with open(fp, "r", encoding="utf-8", errors="replace") as fh:
                    for idx, ln in enumerate(fh, 1):
                        if nl in ln.lower():
                            tr = ln.strip()
                            hits.append("%s:%d: %s" % (rdisp(fp), idx, tr[:140] + ("..." if len(tr) > 140 else "")))
                            if len(hits) >= 60:
                                break
            except Exception:
                pass
    return True, ("ARAMA: " + q + " (%d eslesme)\n" % len(hits) + "\n".join(hits)).strip()

def fs_write(p, c):
    f = rpath(p)
    if os.path.isdir(f):
        return False, "HATA: Hedef klasor"
    uback("WRITE", f)
    pd = os.path.dirname(f)
    if pd:
        os.makedirs(pd, exist_ok=True)
    t = c if c is not None else ""
    if t and not t.endswith("\n"):
        t += "\n"
    with open(f, "w", encoding="utf-8", newline="") as fh:
        fh.write(t)
    rp = rdisp(f)
    ln = t.count("\n")
    return True, "OK: %s (%d sat, %s)" % (rp, ln, szs(os.path.getsize(f)))

def fs_patch(p, o, n):
    f = rpath(p)
    if not os.path.isfile(f):
        return False, "HATA: Dosya yok: " + str(p)
    with open(f, "r", encoding="utf-8", errors="replace") as fh:
        raw = fh.read()
    cr = "\r\n" in raw
    nm = raw.replace("\r\n", "\n")
    o2 = (o or "").replace("\r\n", "\n")
    n2 = (n or "").replace("\r\n", "\n")
    if not o2:
        return False, "HATA: old metni bos"
    c = nm.count(o2)
    if c == 0:
        return False, "HATA: old bulunamadi; read ile guncel satirlari kontrol edin"
    if c > 1:
        return False, "HATA: old %d yerde geciyor; daha fazla baglam satiri verin" % c
    uback("PATCH", f)
    res = nm.replace(o2, n2, 1)
    if cr:
        res = res.replace("\n", "\r\n")
    with open(f, "w", encoding="utf-8", newline="") as fh:
        fh.write(res)
    return True, "OK: Guncellendi -> " + rdisp(f)

def fs_mkdir(p):
    f = rpath(p)
    if os.path.isfile(f):
        return False, "HATA: Bu isimde dosya var"
    os.makedirs(f, exist_ok=True)
    return True, "OK: Klasor hazir -> " + rdisp(f)

def fs_move(s, d):
    f1, f2 = rpath(s), rpath(d)
    if not os.path.exists(f1):
        return False, "HATA: Kaynak yok: " + str(s)
    if os.path.exists(f2):
        return False, "HATA: Hedef mevcut: " + str(d)
    pd = os.path.dirname(f2)
    if pd:
        os.makedirs(pd, exist_ok=True)
    uback("MOVE", f2, f1)
    shutil.move(f1, f2)
    return True, "OK: Tasindi -> " + rdisp(f2)

def fs_del(p):
    f = rpath(p)
    if not os.path.exists(f):
        return False, "HATA: Oge yok: " + str(p)
    if os.path.isdir(f) and os.listdir(f):
        return False, "HATA: Klasor bos degil"
    rp = rdisp(f)
    if os.path.isfile(f):
        uback("DELETE", f)
        os.remove(f)
    else:
        os.rmdir(f)
    return True, "OK: Silindi -> " + rp

def fs_zip(target, sources=None):
    raw = [target] + (list(sources) if sources else [])
    raw = [x for x in raw if x]
    if not raw:
        return False, "HATA: target belirtin"
    if len(raw) == 1:
        x = raw[0]
        rx = rpath(x)
        if x.lower().endswith(".zip") and not os.path.exists(rx):
            oa, ss = x, ["."]
        else:
            ss = [x]
            bn = os.path.basename(rx) or "codespaces"
            oa = (bn + "_p" if bn.lower().endswith(".zip") else bn) + ".zip"
    else:
        oa, ss = raw[0], raw[1:]
    of = rpath(oa)
    if os.path.isdir(of):
        return False, "HATA: Hedef klasor"
    sfs = [rpath(x) for x in ss]
    for sf in sfs:
        if not os.path.exists(sf):
            return False, "HATA: Kaynak yok: " + str(sf)
    pd = os.path.dirname(of)
    if pd:
        os.makedirs(pd, exist_ok=True)
    tmp = of + ".tmp"
    oc = os.path.realpath(of)
    tc = os.path.realpath(tmp)
    cnt = [0]
    bs = [0]
    with LK:
        cw = os.path.realpath(CWD)
    try:
        with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as zf:
            for sf in sfs:
                pr = "" if sf == cw else os.path.basename(sf)
                def az(fp, en):
                    rp = os.path.realpath(fp)
                    if rp in (oc, tc) or (en and os.path.basename(fp) in SKIP):
                        return
                    if os.path.isdir(fp):
                        for k in sorted(os.listdir(fp)):
                            az(os.path.join(fp, k), k if not en else en + "/" + k)
                        return
                    if not os.path.isfile(fp):
                        return
                    cnt[0] += 1
                    bs[0] += os.path.getsize(fp)
                    if cnt[0] > 3000 or bs[0] > 100 * 1048576:
                        raise ValueError("ZIP siniri asildi")
                    zf.write(fp, en)
                az(sf, pr)
    except Exception as ex:
        if os.path.exists(tmp):
            os.remove(tmp)
        return False, "HATA: " + str(ex)
    if cnt[0] == 0:
        os.remove(tmp)
        return False, "HATA: Paketlenecek dosya yok"
    uback("WRITE", of)
    os.replace(tmp, of)
    rp = rdisp(of)
    return True, "OK: %s (%d dosya, %s)" % (rp, cnt[0], szs(os.path.getsize(of)))

def rout(p):
    if not os.path.isfile(p):
        return 0, False, ""
    sz = os.path.getsize(p)
    with open(p, "rb") as f:
        if sz <= OUT_MAX:
            return sz, False, f.read().decode("utf-8", "replace")
        hb = 6000
        tb = OUT_MAX - hb
        h = f.read(hb).decode("utf-8", "replace")
        f.seek(max(0, sz - tb))
        t = f.read().decode("utf-8", "replace")
        return sz, True, h + "\n\n... [" + str(sz - OUT_MAX) + " B kisaltildi; tam cikti icin > dosya ile yonlendirip read kullanin] ...\n\n" + t

def build_env():
    e = os.environ.copy()
    for p in ("/workspaces/.codespaces/shared/user-secrets-envs.json", "/workspaces/.codespaces/shared/environment-variables.json"):
        if os.path.isfile(p):
            try:
                for k, v in json.load(open(p, encoding="utf-8")).items():
                    if k == "RPH_CS_BOOT":
                        continue
                    if isinstance(v, str) and v:
                        e[k] = v
            except Exception:
                pass
    e.pop("RPH_CS_BOOT", None)
    return e

def run_job_thread(jid, cmd, cwd, to):
    j = JOBS[jid]
    try:
        with open(j["log"], "wb") as lf:
            p = subprocess.Popen(["bash", "-lc", cmd], cwd=cwd, env=build_env(), stdin=subprocess.DEVNULL, stdout=lf, stderr=subprocess.STDOUT, start_new_session=True)
            j["pid"] = p.pid
            t0 = time.time()
            while p.poll() is None:
                if time.time() - t0 > to:
                    j["to"] = True
                    try:
                        os.killpg(p.pid, signal.SIGTERM)
                    except Exception:
                        pass
                    time.sleep(1.5)
                    if p.poll() is None:
                        try:
                            os.killpg(p.pid, signal.SIGKILL)
                        except Exception:
                            pass
                    break
                time.sleep(0.25)
            j["code"] = p.returncode
    except Exception as e:
        with open(j["log"], "a", encoding="utf-8") as lf:
            lf.write("\nERR: " + str(e))
        j["code"] = -1
    j["done"] = True
    j["end"] = time.time()

def start_sh(cmd, timeout=600, background=False):
    global SEQ
    cmd = (cmd or "").strip()
    if not cmd:
        return False, "HATA: cmd bos"
    with LK:
        SEQ += 1
        jid = "m%d_%d" % (SEQ, int(time.time()))
        jc = CWD
        if not os.path.isdir(jc):
            jc = def_cwd()
        to = max(5, min(3600, int(timeout or 600)))
        j = {"log": os.path.join(JD, jid + ".log"), "cwd": jc, "done": False, "code": None, "to": False, "pid": None, "start": time.time(), "end": None}
        JOBS[jid] = j
        if len(JOBS) > 40:
            for k in sorted([k for k, v in JOBS.items() if v["done"]], key=lambda k: JOBS[k]["start"])[:20]:
                try:
                    os.remove(JOBS[k]["log"])
                except Exception:
                    pass
                JOBS.pop(k, None)
    threading.Thread(target=run_job_thread, args=(jid, cmd, jc, to), daemon=True).start()
    if background:
        time.sleep(0.2)
        return True, "[ARKA PLANDA BASLATILDI | job_id=%s | cwd=%s]\nDurumu ve ciktiyi gormek icin job_status(job_id=%s) kullanin." % (jid, jc, json.dumps(jid))
    wait_lim = min(to, SYNC_SH_MAX)
    t0 = time.time()
    while not j["done"] and (time.time() - t0) < wait_lim:
        time.sleep(0.2)
    sz, tr, out = rout(j["log"])
    el = round((j["end"] or time.time()) - j["start"], 2)
    if j["done"]:
        ok = (j["code"] == 0 and not j["to"])
        hdr = "[cikis=%s | %.1fs%s | cwd=%s]" % (j["code"], el, " | ZAMAN ASIMI" if j["to"] else "", j["cwd"])
        return ok, hdr + "\n" + (out if out else "(cikti yok)")
    hdr = "[ARKA PLANDA DEVAM EDIYOR | job_id=%s | %.1fs | cwd=%s]\nKomut %ds icinde bitmedi ve arka planda calismaya devam ediyor. Tamamlanmasini beklemek/ciktiyi okumak icin job_status(job_id=%s) cagir." % (jid, el, j["cwd"], SYNC_SH_MAX, json.dumps(jid))
    return True, hdr + (("\n\nSon cikti:\n" + out) if out else "")

def job_status(jid, wait_sec=20):
    j = JOBS.get((jid or "").strip())
    if not j:
        return False, "HATA: Is bulunamadi: " + str(jid)
    w = max(0, min(35, int(wait_sec or 0)))
    t0 = time.time()
    while not j["done"] and (time.time() - t0) < w:
        time.sleep(0.3)
    sz, tr, out = rout(j["log"])
    el = round((j["end"] or time.time()) - j["start"], 2)
    if j["done"]:
        ok = (j["code"] == 0 and not j["to"])
        hdr = "[TAMAMLANDI | job_id=%s | cikis=%s | %.1fs%s | cwd=%s]" % (jid, j["code"], el, " | ZAMAN ASIMI" if j["to"] else "", j["cwd"])
        return ok, hdr + "\n" + (out if out else "(cikti yok)")
    hdr = "[CALISIYOR | job_id=%s | %.1fs | cwd=%s]" % (jid, el, j["cwd"])
    return True, hdr + "\n" + (out if out else "(henuz cikti yok)")

def job_kill(jid):
    j = JOBS.get((jid or "").strip())
    if not j:
        return False, "HATA: Is bulunamadi: " + str(jid)
    pid = j.get("pid")
    if pid and not j["done"]:
        try:
            os.killpg(pid, signal.SIGTERM)
        except Exception:
            pass
        time.sleep(0.5)
        if not j["done"]:
            try:
                os.killpg(pid, signal.SIGKILL)
            except Exception:
                pass
        return True, "OK: Durduruldu: " + str(jid)
    return True, "Is zaten tamamlanmis: " + str(jid)

def read_media(p):
    f = rpath(p)
    if not os.path.isfile(f):
        return False, [{"type": "text", "text": "HATA: Dosya yok: " + str(p)}]
    sz = os.path.getsize(f)
    if sz <= 0:
        return False, [{"type": "text", "text": "HATA: Dosya bos"}]
    ext = os.path.splitext(f)[1].lower()
    img_mimes = {".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".webp": "image/webp", ".gif": "image/gif"}
    if ext in img_mimes:
        if sz > 8 * 1048576:
            return False, [{"type": "text", "text": "HATA: Gorsel > 8 MB"}]
        b64 = base64.b64encode(open(f, "rb").read()).decode("ascii")
        return True, [{"type": "image", "data": b64, "mimeType": img_mimes[ext]}]
    if is_txt(f):
        ok, txt = fs_read(p, 1, RD_MAX_LINES)
        return ok, [{"type": "text", "text": txt}]
    if sz > 4 * 1048576:
        return False, [{"type": "text", "text": "HATA: Ikili dosya > 4 MB (%s)" % szs(sz)}]
    mime = "application/pdf" if ext == ".pdf" else ("application/zip" if ext == ".zip" else "application/octet-stream")
    b64 = base64.b64encode(open(f, "rb").read()).decode("ascii")
    return True, [{"type": "resource", "resource": {"uri": "file://" + f, "mimeType": mime, "blob": b64}}]

TOOLS = [
    {"name": "tree", "description": "List directory tree recursively with file sizes and line counts.", "inputSchema": {"type": "object", "properties": {"path": {"type": "string", "description": "Relative or absolute directory path (default '.')"}, "max_depth": {"type": "integer", "description": "Max traversal depth (default 6)"}, "max_items": {"type": "integer", "description": "Max items returned (default 250)"}}}},
    {"name": "list", "description": "List direct entries in a single directory.", "inputSchema": {"type": "object", "properties": {"path": {"type": "string", "description": "Directory path (default '.')"}}}},
    {"name": "read", "description": "Read a text file with line numbers (up to 1000 lines / ~120 KB per call).", "inputSchema": {"type": "object", "properties": {"path": {"type": "string", "description": "File path"}, "start": {"type": "integer", "description": "1-based start line"}, "end": {"type": "integer", "description": "1-based end line"}}, "required": ["path"]}},
    {"name": "search", "description": "Search for text case-insensitively inside files under a directory.", "inputSchema": {"type": "object", "properties": {"query": {"type": "string", "description": "Substring to search for"}, "path": {"type": "string", "description": "Root directory (default '.')"}}, "required": ["query"]}},
    {"name": "write", "description": "Create or overwrite a text file (with automatic undo backup).", "inputSchema": {"type": "object", "properties": {"path": {"type": "string", "description": "File path"}, "content": {"type": "string", "description": "Full file content"}}, "required": ["path", "content"]}},
    {"name": "patch", "description": "Replace an exact unique substring in an existing file (with undo backup).", "inputSchema": {"type": "object", "properties": {"path": {"type": "string", "description": "File path"}, "old": {"type": "string", "description": "Exact existing lines to match once"}, "new": {"type": "string", "description": "Replacement text"}}, "required": ["path", "old", "new"]}},
    {"name": "mkdir", "description": "Create a directory (mkdir -p).", "inputSchema": {"type": "object", "properties": {"path": {"type": "string", "description": "Directory path"}}, "required": ["path"]}},
    {"name": "move", "description": "Move or rename a file or directory (with undo backup).", "inputSchema": {"type": "object", "properties": {"src": {"type": "string", "description": "Source path"}, "dst": {"type": "string", "description": "Destination path"}}, "required": ["src", "dst"]}},
    {"name": "delete", "description": "Delete a file (with undo backup) or an empty directory.", "inputSchema": {"type": "object", "properties": {"path": {"type": "string", "description": "Path to delete"}}, "required": ["path"]}},
    {"name": "zip", "description": "Create a ZIP archive from files or directories.", "inputSchema": {"type": "object", "properties": {"target": {"type": "string", "description": "Output .zip path (or single source to auto-name)"}, "sources": {"type": "array", "items": {"type": "string"}, "description": "Source file/folder paths"}}, "required": ["target"]}},
    {"name": "undo", "description": "Undo the most recent file write, patch, move, or delete.", "inputSchema": {"type": "object", "properties": {}}},
    {"name": "cd", "description": "Change current working directory for relative paths and sh commands.", "inputSchema": {"type": "object", "properties": {"path": {"type": "string", "description": "Target directory"}}, "required": ["path"]}},
    {"name": "sh", "description": "Run a non-interactive bash command in cwd. Output clips at ~64 KB. Long commands (>45s) continue in background and return job_id.", "inputSchema": {"type": "object", "properties": {"cmd": {"type": "string", "description": "Shell command to run"}, "timeout": {"type": "integer", "description": "Max seconds (default 600, max 3600)"}, "background": {"type": "boolean", "description": "Start immediately in background and return job_id"}}, "required": ["cmd"]}},
    {"name": "job_status", "description": "Check status and output of a background sh job_id.", "inputSchema": {"type": "object", "properties": {"job_id": {"type": "string", "description": "Job ID returned by sh"}, "wait_seconds": {"type": "integer", "description": "Wait up to N seconds (max 35, default 20)"}}, "required": ["job_id"]}},
    {"name": "job_kill", "description": "Terminate a running background sh job.", "inputSchema": {"type": "object", "properties": {"job_id": {"type": "string", "description": "Job ID to kill"}}, "required": ["job_id"]}},
    {"name": "read_media", "description": "Read an image (PNG/JPG/WEBP/GIF) or small PDF/binary file from the workspace.", "inputSchema": {"type": "object", "properties": {"path": {"type": "string", "description": "File path"}}, "required": ["path"]}},
]

def call_tool(name, args):
    args = args or {}
    try:
        if name == "tree":
            ok, out = fs_tree(args.get("path", ""), args.get("max_depth", 6), args.get("max_items", 250))
        elif name == "list":
            ok, out = fs_list(args.get("path", ""))
        elif name == "read":
            ok, out = fs_read(args.get("path", ""), args.get("start", 0), args.get("end", 0))
        elif name == "search":
            ok, out = fs_search(args.get("query", ""), args.get("path", ""))
        elif name == "write":
            ok, out = fs_write(args.get("path", ""), args.get("content", ""))
        elif name == "patch":
            ok, out = fs_patch(args.get("path", ""), args.get("old", ""), args.get("new", ""))
        elif name == "mkdir":
            ok, out = fs_mkdir(args.get("path", ""))
        elif name == "move":
            ok, out = fs_move(args.get("src", ""), args.get("dst", ""))
        elif name == "delete":
            ok, out = fs_del(args.get("path", ""))
        elif name == "zip":
            ok, out = fs_zip(args.get("target", ""), args.get("sources"))
        elif name == "undo":
            ok, out = undo_last()
        elif name == "cd":
            nd = rpath(args.get("path", ""))
            if not os.path.isdir(nd):
                ok, out = False, "HATA: Klasor yok: " + str(nd)
            else:
                with LK:
                    globals()["CWD"] = nd
                ok, out = True, "OK: cwd=" + nd
        elif name == "sh":
            ok, out = start_sh(args.get("cmd", ""), args.get("timeout", 600), bool(args.get("background", False)))
        elif name == "job_status":
            ok, out = job_status(args.get("job_id", ""), args.get("wait_seconds", 20))
        elif name == "job_kill":
            ok, out = job_kill(args.get("job_id", ""))
        elif name == "read_media":
            ok, content = read_media(args.get("path", ""))
            return {"content": content, "isError": not ok}
        else:
            return {"content": [{"type": "text", "text": "Bilinmeyen arac: " + str(name)}], "isError": True}
        return {"content": [{"type": "text", "text": out}], "isError": not ok}
    except Exception as e:
        return {"content": [{"type": "text", "text": "HATA: " + str(e)}], "isError": True}

def list_resources():
    res = [{"uri": "codespace://cwd/tree", "name": "Workspace Tree", "description": "Directory tree of active workspace", "mimeType": "text/plain"}]
    try:
        with LK:
            b = os.path.realpath(CWD)
        for fn in sdir(b):
            if fn in SKIP:
                continue
            fp = os.path.join(b, fn)
            if os.path.isfile(fp) and os.path.getsize(fp) <= 524288 and is_txt(fp):
                res.append({"uri": "file://" + fp, "name": fn, "mimeType": "text/plain"})
            if len(res) >= 40:
                break
    except Exception:
        pass
    return res

def read_resource(uri):
    u = str(uri or "")
    if u == "codespace://cwd/tree":
        ok, out = fs_tree("")
        return [{"uri": u, "mimeType": "text/plain", "text": out}]
    if u.startswith("file://"):
        p = unquote(u[7:])
        f = rpath(p)
        if not os.path.isfile(f):
            raise FileNotFoundError(u)
        if is_txt(f) and os.path.getsize(f) <= RD_FILE_MAX:
            return [{"uri": u, "mimeType": "text/plain", "text": open(f, "r", encoding="utf-8", errors="replace").read()[:RD_MAX_CHARS]}]
        if os.path.getsize(f) <= 4 * 1048576:
            return [{"uri": u, "mimeType": "application/octet-stream", "blob": base64.b64encode(open(f, "rb").read()).decode("ascii")}]
        raise ValueError("Dosya cok buyuk")
    raise FileNotFoundError(u)

def handle_rpc(msg):
    if not isinstance(msg, dict):
        return {"jsonrpc": "2.0", "id": None, "error": {"code": -32600, "message": "Invalid Request"}}, None
    mid = msg.get("id")
    m = msg.get("method", "")
    params = msg.get("params") or {}
    if "id" not in msg or mid is None:
        return None, None
    try:
        if m == "initialize":
            req_ver = str(params.get("protocolVersion") or "2025-03-26")
            ver = req_ver if req_ver in ("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05") else "2025-03-26"
            sid = uuid.uuid4().hex
            res = {
                "protocolVersion": ver,
                "capabilities": {
                    "tools": {"listChanged": False},
                    "resources": {"subscribe": False, "listChanged": False},
                    "prompts": {"listChanged": False},
                },
                "serverInfo": {"name": "raphael-codespaces-mcp", "title": "Raphael Codespaces MCP", "version": "1.0.0"},
                "instructions": INSTRUCTIONS,
            }
            return {"jsonrpc": "2.0", "id": mid, "result": res}, sid
        if m == "ping":
            return {"jsonrpc": "2.0", "id": mid, "result": {}}, None
        if m == "tools/list":
            return {"jsonrpc": "2.0", "id": mid, "result": {"tools": TOOLS}}, None
        if m == "tools/call":
            r = call_tool(params.get("name"), params.get("arguments"))
            return {"jsonrpc": "2.0", "id": mid, "result": r}, None
        if m == "resources/list":
            return {"jsonrpc": "2.0", "id": mid, "result": {"resources": list_resources()}}, None
        if m == "resources/read":
            return {"jsonrpc": "2.0", "id": mid, "result": {"contents": read_resource(params.get("uri"))}}, None
        if m == "prompts/list":
            return {"jsonrpc": "2.0", "id": mid, "result": {"prompts": [{"name": "codespaces_rules", "description": "Raphael Codespaces MCP usage rules and discipline"}]}}, None
        if m == "prompts/get":
            return {"jsonrpc": "2.0", "id": mid, "result": {"description": "Raphael Codespaces MCP Rules", "messages": [{"role": "user", "content": {"type": "text", "text": INSTRUCTIONS}}]}}, None
        return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32601, "message": "Method not found: " + str(m)}}, None
    except Exception as e:
        return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32000, "message": str(e)}}, None

def parse_req(raw_path, headers):
    u = urlparse(raw_path)
    p = u.path.rstrip("/") or "/"
    qs = parse_qs(u.query)
    tok = (qs.get("token") or qs.get("key") or [""])[0].strip()
    if p.startswith("/mcp/t/"):
        tok = p[7:].split("/", 1)[0]
        p = "/mcp"
    elif p.startswith("/sse/t/"):
        tok = p[7:].split("/", 1)[0]
        p = "/sse"
    elif p.startswith("/messages/t/"):
        tok = p[12:].split("/", 1)[0]
        p = "/messages"
    elif p.startswith("/t/"):
        rest = p[3:].split("/", 1)
        tok = rest[0]
        p = "/" + (rest[1] if len(rest) > 1 else "")
    if not tok:
        h = headers.get("Authorization") or headers.get("X-MCP-Auth") or ""
        if h.lower().startswith("bearer "):
            tok = h[7:].strip()
        elif headers.get("X-API-Key"):
            tok = headers.get("X-API-Key").strip()
    return p, qs, tok

class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a):
        pass
    def cors(self):
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Authorization, Content-Type, Accept, Mcp-Session-Id, Last-Event-ID, X-MCP-Auth, X-API-Key, X-Tunnel-Skip-AntiPhishing-Page")
        self.send_header("Access-Control-Expose-Headers", "Mcp-Session-Id")
    def sj(self, code, obj, extra_headers=None):
        b = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.cors()
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(b)))
        if extra_headers:
            for k, v in extra_headers.items():
                self.send_header(k, v)
        self.end_headers()
        self.wfile.write(b)
    def sempty(self, code, extra_headers=None):
        self.send_response(code)
        self.cors()
        self.send_header("Content-Length", "0")
        if extra_headers:
            for k, v in extra_headers.items():
                self.send_header(k, v)
        self.end_headers()
    def auth_ok(self, tok):
        if not tok or not hmac.compare_digest(tok, TK):
            self.sj(401, {"ok": False, "error": "unauthorized"})
            return False
        return True
    def do_OPTIONS(self):
        self.sempty(204)
    def do_DELETE(self):
        p, _, tok = parse_req(self.path, self.headers)
        if not self.auth_ok(tok):
            return
        self.sempty(200)
    def do_GET(self):
        global CWD
        p, _, tok = parse_req(self.path, self.headers)
        if not self.auth_ok(tok):
            return
        if p == "/health":
            with LK:
                if not os.path.isdir(CWD):
                    CWD = def_cwd()
                c = CWD
                rn = sum(1 for j in JOBS.values() if not j["done"])
            try:
                cfu = open(os.path.join(M, "cf.url"), encoding="utf-8").read().strip() if os.path.isfile(os.path.join(M, "cf.url")) else ""
            except Exception:
                cfu = ""
            return self.sj(200, {"ok": True, "mcp": True, "cs": get_cs(), "cwd": c, "up": int(time.time() - ST), "running": rn, "undo": ucnt(), "cf_url": cfu, "ver": 1, "tools": len(TOOLS)})
        if p == "/sse":
            sid = uuid.uuid4().hex
            q = Queue()
            with SSE_LOCK:
                SSE_QUEUES[sid] = q
            self.send_response(200)
            self.cors()
            self.send_header("Content-Type", "text/event-stream; charset=utf-8")
            self.send_header("Cache-Control", "no-cache")
            self.send_header("Connection", "keep-alive")
            self.end_headers()
            try:
                ep = "/messages/t/" + tok + "?sessionId=" + sid
                self.wfile.write(("event: endpoint\ndata: " + ep + "\n\n").encode("utf-8"))
                self.wfile.flush()
                while True:
                    try:
                        item = q.get(timeout=15)
                        self.wfile.write(("event: message\ndata: " + json.dumps(item, ensure_ascii=False) + "\n\n").encode("utf-8"))
                        self.wfile.flush()
                    except Empty:
                        self.wfile.write(b": ping\n\n")
                        self.wfile.flush()
            except Exception:
                pass
            finally:
                with SSE_LOCK:
                    SSE_QUEUES.pop(sid, None)
            return
        if p == "/mcp":
            self.send_response(405)
            self.cors()
            self.send_header("Allow", "POST, DELETE, OPTIONS")
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        self.sj(404, {"ok": False, "error": "not-found"})
    def do_POST(self):
        p, qs, tok = parse_req(self.path, self.headers)
        if not self.auth_ok(tok):
            return
        try:
            n = int(self.headers.get("Content-Length", "0") or 0)
            if n > 16 * 1048576:
                return self.sj(413, {"ok": False, "error": "too-large"})
            raw = self.rfile.read(n).decode("utf-8") if n > 0 else "{}"
            data = json.loads(raw)
        except Exception as e:
            return self.sj(400, {"jsonrpc": "2.0", "id": None, "error": {"code": -32700, "message": "Parse error: " + str(e)}})
        if p == "/messages":
            sid = (qs.get("sessionId") or [""])[0]
            with SSE_LOCK:
                q = SSE_QUEUES.get(sid)
            if isinstance(data, list):
                for item in data:
                    resp, _ = handle_rpc(item)
                    if resp and q:
                        q.put(resp)
            else:
                resp, _ = handle_rpc(data)
                if resp and q:
                    q.put(resp)
            return self.sempty(202)
        if p != "/mcp":
            return self.sj(404, {"ok": False, "error": "not-found"})
        if isinstance(data, list):
            out = []
            sess = None
            for item in data:
                r, s = handle_rpc(item)
                if s:
                    sess = s
                if r is not None:
                    out.append(r)
            if not out:
                return self.sempty(202)
            eh = {"Mcp-Session-Id": sess} if sess else None
            return self.sj(200, out, eh)
        r, s = handle_rpc(data)
        if r is None:
            return self.sempty(202)
        eh = {"Mcp-Session-Id": s} if s else None
        return self.sj(200, r, eh)

if __name__ == "__main__":
    port = int(os.environ.get("RPH_MCP_PORT", "7789"))
    ThreadingHTTPServer.allow_reuse_address = True
    ThreadingHTTPServer.daemon_threads = True
    ThreadingHTTPServer(("0.0.0.0", port), H).serve_forever()
