// The single public port of the backend. It speaks the parts of the Supabase HTTP API that
// supabase-js uses: /rest/v1 (PostgREST), /auth/v1 (Supabase Auth), /storage/v1 (buckets, below)
// and /functions/v1 (Deno functions, below). /studio is a small local admin page.
// Access to buckets and objects is decided by PostgreSQL row level security: every storage call
// reads or writes its row through PostgREST with the caller's own token before touching a file.

const env = (k: string) => Deno.env.get(k) ?? "";
const ROOT = env("BACKEND_DIR") || "/root/.avps/backend";
const FUNCTIONS = env("FUNCTIONS_DIR") || "/root/functions";
const PORT = Number(env("BACKEND_PORT") || 8000);
const REST = "http://127.0.0.1:3001";
const AUTH = "http://127.0.0.1:9999";
const ANON = env("ANON_KEY"), SERVICE = env("SERVICE_KEY"), SECRET = env("JWT_SECRET");
const MAX_UPLOAD = 512 * 1024 * 1024;
const FILES = `${ROOT}/storage`;

const enc = new TextEncoder(), dec = new TextDecoder();
const hmac = await crypto.subtle.importKey("raw", enc.encode(SECRET), { name: "HMAC", hash: "SHA-256" }, false, ["sign", "verify"]);
const b64 = (b: Uint8Array) => btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const unb64 = (s: string) => Uint8Array.from(atob(s.replace(/-/g, "+").replace(/_/g, "/")), (c) => c.charCodeAt(0));

type Claims = Record<string, unknown> & { role?: string; exp?: number };

async function sign(claims: Claims): Promise<string> {
  const body = `${b64(enc.encode('{"alg":"HS256","typ":"JWT"}'))}.${b64(enc.encode(JSON.stringify(claims)))}`;
  return `${body}.${b64(new Uint8Array(await crypto.subtle.sign("HMAC", hmac, enc.encode(body))))}`;
}

async function verify(token: string): Promise<Claims | null> {
  try {
    const [h, p, s] = token.split(".");
    if (JSON.parse(dec.decode(unb64(h))).alg !== "HS256") return null;
    if (!await crypto.subtle.verify("HMAC", hmac, unb64(s), enc.encode(`${h}.${p}`))) return null;
    const claims = JSON.parse(dec.decode(unb64(p)));
    return claims.exp && claims.exp < Date.now() / 1000 ? null : claims;
  } catch {
    return null;
  }
}

const CORS = {
  "access-control-allow-origin": "*",
  "access-control-allow-methods": "GET,HEAD,POST,PUT,PATCH,DELETE,OPTIONS",
  "access-control-expose-headers": "content-range,x-total-count,link,location",
};

class Fail extends Error {
  constructor(public status: number, message: string, public code = String(status)) {
    super(message);
  }
}
const json = (data: unknown, status = 200) => Response.json(data, { status });
const bearer = (req: Request) => req.headers.get("authorization")?.replace(/^Bearer\s+/i, "") ?? "";

/** Like Supabase's gateway: a valid project key is needed, the bearer token says who is calling. */
async function caller(req: Request, url: URL): Promise<{ token: string; claims: Claims }> {
  const key = req.headers.get("apikey") || url.searchParams.get("apikey") || "";
  const token = bearer(req) || key;
  if (key && !await verify(key)) throw new Fail(401, "Invalid API key");
  const claims = token ? await verify(token) : null;
  if (!claims) throw new Fail(401, key ? "Invalid or expired token" : "No API key found in request");
  return { token, claims };
}

async function proxy(req: Request, target: string, set: Record<string, string> = {}): Promise<Response> {
  const headers = new Headers(req.headers);
  for (const h of ["host", "connection", "content-length", "apikey"]) headers.delete(h);
  for (const [k, v] of Object.entries(set)) headers.set(k, v);
  const res = await fetch(target, { method: req.method, headers, body: req.body, redirect: "manual", signal: req.signal });
  const out = new Headers(res.headers);
  // fetch has already decoded the body
  if (out.has("content-encoding")) { out.delete("content-encoding"); out.delete("content-length"); }
  for (const h of Object.keys(CORS)) out.delete(h);
  return new Response(res.body, { status: res.status, headers: out });
}

// ---- storage ----------------------------------------------------------------------------

