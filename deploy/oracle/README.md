# Backend on Oracle Cloud Always Free

One ARM server (VM.Standard.A1.Flex, **2 OCPUs, 12 GB**, Ubuntu 24.04, 50 GB disk) in **US Midwest (Chicago)**,
next to the Neon database in Ohio. It stays within Oracle's Always Free limits, so the server costs $0.

Same app as on AWS: Spring Boot as a systemd service, learner code in a throwaway Docker sandbox per run
(Java, Python, Node, g++), Caddy for HTTPS at `https://<ip-with-dashes>.sslip.io`.

## What's different from AWS

| | AWS (`deploy/ec2`) | Oracle (`deploy/oracle`) |
|---|---|---|
| Create the server | `deploy/ec2/launch.sh` | `deploy/oracle/launch.sh` |
| OS | Amazon Linux 2023 | Ubuntu 24.04 (setup opens ports 80/443 in Oracle's host firewall too) |
| Auto-deploy | GitHub Actions SSHes in (OIDC + temporary firewall rule) | **Pull**: Actions publishes the release `backend-latest`; the server checks every 2 minutes, verifies the checksum, installs, health-checks, and rolls back if unhealthy. Nothing inbound is needed. |
| Public IP | changes on stop/start | survives stop/start (released only when the server is terminated) |
| Database | Neon | Neon, or Postgres on the server with `--postgres` |

## Cutover (when you say go)

```bash
oci session authenticate --region us-chicago-1 --profile-name codeway   # sign in (browser), lasts 60 min
./deploy/oracle/launch.sh              # network + server + setup + deploy; prints the new BACKEND_URL
# or, to also move the database onto the server with nightly backups:
./deploy/oracle/launch.sh --postgres
```

Then:

1. Check the new backend: `curl https://<ip-with-dashes>.sslip.io/api/health` and try a few challenges.
2. In Vercel, set `BACKEND_URL` to the new URL and redeploy. Update `frontend/.env.local` too.
3. Switch auto-deploy: in `.github/workflows/publish-backend.yml` uncomment the `push` trigger, delete
   `.github/workflows/deploy-backend.yml`, and push. Every backend push now reaches Oracle within ~2 minutes.
4. When the site works on Oracle, delete the AWS server: `./deploy/ec2/launch.sh destroy` (also removes its firewall
   group and key pair). Optionally remove the GitHub deploy role in AWS IAM (`codeway-github-deploy`).

`deploy/oracle/codeway.env` (git-ignored) holds the server config; it was created from the AWS one.

## Day-to-day

| Task | Command |
|---|---|
| Backend URL | `./deploy/oracle/launch.sh url` |
| Shell on the server | `./deploy/oracle/launch.sh ssh` |
| Your IP changed (SSH blocked) | `./deploy/oracle/launch.sh myip` |
| Logs | `sudo journalctl -u codeway -f` (on the server) |
| Auto-update log | `sudo journalctl -u codeway-update -n 50` |
| Deploy right now | `sudo systemctl start codeway-update` (after the publish workflow ran) |
| Edit config | `sudo nano /opt/codeway/codeway.env`, then `sudo systemctl restart codeway` |
| Stop / start | `./deploy/oracle/launch.sh stop` / `start` |

## Self-hosted Postgres (primary) with Neon as the fallback

The backend uses Postgres 18 on the server (Docker, `127.0.0.1` only, data in `/opt/codeway/pgdata`, same major version as Neon).
Neon is kept as a copy that is refreshed every night and used automatically if the local database fails.

- **Nightly, 02:30 India time** (`codeway-backup.timer`): back up the local database to `/opt/backups` (7 kept), then copy it to Neon in
  one transaction, and compare every table's row count. The copy never runs while the backend is on Neon (Neon then has the newer data).
- **Failover** (`codeway-db-watchdog.timer`, every minute): after 2 failed checks the Postgres container is restarted; after 4 the backend
  is switched to Neon. It does **not** switch back by itself. Events are logged in `/opt/codeway/db-failover.log` and the journal (`codeway-db`).
- **Back to local** after a failover: `sudo bash /opt/codeway/postgres.sh use-local` stops the backend, copies Neon's data over the local
  database, checks the counts and switches back.
- Neon's settings are saved in `/opt/codeway/neon.env.saved`; dumps, restores and counts use Neon's direct host (not `-pooler`), because the
  pooler leaks `pg_restore`'s session settings to other clients.
- Commands: `sudo bash /opt/codeway/postgres.sh status | backup | nightly | sync-neon | use-neon | use-local | restore <file>`
  (`setup` and `migrate` are for the first install). Change the time with `BACKUP_SCHEDULE='*-*-* 02:30:00 Asia/Kolkata'` and rerun `setup`.
- Backups live only on this server and in Neon: there is no Object Storage copy unless you add one (`backup.env` with `BACKUP_PAR_URL`).

## AI usage limits

- **Hints:** 10 per learner per rolling hour (`HINTS_PER_HOUR`), counted in the database so restarts don't reset it. The eleventh
- **Mock interviews:** each learner gets `INTERVIEWS_PER_DAY` (3) interviews per UTC day. The interviewer, the problem writer and the report use their
  own AI allowance (`INTERVIEW_AI_USER_LIMIT` 80 per learner, `INTERVIEW_AI_GLOBAL_LIMIT` 600 for the app, per UTC day), so they never use up the shared
  40/300 calls that hints and exercises draw on. Problems are written once, checked against a reference solution, and shared by everyone; with
  `INTERVIEW_WARM=true` the server keeps two ready per topic and difficulty (one is started every two minutes while the allowance has room).
- **Problem variety:** each topic has a list of kinds of problem (`ProblemAngles`: for Arrays & Hashing, strings, grids, logs, a small stateful class, parsing, range updates
  and more). A new problem is built around the kind the bank and that learner have seen least, with a random story setting, and remembers its kind; a stored
  problem of a kind the learner has not met is served first. Raising `CONTENT_VERSION` retires the older, all-alike problems (the warmer and on-demand writing refill).
- **Streak and calendar:** a problem solved in a mock interview counts like a correct practice submission: it fills the same calendar day and keeps the same streak.
- **Sam's voice:** `sudo bash piper.sh` (once, from the folder `deploy.sh` uploads; `setup.sh` runs it too) installs Piper with a male English voice and
  `lame`, and sets `INTERVIEW_VOICE_*` in `codeway.env`. Each spoken line is made in memory and returned as a ~4 KB/s MP3: nothing is stored. At most
  `INTERVIEW_VOICE_CONCURRENCY` (2) lines are made at once, a line is cut at 700 characters, and one interview may ask for 20,000 characters in total.
  He talks at 1.15x slower than Piper's default with half a second after each sentence (`INTERVIEW_VOICE_PACE`, `INTERVIEW_VOICE_PAUSE`). Without it the endpoint answers 501 and the browser uses its own voice. It costs about 60 MB of disk and a little CPU while a line is made.
  is refused before any AI call, with the minutes until the next one opens. The browser can't log hint events itself.
- **Lessons:** written by the AI at most once per concept and language, then served to everyone from the database. Other
  languages are translated from an existing lesson. Concurrent first views share one generation; a failed generation isn't
  retried for 30 minutes; if today's AI allowance is used up nothing is saved, so the real lesson can still be generated later.
- **Per-user and app-wide daily AI caps** (`AI_DAILY_USER_LIMIT`, `AI_DAILY_GLOBAL_LIMIT`) still apply to everything.

## Sandbox and disk safety

- **Sandbox:** every run is a throwaway container: no network, read-only system files, no Linux capabilities, non-root,
  no privilege gain, limits on memory (512 MB), CPU, processes (128) and the size of any file a program writes (32 MB),
  and, with `RUNNER_RUNTIME=runsc`, running on **gVisor** instead of the server's kernel (~1.5x slower, much harder to escape).
- **Run folders** live on a 2 GB in-memory disk (`/opt/codeway/tmp`), so a program that prints or writes nonstop can't fill
  the real disk. Tested: infinite printing stops at 32 MB, a file-writing loop is killed at ~470 MB, real disk unchanged.
- `harden.sh` also caps the journal (300 MB) and Docker logs, cleans stale run folders and containers hourly, logs a warning
  above 85% disk, applies security updates automatically (reboot at 21:00 UTC only if a kernel update needs it), and
  switches off rpcbind. All of it runs from `setup.sh`; re-run it by hand with `sudo bash deploy/oracle/harden.sh` (copied to the server) if needed.
- Billing: the boot volume is a fixed 50 GB (200 GB is free), so a full disk can't raise the bill; it can only stop the service.
- Turn gVisor off (back to plain Docker): clear `RUNNER_RUNTIME` in `/opt/codeway/codeway.env`, `sudo systemctl restart codeway`.
- Not covered: learner code and the hidden tests run in the same process, so a determined learner could read the tests or fake
  passing lines. That only affects their own mastery.

## Staying free

- Keep the server at 2 OCPUs / 12 GB or less (the Always Free A1 limit since June 2026), and boot volumes within 200 GB.
- On a Free Tier account Oracle may reclaim Always Free servers that sit mostly idle for 7 days. Upgrading the account
  to Pay As You Go (console: Billing) avoids that; Always Free resources stay free.
- If `launch.sh` reports no ARM capacity, it already tried all three availability domains: retry later.
