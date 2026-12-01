#!/usr/bin/env bash
# Run Postgres on the server as the primary database, with Neon kept as a nightly-synced fallback. Run as root on the server.
#   sudo bash postgres.sh setup       start Postgres (Docker, localhost only) + the nightly job and the failover watchdog
#   sudo bash postgres.sh migrate     copy ALL data from Neon (backend stopped meanwhile), verify row counts, then point the backend here
#   sudo bash postgres.sh status      which database the backend uses, health of both, row counts, last backup and sync
#   sudo bash postgres.sh nightly     backup now, then copy the local database to Neon (what the 02:30 timer runs)
#   sudo bash postgres.sh backup      take a backup now (kept locally, uploaded to Object Storage when backup.env exists)
#   sudo bash postgres.sh sync-neon   copy the local database to Neon now (only while the backend uses the local one)
#   sudo bash postgres.sh watchdog    one health check; after 4 failed minutes in a row the backend is switched to Neon (timer: every minute)
#   sudo bash postgres.sh use-neon    point the backend at Neon (the settings saved during migrate)
#   sudo bash postgres.sh use-local   copy Neon's data back here, verify, then point the backend at the local database again
#   sudo bash postgres.sh restore F   restore backup file F into the local database (replaces its data)
#
# Which database is live is read from DB_URL in /opt/codeway/codeway.env (127.0.0.1 = local), so there is no state file to drift.
# The nightly copy to Neon NEVER runs while the backend is on Neon: Neon then has the newer data and must not be overwritten.
# After a failover nothing switches back by itself: run use-local once the local database is healthy.
set -Eeuo pipefail
ENV=/opt/codeway/codeway.env
DBENV=/opt/codeway/db.env
SAVED=/opt/codeway/neon.env.saved
LOG=/opt/codeway/db-failover.log
IMAGE="$( [ -f /opt/codeway/db.image ] && cat /opt/codeway/db.image || echo "${PG_IMAGE:-postgres:18}" )"   # same major version as Neon (pg_dump refuses a newer server)
SCHEDULE="${BACKUP_SCHEDULE:-*-*-* 02:30:00 Asia/Kolkata}"      # systemd calendar spec; 02:30 India time
say() { echo "==> $*"; }
note() { echo "$(date -u +%FT%TZ) $*" | tee -a "$LOG" >&2; logger -t codeway-db "$*" 2>/dev/null || true; }

active() { grep -q '^DB_URL=jdbc:postgresql://127.0.0.1' "$ENV" && echo local || echo neon; }
local_url() { echo "jdbc:postgresql://127.0.0.1:5432/codeway"; }
lpsql() { docker exec -i codeway-db psql -U codeway -d codeway -v ON_ERROR_STOP=1 -tA "$@"; }
local_up() { docker exec codeway-db psql -U codeway -d codeway -tAc 'select 1' >/dev/null 2>&1; }

# The Neon connection as a libpq URI (from the settings saved at migrate, else from codeway.env while it still points at Neon).
neon_uri() {
  local src="$ENV"; [ -f "$SAVED" ] && src="$SAVED"
  python3 - "$src" <<'PY'
import sys, urllib.parse
env = {}
for line in open(sys.argv[1]):
    if "=" in line and not line.startswith("#"):
        k, v = line.rstrip("\n").split("=", 1); env[k] = v
url = env.get("DB_URL", "").removeprefix("jdbc:")
p = urllib.parse.urlsplit(url)
user = urllib.parse.unquote(p.username or env.get("DB_USER", ""))
pw = urllib.parse.unquote(p.password or env.get("DB_PASSWORD", ""))
# dumps, restores and counts use Neon's DIRECT endpoint: through the "-pooler" host, session settings that pg_restore makes
# (an empty search_path) leak onto a connection the pooler hands to the next client. The backend itself keeps its configured URL.
host = p.hostname.replace("-pooler", "") + (f":{p.port}" if p.port else "")
q = dict(urllib.parse.parse_qsl(p.query)); q.setdefault("sslmode", "require")
print(f"postgresql://{urllib.parse.quote(user)}:{urllib.parse.quote(pw)}@{host}{p.path}?{urllib.parse.urlencode(q)}")
PY
}
# psql / pg_dump / pg_restore against Neon, using the same server version as the local database
npsql() { docker run --rm -i -e U="$(neon_uri)" --network host "$IMAGE" sh -c 'psql "$U" -v ON_ERROR_STOP=1 -tA "$@"' sh "$@"; }
neon_up() { npsql -c 'select 1' >/dev/null 2>&1; }

