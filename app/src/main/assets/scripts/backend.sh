#!/bin/sh
# Installs or removes the Backend: PostgREST, Supabase Auth and the Deno gateway on top of the
# PostgreSQL runtime. Called by runtime.sh.
set -e
ACTION="$1"
HERE="$(dirname "$0")"
DEST=/root/.avps/backend
export DEBIAN_FRONTEND=noninteractive

# Arguments: name, SHA-256 and address of a pinned release.
fetch() {
  curl -fsSL "$3" -o "/tmp/$1"
  if ! echo "$2  /tmp/$1" | sha256sum -c - >/dev/null; then
    rm -f "/tmp/$1"
    echo "Backend install failed: checksum mismatch for $1"
    exit 1
  fi
  echo "$1 downloaded"
}

b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }

# A ten-year project key for the given role, signed with $SECRET.
make_key() {
  HEAD="$(printf '{"alg":"HS256","typ":"JWT"}' | b64url)"
  CLAIMS="$(printf '{"role":"%s","iss":"supabase","iat":%s,"exp":%s}' "$1" "$NOW" "$((NOW + 315360000))" | b64url)"
  MAC="$(printf '%s.%s' "$HEAD" "$CLAIMS" | openssl dgst -sha256 -hmac "$SECRET" -binary | b64url)"
  echo "$HEAD.$CLAIMS.$MAC"
}

if [ "$ACTION" = "uninstall" ]; then
  # The database stays in PostgreSQL. Files, functions and keys stay for a new installation.
  rm -rf /root/.avps/backend/bin /root/.avps/backend/auth /root/.avps/backend/deno
  rm -f /root/.avps/backend/start.sh /root/.avps/backend/gateway.ts /root/.avps/backend/studio.html
  echo "Backend removed (tables, files, functions and keys kept)"
  exit 0
fi

