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

Expected after about a minute: `{"status":"ok","database":true,"worker":true}`. The answer is 503
when the database is down. `degraded` with `"worker":false` means the background worker isn't
running: `docker compose logs worker`.

## Put the library on the shelf

The app comes with a library of graded books. Create your account in the app first, then:

```bash
docker compose exec app python -m talegloss.seed_books --owner YOUR_USERNAME --update
```

Run the same command after every update: it adds new books and gives the others their current text,
keeping your place and bookmarks. A book whose audiobook is being made is left for the next run, and
books you deleted stay away (`--restore` brings them back). What was passed over is listed.

## Route and DNS

Copy `traefik-talegloss.example.yml` into Traefik's dynamic configuration folder, then set the host
name and the allow-list to your network. Point the host name at the Docker host in your DNS.

Mutual TLS (`tls.options: mtls@file`, requiring a client certificate signed by your home CA) is the
recommended setup on a private network, with the IP allow-list kept as a second layer. Enable it on
Traefik only after the phone app and GPU worker are both configured with their client certificates.
The `talegloss-size` middleware refuses request bodies over 90 MB before they reach the app.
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

Three things are needed to bring TaleGloss back:

| What | Where |
|---|---|
| The database: accounts, books, words, progress | Postgres |
| The media folder: pictures, audio, imported files | `TALEGLOSS_MEDIA_DIR` |
| The secrets | `deploy/.env`, and the hidden files in the media folder (`.jwt_secret`, `.gpu_worker_token`) |

Without `.jwt_secret` everyone has to sign in again; without `.gpu_worker_token` the PC needs the new
one. A backup holds personal data and secrets, so encrypt it, and keep a copy on another machine: a
backup on the same disk is lost with it.

This uses [restic](https://restic.net), which encrypts and keeps versions. Create the repository
once, on another machine or a storage service, and keep its password somewhere other than this
server:

```bash
sudo apt install restic
sudo install -m 600 /dev/null /root/talegloss-restic.pass
sudo nano /root/talegloss-restic.pass          # one line: a long password, also kept elsewhere
sudo restic -r sftp:backup@BACKUP_HOST:/talegloss --password-file /root/talegloss-restic.pass init
```

Save as `/usr/local/bin/talegloss-backup` (`sudo chmod 700`):

```bash
#!/bin/bash
set -euo pipefail
umask 077
export RESTIC_REPOSITORY=sftp:backup@BACKUP_HOST:/talegloss
export RESTIC_PASSWORD_FILE=/root/talegloss-restic.pass
dump=/data/talegloss-backups/talegloss.dump
cd /srv/talegloss/deploy
# The dump first, the files after: a file without a row does no harm, a row without its file does.
docker compose exec -T db pg_dump -U talegloss -d talegloss -Fc > "$dump.new"
mv "$dump.new" "$dump"
restic backup --quiet "$dump" /data/talegloss /srv/talegloss/deploy/.env
restic forget --quiet --prune --keep-daily 14 --keep-weekly 8 --keep-monthly 6
```

Run it every night (`sudo crontab -e`):

```
45 2 * * * /usr/local/bin/talegloss-backup || logger -t talegloss "backup failed"
```

Check now and then that it can be read: `restic check`, and once in a while a restore on another
machine. A backup that was never restored is only a hope.

### Restoring

On the same server or a new one, with the code in `/srv/talegloss`:

```bash
export RESTIC_REPOSITORY=sftp:backup@BACKUP_HOST:/talegloss
sudo -E restic --password-file /root/talegloss-restic.pass restore latest --target /tmp/restore

cd /srv/talegloss/deploy
docker compose down                                # keeps the old database volume for now
sudo cp /tmp/restore/srv/talegloss/deploy/.env .env && sudo chown "$USER": .env && chmod 600 .env
sudo rsync -a --delete /tmp/restore/data/talegloss/ /data/talegloss/
sudo chown -R 10001:10001 /data/talegloss

docker compose up -d db
until docker compose exec -T db pg_isready -U talegloss; do sleep 1; done
sudo cat /tmp/restore/data/talegloss-backups/talegloss.dump |
  docker compose exec -T db pg_restore -U talegloss -d talegloss --clean --if-exists --no-owner --exit-on-error
docker compose up -d --build
curl -s http://127.0.0.1:8095/api/health
sudo rm -rf /tmp/restore                           # it holds the secrets
```

On an existing database volume the password in `.env` has to be the one the volume was created with.
If they differ, remove the volume first (`docker volume rm talegloss_pgdata`); that deletes the
database, which the next steps bring back from the dump.

## Updating

Take a dump first, and note the version you are on. A migration changes the database, and going back
needs both.

```bash
cd /srv/talegloss
git rev-parse HEAD | tee /data/talegloss-backups/before-update.commit
cd deploy
(umask 077; docker compose exec -T db pg_dump -U talegloss -d talegloss -Fc > /data/talegloss-backups/before-update.dump)
git pull
docker compose up -d --build
curl -s http://127.0.0.1:8095/api/health
docker compose exec app python -m talegloss.seed_books --owner YOUR_USERNAME --update
```

The `migrate` service applies database migrations before the API restarts. If a book is being
written, stopping the worker can take a few minutes: it saves the chapter it is waiting for and
carries on after the update.

### Going back

```bash
cd /srv/talegloss
git checkout "$(cat /data/talegloss-backups/before-update.commit)"
cd deploy
docker compose stop app worker
docker compose exec -T db dropdb -U talegloss --force talegloss
docker compose exec -T db createdb -U talegloss talegloss
docker compose exec -T db pg_restore -U talegloss -d talegloss --no-owner --exit-on-error < /data/talegloss-backups/before-update.dump
docker compose up -d --build
```

What was done in the app after the update is lost. Return to the current version later with
`git checkout milestone-0`.

### Base images

Postgres, Python and uv are pinned by version and digest, so nothing changes by itself, security
fixes included. Every month or so look for a newer patch version, put its tag and digest in
`deploy/compose.yaml` and `server/Dockerfile` (`docker buildx imagetools inspect postgres:16-alpine`
prints the digest), and update as above. Stay on Postgres 16: a new major version can't read the old
volume without a dump and restore.
