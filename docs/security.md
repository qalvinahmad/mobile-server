# Security

Settings → **Security** shows what is open and who can get in.

## Open ports and access

**Scan now** tries every port the server knows about (services, projects, containers, load
balancers, SSH, the helper agent) and common ones such as 3306, 5432, 6379 and 27017, twice: on
127.0.0.1 and on the phone's network address. Android does not let apps read the list of open
sockets, so a port that is not on those lists is not found.

| Mark | Meaning |
| --- | --- |
| Network | Any device on the same Wi-Fi can connect |
| Local | Only programs on this phone can connect |

Below the ports, the scan lists what to look at:

- A database, Redis, Docker API, VNC or similar port open to the network: critical.
- SSH with password login on.
- Ports open to the network without an IP allowlist.
- The Cloudflare Tunnel, which makes the server public; protect admin pages with Cloudflare Access.
- Help another phone, which lets phones with the pairing code run commands here.
- No app lock.

## App lock

Asks for the fingerprint, face or screen lock when the app opens and after a minute in the
background. The server keeps running while the app is locked. Needs a screen lock set in
Android's settings.

## IP allowlist

Only the addresses and ranges on the list reach the web server: every site, port 8080 with nginx,
and the load balancers of [shared apps](devices.md). Others get the connection closed (Caddy) or
403 (nginx).

```
192.168.1.20
192.168.1.0/24
2001:db8::/32
```

- 127.0.0.1 and ::1 are always allowed. The tunnel and the app's health checks connect from
  there, so visitors through the tunnel are not filtered; use Cloudflare Access for that.
- Apps on their own port (Node.js, Python, Go, Rust), SSH and Caddy's main site on 8080 are not
  covered. SSH has its own login; databases only listen on 127.0.0.1.
- On a phone that helps another, put the main phone's address on the list, or its shared copies
  stop answering.

## Audit log

A record of what changed the server:

- The server and services started and stopped from the app.
- Access: SSH, the tunnel token, the allowlist, app lock, the web server.
- Projects created, changed, removed or imported.
- Backups made, checked, restored and deleted; self-healing restarts.
- Phones paired and removed, pairing codes, load sharing, failovers.
- Resource management pausing and resuming services.

It never contains passwords or tokens. It is kept in `audit.log` in the app's storage, rotated at
512 KB with one older file kept. **Export** saves it as a tab-separated file.
