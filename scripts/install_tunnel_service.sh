#!/bin/bash
# Install (or remove with "uninstall") the Cloudflare Tunnel that exposes the web app outside the home network.
# Remote requests need the token stored in .webapp_token (see webapp.py).
# Usage: scripts/install_tunnel_service.sh [uninstall]
# Setup done once: cloudflared tunnel create manga-kindle && cloudflared tunnel route dns manga-kindle manga.jcmonteiro.dev
set -e
TUNNEL_ID="e99c3434-f055-4818-a8a1-015b15d9dc03"
HOSTNAME_PUBLIC="manga.jcmonteiro.dev"
LABEL="dev.jcmonteiro.manga-kindle.tunnel"
CONF_DIR="$HOME/.cloudflared"
CONF="$CONF_DIR/manga-kindle.yml"
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
DOMAIN="gui/$(id -u)"
CF="$(command -v cloudflared || echo /opt/homebrew/bin/cloudflared)"

if [ "$1" = "uninstall" ]; then
    launchctl bootout "$DOMAIN/$LABEL" 2>/dev/null || true
    rm -f "$PLIST"
    echo "Tunnel service removed."
    exit 0
fi

cat > "$CONF" <<CONF_EOF
tunnel: $TUNNEL_ID
credentials-file: $CONF_DIR/$TUNNEL_ID.json
ingress:
  - hostname: $HOSTNAME_PUBLIC
    service: http://127.0.0.1:8766
  - service: http_status:404
CONF_EOF

mkdir -p "$HOME/Library/LaunchAgents" "$(dirname "$0")/../logs"
LOG="$(cd "$(dirname "$0")/.." && pwd)/logs/tunnel.log"
cat > "$PLIST" <<PLIST_EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key><string>$LABEL</string>
    <key>ProgramArguments</key>
    <array><string>$CF</string><string>--no-autoupdate</string><string>--config</string><string>$CONF</string><string>tunnel</string><string>run</string></array>
    <key>RunAtLoad</key><true/>
    <key>KeepAlive</key><true/>
    <key>StandardOutPath</key><string>$LOG</string>
    <key>StandardErrorPath</key><string>$LOG</string>
</dict>
</plist>
PLIST_EOF

launchctl bootout "$DOMAIN/$LABEL" 2>/dev/null || true
launchctl bootstrap "$DOMAIN" "$PLIST"
echo "Tunnel running: https://$HOSTNAME_PUBLIC (starts at login, restarts if it crashes)."