type Row = Record<string, any>;

async function db(token: string, method: string, path: string, body?: unknown, prefer = "return=representation"): Promise<Row[]> {
  const res = await fetch(`${REST}/${path}`, {
    method,
    headers: {
      authorization: `Bearer ${token}`, "content-type": "application/json", prefer,
      "accept-profile": "storage", "content-profile": "storage",
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  if (!res.ok) {
    const e = (() => { try { return JSON.parse(text); } catch { return {}; } })();
    if (e.code === "23505") throw new Fail(409, "The resource already exists", "Duplicate");
    if (e.code === "42501") throw new Fail(403, "new row violates row-level security policy", "Unauthorized");
    if (e.code === "23503") throw new Fail(404, "Bucket not found", "Bucket not found");
    throw new Fail(res.status, e.message ?? "Database error");
  }
  return text ? JSON.parse(text) : [];
}

const q = encodeURIComponent;
const where = (bucket: string, name: string) => `objects?bucket_id=eq.${q(bucket)}&name=eq.${q(name)}`;
const file = (version: string) => `${FILES}/${version}`;

async function bucketOf(id: string): Promise<Row> {
  const [b] = await db(SERVICE, "GET", `buckets?id=eq.${q(id)}`);
  if (!b) throw new Fail(404, "Bucket not found", "Bucket not found");
  return b;
}

async function objectRow(token: string, bucket: string, name: string): Promise<Row> {
  const [o] = await db(token, "GET", where(bucket, name));
  if (!o) throw new Fail(404, "Object not found", "not_found");
  return o;
}

async function drop(versions: string[]) {
  for (const v of versions) await Deno.remove(file(v)).catch(() => {});
}

function objectName(parts: string[]): string {
  const name = parts.map(decodeURIComponent).join("/");
  if (!name || name.length > 900 || /[\x00-\x1f]/.test(name) || name.split("/").some((p) => !p || p === "." || p === "..")) {
    throw new Fail(400, "Invalid key", "InvalidKey");
  }
  return name;
}

function find(data: Uint8Array, what: Uint8Array): number {
  for (let i = data.indexOf(what[0]); i >= 0; i = data.indexOf(what[0], i + 1)) {
    if (i + what.length > data.length) return -1;
    if (what.every((v, j) => data[i + j] === v)) return i;
  }
  return -1;
}

/**
 * The fields before the first file of a form, and that file as a stream, so a large upload never
 * sits in memory. supabase-js sends the file last and without a name, which formData() ignores.
 */
async function filePart(req: Request, contentType: string) {
  const boundary = /boundary="?([^";]+)"?/.exec(contentType)?.[1];
  if (!boundary || !req.body) throw new Fail(400, "Invalid form");
  const reader = req.body.getReader();
  let buf = new Uint8Array();
  const more = async () => {
    const { value, done } = await reader.read();
    if (done) throw new Fail(400, "The upload ended early");
    const next = new Uint8Array(buf.length + value.length);
    next.set(buf);
    next.set(value, buf.length);
    buf = next;
  };
  const until = async (mark: Uint8Array) => {
    let at;
    while ((at = find(buf, mark)) < 0) {
      if (buf.length > 1_000_000) throw new Fail(400, "Invalid form");
      await more();
    }
    const head = buf.subarray(0, at);
    buf = buf.slice(at + mark.length);
    return dec.decode(head);
  };
  const delimiter = enc.encode(`\r\n--${boundary}`), blank = enc.encode("\r\n\r\n");
  const fields: Record<string, string> = {};
  await until(delimiter.subarray(2));
  while (true) {
    while (buf.length < 2) await more();
    if (buf[0] === 45 && buf[1] === 45) throw new Fail(400, "No file in the form");
    const head = await until(blank);
    if (!/filename\*?=/i.test(head)) {
      fields[/name="([^"]*)"/i.exec(head)?.[1] ?? ""] = await until(delimiter);
      continue;
    }
    let ended = false;
    const body = new ReadableStream<Uint8Array>({
      async pull(c) {
        while (!ended) {
          const at = find(buf, delimiter);
          // Hold back what could be the start of the delimiter.
          const ready = at >= 0 ? at : buf.length - delimiter.length;
          ended = at >= 0;
          if (ready > 0) {
            c.enqueue(buf.slice(0, ready));
            buf = buf.slice(ready);
          }
          if (ended) return c.close();
          if (ready > 0) return;
          await more();
        }
      },
      cancel: () => reader.cancel(),
    }, { highWaterMark: 0 });
    return { fields, type: /^content-type:\s*(.+?)\s*$/im.exec(head)?.[1] ?? "application/octet-stream", body };
  }
}

