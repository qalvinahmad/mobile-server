# Telegram alerts

The app can send a Telegram message when something on the server needs attention.

## Set up

1. In Telegram, open **@BotFather**, send `/newbot` and copy the token it gives you.
2. Open your new bot and send it `/start`. For a group, add the bot to the group and write a
   message that mentions it.
3. In the app, open **Settings → Notifications** and paste the token.
4. Tap **Find my chat ID**. Check that the name shown is yours, then tap **Save**.
5. Tap **Send test**.

A bot that already has a webhook cannot look up the chat ID. Enter it by hand.

## What is sent

| Level | When |
| --- | --- |
| Critical | A service, runtime, worker or the tunnel is down; a backup failed; a service still fails after three self-healing tries; a project does not answer on its port; Android closed the app or the phone restarted while the server ran, and it is still down |
| Warning | Heavy services were paused or resumed under pressure; a paired phone stopped answering or came back; a copy moved to another phone; self-healing restarted a service; a traffic limit was passed, and when traffic is back under it; a process stopped by itself and is being restarted; Android closed the app or the phone restarted, and the server was started again; battery at 20% or less and not charging; battery at 45 °C or more; less than 1 GB storage free; memory 92% full; the phone was offline |
| Info | The server was started or stopped; a new version of Mobile Server is available; a scheduled backup finished; the phone came under pressure |

When a problem ends, a message says so and how long it lasted.

- A problem has to last before it counts: 20 seconds for a service, 30 for a project. A quick
  automatic restart is a warning, not an outage.
- The same problem is reported at most once every 10 minutes, so a service that keeps failing
  and recovering does not flood the chat.
- Workers are checked once a minute.
- Nothing is watched while the server is stopped.

## Offline

Messages wait while there is no connection, up to 50 of them, and keep the time the problem
began. They are kept in memory, so they are lost when the app is closed.

If the phone switches off or Android kills the app, nothing can be sent at that moment. The app
reports it the next time it runs: when you open it or, with
[Start automatically](android.md#start-automatically) on, when it starts the server again. The
message says which of the two happened. To learn about that right away, watch your public address
from outside the phone with an uptime service.

## Privacy

The token and chat ID are stored encrypted on the phone and are not part of backups or exported
logs. Messages contain the phone model, the names of services and projects, and the exit code or
status. Log lines are never sent.