# "table: rows" for every table, exact counts, so a copy can be compared with its source
table_counts() { # $1 = local | neon
  local sql="select string_agg(format('select %L as t, count(*) as n from public.%I', tablename, tablename), ' union all ' order by tablename) from pg_tables where schemaname='public'"
  local q
  if [ "$1" = local ]; then q=$(lpsql -c "$sql"); lpsql -c "select t||': '||n from ($q) x order by t"
  else q=$(npsql -c "$sql"); npsql -c "select t||': '||n from ($q) x order by t"; fi
}

# the official image keeps its data under /var/lib/postgresql/data up to version 17 and under /var/lib/postgresql from 18
pgmount() { local v="${IMAGE#postgres:}"; if [ "${v%%.*}" -ge 18 ] 2>/dev/null; then echo /var/lib/postgresql; else echo /var/lib/postgresql/data; fi; }

setup() {
  PGMOUNT="$(pgmount)"
  mkdir -p /opt/codeway/pgdata /opt/backups
  [ -f /opt/codeway/db.image ] || echo "$IMAGE" > /opt/codeway/db.image
  if [ ! -f "$DBENV" ]; then
    echo "POSTGRES_PASSWORD=$(openssl rand -hex 24)" > "$DBENV"; chmod 600 "$DBENV"
  fi
  if ! docker inspect codeway-db >/dev/null 2>&1; then
    docker pull -q "$IMAGE" >/dev/null
    docker run -d --name codeway-db --restart unless-stopped --env-file "$DBENV" -e POSTGRES_USER=codeway -e POSTGRES_DB=codeway \
      -v "/opt/codeway/pgdata:$PGMOUNT" -p 127.0.0.1:5432:5432 --memory 2g "$IMAGE" >/dev/null
    say "Postgres started (127.0.0.1:5432 only)"
  fi
  for _ in $(seq 1 30); do docker exec codeway-db pg_isready -U codeway -q && break; sleep 1; done
  install -m 755 "$0" /opt/codeway/postgres.sh
  cat > /etc/systemd/system/codeway-backup.service <<'UNIT'
[Unit]
Description=Back up the Codeway database and copy it to Neon
Requires=docker.service
After=docker.service

[Service]
Type=oneshot
ExecStart=/bin/bash /opt/codeway/postgres.sh nightly
UNIT
  cat > /etc/systemd/system/codeway-backup.timer <<UNIT
[Unit]
Description=Nightly Codeway database backup and Neon sync

[Timer]
OnCalendar=$SCHEDULE
Persistent=true

[Install]
WantedBy=timers.target
UNIT
  cat > /etc/systemd/system/codeway-db-watchdog.service <<'UNIT'
[Unit]
Description=Codeway database health check (fails over to Neon)
Requires=docker.service
After=docker.service

[Service]
Type=oneshot
ExecStart=/bin/bash /opt/codeway/postgres.sh watchdog
UNIT
  cat > /etc/systemd/system/codeway-db-watchdog.timer <<'UNIT'
[Unit]
Description=Codeway database health check, every minute

[Timer]
OnBootSec=3min
OnUnitActiveSec=1min
AccuracySec=10s

[Install]
WantedBy=timers.target
UNIT
  systemctl daemon-reload
  systemctl enable --now codeway-backup.timer codeway-db-watchdog.timer >/dev/null 2>&1
  say "Nightly backup + Neon sync scheduled ($SCHEDULE); failover watchdog runs every minute"
}