async function upload(req: Request, token: string, claims: Claims, bucketId: string, name: string): Promise<Response> {
  const bucket = await bucketOf(bucketId);
  const limit = Math.min(bucket.file_size_limit ?? MAX_UPLOAD, MAX_UPLOAD);
  if (Number(req.headers.get("content-length") ?? 0) > limit + 64 * 1024) throw new Fail(413, "The object exceeded the maximum allowed size", "Payload too large");

  let type = req.headers.get("content-type") ?? "application/octet-stream";
  let body: ReadableStream<Uint8Array> | null = req.body;
  let cache = req.headers.get("cache-control") ?? "no-cache";
  if (type.startsWith("multipart/form-data")) {
    const part = await filePart(req, type);
    type = part.type;
    if (part.fields.cacheControl) cache = `max-age=${Number(part.fields.cacheControl) || 0}`;
    body = part.body;
  }
  const allowed: string[] | null = bucket.allowed_mime_types;
  if (allowed?.length && !allowed.some((a) => a === type.split(";")[0] || (a.endsWith("/*") && type.startsWith(a.slice(0, -1))))) {
    throw new Fail(415, `mime type ${type} is not supported`, "invalid_mime_type");
  }

  const version = crypto.randomUUID();
  let size = 0;
  try {
    const out = await Deno.open(file(version), { write: true, createNew: true });
    await (body ?? new Blob([]).stream()).pipeThrough(new TransformStream({
      transform(chunk, c) {
        size += chunk.byteLength;
        if (size > limit) c.error(new Fail(413, "The object exceeded the maximum allowed size", "Payload too large"));
        else c.enqueue(chunk);
      },
    })).pipeTo(out.writable);

    const upsert = req.method === "PUT" || req.headers.get("x-upsert") === "true";
    const before = upsert ? await db(SERVICE, "GET", `${where(bucketId, name)}&select=version`) : [];
    const row = { bucket_id: bucketId, name, version, owner_id: claims.sub ?? null, metadata: { size, mimetype: type, cacheControl: cache }, updated_at: new Date().toISOString() };
    const [saved] = before.length
      ? await db(token, "PATCH", where(bucketId, name), row)
      : await db(token, "POST", "objects", row);
    if (!saved) throw new Fail(403, "new row violates row-level security policy", "Unauthorized");
    await drop(before.map((r) => r.version));
    return json({ Id: saved.id, Key: `${bucketId}/${name}`, path: name, id: saved.id, fullPath: `${bucketId}/${name}` });
  } catch (e) {
    await drop([version]);
    throw e;
  }
}

async function download(req: Request, row: Row, url: URL): Promise<Response> {
  const f = await Deno.open(file(row.version)).catch(() => { throw new Fail(404, "Object not found", "not_found"); });
  const size = (await f.stat()).size;
  const headers = new Headers({
    "content-type": row.metadata?.mimetype ?? "application/octet-stream",
    "cache-control": row.metadata?.cacheControl ?? "no-cache",
    "accept-ranges": "bytes", etag: `"${row.version}"`,
    // Uploaded pages must not run scripts with this origin's rights.
    "content-security-policy": "sandbox", "x-content-type-options": "nosniff",
  });
  if (url.searchParams.has("download")) {
    const as = url.searchParams.get("download") || row.name.split("/").pop();
    headers.set("content-disposition", `attachment; filename*=UTF-8''${q(as)}`);
  }
  const done = (status: number) => { f.close(); return new Response(null, { status, headers }); };
  if (req.headers.get("if-none-match") === headers.get("etag")) return done(304);
  let start = 0, end = size - 1, status = 200;
  const range = /^bytes=(\d*)-(\d*)$/.exec(req.headers.get("range") ?? "");
  if (range && (range[1] || range[2])) {
    start = range[1] ? Number(range[1]) : Math.max(0, size - Number(range[2]));
    end = range[1] && range[2] ? Math.min(Number(range[2]), end) : end;
    if (start > end) { headers.set("content-range", `bytes */${size}`); return done(416); }
    headers.set("content-range", `bytes ${start}-${end}/${size}`);
    status = 206;
  }
  let left = end - start + 1;
  headers.set("content-length", String(left));
  if (req.method === "HEAD") return done(200);
  await f.seek(start, Deno.SeekMode.Start);
  return new Response(f.readable.pipeThrough(new TransformStream({
    transform(chunk, c) {
      const part = chunk.subarray(0, left);
      left -= part.byteLength;
      if (part.byteLength) c.enqueue(part);
      if (left <= 0) c.terminate();
    },
  })), { status, headers });
}

