# Production Deployment Guide

This guide walks through deploying the **EcommerceHub** stack on a VPS using the production Docker Compose file (`docker-compose.prod.yml`). It covers both the self-hosted Postgres path and the managed Postgres path.

---

## What the production stack looks like

```
internet ── nginx ──┬── backend (Spring Boot)
                    ├── frontend (static Vite build)
                    ├── redis (password-protected)
                    └── postgres (optional self-hosted)
```

- `nginx` is the public edge. It does HTTPS, serves the frontend, proxies `/api/*`, `/images/*`, the social login addresses and `/actuator/health` to the backend, and blocks the rest of `/actuator/*`. Its configuration is in `nginx/`: `shop.conf` holds the routes, `tls/` and `plain/` the two edge modes.
- `backend` runs with `SPRING_PROFILES_ACTIVE=prod` and uses environment variables for all credentials.
- `frontend` is a static nginx build. The browser calls the same origin the page came from. The Stripe publishable key is part of the build, so changing it means building the image again.
- `redis` is protected with `requirepass` and persists data with AOF.
- `postgres` is optional; you can replace it with a managed Postgres (AWS RDS, Supabase, DigitalOcean, etc.).

---

## 1. Provision a VPS

- Ubuntu 22.04/24.04 LTS
- 2 vCPU, 4 GB RAM minimum (4 vCPU/8 GB recommended)
- Docker 24+ and Docker Compose v2 installed
- SSH access and a non-root user in the `docker` group
- A firewall allowing ports 22, 80 and 443

---

## 2. Create an `.env` file

Copy the example and fill in real values:

```bash
cp .env.example .env
```

Required variables for `docker-compose.prod.yml`:

| Variable | Purpose |
| --- | --- |
| `POSTGRES_DB` | Database name |
| `POSTGRES_USER` | Database user |
| `POSTGRES_PASSWORD` | Strong database password |
| `REDIS_PASSWORD` | Strong Redis password |
| `JWT_SECRET` | 256-bit base64 secret (e.g. `openssl rand -base64 32`) |
| `BACKEND_IMAGE` | Image tag, e.g. `ghcr.io/owner/ecommerce-backend:v1.0.0` |
| `FRONTEND_IMAGE` | Image tag, e.g. `ghcr.io/owner/ecommerce-frontend:v1.0.0` |
| `DOMAIN` | Public host name, e.g. `shop.example.com` |
| `FRONTEND_URL` | Public URL, e.g. `https://shop.example.com`. Every emailed link starts with it |
| `STRIPE_SECRET_KEY` | Stripe secret key |
| `STRIPE_WEBHOOK_SECRET` | Signing secret of the Stripe webhook endpoint, `https://<domain>/api/public/webhooks/stripe` |
| `SPRING_MAIL_*` | SMTP host, port, username and password |

Optional but recommended:

| Variable | Purpose |
| --- | --- |
| `JWT_EXPIRATION_MS` | Access token lifetime (default 15 min) |
| `JWT_REFRESH_EXPIRATION_MS` | Refresh token lifetime (default 7 days) |
| `EDGE_MODE` | `tls` (default) or `plain`, see section 4 |
| `IMAGE_BASE_URL` | Public image URL (default `<FRONTEND_URL>/images`) |
| `METRICS_SCRAPE_PASSWORD`, `ALERT_EMAIL_TO`, `COMPOSE_PROFILES` | Monitoring with alerts by email, see section 7 |
| `GOOGLE_CLIENT_*`, `GITHUB_CLIENT_*` | Social login. A provider without both its id and its secret is off, and its button is not shown. Register `https://<domain>/login/oauth2/code/google` and `.../github` as the redirect addresses |

---

## 3. Using managed Postgres

If you want a managed database instead of the local `postgres` service:

1. Create the database and user in your managed provider.
2. Set `SPRING_DATASOURCE_URL` to the JDBC URL, for example:
   ```
   SPRING_DATASOURCE_URL=jdbc:postgresql://<host>:5432/<db>?ssl=true
   ```
3. Comment out or remove the `postgres` service from `docker-compose.prod.yml`.
4. Remove the `postgres` dependency from the `backend` service.

---

## 4. HTTPS

The session cookies are `Secure`, so the shop only works over HTTPS. There are two ways to run the edge, chosen with `EDGE_MODE` in `.env`.

**`EDGE_MODE=tls` (default).** nginx gets a certificate from Let's Encrypt and renews it by itself. It needs:

- `DOMAIN` set to the public host name, with its DNS pointing at this server. Several names are separated by a space: `DOMAIN="example.com www.example.com"`.
- Ports 80 and 443 reachable from the internet. Port 80 answers the certificate challenge and redirects everything else.

For the first few seconds, until the certificate arrives, HTTPS connections are refused. If that goes on, look for `acme` in `docker compose -f docker-compose.prod.yml logs nginx`. Let's Encrypt limits how often it issues for a domain, so try a new server with `ACME_DIRECTORY=https://acme-staging-v02.api.letsencrypt.org/directory` first (browsers will not trust that certificate), then remove the line and delete the `acme-state` volume.

