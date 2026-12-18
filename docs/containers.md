# Containers

Services → **Containers** runs public Docker images for linux/arm64. There is no Docker in it:
Android has no namespaces or cgroups for apps. The app downloads the layers, checks their SHA-256
digests, unpacks them, and starts the image's command through proot.

Tested with `nginx:alpine`, `redis:7-alpine`, `postgres:17-alpine`, `httpd:2.4` and `traefik/whoami`.

## What is different from Docker

- **No isolation.** A container runs as this app and can reach its files, projects and keys. Only
  run images you trust.
- No `docker` command, Compose, building, private images, networks or resource limits.
- Containers reach each other at `127.0.0.1` and the port on this phone.
- Programs that need real root, mounts or kernel modules do not work.

## Settings

| Field | Meaning |
| --- | --- |
| Image | `nginx:alpine`, `ghcr.io/owner/app:tag`, or a digest |
| Port on this phone | 1024–65535 |
| Port in the container | What the program asks for; taken from the image when empty |
| Environment | `NAME=value` lines |
| Shared folders | `/root/folder:/path/in/container` lines |
| Command | Replaces the image's CMD |
| Allow other devices | Off: only this phone and the tunnel can connect |

Port mapping and **Allow other devices** work by changing the program's `bind` call
(`container-net.c`). Statically linked programs, such as many written in Go, do not notice it: they
listen where they want, for every device on the network. Give them their port with `{port}` in the
command or environment, for example `--port {port}`.

## Data

Files survive a restart. **Update** downloads the image again and replaces everything except the
volumes the image declares and your shared folders. **Remove** deletes the volumes too. Containers are not part of the app's backup.

Stopping a container kills it without a grace period, as with every service here.
