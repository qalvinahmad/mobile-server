# Several phones

Services → **Devices** lets other phones take over part of the load of a project or container.

1. Install Mobile Server on the second phone, on the same network. Start its server and turn on
   **Help another phone**.
2. Copy its pairing code to the main phone: **Add phone**.
3. On the main phone, choose for each app: **When busy** or **Always**.
4. Point the tunnel route at the port shown there (8600 and up) instead of the app's own port.

The main phone sends the project's files, or the container's definition, to the helper and runs a
load balancer (nginx or Caddy, whichever is active). **When busy** adds one copy each time the main
phone's server stays above 70% CPU for 30 seconds, on the least busy helper, and removes one after
five minutes below 25%. Helpers that are above 70% CPU, below 20% battery without a charger, or
short on memory get no copies. A helper that stops answering is taken out within about 15 seconds;
until then requests go to the other phones after a failed try.

## Health and failover

Each phone in the list shows what it reports every 10 seconds: CPU, free memory, battery,
temperature, how long it takes to answer, its pressure level and app version, plus how much of the
last 30 days it answered. The same numbers, with a downtime history, are in Services →
[Uptime](uptime.md) under Phones.

- A phone that stops answering sends a warning, and another when it is back, with how long it was
  away.
- After a minute away, each copy it ran is started on another phone that has room, once. The copy
  on the missing phone is used again when it comes back, and extra copies of **When busy** apps are
  removed again when the load is low.
- A phone whose own [resource management](resources.md) is at critical takes no new copies.

## Workload

Under each shared app, **Requests today** shows how many requests each phone answered and its
share. The numbers come from the nginx load balancer's log and start at zero at midnight; with
Caddy they are not available.

## What suits it

Web apps that keep their data somewhere shared. Each copy has its own files, so local SQLite files,
uploads and sessions on disk differ between phones. Do not share a database container.

The helper needs the same runtime version installed. Restarting or editing the project on the main
phone sends its files again.

## Security

- The pairing code is a 128-bit key. Everything the phones tell each other is encrypted and
  authenticated with it (AES-256-GCM), including project files and their `.env`.
- Whoever has the code can run any command on the helper. **New code** locks out phones paired before.
- Requests that the balancer passes on are plain HTTP on your network, and the copy's port is open to
  devices on it. Use a network you trust, or a VPN between the phones.
- The agent listens on port 8790, only while **Help another phone** and the server are on.

If a phone gets a new IP address, add its code again with the new address. A fixed address in the
router avoids that.
