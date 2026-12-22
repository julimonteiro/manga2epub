#!/bin/bash
# Install (or remove with "uninstall") the small LAN server that hands out android-launcher/dist/l.apk on port 8777.
# Usage: scripts/install_apk_service.sh [uninstall]
set -e
LABEL="dev.jcmonteiro.manga-kindle.launcher-apk"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
DOMAIN="gui/$(id -u)"
PY="$ROOT/.venv/bin/python"
[ -x "$PY" ] || PY="$(command -v python3)"

if [ "$1" = "uninstall" ]; then
    launchctl bootout "$DOMAIN/$LABEL" 2>/dev/null || true
    rm -f "$PLIST"
    echo "APK service removed."
    exit 0
fi

mkdir -p "$HOME/Library/LaunchAgents" "$ROOT/logs" "$ROOT/android-launcher/dist"
cat > "$PLIST" <<PLIST_EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key><string>$LABEL</string>
    <key>ProgramArguments</key>
    <array><string>$PY</string><string>-m</string><string>http.server</string><string>8777</string><string>--bind</string><string>0.0.0.0</string><string>--directory</string><string>$ROOT/android-launcher/dist</string></array>
    <key>WorkingDirectory</key><string>$ROOT</string>
    <key>RunAtLoad</key><true/>
    <key>KeepAlive</key><true/>
    <key>StandardOutPath</key><string>$ROOT/logs/launcher-apk.log</string>
    <key>StandardErrorPath</key><string>$ROOT/logs/launcher-apk.log</string>
</dict>
</plist>
PLIST_EOF
launchctl bootout "$DOMAIN/$LABEL" 2>/dev/null || true
launchctl bootstrap "$DOMAIN" "$PLIST"
echo "APK service running on port 8777 (serves android-launcher/dist)."
