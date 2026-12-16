#!/usr/bin/env bash
# Raphael CS kurulum + baslatma. Idempotent: postCreateCommand ve postStartCommand (her acilista) bunu calistirir.
SDIR="$(cd "$(dirname "$0")" && pwd)"
B="$HOME/.raphael-cs"
mkdir -p "$B/jobs" "$B/undo" "$B/tmp_pull"
M="$HOME/.raphael-mcp"
mkdir -p "$M/jobs" "$M/undo"
for fn in server.py csctl.sh boot.py gist_sync.py; do
  [ -f "$SDIR/$fn" ] && cp -f "$SDIR/$fn" "$B/$fn"
done
for fn in mcp_server.py mcpctl.sh; do
  [ -f "$SDIR/$fn" ] && cp -f "$SDIR/$fn" "$M/$fn"
done
chmod +x "$B/csctl.sh" "$M/mcpctl.sh" 2>/dev/null
# cloudflared (yedek yol) arka planda indirilir; ana yol bundan etkilenmez
if [ ! -x "$B/cloudflared" ]; then
  nohup bash -c "curl -fsSL --retry 3 -o \"$B/cloudflared.tmp\" https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64 && chmod +x \"$B/cloudflared.tmp\" && mv -f \"$B/cloudflared.tmp\" \"$B/cloudflared\"" >/dev/null 2>&1 </dev/null &
fi
bash "$B/csctl.sh" start
if [ -f "$M/.enabled" ] && [ -x "$M/mcpctl.sh" ]; then
  bash "$M/mcpctl.sh" start >/tmp/rph-mcp-start.log 2>&1 || true
fi
exit 0
