<p align="center"><img src="docs/assets/icon.png" width="96" alt="Mobile Server icon" /></p>

<p align="center">
  <img src="docs/assets/banner.png" alt="Mobile Server: a Debian server on your Android phone" width="100%">
</p>

<p align="center">
  <a href="https://github.com/qalvinahmad/mobile-server/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/qalvinahmad/mobile-server?color=F6821F&label=release"></a>
  <a href="https://github.com/qalvinahmad/mobile-server/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/qalvinahmad/mobile-server/ci.yml?branch=main&label=CI"></a>
  <img alt="Android 10 or newer, arm64" src="https://img.shields.io/badge/Android-10%2B%20arm64-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin and Jetpack Compose" src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white">
  <a href="LICENSE"><img alt="GPL-3.0" src="https://img.shields.io/badge/licence-GPL--3.0-blue"></a>
</p>

<p align="center">
  <b><a href="https://github.com/qalvinahmad/mobile-server/releases/latest">Download the APK</a></b> ·
  <a href="#features">Features</a> ·
  <a href="#screens">Screens</a> ·
  <a href="docs/architecture.md">How it works</a> ·
  <a href="#documentation">Documentation</a>
</p>

# Mobile Server

A Debian server on your Android phone. No root, no Termux.

Mobile Server runs Debian 12 under proot and supervises nginx, PHP, Node.js, MariaDB,
PostgreSQL, SSH and cron from one app. Publish it through a Cloudflare Tunnel without opening a
port on your router, watch it from Home, and get a Telegram message when something goes down.

## Demo

<p align="center">
  <img src="docs/assets/demo.gif" alt="Scrolling Home, then Services → Uptime, Projects and Terminal" width="300">
</p>

**In 25 seconds:** Home with live CPU, memory, network and battery, smart resource management and
traffic per day, month and project. Then uptime per service and project, three running projects
(a static site, a PHP API and a Node.js app) and a shell inside Debian. Everything runs on the
phone itself:

```text
root@vps:~# nginx -v
nginx version: nginx/1.22.1
root@vps:~# node -v
v22.14.0
root@vps:~# curl -s localhost:8082
{"shop":"open","php":"8.2.37"}
```

Recorded on an Android 11 emulator with the debug build.

<a id="screens"></a>

![Home, resources, uptime, projects, security and terminal](docs/assets/screens.png)

| Home | Resources | Traffic | Services |
| --- | --- | --- | --- |
| ![Home](docs/screenshots/home.png) | ![Resources](docs/screenshots/resources.png) | ![Traffic](docs/screenshots/traffic.png) | ![Services](docs/screenshots/services.png) |
| **Uptime** | **Projects** | **Terminal** | **Tunnel** |
| ![Uptime](docs/screenshots/uptime.png) | ![Projects](docs/screenshots/projects.png) | ![Terminal](docs/screenshots/terminal.png) | ![Cloudflare Tunnel](docs/screenshots/tunnel.png) |
| **Backups** | **Security** | **Workers** | **Telegram alerts** |
| ![Backups](docs/screenshots/backups.png) | ![Security](docs/screenshots/security.png) | ![Workers](docs/screenshots/workers.png) | ![Telegram alerts](docs/screenshots/alerts.png) |

## Features

| | |
| --- | --- |
| **Debian 12, no root** | Downloaded once into app storage and run under proot. A real `apt`, `bash` and Terminal. |
| **Web stack** | nginx on 8080 or Caddy, PHP-FPM 8.1 to 8.6 with Composer, MariaDB, PostgreSQL, Supervisor, cron and OpenSSH. |
| **Projects** | Sites, apps and workers, each with its own port and runtime: PHP, static, Node.js (nvm, PM2), Python (uv), Go and Rust. Git clone, health checks and logs per project. |
| **Public URL** | Cloudflare Tunnel with a connector token. Add hostnames and DNS records from the app. |
| **Monitoring** | Live CPU, memory, storage, network and battery time left. Traffic in and out per day, month and site, with peaks, averages and CSV export. |
| **Uptime** | Availability per service, project and paired phone for 30 days and 12 months, downtime history, restarts and response time. |
| **Smart resources** | When the phone is hot, low on battery or short on memory, heavy services run at a lower priority, then pause, and come back once it recovers. |
| **Security** | Open port scan, app lock with fingerprint or screen lock, IP allowlist for the web server, audit log. |
| **Backups** | Daily or weekly `.tar.gz` of projects and database dumps, SHA-256 checked, copied to a folder you pick, with a safety backup before every restore. |
| **Self-healing and alerts** | Crashed services restart with backoff and are tried again later if they give up. Info, warning and critical alerts as notifications and Telegram messages. |
| **Several phones** | Pair phones on the same network to share the load of a project, with node health, failover and requests per phone. |
| **More** | Docker images through proot, a Supabase-compatible backend, start after reboot, automatic update check from GitHub releases. |

See [docs/features.md](docs/features.md) for the full list with the status of each part.

## Tech stack

