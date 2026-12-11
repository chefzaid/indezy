# TODO

Active backlog for Indezy. Shipped features are documented in [docs/features.md](docs/features.md); historical completed tasks and bug logs remain in Git history (last full archive at commit `6a42c809`).

---

## Bugs to fix

*(None open.)*

---

## Needs Input

Decisions and external owner actions that cannot advance without the owner. Step-by-step instructions for infrastructure actions live in [docs/owner-actions.md](docs/owner-actions.md). Answer under an item (or reply `done` once configured) and the next agent run applies it and removes the entry.

### Decisions needed

- [ ] **Activity report validation inside Indezy** *(task: Activity reports validation; asked by: Coding Agent)*
  - Email-link validation for external client/ESN contacts shipped on 2026-12-05. Who is the in-app administrator who validates activity reports inside Indezy?
  - Options:
    - (a) A member of the same workspace granted a "validates activity reports" permission, approving in-app instead of via link.
    - (b) An ESN with its own Indezy account reviewing its consultants' months via a cross-workspace link (ties into the Teams tier / ADR 0011).
    - (c) Not needed for now — email and validation link cover it.
  - Answer:
- [ ] **Legal status comparator** *(task: Finance › Legal status comparator; asked by: Coding Agent, 2026-12-10)*
  - Contribution tables per status are already in code (`FrenchFigures`, `IndependentContributions`, `PresidentContributions`), but comparing net take-home pay also requires the income tax scale, micro-entreprise abatements, corporate tax (15% then 25%), dividend flat tax (2026 social levy rate), and explicit assumptions. Which approach, and may the official 2026 figures come from `impots.gouv.fr` and `service-public.gouv.fr`?
  - Options:
    - (a) Build the full comparator with official 2026 figures from `impots.gouv.fr` / `service-public.gouv.fr`, 1 household share, no other income, and a member-configurable salary/dividend split for EURL and SASU (shown as an estimate).
    - (b) Contributions only (no income/corporate/dividend tax) — simpler, but misleading for companies.
    - (c) Not now.
  - Answer:

### Owner infrastructure actions (see `docs/owner-actions.md`)

- [ ] **Anthropic API key in Vault** — AI features are built (ADR 0015; free-tier cap $10/account/month, $100 global) and wait for `secret/apps/indezy/ai` (`anthropic_api_key`). Once stored, the agent adds the `indezy-ai` ExternalSecret (`docs/deployment.md#ai-key`). *(task: AI features in production)*
  - Answer:
- [ ] **Web push VAPID keys in Vault** — Web push (PWA) is built and waits for `secret/apps/indezy/push` (`vapid_public_key`, `vapid_private_key`). Once stored, the agent adds the `indezy-push` ExternalSecret (`docs/deployment.md#web-push-keys`). *(task: Web push notifications)*
  - Answer:
- [ ] **Reply detection DNS & Resend webhook** — Code is built and off until configured: add the `replies.swirlit.dev` receiving domain and MX record, configure the Resend `email.received` webhook, and store its signing secret in Vault (`docs/deployment.md#reply-detection`). *(task: Email reply detection & Inbox watcher)*
  - Answer:
- [ ] **GitLab pipeline schedules** — Create two schedules on `main` in GitLab (`CI/CD → Schedules`, `Europe/Paris`): nightly E2E (`30 2 * * *`, `PLAYWRIGHT_SCHEDULE=true`) and weekly reader canary (`0 6 * * 1`, `READER_CANARY=true`) (`docs/testing.md`). *(task: Scheduled E2E & reader canaries)*
  - Answer:
- [ ] **Verify `contact@swirlit.dev` mailbox** — Confirm that visitor and legal emails sent to `contact@swirlit.dev` route to a monitored mailbox. *(task: Public contact & legal pages)*
  - Answer:

---

## Finance

- [ ] **2027 French tax & social contribution figures** (scheduled for January 2027, once URSSAF and `service-public.gouv.fr` publish them): update the micro-entreprise rates, ceilings, VAT franchise thresholds, and PASS in `FrenchFigures`, the SSI rates in `IndependentContributions`, the SASU payroll lines in `PresidentContributions`, and check whether the official `KilometreScale` changes for 2027, citing official sources.
- [ ] **Legal status comparator**: from a daily rate and days worked per year, compare net take-home pay side by side across micro-entreprise, EI au réel, EURL (IS), SASU (salary/dividends), and portage using the official contribution tables (`FrenchFigures`, `IndependentContributions`, `PresidentContributions`) plus applicable taxes. *(waiting: see Needs Input › Legal status comparator)*

## Technical Improvements

- [ ] **Clear pre-existing SonarQube issues on older code**: 121 issues remain on untouched pre-2026-11-28 code (mostly rules added in SonarQube 26.x: super-linear regexes, dynamic SQL, field/constant naming) that surface whenever those files are edited. Clean them up opportunistically or in small batches.

---

## Parked / Deferred

Intentionally deferred decisions and features. Coding loops should skip everything below until the owner unparks a decision.

### Parked Decisions