async function storage(req: Request, url: URL, path: string[]): Promise<Response> {
  const [kind, ...rest] = path;
  const m = req.method;
  const read = m === "GET" || m === "HEAD";

  if (kind === "object" && read && rest[0] === "public") {
    const bucket = await bucketOf(decodeURIComponent(rest[1] ?? ""));
    if (!bucket.public) throw new Fail(404, "Bucket not found", "Bucket not found");
    return download(req, await objectRow(SERVICE, bucket.id, objectName(rest.slice(2))), url);
  }
  if (kind === "object" && read && rest[0] === "sign") {
    const claims = await verify(url.searchParams.get("token") ?? "");
    const bucket = decodeURIComponent(rest[1] ?? ""), name = objectName(rest.slice(2));
    if (!claims || claims.signed_url !== `${bucket}/${name}`) throw new Fail(400, "Invalid or expired signature", "InvalidJWT");
    return download(req, await objectRow(SERVICE, bucket, name), url);
  }

  const { token, claims } = await caller(req, url);
  const body = async () => await req.json().catch(() => { throw new Fail(400, "Invalid JSON"); });

  if (kind === "bucket") {
    const id = rest[0] ? decodeURIComponent(rest[0]) : "";
    const fields = (b: Row) => ({
      public: !!b.public, file_size_limit: b.file_size_limit ?? b.fileSizeLimit ?? null,
      allowed_mime_types: b.allowed_mime_types ?? b.allowedMimeTypes ?? null,
    });
    if (!id && m === "GET") return json(await db(token, "GET", "buckets?order=name"));
    if (!id && m === "POST") {
      const b = await body();
      const name = String(b.id ?? b.name ?? "");
      if (!/^[A-Za-z0-9][A-Za-z0-9._-]{0,62}$/.test(name)) throw new Fail(400, "Invalid bucket name", "InvalidBucketName");
      await db(token, "POST", "buckets", { id: name, name, ...fields(b) });
      return json({ name });
    }
    const [row] = await db(token, "GET", `buckets?id=eq.${q(id)}`);
    if (!row) throw new Fail(404, "Bucket not found", "Bucket not found");
    if (m === "GET") return json(row);
    if (m === "PUT") { await db(token, "PATCH", `buckets?id=eq.${q(id)}`, fields(await body())); return json({ message: "Successfully updated" }); }
    if (m === "POST" && rest[1] === "empty") {
      await drop((await db(token, "DELETE", `objects?bucket_id=eq.${q(id)}`)).map((o) => o.version));
      return json({ message: "Successfully emptied" });
    }
    if (m === "DELETE") {
      const [any] = await db(SERVICE, "GET", `objects?bucket_id=eq.${q(id)}&limit=1`);
      if (any) throw new Fail(409, "The bucket you tried to delete is not empty", "InvalidRequest");
      await db(token, "DELETE", `buckets?id=eq.${q(id)}`);
      return json({ message: "Successfully deleted" });
    }
  }

  if (kind === "object") {
    if (m === "POST" && rest[0] === "list") {
      const b = await body();
      const prefix = String(b.prefix ?? "").replace(/^\/+|\/+$/g, "");
      const rows = await db(token, "POST", "rpc/list_objects", {
        bucket: decodeURIComponent(rest[1] ?? ""), prefix: prefix ? `${prefix}/` : "", search: String(b.search ?? ""),
        max_rows: Math.min(Number(b.limit) || 100, 1000), skip: Number(b.offset) || 0,
      });
      return json(rows);
    }
    if (m === "POST" && rest[0] === "sign") {
      const bucket = decodeURIComponent(rest[1] ?? ""), b = await body();
      const exp = Math.floor(Date.now() / 1000) + Math.max(1, Number(b.expiresIn) || 3600);
      const one = async (name: string) => {
        await objectRow(token, bucket, name);
        const path = name.split("/").map(q).join("/");
        return `/object/sign/${q(bucket)}/${path}?token=${await sign({ signed_url: `${bucket}/${name}`, exp })}`;
      };
      if (rest.length > 2) return json({ signedURL: await one(objectName(rest.slice(2))) });
      return json(await Promise.all((b.paths ?? []).map(async (p: string) => {
        try { return { path: p, error: null, signedURL: await one(objectName(p.split("/").map(q))) }; }
        catch (e) { return { path: p, error: (e as Error).message, signedURL: null }; }
      })));
    }
    if (m === "POST" && (rest[0] === "move" || rest[0] === "copy")) {
      const b = await body();
      const from = await objectRow(token, b.bucketId, objectName(String(b.sourceKey).split("/").map(q)));
      const name = objectName(String(b.destinationKey).split("/").map(q)), bucket = b.destinationBucket ?? b.bucketId;
      if (rest[0] === "move") {
        const moved = await db(token, "PATCH", where(b.bucketId, from.name), { bucket_id: bucket, name });
        if (!moved.length) throw new Fail(403, "new row violates row-level security policy", "Unauthorized");
        return json({ message: "Successfully moved" });
      }
      const version = crypto.randomUUID();
      await Deno.copyFile(file(from.version), file(version));
      try {
        await db(token, "POST", "objects", { bucket_id: bucket, name, version, owner_id: claims.sub ?? null, metadata: from.metadata });
      } catch (e) { await drop([version]); throw e; }
      return json({ Key: `${bucket}/${name}` });
    }
    if (read) {
      const r = rest[0] === "authenticated" || rest[0] === "info" ? rest.slice(1) : rest;
      const row = await objectRow(token, decodeURIComponent(r[0] ?? ""), objectName(r.slice(1)));
      return rest[0] === "info" ? json({ ...row, size: row.metadata?.size, content_type: row.metadata?.mimetype }) : download(req, row, url);
    }
    const bucket = decodeURIComponent(rest[0] ?? "");
    if (m === "DELETE") {
      const names: string[] = rest.length > 1 ? [objectName(rest.slice(1))] : (await body()).prefixes ?? [];
      const gone: Row[] = [];
      for (const n of names) gone.push(...await db(token, "DELETE", where(bucket, n)));
      await drop(gone.map((o) => o.version));
      return json(rest.length > 1 ? { message: "Successfully deleted" } : gone);
    }
    if (m === "POST" || m === "PUT") return upload(req, token, claims, bucket, objectName(rest.slice(1)));
  }
  throw new Fail(404, "Route not found");
}

