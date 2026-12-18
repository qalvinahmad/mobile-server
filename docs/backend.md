# Backend

Services → Runtimes → **Backend** installs a small, Supabase-compatible backend on port 8000. It
needs PostgreSQL, which it installs if it is missing. `@supabase/supabase-js` works against it:

```js
const supabase = createClient("http://<phone-ip>:8000", "<anon key>");
```

Through the tunnel, route a hostname to port 8000 and use that address instead.

| Path | What answers | Notes |
| --- | --- | --- |
| `/rest/v1` | PostgREST | Tables in the `public` schema of the `backend` database |
| `/auth/v1` | Supabase Auth | Email and password; accounts work at once, no mail is sent |
| `/storage/v1` | The gateway | Buckets, upload, download, list, move, copy, signed URLs |
| `/functions/v1` | Deno | One sandboxed process per function |
| `/studio` | The gateway | Tables, SQL, buckets, functions. Never answers through the tunnel |

Realtime, image transformations, resumable uploads and social logins through the app are not
included.

## Keys

The card shows both keys. The **anon key** belongs in your app: row level security decides what it
may do. The **service key** skips those rules; keep it on a server.

**Open Studio** signs your browser in with a code that works once.

## Access rules

New tables made in Studio have row level security on and no policies, so nobody but the service key
can read them. Add policies in the SQL tab:

```sql
create policy "own rows" on notes to authenticated
  using (owner = auth.uid()) with check (owner = auth.uid());
```

Files follow policies on `storage.objects` in the same way. Files in a public bucket can be read by
anyone with the address.

Anyone who can reach port 8000 can create an account. To stop that, add
`GOTRUE_DISABLE_SIGNUP=true` to `/root/.avps/backend/config.env` and restart the service.

## Functions

A function is a folder in `/root/functions` with an `index.ts` that calls `Deno.serve`. It starts on
the first request, reloads when the file changes, and stops after five idle minutes. Callers need a
key unless `config.json` next to it says `{"verify_jwt": false}`. Secrets go in
`/root/functions/.env`.

## Files

| Path | Contents |
| --- | --- |
| `/root/.avps/backend` | Programs, keys, and the contents of buckets in `storage` |
| `/root/functions` | Your functions |

Removing the runtime keeps the data. The app's backup does **not** include the backend: copy the
`storage` folder and run `pg_dump backend` yourself.