migrate() {
  [ "$(active)" = neon ] || { echo "codeway.env already points at the local database; nothing to migrate"; exit 1; }
  docker inspect codeway-db >/dev/null 2>&1 || setup
  local_up || { echo "local Postgres is not answering"; exit 1; }
  neon_up || { echo "Neon is not reachable (quota? credentials?), nothing was changed"; exit 1; }
  # the local database must be empty: a migration over existing data would silently overwrite it
  [ "$(lpsql -c "select count(*) from pg_tables where schemaname='public'")" = 0 ] || { echo "the local database already has tables; use restore or use-local instead"; exit 1; }
  grep -E '^(DB_URL|DB_USER|DB_PASSWORD)=' "$ENV" > "$SAVED"; chmod 600 "$SAVED"
  say "Stopping the backend so no write lands in Neon during the copy"
  systemctl stop codeway
  back_to_neon() { echo "!! migration failed: starting the backend on Neon again"; rm -f /opt/codeway/migrate.partial; systemctl start codeway; exit 1; }
  trap back_to_neon ERR
  f=/opt/backups/neon-before-migration.dump
  say "Copying data from Neon"
  docker run --rm --network host -e U="$(neon_uri)" "$IMAGE" sh -c 'pg_dump --no-owner --no-privileges -Fc "$U"' > "$f"
  [ -s "$f" ] || { echo "empty dump"; false; }
  docker exec -i codeway-db pg_restore -U codeway -d codeway --no-owner --no-privileges --single-transaction < "$f"
  say "Comparing row counts (Neon vs here)"
  table_counts neon > /tmp/counts.neon; table_counts local > /tmp/counts.local
  cat /tmp/counts.local
  diff /tmp/counts.neon /tmp/counts.local >/dev/null || { echo "ROW COUNTS DIFFER:"; diff /tmp/counts.neon /tmp/counts.local || true; false; }
  trap - ERR
  pw=$(grep '^POSTGRES_PASSWORD=' "$DBENV" | cut -d= -f2)
  sed -i -e "s#^DB_URL=.*#DB_URL=$(local_url)#" -e "s#^DB_USER=.*#DB_USER=codeway#" -e "s#^DB_PASSWORD=.*#DB_PASSWORD=$pw#" "$ENV"
  systemctl start codeway
  for _ in $(seq 1 90); do curl -fs localhost:8080/api/health >/dev/null && { say "Backend now uses the local database (Neon settings saved in $SAVED)"; note "migrated: backend now on the local database"; return; }; sleep 2; done
  echo "!! Backend not healthy on the local database; switching back to Neon"; use_neon; exit 1
}

use_neon() {
  [ -f "$SAVED" ] || { echo "No saved Neon settings"; exit 1; }
  while IFS= read -r line; do k=${line%%=*}; sed -i "s#^$k=.*#$(printf '%s' "$line" | sed 's/[#&]/\\&/g')#" "$ENV"; done < "$SAVED"
  systemctl restart codeway; say "Backend points at Neon again"; note "backend switched to Neon"
}

use_local() {
  [ "$(active)" = neon ] || { echo "the backend already uses the local database"; exit 0; }
  local_up || { echo "local Postgres is not healthy; fix it first (docker logs codeway-db)"; exit 1; }
  neon_up || { echo "Neon is not reachable, so its data cannot be copied back"; exit 1; }
  say "Stopping the backend, then copying Neon's data (the newer copy) over the local database"
  systemctl stop codeway
  trap 'echo "!! failed: backend stays on Neon"; systemctl start codeway; exit 1' ERR
  f=/opt/backups/neon-before-use-local.dump
  docker run --rm --network host -e U="$(neon_uri)" "$IMAGE" sh -c 'pg_dump --no-owner --no-privileges -Fc "$U"' > "$f"
  [ -s "$f" ] || { echo "empty dump"; false; }
  docker exec -i codeway-db pg_restore -U codeway -d codeway --no-owner --no-privileges --clean --if-exists --single-transaction < "$f"
  table_counts neon > /tmp/counts.neon; table_counts local > /tmp/counts.local
  diff /tmp/counts.neon /tmp/counts.local >/dev/null || { echo "ROW COUNTS DIFFER:"; diff /tmp/counts.neon /tmp/counts.local || true; false; }
  trap - ERR
  pw=$(grep '^POSTGRES_PASSWORD=' "$DBENV" | cut -d= -f2)
  sed -i -e "s#^DB_URL=.*#DB_URL=$(local_url)#" -e "s#^DB_USER=.*#DB_USER=codeway#" -e "s#^DB_PASSWORD=.*#DB_PASSWORD=$pw#" "$ENV"
  rm -f /run/codeway-db-fails
  systemctl start codeway; say "Backend uses the local database again"; note "backend switched back to the local database"
}

backup() {
  mkdir -p /opt/backups
  f="/opt/backups/codeway-$(date -u +%Y-%m-%dT%H%M).dump"
  docker exec codeway-db pg_dump -U codeway -d codeway -Fc > "$f"
  [ -s "$f" ] || { rm -f "$f"; echo "empty backup"; exit 1; }
  say "Backup $f ($(du -h "$f" | cut -f1))"
  if [ -f /opt/codeway/backup.env ]; then
    . /opt/codeway/backup.env
    [ -n "${BACKUP_PAR_URL:-}" ] && curl -fsS --max-time 300 -T "$f" "${BACKUP_PAR_URL}$(basename "$f")" >/dev/null && say "Uploaded to Object Storage" || true
  fi
  ls -1t /opt/backups/codeway-*.dump 2>/dev/null | tail -n +8 | xargs -r rm -f
  LAST_BACKUP="$f"
}

