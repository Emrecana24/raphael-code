#!/usr/bin/env bash
M="$HOME/.raphael-mcp"
B="$HOME/.raphael-cs"
P="${RPH_MCP_PORT:-7789}"

load_env() {
  eval "$(python3 - <<'PY' 2>/dev/null
import os, json, shlex
vals = {}
for p in ("/workspaces/.codespaces/shared/user-secrets-envs.json", "/workspaces/.codespaces/shared/environment-variables.json"):
    if os.path.isfile(p):
        try:
            d = json.load(open(p, encoding="utf-8"))
            for k in ("CODESPACE_NAME", "GITHUB_TOKEN", "GITHUB_SERVER_URL", "GITHUB_REPOSITORY", "RPH_CS_BOOT"):
                v = str(d.get(k) or "").strip()
                if v and not vals.get(k): vals[k] = v
        except Exception: pass
if not vals.get("CODESPACE_NAME") and os.path.isfile("/workspaces/.codespaces/shared/merged_devcontainer.json"):
    try:
        md = json.load(open("/workspaces/.codespaces/shared/merged_devcontainer.json", encoding="utf-8"))
        v = str((md.get("remoteEnv") or {}).get("CODESPACE_NAME") or "").strip()
        if v: vals["CODESPACE_NAME"] = v
    except Exception: pass
for k, v in vals.items():
    if not os.environ.get(k, "").strip():
        print(f"export {k}={shlex.quote(v)}")
PY
)" || true
}

ensure_key() {
  python3 - <<'PY' 2>/dev/null
import os, json, hashlib, secrets
M = os.path.expanduser("~/.raphael-mcp")
os.makedirs(M, exist_ok=True)
kf = os.path.join(M, "mcp.key")
ovr = os.environ.get("RPH_MCP_TOKEN_OVERRIDE", "").strip()
old = ""
try: old = open(kf, encoding="utf-8").read().strip()
except Exception: pass
tok = ""
if ovr:
    tok = ovr
else:
    cs = os.environ.get("CODESPACE_NAME", "").strip()
    raw = os.environ.get("RPH_CS_BOOT", "").strip()
    if raw and cs:
        try:
            seed = str(json.loads(raw).get("seed") or "").strip()
            if seed:
                tok = hashlib.sha256((seed + ":mcp:" + cs).encode("utf-8")).hexdigest()[:32]
        except Exception:
            pass
if not tok:
    tok = old if old else secrets.token_hex(16)
changed = tok != old
if changed or not os.path.isfile(kf):
    with open(kf, "w", encoding="utf-8") as f: f.write(tok)
    os.chmod(kf, 0o600)
print("CHANGED" if changed else "OK")
PY
}

cfbin() {
  if [ -x "$B/cloudflared" ]; then echo "$B/cloudflared"; return 0; fi
  if [ -x "$M/cloudflared" ]; then echo "$M/cloudflared"; return 0; fi
  command -v cloudflared 2>/dev/null && return 0
  return 1
}

url() { [ -n "${CODESPACE_NAME:-}" ] && echo "https://${CODESPACE_NAME}-${P}.app.github.dev" || echo ""; }
cfurl() { cat "$M/cf.url" 2>/dev/null; }
tk() { cat "$M/mcp.key" 2>/dev/null; }

alive() {
  local p; p=$(cat "$M/server.pid" 2>/dev/null)
  if [ -n "$p" ] && kill -0 "$p" 2>/dev/null && grep -qa "mcp_server.py" "/proc/$p/cmdline" 2>/dev/null; then return 0; fi
  p=$(cat "$M/loop.pid" 2>/dev/null)
  [ -n "$p" ] && kill -0 "$p" 2>/dev/null && grep -qa "mcpctl.sh" "/proc/$p/cmdline" 2>/dev/null
}
cfalive() {
  local p; p=$(cat "$M/cfloop.pid" 2>/dev/null)
  [ -n "$p" ] && kill -0 "$p" 2>/dev/null && grep -qa "mcpctl.sh" "/proc/$p/cmdline" 2>/dev/null
}
healthy() { curl -fsS -m 3 -H "Authorization: Bearer $(tk)" "http://127.0.0.1:$P/health" >/dev/null 2>&1; }

lock_start() {
  local i=0
  while ! mkdir "$M/.start.lock" 2>/dev/null; do
    local lp; lp=$(cat "$M/.start.lock/pid" 2>/dev/null)
    if [ -n "$lp" ] && ! kill -0 "$lp" 2>/dev/null; then rm -rf "$M/.start.lock"; continue; fi
    i=$((i+1)); [ $i -ge 20 ] && break
    sleep 0.25
  done
  echo $$ > "$M/.start.lock/pid" 2>/dev/null || true
  trap 'rm -rf "$M/.start.lock" 2>/dev/null || true' EXIT
}

