# Optional sports service

Fire TV can read [Ball Exclusives](https://ballexclusives.com/data/) directly. Use this service for API-Sports or TheSportsDB credentials, additional competitions and shared request budgets. See [sports coverage](SPORTS.md).

## Run locally

From the project root with Python 3.12+ and uv, run

```sh
uv sync --project server --locked
server/.venv/bin/python -m pytest -q server/tests
server/.venv/bin/uvicorn server.main:app --host 127.0.0.1 --port 8765 --workers 1 --no-access-log
```

Check `GET /health` for HTTP 200. The server starts without keys. Its sports routes report unavailable providers until configured.

## Deploy privately

1. Install the server directory at `/opt/afterimage/server`. Run `uv sync --project /opt/afterimage/server --locked --no-dev` with a system Python accessible to the service account.
2. Copy [.env.example](.env.example) outside the checkout to `/etc/afterimage.env`. Give it mode 0600. Set provider credentials and a writable SQLite path for the quota counters and public event cache.
3. Use a dedicated unprivileged user and one worker. The example [systemd unit](afterimage.service) binds to loopback. Put a trusted TLS proxy in front of it. The [Caddyfile](Caddyfile) needs your own hostname. It answers only private addresses until you add your home's public IP to `remote_ip`. Rate-limit requests as well. The routes share your provider quota and have no public authentication. Keep request-body logging off.
4. Enter the HTTPS origin under Settings → System & privacy → Advanced → Sports service on the TV. Clear it to resume direct coverage. Followed team IDs are specific to their provider.