**`EDGE_MODE=plain`.** For when something in front already does HTTPS: a Cloudflare Tunnel, a load balancer, another reverse proxy. nginx serves plain HTTP on port 80, so that port must not be reachable from the internet. The proxy has to send `X-Forwarded-For` and `X-Forwarded-Proto`. If it connects from a public address, also give its ranges to the backend as a regular expression in `SERVER_TOMCAT_REMOTEIP_TRUSTED_PROXIES` (add it to the backend's `environment`), or all visitors share one rate limit.

---

## 5. Start the stack

```bash
docker compose -f docker-compose.prod.yml pull
docker compose -f docker-compose.prod.yml up -d
```

Verify everything is up:

```bash
docker compose -f docker-compose.prod.yml ps
curl -s http://localhost/actuator/health
curl -sI https://<domain>
```

---

## 6. CI/CD deployment

The `deploy.yml` GitHub Actions workflow:

1. Builds and pushes images to GHCR on every version tag (`v*`).
2. SSHes to the VPS, updates the `BACKEND_IMAGE` and `FRONTEND_IMAGE` values in `.env`.
3. Pulls and starts the new images.
4. Polls `/actuator/health` for up to 2 minutes.
5. If the health check fails, it restores the previous `.env` and rolls back to the previous images.

Required repository secrets:

- `DEPLOY_HOST`
- `DEPLOY_USER`
- `DEPLOY_SSH_KEY`
- Optional: `DEPLOY_PATH` (defaults to `/opt/ecommerce`)

Required repository **variable** (Settings > Secrets and variables > Actions > Variables):

- `VITE_STRIPE_PUBLISHABLE_KEY`, the `pk_...` key. The build stops without it, because the shop would go live with a card form that never appears.

The workflow only changes the image tags. `docker-compose.prod.yml` and the `nginx/` and `monitoring/` folders on the server are **not** updated by it: copy them over when they change, then run `docker compose -f docker-compose.prod.yml up -d --force-recreate nginx` (and `prometheus alertmanager`, if you use them).

---

## 7. Operations

### View logs

```bash
docker compose -f docker-compose.prod.yml logs -f backend
```

### Get an email when something breaks

Prometheus and Alertmanager are in the compose file but off by default. To turn them on, copy the `monitoring/` folder next to `docker-compose.prod.yml` and add to `.env`:

```bash
METRICS_SCRAPE_PASSWORD=<a long random password>
ALERT_EMAIL_TO=you@example.com
COMPOSE_PROFILES=monitoring
```

Then start the stack again (`up -d`), and send yourself a test alert. The email takes about half a minute:

```bash
docker compose -f docker-compose.prod.yml exec alertmanager amtool alert add TestAlert --alertmanager.url=http://localhost:9093
```

If it does not come, the reason is in `docker compose -f docker-compose.prod.yml logs alertmanager`. The mail account is the shop's own (`SPRING_MAIL_*`).

You are told when the backend is down, answers with errors or slowly, runs out of memory or database connections, when passwords are being guessed from several addresses, and when emails stay unsent. The rules are in `monitoring/alert-rules.yml`. Both pages are closed to the internet; to see them, open a tunnel with `ssh -L 9090:localhost:9090 -L 9093:localhost:9093 user@server` and go to `http://localhost:9090/alerts`.

These run on the server they watch, so they cannot tell you that the whole server is down. For that, let a service outside it (UptimeRobot, for example) open `https://<domain>/actuator/health` every few minutes.

### Back up the database

```bash
docker compose -f docker-compose.prod.yml exec -T postgres pg_dump -U $POSTGRES_USER -d $POSTGRES_DB > backup.sql
```

### Back up the uploaded files

Product images, avatars and dispute evidence live in two volumes, not in the database:

```bash
docker compose -f docker-compose.prod.yml exec -T backend tar -cf - images dispute-evidence > uploads.tar
```

They survive a deploy and `docker compose down`, but not `down -v`.

### Move an older server to this configuration

Before this version the uploaded files lived inside the backend container, and recreating it deletes them. Once, before the first update:

```bash
docker cp ecommerce-backend-prod:/app/images ./old-images
```

Then copy the new `docker-compose.prod.yml` and `nginx/` over, add `DOMAIN` (and `EDGE_MODE=plain` if something else already does HTTPS) to `.env`, start the stack, and put the files back:

```bash
tar -C old-images -cf - . | docker compose -f docker-compose.prod.yml exec -T backend tar -xf - -C /app/images
```

Dispute evidence was in `/app/dispute-evidence` and moves the same way.

### Restart a service

```bash
docker compose -f docker-compose.prod.yml restart backend
```

### Rolling back manually

If the automatic rollback does not trigger, revert the image tags in `.env` and run:

```bash
docker compose -f docker-compose.prod.yml pull
docker compose -f docker-compose.prod.yml up -d --remove-orphans
```

---

## 8. Security checklist

- [ ] `.env` is never committed; it is listed in `.gitignore`.
- [ ] `JWT_SECRET` is at least 32 bytes, base64 encoded, and unique per environment.
- [ ] `REDIS_PASSWORD` and `POSTGRES_PASSWORD` are generated with a password manager.
- [ ] Stripe keys are live keys only in the production `.env`.
- [ ] `management.endpoints.web.exposure` does not expose sensitive endpoints to the internet.
- [ ] The host firewall blocks port 8080 (backend) and 6379 (Redis) from public access.
- [ ] SSH is key-only and root login is disabled.