| Area | Choice |
| --- | --- |
| App | Kotlin 2.2, coroutines and `StateFlow`, Jetpack Compose with Material 3 |
| Look | Geist and Geist Mono, Lucide icons, Haze progressive blur; see the [design system](docs/design.md) |
| Android | minSdk 29 (Android 10), targetSdk 36, arm64, foreground service with wake locks |
| Linux | Debian 12 arm64 under proot with seccomp |
| Server | nginx or Caddy, PHP-FPM, Node.js, MariaDB, PostgreSQL, Supervisor, cron, OpenSSH, cloudflared |
| Networking | OkHttp, Cloudflare API, AES-256-GCM between paired phones |
| Build and CI | Gradle Kotlin DSL; GitHub Actions run unit tests and lint, and sign and publish each release |

[docs/architecture.md](docs/architecture.md) explains how the pieces fit together.

```mermaid
flowchart LR
    U["Visitors"] --> CF["Cloudflare Tunnel"]
    L["Same Wi-Fi"] --> W
    CF --> W["nginx or Caddy :8080"]
    W --> P["Projects: PHP, Node.js, Python, Go, Rust"]
    P --> D["MariaDB, PostgreSQL"]
    A["Android app"] -- "proot" --> W
    A --> M["Monitors"] --> T["Notifications and Telegram"]
```

## Install

1. Download `mobile-server-<version>.apk` from the
   [latest release](https://github.com/qalvinahmad/mobile-server/releases/latest) on an arm64
   phone with Android 10 or newer, and install it.
2. Open the app and install Debian, then the stack. It downloads about 200 MB.
3. Tap **Start server** and open the address shown on Home from another device on the same Wi-Fi.
4. Add a project in **Projects**, and a Cloudflare connector token in **Tunnel** for a public URL.

New versions show on Home and as a notification. Installing still takes a tap.

> Installed v0.9.0 or older? v0.10.0 is signed with a new key. Back up in Settings, uninstall
> the old app once, then install the new one.

## Before you rely on it

It suits personal projects, demos, bots and internal tools. It is not a replacement for a
hosted server when downtime costs money:

- After a reboot, or when Android kills the app, the server stays down until you open the app
  and start it, unless you turn on **Start automatically** in Settings. Even then, a phone with a
  screen lock has to be unlocked once after a reboot before the server can start.
- Processes run without the isolation of containers or separate users.
- A phone is one device: keep backups somewhere else with **Copy to a folder**.

[Android background limits](docs/android.md) lists what to set on the phone.

## Build

You need JDK 17 or newer and the Android SDK (platform 36).

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Run the unit tests and lint:

```bash
./gradlew testDebugUnitTest lintDebug
```

See [docs/building.md](docs/building.md) for signed releases.

## Documentation

- [How it works](docs/architecture.md) and [Features](docs/features.md)
- [Projects](docs/projects.md), [Runtimes](docs/runtimes.md), [Schedules](docs/schedules.md), [Terminal](docs/terminal.md)
- [Tunnel](docs/tunnel.md), [Several phones](docs/devices.md), [Containers](docs/containers.md), [Backend](docs/backend.md)
- [Traffic and limits](docs/traffic.md), [Uptime](docs/uptime.md), [Resource management](docs/resources.md)
- [Security](docs/security.md), [Backup and recovery](docs/backup.md), [Telegram alerts](docs/alerts.md)
- [Design system](docs/design.md), [Building](docs/building.md)
- [Android background limits](docs/android.md), [Troubleshooting](docs/troubleshooting.md)
- [Changelog](CHANGELOG.md) and [Roadmap](docs/roadmap.md)

## How it works

1. The app sets up a small Debian system inside its own storage and runs it with proot, so the phone does not need root.
2. Web servers, languages and databases run as ordinary processes in that system. The app starts, watches and restarts them.
3. Projects are served through nginx or Caddy, or run on their own. A Cloudflare Tunnel can make them reachable from the internet without opening a port on the home network.

[The architecture page](docs/architecture.md) covers the parts and the limits that come from Android.

## Credits and licence

GPL-3.0. Mobile Server is a modified version of
[AndroidVPS](https://github.com/bayurifkialghifari/android-vps) by bayurifkialghifari. It
bundles proot and its loader (GPL-2.0-or-later) from
[Homedroid](https://github.com/sudiptacmd/homedroid) (GPL-3.0), whose tar extraction code it also
adapts, and [cloudflared](https://github.com/cloudflare/cloudflared) (Apache-2.0).
The interface uses the [Geist](https://github.com/vercel/geist-font) font (OFL-1.1),
[Lucide](https://lucide.dev) icons (ISC) and [Haze](https://github.com/chrisbanes/haze) (Apache-2.0).
The Geist and Lucide licence texts are in `app/src/main/assets/licenses/`.

Cloudflare is a trademark of Cloudflare, Inc. This project is not affiliated with it.

## Personal use

I build and use Mobile Server only as a non-commercial hobby project. It is not offered as a
commercial product or service.

[Watch the demo video](assets/demo.mp4)
