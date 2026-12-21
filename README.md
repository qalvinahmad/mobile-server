# Mobile Server

A Debian server on your Android phone. No root, no Termux.

Mobile Server runs Debian 12 under proot and supervises nginx, PHP, Node.js, MariaDB,
PostgreSQL, SSH and cron from one app. Publish it through a Cloudflare Tunnel without
opening a port on your router.

| Screen | What it does |
| --- | --- |
| **Home** | Start and stop the server, live CPU, memory, storage and network |
| **Services** | Processes, workers, containers, devices, runtimes, databases and scheduled jobs |
| **Projects** | Sites, apps and workers, each with its own port and runtime |
| **Terminal** | A real shell inside Debian |
| **Tunnel** | Cloudflare Tunnel connector and public routes |

**Settings** opens from the gear icon at the top right of Home. Connect a Telegram bot there to
get a message when [something goes down](docs/alerts.md).

| Home | Services | Workers | Alerts |
| --- | --- | --- | --- |
| ![Home](docs/screenshots/home.png) | ![Services](docs/screenshots/services.png) | ![Workers](docs/screenshots/workers.png) | ![Telegram alerts](docs/screenshots/alerts.png) |

## Before you rely on it

It suits personal projects, demos, bots and internal tools. It is not a replacement for a
hosted server when downtime costs money:

- After a reboot, or when Android kills the app, the server stays down until you open the app
  and start it, unless you turn on **Start automatically** in Settings. Even then, a phone with a
  screen lock has to be unlocked once after a reboot before the server can start.
- Processes run without the isolation of containers or separate users.
- Backups are made by hand.

[Android background limits](docs/android.md) lists what to set on the phone.

## Build

You need JDK 17 or newer and the Android SDK (platform 36).

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The app needs an arm64 device on Android 10 or newer. See [docs/building.md](docs/building.md)
for signed releases.

## Documentation

- [Features](docs/features.md)
- [Telegram alerts](docs/alerts.md)
- [Traffic and limits](docs/traffic.md), [Uptime](docs/uptime.md), [Resource management](docs/resources.md)
- [Security](docs/security.md)
- [Design system](docs/design.md)
- [Backend](docs/backend.md), [Containers](docs/containers.md), [Several phones](docs/devices.md)
- [Projects](docs/projects.md), [Runtimes](docs/runtimes.md), [Schedules](docs/schedules.md)
- [Tunnel](docs/tunnel.md), [Backup](docs/backup.md), [Terminal](docs/terminal.md)
- [Android background limits](docs/android.md), [Troubleshooting](docs/troubleshooting.md)

## Credits and licence

GPL-3.0. Mobile Server is a modified version of
[AndroidVPS](https://github.com/bayurifkialghifari/android-vps) by bayurifkialghifari. It
bundles proot and its loader from [Homedroid](https://github.com/sudiptacmd/homedroid)
(GPL-2.0-or-later) and [cloudflared](https://github.com/cloudflare/cloudflared) (Apache-2.0).
The interface uses the [Geist](https://github.com/vercel/geist-font) font (OFL-1.1),
[Lucide](https://lucide.dev) icons (ISC) and [Haze](https://github.com/chrisbanes/haze) (Apache-2.0).
The Geist and Lucide licence texts are in `app/src/main/assets/licenses/`.

Cloudflare is a trademark of Cloudflare, Inc. This project is not affiliated with it.
