# Owner Actions

What only the owner can do for Indezy: secrets to store, facts to give, and accounts or settings outside this
repository. Each entry says what it unblocks, the exact steps, and how to check it worked. The coding agent keeps this
page in step with TODO.md's **Needs Input**; once an action is done, tell the agent (or tick it in TODO.md) and it
removes the entry.

## 1. Turn on the AI features (Anthropic key)

**Unblocks:** filling an opportunity from a pasted posting, drafting messages, weighing an opportunity and the
opportunity chat for every member ([ADR 0015](./adr/0015-ai-provider.md)). Until then those features say AI is not
available, except for members who set their own key in Profile → Preferences → AI.

**Limits (free tier):** 10 US dollars per account and month, 100 for all accounts together. Paid plans will allow more.
To change them, set `INDEZY_AI_ACCOUNT_MONTHLY_CAP_USD` and `INDEZY_AI_MONTHLY_CAP_USD` on the server (see
[Deployment](./deployment.md#ai-key)).

1. Sign in at <https://console.anthropic.com> with the account that will pay for Indezy's AI.
2. Optional but advised: **Settings → Workspaces → Create workspace** named `indezy`, then set its **monthly spend limit**
   to at least the global cap (100 USD), so a bug can never cost more than that.
3. **Settings → API keys → Create key**, in that workspace, named `indezy-production`. Copy the key (`sk-ant-...`): it is
   shown once.
4. Store it in Vault (KV v2), path `secret/apps/indezy/ai`, field `anthropic_api_key`:
   ```bash
   vault kv put secret/apps/indezy/ai anthropic_api_key='sk-ant-...'
   ```
   (or in the Vault UI: **secret → Create secret**, path `apps/indezy/ai`, key `anthropic_api_key`).
5. Tell the coding agent the key is in Vault: it adds the `indezy-ai` ExternalSecret to `infra/k8s/external-secrets.yaml`
   (the YAML is in [Deployment](./deployment.md#ai-key); adding it before step 4 would leave Argo CD degraded), and
   the next release restarts the server with the key.

**Check:** Profile → Preferences → AI reads "AI features use Indezy's allowance" with "This month: $0.00 of $10.00".

## 2. Turn on web push (VAPID keys)

**Unblocks:** Profile → Notifications → **Notifications on this device**, pushing all 8 Web Push event categories
(network activity, messages, interviews, follow-ups, matching offers, bookings, activity reports, and invoice alerts)
to members' browsers. Until then the switch says push is not available yet.

1. On any machine with OpenSSL, generate the key pair and print both keys:
   ```bash
   openssl ecparam -name prime256v1 -genkey -noout -out vapid.pem
   openssl ec -in vapid.pem -pubout -outform DER 2>/dev/null | tail -c 65 | base64 | tr '/+' '_-' | tr -d '=\n'; echo
   openssl ec -in vapid.pem -outform DER 2>/dev/null | tail -c +8 | head -c 32 | base64 | tr '/+' '_-' | tr -d '=\n'; echo
   shred -u vapid.pem
   ```
   The first line printed is the public key, the second the private key.
2. Store them in Vault, path `secret/apps/indezy/push`:
   ```bash
   vault kv put secret/apps/indezy/push vapid_public_key='B...' vapid_private_key='...'
   ```
3. Tell the coding agent: it adds the `indezy-push` ExternalSecret ([Deployment](./deployment.md#web-push-keys)).

Never change the pair afterwards unless it leaked: every browser would have to turn push on again.

**Check:** the switch can be turned on; the browser asks to allow notifications.

## 3. Complete the legal texts (around 2027-03)

**Unblocks:** a legal notice that meets the LCEN, and final terms and privacy policy (parked until ~2027-03).

Edit `indezy-web/src/assets/legal/fr/notice.md`, `privacy.md`, and `terms.md` (and their `en/` counterparts), or give the agent these facts, which are marked
`[à compléter]`: the publisher's legal form, share capital, registered address, SIREN/RCS, VAT number and telephone
number, and the courts' city. Then check each `[à vérifier]` mark (data retention periods, cookie lifetimes, whether a data protection
officer is named).

## 4. GitLab pipeline schedules

**Unblocks:** the nightly end-to-end run and the weekly check that the job boards are still readable.

In GitLab, project `swirl/indezy` → **Build → Pipeline schedules → New schedule**, on branch `main`, time zone
Europe/Paris:

1. Description `Nightly E2E`, interval `30 2 * * *`, variable `PLAYWRIGHT_SCHEDULE` = `true`.
2. Description `Weekly reader canary`, interval `0 6 * * 1`, variable `READER_CANARY` = `true` (skip it if it exists).

**Check:** each schedule shows a next run; the first run's pipeline appears under **Build → Pipelines**.

## 5. Reply detection & contact mailbox

- **Reply detection:** built on 2026-11-24 and off until set up: add the `replies.swirlit.dev` receiving domain and MX
  record, configure the Resend `email.received` webhook, and store its signing secret in Vault, as
  [Deployment](./deployment.md#reply-detection) gives.
- **`contact@swirlit.dev`:** confirm it routes to a mailbox you monitor.

## 6. Decisions still open

- **Glassdoor sourcing & Final-Client cross-member scorecards** (see `TODO.md` → **Needs Input**, ADR 0016): whether to
  enable paid Glassdoor API enrichment beyond the manual/browser-extension capture, and whether to publish cross-member
  final-client scorecards alongside ESN scorecards.
- **Direct client career pages radar** (see `TODO.md` → **Needs Input**): whether to amend ADR 0009 to read public
  Lever and Greenhouse boards, and whether watched-company roles enter the shared feed or stay private per workspace.
- Deferred items (external OAuth connectors, pricing/plans, paid compliance providers, extension store publishing,
  accounting APIs, Flyway/PITR) are tracked under **Parked / Deferred Decisions** in `TODO.md`.