if ! ls /var/lib/postgresql/*/main/PG_VERSION >/dev/null 2>&1; then
  sh "$HERE/runtime.sh" postgres install 0
fi
for tool in unzip xz openssl; do
  if ! command -v "$tool" >/dev/null; then
    apt-get update
    apt-get install -y --no-install-recommends unzip xz-utils openssl
    break
  fi
done

mkdir -p "$DEST/bin" "$DEST/auth" /root/functions/hello
GH=https://github.com
fetch postgrest 1503b44f19e306e1419360db2c3ad2cf114f4b5bab64b269b87ed1e9b7ee3d38 \
  "$GH/PostgREST/postgrest/releases/download/v16.8/postgrest-v16.8-linux-static-aarch64.tar.xz"
fetch auth a6726fcf961964d667cc27d7b7d259ed4af385b1d067f724a191a4b0129606b9 \
  "$GH/supabase/auth/releases/download/v2.200.0/auth-v2.200.0-arm64.tar.xz"
fetch deno 038787cef2029b4c8260abfea17bbfd7b7af2d62e023d4d629d0006848c36df1 \
  "$GH/denoland/deno/releases/download/v2.9.9/deno-aarch64-unknown-linux-gnu.zip"
tar xf /tmp/postgrest -C "$DEST/bin"
tar xf /tmp/auth -C "$DEST/auth"
unzip -qo /tmp/deno -d "$DEST/bin"
rm -f /tmp/postgrest /tmp/auth /tmp/deno
cp "$HERE/backend-gateway.ts" "$DEST/gateway.ts"
cp "$HERE/backend-studio.html" "$DEST/studio.html"
cp "$HERE/backend.sql" "$DEST/schema.sql"

if [ ! -f "$DEST/keys.env" ]; then
  SECRET="$(openssl rand -hex 32)"
  NOW="$(date +%s)"
  umask 077
  {
    echo "JWT_SECRET=$SECRET"
    echo "DB_PASSWORD=$(openssl rand -hex 24)"
    echo "ANON_KEY=$(make_key anon)"
    echo "SERVICE_KEY=$(make_key service_role)"
  } > "$DEST/keys.env"
fi

if [ ! -f "$DEST/config.env" ]; then
  cat > "$DEST/config.env" <<'EOF'
# Settings of the Backend. Restart it after a change.
# The public address, used in links that Auth creates:
SITE_URL=http://127.0.0.1:8000
# Anything Supabase Auth understands also works here, for example:
# GOTRUE_DISABLE_SIGNUP=true
# GOTRUE_MAILER_AUTOCONFIRM=false   (needs the GOTRUE_SMTP_* settings)
EOF
  chmod 600 "$DEST/config.env"
fi

if [ ! -f /root/functions/hello/index.ts ]; then
  cat > /root/functions/hello/index.ts <<'EOF'
Deno.serve(async (req) => {
  const { name = "world" } = await req.json().catch(() => ({}));
  return Response.json({ message: `Hello ${name}!` });
});
EOF
fi

# Written last: the app reads this file as the sign of a complete installation.
cat > "$DEST/start.sh" <<'EOF'
#!/bin/bash
# Runs PostgREST, Supabase Auth and the gateway. If one ends, all do, and the app's supervisor
# starts them again.
cd /root/.avps/backend || exit 1
set -a; . ./keys.env; . ./config.env; set +a
trap 'kill $(jobs -p) 2>/dev/null' EXIT
SOCK=/var/run/postgresql
for _ in $(seq 120); do pg_isready -q -h $SOCK && break; sleep 0.5; done
psql -X -h $SOCK -U postgres -tAc "SELECT 1 FROM pg_database WHERE datname='backend'" | grep -q 1 ||
  psql -X -q -h $SOCK -U postgres -c 'CREATE DATABASE backend' || exit 1
# Only the first start and an updated schema need this.
SUM="$(cat schema.sql keys.env | sha256sum)"
if [ "$SUM" != "$(cat schema.done 2>/dev/null)" ]; then
  PGOPTIONS='-c client_min_messages=warning' \
    psql -X -q -h $SOCK -U postgres -d backend -v db_password="$DB_PASSWORD" -f schema.sql >/dev/null || exit 1
  echo "$SUM" > schema.done
fi
DB="$DB_PASSWORD@127.0.0.1:5432/backend"

PGRST_DB_URI="postgres://authenticator:$DB" PGRST_DB_SCHEMAS=public,storage PGRST_DB_ANON_ROLE=anon \
  PGRST_JWT_SECRET="$JWT_SECRET" PGRST_SERVER_HOST=127.0.0.1 PGRST_SERVER_PORT=3001 PGRST_DB_POOL=8 \
  PGRST_LOG_LEVEL=warn bin/postgrest &

( cd auth || exit 1
  export GOTRUE_DB_DRIVER=postgres DATABASE_URL="postgres://supabase_auth_admin:$DB" DB_NAMESPACE=auth
  export GOTRUE_API_HOST=127.0.0.1 PORT=9999 API_EXTERNAL_URL="${API_EXTERNAL_URL:-$SITE_URL}/auth/v1"
  export GOTRUE_SITE_URL="$SITE_URL" GOTRUE_JWT_SECRET="$JWT_SECRET" GOTRUE_JWT_EXP=3600 GOTRUE_JWT_AUD=authenticated
  export GOTRUE_JWT_DEFAULT_GROUP_NAME=authenticated GOTRUE_JWT_ADMIN_ROLES=service_role GOTRUE_LOG_LEVEL=warn
  export GOTRUE_EXTERNAL_EMAIL_ENABLED="${GOTRUE_EXTERNAL_EMAIL_ENABLED:-true}"
  # There is no mail server by default, so new accounts are active at once.
  export GOTRUE_MAILER_AUTOCONFIRM="${GOTRUE_MAILER_AUTOCONFIRM:-true}"
  exec ./auth ) &

DENO_NO_UPDATE_CHECK=1 DENO_DIR=/root/.avps/backend/deno bin/deno run --quiet --no-prompt --allow-net --allow-env \
  --allow-read=/root/.avps/backend,/root/functions --allow-write=/root/.avps/backend,/root/functions \
  --allow-run gateway.ts &
wait -n
exit 1
EOF
echo "Backend installed"
