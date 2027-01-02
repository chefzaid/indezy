# Deployment Guide

Indezy deploys to the application-neutral K3s platform managed by [`swirl-cloud`](https://github.com/chefzaid/swirl-cloud). The platform provides the GitLab runner, Argo CD, Vault, External Secrets, registry, ingress, PostgreSQL and observability services. This repository owns all Indezy-specific project, secret, delivery and runtime configuration.

## Infrastructure Layout

| Path | Responsibility |
|---|---|
| `.gitlab-ci.yml` | delivery pipeline |
| `infra/onboarding.json` | onboarding contract read by the platform's `add-repos.sh` |
| `infra/argocd/application.yaml` | the single Argo CD `Application` |
| `infra/k8s/` | desired state; `kustomization.yaml` is the entry point and holds the image tags |
| `infra/overlays/ha/` | optional multi-node profile |
| `infra/ansible/` | optional manual reconciliation of the pushed GitOps state (`site.yaml`, `inventory.ini`) |
| `infra/compose/compose.yaml` | local PostgreSQL, pgAdmin (`admin` profile) and the dev container |
| `infra/database/init/` | local PostgreSQL initialization |
| `infra/scripts/` | CI, release and GitLab configuration scripts, and the local helpers behind `maskfile.md` |

Production images are built from `indezy-server/Dockerfile.runtime` and `indezy-web/Dockerfile.runtime`. Names use lowercase kebab-case and YAML files end in `.yaml`; Kubernetes files use the component name, and hook jobs end in `-job.yaml`.

## Runtime And Ownership

The public endpoint is `https://indezy.swirlit.dev`. Application resources run in `apps`; Argo CD and shared services run in `infra`; CI pods run in `gitlab-runners`.

`infra/k8s/ingress.yaml` declares five Ingresses on that host:

| Ingress | Path | Backend | Middlewares |
|---|---|---|---|
| `indezy-ingress` | `/` | `indezy-web` | `indezy-inflight-limit`, `indezy-rate-limit` |
| `indezy-api-ingress` | `/api` | `indezy-server` | `indezy-inflight-limit`, `indezy-rate-limit`, `indezy-upload-limit` |
| `indezy-stream-api-ingress` | `/api/network/stream` | `indezy-server` | `indezy-inflight-limit`, `indezy-rate-limit` (skips `indezy-upload-limit` to avoid SSE buffering) |
| `indezy-sso-api-ingress` | `/api/auth/sso` | `indezy-server` | `indezy-inflight-limit`, `indezy-rate-limit`, `indezy-sso` ForwardAuth |
| `indezy-public-api-ingress` | `/api/public` | `indezy-server` | `indezy-inflight-limit`, `indezy-public-rate-limit`, `indezy-upload-limit` |

The API authenticates each request with Indezy's own token, so members with a password sign in on Indezy's login screen
(open registration, the email confirmed first: `INDEZY_AUTH_EMAIL_VERIFICATION=true` in `indezy-server-config`). The
`indezy-sso` Middleware, which sends requests to the shared Keycloak OAuth2 Proxy, preserves login return URLs and backend
`401`s and forwards the signed access token, guards **Continue with SSO**'s exchange (`/api/auth/sso`). Actuator health
probes and Prometheus metrics listen on the internal management port `8081` (never routed through Traefik), and
Swagger/OpenAPI docs are disabled in the `kubernetes` profile (`INDEZY_API_DOCS_ENABLED=false`, `INDEZY_SWAGGER_UI_ENABLED=false`). `/api/public` skips it: shared links are opened by people without an account, and each request is authorized by its own token (see [Security](./security.md#activity-report-validation-links)). Traefik prefers the longer path. The same file owns the 52 MiB request-body limit and the `indezy-backend` ServersTransport (120 seconds for response headers). TLS uses the cluster's `swirlit-dev-tls` Secret; connection timeouts and HTTP-to-HTTPS redirects are platform settings. `indezy-ingress` publishes Indezy in the Homepage `Applications - PROD` group.

The Keycloak issuer, internal JWKS URI and required audience live in `infra/k8s/server.yaml`; identity-provider secrets stay platform-owned.

The backend connects to `postgres.swirl.internal:5432/indezy` as `indezy_user`. The `indezy-db-setup` Argo CD sync hook creates or updates that role and database, sets the role's planner settings and enables `pg_trgm` before the Deployments roll out. The hook and the server's `wait-for-db` init container use the public PostgreSQL 18.7 Alpine image pinned by digest in `kustomization.yaml`, without registry credentials.

Network policy admits Traefik and CI job pods on port `8080`, and Prometheus plus CI job pods (for the `02-deploy` health smoke check) on internal management port `8081`. `allow-indezy-jobs-egress` restricts the `indezy-db-setup` and `indezy-schema-migration` hook jobs to DNS and PostgreSQL only. The backend reads the job boards, `geo.api.gouv.fr` and Resend over HTTP(S), so its egress policy admits DNS (`kube-system/kube-dns`), PostgreSQL (`app: postgres`, or `cnpg.io/cluster: postgres-ha` under the platform's HA profile), Keycloak (`app: keycloak`), and ClamAV (`app: clamav`, TCP `3310`) in `infra`, plus public addresses on TCP `80`/`443`; private, link-local and carrier-grade NAT ranges are refused, and `indezy-web` denies all egress, so a new in-cluster dependency needs its own rule.

Background work runs inside the server and is turned off by environment variable, without a new image:

| Work | Schedule | Off switch |
|---|---|---|
| offer collection, one site at a time, each site claimed in the database | every 5 minutes | `INDEZY_OFFERS_COLLECTION_ENABLED=false` |
| geocoding of offers (otherwise placed by postal code or department) | with the collection | `INDEZY_OFFERS_GEOCODING_ENABLED=false` |
| archiving idle opportunities of accounts that turned it on | 03:30 Paris time | `INDEZY_PROJECTS_ARCHIVING_ENABLED=false` |
| anonymizing dormant contacts of accounts with a retention period | 03:45 Paris time | `INDEZY_CONTACTS_RETENTION_ENABLED=false` |
| all scheduled work at once, the above plus webhook deliveries, digests, saved search emails and session clean-up | | `INDEZY_SCHEDULING_ENABLED=false` |

Additional runtime tuning variables (`application.yml`): `INDEZY_SCHEDULING_POOL_SIZE` (default `8`, shared scheduler pool size) and the 7 API rate-limit controls (`INDEZY_RATE_LIMIT_ENABLED`, `INDEZY_RATE_LIMIT_PUBLIC_PER_MINUTE`, `INDEZY_RATE_LIMIT_PUBLIC_HEAVY_PER_MINUTE`, `INDEZY_RATE_LIMIT_API_PER_MINUTE`, `INDEZY_RATE_LIMIT_HEAVY_PER_MINUTE`, `INDEZY_RATE_LIMIT_UPLOAD_PER_MINUTE`, `INDEZY_RATE_LIMIT_AI_PER_MINUTE`).

## Secrets

External Secrets projects these Vault KV paths into `apps` (`infra/k8s/external-secrets.yaml`):

| Vault KV path | Kubernetes Secret | Keys | Purpose |
|---|---|---|---|
| `apps/indezy/runtime` | `indezy-server-secret` | `DB_PASSWORD`, `JWT_SECRET` (from `database_password`, `jwt_secret`) | database password and JWT signing secret |
| `apps/indezy/encryption` (optional) | `indezy-encryption` (optional Secret, not projected by default) | `INDEZY_ENCRYPTION_KEY` | optional dedicated at-rest encryption key (decouples encrypted fields from `JWT_SECRET` rotation; falls back to `JWT_SECRET` when absent) |
| `apps/indezy/registry` | `indezy-registry-auth` | `registry`, `username`, `password` (rendered as a docker config) | read-only registry pull credential |
| `infra/smtp` | `indezy-mail` | `RESEND_API_KEY` (from `password`) | the platform mail relay's Resend key, restricted to swirlit.dev, for Indezy's emails |
| `apps/indezy/postgres-admin` | `indezy-db-admin-credentials` | `POSTGRES_ADMIN_USER`, `POSTGRES_ADMIN_PASSWORD` (`username`, `password`) | Indezy's PostgreSQL provisioning login (`indezy_provisioner`), used only by the database setup hook: it may create Indezy's database and roles and manage `indezy_user`, nothing of other applications. The platform creates it when onboarding reads `postgres` in `infra/onboarding.json`. Elsewhere, any account that may create a database and a role fits. |

Onboarding generates missing `apps/indezy/runtime` fields (24 random bytes for the database password and 48 for the JWT secret, hex encoded) and keeps existing values. Never commit plaintext or base64-encoded secret values. `GOOGLE_MAPS_API_KEY` (commute times) is not projected; add it to the contract before enabling the feature in production.

## Malware scanning

The server scans uploaded documents, compliance papers, kept CVs (`/api/users/cv`), billing logos (`/api/users/billing/logo`),
billing fonts (`/api/users/billing/font`), letterheads (`/api/users/billing/letterhead`), templates (`/api/users/billing/templates`),
quote terms PDFs (`/api/users/billing/quote-terms-file`), receipt and project-attachment images, profile/LinkedIn CV imports
(`/api/users/profile-import/{cv,linkedin}`), AI profile/posting PDFs (`/api/ai/profile-import`, `/api/ai/posting/pdf`),
contract-analysis uploads (`/api/projects/*/contract-analysis`), public Factur-X checker PDFs (`/api/public/tools/facturx-check`),
profile avatars (`/api/users/avatar`), and workspace JSON imports (`/api/users/import{,/preview}`) with the platform's
ClamAV, which swirl-cloud runs in `infra` (`k8s/platform/clamav.yaml` there). The `kubernetes` profile calls
`clamav.infra.svc.cluster.local:3310` (`INDEZY_CLAMAV_HOST`, `INDEZY_CLAMAV_PORT` to change it), and the server's
NetworkPolicy allows it. ClamAV runs two replicas, restarted one at a time and loading new signatures without pausing;
only when neither answers within 90 seconds (`indezy.clamav.timeout`) do scanned uploads answer `503`, and members are
asked to try again (network and support images are re-encoded instead of scanned). ClamAV takes files up to 52 MiB,
above the server's 50 MB limit. Locally, leave `INDEZY_CLAMAV_HOST` empty and uploads are not scanned.

## Administrators

The admin console (`/admin`) opens to the accounts whose emails `INDEZY_ADMIN_EMAILS` lists, comma-separated; the
server reads it from the `indezy-server-config` ConfigMap (`infra/k8s/server.yaml`) at startup; it names
`zaid@swirlit.dev`. To change it, set it in Git, let Argo CD sync and restart the server Deployment. The account must
exist (register or sign in through Keycloak once with that email).

## Saved search email credentials

Saved search emails go through Resend, from `Indezy <noreply@swirlit.dev>` (`INDEZY_MAIL_FROM`), with links to
`https://indezy.swirlit.dev` (`INDEZY_PUBLIC_URL`). The key is the platform mail relay's (swirl-cloud, Vault KV v2
`secret/infra/smtp`, field `password`): a Resend key restricted to `swirlit.dev`, which Indezy sends from, read by the
`indezy-mail` ExternalSecret (the `apps` namespace may read `infra/*`) and by the server through an optional
`secretKeyRef`. Rotating the relay's key rotates Indezy's too; after a rotation, wait for the ExternalSecret to be Ready
and restart the server Deployment, which reads it at startup. Without a key the server sends nothing and the saved
search dialog says emails are not set up.

Resend accepting an email means accepted for delivery, not delivered; its logs show bounces. Each email carries an
idempotency key (`saved-search/<id>/<cutoff>`), so a retry within Resend's 24 hours sends it once.

## Reply detection

Answers to the emails members send from Indezy come back through a reply subdomain once these are set
(`indezy-server-config` ConfigMap or the deployment's environment, and a secret):

1. In Resend, on the domain `replies.swirlit.dev` (add and verify it as for `swirlit.dev`), turn **Receiving** on and add
   the MX record it shows to the DNS zone.
2. In Resend → Webhooks, add a webhook for the `email.received` event to `https://indezy.swirlit.dev/api/public/emails/inbound`
   and copy its signing secret (`whsec_…`).
3. If the relay's key is restricted to sending, create a second Resend key allowed to read received emails.
4. Store in Vault (KV v2) at `secret/apps/indezy/inbound`: `signing_secret`, and `api_key` for the key of step 3 (empty to
   use the sending key); add an `indezy-inbound` ExternalSecret mapping them to `INDEZY_MAIL_INBOUND_SECRET` and
   `INDEZY_MAIL_INBOUND_API_KEY` (as the `indezy-ai` one below, created only once the Vault entry exists), wire those
   two secret keys plus `INDEZY_MAIL_REPLY_DOMAIN=replies.swirlit.dev` in `infra/k8s/server.yaml` (not declared in
   `env:` yet), and restart the server.

Until the domain and the secret are both set, answers go straight to the member, as before. The same domain and webhook
receive what members forward to their inbox watcher address (`inbox+<token>@replies.swirlit.dev`); nothing else to set.

## AI key

The owner's steps are in [Owner Actions](./owner-actions.md#1-turn-on-the-ai-features-anthropic-key).

The AI features ([ADR 0015](./adr/0015-ai-provider.md)) use Indezy's Anthropic key from the optional `indezy-ai`
secret (`INDEZY_AI_ANTHROPIC_API_KEY`). Without it they say AI is not available, and members can still set their own key.
Limits are set in the `indezy-server-config` ConfigMap or the deployment's environment: `INDEZY_AI_ACCOUNT_MONTHLY_CAP_USD`
(10 by default, per account and month: the free tier) and `INDEZY_AI_MONTHLY_CAP_USD` (100 by default, all accounts). Each
task has its model: Haiku 5.5 reads postings and triages offers, Sonnet 5.5 writes messages, tailors dossiers and suggests rates, Opus 5.5
weighs opportunities, holds conversations and prepares negotiations and interviews; `INDEZY_AI_MODEL` puts every task on one model, and `INDEZY_AI_MODELS_<TASK>`
(`POSTING`, `TRIAGE`, `RECEIPT`, `MESSAGE`, `DOSSIER`, `RATE`, `SEARCH`, `FIT`, `CHAT`, `NEGOTIATION`, `INTERVIEW`, `FISCAL_SIMULATION`, `CONTRACT_ANALYSIS`, `VOICE_CAPTURE`, `MISSION_LOG_SYNTHESIS`, `COMPANY_REPUTATION_SUMMARY`, `REVIEW_POLISH`) changes one task's. To set it up once:

1. In the Anthropic Console, create an API key for Indezy (a workspace of its own lets you set a spend limit there too).
2. Store it in Vault (KV v2) at `secret/apps/indezy/ai`, field `anthropic_api_key`.
3. Add this ExternalSecret to `infra/k8s/external-secrets.yaml` and restart the server:

   ```yaml
   apiVersion: external-secrets.io/v1
   kind: ExternalSecret
   metadata:
     name: indezy-ai
     annotations:
       argocd.argoproj.io/sync-wave: "-2"
   spec:
     refreshInterval: 1h
     secretStoreRef:
       name: vault-backend
       kind: ClusterSecretStore
     target:
       name: indezy-ai
       creationPolicy: Owner
     data:
       - secretKey: INDEZY_AI_ANTHROPIC_API_KEY
         remoteRef: { key: apps/indezy/ai, property: anthropic_api_key }
   ```

The server reaches `api.anthropic.com` over its existing HTTPS egress.

## Web push keys

The owner's steps are in [Owner Actions](./owner-actions.md#2-turn-on-web-push-vapid-keys).

Web push (Profile → Notifications → **Notifications on this device**) signs each push with a VAPID key pair. Until the
server has one, nothing is pushed and the switch says push is not available yet. The deployment reads the pair from the
optional `indezy-push` secret (`INDEZY_PUSH_VAPID_PUBLIC_KEY`, `INDEZY_PUSH_VAPID_PRIVATE_KEY`, base64url: the public key
as its 65-byte point, the private key as its 32-byte scalar). To set it up once:

1. Generate a P-256 key pair and print both keys:

   ```bash
   openssl ecparam -name prime256v1 -genkey -noout -out vapid.pem
   openssl ec -in vapid.pem -pubout -outform DER 2>/dev/null | tail -c 65 | base64 | tr '/+' '_-' | tr -d '=\n'; echo
   openssl ec -in vapid.pem -outform DER 2>/dev/null | tail -c +8 | head -c 32 | base64 | tr '/+' '_-' | tr -d '=\n'; echo
   shred -u vapid.pem
   ```

2. Store them in Vault (KV v2) at `secret/apps/indezy/push`, fields `vapid_public_key` and `vapid_private_key`.
3. Add this ExternalSecret to `infra/k8s/external-secrets.yaml` and restart the server:

   ```yaml
   apiVersion: external-secrets.io/v1
   kind: ExternalSecret
   metadata:
     name: indezy-push
     annotations:
       argocd.argoproj.io/sync-wave: "-2"
   spec:
     refreshInterval: 1h
     secretStoreRef:
       name: vault-backend
       kind: ClusterSecretStore
     target:
       name: indezy-push
       creationPolicy: Owner
     data:
       - secretKey: INDEZY_PUSH_VAPID_PUBLIC_KEY
         remoteRef: { key: apps/indezy/push, property: vapid_public_key }
       - secretKey: INDEZY_PUSH_VAPID_PRIVATE_KEY
         remoteRef: { key: apps/indezy/push, property: vapid_private_key }
   ```

Changing the pair later unsubscribes every browser: each member turns push on again. The server reaches only the push
services of Chrome (`fcm.googleapis.com`), Firefox (`updates.push.services.mozilla.com`), Safari (`*.push.apple.com`)
and Edge (`*.notify.windows.com`), over the server's existing HTTPS egress.

## Delivery Pipeline

`.gitlab-ci.yml` runs a branch pipeline, or a merge request pipeline when the branch has an open merge request. Jobs run on the platform's instance runner (tag `swirl-cloud`) as unprivileged Kubernetes pods.

| Job | Stage | Needs | Runs | What it does |
|---|---|---|---|---|
| `01-build` | build | | every pipeline except reader canary and Sonar scan-only | required: validates the manifests and onboarding contract, packages the JAR (with SpotBugs and Checkstyle) and the production web archive |
| `02-test: [server]` | build | | every pipeline except reader canary | required: the server tests with Checkstyle, JaCoCo and SpotBugs (`mvn verify`), in forked JVMs; each test class's output goes to its surefire report |
| `02-test: [web]` | build | | every pipeline except reader canary | required: lint, the Karma unit tests and the Node tests of the extension and build scripts |
| `02-coverage` | build | both `02-test` jobs | every pipeline except reader canary and Sonar scan-only | allowed to fail: the combined line coverage policy, as a JUnit result |
| `03-package` | build | `01-build` | every pipeline except reader canary, Sonar scan-only and scheduled E2E | required: builds both runtime images with Kaniko, without pushing |
| `01-e2e` | verify | | automatic on scheduled E2E (`PLAYWRIGHT_SCHEDULE=true`), manual otherwise | required on scheduled E2E, allowed to fail on manual runs: the Playwright suite, on the Angular development server |
| `02-quality` | verify | both `02-test` jobs | automatic on the default branch and in full mode, manual otherwise | allowed to fail: Sonar analysis from the test artifacts |
| `03-security` | verify | `03-package` | automatic on merge requests, default branch and in full mode, manual otherwise | required on merge requests, default branch and in `PIPELINE_MODE=full`: Trivy scan of dependencies, IaC, secrets, and built runtime container images, failing on critical findings or detected secrets |
| `04-reader-canary` | verify | | scheduled or web-triggered with `READER_CANARY=true` | required in canary pipelines (absent from normal pipelines): runs live job-board reader canaries against real sites |
| `01-release` | release | `01-build`, `02-test`, `03-package`, `03-security` | default branch, manual with confirmation | publishes the release (below) |
| `02-deploy` | release | `01-release` | default branch, after `01-release` | deploys it (below) |
| `set-major-version` | version | | default branch, manual | prepares `<NEW_MAJOR_VERSION>.0.0` and synchronizes the Maven and npm manifests |

Each job starts once the jobs in its Needs column are done (a blank Needs column: when the pipeline starts), so the
two test suites run beside the build while `01-release` waits for `01-build`, both `02-test` suites, `03-package`, and
`03-security` to pass. A push to the default branch first waits 10 minutes (`.settle-default-branch-push` holds
`01-build` and both `02-test` jobs, and the rest waits on them): a newer push cancels the pipeline before it has used
the node, so a burst of commits is built and tested once, at its last commit. Before this, an agent pushing every few
minutes started a full pipeline per commit (483 in the week to 2026-12-02, 472 cancelled part-way), about a CPU-hour
each. Branches, merge requests, **Run pipeline**, API and scheduled pipelines start at once. The test jobs run with 8 CPUs and 12 GiB (`KUBERNETES_CPU_LIMIT`, `KUBERNETES_MEMORY_LIMIT`), the other jobs with
the runner's default 4 CPUs and 8 GiB. `infra/scripts/ci-verify.sh` reads the job's CPU quota from its cgroup, as `nproc`
and Node count the node's 16 threads: the server tests fork one JVM per two CPUs (four at most, their heaps sharing
60 percent of the memory), Angular's build workers take one CPU less than the job and esbuild's `GOMAXPROCS` uses the full CPU quota. A
step past its time limit (40 minutes for the server tests, 30 for Karma, 15 for `npm ci` and lint, 10 for the Node
tests) fails with the threads of the JVMs still running.

`PIPELINE_MODE=full` runs quality and security automatically, and a pipeline started from the GitLab UI in full mode on the default branch also releases and deploys without the manual step; E2E stays manual. The schedules set `PLAYWRIGHT_SCHEDULE=true` (build, tests and the [nightly E2E suite](./testing.md#scheduled-e2e-runs), skipping packaging and everything after) or `READER_CANARY=true` (the [reader canaries](./testing.md#reader-canaries) only).

`01-release` requires `01-build`, both `02-test` suites, `03-package`, and `03-security` to succeed, and:

1. builds and pushes `registry.swirlit.dev/swirl/indezy/indezy-server:<version>` and `indezy-web:<version>` with Kaniko, reusing registry-backed layer caches for 30 days;
2. uploads the JAR, the web archive and `SHA256SUMS` to the Generic Package Registry;
3. refuses to continue when the default branch moved past the pipeline's commit;
4. commits `release: <version> [skip ci]` with the version and the image tags in `infra/k8s/kustomization.yaml`, and tags it `v<version>`;
5. commits `chore: prepare <next minor version> [skip ci]`, pushes both commits and the tag, and creates a GitLab Release linking the packages.

`02-deploy` applies `infra/argocd/application.yaml`, requests a hard refresh, waits up to 15 minutes for the pushed revision to be `Synced` and `Healthy`, then checks the backend health endpoint and the frontend's health and index page inside the cluster.

`VERSION` holds the base version; each first-parent commit after the one that last changed it adds one to the patch, so releasing `1.17.3` prepares `1.18.0`. Release, deploy and `set-major-version` share the `indezy-production` resource group. Argo CD, not CI, creates the namespace, reconciles, prunes and self-heals.

GitLab keeps test, coverage, browser, quality, security and release artifacts for seven days (`03-package` image tarballs for one day, `04-reader-canary` reports for 30 days); Maven, npm, Sonar and Trivy caches and a cached Kaniko executor avoid repeated downloads. `01-build` writes the Maven (`indezy-server-dependencies-v1`) and npm (`indezy-web-dependencies-v1`) caches, which `02-test: [server]` and `02-test: [web]` only read, each its own. The SonarQube project keeps the long-lived quality history.

Kaniko, in `03-package` and `01-release` (`infra/scripts/ci-container-build.sh`), pulls the Docker Hub base images through the `swirl` group's GitLab Dependency Proxy (`--registry-mirror "$CI_DEPENDENCY_PROXY_GROUP_IMAGE_PREFIX"`, with the job's proxy credentials), as Docker Hub limits anonymous pulls, and falls back to Docker Hub when the proxy cannot serve an image.

### Automatic Sonar analysis

`.sonar-auto.json` declares the contract the platform uses to request a scan when analysis is missing or older than 24 hours: a default-branch pipeline with `SONAR_SCAN_ONLY=true`, which runs only the two `02-test` jobs and `02-quality`. The platform provisions the Sonar project and the masked `SONAR_TOKEN`. A submission failure fails the quality job visibly, without affecting delivery.

## Add or reconfigure this repository

Run `./add-repos.sh` from the platform checkout and select this repository.
The platform reads [infra/onboarding.json](../infra/onboarding.json), prompts
for the public subdomain (`@` selects the zone apex), and provisions the declared
service requests without executing repository administrator scripts.

The contract declares the files to render, registry access, Vault fields, DNS
hostname, readiness checks and the alert rules ([`infra/alerts.yaml`](../infra/alerts.yaml),
see [Alerts](./operations.md#alerts)). Onboarding commits the rendered files with its
saved choices in `infra/onboarding-values.json`, which the first run creates.
Rerunning it changes the host, ingress, backend CORS, identity endpoints, image
paths and delivery settings together; resource names, database and role names
and Vault paths stay the same. It also configures two-way GitHub/GitLab
synchronization through `.github/workflows/sync-gitlab.yml`, which runs on every
GitHub push and, through a repository-dispatch webhook, on every GitLab push; it
fast-forwards the side behind, merges divergent branches without force pushing,
refuses conflicting tag rewrites; its monthly schedule rotates the managed
GitLab token before it expires.

Public DNS is declared in `infra/onboarding.json` (`dns.hosts`) and reconciled
by the platform; see its [application DNS ownership](https://github.com/chefzaid/swirl-cloud/blob/main/docs/dns.md#application-dns-ownership).

After provisioning, the platform starts an API pipeline for the exact pushed
configuration. `APP_ONBOARDING=true` lets that pipeline release automatically;
`ONBOARDING_EXPECTED_SHA` must match before building or publishing, and
deployment requires the release to descend from that commit and remain the
default branch tip. The publication records `Onboarding-Pipeline` and
`Onboarding-Source` commit trailers so a repeat run can find the existing
release. A failed deployment can retry that pipeline's deploy job; if
publication fails after its Git push, repair the failed publication step before
retrying, since the guard refuses to publish another release from the old
checkout.

`01-build` runs the offline onboarding checks (Python, PyYAML, Git and kubectl):

```sh
python3 infra/scripts/test-onboarding.py
```

## Standalone GitLab bootstrap

`infra/scripts/configure-gitlab.sh` is a fallback for setting the project up without the platform's onboarding. It needs:

- the instance runner online with tag `swirl-cloud`, and healthy GitLab, Argo CD, Vault, External Secrets and registry
- `kubectl`, `curl`, `git`, `jq`, `openssl`, `python3`, `libsodium` and `sudo` on the control-plane host
- `GITLAB_ADMIN_TOKEN` able to manage `swirl/indezy`, and `GITHUB_ADMIN_TOKEN` able to manage Actions secrets and dispatch workflows for `chefzaid/indezy`

```bash
GITLAB_ADMIN_TOKEN=<gitlab-token> \
GITHUB_ADMIN_TOKEN=<github-token> \
  ./infra/scripts/configure-gitlab.sh
```

It creates or updates the GitLab project and its settings (runner, job-token pushes, `main` protection, labels, badges, the Sonar binding and `SONAR_TOKEN`), the GitHub/GitLab synchronization, the registry deploy token and the `apps/indezy/registry` and `apps/indezy/runtime` Vault values, then applies the Argo CD `Application`. It does not reconcile DNS; the mail key is the platform relay's (`infra/smtp`), already in Vault.

## Validation And Manual Reconciliation

Before pushing infrastructure changes:

```bash
kubectl kustomize infra/k8s >/dev/null
kubectl kustomize infra/overlays/ha >/dev/null
kubectl apply --dry-run=client --validate=false \
  -f infra/argocd/application.yaml >/dev/null
```

The Ansible entry point applies the same `Application`, requests a hard refresh, waits for a new `Synced`/`Healthy` reconciliation and checks both rollouts. It deploys the pushed `main` revision, never local manifests:

```bash
ansible-playbook -i infra/ansible/inventory.ini infra/ansible/site.yaml
```

## Rollback

Revert or change the image-tag commit on `main` and let Argo CD sync it. Do not patch live Deployments: self-healing restores Git's desired state. Post-rollout checks are in [Operations](./operations.md#first-checks-after-a-rollout).

## Multi-node HA profile

`infra/overlays/ha` runs two API and two web replicas across at least two eligible
hostnames, with a disruption budget for each Deployment and rolling updates
that keep an available replica. Keep `infra/k8s` for the current single-host
installation. PostgreSQL, Keycloak and ingress must also survive a host failure;
this overlay does not replicate the shared database.

To opt in, persist `spec.source.path: infra/overlays/ha` in
`infra/argocd/application.yaml`, then reconcile that Application; release and
bootstrap helpers reapply this file, so a live-only override does not last.
Image updates stay in `infra/k8s/kustomization.yaml`; the overlay inherits them
and copies the API image to its schema Job.

The profile serializes schema updates before the API revision starts. After the
database setup hook, `indezy-schema-migration` takes a PostgreSQL advisory lock
before Spring initializes Hibernate and applies schema changes on that same
connection; a startup or DDL failure fails the hook, and closing the connection
releases the lock. The migration-only process binds HTTP to loopback, has no
Service and exits. API replicas use `ddl-auto=validate` and wait in the next
Argo sync wave.

This reuses Hibernate's schema update, not a versioned migration system. Back up
the database and test schema changes against a copy first; they must stay
compatible with the old API revision during rollout, and breaking or destructive
changes need an explicit migration plan.

The API uses shared JWT credentials and needs no sticky sessions. Per-account login failure counters live in PostgreSQL (`login_failures`), while IP-level and per-user sliding-window rate limits (`ApiRateLimitFilter` configured via `INDEZY_RATE_LIMIT_*`, `FailedLoginLimiter`, `AccountRequestLimiter`) remain in memory per replica (backed by Traefik edge `indezy-rate-limit`, `indezy-public-rate-limit`, and `indezy-inflight-limit` middlewares in `infra/k8s/ingress.yaml`). Per-user storage quotas (`UserStorageQuotaService`, configured via `INDEZY_STORAGE_QUOTA_BYTES`, default 500 MB) are enforced across all API replicas using shared PostgreSQL counts. Readiness includes database connectivity; liveness checks only
application state, so a database failover does not restart every API. Validate
authentication across replicas, concurrent writes and optimistic locking, a
database outage and a node drain before accepting the profile.