sync_neon() {
  [ "$(active)" = local ] || { say "The backend is on Neon: not copying anything to it (it has the newer data)"; return 0; }
  local_up || { echo "local Postgres is not healthy; not syncing"; return 1; }
  [ "$(lpsql -c 'select count(*) from users')" -gt 0 ] || { echo "the local users table is empty: refusing to overwrite Neon with it"; return 1; }
  neon_up || { note "sync to Neon skipped: Neon is not reachable"; return 1; }
  f="${LAST_BACKUP:-}"
  [ -n "$f" ] && [ -s "$f" ] || { f="/opt/backups/sync-$(date -u +%Y-%m-%dT%H%M).dump"; docker exec codeway-db pg_dump -U codeway -d codeway -Fc > "$f"; }
  say "Copying the local database to Neon (one transaction: if anything fails, Neon is left as it was)"
  docker run --rm --network host -v /opt/backups:/backups:ro -e U="$(neon_uri)" "$IMAGE" \
    sh -c 'pg_restore --no-owner --no-privileges --clean --if-exists --single-transaction -d "$U" "/backups/$(basename "$1")"' sh "$f"
  table_counts local > /tmp/counts.local; table_counts neon > /tmp/counts.neon
  if diff /tmp/counts.neon /tmp/counts.local >/dev/null; then date -u +%FT%TZ > /opt/codeway/last-neon-sync; note "synced the local database to Neon ($(wc -l < /tmp/counts.local) tables)"
  else note "sync to Neon finished but row counts differ"; diff /tmp/counts.neon /tmp/counts.local >&2 || true; return 1; fi
}

nightly() {
  backup || note "nightly backup FAILED"
  sync_neon || note "nightly sync to Neon FAILED (the backend is not affected)"
}

# One health check. Four failures in a row (about four minutes): try restarting Postgres at the second, switch to Neon at the fourth.
watchdog() {
  [ "$(active)" = local ] || return 0
  F=/run/codeway-db-fails
  if local_up; then rm -f "$F"; return 0; fi
  n=$(( $(cat "$F" 2>/dev/null || echo 0) + 1 )); echo "$n" > "$F"
  note "local database check failed ($n)"
  if [ "$n" = 2 ]; then note "restarting the Postgres container"; docker restart codeway-db >/dev/null 2>&1 || docker start codeway-db >/dev/null 2>&1 || true; fi
  if [ "$n" -ge 4 ]; then
    if [ -f "$SAVED" ] && neon_up; then note "FAILOVER: local database is down, switching the backend to Neon"; use_neon; rm -f "$F"
    else note "local database is down and Neon is not usable either: leaving the backend as it is"; fi
  fi
}

status() {
  echo "backend uses : $(active)"
  echo "local db     : $(local_up && echo up || echo DOWN)"
  echo "neon         : $(neon_up && echo reachable || echo UNREACHABLE)"
  echo "last sync    : $(cat /opt/codeway/last-neon-sync 2>/dev/null || echo never)"
  echo "last backup  : $(ls -1t /opt/backups/codeway-*.dump 2>/dev/null | head -1 || true)"
  echo "timers       : $(systemctl list-timers --no-pager 2>/dev/null | grep -E 'codeway-(backup|db-watchdog)' | awk '{print $1,$2,$3,$NF}' | tr '\n' ';')"
  echo "-- rows (local)"; local_up && table_counts local || true
}

restore() {
  [ -f "${1:-}" ] || { echo "usage: postgres.sh restore /opt/backups/<file>.dump"; exit 1; }
  systemctl stop codeway
  docker exec -i codeway-db pg_restore -U codeway -d codeway --no-owner --clean --if-exists --single-transaction < "$1"
  systemctl start codeway; say "Restored $1"
}

case "${1:-}" in
  setup) setup ;; migrate) migrate ;; status) status ;; nightly) nightly ;; backup) backup ;; sync-neon) sync_neon ;;
  watchdog) watchdog ;; use-neon) use_neon ;; use-local) use_local ;; restore) restore "${2:-}" ;;
  *) sed -n '2,13p' "$0"; exit 1 ;;
esac
