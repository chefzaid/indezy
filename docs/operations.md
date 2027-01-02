# Operations Runbook

This runbook covers the Indezy application layer. Use the `swirl-cloud` runbooks when GitLab, Argo CD, ingress, Vault, External Secrets, PostgreSQL, or another shared service is unhealthy.

## Runtime Surfaces

| Surface | Address |
|---|---|
| application | `https://indezy.swirlit.dev` |
| GitLab project and pipelines | `https://gitlab.swirlit.dev/swirl/indezy` |
| SonarQube quality dashboard | `https://sonarqube.swirlit.dev/dashboard?id=swirl%3Aindezy` |
| Argo CD application | `https://argocd.swirlit.dev/applications/indezy` |
| backend service | `indezy-server.apps.svc.cluster.local:8080` |
| frontend service | `indezy-web.apps.svc.cluster.local:8080` |
| shared PostgreSQL | `postgres.swirl.internal:5432` |
| Prometheus metrics | `indezy-server.apps.svc.cluster.local:8081/actuator/prometheus` |

## First Checks After A Rollout

```bash
kubectl get application indezy -n infra
kubectl get deployment,pod -n apps -l 'app in (indezy-server,indezy-web)'
kubectl get service indezy-server indezy-web -n apps
kubectl get ingress indezy-ingress indezy-api-ingress indezy-sso-api-ingress indezy-public-api-ingress indezy-stream-api-ingress -n apps
kubectl get externalsecret indezy-server-secret indezy-registry-auth \
  indezy-mail indezy-db-admin-credentials -n apps
kubectl rollout status deployment/indezy-server -n apps
kubectl rollout status deployment/indezy-web -n apps
curl --fail https://indezy.swirlit.dev/health
```