case "$1" in
 _loop)
  echo $$ > "$M/loop.pid"
  while [ ! -f "$M/.stop" ]; do
    python3 "$M/mcp_server.py" >>"$M/mcp_server.log" 2>&1 &
    echo $! > "$M/server.pid"
    wait $!
    [ -f "$M/.stop" ] && break
    sleep 1
  done ;;
 _cfloop)
  echo $$ > "$M/cfloop.pid"
  FAIL=0
  while [ ! -f "$M/.stop" ]; do
    CF=$(cfbin)
    if [ -z "$CF" ]; then
      curl -fsSL --retry 2 -o "$M/cloudflared.tmp" https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64 && chmod +x "$M/cloudflared.tmp" && mv -f "$M/cloudflared.tmp" "$M/cloudflared"
      CF=$(cfbin)
      [ -z "$CF" ] && { sleep 15; continue; }
    fi
    : > "$M/cf.log"; rm -f "$M/cf.url"; T0=$(date +%s)
    "$CF" tunnel --url "http://127.0.0.1:$P" --no-autoupdate --metrics 127.0.0.1:0 >>"$M/cf.log" 2>&1 &
    CFP=$!; echo $CFP > "$M/cf.pid"
    (for i in $(seq 1 60); do
      [ -f "$M/.stop" ] && break
      U=$(grep -oE "https://[a-z0-9-]+\.trycloudflare\.com" "$M/cf.log" 2>/dev/null | head -n1)
      if [ -n "$U" ]; then
        echo "$U" > "$M/cf.url"
        echo "[$(date -u +%T)] MCP_TUN_OK $U" >>"$M/cfloop.log"
        break
      fi
      sleep 1
    done) & LP=$!
    wait $CFP; kill $LP 2>/dev/null || true
    [ -f "$M/.stop" ] && break
    DT=$(( $(date +%s) - T0 ))
    if [ -s "$M/cf.url" ] && [ "$DT" -ge 30 ]; then FAIL=0; W=5
    else FAIL=$((FAIL+1)); W=$((FAIL * 15)); [ "$W" -gt 120 ] && W=120; echo "[$(date -u +%T)] MCP_TUN_ERR fail=$FAIL wait=${W}s" >>"$M/cfloop.log"; fi
    sleep $W
  done ;;
 start)
  mkdir -p "$M/jobs" "$M/undo"
  lock_start; load_env
  rm -f "$M/.stop"
  touch "$M/.enabled"
  KR=$(ensure_key)
  if [ "$KR" = "CHANGED" ] && alive; then
    p=$(cat "$M/server.pid" 2>/dev/null)
    [ -n "$p" ] && kill "$p" 2>/dev/null || true
    sleep 1.0
  fi
  if ! alive; then
    setsid nohup bash "$M/mcpctl.sh" _loop >"$M/loop.log" 2>&1 </dev/null &
    for _ in 1 2 3 4 5 6; do alive && break; sleep 0.5; done
  fi
  if ! cfalive; then
    setsid nohup bash "$M/mcpctl.sh" _cfloop >>"$M/cfloop.log" 2>&1 </dev/null &
  fi
  for i in $(seq 1 20); do healthy && break; sleep 0.5; done
  if [ ! -s "$M/cf.url" ]; then
    for i in $(seq 1 24); do [ -s "$M/cf.url" ] && break; sleep 0.5; done
  fi
  if healthy; then echo "MCP_OK"; else echo "MCP_HEALTH_FAIL"; fi
  echo "URL: $(url)"
  echo "CF_URL: $(cfurl)"
  echo "TOKEN: $(tk)" ;;
 stop)
  rm -f "$M/.enabled"
  touch "$M/.stop"
  for pf in cfloop.pid cf.pid loop.pid server.pid; do
    p=$(cat "$M/$pf" 2>/dev/null)
    [ -n "$p" ] && kill -0 "$p" 2>/dev/null && grep -qaE "mcpctl\.sh|mcp_server\.py|127\.0\.0\.1:${P}" "/proc/$p/cmdline" 2>/dev/null && kill "$p" 2>/dev/null || true
  done
  sleep 0.5
  for pf in cf.pid server.pid; do
    p=$(cat "$M/$pf" 2>/dev/null)
    [ -n "$p" ] && kill -0 "$p" 2>/dev/null && grep -qaE "mcp_server\.py|127\.0\.0\.1:${P}" "/proc/$p/cmdline" 2>/dev/null && kill -9 "$p" 2>/dev/null || true
  done
  rm -f "$M/cf.url" "$M/loop.pid" "$M/server.pid" "$M/cfloop.pid" "$M/cf.pid"
  rm -rf "$M/.start.lock"
  echo "MCP_STOPPED" ;;
 status)
  load_env
  if alive; then echo "RUNNING"; else echo "STOPPED"; fi
  echo "ENABLED: $([ -f "$M/.enabled" ] && echo yes || echo no)"
  echo "URL: $(url)"
  echo "CF_URL: $(cfurl)"
  echo "TOKEN: $(tk)"
  curl -sS -m 3 -H "Authorization: Bearer $(tk)" "http://127.0.0.1:$P/health" || true
  echo "" ;;
 *)
  echo "Kullanim: mcpctl.sh {start|stop|status}" ;;
esac
