# Android launcher notes

Minimal One UI style launcher built on Olauncher (GPL-3.0). Package `dev.jcmonteiro.launcher`.

## Gestures on the home screen
- Swipe right to left: app drawer. Swipe left to right: Phone. Swipe down: search (apps, web, Play Store). Swipe up: notifications.
- Double tap: lock the screen (needs the accessibility service turned on once).
- Long press on an empty area: settings. Long press on the on-call label: pick the on-call apps.
- Tap the temperature: weather app (chosen the first time). Tap the date or clock: calendar or clock app.

## Search
- Shows the last 4 apps when empty. Typing filters apps; rows below offer web search and Play Store.
- `!w`, `!yt`, `!maps` search a site, `!ps` the Play Store, `!m` opens the manga app. Math like `12*8` shows `= 96`; tap to copy.
- The first web search asks which browser to use. Search engine (Google or DuckDuckGo) is in settings.

## Work profile and on-call
- Work apps are hidden while the work profile is paused; the launcher never pauses or enables it.
- On-call mode (manual toggle) swaps the home for a chosen app list and only appears while the work profile is running.

## Other features
Binary clock, quiet hours, next calendar event, "Now" manga card (from the manga server `/api/agora`), faded unused apps.

## Build and update
- Build and publish: `scripts/publish_launcher.sh` (writes `android-launcher/dist/l.apk`).
- A launchd service serves that folder on port 8777: `scripts/install_apk_service.sh` (remove with `uninstall`).
- On the phone, settings > "Update launcher" downloads `http://192.168.15.3:8777/l.apk` (or `Julios-Mac-mini.local`) and installs over the current app. LAN only.
- The first install of a build that has the Update row must be done by opening the link in the phone browser.
- The APK embeds the manga server token from `android/local.properties`; keep the service on the home network only.

## Not verified on a device yet
Icon rendering, gestures, work profile behaviour, double tap lock, weather, location prompt, calendar permission, self update.
