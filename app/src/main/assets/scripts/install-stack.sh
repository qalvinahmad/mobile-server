#!/bin/sh
# Mobile Server stack installer. Runs inside Debian under proot as fake root.
set -e

export DEBIAN_FRONTEND=noninteractive
export APT_LISTCHANGES_FRONTEND=none
export LC_ALL=C.UTF-8

echo "== preparing"
mkdir -p /usr/sbin
cat > /usr/sbin/policy-rc.d <<'EOF'
#!/bin/sh
exit 101
EOF
chmod +x /usr/sbin/policy-rc.d
sed -i '/deb-src/d; /backports/d' /etc/apt/sources.list 2>/dev/null || true
mkdir -p /run/php /run/mysqld /var/log/nginx /var/www/html

echo "== apt update"
apt-get update

echo "== core packages"
apt-get install -y --no-install-recommends \
  nginx php-fpm php-cli php-sqlite3 php-mysql php-pgsql sqlite3 \
  sudo curl wget ca-certificates procps nano less unzip zip git xz-utils cron

PHP_VER="$(ls /etc/php | sort -V | tail -n1)"
echo "== PHP $PHP_VER"

echo "== nginx config"
cat > /etc/nginx/sites-available/default <<'EOF'
server {
    listen 8080 default_server;
    listen [::]:8080 default_server;
    server_name _;
    root /var/www/html;
    index index.php index.html;

    location / {
        try_files $uri $uri/ =404;
    }

    location ~ \.php$ {
        include snippets/fastcgi-php.conf;
        fastcgi_pass unix:/run/php/php-fpm.sock;
        fastcgi_read_timeout 120s;
    }
}
EOF
sed -i 's/^user .*/user root;/' /etc/nginx/nginx.conf 2>/dev/null || true

echo "== php-fpm pool"
POOL="/etc/php/$PHP_VER/fpm/pool.d/www.conf"
if [ -f "$POOL" ]; then
  sed -i "s#^listen = .*#listen = /run/php/php$PHP_VER-fpm.sock#" "$POOL"
  sed -i 's#^;*listen.owner = .*#listen.owner = root#' "$POOL"
  sed -i 's#^;*listen.group = .*#listen.group = root#' "$POOL"
  sed -i 's#^;*listen.mode = .*#listen.mode = 0666#' "$POOL"
  sed -i 's#^user = .*#user = root#' "$POOL"
  sed -i 's#^group = .*#group = root#' "$POOL"
fi
# nginx always points at the stable name; the default PHP version owns the link.
ln -sfn "/run/php/php$PHP_VER-fpm.sock" /run/php/php-fpm.sock

echo "== landing page"
cat > /var/www/html/index.php <<'EOF'
<?php
$php = PHP_VERSION;
$checks = [];
foreach (['nginx :8080' => 8080, 'node :3000' => 3000] as $name => $port) {
    $fp = @fsockopen('127.0.0.1', $port, $errno, $errstr, 0.3);
    $checks[$name] = $fp ? true : false;
    if ($fp) fclose($fp);
}
header('Content-Type: text/html; charset=utf-8');
?>
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Mobile Server</title>
<style>
  :root { color-scheme: light dark; --bg:#f6f6f6; --card:#fff; --text:#1d1d1d; --muted:#595959;
          --line:#dedede; --up:#1b7a3d; --off:#c21f1f; }
  @media (prefers-color-scheme: dark) {
    :root { --bg:#121212; --card:#1c1c1c; --text:#f2f2f2; --muted:#b0b0b0;
            --line:#363636; --up:#63cc89; --off:#ff8080; }
  }
  body { margin:0; background:var(--bg); color:var(--text); font:16px/1.6 system-ui,sans-serif;
         display:flex; min-height:100vh; align-items:center; justify-content:center; }
  main { box-sizing:border-box; width:min(560px,calc(100% - 40px)); padding:24px; background:var(--card);
         border:1px solid var(--line); border-top:3px solid #f6821f; border-radius:10px; }
  h1 { font-size:28px; letter-spacing:-.3px; margin:0 0 4px; }
  p { color:var(--muted); margin:0 0 20px; }
  .row { display:flex; justify-content:space-between; gap:16px; padding:12px 0; border-top:1px solid var(--line); }
  .dot { color:var(--up); }
  .off { color:var(--off); }
  code { color:var(--text); }
</style>
</head>
<body>
<main>
  <h1>It works.</h1>
  <p>Debian is serving this page from an Android phone.</p>
  <div class="row"><span>PHP</span><code><?= htmlspecialchars($php) ?></code></div>
  <?php foreach ($checks as $name => $up): ?>
  <div class="row"><span><?= htmlspecialchars($name) ?></span>
    <span class="<?= $up ? 'dot' : 'off' ?>"><?= $up ? 'up' : 'down' ?></span></div>
  <?php endforeach; ?>
  <div class="row"><span>Document root</span><code>/var/www/html</code></div>
</main>
</body>
</html>
EOF
rm -f /var/www/html/index.html /var/www/html/index.nginx-debian.html

echo "== node.js"
NODE_VER="v22.14.0"
if curl -fsSL "https://nodejs.org/dist/$NODE_VER/node-$NODE_VER-linux-arm64.tar.xz" -o /tmp/node.tar.xz; then
  tar -xJf /tmp/node.tar.xz -C /usr/local --strip-components=1
  rm -f /tmp/node.tar.xz
  echo "node $(/usr/local/bin/node -v) installed"
else
  echo "!! node download failed, falling back to Debian nodejs"
  apt-get install -y --no-install-recommends nodejs npm || echo "!! node install failed"
fi
mkdir -p /root/app
cat > /root/app/server.js <<'EOF'
const http = require('http');
const port = Number(process.env.PORT || 3000);
const started = Date.now();
http.createServer((req, res) => {
  res.writeHead(200, { 'Content-Type': 'application/json' });
  res.end(JSON.stringify({
    app: 'mobile-server',
    runtime: 'node ' + process.version,
    uptime: Math.round((Date.now() - started) / 1000)
  }, null, 2));
}).listen(port, '0.0.0.0', () => console.log('node listening on ' + port));
EOF

if [ "$AVPS_MARIADB" = "1" ]; then
  echo "== mariadb"
  if apt-get install -y --no-install-recommends mariadb-server; then
    mkdir -p /run/mysqld /var/lib/mysql /etc/mysql/mariadb.conf.d
    if [ ! -d /var/lib/mysql/mysql ]; then
      mariadb-install-db --user=root --datadir=/var/lib/mysql --skip-test-db || true
    fi
    cat > /etc/mysql/mariadb.conf.d/99-mobile-server.cnf <<'EOF'
[mysqld]
bind-address = 127.0.0.1
innodb_use_native_aio = 0
skip-name-resolve
EOF
    echo "mariadb installed"
  else
    echo "!! mariadb install failed (continuing)"
  fi
fi

apt-get clean
echo "== done"
