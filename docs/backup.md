# Backups and restore

Mobile Server can archive every project into one `.tar.gz`, on a schedule or by hand, check it,
copy it off the app, and restore it later. Settings → **Backups and recovery** has all of it.

## What is in a backup

- Every folder under `/root/projects/<slug>`.
- `manifest.json`: the project list (name, runtime, version, port, command, web root, mode).
- `db/<database>.sql`: a `mariadb-dump` of each application database, when MariaDB is
  installed and running.

`node_modules`, `vendor`, and `.git` are skipped. They are large and reproducible, so a
backup of a Laravel app is a few hundred kilobytes instead of tens of megabytes.

Archives are kept inside Debian at `/root/.avps/backups/`, as many as **Keep** says (7 by
default); older ones are deleted after each new backup.

## Schedule

Choose **Every day** or **Every week** and the hour. The app makes the backup at that hour while
it runs, or as soon as it runs again after that hour. It waits while the phone is overheating or
the battery is under 20% without a charger (see [resource management](resources.md)).

A failed scheduled backup sends a critical Telegram alert; a successful one an info alert.

## Copy to a folder

Backups inside the app go away when the app is uninstalled or the phone is lost. **Pick folder**
chooses a folder through Android's picker, for example one that a cloud app syncs. Every new
backup is copied there, and the folder keeps as many as the app.

## Checks

Right after a backup is made, the app lists the archive with `tar`, reads the whole file, which
checks every gzip block, and writes its SHA-256 next to it (`.sha256`). **Check** reads it again
and compares the checksum, so a file that was damaged or changed later shows as **Damaged** and
cannot be restored from the list.

## Create by hand

**Back up now** makes a backup right away. **Save** on a backup copies it wherever you choose.

The database dump runs with the local admin file `/root/.avps/mariadb.cnf`. If MariaDB is
stopped, the backup still succeeds and simply contains no database files.

## Restore

Tap **Restore** on a backup in the list, or **Restore from a file** for one you saved elsewhere.

1. A backup of the current state is made first, so a restore can be undone by restoring that one.
2. The archive is staged inside Debian and checked for absolute paths or `..` entries.
3. Project files are **merged** into their folders. Existing files with the same name are
   replaced; files that are not in the archive (for example `vendor/`) are kept.
4. The archived manifest is imported, so nginx/Caddy/supervisor configs are regenerated and
   enabled projects start again.
5. MariaDB dumps are replayed into databases with the same name. Existing tables are
   overwritten by the dump.

Restoring on a fresh install leaves each project without its dependencies. Run the usual
install command in the Terminal, for example:

```sh
cd /root/projects/laravel && composer install
cd /root/projects/node-app && npm install
```

## Self-healing

A service that stops after six failed starts in a row is tried again after 5, 15 and 30 minutes,
for example when it needed a database that was down. Each try is in Activity and the audit log
and sends a warning; after the third, a critical alert asks you to look at its log. A service that
then stays up for 10 minutes gets three new tries the next time. Switch it off with
**Self-healing**.

## Manifest only

**Settings → Projects → Export** writes just the project list as JSON. Import it on another
phone to recreate the definitions without copying files. Import validates duplicate folders,
reserved ports, and duplicate ports before replacing the list.

## Limits

- The archive is not encrypted. Store it somewhere you trust.
- MariaDB users and grants are not included; only database contents are dumped.
- A restore replaces the current project list.
- Scheduled backups only run while the app runs. With [Start automatically](android.md#start-automatically)
  on, it comes back after a reboot.
