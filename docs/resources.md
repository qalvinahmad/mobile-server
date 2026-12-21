# Smart resource management

Home → **Resources** shows how hard the phone is working and what the app does about it.

The app checks the phone every 15 seconds:

| Reading | High | Critical |
| --- | --- | --- |
| Battery temperature | 41 °C | 45 °C |
| Android's thermal status | Moderate | Severe or worse |
| Battery, when not charging | 20% or less | 10% or less |
| Memory used | 90% | 95% |
| CPU, average over a minute | 90% | – |

A level counts after it held for 30 seconds, so a short spike does nothing. To come back down, the
reading has to be well under the limit (3 °C cooler, 5% more battery, 3% less memory) for 3
minutes, so services do not switch on and off.

## What happens

- **High**: heavy services run at a lower CPU priority (nice 10), so the web server, databases and
  sites get the CPU first.
- **Critical**: heavy services are stopped. They start again by themselves 3 minutes after the
  phone is back to normal.

Each step is written to Activity and the [audit log](security.md#audit-log), and sends a Telegram
alert when [alerts](alerts.md) are on.

## Heavy services

Only services on the heavy list are ever slowed or stopped. By default that is Cron, Supervisor
(workers), Jev Ultrafast and every container. Change it with **Heavy services**. The web server,
PHP, databases, sites, apps and the tunnel are not on the list unless you put them there.

Starting a paused service by hand keeps it running; it is not paused again until the next time
the phone reaches critical.

Switch it all off with **Smart resource management**.

## Other parts that follow it

- [Scheduled backups](backup.md) wait while the phone is at critical.
- A phone that [helps another](devices.md) and is at critical takes no new copies.

## Limits

- Android only lets an app lower the priority of its own processes. Raising it back can fail; a
  process then keeps the lower priority until it restarts.
- Battery temperature is what most phones report. It lags behind the processor's temperature by a
  minute or two.
