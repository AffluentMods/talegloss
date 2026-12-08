# Deploying the server

The server is a Docker Compose stack: Postgres, a one-shot migration, and the API. These steps
assume a Linux Docker host with an existing Traefik reverse proxy and a local DNS server. Replace
the example names and paths with yours.

## First install

```bash
sudo mkdir -p /srv/talegloss /data/talegloss /data/talegloss-backups
sudo chown "$USER": /srv/talegloss
sudo chown 10001:10001 /data/talegloss           # the container runs as uid 10001

git clone https://github.com/AffluentMods/talegloss.git /srv/talegloss
cd /srv/talegloss/deploy

cp .env.example .env
chmod 600 .env
sed -i "s/^POSTGRES_PASSWORD=.*/POSTGRES_PASSWORD=$(openssl rand -hex 24)/" .env
nano .env        # set TALEGLOSS_ANTHROPIC_API_KEY and TALEGLOSS_MEDIA_DIR=/data/talegloss

cp compose.override.example.yaml compose.override.yaml   # if Traefik runs on this host
docker compose up -d --build
docker compose ps
curl -s http://127.0.0.1:8095/api/health
```

Expected: `"status":"ok"`, `"database":true`, `"claude_configured":true`.

## Route and DNS

Copy `traefik-talegloss.example.yml` into Traefik's dynamic configuration folder, then set the host
name and the allow-list to your network. Point the host name at the Docker host in your DNS.

Mutual TLS (`tls.options: mtls@file`, requiring a client certificate signed by your home CA) is the
recommended setup on a private network, with the IP allow-list kept as a second layer. Enable it on
Traefik only after the phone app and GPU worker are both configured with their client certificates.
If you expose TaleGloss without mTLS, replace `options: mtls@file` with `tls: {}`.

The sign-in limiter needs the real client address, which uvicorn takes from `X-Forwarded-For`
only for requests from `TALEGLOSS_TRUSTED_PROXIES`, which compose requires. Set it to Traefik's
network subnet in `.env`; the command to find it is in `.env.example`.

## Phone

If your reverse proxy uses a private certificate authority, install its root certificate on the
phone as a CA certificate (Settings -> Security -> Encryption & credentials -> Install a
certificate -> CA certificate). The app trusts user-installed CAs for `*.home.lan` only.

If your Traefik route requires mTLS, also install your client certificate (`.p12` or `.pfx`) as a
VPN & app user certificate on the phone, then pick it in TaleGloss under **Client certificate** on
the Connect screen or in **Profile**. Public or non-mTLS servers do not need a client certificate.

Creating the first account asks for a one-time setup code, so nobody else on the network can
claim the server first. Read it from the log (`docker compose logs app | grep "Setup code"`) or
from `.setup_code` in the media folder, or set your own with `TALEGLOSS_SETUP_CODE` in `.env`.
It stops working once the account exists.

## Backups

Nightly database dump, kept for 14 days (`sudo crontab -e`):

```
45 2 * * * docker exec talegloss-db-1 pg_dump -U talegloss -d talegloss -Fc > /data/talegloss-backups/talegloss-$(date +\%F).dump && find /data/talegloss-backups -name "talegloss-*.dump" -mtime +14 -delete
```

## Updating

```bash
cd /srv/talegloss && git pull
cd deploy && docker compose up -d --build
```

The `migrate` service applies database migrations before the API restarts.