Actuator and Prometheus endpoints bind only on internal management port `8081` (`/actuator/health`, `/actuator/prometheus`) and are never exposed through Ingress; check the backend health endpoint through a port-forward to port `8081` (see [Backend is running but not ready](#backend-is-running-but-not-ready)). Healthy means the expected Git revision is `Synced` and `Healthy` in Argo CD, both Deployments have an available replica, External Secrets report `Ready=True`, and both health endpoints succeed.

## Logs

```bash
kubectl logs deployment/indezy-server -n apps --tail=200
kubectl logs deployment/indezy-web -n apps --tail=200
kubectl get pods -n apps
```

The Kubernetes profile writes Logstash-compatible JSON to stdout. Fluent Bit
automatically enriches and indexes it in Elasticsearch; use the repository-owned
**Indezy — Application Logs** Kibana dashboard (fixed to `indezy-server` and
`indezy-web`, described below).
Every request gets an id (`RequestIdFilter`): the caller's `X-Request-Id` when it is a plain one of up to 64
characters, else a new UUID, returned in the response's `X-Request-Id` header and written with the HTTP method on each
line the request logs (`request_id`, `method`). Filter on `request_id` to follow one request; the path is not logged,
since some carry a token.
Prometheus discovers the backend pod annotations automatically, and Grafana
loads the repository-owned **Indezy Overview** dashboard from its labeled
ConfigMap.

The offer collection exports, per job board (`site` label): `indezy_offers_runs_total`
(`outcome` = `success` or `failure`), `indezy_offers_found_total`, `indezy_offers_new_total`
and `indezy_offers_run_duration_seconds`, counted by the replica that ran the site, and,
read from the shared site statuses at most once a minute, `indezy_offers_site_consecutive_failures`,
`indezy_offers_site_last_found` and `indezy_offers_site_last_success_age_seconds`;
`indezy_offers_geocoding_timeouts_total` counts the place lookups that failed. The
**Indezy Overview** dashboard shows the failed runs in a row and what the last run found per
site, the new offers per hour and the runs and geocoding timeouts per hour. Indezy's own alert
rules ([`infra/alerts.yaml`](../infra/alerts.yaml), published to the platform's Prometheus by onboarding) alert when a
site fails three runs in a row (`IndezyOfferSiteFailing`), when every successful reading of a
site over 24 hours found nothing (`IndezyOfferSiteFindsNothing`, a sign its pages changed; offers it still lists and
Indezy already holds count as found) and
when more than 20 lookups to `geo.api.gouv.fr` fail in an hour (`IndezyGeocodingTimeouts`);
their runbooks are under [Alerts](#alerts).

Request durations (`http_server_requests_seconds`) carry buckets at 100 ms, 250 ms, 500 ms, 1 s, 2 s and 5 s
(`management.metrics.distribution.slo`), with `management.metrics.web.server.max-uri-tags: 1000` covering all API
routes without Micrometer truncation. The dashboard's **Response Time** shows the average and the 95th percentile,
**Slowest Routes** the five slowest routes (excluding actuator, `/attachments`, `/network/stream` SSE connections, AI
LLM calls `/ai/.*`, `/ai-(summary|review)`, `/network/reviews/client/.*/polish`, `/mission-log/synthesize`,
`/cv-profiles/.*/translate`, ClamAV-scanned/50 MB upload & public download/ZIP/export routes `/network/files.*`,
`/public/network-files.*`, `/compliance-documents.*`, `/public/compliance-packs.*`, `/public/mission-portal/.*/compliance/.*`,
`/application-profile/cv`, `/public/profiles/.*/cv.pdf`, `/expenses/receipts.*`, `/contract-analysis.*`, `/profile-import.*`,
`/users/{import,export,cv,avatar}`, `/facturx-check`, billing asset uploads, PDF/DOCX/CSV/dossier/template-preview/FEC-export/document-email routes (`/(pdf|docx|dossier)`, `/expenses/report/.*`, `/export/csv.*`, `/(invoices|quotes)/(template-preview|export/.*|.*/email)`, `/contacts/.*/emails`, `/users/notifications/test-digest`, `/invoices/style-preview`, `/cv-profiles/preview`), synchronous outbound/inbound email routes (`/public/emails/inbound`, `/network/invitations/.*/resend`, `/testimonials/.*/renew`, `/activity-reports/.*/(submit|link)`, `/public/activity-reports/decision`, `/public/mission-portal/.*/cras/.*/decision`, `/bookings/.*/cancel`, `/public/booking/cancel/.*`, `/auth/(register|verify-email/resend|password/forgot)`, `/admin/accounts/.*/resend-verification`, `/admin/support/requests/[^/]+`, `/public/support/requests`, `/users/me/deletion`, plus method-scoped `POST` exclusions for `/projects/[^/]+/portal-links`, `/public/booking/[^/]+`, `/testimonials`, `/public/testimonials`, and `/network/invitations/contacts/[^/]+`), and
synchronous external-HTTP lookups (`/offers/link`, `/offers/skills-gap/trainings`, `/invoices/exchange-rate`, `/network/posts/.*/preview/refresh`, `/network/companies.*`, `/network/membership/verification`, `/commute/.*`, `/clients/.*/external-benchmarks`, `/clients/.*/health`, `/companies/search`, plus bulk/ICS/email-schedule/DNS routes `/contacts/import/.*`, `/contacts/[^/]+/(personal-data|erase)`, `/invoices/reconciliation`, `/(clients|contacts|sources)/bulk-delete`, `/projects/bulk`, `/projects/by-freelance/[^/]+/tags/rename`, `/sources/[^/]+/merge`, `/contacts/emails/scheduled/campaign/[^/]+`, `/offers/states`, `/calendar/export.ics`, `/public/calendar/[^/]+.ics`, `/(bookings|interview-steps|network/events)/[^/]+/ics`, `/public/booking/ics/[^/]+`, `POST /offers/import`, `POST /contacts/emails/(scheduled|reminders)`, `POST /prospection-sequences`, `DELETE /contacts/emails/scheduled`, and `POST|PUT /users/webhooks.*`))
and **Server Errors by Route** the routes answering 5xx (excluding actuator). The bottom row of **Indezy Overview**
(Panels 17–19) also tracks **HikariCP Pending Connections**, **JVM Heap Usage (%)**, and **ClamAV Scan Unavailability (15m)**.
Seven more rules in [`infra/alerts.yaml`](../infra/alerts.yaml) (10 rules total) watch API availability, latency,
connection-pool health, JVM memory, and malware scanning: `IndezyApiErrors` (> 5 % 5xx over 10 min with ≥ 20 requests),
`IndezyApiSevereErrors` (> 15 % 5xx over 5 min, critical), `IndezyApiSlow` (P95 > 1 s for 15 min, using the same
exclusion list as Response Time and Slowest Routes), `IndezyServerDown` (critical when Prometheus cannot scrape a healthy backend pod for
2 min), `IndezyHikariPendingConnections` (> 5 pending DB connections for 5 min), `IndezyJvmHeapHigh` (JVM heap > 85 %
for 10 min), and `IndezyClamavUnavailable` (≥ 3 ClamAV scan failures in 15 min).

Feature usage is read without following anyone. `indezy_accounts` counts the accounts, and
`indezy_feature_workspaces{feature}` how many workspaces use each feature (opportunities, journal notes, attachments,
activity reports, seasons, pipeline and email templates, contact exchanges, the offer feed, saved searches) or how many
accounts turned a setting on (public profile, nightly archiving, two-factor authentication): counts read from the
database at most once an hour when Prometheus scrapes (`FeatureAdoptionMetrics`). The dashboard's **Feature Adoption**
shows them against the accounts, and **Most Used Routes** the twenty routes called most over 7 days.

The API's exception handler logs rejected requests (4xx) at `WARN`, naming only
the fields, parameters or database constraint involved (or, for another request
error such as an unsupported `Content-Type`, only the exception type and
status: `Rejected request: HttpMediaTypeNotSupportedException (415)`), and
unexpected server faults at `ERROR` with their stack trace; a client that left
before its response was written (a closed tab: `Broken pipe`) is no fault, and is
logged at `DEBUG` only. Rejected values are
not logged (see [Security › Logging](./security.md#logging)). Failed logins,
lockouts and duplicate registrations are logged at `WARN` without the email: to
spot a brute-force attempt, count the `Login rejected: invalid credentials` and
`Login blocked after too many failed attempts` lines over time.

The repository-owned **Indezy — Application Logs** Kibana dashboard lives in a
ConfigMap labeled `swirl-cloud.io/kibana-saved-objects`, which the platform's
application discovery imports within a minute of a sync; the application holds
no Kibana credential. It is
fixed to `indezy-server` and `indezy-web`, separates warnings/errors from the
complete recent stream, defaults to the last 24 hours, and refreshes every 30
seconds.

The database setup is an Argo CD hook and is deleted after success. During a failing sync, locate and inspect it with:

```bash
kubectl get jobs -n apps
kubectl logs job/indezy-db-setup -n apps
```

## Common Incidents

### Rate limit (`429`) or storage quota (`413`) triggered

- **HTTP `429 Too Many Requests`**: check `X-RateLimit-Limit`, `X-RateLimit-Remaining`, and `Retry-After` headers. Application logs emit `Rate limit exceeded on tier <TIER> for <METHOD> <REDACTED_PATH>` at `WARN` (redacted to at most two static segments via `ApiRateLimitFilter.redactPath`, never logging capability tokens, IDs, IPs, or PII). Adjust per-minute limits via `INDEZY_RATE_LIMIT_*` (`PUBLIC`, `PUBLIC_HEAVY`, `API`, `HEAVY`, `UPLOAD`, `AI`) or Traefik `indezy-rate-limit` / `indezy-public-rate-limit` / `indezy-inflight-limit` middlewares in `infra/k8s/ingress.yaml`.
- **HTTP `413 Storage Quota Exceeded`**: application logs emit `Storage quota exceeded: used=<bytes> incoming=<bytes> quota=<bytes>` at `WARN`. The user can inspect their breakdown in **Profile → Account** (`GET /api/users/storage`) and remove unused attachments, receipts, compliance files, or network files; operators can adjust the per-user ceiling via `INDEZY_STORAGE_QUOTA_BYTES` (default `524288000`, 500 MB).

### Keycloak SSO exchange fails

An unauthenticated browser request to `/api/auth/sso` (via `indezy-sso-api-ingress`) should be redirected to Keycloak's `swirl` realm, preserving its original URL for return after login (ordinary `/api` calls are authenticated by Indezy's own JWT and return `401` without one). After authentication, `GET /api/auth/sso` must receive an ingress-provided access token and return an Indezy session. Check the OAuth2 Proxy and the app-owned ForwardAuth Middleware first, then verify the public issuer, internal JWKS URI, and `oauth2-proxy` audience in `infra/k8s/server.yaml`. Never work around the failure by trusting identity headers without validating the signed token.

### Backend waits for PostgreSQL

```bash
kubectl logs -n apps <indezy-server-pod> -c wait-for-db
kubectl get service -n infra
kubectl get externalsecret indezy-server-secret -n apps -o yaml
```

Verify the shared PostgreSQL service, the setup hook, and that the projected application password matches the `indezy_user` role. Fix the Vault contract or hook in Git and refresh Argo CD; do not add a plaintext Secret.

### Backend is running but not ready

```bash
kubectl describe pod -n apps <indezy-server-pod>
kubectl port-forward -n apps service/indezy-server 18081:8081
curl http://127.0.0.1:18081/actuator/health
```

Check startup logs and database connectivity. The health endpoint will remain unavailable or report `DOWN` when a required dependency fails.

### Frontend loads but API calls fail

```bash
kubectl get ingress indezy-api-ingress indezy-stream-api-ingress indezy-sso-api-ingress indezy-public-api-ingress -n apps -o yaml
kubectl get endpoints indezy-server -n apps
kubectl logs deployment/indezy-server -n apps --tail=100
```

Confirm the `/api` route of `indezy-api-ingress` (and `/api/public` of `indezy-public-api-ingress`), ready backend endpoints, and the backend `/api` context path.

### Images published but deployment did not change

Check the `01-release` and `02-deploy` jobs, the `release: <version> [skip ci]` commit with its image tags in `infra/k8s/kustomization.yaml`, and Argo CD's revision and conditions. Release intentionally fails when `main` advanced during the pipeline instead of overwriting newer desired state (see [Deployment](./deployment.md#delivery-pipeline)).

### A feature misbehaves in production

An administrator turns it off in **Admin → Features** (see
[Admin Console And Feature Flags](./features.md#admin-console-and-feature-flags)): every replica stops serving it within
30 seconds, without a redeploy, and it is turned on again the same way once fixed. An abusive account is disabled in
**Admin → Accounts**: its next request is refused and its data is kept.

### Argo CD reverts a manual change

This is expected with self-healing. Make the desired change in Git and let Argo CD reconcile it.

## Alerts

The rules are in [`infra/alerts.yaml`](../infra/alerts.yaml). They may read only the `apps` namespace; onboarding
(`add-repos.sh` in `swirl-cloud`) checks them, labels each `application: indezy` and publishes them as the ConfigMap
`infra/application-alerts-indezy`, which Prometheus loads within a minute. A changed file takes effect at the next
onboarding run.

### IndezyOfferSiteFailing

Three consecutive failures reading one job board (`site` label); each failure
doubles the retry wait, up to a day. The **Job boards** page and
`kubectl -n apps logs deploy/indezy-server | grep "Collecting <SITE> failed"` show
the error. A 403 or 429 means the site refuses the crawler; a parse error means
the reader in `indezy-server/.../scraping/reader` needs updating (see the TODO's
reader canaries). **Read now** retries after the fix.

### IndezyOfferSiteFindsNothing

A job board answered for 24 hours without any offer, usually a redesign. Compare
it with the reader's sample in `indezy-server/src/test/resources/offers/` and
update the reader. A board that stopped publishing goes in the TODO's left-out
sites.

### IndezyGeocodingTimeouts

Over 20 `geo.api.gouv.fr` lookups failed in an hour; offers lack coordinates
until the next lookup (every 6 hours). Test with
`kubectl -n apps exec deploy/indezy-server -- wget -qO- 'https://geo.api.gouv.fr/communes?nom=Paris'`.
A short outage of this public service needs no action.

### IndezyApiErrors

Over 5 % of the API's requests (at least 20 in 10 minutes, the actuator's own
left out) answered with a 5xx for 10 minutes. The **Server Errors by Route**
panel of the **Indezy Overview** dashboard names the failing routes, and Kibana's
**Indezy — warnings and errors** search their log lines, each with the
`request_id` the response's `X-Request-Id` header carries. The cause is usually
the database (see [Backend waits for PostgreSQL](#backend-waits-for-postgresql) and the platform's `DatastoreDown`
runbook) or a release to roll back.

### IndezyApiSlow

The 95th percentile of the API's requests (excluding actuator, `/attachments`,
`/network/stream` SSE, AI LLM routes including `/ai/.*`, `ai-summary`/`ai-review`,
review polish, mission-log synthesis, and CV translation, ClamAV-scanned uploads,
public 50 MB/ZIP/CV downloads, PDF/DOCX/CSV/dossier/template-preview/FEC-export/expense-report/avatar routes, synchronous inbound/outbound email routes, synchronous external-HTTP lookups (`/offers/link`, ECB exchange rates, CPF trainings, link preview refreshes,
commute/map calculations, external benchmarks, SIRET verification, company reputation/directory/health checks, and webhook DNS validation), bulk workspace mutations/email-scheduling (`/bulk-delete`, `/projects/bulk`, `/projects/by-freelance/*/tags/rename`, `/sources/*/merge`, `/offers/states`, `POST /contacts/emails/(scheduled|reminders)`, `POST /prospection-sequences`, `DELETE /contacts/emails/scheduled`, and `/contacts/emails/scheduled/campaign/*`), `.ics` calendar/event/booking exports, contact GDPR export/erasure (`/contacts/*/(personal-data|erase)`), and large workspace/contact/bank-CSV/offer imports and exports) stayed over a second for 15 minutes. The **Slowest Routes** panel of the
**Indezy Overview** dashboard names them; the offer search under concurrent use
is the known one (its target is 300 ms, see the TODO). Check the pod's CPU
throttling and the database's load before scaling the Deployment.

### IndezyServerDown

No `indezy-server` pod in `apps` has answered Prometheus scrapes for 2 minutes.
Check `kubectl -n apps get pods -l app=indezy-server`, describe crashing pods,
and inspect `kubectl -n apps logs deploy/indezy-server --previous`. See
[Backend is running but not ready](#backend-is-running-but-not-ready) and
[Backend waits for PostgreSQL](#backend-waits-for-postgresql).

### IndezyApiSevereErrors

Over 15 % of API requests (at least 20 in 5 minutes, excluding actuator) returned
5xx for 5 minutes. Inspect `kubectl -n apps logs deploy/indezy-server` and the
**Server Errors by Route** dashboard panel immediately, verify PostgreSQL
reachability, and roll back the latest release if the spike started after a
rollout.

### IndezyHikariPendingConnections

More than 5 threads waited on the HikariCP database pool for 5 minutes. Look for
long-running queries in PostgreSQL (`pg_stat_activity`), external HTTP calls held
inside a transaction, or connection exhaustion during traffic spikes.

### IndezyJvmHeapHigh

JVM heap usage exceeded 85 % of max heap for 10 minutes. Inspect GC pause panels
and recent heap allocation spikes (large PDF/export jobs or scraping runs) and
consider increasing memory limits or capturing a heap summary before OOMKill.

### IndezyClamavUnavailable

Three or more document uploads were rejected with HTTP 503 because ClamAV did not
answer within the scan timeout. Check the platform ClamAV deployment and
`NetworkPolicy` (`allow-indezy-server-egress` to port `3310`); uploads stay safely
blocked until ClamAV recovers.

## Backup And Recovery

Indezy data is stored in the shared PostgreSQL service. Confirm the platform backup policy includes the `indezy` database and test restores before production use. Take an additional logical backup before risky schema or data work from a trusted environment that can reach PostgreSQL:

```bash
pg_dump -h postgres.swirl.internal -U indezy_user -d indezy > indezy-backup.sql
```

Keep the dump outside Git and handle it as sensitive data.

## Secret Rotation

Rotate the application database password by updating `apps/indezy/runtime` in Vault and allowing the database setup hook to update the role before the backend rollout. Rotating `jwt_secret` invalidates active sessions; configure a dedicated `INDEZY_ENCRYPTION_KEY` in the optional `indezy-encryption` Secret (separate from the ESO-owned `indezy-server-secret`) to decouple at-rest encryption from JWT signing key rotation. Rerunning onboarding (or the fallback `infra/scripts/configure-gitlab.sh`) replaces the registry pull token when the stored credential is missing or no longer valid. The Resend key is rotated as described in [Deployment](./deployment.md#saved-search-email-credentials).
