# Traffic

Home → **Traffic** shows what the server received (inbound) and sent (outbound).

## What is counted

Everything Mobile Server and the programs in Debian send and receive: sites, the tunnel, apt,
git and downloads. Android counts traffic per app, and Debian runs as part of this app, so other
apps on the phone are not included. Traffic to `localhost` is not counted.

| Figure | Meaning |
| --- | --- |
| Today, This month, All time | Total, inbound and outbound. Days start at midnight in the phone's time zone. All time goes back to the first day counted, at most 400 days |
| Last second, minute, hour | Rolling windows, updated every second |
| Peak | The busiest second of the day or month, per direction, with its time |
| Average | The traffic divided by the time it was measured over |
| History | Each of the last 31 days and 12 months, with peak and average |

The totals are saved every 30 seconds in `traffic.json` in the app's storage. When Android
closes the app, Android's own counter keeps running, and the app adds what it missed the next
time it opens; that traffic counts in the totals and the average but cannot set a peak. Only a
reboot while the app is closed loses the gap.

The totals are not part of backups.

## Per project

Sites (PHP and static projects) are served by nginx or Caddy, which write one line per request
to `/root/.avps/traffic/<project>.log` inside Debian. The app reads those lines every 10 seconds,
adds them up per day and empties the file, so it does not grow.

- nginx counts the request and response as they went over the connection, headers included.
  Caddy counts bodies only.
- A request body the site refuses without reading, such as an upload to a static page, is not
  counted.
- The app's own health checks, every 12 seconds, are left out.
- Sites behind the tunnel count too: the tunnel hands each request to the web server.

Apps that listen on their own port (Node.js, Python, Go, Rust) and workers show **Not
measured**. Android does not tell an app how much each of its processes sends, and these do not
go through the web server.

Existing sites start logging the next time the app opens and the web server starts.

## Export

**Export CSV** saves the whole history to a file you choose. It has one row per day and per
month for the server, then for each site.

| Column | Meaning |
| --- | --- |
| `period` | `day` or `month` |
| `date` | `2026-12-21` or `2026-12` |
| `scope` | `server`, or `site:<project>` |
| `name` | The project's name, for sites |
| `inbound_bytes`, `outbound_bytes`, `total_bytes` | Traffic |
| `peak_inbound_bytes_per_s`, `peak_inbound_at` and the outbound pair | Server rows only |
| `average_inbound_bytes_per_s`, `average_outbound_bytes_per_s` | Server rows only |
| `requests` | Site rows only |

## Limits

Tap **Set limits** and enter megabytes. Inbound and outbound count together. Leave a field empty
for no limit.

| Limit | Counts as passed when |
| --- | --- |
| Per second | Every second for 5 seconds in a row is above it, so a single burst does not count |
| Per minute | The last 60 seconds add up to more |
| Per hour | The last 60 minutes add up to more |

A passed limit shows in red on Home, posts a notification and sends a Telegram warning. When
traffic stays under it again (30 seconds for the per-second limit, a minute for the per-minute
one, five minutes for the per-hour one) the notification goes away and Telegram gets a recovery
message. The same limit is reported at most once every 10 minutes.

Android does not let an app slow down or block its own traffic, so a limit only warns. To keep
a site from using too much, stop it or the tunnel.