// ---- edge functions ---------------------------------------------------------------------

type Fn = { child: Deno.ChildProcess; port: number; stamp: number; ready: Promise<void>; used: number; active: number };
const running = new Map<string, Fn>();
const IDLE = 5 * 60_000;

async function stampOf(dir: string): Promise<number> {
  let newest = 0;
  for await (const e of Deno.readDir(dir)) {
    if (e.isFile) newest = Math.max(newest, (await Deno.stat(`${dir}/${e.name}`)).mtime?.getTime() ?? 0);
  }
  return newest;
}

async function secrets(): Promise<Record<string, string>> {
  const text = await Deno.readTextFile(`${FUNCTIONS}/.env`).catch(() => "");
  return Object.fromEntries(text.split("\n").filter((l) => /^[A-Za-z_]\w*=/.test(l)).map((l) => [l.slice(0, l.indexOf("=")), l.slice(l.indexOf("=") + 1).trim()]));
}

async function startFn(name: string, dir: string, stamp: number): Promise<Fn> {
  const probe = Deno.listen({ hostname: "127.0.0.1", port: 0 });
  const port = (probe.addr as Deno.NetAddr).port;
  probe.close();
  const child = new Deno.Command(Deno.execPath(), {
    // A function reaches the network and its own folder, not the rest of the server.
    args: ["run", "--quiet", "--no-prompt", "--allow-net", "--allow-env", `--allow-read=${FUNCTIONS}`, `${dir}/index.ts`],
    cwd: dir, clearEnv: true, stdout: "inherit", stderr: "inherit",
    env: {
      PATH: "/usr/bin:/bin", HOME: "/root", DENO_DIR: `${ROOT}/deno`, DENO_NO_UPDATE_CHECK: "1",
      ...await secrets(),
      SUPABASE_URL: `http://127.0.0.1:${PORT}`, SUPABASE_ANON_KEY: ANON, SUPABASE_SERVICE_ROLE_KEY: SERVICE,
      DENO_SERVE_ADDRESS: `tcp:127.0.0.1:${port}`,
    },
  }).spawn();
  let alive = true;
  const fn: Fn = { child, port, stamp, used: Date.now(), active: 0, ready: Promise.resolve() };
  child.status.then(() => { alive = false; if (running.get(name) === fn) running.delete(name); });
  fn.ready = (async () => {
    // The first start downloads and checks the function's imports, so allow it some time.
    for (const until = Date.now() + 60_000; alive && Date.now() < until;) {
      try { (await Deno.connect({ hostname: "127.0.0.1", port })).close(); return; } catch { await new Promise((r) => setTimeout(r, 50)); }
    }
    try { child.kill(); } catch { /* already gone */ }
    throw new Fail(503, "Function failed to start; see the Backend log", "BOOT_ERROR");
  })();
  fn.ready.catch(() => {});
  return fn;
}