- **External OAuth connectors (Google, Microsoft, Dropbox, LinkedIn)** — parked 2026-11-23 (calendar stays on `.ics`, backups on manual export, auth on local accounts + platform SSO).
- **Plans, pricing & payment provider** — parked 2026-11-20 (app stays free until plans and Stripe/Paddle/Lemon Squeezy are chosen).
- **Paid compliance providers (e-signature, PDP e-invoicing, bank aggregator)** — parked 2026-11-23 (CSV bank matching and Factur-X stay; **revisit French B2B e-invoicing well before 2027-09-01**).
- **Publisher legal details** — `[à compléter]` / `[à vérifier]` placeholders in `indezy-web/src/assets/legal/{fr,en}/`; **revisit around 2027-03**.
- **Browser extension store publishing** — built in `indezy-web/extension` and loadable unpacked; **revisit Chrome Web Store / Firefox Add-ons at launch**.
- **Accounting tool API connectors (Pennylane, Tiime, Indy…)** — very late feature; FEC export covers accounting tools for now.
- **Versioned DB migrations (Flyway) & WAL PITR backups** — parked 2026-11-20 (keep Hibernate `update` and current PostgreSQL backups for now).
- **Server-side speech-to-text & local LLM** — no audio transcription or local LLM provider chosen yet (browser dictation already ships).
- **Low-volume job board (`welovedevs.com`)** — skipped for now (~5 freelance offers).

### Parked Features

#### Connectors & Sync
- [ ] Two-way sync with Google Calendar / Outlook Calendar *(waiting: see Parked / Deferred › External OAuth connectors)*
- [ ] Gmail / Outlook inbox sync: auto-link emails to projects/contacts, feed **Inbox watcher** and **Stages to update** without manual forwarding, and send **One-click prospection** from the freelancer's own mailbox *(waiting: see Parked / Deferred › External OAuth connectors)*
- [ ] Scheduled automatic backup to Google Drive / OneDrive / Dropbox with change detection and manual Sync Now *(waiting: see Parked / Deferred › External OAuth connectors)*
- [ ] **Connect with LinkedIn** profile import via LinkedIn's Member Data Portability API *(waiting: see Parked / Deferred › External OAuth connectors)*
- [ ] Social login (Google, Microsoft, GitHub, LinkedIn) via Keycloak identity providers in the `swirl` realm *(waiting: see Parked / Deferred › External OAuth connectors)*

#### AI & Voice
- [ ] Server-side voice memo audio recording/transcription on project notes and voice mock interview mode in **Interview coach** *(waiting: see Parked / Deferred › Server-side speech-to-text & local LLM)*
- [ ] Local LLM provider option (e.g., Ollama) for privacy-first AI inference *(waiting: see Parked / Deferred › Server-side speech-to-text & local LLM)*

#### Invoicing & Compliance
- [ ] Electronic signature of contracts, amendments, and CRAs via an EU qualified trust provider *(waiting: see Parked / Deferred › Paid compliance providers)*
- [ ] French B2B e-invoicing via a registered partner platform (PDP): send/receive electronic invoices, lifecycle statuses, and e-reporting (mandatory issuing for SMEs/micro-enterprises from 2027-09-01) *(waiting: see Parked / Deferred › Paid compliance providers)*
- [ ] Automated bank-account payment reconciliation via a regulated AISP (CSV statement matching, late-payment interest, €40 indemnity, and payment reminders already ship) *(waiting: see Parked / Deferred › Paid compliance providers)*
- [ ] Direct accounting API connectors (Pennylane, Tiime, Indy…) pushing entries and invoice PDFs beyond FEC export *(waiting: see Parked / Deferred › Accounting tool API connectors)*

#### Commercial, Legal & Teams Tier
- [ ] Complete publisher registration details and retention/cookie notes (`[à compléter]` / `[à vérifier]`) in `indezy-web/src/assets/legal/{fr,en}/` *(waiting: see Parked / Deferred › Publisher legal details)*
- [ ] Subscription/freemium plans, billing management in profile, server-side entitlements (Free / Pro / Teams), and presentation page pricing section *(waiting: see Parked / Deferred › Plans, pricing & payment provider)*
- [ ] EU hosting statement, sub-processor list, DPA for Teams customers, per-plan support response targets, and status page for paid users *(waiting: see Parked / Deferred › Plans, pricing & payment provider)*
- [ ] **Teams tier — Organizations & roles** (ADR 0011 accepted 2026-11-20): organization accounts (owner, manager, consultant) with private-by-default data boundaries *(waiting: see Parked / Deferred › Plans, pricing & payment provider)*
- [ ] **Teams tier — Consultant availability board & shared opportunity pool**: dispatch opportunities and prevent duplicate submissions to the same client *(waiting: see Parked / Deferred › Plans, pricing & payment provider)*
- [ ] **Teams tier — Organization dashboards**: occupancy, bench, margins, renewals due, CRA and invoice status across consultants *(waiting: see Parked / Deferred › Plans, pricing & payment provider)*
- [ ] **Teams tier — Organization SSO & provisioning**: identity-provider brokering with member provisioning/removal *(waiting: see Parked / Deferred › Plans, pricing & payment provider)*
- [ ] **Teams tier — White-label option**: custom logo, colors, and domain for portage companies *(waiting: see Parked / Deferred › Plans, pricing & payment provider)*

#### Infrastructure
- [ ] Versioned database migrations (Flyway baseline from production schema + `ddl-auto: validate`) and automated PostgreSQL WAL point-in-time recovery in `swirl-cloud` *(waiting: see Parked / Deferred › Versioned DB migrations & WAL PITR backups)*
