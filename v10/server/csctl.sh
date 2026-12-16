#!/usr/bin/env bash
B="$HOME/.raphael-cs"; P="${RPH_CS_PORT:-7788}"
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
url() { echo "https://${CODESPACE_NAME}-${P}.app.github.dev"; }
cfurl() { cat "$B/cf.url" 2>/dev/null; }
tk() { cat "$B/secret.key" 2>/dev/null; }
alive() {
  local p; p=$(cat "$B/server.pid" 2>/dev/null)
  if [ -n "$p" ] && kill -0 "$p" 2>/dev/null && grep -qa "server.py" "/proc/$p/cmdline" 2>/dev/null; then return 0; fi
  p=$(cat "$B/loop.pid" 2>/dev/null)
  [ -n "$p" ] && kill -0 "$p" 2>/dev/null && grep -qa "_loop" "/proc/$p/cmdline" 2>/dev/null
}
cfalive() { local p; p=$(cat "$B/cfloop.pid" 2>/dev/null); [ -n "$p" ] && kill -0 "$p" 2>/dev/null && grep -qa "_cfloop" "/proc/$p/cmdline" 2>/dev/null; }
portpubalive() { local p; p=$(cat "$B/portpub.pid" 2>/dev/null); [ -n "$p" ] && kill -0 "$p" 2>/dev/null && grep -qa "_portpub" "/proc/$p/cmdline" 2>/dev/null; }
healthy() { curl -fsS -m 3 -H "Authorization: Bearer $(tk)" "http://127.0.0.1:$P/health" >/dev/null 2>&1; }
lock_start() {
  local i=0
  while ! mkdir "$B/.start.lock" 2>/dev/null; do
    local lp; lp=$(cat "$B/.start.lock/pid" 2>/dev/null)
    if [ -n "$lp" ] && ! kill -0 "$lp" 2>/dev/null; then rm -rf "$B/.start.lock"; continue; fi
    i=$((i+1)); [ $i -ge 20 ] && break
    sleep 0.25
  done
  echo $$ > "$B/.start.lock/pid" 2>/dev/null || true
  trap 'rm -rf "$B/.start.lock" 2>/dev/null || true' EXIT
}
case "$1" in
 _loop) echo $$ > "$B/loop.pid"; while [ ! -f "$B/.stop" ]; do python3 "$B/server.py" >>"$B/server.log" 2>&1 & echo $! > "$B/server.pid"; wait $!; [ -f "$B/.stop" ] && break; sleep 1; done ;;
 _cfloop)
  # Yedek yol: cloudflared hizli tunel + URL'yi Gist'e yazar. Sadece gist.json varsa anlamlidir.
  echo $$ > "$B/cfloop.pid"; FAIL=0
  while [ ! -f "$B/.stop" ]; do
    [ -f "$B/gist.json" ] || { sleep 30; continue; }
    if [ ! -x "$B/cloudflared" ]; then sleep 10; continue; fi
    : > "$B/cf.log"; rm -f "$B/cf.url"; T0=$(date +%s)
    "$B/cloudflared" tunnel --url "http://127.0.0.1:$P" --no-autoupdate --metrics 127.0.0.1:0 >>"$B/cf.log" 2>&1 & CFP=$!
    echo $CFP > "$B/cf.pid"
    (for i in $(seq 1 60); do
      [ -f "$B/.stop" ] && break
      U=$(grep -oE "https://[a-z0-9-]+\.trycloudflare\.com" "$B/cf.log" 2>/dev/null | head -n1)
      if [ -n "$U" ]; then
        echo "$U" > "$B/cf.url"
        echo "[$(date -u +%T)] TUN_OK $U" >>"$B/cfloop.log"
        for r in 1 2 3; do python3 "$B/gist_sync.py" >>"$B/cfloop.log" 2>&1 && break; sleep 3; done
        break
      fi
      sleep 1
    done) & LP=$!
    wait $CFP; kill $LP 2>/dev/null || true; [ -f "$B/.stop" ] && break
    DT=$(( $(date +%s) - T0 ))
    if [ -s "$B/cf.url" ] && [ "$DT" -ge 30 ]; then FAIL=0; W=5
    else FAIL=$((FAIL+1)); W=$((FAIL * 25)); [ "$W" -gt 180 ] && W=180; echo "[$(date -u +%T)] TUN_ERR fail=$FAIL wait=${W}s: $(tail -n2 "$B/cf.log" 2>/dev/null | tr "\n" " ")" >>"$B/cfloop.log"; fi
    sleep $W
  done ;;
 _portpub)
  # Ek deneme (telefon zaten Tunnel API ile aciyor). Basarisiz olursa sorun degil.
  echo $$ > "$B/portpub.pid"; load_env; CSN="${CODESPACE_NAME:-}"
  [ -z "$CSN" ] && exit 0
  command -v gh >/dev/null 2>&1 || exit 0
  for i in $(seq 1 8); do
    [ -f "$B/.stop" ] && break
    if gh codespace ports visibility "$P:public" -c "$CSN" >>"$B/port.log" 2>&1; then
      echo "[$(date -u +%T)] PORT_PUBLIC_OK $P" >>"$B/port.log"; break
    fi
    sleep 5
  done ;;
 start)
  mkdir -p "$B/jobs" "$B/undo" "$B/tmp_pull"
  lock_start; load_env; rm -f "$B/.stop"
  BR=$(python3 "$B/boot.py" 2>>"$B/boot.log"); echo "[$(date -u +%T)] boot: $BR" >>"$B/boot.log"
  # token degistiyse calisan sunucu eski anahtarla duruyordur -> oldur, _loop yeniden baslatir
  if [ "$BR" = "CHANGED" ] && alive; then p=$(cat "$B/server.pid" 2>/dev/null); [ -n "$p" ] && kill "$p" 2>/dev/null; sleep 1.2; fi
  if ! alive; then
    setsid nohup bash "$B/csctl.sh" _loop >"$B/loop.log" 2>&1 </dev/null &
    for _ in 1 2 3 4 5 6; do alive && break; sleep 0.5; done
  fi
  if ! cfalive; then
    setsid nohup bash "$B/csctl.sh" _cfloop >>"$B/cfloop.log" 2>&1 </dev/null &
  fi
  if [ -n "${CODESPACE_NAME:-}" ] && ! portpubalive; then
    : > "$B/port.log"
    setsid nohup bash "$B/csctl.sh" _portpub >/dev/null 2>&1 </dev/null &
  fi
  for i in $(seq 1 24); do healthy && break; sleep 0.5; done
  if healthy; then echo "SERVER_OK"; else echo "SERVER_HEALTH_FAIL (bkz. $B/server.log)"; fi
  echo "URL: $(url)"; echo "CF_URL: $(cfurl)"; echo "TOKEN_SET: $([ -s "$B/secret.key" ] && echo yes || echo no)" ;;
 stop)
  touch "$B/.stop"
  for pf in loop.pid server.pid cfloop.pid cf.pid portpub.pid; do
    p=$(cat "$B/$pf" 2>/dev/null)
    [ -n "$p" ] && kill -0 "$p" 2>/dev/null && grep -qaE "csctl\.sh|server\.py|cloudflared" "/proc/$p/cmdline" 2>/dev/null && kill "$p" 2>/dev/null || true
  done
  pkill -f "_cfloop" 2>/dev/null || true; pkill -f "_portpub" 2>/dev/null || true; pkill -f "$B/server.py" 2>/dev/null || true; pkill -f "$B/cloudflared" 2>/dev/null || true
  rm -f "$B/cf.url"; rm -rf "$B/.start.lock"; echo "DURDURULDU" ;;
 status) load_env; if alive; then echo "CALISIYOR (PID $(cat "$B/server.pid"))"; else echo "DURMUS"; fi; echo "URL: $(url)"; echo "CF_URL: $(cfurl)"; curl -sS -H "Authorization: Bearer $(tk)" "http://127.0.0.1:$P/health"; echo "" ;;
 uninstall) load_env; bash "$B/csctl.sh" stop; rm -rf "$B"; echo "SILINDI" ;;
 *) echo "Kullanim: csctl.sh {start|stop|status|uninstall}" ;;
esac