async function callFunction(req: Request, url: URL, path: string[]): Promise<Response> {
  const name = path[0] ?? "", dir = `${FUNCTIONS}/${name}`;
  if (!/^[A-Za-z0-9][A-Za-z0-9_-]*$/.test(name) || !await Deno.stat(`${dir}/index.ts`).catch(() => null)) {
    throw new Fail(404, "Requested function was not found", "NOT_FOUND");
  }
  const open = JSON.parse(await Deno.readTextFile(`${dir}/config.json`).catch(() => "{}")).verify_jwt === false;
  if (!open) await caller(req, url);
  const stamp = await stampOf(dir);
  let fn = running.get(name);
  if (!fn || fn.stamp !== stamp) {
    // Register before awaiting, so parallel first calls share one process.
    const old = fn;
    starting[name] ??= startFn(name, dir, stamp).then((f) => { running.set(name, f); return f; }).finally(() => delete starting[name]);
    fn = await starting[name];
    if (old && old !== fn) try { old.child.kill(); } catch { /* already gone */ }
  }
  await fn.ready;
  fn.active++;
  try {
    return await proxy(req, `http://127.0.0.1:${fn.port}/${path.join("/")}${url.search}`, { "x-forwarded-host": url.host });
  } finally {
    fn.active--;
    fn.used = Date.now();
  }
}
const starting: Record<string, Promise<Fn>> = {};

setInterval(() => {
  for (const [name, fn] of running) {
    if (!fn.active && Date.now() - fn.used > IDLE) { running.delete(name); try { fn.child.kill(); } catch { /* already gone */ } }
  }
}, 30_000);

// ---- studio -----------------------------------------------------------------------------

async function sql(text: string): Promise<Response> {
  if (text.length > 100_000) throw new Fail(413, "Query too long");
  // backend_admin owns the project's schema but is not a superuser. The leading space keeps psql
  // from reading the text as one of its own commands (a backslash command could run a shell).
  const p = new Deno.Command("/usr/bin/psql", {
    args: ["-X", "-q", "-h", "/var/run/postgresql", "-U", "backend_admin", "-d", "backend", "-v", "ON_ERROR_STOP=1", "-v", "VERBOSITY=terse", "--csv", "-c", ` ${text}`],
    stdin: "null", stdout: "piped", stderr: "piped", clearEnv: true, env: { PGOPTIONS: "-c statement_timeout=60000" },
  });
  const out = await p.output();
  return json({ ok: out.success, csv: dec.decode(out.stdout).slice(0, 2_000_000), error: dec.decode(out.stderr) });
}

