# Changelog

## Unreleased

- Rust runtime and Rust projects. Installs the stable toolchain from rustup with the C linker
  cargo needs; a new project starts with a small HTTP server.
- Jev Ultrafast, a browser agent by Browser Use, as an optional runtime with its own Chromium.
  Needs your own TypeSafe and OpenRouter keys. See `docs/runtimes.md`.
- Backend, an optional runtime that works with supabase-js: tables with row level security,
  accounts, buckets and edge functions, with a small Studio. See `docs/backend.md`.
- Containers: run public Docker images for arm64, without isolation. See `docs/containers.md`.
- Devices: paired phones run copies of a project or container when this one is busy, behind a load
  balancer. See `docs/devices.md`.
- Ports 8000, 3001, 8766, 8790, 9222 and 9999 are reserved. All but 8000 cannot be published through
  the tunnel.
- Fixed: a backup failed when a project contained hard links, as Rust builds do.

## 0.9.0 — 2026-12-12

- Start automatically. With this on in Settings → Device, the server starts again after a reboot
  and after Android closes the app, if it was running before. A server you stopped stays stopped.
  It is off by default. The Telegram alert for an unexpected stop says when the server was
  started again. See `docs/android.md`.

## 0.8.0 — 2026-12-12

- Telegram alerts. Connect a bot in Settings and get a message when a service, worker, project
  or the tunnel goes down and when it is back, when a process restarts, and when the battery,
  storage, memory, temperature or internet connection needs attention. Each level can be
  switched off. See `docs/alerts.md`.
- Workers have their own tab in Services, with the status Supervisor reports for each one.
  Before, a worker showed as running whenever Supervisor itself was.
- Scrolling content blurs out at the top and bottom edge while there is more to see. Android 10
  and 11 show a fade instead.
- The font is now Geist and the icons are Lucide.
- Fixed: a service that crashed right after starting was restarted every second without end. It
  now backs off and stops after six attempts, and stays marked as an error.
- Security: the adb test hooks that can start the server or an install only exist in debug builds.

## 0.7.0 — 2026-12-12

First release as Mobile Server, a modified version of AndroidVPS.

- New name, icon and application ID (`com.qalvinahmad.mobileserver`). It installs next to
  AndroidVPS rather than over it. To move, back up in the old app and restore in this one.
- New design system with light and dark themes that follow the phone.
- Settings moved from the bottom bar to the gear icon on Home. The bar now has five tabs.
- Back returns to Home from any tab, and Home keeps its scroll position.
- Home shows setup first, then the server switch, so the start button is never a dead end.
- Stop actions are outlined red instead of sharing the colour of the main action.
- Updates are checked against `qalvinahmad/mobile-server`.
