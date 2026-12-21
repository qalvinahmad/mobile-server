# Uptime

Services → **Uptime** shows, for the last 30 days, how much of the time each service, project and
paired phone was up.

| Group | Up means | Response time |
| --- | --- | --- |
| Services | The process runs | Time to open a TCP connection to its port, every 30 s |
| Projects | The HTTP health check answers; for apps, also that the process runs | The health check's time, every 12 s |
| Phones | The phone answers the encrypted status call | That call's time, every 10 s |

Only time while the server runs counts. A service you stopped, or one paused by
[resource management](resources.md), is not down; it is simply not counted. A restart after a
crash counts as down until the process is back.

Each row has:

- **Availability**: up time divided by counted time.
- A bar per day: green from 99.9%, light green from 99%, amber from 95%, red below; grey when
  nothing was counted.
- Downtime, restarts (the process ended by itself and was started again) and the average
  response time.

Tap a row for availability per month for the last 12 months, the slowest response, and the
downtime history: when each outage started, how long it lasted and why, as far as the app knows.

The data is kept for 400 days in `uptime.json` in the app's storage and saved every minute. An
outage still open when the app closes ends at that point.