async function studio(req: Request, path: string[]): Promise<Response> {
  // cloudflared adds these headers. The admin page is for the phone and its own network only.
  if (req.headers.has("cf-connecting-ip") || req.headers.has("cf-ray")) throw new Fail(404, "Route not found");
  if (!path.length || path[0] === "") {
    return new Response(await Deno.readTextFile(`${ROOT}/studio.html`), {
      headers: {
        "content-type": "text/html; charset=utf-8", "cache-control": "no-store", "referrer-policy": "no-referrer",
        "content-security-policy": "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'",
      },
    });
  }
  if (path[0] === "login" && req.method === "POST") {
    // The app writes a one-time code and opens this page with it in the URL fragment.
    const { code } = await req.json();
    const want = await Deno.readTextFile(`${ROOT}/studio-code`).catch(() => "");
    await Deno.remove(`${ROOT}/studio-code`).catch(() => {});
    if (!want || code !== want.trim()) throw new Fail(401, "This link was already used. Open Studio from the app again.");
    return json({ key: SERVICE });
  }
  if ((await verify(bearer(req)))?.role !== "service_role") throw new Fail(401, "Service key needed");
  if (path[0] === "sql" && req.method === "POST") return sql((await req.json()).sql ?? "");
  if (path[0] === "functions" && req.method === "GET") {
    const names: string[] = [];
    for await (const e of Deno.readDir(FUNCTIONS)) if (e.isDirectory && await Deno.stat(`${FUNCTIONS}/${e.name}/index.ts`).catch(() => null)) names.push(e.name);
    return json(names.sort().map((name) => ({ name, running: running.has(name) })));
  }
  throw new Fail(404, "Route not found");
}

// ---- router -----------------------------------------------------------------------------

async function route(req: Request, url: URL): Promise<Response> {
  const [, area, v, ...rest] = url.pathname.split("/");
  if (area === "" || area === "health") return json({ status: "ok" });
  if (area === "studio") return studio(req, [v ?? "", ...rest].filter((p, i) => i || p));
  if (v !== "v1") throw new Fail(404, "Route not found");
  const tail = rest.join("/") + url.search;
  if (area === "rest") {
    const { token } = await caller(req, url);
    const profile = `${req.headers.get("accept-profile") ?? ""},${req.headers.get("content-profile") ?? ""}`;
    if (/storage/i.test(profile)) throw new Fail(406, "Use the storage API for buckets and objects");
    return proxy(req, `${REST}/${tail}`, { authorization: `Bearer ${token}` });
  }
  if (area === "auth") {
    // Links in mails and OAuth redirects arrive without a key.
    if (!["verify", "callback", "authorize", "health"].includes(rest[0])) {
      const key = req.headers.get("apikey") || url.searchParams.get("apikey") || bearer(req);
      if (!await verify(key)) throw new Fail(401, "No API key found in request");
    }
    return proxy(req, `${AUTH}/${tail}`);
  }
  if (area === "storage") return storage(req, url, rest);
  if (area === "functions") return callFunction(req, url, rest);
  throw new Fail(404, "Route not found");
}

await Deno.mkdir(FILES, { recursive: true });
await Deno.mkdir(FUNCTIONS, { recursive: true });

Deno.serve({ port: PORT, hostname: "0.0.0.0", onListen: () => console.log(`Backend gateway on port ${PORT}`) }, async (req) => {
  let res: Response;
  const url = new URL(req.url);
  if (req.method === "OPTIONS" && !url.pathname.startsWith("/functions/")) {
    res = new Response(null, { status: 204, headers: { "access-control-allow-headers": req.headers.get("access-control-request-headers") ?? "*", "access-control-max-age": "3600" } });
  } else {
    try {
      // Browsers send preflights without a key; a function answers its own CORS headers.
      res = req.method === "OPTIONS"
        ? new Response(null, { status: 204, headers: { "access-control-allow-headers": req.headers.get("access-control-request-headers") ?? "*" } })
        : await route(req, url);
    } catch (e) {
      if (!(e instanceof Fail)) console.error(`${req.method} ${url.pathname}: ${(e as Error).message}`);
      const f = e instanceof Fail ? e : new Fail(e instanceof TypeError ? 502 : 500, e instanceof TypeError ? "Backend service is not ready" : "Internal error");
      res = json({ statusCode: String(f.status), error: f.code, message: f.message }, f.status);
    }
  }
  if (url.pathname.startsWith("/studio")) return res;
  for (const [k, val] of Object.entries(CORS)) if (!res.headers.has(k)) res.headers.set(k, val);
  return res;
});
