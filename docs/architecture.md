# How it works

Mobile Server is one Android app that runs a Debian 12 userland and supervises the server
programs inside it. There is no root, no Termux and no virtual machine.

```mermaid
flowchart TB
    subgraph App["Android app (Kotlin, Jetpack Compose)"]
        UI["Screens: Home, Services, Projects, Terminal, Tunnel, Settings"]
        SC["ServerController"]
        FG["Foreground service + wake lock"]
        MON["Monitors: metrics, health, traffic, uptime, resources, alerts"]
        UI --> SC
        SC --> FG
        SC --> MON
    end
    subgraph Debian["Debian 12 arm64 under proot"]
        NG["nginx or Caddy :8080"]
        PHP["PHP-FPM"]
        NODE["Node.js, Python, Go, Rust apps"]
        DB["MariaDB, PostgreSQL"]
        SUP["Supervisor, cron, OpenSSH"]
    end
    SC -- "proot + seccomp" --> Debian
    CF["cloudflared"] --> NG
    Internet((Internet)) --> CF
    LAN((Same Wi-Fi)) --> NG
    TG["Telegram bot"]
    MON --> TG
```

## The pieces

| Part | What it does | Code |
| --- | --- | --- |
| Rootfs | Downloads the Debian 12 arm64 image once into app storage and prepares it | `core/Rootfs.kt` |
| proot | Runs Debian programs with a fake root, using seccomp where the kernel allows it | `core/Proot.kt` |
| Runner | Starts each service, watches it, restarts it with backoff (1 s to 30 s, six tries) | `core/ServerController.kt` |
| Foreground service | Keeps the processes alive with the screen off | `service/ServerService.kt` |
| Projects | Writes an nginx or Caddy site per project, or runs it directly, with PM2 or Supervisor | `core/ProjectManager.kt` |
| Runtimes | PHP 8.1 to 8.6, Node.js through nvm, Python through uv, Go, Rust | `core/RuntimeManager.kt` |
| Tunnel | Runs cloudflared with a connector token; adds routes and DNS through the Cloudflare API | `core/TunnelManager.kt`, `core/CloudflareApi.kt` |
| Metrics | CPU, memory, storage, network and battery from `/proc` and Android | `core/Metrics.kt`, `core/Battery.kt` |
| Traffic | Per-app byte counters plus nginx access logs per site | `core/Traffic.kt`, `core/TrafficMeter.kt` |
| Uptime | A 10-second book of up, down and response time for services, projects and phones | `core/Uptime.kt`, `core/UptimeTracker.kt` |
| Resources | Reads heat, battery and memory; lowers priority of, then pauses, heavy services | `core/Resources.kt` |
| Security | Port scan, IP allowlist for nginx and Caddy, audit log | `core/Security.kt` |
| Backups | `.tar.gz` of projects and database dumps, SHA-256 checked, on a schedule | `core/BackupManager.kt`, `core/BackupScheduler.kt` |
| Several phones | Pairing, encrypted agent (AES-256-GCM), load balancer, failover | `core/ClusterManager.kt`, `core/SecureChannel.kt` |
| Alerts | Rules with info, warning and critical levels, sent as notifications and to Telegram | `core/AlertMonitor.kt`, `core/Telegram.kt` |
| Updates | Reads the latest GitHub release, downloads the APK and hands it to Android's installer | `core/UpdateChecker.kt`, `core/Updater.kt` |

## Tech stack

| Area | Choice |
| --- | --- |
| Language | Kotlin 2.2, coroutines and `StateFlow` |
| Interface | Jetpack Compose, Material 3, Geist, Lucide icons, Haze for progressive blur |
| Android | minSdk 29 (Android 10), targetSdk 36, arm64 |
| Inside Debian | nginx or Caddy, PHP-FPM, Node.js, MariaDB, PostgreSQL, Supervisor, cron, OpenSSH |
| Networking | OkHttp, cloudflared, Cloudflare API |
| Storage | App-private files, `EncryptedSharedPreferences` for tokens |
| Build | Gradle with the Kotlin DSL, GitHub Actions for tests, lint and signed releases |
| Tests | JUnit unit tests for the logic that decides things: alerts, traffic, uptime, resources, allowlists, backups |

## Limits that come from Android

- Ports below 1024 cannot be opened, so the web server listens on 8080.
- An app cannot read other apps' sockets or traffic, so open ports are found by trying them, and
  traffic is counted for this app as a whole.
- Android may stop background apps. The foreground service, the battery exemption and
  [Start automatically](android.md#start-automatically) keep it running on most phones.
- proot translates system calls, so heavy disk work is slower than on a normal Linux machine.
