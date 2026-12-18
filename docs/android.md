# Android notes

Android is not a normal Linux host. This page lists the constraints that shaped the app
and the settings that keep it reliable.

## Supported devices

- Android 10 (API 29) or newer.
- arm64 (`arm64-v8a`) only.
- At least 3 GB RAM recommended; 8 GB or more for databases.
- About 1.5 GB free storage for Debian plus the stack.
- The APK is sideload-only. Google Play policy does not allow downloading and executing
  binaries in this way.

## Why proot instead of root

Rooting a phone is invasive, device-specific, and often impossible. proot uses `ptrace` to
emulate a root filesystem and fake uid 0, so Debian binaries can run inside app storage.
The trade-offs are real:

- No kernel namespaces, cgroups, or overlayfs, so Docker cannot work. [Containers](containers.md) runs images without it.
- No systemd; the app supervises processes itself.
- `fork()` may need proot's `clone()` rewrite on some kernels.
- proot is slower than native execution, especially for apt and large builds.

## Executable files

Apps targeting SDK 29+ cannot `execve()` files in their data directory. Android still
allows `mmap(PROT_EXEC)`, which is what proot needs. The bundled executables are therefore
named `lib*.so` and extracted to `nativeLibraryDir`:

- `libproot.so`
- `libproot-loader.so`
- `libcloudflared.so`

The build enables `useLegacyPackaging` and `extractNativeLibs` so extraction happens at
install time.

## Ports

Android apps cannot bind ports below 1024. The defaults are:

| Service | Port |
| --- | --- |
| nginx / Caddy | 8080 |
| Node demo | 3000 |
| MariaDB | 3306 (loopback) |
| PostgreSQL | 5432 (loopback) |
| SSH | 2222 |

Use the tunnel or a reverse proxy for public HTTP/HTTPS.

## Background survival

Android aggressively reclaims background processes. Mobile Server uses:

- a foreground service with a persistent notification;
- a partial wake lock;
- a Wi-Fi lock while the server is running;
- a battery-optimisation exemption request.

The user must still disable vendor-specific battery savers (Xiaomi, Samsung, Oppo, Vivo)
for reliable operation.

### Start automatically

By default nothing starts the server again by itself. After a reboot, or when Android kills the
app, open it and tap **Start server**.

Turn on **Settings → Device → Start automatically** to have the app do it. It only brings back a
server that was running:

- **After a reboot**, once Android reports that it has started. On a phone with a screen lock that
  is after the first unlock, because the server's files are encrypted until then.
- **After Android kills the app**, when Android recreates the service. It picks the moment, often
  within seconds and later when memory is short or the app was killed several times in a row.
- **When you open the app**, if neither of the above happened.

It does not start the server after you stopped it in the app. On Android 11 and newer, **Force
stop** and the **Stop** button in the notification shade's list of active apps count as stopping
it too. The app learns about those from Android's own record, and Android does not save that right
away: if the phone restarts soon after such a stop, the server can come back. Use **Stop server**
in the app when it must stay down.

Android limits starting foreground services from the background:

- Android 12 and newer allow it after a reboot. Nothing is promised for a restart after a kill,
  except to apps with the battery exemption, so request it in Settings. If Android refuses, the
  app shows a notification instead, and tapping it starts the server.
- With battery usage set to **Restricted** in the system's app settings, Android does not recreate
  the service at all. The server then stays down until you open the app.
- Android 15 no longer lets several service types start at boot. The type this app uses,
  `specialUse`, is not one of them and has no time limit.

Some vendors block both unless the app is allowed to autostart in their own settings.
With Telegram alerts on, the app reports such a stop the next time it runs; it cannot report it
at the moment it happens.

## Phantom process killer

Android 12+ limits the number of child processes. When the limit is exceeded, processes
are killed with signal 9 and often leave no log. Raise the limit once from a computer:

```sh
adb shell device_config put activity_manager max_phantom_processes 2147483647
```

The Settings screen shows and copies this command.

## Storage

Everything lives in app-private storage. Uninstalling the app deletes Debian, projects,
and databases. Use the diagnostics export and a project backup before uninstalling.

## Networking

- The server listens on all interfaces by default, so other devices on the LAN can reach
  `http://<phone-ip>:8080`.
- Databases bind to `127.0.0.1` on purpose.
- Cloudflare Tunnel is the supported way to expose a service to the internet.
- Some mobile networks use CGNAT; a tunnel avoids the problem entirely.

## Permissions used

| Permission | Why |
| --- | --- |
| `INTERNET` | Downloads, apt, tunnel |
| `ACCESS_NETWORK_STATE` | Network availability |
| `FOREGROUND_SERVICE` | Keep the server alive |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Android 14+ foreground type |
| `POST_NOTIFICATIONS` | Persistent notification |
| `RECEIVE_BOOT_COMPLETED` | Start automatically after a reboot |
| `WAKE_LOCK` | Keep CPU/Wi-Fi awake |
| `CHANGE_WIFI_STATE` | Wi-Fi lock |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Battery exemption prompt |

No storage, location, camera, or contacts permissions are requested.

## Tested devices

- Lenovo TB320FC, Android 15, 12 GB RAM
- Xiaomi M2007J20CG (surya), Android 12, 8 GB RAM

Other arm64 devices should work, but vendor process killers vary.
