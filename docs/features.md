# Features

What a user can do in Indezy today: for each feature, where it lives and the rules that are not obvious from the
screen. Planned work lives in [TODO.md](../TODO.md). The REST API is described by its OpenAPI document, served as
Swagger UI at `/api/swagger-ui.html` (see [Development](./development.md)); the protection of public links, uploads and
tokens is in [Security](./security.md).

## Product Shape

Indezy is a freelance opportunity tracker for the French tech market: prospects, clients, ESNs, contacts, interview
steps, rates, missions, invoices and their paperwork in one place. The core workflow: fill in the profile; find
missions in the offer feed or add opportunities by hand or from a link; track them through the pipeline and their
interview steps; run won missions (activity reports, purchase orders, invoices); let the dashboard say what needs
attention.

The menu lists **Dashboard** (with **Overview**, **Kanban** and **List** views; `/projects` redirects to `/dashboard?view=list`), **Calendar**, **Offers**, **Network**, **Clients**, **Contacts**,
**Sources**, **Year in review**, **Timesheets** (CRA), **Expenses**, **Cashflow**, **Simulators**, **Invoices**, **Quotes**, **Documents**, **Archive** and **Help**, then **Admin** for administrators. The toolbar's menu button folds it to its icons, each name shown on hover, and unfolds it
again; the browser remembers the choice. Below 1,024 pixels wide the menu is a drawer the button opens and closes.

## Presentation Page

`/` presents Indezy in French and `/en` in English (a first visit from an English browser goes to `/en`): what it does,
how it works, how the data is kept (only the member sees the workspace, hosted in France on OVHcloud's servers, all of it exportable, shared links chosen one by one), and screens from a demo workspace whose people and offers are invented. Signed out,
**Sign in** opens the login screen (password or Keycloak SSO) and **Create my account** opens registration (email confirmed first in production). Signed in, **Open the dashboard**. The page never sends a visitor to sign in, and an old
`/?project=<id>` link still opens its opportunity. Both languages are prerendered, so search engines and link previews
read them without JavaScript. **Questions** lists the eight asked most (pricing/self-hosting, who it is for, the sites read, fiscal simulators, AI usage, security, data ownership, and languages) with inline answers and `FAQPage` JSON-LD, alongside **Read the whole FAQ** leading to the help center's FAQ in the page's language (`/aide/faq`,
`/en/help/faq`).

The screens come from `scripts/screenshots` (`npx playwright test -c pw.screenshots.config.ts`) and the card link
previews show (`src/assets/brand/og-image.png`, 1200 × 630) from `scripts/og-image` (`node scripts/og-image/render.mjs`):
both are retaken after a theme change. They keep their names, so nginx has browsers check them again on each visit
instead of keeping them a year as it does the build's hashed scripts, styles and fonts.

## Help Center And Legal Pages

The **?** button in the top bar opens the help of the page in use in a panel at the side, its article chosen from the
address (the opportunities, Kanban and timeline: the pipeline; invoices, quotes and expenses: quotes and invoices; the
profile: the account; any other page: getting started), with a search over all the help (as the help center's, its
results opening in the panel), **Open the full article**, **All the help**, **Report a problem** and **Suggest a feature**
(the support form with that kind and the page it came from) and **My requests**. The panel loads on first use, out of
the first page's download. A small **?** beside the settings that need explaining opens it at the section that explains
them: the billing identity and Factur-X (Profile → Billing), the email templates and their variables, and the offer
feed's filters; a unit test checks that each points at a heading both languages' article has.

### Support Requests

**Support** (`/support`, from the help panel or `?kind=` and `?error=` to prefill one) sends the Indezy team a request
(`POST /api/support/requests`): a problem, a feature request, a question or the account and billing, a subject (150
characters) and a description (5,000), and the technical context shown before sending and sent unless unticked (the
page it came from, the app's version, the browser, the screen size, the language and the error shown if any). Ten go a day at most.
Up to three screenshots or PDFs of 5 MB go with it (`POST /api/support/requests/{id}/attachments`, within an hour of
sending, the request still open): images drawn anew as the network's are (an opaque screenshot becomes a JPEG, what else
it carried dropped), PDFs checked by the platform's ClamAV, anything else refused; its author and the administrators
download them (`GET /api/support/requests/{id}/attachments/{attachmentId}`, served sandboxed and not cached), and they go
with the request.
Visitors without an account write from **Contact** (`/contact`, linked from every page's footer,
`POST /api/public/support/requests`): their email address, the kind, a subject and a message, the interface's language
sent with them; three an hour from one address and fifty a day from all visitors at most (`429` with `Retry-After`
past that), and a field hidden from people that only robots fill in, whose messages are answered alike and dropped.
The page also gives `contact@swirlit.dev`; a signed-in member is pointed to Support instead.
**My requests** lists them, the newest first, with their status and answer (`GET /api/support/requests`). **Admin →
Support** lists every request, open ones first, with its author's address (a visitor's marked as such), and answers it,
closing it or not (`GET /api/admin/support/requests`, `PUT /api/admin/support/requests/{id}`,
`POST /api/admin/support/requests/{id}/{close,reopen}`); the member is emailed that an answer waits in the app, the
answer itself not in the email, while a visitor, who has no account, gets the answer itself, in the language they wrote
in, with a link to Contact to write again. Requests go with their account and are part of the data export. An error message in the app offers
**Report** (and stays 6 seconds), which opens Support on a problem with that error and the page it came from; pages
open without an account keep **Close**.
A **Copy** button says the text was copied, or that the browser refused it, to select and copy it by hand. A page opened
from a link without an account (a public profile, a booking link, a shared CV, a testimonial request, a network
invitation, an activity report to validate, a documents pack, a saved search's unsubscribe link, the market report) that could not be read, offline or on a server error, says so with **Retry**: only a link that leads nowhere
says it is invalid.

**Help** in the left menu (`/help`, open with or without an account) explains how Indezy works, area by area, for
freelancers rather than developers: getting started, the account and its data, keyboard shortcuts, the FAQ, the offer
feed, the pipeline and opportunities, clients and contacts, the calendar, timesheets and purchase orders, quotes and
invoices, document templates, cashflow, simulators, documents, the dashboard, the member network, and what's new. Each article is a Markdown file per language
(`src/assets/help/<fr|en>/<slug>.md`, listed in `components/help/help-articles.ts`) with numbered steps naming the app's
own labels and screenshots of a demo workspace (`src/assets/help/screens`, retaken with
`npx playwright test -c pw.screenshots.config.ts help`; invented people, clients and offers). The help center lists the
articles by section as cards and searches their titles, summaries and text (the articles read once in the browser), each
result quoting the words found; an article page lists the articles on the left, its own sections on the right on a wide
screen, and the previous and next article at its foot. Above them, **Was this helpful?** (**Yes** / **No**) is asked
once per article on a device (remembered in the browser) and counted anonymously on the article's day
(`POST /api/public/help/{slug}/feedback`, open without an account, nothing about who answered; a name that cannot be an
article's, or past 100 articles a day, is not counted). `e2e/help.spec.ts` checks that every article exists in both
languages, with its screenshots and the articles it links to. The reference tables are kept in step with the code that
uses them: `PlaceholderGuideTest` (the template placeholders), `JobBoardsGuideTest` (the offers article's **The job boards
read**, every board with its site, and every board left out) and `scripts/test/help-shortcuts.test.mjs` (every
`Alt + Shift` shortcut and every key of the offer feed) fail when an article misses one, in either language.

For search engines, the help is also at **/aide** and **/aide/<slug>** in French and **/en/help** and **/en/help/<slug>**
in English, written as static HTML after the build (`scripts/prerender-help.mjs`, served by nginx): each the built page
with the article's title, summary as its description, canonical address and `hreflang` links to both languages in its
head, and its text (headings, paragraphs, lists, tables and links, rewritten to the same language's addresses; no
screenshots) in the page, which the app replaces once it starts. Opened at those addresses without an account, the app
shows the help in their language. The build writes `sitemap.xml` too: the presentation page, the public SEO tools (`/calculateur-tjm` / `/en/tjm-calculator`, `/verificateur-facturx` / `/en/facturx-checker`), the public `/market-report`, the help index pages (`/aide` / `/en/help`), and all 17 help articles, each
with its two languages.

The legal texts (`/legal/notice`, `/legal/terms`, `/legal/privacy`: legal notice, terms of use, privacy policy) are
Markdown files too (`src/assets/legal/<fr|en>/`), the French version prevailing, open without an account and linked from
the presentation page's footer and the help center. What the publisher still has to give (legal form, address,
registration) is marked **[à compléter]** in them. Visitors write to `contact@swirlit.dev`, given in those texts, or from **Contact** in the footer ([Support Requests](#support-requests)).

## Privacy Settings

Profile → **Privacy** (`/profile?tab=privacy`) gathers every opt-in and opt-out in one place. Its switches save at once:
on the member network, the suggestions by contacts (on by default: a member is suggested to the members whose workspace
contacts hold their sign-in address, and is suggested theirs; off on either side, no suggestion by contacts between the
two, `PUT /api/network/membership/contact-suggestions?on=`), the suggestions by the same ESNs, the private card,
browsing privately, message requests, read receipts, the typing indicator and online presence; the weekly digest, the
emails of unread messages and of booked calls. The settings set inside a larger form (what the card shows, each network
notification's channel, the digest's sections, saved search emails, automatic archiving, contact anonymization, the
public profile, the data export and the account's deletion) each have a **Change** button opening their tab. Outside the
network, its settings say they do not apply; while the network is off, they are left out.

## Authentication And Account Access

Local accounts register and sign in with an email and a password of 8 characters to 72 bytes (an accented letter counts
as 2, an emoji as 4), and can turn on TOTP two-factor authentication. An address is one account whatever its case: kept
in lower case, it signs in however it is typed (accounts registered with capitals before included, through Keycloak as
well), and registering it again in another case is refused; names are 100 characters at most on the form (255 on the
server), the address 255. **Forgot your password?** on the login page sends a
link setting a new one (`POST /api/auth/password/forgot`, then `/api/auth/password/reset` from `/reset-password`): it works
an hour and once, ends every session of the account and signs in, and asking for an unknown address answers the same.
Where `indezy.auth.email-verification` is on (production), registering opens nothing: a link confirming the address is
sent (`/verify-email`, `POST /api/auth/verify-email`), signing in before it says so and offers to send it again
(`/api/auth/verify-email/resend`), and the link signs in; accounts from before, and those of the SSO, count as confirmed.
Each link holds a 256-bit secret of which only the SHA-256 is kept, after `#` (`/reset-password#…`) so that it reaches
neither the web server's access logs nor another site (a link emailed before, with `?token=`, still works), and one email goes every two minutes at most
(`AccountEmailService`, from `noreply@swirlit.dev`). In production the login screen offers both: the email and password,
and **Continue with SSO** for the platform's Keycloak accounts; a browser holding a Keycloak session is signed in quietly
on load, a visitor without one stays on the login screen, and signing out of a session opened through Keycloak ends the
platform's session too. The
profile page has the 11 tabs **Personal information**, **Security**, **Preferences**, **Notifications**,
**Offer feed**, **Emails**, **Billing**, **Public profile**, **Network**, **Privacy** and **Account**, where **Export my data** downloads every piece of the
account's data as JSON, the prospection campaigns with their results and contacts (`prospectionCampaigns`), the emails waiting to go (`scheduledEmails`, including `body`), all retained `account_sessions` (ended/expired within 30 days included), anonymous visitor `support_requests` matching the account's email, the opportunities with their interview steps and checklists (`projects`), the co-optations (`projectReferrals`), the reviews of companies written (`networkReviews`) and the network's drafts (`networkDrafts`) too. What else the member did in the network goes under `networkOtherActivity` (events organized and answered, meetup comments, invitations sent, blocks and mutes by handle, reports made, follow requests, communities, authored ideas, idea and poll votes, review helpful votes, watched companies, missions taken, reactions to messages, posts set aside, held for moderation or edited, files, viewed member pages `pagesViewed`, and conversation memberships `conversationMemberships`), what the AI wrote and read under `ai` (offer verdicts, the autopilot's drafts and packs, the emails forwarded to the inbox address), and the webhooks, webhook deliveries (`webhookDeliveries`), API tokens (their name, never their secret) and CV share links each under their own key. `UserDataExportTablesTest` names, for every table holding an account's data, the export key that carries it or why it is left out (derived, technical, a file downloaded where it lives, a secret), and the few not carried yet: a table added to the account's purge and to none of them fails it.

### Account Deletion

**Profile → Account → Delete my account** asks for the account's email typed to confirm, plus the current password (for
local password sessions) and a TOTP or one-time recovery code when two-factor authentication is enabled, then puts the
account on hold at once: every session and API token ends, nobody can sign in, and its member card, posts and public
page no longer show (its conversations read as with a former member, closed to new messages). An email says the day it
goes. Signing in within 30 days, with the password (and 2FA code if enabled) or through Keycloak, says the account is on
hold and offers **Restore my account**, which brings it back as it was. After 30 days, every night at 04:20 Paris time,
everything the account held is deleted for good: its workspace (opportunities, clients, contacts, documents, invoices,
quotes, activity reports and settings), its network presence (card, posts with their comments and reactions, its
comments, reactions, follows and files) and the account. The messages it sent stay with the members it wrote to, from a
**Former member**. An administrator's disabling of an account is separate: a disabled account is never purged.

### Sessions And Account Activity

**Profile → Security** lists every open session with its browser and system (no address is kept), how it was opened
and when it was last used; any other session can be signed out, or all with **Sign out everywhere else**. A token stops
working as soon as its session ends: **Sign out** ends it on the server, a new password ends every other one, and an
administrator disabling the account ends all. A page whose session ended (signed out from elsewhere, expired) says so and
opens the login page, which goes back to that page once signed in again; a public page (a booking link, a shared CV) stays
open, the ended session forgotten. **Account activity** lists sign-ins (and refused ones), sign-outs, ended
sessions, password and two-factor changes, exports and imports, contact data requests and administrator actions, kept a
year; ended sessions are kept 30 days.

### API Tokens

**Profile → Security → API tokens** creates personal tokens for a script, a spreadsheet or an automation service: up to
10 per account, lasting 30, 90 (the default) or 365 days, or never expiring. A token is shown once, then listed by its
name and first characters with its last use; **Revoke** cuts it off at once.

- A token only reads (`GET`, `HEAD`), with the app's workspace checks, and never reaches the account, its sessions,
  tokens or export, the admin console or sign-in (`403`).
- **It reads** limits a token to up to 10 scopes: opportunities and interviews (with seasons and templates), activity
  reports and purchase orders, clients, contacts and sources, invoices, compliance documents, offers, bookings &
  availability page, email & pipeline templates, profile/career/CVs (read-only), and browser extension (autofill & CV).
  A limited token cannot use what belongs to no part (the global search, account settings); a token with nothing ticked
  reads everything.

### Webhooks

**Profile → Security → Webhooks** tells the freelancer's tools (Zapier, Make, n8n, a script) of up to 15 workspace
events: an opportunity created or moved, an activity report submitted, approved or rejected, an invoice issued, paid or
overdue, a credit note issued, a quote sent, accepted or declined, a call booked or cancelled, and a testimonial
received. Up to 5 per workspace, each an HTTPS address on a public host; its secret is shown once.

- Each event is posted within about twenty seconds as JSON (`{ id, event, createdAt, data }`, ids and business fields,
  never a recruiter's name or email), signed in `X-Indezy-Signature: sha256=<hex HMAC-SHA256 of "<timestamp>.<body>">`
  with the timestamp in `X-Indezy-Timestamp`.
- A 2xx answer within ten seconds counts; otherwise it is retried after 1, 5 and 30 minutes, 2 and 12 hours. Redirects
  are not followed. After 20 failures in a row the webhook turns off until **Turn on**.
- **Send a test** posts a `PING`, ten times an hour at most per webhook (a 429 past them, so Indezy cannot be made to
  post to an address without end); **Latest deliveries** shows the last 20, kept 30 days.

### Notifications

**Profile → Notifications** switches, each saved at once: the [weekly digest](#weekly-digest) (email, off by default,
each section kept or left out), an email for each call booked through the [booking link](#booking-link) (on), an email
for the [member network](#member-network)'s messages unread for an hour (on, while the network is on), and the count of
the saved searches' new offers beside **Offers** in the menu (on). Interview, follow-up and quiet-opportunity
reminders always show on the dashboard; saved searches set their own [emails](#saved-search-emails). The tab says when
the server cannot send email.

### Weekly Digest

Every Monday from 8:00 Paris time, in the interface language: open opportunities by stage, then up to five overdue
invoices (with the day each client was last reminded), interviews of the next 7 days, follow-ups due, quiet opportunities, the week's goal against the bench (with
the missions ending, as on the [dashboard](#dashboard-and-analytics)) and the missions ending, the five offers
of the week matching the profile best and, while the member network is on, the week's most liked post of each tag the
member follows (up to five, by other members neither blocking the other, linking to the tag's page), then the network's
week: the posts of the members followed that drew the most reactions (up to five, each linking to its post), the
missions passed on that match the member's card (a skill it asks that the card shows, and its city unless fully remote),
and the new followers (how many, three named) and how many members viewed the member's page, linking to it. Each of these
network sections can be left out in Profile → Notifications like the others, and none is written for an account outside
the network. Empty sections are skipped and an empty week sends nothing. Each account gets
one digest a week whatever the number of servers; the email has a one-click unsubscribe and no tracking.

### Data Import

**Profile → Account → Import data** previews an Indezy export (up to 20 MB) across 32 workspace sections — sources,
clients and ESNs, contacts, seasons, opportunities with their steps and checklists, journal notes, CV profiles,
templates, saved searches, invoices, quotes, expenses, recurring expenses, simulation scenarios, unavailability periods,
forfait milestones, time entries, subcontractors, mission logs, transition plans, and more — each record **new**,
**already here** or **left out** with why. **Import** saves the new ones in one go; nothing is written before.

- Existing records are kept and reused, so a file imported twice adds nothing: sources, clients and seasons match by
  name (case, accents and punctuation aside), contacts by email (else name and company), opportunities by role, client
  and start date.
- Invalid records, or records pointing outside the file, are left out. Journal notes come with the opportunities the
  import adds, dated that day. Binary attachments and offer-feed listings are not imported.

### Welcome Steps

A new account opens on **Welcome to Indezy** until it is finished or skipped (**Skip the setup**): about you (name,
title, up to 50 skills, address; **Start from LinkedIn or my CV** opens the [profile import](#profile-import), what it takes
filling these fields and the rest, such as the phone, company, links, languages and skill years, saved with them), rate and availability (saved to the profile), a starter recruitment process
(**Through an ESN** or **Direct client**, with checklists, or **Not now**), then links to add an opportunity, browse
missions or open the dashboard. Accounts older than the welcome steps never see them.

## Freelancer Profile

**Profile → Personal information** holds the identity opportunities use: name, contact details, address and city,
company and title, presentation (900 characters at most, as long as the summary the AI's CV rewrite writes there), website, LinkedIn and GitHub, photo, languages, skills, target daily rate (a positive
whole number of euros) and **Available from**. The city feeds offer distances and the match; the availability date the
match; the target rate the match, suggested searches, the dashboard and new seasons' default target.
**Days to bill per year** (1 to 366, optional) puts a **Billed days** card on the dashboard: the days of this year's
validated activity reports against the target, with the share reached, and the year at the pace of its completed months
(none in January), saying how many days above or short of the target that pace ends. The card shows without a target
once a report of the year is validated.
**Longest drive** and **Longest public transport trip** (1 to 600 minutes, one way at rush hour, optional) flag the
missions whose commute by that mode takes longer, in the sorted list, on the opportunity's commute card and on its
Kanban chip, and set what the offer match calls near: an offer whose estimated trip fits either limit is near, one
within one and a half times it reachable (instead of 30 and 80 km).

- Skills are free text with suggestions: up to 50 of 60 characters, each once whatever its spelling, each with an
  optional level (beginner to expert) and years (0 to 60).
- **Profile → Preferences** sets the language and theme, the inactivity period, the follow-up delay, nightly archiving
  and the contacts' retention period. The reversion and income tax rates are set from the opportunities list.

### Skill Names

Spellings of a skill are one skill, case, accents, spaces, dots and dashes aside ("Spring Boot", "spring-boot"), and
about thirty skills have aliases ("JS" for JavaScript, "K8s" for Kubernetes, "Postgres" for PostgreSQL). The profile
says when a spelling is already listed, suggests skills from aliases and offers to merge duplicates (keeping the higher
level and years); the profile match counts a skill once; the dashboard's skills in demand, the yearly review, the bulk
**Add a tag** and tag renaming fold spellings together. The opportunities list's technology filter still compares text.

### Dossier de Compétences

**Dossier de compétences** on the Profile page downloads the profile as an A4 PDF, in French or English, named or
anonymized: the name and title, the city and (named only) the email, phone, LinkedIn and website; the presentation as a
summary; the skills with their level and years; the languages; the training record's valid certifications; then the
won missions, the latest first, with their period ("depuis mars 2026" while one runs), their client (in the anonymized
dossier "Client communiqué sur demande", and initials instead of the name), the description cut at 600 characters and
the tech stack; then the [past positions](#experience-and-education) under "Expériences antérieures" (the experience
itself when no mission was won), their employer hidden the same way when anonymized, and the schools under "Formation".
Nothing in it is written by AI (`GET /api/users/dossier?layout=NAMED|ANONYMOUS&language=FR|EN`). With `format=DOCX` it is an
editable Word document instead, laid out the same in plain paragraphs and headings (its title, author and the footer
line kept), for the ESNs that paste it into their own template: **Word (.docx), to edit** in the dossier's menu; the
reviewed dossiers of **Rewrite my CV (AI)** and the tailored ones download as Word too (`POST /api/ai/cv/pdf?format=DOCX`). The **Tailored dossier
(AI)** on an opportunity's page and **Rewrite my CV (AI)** on the profile are the AI versions (see [AI Features](#ai-features)).

### CV Profiles

A few named positionings of the same profile ("Java / Cloud backend", "Tech Lead", "English / International"), kept
under **CV profiles** on the profile's personal information, 20 at most per workspace (`/api/users/cv-profiles`; one more, copied or brought back from the archive, refused with 409 and the screen saying so). A
profile holds only wording and choices: a name, a language, a headline and a summary (the profile's when left empty),
which skills show and in what order, which [won missions and past positions](#experience-and-education) show, in what
order and with what wording of their own, and optionally the availability and the daily rate (excluding VAT, 1 to
10,000 €) its dossier states in a line under the headline, named or anonymized (translated with the rest, the rate
copied). The facts (dates, clients, roles, stacks, certifications, education) are
always read from the profile when its [dossier](#dossier-de-compétences) is drawn, so a fact fixed once is right in
every profile; a skill, mission or position since removed from the profile is left out. Each downloads named or
anonymized, as a PDF or a Word document, in its language (`GET /api/users/cv-profiles/{id}/dossier`). The first one
is the **default**, changeable (`PUT /api/users/cv-profiles/{id}/default`); the default draws the plain **Dossier de
compétences** download too, and when it is deleted the oldest one left takes its place. `GET /api/users/cv-profiles/sources`
gives what a profile is written from. **Save as a CV profile** in the review of **Rewrite my CV (AI)** keeps the review
as a profile: its headline, summary and skills order kept, every mission and position shown with the rewritten wording
where it was kept. Profiles are part of the data export and go with the account.

**Language twins**: **Translate into English (AI)** (or French) on a profile (`POST /api/users/cv-profiles/{id}/translate`)
writes its twin in the other language: its headline, summary and the wording of each mission and position it shows
(the profile's own wording when the CV profile has none) translated by AI, nothing else sent; a block the AI leaves out
keeps its wording. The twin is named after it ("Backend (EN)"), shows the same skills, missions and positions in the
same order, is listed right after it, and is then edited on its own; translating again rewrites the same twin. A
profile without a twin while 20 are kept is refused (409) before the AI is asked. Asked in
the twin's language, a profile's dossier is the twin's (`?language=EN`), and so is the plain dossier download's for the
default profile. Deleting one leaves the other without a twin.

**Facts kept in step**: a profile keeps, each time it is saved, translated or reviewed, the facts its wording relied on
then (the profile's skills and certifications, each won mission's and past position's title, dates and stack). The list
(`GET /api/users/cv-profiles`) gives each profile the `changes` since: a skill it shows gone from the profile or one added
that it does not show (when it chooses its skills), a certification added or gone, a mission or position it words with
its title, dates or stack changed, one it shows gone, or one added that it does not show (when it chooses them). The
profile is then shown **To review** with those changes, rather than going stale or being rewritten: edited, or **Mark as
reviewed** (`PUT /api/users/cv-profiles/{id}/reviewed`) to take the facts as they are now. What is gone is left out of
its dossier either way.

**Duplicate** (`POST /api/users/cv-profiles/{id}/duplicate`) copies a profile as "… (copy)", not the default and
without a twin, to change on its own. **Archive** (`PUT /api/users/cv-profiles/{id}/archived` with `{archived}`) keeps a
profile out of the way: listed apart under **Archived**, out of the limit of 20 active profiles, never the default (the
default's place goes to the oldest active one, and an archived profile cannot be made the default); **Bring back**
returns it, within the limit, the default when there is none. A profile an email went out with cannot be deleted
(409): it is kept for what was sent, to archive instead.

**History** (`GET /api/users/cv-profiles/{id}/history`, the latest first, 20 at most per profile, the oldest dropped):
each save that changes a profile, each translation written over its twin and each restore first keeps the profile as it
was (`cv_profile_revisions`: its settings as JSON, the kind of change, the date; a save leaving it as it was keeps
nothing); each download of its dossier (the profile's own, the default one's at `/users/dossier`, a shared link's, an
email's attachment) keeps it as it went out (`EXPORT`, **As downloaded**), once while it stays the same. **Compare with now** shows a revision beside the profile as it is, setting by setting (name, headline,
summary, skills, layout and colour, each mission's and position's wording): the words only then struck through, the ones
only now marked; **Restore** (`POST .../history/{revisionId}/restore`, once confirmed) sets the profile back as the
revision has it, the profile as it was kept in turn. Revisions go with the profile, the data export and the account.

**Share by link** (`POST /api/users/cv-shares` with the profile, who it is for, named or anonymized, 1 to 30 days, 7 by
default; 20 open links at most, one more refused with 409 and the dialog saying so) makes a link of its own, `/shared-cv#<token>`, shown once: only the token's SHA-256 is
kept, and the token travels after `#` and in the `X-Cv-Token` header, never in an address, so it stays out of server
logs. Whoever opens it, without an account, sees whose CV (initials only when anonymized), its headline and until when
(`GET /api/public/cv-shares`), and downloads it as a PDF or a Word document (`GET /api/public/cv-shares/dossier`), drawn
from the profile as it is then. Each opening and download is counted on the link, listed in the profile's **Share by
link** dialog (`GET /api/users/cv-shares`), and **Revoke** (`PUT /api/users/cv-shares/{id}/revoke`), once confirmed, closes it for good;
an unknown, expired or revoked link answers 404. Deleting a profile deletes its links. A CV version kept with an
opportunity (see **CV versions** below) is shared the same way from its menu on the opportunity's page (`versionId` in
place of `profileId`, one of the two; the anonymized one refused when its own wording still names a client or a
contact): the link draws the version's wording, in its language, over the profile's facts as they are then, and is
listed under the version's label (`versionId` and `projectId` on each link); each version on the opportunity's page says
who it was shared with and how often its links were opened and downloaded (read in the background, left out when it
cannot be read). Deleting the version, or the opportunity
with its versions, deletes their links. The links' `profile_id` became optional for this: `NullableColumns` drops
`NOT NULL` at startup, on PostgreSQL, from a column the entities now map as optional (Hibernate's `ddl-auto: update`
never relaxes one; never on a primary key, never the other way).

**Check this CV** (`GET /api/users/cv-profiles/{id}/audit?layout=ANONYMOUS|NAMED`, no AI) checks the profile's dossier as
drawn, the most serious finding first: for an anonymized one, any workspace client, contact (full name or last name),
employer, or the freelancer's own name or contact detail still named in its text (accents and case aside, whole words
only) must be fixed; then weak phrasing ("participé à", "worked on"), the 5 latest missions without a figure, gaps of
more than 3 months between the missions and positions, a block of six words or more reading clearly in the other
language, a missing summary, skills, city or availability date, a mission without description, and a dossier of more
than 3 pages (about 2,800 characters a page). An anonymized link is refused (409) while the check finds a name in it,
the dialog saying which.

**The CV an email carries**: an email from Indezy with the dossier attached (`dossier` on `POST /api/contacts/{id}/emails`,
and on the planned ones) carries the CV profile chosen (`cvProfileId`), or else the active profile closest to what the
contact's company asked for in the missions it posted lately and, about an opportunity, its stack: the one showing the
most of those skills, the default on a tie or when nothing is asked, in the email's language (its twin when it has one);
without a profile, the dossier focused on those skills as before. A profile chosen then deleted gives way to the
closest one. `GET /api/contacts/{id}/emails/cv-profile?projectId` says which one would go; the availability emails
offer **CV attached**: the closest for each, or one profile for all; and each target ticked shows the profile its email
will carry (`GET /api/contacts/emails/cv-profiles?contactIds`, 100 contacts at most, read at once), changed for that
target alone before the emails go or are planned (each planned email's own `cvProfileId`, the plan's otherwise). On a feed offer's page, **Prepare my application
(AI)** names the CV profile closest to the offer's skills (`GET /api/users/cv-profiles/closest?offerId`), to download,
and **Add to pipeline with this pack** attaches it to the opportunity when no dossier was tailored to the offer.

**Layout, colour and preview**: a profile's dossier is **Classic** (the French dossier de compétences) or **Compact** (for
one or two pages: smaller type and spacing, the 8 latest missions and positions, each description cut at 300
characters) or **Modern** (two columns: the contact, skills, languages, certifications and education in a column on
the left of the first page, tinted with the accent faded nearly to white or a light grey, drawn down every page; the
name, headline, summary and missions on the right; a block the column cannot hold whole follows the missions instead;
in Word, a table of two cells, the left one shaded), with an accent colour (`#RRGGBB`: blue, teal, violet, red, slate, or none for black) on its name, headings
and rule, in the PDF and the Word document alike; duplicates and twins keep them. **Show my photo** (`photo`) puts the account's photo, drawn again as a PNG, at the top right of the classic and compact layouts and at the top of the modern one's column (above the two columns in Word), on the named dossier only: the anonymized one never shows it, and a photo that cannot be read (a WebP) is left out. **Preview** in the profile's editor
(`POST /api/users/cv-profiles/preview?layout&page`, the profile as set, unsaved) shows its dossier's pages as images, up
to six, drawn from the profile's facts at 80 dpi: each request draws one page (from 1, one past the last drawing the
last) and says in `X-Preview-Pages` how many there are, a note telling when the dossier runs longer than those shown.

**Which CV works best**: each email sent from Indezy with the dossier keeps the CV profile it carried
(`contact_interactions.cv_profile_id`, none for the profile's own dossier). The dashboard's **Analytics** shows, once a
profile went out, a card listing over the last 6 or 12 months (`GET /api/users/cv-profiles/results?months`, 1 to 24, 6 by
default; over 12 at first when nothing went in the last 6) each profile's emails, the share of the contacts written to
who answered (marked replied, or wrote on or after the email's day, as for the campaigns), the opportunities opened with
their companies after the email went, the calls booked on them and the missions won, with the average daily rate they
were won at (`wonRate`, none without a rate); the applications that kept a profile's dossier (an offer added to the
pipeline with its pack, the closest profile's dossier attached: `project_attachments.cv_profile_id`, the upload's
`cvProfileId`, kept only for the workspace's own profiles) count as `applications`, their opportunities with the others,
and a profile sent by no email shows what its applications came to; the profiles sent at least 5 times
come first, by reply rate, the others said too few to compare yet; a deleted profile is left out. The emails that
carried an opportunity's CV version (`contact_interactions.cv_version_id`) count after the profiles, a line per version
(`versionId` and the opportunity's `projectId`, no `profileId`), named by its label or its opportunity's role, with a
link to that opportunity; a deleted version is left out.

**CV versions**: in the review of an opportunity's **Tailored dossier (AI)**, **Keep as a version**
(`POST /api/projects/{id}/cv-versions`, an optional label, 80 characters at most, the review's language and the wording
kept) keeps that wording with the opportunity, dated, each save a new version (30 at most per opportunity). The
opportunity's page lists them under **CV versions sent** (`GET /api/projects/{id}/cv-versions`, the latest first), each
downloaded again named or anonymized, as a PDF or Word (`GET .../cv-versions/{versionId}/dossier`), drawn from the
profile's facts as they are then, renamed in place (**Rename** in its menu, `PUT .../cv-versions/{versionId}/label`, an
empty label naming it by its headline; its wording and **To review** flag stay as they are), or deleted; they go with the
opportunity, the data export and the account. **Open in
a review** (`GET .../cv-versions/{versionId}/review`, no AI asked) opens the version's wording in the review again,
against the profile as it is now and under the version's label, to edit, refine and keep as a new version. **Compare
with another version** shows two versions side by side, picked from the opportunity's, block by block as the dossier
reads them (the headline, the summary, the skills order, each mission and position): the words only the first has
struck through, the ones only the second has marked, the blocks worded the same only counted. A dossier tailored to a
feed offer is kept as a version too, once the offer is added with **Add to pipeline with this pack**; one tailored to a
pasted posting from the profile is kept with an opportunity picked in its review (**Keep with the opportunity**, those
not archived). Each version keeps
which won mission and past position each text was written for (the missions are listed newest first, so a mission won
since would otherwise shift the texts), and the facts its wording relied on: listed, a version whose facts changed since
shows **To review** with what changed (a skill it orders gone or one added, a certification, a worded mission's or
position's title, dates or stack, one gone, one added), until **Mark as reviewed** (`PUT .../cv-versions/{versionId}/reviewed`).

### Experience And Education

The personal information tab of **Profile** lists, under the form, the positions held before or outside Indezy and the
schools, each added, changed or deleted in a dialog (`/api/users/experiences` and `/api/users/educations`, 100 of each
at most, one more refused with 409 and the tab saying so, each workspace's own): a position has a title and a client or employer, a start and an end month (none while
it runs, and never before the start), what was done (2,000 characters) and the technical environment; a school has its
name, a degree and the years it started and ended. The running and latest positions come first, then the latest schools.
The [dossier de compétences](#dossier-de-compétences) prints them all after the won missions, the pipeline staying what
was tracked in Indezy (no revenue, season or dashboard figure counts them); the public profile shows those marked **Show
on my public profile**. The account export carries them as `experiences` and `educations`, and deleting the account
removes them.

### Profile Import

**Import my profile** on the personal information fills the form from a CV read by AI (see [AI Features](#ai-features)),
from LinkedIn's profile PDF or from its data archive, both read without AI. The PDF of **Save to PDF** (same endpoint,
told apart by its first bytes) has a fixed layout, read with PDFBox by where each line starts and how large it is: the
left column's Contact (phone, the LinkedIn address joined when it runs onto a second line, the other links by the kind
written after them), Top Skills, Languages (proficiency dropped) and Certifications (names only), then in the main column
the name (the largest text), the headline and the place above Summary, Experience (each position found by its dates line,
`January 2020 - Present (4 years 11 months)` or in French, its title above, a new company named in larger letters above
that) and Education (each school named in larger letters, its degree and years on the line below it, `Master, Informatique · (2010 - 2015)`); page footers are skipped, and a PDF with none of these headings is refused. The
archive (`POST /api/users/profile-import/linkedin`, the ZIP of **Get a copy of your data**, 20 MB at most, nothing
kept): `Profile.csv` gives the name, the place's town, the summary (else the
headline) and the websites (GitHub apart), `PhoneNumbers.csv` the phone, `Positions.csv` the running position (else the
latest) as title and company, `Skills.csv` the skills, each with the years of the dated positions whose title or
description names it (overlaps counted once), and `Languages.csv` the languages under the profile's names (English
becomes Anglais), and `Certifications.csv` the certifications (name, authority, started and finished on as obtained and
expiry). Columns are found by their names and notes above a header skipped; the archive's other files are not
read, and an archive of over 2,000 files, a file of over 5 MB in it or a file that is not one is refused. All three end on
the same review: each field found beside the profile's value, ticked when the profile's is empty, new skills and languages
added under the skill names' usual spelling (with the level a CV states, read by AI), and nothing saved until the profile
is. Skills the profile already names
(spellings and the known aliases folded together, as in the skills editor) are listed as there, languages the profile
does not offer as left out, and when more new skills are found than the 50-skill limit leaves room for, the freelancer
picks which, the first ones preselected. Certifications (also read from a CV by AI, 30 at most, dates as
`YYYY-MM-DD`) are listed apart: those the [training record](#training-record) already names as a certification or a
title (case aside) are marked as there, the others ticked and created as trainings (title and certification the name,
provider the issuer, obtained and expiry dates) when the form is filled. Past positions and schools go the same way into
[Experience And Education](#experience-and-education): every position `Positions.csv`, the PDF's Experience or the CV
(AI, 30 at most) lists, with its months and description, and every school of `Education.csv`, the PDF's Education (the
school in larger letters, its degree and years on the next line) or the CV (10 at most); one the profile holds already
(the same employer and title, or the same school with no other degree, case aside) is marked as there. They are added
off the public profile, and the profile's lists show them at once. Each record added is marked as there at once: when
another fails (the profile holding 100 positions or schools says so), the dialog stays open and trying again adds only
those still missing, never one twice.

Without AI (none set up, the allowance spent, the provider down), the CV goes to `POST /api/users/profile-import/cv` (both `/api/users/profile-import/cv` and `/api/users/profile-import/linkedin` scan uploads with ClamAV when `INDEZY_CLAMAV_HOST` is configured),
read by `CvTextReader` from its text: the phone, links and town (after a postal code, or before ", France") by their
patterns; the name and title from the first lines; the sections by their usual headings in French and English
("Profil", "Compétences", "Expérience professionnelle", "Formation", "Langues", "Certifications"); each position by its
date range ("janv. 2024 – aujourd'hui", "03/2019 à 06/2021", "depuis mars 2022"), its title and employer on that line or
the one above, split at a dash, a comma, "chez" or "@"; each school by its years; and the skills of the skills section
then the known skill names found elsewhere, with the years of the positions naming them. The dialog says the CV was read
by its headings; a CV in columns or tables reads better with AI.

**Keep this CV**, offered unticked on the review of a CV (never of LinkedIn's files), keeps the file read as the
profile's CV, also kept from **My CV** under the personal information (`POST /api/users/cv`, a PDF, `.docx`, `.doc` or `.odt`
of 10 MB at most, checked by the platform's ClamAV like the network's documents): one per workspace, a new one replacing
it, downloaded with its name (`GET /api/users/cv`, `GET /api/users/cv/info` answering 204 without one) or removed. The
account export names it (not its content), and deleting the account removes it.

### Public Profile

**Profile → Public profile** publishes, once turned on, a page at `/p/<address>` that anyone with the link can read:
name, title, city, presentation, skills with levels, languages, links, photo and availability, valid certifications,
past positions and schools chosen for it, an optional **Download CV (PDF)** (`GET /api/public/profiles/{slug}/cv.pdf`)
when a public CV/dossier is selected, and a **Book a call** link when the booking page is active. The email, phone,
address and workspace records stay private. The address has 3 to 40 lower-case letters, digits and single dashes, one
per account. A hidden profile and an unknown address both answer "No profile here"; a page that could not be read
(offline, a server error) says so instead, with **Retry** ([Support Requests](#support-requests)).

### Testimonials

**Profile → Public profile → Testimonials** asks a client contact, or an **External person (outside your contacts)**, for
a short recommendation. An external person is asked by their first name, last name and email; Indezy emails them their
own link, as it does a contact with an email (in the freelancer's language: who asks, what for, until when the link
opens, and that it can be ignored), at most 20 emailed a day. The link is also shown once, to copy or send by hand, and
the page says whether the email went. Its author writes it without an account (20 to 1,500 characters, with their name
and optionally their title), agreeing to be named with it; the link stays open 30 days and is answered once. Once
written, the page offers to create an Indezy account, never needed (while sign-up is open). A received testimonial waits **To review** until **Show on my public page** puts it on `/p/<address>`, under
**Testimonials**; **Hide** takes it off and deleting it closes its link. An approved testimonial also shows to members on the freelancer's
network page, under **Recommendations**. Testimonials are part of the data export.

### Member Network

The member network is on for everyone (**Network** in the menu), like every feature, unless an administrator turns it
off (**Admin → Features → Member network**). **Profile → Network** joins it, a choice each account makes: a handle unique among members
(`@camille_d`, 3 to 30 lower-case letters, digits or underscores, starting with a letter; offered from the first name,
said taken while typing, and never one that would pass for Indezy, such as `@admin` or `@support`), and a **member
card** built from the profile: the name, then the photo, headline, skills, city, availability and languages, each shown
or hidden, and whether the member works remotely. The card's availability is, by default, taken from the won missions
("On a mission until March 2027" while one runs, through its last day, with no end said for an open-ended one), else
the profile's availability date ("Available from 2 December 2026", or now); or it is set by hand: available (from a
day or now), on a mission (until a day), or **Open to offers**. A coloured ring around the photo tells it at a glance:
green available, orange on a mission, indigo open to offers. A member available now (from no later day) wears the
**Open to work** badge (**DISPO**) on their photo, framed in green, wherever members show (posts, Members, their page,
the search, the messenger corner); **I am open to work**, on one's own page, says so in one click, and again goes back to
the availability the won missions tell (`PUT /api/network/membership/open-to-work?on=`). **Open to work now**, in
Members and the search, finds them alone (`now=true`). Only members see members' cards
(`GET /api/network/members/<handle>`).

**Verify with my SIRET** shows members they talk to an independent and not to a recruiter posing as one: the public
company registry (`recherche-entreprises.api.gouv.fr`, from INSEE Sirene; only the SIRET is sent, and the answer is read
afresh) must have the billing SIRET as an active establishment whose legal unit names the member, first and last name,
accents and case aside (the entrepreneur of an EI, an executive of a company). The card then bears a **verified** badge,
which lapses once the billing identity holds another SIRET. Without a SIRET, an establishment closed or unknown, or
another person named, the tab says so; when the registry cannot be reached, it asks to try later.
**Leave the network** hides the card at once and keeps the handle the account's for its return. The membership is part
of the data export.

A member's page, `/m/<handle>` (**See my page** in **Profile → Network**, or the card beside the feed, for
one's own), opens on a cover band in the member's color under their avatar, their name, the card, the skills on their
card the viewer's card has too and **Follows you** when they do, with **Follow** / **Unfollow** and a menu (mute, block,
report), or **Edit my card** on one's own page. Tabs show their posts, the members following them and the members they
follow (each opening their page); a member's own page adds **Saved** and **Drafts**, theirs alone. The tab is kept in the
address (`?tab=followers`, `following`, `saved` or `drafts`), so the card beside the feed opens each directly, and the
former addresses `/network/saved` and `/network/drafts` lead to them. Under another member's name, **Followed by Léo and
2 other members you follow** names the members the reader follows who follow them too, with their faces, the latest
followers first (`GET /api/network/members/<handle>/mutual`; never a member blocked either way), opening their followers.
**Pin to my page**, in the menu of one's own post, pins it at the top of one's page, marked **Pinned** (one at a time:
pinning another replaces it; deleting it unpins it; `PUT`/`DELETE /api/network/posts/<id>/pin`). **About**, under the
card, shows what the member wrote about themselves (1,000 characters) and, when they choose, the missions they won (role,
stack, from when to when; never the client), the latest first, ten at most; both are set in **Profile → Network**
(`PUT /api/network/membership/about`) and read like the member's posts (a private card's by its followers only,
`GET /api/network/members/<handle>/about`); one's own page invites one to write it. Beside another member's page, **About Léo** says
how many follow them and whom they follow, whether they follow the reader and how many skills both cards show. On their
own page a member **removes** a follower, without them being told.

**Recommendations**, a tab of the page once there is one (always on one's own), shows the testimonials the member
approved for their public page (see [Testimonials](#testimonials)), each as a quote with its author's name and title, the
latest first (`GET /api/network/members/<handle>/recommendations`; a private card's to its followers only); on one's own
page, **Ask for a recommendation** opens **Profile → Public profile** (`/profile?tab=public`). **Viewers**, a tab of one's
own page (and **n views of your page** on the card beside the feed), tells **who viewed my page**: how many members opened
it in the last 90 days and how many times in the last 7, the members named, the latest first (50 at most, never one
blocked either way or away from the network), and how many browsed privately. A member's page is counted once a day per
viewer, as it opens (`POST /api/network/members/<handle>/views`, never for one's own), and kept 90 days, dropped every
night after. **Browse privately**, in that tab (`PUT /api/network/page-views/private?on=`), opens pages without being
named, counted among the private viewers; as on LinkedIn, the member then sees no names among their own viewers either.

**Analytics**, under each of one's own posts, shows how many times it was shown (in a feed, a page or the search: a post
counts once half of it is in view, once per page read, reported in the background every few seconds,
`POST /api/network/posts/impressions`), to how many members, and its reactions, comments, reposts and saves
(`GET /api/network/posts/<id>/stats`, its author alone). Beside one's own page, **Card strength** measures what members
search the card shows (a photo, a headline, three skills, a city, an availability, an About section) as a gauge and a
level, each missing item one click from where it is set (the profile for what it holds, **Profile → Network** for what the
card hides or adds), and **Your activity** counts the posts of the last 7 days and the members they reached, and over 30
days the followers gained and the missions passed on and taken by members (`GET /api/network/activity`).

A member who left the network leaves every count and list while away, and a visitor who has not joined is asked
to join first.

From a member's page, **Mute** hides their posts while the follow stays, and **Block** (once confirmed) ends both
follows, keeps either from following the other, takes each out of the lists the other reads, and hides the blocker's
page from the blocked member, as if no member held the handle; the blocked member is not told. **Profile → Network**
lists the members muted and blocked, each to unmute or unblock.

Every page of the network takes the full width of the page, as the workspace's other pages do, following the screen, so
that nothing moves from one tab to the next, and lays itself out for it: lists of posts (a tag's, the saved ones on a wide
page) as many columns of cards as the width holds, a notification reading like an inbox row (when it happened on the
right, what happened on one line and the start of the post or comment it is about on another, 120 characters at most,
each cut with an ellipsis, so that every notification has the same height), a
single post in a readable column with its author's card beside it, and the members' search bar kept to a comfortable
length. The network's bar centers its search and its sections above the columns (**Back** before them on a page reached
from another), the search giving way first when room runs short. The feed, a member's page, the notifications, Messages, Members and the search
results share the same three columns from 1,440
pixels, as on LinkedIn, so that their middle column stays in place from one to the other: on the left the reader's own
page in short (their cover, avatar, name and headline, how many follow them and whom they follow, and **My posts**,
**Saved** and **Drafts**, each one click away, and on the notifications their filters under it), in the middle the page's content at a reading width (720 pixels at most,
the text never stretching out), and on the right, wider (420 pixels at most), the cards to go further, the room left going
between the columns. Beside the feed the right column holds the tags followed, the members to follow and the trending
tags; on the other pages, four members to follow (each with its reason and **Follow**, never the member whose page it is,
and **See all members**) and the five tags trending, each card left out while empty or when it cannot be read. From
1,100 pixels the left column goes (the reader's page then heads the feed's right column); below, the page is one column,
the right column under the content, and beside the feed the reader's page a one-line strip above the posts (their name,
then **My posts**, **Saved** and **Drafts** as chips), the members to follow a strip too. Posts show their
author's avatar (their photo, else their initials on a color their handle keeps) and how long ago they were posted,
the full date on hover. On a phone, a one-line **What's new?** and a floating button open the composer full screen.
**Network** in the menu (`/network`) is the home feed: a post of up to 3,000 characters, paragraphs kept, where
`@handle` links to the member's page and `#tag` names a skill or a city (typing either lists, under the text, the
members whose handle or name starts with what follows, those followed first, or the tags in use, the most used first;
the arrows move through them and Enter or Tab writes the one chosen), opening the tag's page
(`/network/tags/<tag>`): the posts naming it, the members whose cards show the skill, the offer feed's five newest open
missions naming it (while the feed is on, with a link to them all), and **Follow the tag**. The feed
then holds the reader's posts, those of the members they follow and those naming a tag they follow (listed above
it), the newest first, 20 at a time, the next page coming as the reader nears the end (or with **Show more**), but
those of members muted or blocked either way, or away from the network. Every minute, while the page is seen, the
feed asks whether posts by others reached it since its newest one; a **1 new post** pill then floats over the feed
and reads it again from the top. **Trending this week**, beside the feed (a strip above the posts on a phone), ranks
the 8 tags most named in the last seven days by the posts the reader can read, each with how many posts named it and
opening its page. **Keep as draft** keeps the text
for later, and with a time (a minute to 30 days ahead) **Schedule** publishes it on its own within a minute of that
time; **Drafts**, a tab of the reader's own page, lists them, the scheduled first, each to publish now or delete (50 at
most). A member's page shows their posts too. Its author **edits** a post in the 15 minutes after posting it; it then reads **edited**, which opens its earlier
texts. **Save** keeps a post in the reader's private **Saved** list, a tab of their own page, the latest saved first and
filtered by the tags of the posts saved; a post taken off, deleted, from a member blocked either way or from a private
community the reader left leaves it.
**Send**, under a post, sends it in a message, as on LinkedIn: to up to ten of the reader's open conversations (with a
member or a group) or members they can write to (a conversation opening with each), with a word if wanted (each choice
reached is unticked, so when one fails, sending again reaches only the others); the message
carries the post's link, which the conversation shows as the post's card (its author and first words, opening it; "This
post is no longer available" once out of the reader's reach). **Repost** shares a post with an optional comment, the original shown inside it (a repost of a repost reposts the
original; once the original is gone or out of reach, the repost says so); a post's author turns its reposts off.
**For you**, the feed's second tab, gathers the posts of the last 30 days from every member the reader can read (but
their own and those muted), ranked by what they share with the reader (3 points a tag they follow, 2 a tag among the
skills their card shows, 2 the author in their city) and by the members who reacted to them (1 each, 5 at most), the
whole divided by 1 plus a third of the post's age in days. **Not interested**, in a For you post's menu, hides it there for good (Undo brings it back) and counts against what is like it: 2 points off the author's other posts for each of theirs set aside (6 at most) and 1 off each tag it names for each post set aside naming it (3 at most a tag), from the reader's last 200 set aside. **Missions**, the third tab, is the job board of the network:
every **Mission to pass on** the reader can read, from all members and not only those followed (but their own, and those
of members muted, blocked either way or away from the network), the newest first, 20 at a time
(`GET /api/network/feed/missions`); each card has **Add to my pipeline**, which turns it into an opportunity (below).
Its filters narrow them (among the latest 500): a skill or role, a city, a daily rate the mission reaches, a start no later
than a day, at least 2, 3 or 5 remote days a week, and **Hide those in my pipeline** (`skill=`, `city=`, `rate=`,
`before=`, `remote=`, `hideTaken=true`). When a mission is passed on, the members whose card shows one of the skills it asks
(and its city, unless it is fully remote) are told, 200 at most, never its author (**A mission matching my card**, turned
off or emailed in **Profile → Network**). After the members' missions, once their list ends, and while the offer feed is
on, **On the job boards, for your profile** shows the five collected offers matching the reader's profile best (the
skill filtered, when one is), each marked **Job board · <site>** and opening the offer, which adds it to the pipeline,
with a link to all of them in **Offers**: the members' missions come first. Each mission shows how it fits the reader's
profile, scored as the feed's offers are (`NetworkMissionMatchService`: its role and stack for the skills, its daily rate
against the target, fully remote at 5 remote days or its city located against the profile's, its start against the
availability, with the profile's weights; `GET /api/network/feed/missions/matches?ids=`, by post id), green from 60 and
amber from 35; **Best match first** (`bestMatch=true`) ranks the latest 500 by that score, the newest first among equals.
A mission's city is read from the places already located (`GeoLocator.cachedCities`), so scoring waits on no geocoding: a
city never located yet is located in the background, and counts toward the place from the next time.

A tag's page lists its posts **Newest** or **Most liked** (whatever the reaction) first. **Like** a post, once, or no
longer; a hover, a long press or the up arrow on **Like** offers the other reactions
(❤️ Like, 👏 Bravo, 😄 Funny, 🤝 Support, 😮 Wow), a member keeping one, the latest. The counts line shows the most
frequent reactions and how many there are, opening who reacted (but members blocked either way). A like, a reaction
and **Save** show at once, coming back if the server refuses. (A third action, **Useful**, said much what Like and its
reactions say, and Save keeps a post for oneself: it was taken out on 2026-11-17, with what members had marked.) A member
deletes their own posts, their likes and comments going with them, and they are part of the data export.

A post is of a kind, chosen in the composer, each with its card: a plain **Post**, a **Mission to pass on** (its role,
required, and the daily rate range, city, remote days a week, start, skills and, only if the author names it, the
client), **Available** (the start, required, the rate range and skills), a **Question**, whose author marks one reply as
**the answer** (the question then reads **Answered**), a **Retour d'expérience**, or a **Poll**: two to four choices,
open one to seven days, each member voting once and changing their vote while it is open, and seeing the shares once
they voted, it closed or it is theirs. A post the spam score held is
published as a plain post; drafts are plain posts. **Add to my pipeline** on another member's mission creates the
opportunity at Contact, filled from its facts (role, rate, remote days, start, place, skills, the post's text), its
client the one named or else the workspace's **Client confidentiel**, its source **Indezy @author**; telling the author
or not. Its author sees how many members took it, and who among those who chose to tell. **Share to the network**, on an
offer's page and on a declined opportunity's page, opens the feed with such a mission filled in from it (an offer's link
included), its publisher or client left out, to read again before publishing; on a won opportunity, it shares the
**Mission signed** milestone, its role only. The dashboard shares the average rate obtained against the objective and the
last 90 days' trends, and the yearly review shares **A year of freelancing** (missions, days worked and the skills most
asked for as tags), never a client nor the revenue.

A post's first link, and a message's, shows as a card under its text (the site, the page's title and description, opening the page
apart), read once in the background after the post or the message goes out (again when its link changes, never for a
deleted message), never an image, so readers load nothing from the linked
site; a page out of reach leaves no card.

A post, and a message, carries up to four **images** and three **documents** (PDF, slides or spreadsheets: pptx, xlsx,
docx and their OpenDocument forms; 50 MB each, 60 files a day), added from the composer and uploaded at once. Each image
needs a description (its alternative text) before the post goes; it is made anew, upright as the camera said, at most
2048 pixels on its longest side, so that nothing the file carried beside its pixels (place, camera, date) is kept.
Images show as a grid (one wide, two side by side, three with one tall, four in a square), each opening at full size; a
document shows as a card with its name, type, size and, for a PDF, its first page and number of pages. A document whose
text names one of the workspace's clients, ESNs or contacts says so in the composer, to remove it or **keep it**. Files
of a deleted post or message go with it; those added but never sent are dropped after a day. The **Saved** list shows
the documents of the saved posts alone with **Documents**.

**Comments** open under a post: comments and, under each, replies (one level), the oldest first. Each writer deletes
their own comment, its replies going with it. The post's author **pins** one comment on top, **hides** one (then only
the author sees it, marked hidden) or **closes** the comments, after which none is added. A member likes a comment, once,
its count shown under it. Comments between members who block each other, and those of members away from the network, are not shown.

**Messages** (`/network/messages`, from the network's navigation, counted with the notifications on **Network** in the
menu) holds one-to-one conversations and groups. Messages are open between two members once either follows the other
(a follow accepted; a request waiting does not count). **New message** picks one member among those the reader follows
or who follow them and opens their conversation (a new one if none); **Message** on a member's page, or on their tile in
**Members**, does the same. **Message** on the page of a member neither follows sends a **message request**: one message,
then it waits (**Your message request waits for Léo's answer.**). The recipient finds it under **Requests** in Messages,
with how many wait, out of their conversations and unread count; they read it and **Accept** (both write since, as
members who follow each other do) or **Decline** (it leaves their list, its sender untold, who writes no more). Profile →
Network → **Receive message requests** turns them off, a member then writable only by those they follow or who follow
them; a member sends 10 requests a day at most and starts 20 new conversations or groups a day at most, the app saying so
when the day's are used (not as a failure). **New group** names a group and gathers up to 19 of those members, for a collective or a
mission team: every member writes in it, each message showing who wrote it; its creator renames it and adds members, and
anyone leaves it, reading it no more. Once neither follows the other any more, either blocks the other or one leaves the
network, the past stays readable but no new message goes, the conversation saying why. The list shows each conversation's latest message and how many are unread, the
latest first. New messages, reactions and reads reach the list, the open conversation and the counts on **Network** as
they happen; while that stream is closed (it opens again by itself), the list is read again every 30 seconds and an
open conversation every 10. Between two members, **Seen** shows under the latest of the reader's messages the other
read, and "Léo is typing…" while they write; **Profile → Network** turns each off, both ways (off, the member no longer
sees it from others either). As before a post, the workspace's client, ESN and contact names in a message are pointed
out before it goes. In a conversation, Enter sends and Shift+Enter starts a new line; a
message is replied to (quoting it; on a touch screen, by swiping it to the right), reacted to with one of the five reactions, and edited or deleted for both by its
sender within 15 minutes (past them, both are refused with 409 and the conversation says so, an edit's text left in the
field to send anew). The briefcase beside the field shares one of the reader's opportunities as a card (role, daily
rate, city, start, remote days, stack, never the client); its recipient **Adds it to their pipeline** in one click, at
**Contact** with a confidential client and the sender as its source (who referred it), the card then linking to it.
A message being written stays with its conversation while the app is open (`MessageDraftsService`): opening another one
shows that one's, coming back finds it, and it is never sent to the other person.

**The messenger corner**, as on LinkedIn or Facebook: on every page of the app but Messages itself, on a screen wide
enough for the menu to stay (1,024 pixels), a **Messaging** bar rests at the bottom right with how many conversations are
unread (the muted aside). It unfolds the conversations, the latest first, each with its last message and a green dot on
the members **online** now; one opens as a small chat window beside the bar (three at most on a wide screen, fewer on a
narrower one, the oldest closing first), to read and answer without leaving the page, folded to its head or closed with
×, **Open in full** going to its Messages page. The corner follows the live stream and reads itself again every 30 seconds.
A member is online while their app is open (its live stream marks them seen at each heartbeat, whichever server holds it),
and reads as offline about a minute after it closes. Who is online shows only in a conversation between two, and only
between members who both show it: **Show when I am online, and see who is**, in **Profile → Network** beside read receipts
and typing, turns it off both ways.

**Mute** keeps a conversation out of the unread count; **Archive** moves it to **Archived**
until a new message comes. **Search messages**, above the list, finds the reader's messages holding what is typed (two
characters or more, case aside), the latest first, each opening its conversation. Another member's message is
reported like a post (**Report**, with a reason): its text goes to the moderators, who can remove it for both sides.
Messages still unread an hour after they came are emailed: one email for all the reader's conversations, at most every
three hours, saying who wrote and how many messages, never their text; a muted conversation sends none, and the email's
one-click unsubscribe, like **Profile → Notifications**, stops them. **Download as PDF**, in a conversation's menu, gives the whole conversation (each message with its sender and time, the
message it replies to, edited or deleted) in the page's language. The account export includes the messages sent.

**Notifications** (`/network/notifications`, counted on **Network** in the menu as they come, or every minute while the
stream is closed) tell a
member who followed them, liked, commented or reposted their post, liked or replied to their comment or mentioned them by
`@handle`, grouped as they read ("Léo and 2 others liked your post", with the post's first words), the newest first, under
**Today**, **This week** and **Earlier**; unread ones are tinted with a dot, and each opens the post, or the member for a
follow. Opening the page marks them read. A menu on the left (chips above the list below 1,440 pixels) shows them **All**
or only the **Unread** ones (those unread when the page opened), the **Mentions**, the **Comments and replies**, the
**Reactions and reposts**, the **Follows** or the moderators' word, each with how many it holds, and links to
**Notification settings** (`/profile?tab=network`, the profile opening on its Network tab). **Mark all as read** takes the tints and
dots off at once; each notification's menu **deletes** it (its group: those of its kind about the same post, or about
none, `DELETE /api/network/notifications?type=&postId=`) or **turns its kind off**, as Profile → Network would (no more of
them, in the app nor by email; the moderators' word cannot be turned off). **Profile → Network** sends each kind nowhere, to the app (the default) or by
email too: an hour after a notification of a kind chosen for email is still unread, one email groups all those still
unread (at most one every three hours, names and the post's first words, never a comment's text), with a one-click
unsubscribe that stops every kind.

A post has its own page, `/network/posts/<id>`, with its comments open: its time on the card opens it, **Copy link** in
its menu copies its address, and a notification or the global search lead there. The page says the post is gone when
it was deleted, its author left, or the reader may not read it. A follow, a like (of a post, or of a comment under it) and a repost are told once per member, however often they are
undone; nothing comes from a member either one blocks, and **Profile → Network** turns each kind off.

**Members to follow**, above the feed, are up to ten members each with its reason: one of the reader's Indezy contacts
(matched on the email the member signs in with, the contact never told), followed by members the reader follows ("Followed by Léo and 2 other members you follow"), sharing skills with the reader's card ("Also on Kafka"),
or in the same city, the strongest first, on what the cards show only; following one reads the feed again. A member who
turns on **Suggest members who went through the same ESNs** (Profile → Network) also sees those who turned it on too and
had an opportunity with one of their ESNs ("Also through Acme Conseil", matched by SIREN, else by name).

Before a post or a comment goes out, the names of the workspace's clients, ESNs and contacts found in its text (accents
and case aside, as whole words) are listed: **Anonymize** replaces each ("un client à Paris", "une ESN", "un contact")
and leaves the text to read again before publishing, **Publish anyway** publishes it as written. The check only reads
the workspace; nothing of it is published or kept.

**Private card** (Profile → Network) makes a member approve who follows them: **Follow** on their page reads **Ask to
follow** and sends a request, told to them and listed under **Requests to follow** to **Approve** (the member then
follows, and is told) or **Decline** (untold); **Request sent** withdraws it. The card stays visible to members, but its
posts reach only its followers. Turning the card public again approves every request waiting.

**Report** (a post's, comment's, message's, or company review's menu, or a member's page) sends it to the moderators with a reason (spam,
harassment, hate, misleading, confidential information, impersonation, something else) and, if wanted, a few words,
once while the report is open; the member reported is not told who reported them. In **Admin → Moderation** an
administrator reads the open reports, the oldest first, with the text as it read and how many reports name the same
target, and **dismisses**, **warns**, **removes** the post or the comment, **suspends** (1 to 90 days, 7 by default:
all network write actions — posting, commenting, reposting, following/unfollowing/blocking, messaging, communities, meetups, ideas, bookmarks, company watches, deletions, analytics impressions, and reporting — are refused meanwhile) or **bans** (the membership ends and the account
cannot join again). The decision falls on every open report of the same target; the author is told of a warning, a
removal or a suspension, and each reporter whether the moderators acted, in their notifications. Decided reports stay,
with the moderator's note, under **Latest decisions**, and a sanction is in the account's activity log. A post or a
comment that looks like spam (see [Security](./security.md#member-network)) is held instead of published, its author
told so; **Moderation** lists what is held, with why, to **Publish** as its author's or **Reject**.

Every page of the network opens with the same bar, staying at the top as the page scrolls: the network's **search**,
then its sections as a row of tabs, **Home**, **Messages** (with how many are unread), **Members**, **Communities** and **Notifications**
(with how many are unread), the one open marked, so that any section is one click away; on a phone the search takes the
whole row and the five tabs share the one under it as icons with their counts, the open one named too. The reader's own
page, with their saved posts and drafts, is the card on the left.

The **search** suggests, from two characters typed, up to five members and up to five tags in use, each opening its page,
then **See all results**: a member is found when every word typed starts their handle, their first or last name (a word
of it, for a compound name: "bob mar" finds Bob Martin), one of their card's skills or its city, or is in its headline,
accents and case aside, on what their card shows only; a tag when it starts with the one word typed. `@` looks for members
only, `#` for tags only. **Enter**, or **See all results**, opens the results (`/network/search?q=`): **All** shows the
first three members found (those named by their name first, the whole name before a word of it, then those the reader
follows, then by last name; with their headline, city and first skills, **Followed by 3 members you follow** when
some do, and **Follow**, **Ask to follow** a private card
or **Following**), the tags, and the first three posts holding what was typed (case and accents aside: "developpeur" finds "Développeur", the newest first, from every
member the reader can read, their own included, but those muted or blocked either way and the private cards they do not
follow); **Members**, **Posts** and **Tags** show each kind alone, 20 at a time, the tab kept in the address
(`?tab=`). **Members** narrows the members found by availability (available, open to offers, on a mission), remote work and a city, and **Posts** the posts by kind, to the last 7 or 30 days, or to the members followed, as chips kept in the address with **Clear filters**. The empty field offers the last five searches made on the device (kept in the browser only), with **Clear recent searches**. The server searches members with `GET /api/network/search/members?q=&page=&city=&availability=&remote=` and posts with
`GET /api/network/search/posts?q=&page=&kind=&days=&followed=` (nothing under two characters; `%` and `_` searched as written). Mentions in the
composer match names the same way, every word typed.

A post's, a tag's or a member's page puts **Back** before the
search: to the page the reader came from within the app, or to the feed when they opened it first, from a link or a
bookmark.

**Communities** (`/network/communities`, a tab of the network's bar) gather members around a stack, a city or a trade:
listed with those the reader is in first, then the largest, found by name, each joined in a click. **Create a community**
names one (60 characters, a description of 500 if wanted; ten at most a member), at an address made from its name
(`/network/communities/kafka-a-lyon`). A community's page shows its name, description, members and moderators, **Join** /
**Leave**, and its feed: its members post in it from its composer (a spam score holding a post as anywhere else), every
member reads it (those muted or blocked either way aside). Its creator moderates it and names co-moderators among its
members; moderators edit its name and description, **remove** a post from it (deleting it) and **remove** a member (who
cannot join again; a co-moderator only by the creator, never the creator); when its last moderator leaves, its earliest
member moderates it. The administrators have the creator's hand in every community, the last word, as decided in
TODO.md (**Member network audience**); deleting a community (its creator or an administrator) keeps its posts as plain
posts. A community is open, or **private** (chosen when creating it, or changed by its moderators): a private one is
joined on request (**Ask to join**, **Withdraw the request**), its moderators told and answering in a **Requests** tab
(the member let in is told, one declined is not), and only its members (and the administrators) read its posts, anywhere:
its feed, the home feed, a member's page, the search, a post's own page; opened again, every request waiting is let in.
A community's posts reach its members' home feed, and every post posted in a community names it beside its time
(opening it), but in its own feed. Its members are told of each post in it (**Profile → Network** turns it off, like any
kind), its moderators of a request to join, a member of being let in or named a moderator, each notification naming the
community and leading to the post or to the community. Reports of its posts reach the administrators' moderation queue as any post's do
(`/api/network/communities`, `/<slug>`, `/<slug>/membership`, `/<slug>/posts`, `/<slug>/members`, `/<slug>/moderators/<handle>`,
`/<slug>/requests/<handle>`).

**Events** (`/network/events`, from **Events** on the reader's card) are the members' meetups in a place and webinars
online. A member organizes one (5 a day at most) with a title, when it starts and ends (two hours when no end is given,
Paris time), its address or its link to join, its tags and a description, and goes to it. The list shows the coming
events the soonest first (**Upcoming**), those the reader answered (**My answers**) and those they organize, past ones
too (**Organized by me**), found by words or by a tag (`?tag=`); each card gives the date, the time, the place or
**Online**, the tags, the organizer and how many go, with **Going** and **Interested** answered in a click (again to take
it back). An event's page (`/network/events/<id>`) adds its description, the link to join or its page, who goes and who
is interested, and **Add to my calendar**: an .ics file any calendar reads, its times in UTC. Its organizer (or an
administrator) changes it until it ends (a new time reminds again) and cancels it; those who answered are reminded the
day before (**Tomorrow: an event you answered**) and told when it is cancelled, two notification kinds of their own that
Profile → Network turns off or emails. A tag's page lists the three next events naming it, with a link to all of them.
A cancelled or past event takes no answer; an event whose organizer left or with whom either blocks the other is not
found (`/api/network/events`, `/<id>`, `/<id>/attendance?status=`, `/<id>/attendees`, `/<id>/ics`).

**Invite to the network**, on a contact's page in Contacts, emails a contact with an address an invitation from the
member, in the member's language, once per contact, after a confirmation (20 a day at most). The button gives way to
**Invited on <date>**, to **Their page on the network** once the contact is a member, or to **Does not want to be
invited** for an address that declined. The email's link opens a page without an account (`/network-invitation#<token>`)
saying who invites, with **Create my account** and **Never invite me again**, also the email's one-click unsubscribe:
no member invites that address again. The address is kept only as its SHA-256; when the person joins the network, each
member who invited them is told (**joined the network from your invitation**), and they are suggested to each other as
**In your contacts** (`/api/network/invitations/contacts/<id>`, `/api/public/network-invitations` with the link's token in the
`X-Invitation-Token` header, never in an address; `/<token>/decline` stays for the email's one-click unsubscribe).

**Ideas for Indezy** (`/network/ideas`, from **Ideas** on the reader's card) is the ideas board: members suggest what
they miss in Indezy (a sentence of 5 to 120 characters and an optional detail, 5 a day at most), their own support
counted, and support the ideas they want, once each, taking it back at will. While an idea is written, the three most
supported ideas sharing its words show under it, to support them rather than repeat them. The board lists the most
supported first or the newest, narrowed by status (Open, Planned, In progress, Shipped, Not planned) or by words of the
title or detail, 20 at a time; each idea shows its number, its supporters, its status, the administrators' word, and
who suggested it (a former member once their account is deleted, the idea staying). Its author changes an open idea,
and deletes it while no one else supports it. The administrators answer each idea with a status and a word, merge a
duplicate into the idea it repeats by that idea's number (its supporters moved there, counted once) and delete any;
those who support an idea are told when its status changes or it is merged (**An idea you support is now: Planned**, a
notification of its own kind, which Profile → Network turns off or emails like the others). An idea's address
(`/network/ideas/<number>`) shows it above the board, a merged one with a link to the idea kept. A shipped, declined or
merged idea takes no more support (`/api/network/ideas`, `/<id>`, `/<id>/vote`, `/<id>/status`, `/<id>/merge?into=`).

**Members** on the feed (`/network/members`) has five tabs, the one open kept in the address (`?tab=`). **All members**
is the member directory: the members found by a skill and a city typed in its search bar, an availability and remote
work picked as chips, 20 a page by last name, as a grid of tiles (the member's color, avatar, headline, city,
availability and first three skills), each opening the member's page and with its own **Follow** (or **Ask to follow** a
private card, **Request sent**, **Following**). It searches what each card shows only, so a hidden skill or city is never
found, and leaves out the viewer and any member either one blocks. **Following** and **Followers** list the reader's
follows and followers as the same tiles, **Requests received** the requests to follow their private card (counted on the
tab) with **Approve** and **Decline**, and **Requests sent** those they wait an answer for, withdrawn from the tile
(`GET /api/network/follow-requests/sent`). Following goes one way, as on Instagram: there are no friends, and a follow
counts once accepted (at once for a public card). A tile shows **Message** once either follows the other.

### Client And ESN Reviews

A client's page shows **Reviews by members** to the network's members (`GET /api/network/reviews/client/{clientId}`),
keeping **Mission reviews** (`MISSION`, requiring a won mission) and **Interview & Process reviews** (`INTERVIEW`,
unlocked once an opportunity reaches `INTERVIEW`, `OFFER`, or `WON`, or closes as `LOST`/`WITHDRAWN` with at least one
logged interview step or exchange) cleanly separated in both UI and averages.

- **Differentiated rating axes**: Mission reviews score payment, hiring process, and rate honesty (1–5), plus
  **Would work with again?** (recommendation %), optional End-Client axes (engineering culture, tech stack & autonomy,
  remote reality, renewal friendliness), and optional ESN axes (margin transparency, CRA/invoicing smoothness, account
  manager responsiveness, contract fairness). Interview reviews score process speed, communication & feedback, rate
  transparency, and technical relevance (1–5) plus structured process signal tags (`GHOSTING`, `RATE_BAIT_AND_SWITCH`,
  `PHANTOM_MISSION`, `EXCESSIVE_STEPS`, `FAST_AND_RESPECTFUL`, `CLEAR_TECHNICAL_FIT`).
- **Structured content & verification badges**: optional Pros, Cons, Advice to freelancers, mission year/quarter,
  pricing kind, work mode, and anonymous TJM bracket (aggregated and shown only once ≥ 5 freelancers report one).
  Auto-derived **Verified Indezy Billing** (author has ≥ 1 validated CRA or paid invoice with that company) and
  **Verified SIRET** badges establish trust without ever leaking the author's identity.
- **Helpful votes, filtering, 12-month trend & contextual nudges**: members can upvote helpful reviews
  (`POST /api/network/reviews/{reviewId}/helpful`), filter by track (`ALL`/`MISSION`/`INTERVIEW`) or verified billing
  only, sort by `NEWEST`, `HELPFUL`, `HIGHEST`, or `LOWEST`, view a 12-month reputation trend (`IMPROVING`/`STABLE`/
  `DECLINING`), and receive dismissible contextual review nudges (`GET /api/network/reviews/nudges`, inline on client
  pages and inside the Intercontrat Countdown Playbook).
- Reviews of members who each keep the company as their own client meet by its SIREN, else by its name folded (case,
  accents and punctuation aside). Each member may maintain up to one review per track (`PUT /api/network/reviews/client/{clientId}`
  and `DELETE /api/network/reviews/client/{clientId}?track=MISSION|INTERVIEW`), and every review + helpful vote is
  included in GDPR export and account purge.
- **External Public Benchmarks (Dual-Lens, strictly separate from Indezy reviews)**: beside member reviews on a client's
  page (`GET /api/clients/{id}/external-benchmarks`), Indezy displays a clearly separated **Salaried / market lens** card
  combining keyless French public open data (INSEE Sirene headcount bracket, creation date, NAF, collective bargaining
  IDCC such as Syntec 1486, ESS / *Société à mission* flags, and Egapro gender-equality index `/100`), pre-filled
  external deep links (Glassdoor, Welcome to the Jungle, ChooseMyCompany, LinkedIn, Pappers, Annuaire des Entreprises),
  and an optional private **Glassdoor snapshot** (`PUT`/`DELETE /api/clients/{id}/external-benchmarks/snapshot`) that
  can be captured in 1 click from the browser extension (`indezy-web/extension/glassdoor.js`) or entered manually and is
  included in GDPR export and account purge. When ≥ 3 Indezy Mission reviews and a Glassdoor snapshot both exist, a
  **CDI vs. Freelance Reality Gap** banner highlights divergence without ever blending the two scores.
- **360° Company & ESN Reputation Hub (`/network/companies` & `/network/companies/:companyKey`)**: searchable directory
  combining community reviews, ADR 0016 ESN scorecards (≥ 5 freelancers), and live INSEE Sirene search (even before
  a company is in the user's CRM), with **Community Leaderboards & Red-Flag Radar** (fastest-paying ESNs, top-rated
  end clients, most transparent ESNs, interview red-flag watchlist), dual-lens 360° profiles, 1-click **Add to my CRM**
  (`POST /api/network/companies/add-to-crm`), cached cross-app reputation chips (`CompanyReputationBadgeComponent`) on
  offer cards, offer pages, publisher headers, ESN duplicate-offer comparison tables, and opportunity detail headers,
  and automatic surfacing of anonymous peer interview feedback and red-flag tags inside the **Live Interview Cheat Sheet**
  (`/projects/:id/interview-prep/:stepId`).
- **AI Reputation Copilot, Watchlist Alerts & Side-by-Side Decision Comparator**:
  - **AI Consensus Brief (`POST /api/network/companies/{companyKey}/ai-summary`, `AiFeature.COMPANY_REPUTATION_SUMMARY`)**:
    when a company has ≥ 3 Indezy reviews, generates a cached structured brief (*Top Strengths*, *Recurring Watch-Outs*,
    *CDI vs. Freelance Takeaway*, and *3 Targeted Interview Questions*) with a deterministic non-AI fallback.
  - **Defamation-Safe Review Polish (`POST /api/network/reviews/client/{clientId}/polish`, `AiFeature.REVIEW_POLISH`)**:
    1-click **Rewrite factually** action in the review editor that strips contact names, emails, phones, URLs, and
    defamation-risk accusations (*loi du 29 juillet 1881*) while preserving the freelancer's honest experience.
  - **Company Watchlist & Alerts (`GET`/`POST /api/network/companies/watchlist`, `DELETE /api/network/companies/watchlist/{companyKey}`, `company_watches`)**: watch
    target companies or ESNs to receive `WATCHED_COMPANY_REVIEW` in-app alerts when new community reviews are published
    (included in GDPR export and account purge).
  - **Side-by-Side Opportunity Decision Comparator (`OpportunityCompareDialogComponent`)**: select 2–3 opportunities in
    the Pipeline or Kanban selection bar to compare TJM, Effective Net TJM (after commute), Indezy Freelancer Rating,
    Verified Payment Delay, ESN Margin Range, BODACC Health, and private External Glassdoor Snapshot in one matrix.

A review is held for the administrators instead of shown when it looks like spam, an insult or personal data
(`NetworkReviewFilter` applied across summary, Pros, Cons, and Advice): a link, an email address, a phone number, the
name of one of the author's contacts at the company, an insult or slur, an accusation of an offence ("escroc", "arnaque",
"scam": a fact for a court, a defamation risk for a review), the same text as another of the author's reviews, or mostly
capitals. The author is told it waits (`REVIEW_HELD`), and their review's card says why ("It holds a phone number:
rewritten without, it is shown once sent"), and so is each administrator (`REVIEW_PENDING`). **Admin → Moderation**
lists the held reviews with their reasons: the administrator edits out what should not show and publishes, or rejects,
the author told either way (`REVIEW_PUBLISHED`, `REVIEW_REJECTED`). A reported review is decided like a post; removed,
it is no longer shown and cannot be written again for that company.

**Admin → Moderation** opens on the reports of the last 90 days at a glance (`GET /api/admin/network/reports/dashboard`,
`days` from 1 to 365): how many, how many still open and since when (under a day, under a week, longer), by reason,
by what they target, and the ten companies whose reviews were reported most, with their open and total reports.

### Rate Benchmark

Beside the feed, **Daily rates in the network** gives the median daily rate of a skill and the middle half (25th to 75th
percentile), for a seniority and a region or all of them, from the won missions of the members who share their rates
(**Profile → Privacy → Share my rates with the benchmark**, off by default). Each freelancer counts once per skill (their
latest won mission naming it in the last two years); a figure shows only when five freelancers or more back it, otherwise
the card says how many do. Seniority comes from the years the profile gives for the skill, the region from the mission
(remote, Île-de-France or the other regions). The figures are worked out again every 10 minutes at most (a mission just won
shows within 10 minutes); turning sharing off takes the member's rates out at once. See [ADR 0014](./adr/0014-aggregated-market-data.md).

### Web Push

**Profile → Notifications → Notifications on this device** turns on push in the browser it is in, once the browser
allows notifications: the network's notifications ("You have a new notification on the network") and new messages of
conversations not muted reach the device even with Indezy closed, in the account's language, a click opening the
notifications or the conversation. So do an interview planned within the hour ("Interview at 14:00", its step, role and
client, opening the opportunity; Paris time, checked every 5 minutes) and, on weekday mornings at 9:07, the follow-ups
due ("3 contacts wait for your follow-up", opening the dashboard); each is claimed in the database first
(`interview_steps.reminder_pushed_at`, `users.follow_ups_pushed_on`), so several replicas push it once. Every hour from 8:13 to
20:13, the saved searches' new offers are pushed too when there are more than the account was last told of ("6 new
offers for your saved searches", opening the feed; `users.offers_pushed_total`, claimed the same way; fewer, once the
searches are opened, are only noted). Once push is on, each of the eight categories (network notifications, new messages,
interviews, follow-ups due, new offers, bookings, activity reports, and invoices) is turned on or off for the
account, saved at once and true in every browser it uses (`GET`/`PUT /api/push/events`, `users.push_events_off`); all are
on until turned off. Each browser keeps its own subscription (ten per account at most: an eleventh, new or signed in until then to another
account, is refused with 409, the switch saying so and turning the browser's subscription back off), sent to the
server (`POST /api/push/subscriptions`, `/remove`) and dropped once its push service no longer knows it. Registered
devices can be listed, revoked, or checked with a test push (`GET /api/push/subscriptions`,
`DELETE /api/push/subscriptions/{id}`, `POST /api/push/test`, also aliased under `/api/users/push/*`). Pushes are
encrypted for the browser (RFC 8291) and signed with Indezy's VAPID key (RFC 8292); only the push services of the major
browsers are accepted as endpoints. Without the server's VAPID keys ([Deployment](./deployment.md#web-push-keys)),
the switch says push is not available yet.

### AI Features

Claude helps where typing is slow ([ADR 0015](./adr/0015-ai-provider.md)); what it writes is shown to check and change,
never saved or sent on its own:

- **Fill in from a pasted posting (AI)** on a new opportunity (`POST /api/ai/posting`, 20,000 characters at most): the
  role, the company (an ESN's end client when it names one), the rate, the stack, the place, the work mode and remote
  days, the start date and the duration, nothing it does not state; the posting becomes the description, the client and
  a **Job posting** source are created on saving when the workspace has none of that name. **From a PDF** puts the text
  of a posting saved as a PDF in the box to check first (`POST /api/ai/posting/pdf`, no AI: 5 MB and the first 10 pages
  at most, lines kept, cut at 20,000 characters and said so); a protected PDF, a scanned one without text or another
  file is refused, saying which.
- **Suggest a rate (AI)** under the daily rate of the opportunity form (`POST /api/ai/rate`): the daily rate to ask, the
  range a client would accept and up to three reasons, from what the form says (role, stack, work mode and remote days,
  place, duration, description), the profile's skills and years, target rate and town, and the feed's median for the main
  skill, shown beside it; **Use** puts the rate in the field. The rate is kept between 100 and 3,000 euros, its range
  around it.
- **Prepare the interview (AI)** on an opportunity (`POST /api/ai/interview/{projectId}`): up to six technical and six
  behavioural questions it will likely ask, each with a hint drawn from the profile, a two-minute pitch for this mission
  to copy, and up to six questions to ask, from the opportunity, its steps so far (with their notes), the profile and
  what the [company health check](#company-health-check) says of the client and the ESN when they have a SIREN (in
  business, closed, or under proceedings since a date, which brings questions on the mission's stability and how
  invoices are paid); **Keep as a note** puts it in the journal as Markdown. A mock interview is a conversation in **Ask the AI about this
  opportunity**.
- **Debrief the interview (AI)** on an opportunity (`POST /api/ai/interview/{projectId}/debrief`, the debrief of 4,000
  characters at most, typed or dictated as the journal's note is, never kept by Indezy unless kept as a note): the outcome it most likely points to (another
  interview coming, an offer coming, turned down, or waiting), the next round named when one was announced, with **Add it
  as a step to plan** (an Interview step To plan), up to six next steps, and a short thank-you message with its subject
  to copy or to write as the opportunity's email (**Write the email**: the opportunity's **Write an email** opened on it as
  **This message**, for a contact of the client or the ESN, the mail app or **Send from Indezy**), and the opportunity moved in one click to the stage the outcome points to (Interview for another round from
  Contact, Offer from Contact or Interview, Abandoned by the recruiter when turned down, with the
  reason the debrief gives: rate too low, position filled, profile mismatch, client canceled, or other); **Keep as a note** puts the
  debrief and all this in the journal, the next steps as a checklist.
- **Prepare the negotiation (AI)** on an opportunity (`POST /api/ai/negotiation/{projectId}`): a counter-offer, the rate
  below which to walk away (never above the counter-offer), a strategy and up to five arguments for the call, from the
  rates offered, asked and paid by the client, the profile's target and the feed's median for the main skill; the
  ESN's margin is worked out, not asked, when the client rate is known.
- **Draft a message (AI)** on an opportunity (`POST /api/ai/message`): an application, a follow-up, a thank-you after an
  interview or a decline, in French or English, from the role, the company, the stack, the stage, the description and a
  few words on what to say; the subject and the message are editable and copied in one click.
- **Polish (AI)** in **Write an email** (`POST /api/ai/polish`, 5,000 characters at most): the subject and message with
  their spelling and grammar fixed, or more formal, warmer or shorter, in their own language, every `{{variable}}` kept
  (an answer that drops or adds one is refused, saying so); **Undo** brings back what was there.
- **Weigh this opportunity (AI)** on an opportunity (`POST /api/ai/fit`): a fit score out of 100 and a verdict, what
  fits and what may not, the soft criteria to check (management, team, pace, remote culture), the questions to ask in
  the interview, and what to think of the rate against the profile's target and the feed's market median for its main
  skill, with a rate to ask; from the opportunity, the profile (skills and years, target rate, town, presentation) and
  what matters to the freelancer.
- **Ask the AI about this opportunity**, a card on its page (`GET`/`POST`/`DELETE /api/ai/chat/{projectId}`): a
  conversation for interview preparation, negotiation or a post-mortem, with suggested questions; the opportunity's
  description, notes, steps and latest journal entries are its context, the last 20 turns go back with each question
  (2,000 characters at most), and the history stays with the opportunity, cleared on request, deleted with it and part of
  the data export.
- **Tailored dossier (AI)** on an opportunity's page (`POST /api/ai/dossier/{projectId}/review?language=FR|EN`), reviewed
  block by block before it is rendered (see **Review a rewritten dossier** below; the one-shot PDF stays in the API as
  `POST /api/ai/dossier/{projectId}?layout=NAMED|ANONYMOUS&language=FR|EN`):
  the [dossier de compétences](#dossier-de-compétences) with its summary rewritten for the opportunity, the
  skills it asks for first and the descriptions of the 15 latest missions bringing out what matters for it, in the
  dossier's language. The AI only rewords: a skill it names that the profile lacks is dropped, a mission without a
  description gets none, the summary is cut at 900 characters, and the name, contact details and clients are never sent
  to it. Nothing is kept. The same tailoring works on a [feed offer](#freelance-offer-feed) (see **Prepare my application (AI)**) and,
  from the profile's **Dossier de compétences** menu, **Tailor to a job posting (AI)…** on a posting pasted or read from
  its PDF (`POST /api/ai/dossier/posting/review?language` with its text, 20,000 characters at most, the PDF read by
  `POST /api/ai/posting/pdf` first), nothing added to the pipeline; for the offer, `POST /api/ai/offers/{offerId}/dossier/review`.
  The one-shot PDFs stay in the API (`POST /api/ai/offers/{offerId}/dossier`, `POST /api/ai/dossier/posting`).
- **Review a rewritten dossier**: the tailored dossiers and **Rewrite my CV (AI)** answer the same review, each block (the
  headline, the summary, each mission and past position) before and after; only the blocks the AI changed are shown, the
  words removed struck through and the words added marked (a word diff in the browser). Each block is kept or not,
  edited, **locked** against refinements, or refined in one click (`POST /api/ai/cv/refine`: `SHORTER`, `TECHNICAL`,
  `PLAIN`, `TRANSLATE` into the dossier's language, or `HIGHLIGHT` with what to bring out, 80 characters at most; the
  block 2,000 characters at most), keeping **locked phrases** word for word (10 at most, 200 characters each; only those
  the block holds are sent): when the AI dropped one, the refinement is refused (409) and the block stays as it was. The
  dossier is then rendered with the blocks kept by `POST /api/ai/cv/pdf`, without AI. Beside the blocks:
  - **What it asks for** (tailored dossiers only, in the review's `coverage`): the target's stack and the skills the AI read
    in its text (at most 30, aliases folded through the canonical skill names), each **covered** when the profile lists
    it, **partial** when only a mission's or a position's stack or description names it, or a **gap**, never written in;
  - a **fact check**, in the browser as the blocks are edited: the numbers, acronyms and names a kept block states that
    the profile (its headline, summary, skills, the items' titles, descriptions and stacks) never does;
  - **Ask what's missing (AI)** (`POST /api/ai/cv/questions`, the kept unlocked blocks, 30 at most): one short question
    on each vague block, five at most, that the AI never answers itself; the freelancer's answer (500 characters at most)
    is woven into the block by `POST /api/ai/cv/refine` (`WEAVE` with the `answer`), the locked phrases kept. Past
    positions woven this way are saved back with **Apply to my profile** in the whole-CV rewrite.
- **Rewrite my CV (AI)** at the top of the profile (`POST /api/ai/cv/rewrite`, a positioning of at most 120 characters, a
  style `IMPACT|CONCISE|TECHNICAL|EXECUTIVE` and a language): the whole [dossier de compétences](#dossier-de-compétences)
  rewritten for that positioning, tied to no opportunity: the headline (120 characters at most), the summary (900), the
  order of the skills and the descriptions of the 15 latest missions and past positions, each shown before and after.
  The AI only rewords, as for the tailored dossier: a skill it names that the profile lacks is dropped and the rest follow,
  a mission or position without a description gets none, a summary is never written where the profile has none, and the
  name, contact details, clients and employers are never sent to it. Each block is kept or not and editable, then
  `POST /api/ai/cv/pdf?layout=NAMED|ANONYMOUS&language=FR|EN` renders the dossier with the blocks kept (no AI call), and
  `PUT /api/ai/cv/profile` writes the kept headline, summary and past positions' descriptions to the profile (only the
  member's own positions; won missions keep their opportunity's description). Nothing else is kept.
  With **Bring in details from my kept CV** (`fromFile` in the request; also `fromFile=true` on
  `POST /api/ai/dossier/posting/review`, `POST /api/ai/dossier/{projectId}/review` and
  `POST /api/ai/offers/{offerId}/dossier/review`, the latter two offered in their menus as **In French / In English, with
  details from** the file once one is kept), the [kept CV file](#profile-import)'s text (12,000 characters at most) goes to
  the AI too, with the profile's name and each part of it, its contact details, its clients and employers, and any email
  address, phone number or link taken out first: the AI may bring in what the file states about the same summary,
  missions and positions, nothing else, and the review returns that text (`fileText`) so the fact check counts it as a
  source. A file with no text (a scan) is refused as the profile import refuses it.
- **Reword my Word CV (AI)** in the **Tailored dossier (AI)** menu of an opportunity or a feed offer, beside **Tailor
  to this posting** in **Tailor to a job posting (AI)…** and beside **Rewrite** in **Rewrite my CV (AI)** (for its
  positioning, tied to no opportunity), once the kept CV file is a Word `.docx`
  (`POST /api/ai/kept-cv/projects/{projectId}/review`, `POST /api/ai/kept-cv/offers/{offerId}/review`,
  `POST /api/ai/kept-cv/posting/review` with the posting's text, `POST /api/ai/kept-cv/positioning/review` with the
  positioning, 120 characters at most):
  the file's paragraphs are read in order (`DocxParagraphs`, through a parser refusing any DTD; a text box's paragraphs
  count as their own, Word's copy for its older versions left out), and those of 60 to 2,000 characters without an email
  address, phone number or link (60 at most, 12,000 characters in all) go to the AI with the mission, each name the
  profile holds (the author's name and each part of it, the contact details, the clients and employers) replaced by a
  mark such as `⟦1⟧` that the AI keeps and that is put back after. A rewording that drops or adds a mark, states a number
  its paragraph lacks, holds a contact detail or runs past twice its length is not offered. The review shows each
  paragraph before and after (the words changed marked), kept or not and editable; `POST /api/ai/kept-cv/docx` (no AI)
  then writes the paragraphs kept into the same file, each in its first run (the paragraph's style and that run's
  formatting kept, its other runs emptied, a line break as a break, page breaks left in place), refused (409) when a
  paragraph no longer reads as reviewed, and downloads it as `<name>-tailored.docx`; from a feed offer it goes with the
  application pack as the tailored dossier does.
- **Translate my Word CV (AI)** under **My CV** in the personal information, once the kept CV is a Word `.docx`
  (`POST /api/ai/kept-cv/translate?language=EN|FR`): every paragraph holding a letter, titles and lists too (400 at most,
  24,000 characters in all, the rest left as it is and the review saying so), without an email address, phone number or
  link, goes to the AI to translate, the names masked as for the rewording and checked the same way; reviewed the same
  way and written by `POST /api/ai/kept-cv/docx` into the same file, downloaded as `<name>-en.docx` or `<name>-fr.docx`.
  The CV kept stays as it is.
- **Import my profile → Choose my CV** on the profile's personal information (`POST /api/ai/profile-import`, a PDF, Word `.docx` or `.doc` (its text read with Apache POI) or
  OpenDocument `.odt` of 10 MB at most, its first 20,000 characters read): the name, phone, city, current position and
  company, presentation, links, languages and skills with their years, nothing it does not state. A review shows each
  field found beside the profile's value, ticked when the profile's field is empty and unticked when it differs, the
  skills the profile lacks (case aside, up to the 50-skill limit) and the languages it offers; **Fill in the form** puts
  only what is ticked in the form, adding skills and languages and never removing any, and nothing is saved until the
  profile is. The file is neither kept nor scanned, being only read; a scan without text or another format is refused.
  With a CV file [kept](#profile-import) in the profile, **Read my kept CV again** fetches it (`GET /api/users/cv`) and
  reads it the same way, to pick up the positions, schools, certifications and skills it states that the profile still
  lacks (those it holds marked as there); being kept already, it is not offered to keep again.
- **Search by meaning (AI)** in **Search everything**, offered while the AI is available and two characters or more are
  typed (`POST /api/ai/search`, 300 characters at most): the latest 200 opportunities (role, client, status, stack,
  description, notes and end reason) and 300 journal notes, each cut to 240 characters with an id, go to the AI, which
  answers the ten at most that fit the question by its meaning, each with one sentence saying why; ids it was not given
  are dropped, each kept once. A hit opens its opportunity. Nothing is asked of a workspace without records.
- **Describe my search (AI)** above the offer feed (`POST /api/ai/offer-brief`, 2,000 characters at most): what the
  freelancer looks for in their own words set as the feed's filters (skills, minimum rate, remote days, work modes,
  regions by name, latest start, minimum duration, keywords, and what to avoid as words to leave out), every other filter
  cleared, ready to save as a search.
- **Prepare my application (AI)** on a feed offer's page not yet in the pipeline (`POST /api/ai/offers/{offerId}/pack?channel=ESN_EMAIL|MALT|LINKEDIN`):
  the message in the channel's format (an ESN email with its subject, a Malt proposal, a LinkedIn message cut to 300
  characters), editable and copied, the answers to the usual screening questions (availability, notice, rate, remote)
  and a rate to propose with its reasons, from the offer, the profile, its availability date and the feed's median for
  the offer's first skill. **Tailored dossier (AI)** beside it (`POST /api/ai/offers/{offerId}/dossier?layout=NAMED|ANONYMOUS&language=FR|EN`)
  tailors the dossier to the offer as on an opportunity (its title as the role, its skills as the stack, its
  description), without preparing the pack nor adding the offer to the pipeline. **Add to pipeline with this pack** adds
  the offer as a Contact-stage opportunity, keeps the pack in its journal and the latest dossier tailored to the offer in
  its files and the wording it was downloaded with as the opportunity's first CV version, labelled with the pack's
  channel (each said so when it cannot be kept, the opportunity added all the same), and opens it.
- **Should I apply? (AI)** on a feed offer's page (`GET`/`POST /api/ai/offers/{offerId}/verdict`): one line on whether
  the offer is worth applying to for the profile (skills, target rate, town) and its deal-breakers (on site every day, a
  rate under the target, a permanent job posted as freelance, portage required, a start date passed, required skills the
  profile lacks). When an ESN, a recruiting firm or a platform posted it, it also tells the end client it is likely for
  (**Likely for …**, `likely_client`): the one it names, else a short description from its clues (sector, size, place,
  project, tools), never a company name the offer does not support. The verdict is kept for the workspace so an offer is
  paid once, asked again on request, and dropped every night at 05:20 once the feed removes the offer.
- **Profile → Preferences → AI** (`GET /api/ai/status`, `PUT`/`DELETE /api/ai/key`): whether AI can be used and this
  month's allowance on Indezy's key (10 US dollars a month on the free tier, all accounts together within 100), or the member's own Anthropic key, stored encrypted, with
  Opus, Sonnet or Haiku 5.5 for every task or **Automatic**, which no limit applies to. Automatic, as on Indezy's key,
  puts each task on the cheapest model that does it well: Haiku 5.5 reads postings and receipts and triages offers, Sonnet 5.5 writes
  messages, tailors dossiers and suggests rates, Opus 5.5 weighs opportunities, holds conversations and prepares negotiations and
  interviews; the card lists them. With their own key the member picks any task's model in that list
  (`PUT /api/ai/key/models`, `chosen` in the status), the others keeping the key's model or their own; going back to
  Indezy's key forgets the choices. An allowance used up, Indezy's monthly cap reached, a refusal or a
  key Anthropic refuses are each said as such.

## Projects And Opportunities

**Opportunities** (`/projects`) lists the workspace's opportunities and missions. Beyond the role, stage, description,
tech stack, dates, duration, work mode and remote days, an opportunity holds:

- its **client** (the final client, or the ESN when the final client is unknown, as for offers added from the feed), an
  optional ESN or intermediary, a source and a season;
- the client daily rate, from which the margin is shown, and the asked and offered rates beside the agreed one;
- once refused, optionally why, asked on every move to Abandonné (refused by the recruiter) or Désisté (refused by the
  freelancer);
- **Files** in its **Documents and links** card: PDF, images, Word, OpenDocument or text, up to 50 MB each and 20 per
  opportunity.

Its page changes the stage in place and shows the tech stack as tags with how well they match the profile (a tag can
be renamed across every opportunity), the steps, journal and emails, and once won the activity reports and purchase
orders. **Copy project link** copies an address that opens the page for the owning account only.

Each card of the list, whatever the work mode (remote, hybrid or on site), shows the mission's place (its place of work,
else its client's city) with its distance from the profile's address, and the trip there by car and by public transport
from off-peak to rush hour (`≈ 18 min – 26 min by car · ≈ 42 min – 48 min by transit`), as described under
[Commute-Time Sorting](#commute-time-sorting). The page shows the place under **Mission location**.

The list's filters (words, rate range, work mode, technologies, stage, season, dates, duration, client, **Archive**) and
sort live in the page's address, so a view can be bookmarked or shared. **Export summary** downloads, in the interface's language (in French with semicolons, as a French spreadsheet opens it), the opportunities
starting this year as CSV.

| Stage | Column (French / English) |
| --- | --- |
| `CONTACT` | Contact |
| `INTERVIEW` | Tests & Entretiens / Tests & Interviews |
| `OFFER` | Offre / Offer |
| `LOST` | Abandonné / Abandoned (refused by the recruiter) |
| `WITHDRAWN` | Désisté / Withdrawn (refused by the freelancer) |
| `WON` | Accepté / Accepted |

### Daily Autopilot

**Triage the new offers overnight (autopilot)**, in Profile → Preferences → AI, off by default (`autopilot` in the
preferences), runs every night at 04:10 Paris time (`AutopilotService`): the offers of the feed found in the last day that
match the profile and were not opened yet, the best matches first, get the verdict and deal-breakers **Should I apply?
(AI)** gives (`OfferTriageAiService`, kept per workspace), 10 at most a night, those already triaged skipped, from the
account's AI allowance or its own key, stopping when the allowance is used up (the owner's answer of 2026-11-23: opt-in,
within the allowance). In the morning, **Prepared for you** at the top of the dashboard's offers lists the offers
triaged in the last day (`GET /api/ai/autopilot`), those worth applying to first, five shown, each with its verdict and
deal-breakers and opening its page; it stays away while the autopilot is off or found nothing. The same night, for the
contacts still waiting for an answer about an opportunity (the follow-ups due), the longest waiting first, it drafts a
follow-up (**Draft a message (AI)**'s, `MessageAiService`), 5 at most, none for a contact drafted for in the week, kept a
week (`autopilot_drafts`, removed with the account): **Prepared for you** lists them, each with **Send from Indezy** (once confirmed, sent to the contact as from
**Email a contact from Indezy**, recorded in their exchanges, the draft marked `SENT` and hidden from the pending queue with resending rejected (`409`); told when it cannot leave), **Copy** (subject and
text), **Open the opportunity** and **Dismiss** (`DELETE /api/ai/autopilot/drafts/{id}`). A draft leaves the list once an exchange recorded after it
makes it pointless: any for a follow-up (the contact answered, or was written to another way), one the freelancer sent
for an answer. For the first 3 offers of the
night found worth applying to, it also prepares the application by email to the ESN (**Prepare my application (AI)**'s,
`ApplicationPackAiService`): subject and message, the screening answers and the rate to propose, kept a week
(`autopilot_packs`, removed with the account), listed with **Copy**, **Open the offer** and **Dismiss**
(`DELETE /api/ai/autopilot/packs/{id}`).

### Non-Solicitation Clauses

An opportunity with an ESN takes the months of the ESN's non-solicitation clause (1 to 36, optional, often 12). Once
that mission is won, every other opportunity for its end client, sent directly or by another ESN, carries a notice on
its page (`Non-solicitation: you worked for Acme through ESN Conseil; taking this mission without ESN Conseil breaches its
clause until March 31, 2027.`, linking the mission) and a gavel on its Kanban card, until the months have passed after
the mission's last day (an open-ended mission: "until 12 months after that mission ends"). An archived opportunity is
not flagged. `GET /api/projects/non-solicitation/{freelanceId}` lists them.

### Contract Checklist

A won mission's page holds a **Contract checklist** of the points to check in the ESN's or client's contract before
signing: payment terms, notice period, non-solicitation, intellectual property, liability and insurance, rate revision and
place of work. Each is ticked and noted (up to 500 characters, an example as placeholder), saved as it is ticked or its
note left, with the count checked (`2/7`). `PUT /api/projects/{id}/contract-checks` replaces it whole, each point at most
once; editing the mission leaves it as it is, and the account export carries it with the mission.

### Inbox Watcher

**Inbox watcher (AI)**, in Profile → Preferences under the AI settings, shown once answers can come back through the reply
domain ([Deployment](./deployment.md#reply-detection)), gives the member an address of their own, **Get my address**:
`inbox+<token>@<reply domain>` (160 random bits in hex, `users.inbox_token`; **Get a new address** replaces it once confirmed, the old one
then receiving nothing), with how to forward to it (a Gmail forwarding address and a filter, an Outlook rule, or one email
forwarded by hand) (`GET /api/ai/inbox-watcher`, `POST /api/ai/inbox-watcher/address`). Resend receives what is forwarded
and calls the same signed webhook as the answers, `POST /api/public/emails/inbound`; an `email.received` event to an
inbox address of the domain goes to `InboxWatcherService`, once per received email (`inbox_emails.email_id`):

- the sender is the email's own, or, when the member forwarded it by hand (the sender is the member), the first `From:` or
  `De :` line of the forwarded message;
- Gmail's forwarding confirmation (from `forwarding-noreply@google.com`) is sent on to the member's address, so they can
  open its link, without AI;
- otherwise, when the member's AI is available, it reads the email (`InboxReadingAiService`, on the message model, from
  the allowance or their key): an **interview invite** with the slots it offers, a **rejection** with its likely reason,
  a question on their **availability or rate**, or anything else, and writes the answer to an invite or a question from
  the profile (the name, the availability date, the target daily rate and the booking link when on), never inventing a
  date or a rate;
- the sender's contact is the workspace's one with that address; unknown, for an invite or a question, a new contact is
  added, named as the sender's display name gives a first and last name (`Léa Morel <lea.morel@…>`, accents kept), else from the address when it spells a name (Jean Dupont for `jean.dupont@`, else the address's first part), with the company whose domain is the email's, else that of a contact on the same domain, else a company created
  from the domain ("Acme" for `acme.example`, as an intermediary); a sender on a public mailbox provider (Gmail, Outlook,
  Yahoo, Orange, Free...) is not added, their domain saying nothing of their company, so their email is only listed; the
  email is recorded as an incoming exchange of the
  contact, on the open opportunity (Contact, Interview or Offer, not archived) the contact last wrote about, else the
  latest changed one with their company;
- an invite adds an **Entretien** step to that opportunity (planned on the slot when it offers one, to plan with the
  slots in its notes otherwise), moves it from Contact to Interview, and drafts the answer; a rejection moves it to
  Abandoned, turned down by the recruiter, with the reason guessed; a question drafts the answer. The drafts wait a week
  on the dashboard under **Prepared for you**, named **Answer drafted for …** (`autopilot_drafts.answer`), to copy or dismiss,
  whether the overnight autopilot is on or not; with the autopilot off, the card's line counts only the drafts.

What the AI's reading leads to runs in a transaction of its own: an action that fails (a step, a contact, a status) is
undone with the others it went with, and the email stays recorded as read; likewise, an opportunity an interested answer
cannot open leaves the answer recorded and sorted. The card lists the last 20 forwarded emails: when, the subject, what it was and what was done, with a link to the
opportunity. The email's text is never stored: only its sender, subject, kind and outcome. Without AI, a forwarded email is
recorded as **Other email** and nothing is done.

### Co-optation

An opportunity's page holds a **Co-optation** card: who referred the mission to the freelancer (**I pay a bonus to who
referred me**), or whom they referred to it (**I receive a bonus for referring**), by name or as a network member's
`@handle` (taken from its source, `Indezy @handle`, when it was added from the network), and the bonus that goes with it:
none, a fixed amount, an amount per day worked, or a share of what the mission earns (100% at most). The bonus is counted
from the mission's timesheets (days worked, at its daily rate for a share: **20 € × 12 days worked = 240 €**), and stands
**Promised**, **Due** or **Paid** on a day, with a note. `GET /api/projects/referrals/{freelanceId}` lists the account's
co-optations with what is still to pay and to receive (`GET`, `PUT`, `DELETE /api/projects/{id}/referral`); deleting the
mission or the account deletes it.

## Kanban And Pipeline View

The dashboard's Kanban mode shows the pipeline in the six stage columns and follows the selected season. Hovering a
column's title says what it holds (**Refusé par le recruteur** on Abandonné, **Refusé par vous (consultant)** on
Désisté).

- Dragging a card changes its stage; into Abandonné or Désisté it asks why (optional), shown on the card. Who refused is
  the column itself. Within a column, cards keep a manual order under the favorites (the star).
- A card shows its days since last activity and is highlighted once idle for the inactivity period (14 days by
  default, 1 to 365 in **Profile → Preferences**), which also drives the dashboard's stale opportunities.
- A column's quick add creates an opportunity from a role, client and rate. Cards sharing a client and role with
  another (case aside) are flagged as possible duplicates.

**Archive** on an opportunity's page takes it off the board and the reminders but keeps its stage for the statistics.
**Archive idle opportunities every night** (Preferences; on for accounts created since 2026-11-21, off for older ones) archives at 03:30 Paris time every opportunity
the board highlights. The **Archive** page lists and searches them with the accepted, abandoned and withdrawn ones; **Restore** puts one
back in its column and restarts its inactivity period.

Checkboxes on the board's cards and the list's cards open a bar acting on up to 200 opportunities: **Move to**,
**Source**, **Add a tag**, **Archive** and **Delete** (with their notes, files and activity reports). The clients and
contacts lists delete picked rows the same way, keeping clients still linked to missions.

## Interview Steps

An opportunity's steps form a timeline: title, status (to plan, planned, cancelled, waiting for feedback, validated,
failed), local date and time and notes, the status changed from its pill.

- A step carries a **preparation checklist** of up to 30 items of 200 characters, with suggested items in the interface
  language, ticked in place on the timeline.
- **Templates** saves the steps and their checklists as a recruitment process for the ESN, the client or any client,
  and applies one to another opportunity (steps added after the existing ones, undated, unticked). Up to 50 templates
  with distinct names; deleting a client keeps its templates for any client.

## Project Journal

An opportunity's **Journal** lists, newest first, its Markdown notes (with a preview, optionally from a template such
as a call debrief) and the exchanges with contacts recorded about it. **Record an exchange** adds one with a contact of
the client or its ESN. Deleting the opportunity keeps its exchanges, tied to none.

**Dictate**, beside the note, turns speech into the note's text in the interface language, after what is typed, with
the words still being heard shown under it, until **Stop dictating**: a voice memo after a call. It uses the browser's
own speech recognition, so nothing is recorded or sent to Indezy (Chrome and Edge send the audio to their maker's speech
service; the button is not shown where the browser has none, as in Firefox).

## Emails From Templates

**Write an email** on an opportunity picks a template and a recipient among the ESN's and the client's contacts, then
fills a subject and message to edit; **Open in my mail app** opens a `mailto:` link, **Copy** copies them, and **Send
from Indezy** sends it (see [Emails Sent From Indezy](#emails-sent-from-indezy)). A follow-up, a rate proposal, an availability announcement and a rate review at renewal are always
offered (an opportunity opened with `?email=rateReview` starts on the last); **Profile → Emails**
manages the workspace's own (up to 50). Variables are written `{{name}}`: `firstName`, `lastName`, `company`, `role`,
`rate`, `availability`, `myName`, `myPhone` and `privacyNotice`; one without a value stays as written and is pointed out.

### Emails Sent From Indezy

**Send from Indezy** in **Write an email**, offered once Resend is set up (`GET /api/contacts/emails/status`), sends the
message to the chosen contact through Resend (`POST /api/contacts/{contactId}/emails`): from "the freelancer's name via
Indezy" at Indezy's sender address, answers going to the workspace's own address, the message as typed with a line under
it saying who sent it through Indezy. It is recorded as an exchange by email from the freelancer, waiting for an answer,
its subject as the summary and about the opportunity, so it counts in the follow-ups due; nothing is recorded when
Resend refuses it. **Send me a copy** (on by default) sends the freelancer the same message without tracking. With
`dossier: true` the [dossier de compétences](#dossier-de-compétences) (named, in the email's language) goes attached.
**Attach my CV (PDF)** in **Write an email** asks for it; when the opportunity keeps CV versions, its latest one is
picked first (`cvVersionId`, in the version's own language), or **The CV profile closest to this opportunity**. A version
deleted since, or not the opportunity's, gives way to the closest profile, and the exchange keeps which version went
(`contact_interactions.cv_version_id`). A contact's **Exchanges** and the opportunity's journal then say which CV each
email carried (`email.cv`: `PROFILE` or `VERSION` and its name, read for all the exchanges at once).

**Email my ESN contacts**, in **Announce my availability (AI)** on the week's goal, lists the contacts with an address at
the ESNs the workspace had an opportunity with, as the ESN or the client, whose contacts answered it before, or that
published offers in the feed in the last 60 days naming one of the profile's skills (their name matched whatever its
spelling, `postings` the count) (`GET /api/contacts/emails/availability-recipients`, end clients and blacklisted
companies left out, anyone in touch in the last six weeks, and anyone marked **Asked not to be contacted**), those who
answered or wrote most first with how many times, then those posting most ("posted 3 matching missions lately"), then
by company and name, none ticked at first.

**When** sends them now or plans them **Over 1, 2, 3 or 5 working days** with **At most a day** (15 by default, 1 to 50):
`POST /api/contacts/emails/scheduled` (one email per contact, written for it) spreads them evenly over Monday to Friday
but French public holidays, 9:00 to 17:00 in Paris, the first of today five minutes on at the earliest, taking more days
when the cap asks. A job sends each when its time comes (one replica only, claimed first), as **Send from Indezy** does
and recorded in the contact's exchanges then; one whose contact was in touch since it was planned, asked not to be
contacted or was anonymized is dropped unsent. Refused for the day's 50 emails, one waits for the next working morning;
another failure tries again an hour later, five tries at most. **Waiting to go** lists them, the soonest first, each
with **Cancel** (`GET` and `DELETE /api/contacts/emails/scheduled/{id}`); up to 200 wait per workspace, gone with the
contact or the account. **Remind those who do not answer, 5 working days later** (with its own message, `{{firstName}}` and `{{company}}` replaced) plans one reminder per contact the sending wrote to (`POST /api/contacts/emails/reminders` with the campaign, `ContactEmailScheduleService.remind`): 5 working days after that contact's first email (its planned time when it waits to go), at the same hour within 9:00 to 17:00, past weekends and public holidays; it is listed among the emails waiting to go, marked as a reminder and cancelled like them, does not count as one of the campaign's emails still to go, and goes only if the first email went and nothing but the campaign's own emails was recorded with the contact since.

Each sending, now or planned, is a **campaign** (`POST /api/contacts/emails/campaigns`, named after the subject; its
emails carry `campaignId`, an exchange keeping it). Every campaign email says how to object to being contacted again (prospecting rests on legitimate interest): its last line gives a link of its own (`/api/public/emails/object/{token}`, a 256-bit secret per email, `objection_token`) whose page asks to confirm, so a mail scanner opening it changes nothing; confirming (`POST`) marks the contact **Asked not to be contacted**, which keeps them out of every list of recipients, and records the objection in their exchanges. **Your campaigns** lists the latest twenty that sent or plan
something (`GET /api/contacts/emails/campaigns`): the emails sent and still to go, the contacts who answered since
(an answer recorded on the email, or an exchange from them on or after its day), the opportunities opened since with
their companies as the client or the ESN, their interview steps (the calls booked, `interviews`), and the missions won among them. A campaign that cannot be started leaves its
emails going without one. **Prospect again (N new)** on a campaign ticks every contact listed today that it did not
write to or plan for (`contactIds`), its subject back, for a new sending. The campaigns' results also rank the next one: the contacts list puts first those at a company through which a mission won ends within 12 weeks (`missionEndsOn`, its nearest last day, shown as "your mission with them ends on…"), as it will want the next one, then those at an ESN worked with, that answered or that posted missions for the profile (`related`), then the other ESNs' contacts, every one of them a recruiter or an account manager (shown as "no exchange yet"); within each, it orders by answers, then by the opportunities opened with the contact's company on or after the day a campaign first wrote there (`campaignOpportunities`), then by how many campaigns wrote to the contact without an answer, fewest first (`silentCampaigns`, an answer counted as above), then by the missions posted, then by the best daily rate their company paid on a mission won through it (`ratePaid`, shown as "paid up to €650/day"); these show beside the contact, the likeliest 20 listed first and **Show all N contacts** listing the rest, and **Prospect again** leaves unticked whoever left two campaigns or more unanswered, saying how many. The subject and message are written from the availability date and the network post when the section
opens, `{{firstName}}`, `{{company}}` and `{{mission}}` (the title of the newest offer naming a profile skill their company published in the last 60 days, `mission` on each recipient; a line holding it is left out for a contact without one) replaced by each contact's; **Edit** beside a ticked contact opens their own message, written from the shared one, sent in its place (**Back to the shared message** undoes it); **Copy** beside it copies that contact's message as it would go, to send it another way (a LinkedIn message, the ESN's candidate portal); **Members passing on missions for you** lists below the contacts the five network posts sharing a mission that fit the profile best, not yet taken (`GET /api/network/feed/missions?bestMatch=true&hideTaken=true`, shown only to network members, the list quietly absent otherwise), each opening its post to answer the member on the network; **Prospect**, on the dashboard's bench card and on an opportunity turned down (Abandonné or Désisté, as **Prospect for the next mission**), opens this dialog with these emails open and written at once. **Write each one with AI (N)** writes the ticked contacts' own messages at once (20 at most, `POST /api/ai/prospection/messages`, `ProspectionAiService`, the member's AI key or Indezy's): from the shared message, each addressed by first name, keeping its facts, made personal from their company, the newest mission it posted for the profile, how often they answered and their last three exchanges, with the profile's target rate as a band and at most three of the five latest missions won as references, nothing invented; each is kept as that contact's own message, read and changed with **Edit** before sending; **Send to N contacts** sends one email each, one after the other, with the dossier attached unless unticked (focused on what their company hires for when it published offers in the last 60 days: the skills those offers asked for first, then the missions and positions whose stack names most of them, nothing left out or rewritten; `DossierService.focused`, no AI),
each recorded in the contact's exchanges and counted in the 50 a day; those that could not go are named and stay ticked.

**Tell me when it is opened**, off by default and asked email by email (the owner's choice), adds a one-pixel image whose
address holds a 256-bit random token (`GET /api/public/emails/{token}.gif`, the same image whatever the token) and says
at the email's foot that the sender is told when it is opened. The exchange then shows **Opened N×, first on…** or **Not
opened yet**. Fetches within 30 seconds of sending (mailbox scanners) and after 30 days count nothing; mail apps that
fetch images on delivery or never make it a hint. Up to 50 emails a workspace go in 24 hours.

Answers come back through Indezy once a reply domain is set up ([Deployment](./deployment.md#reply-detection)): each email
then carries the reply address `reply+<token>@<reply domain>` (160 random bits in hex, `reply_token`) instead of the
freelancer's own. Resend receives the answer and calls `POST /api/public/emails/inbound` (`InboundEmailService`), signed
(Svix headers `svix-id`, `svix-timestamp`, `svix-signature`: an HMAC-SHA256 of id, timestamp and body with the webhook's
secret, within five minutes; anything else answers 401); for an `email.received` event to a reply address of the domain,
the email it answers is marked **Answered**, the answer is recorded as an incoming email exchange of the contact with its
subject (its Resend id, `inbound_email_id`, so a webhook delivered twice counts once), which stops a planned reminder and
counts as an answer in the campaigns' results, and the answer's text (read through `GET /emails/receiving/{id}`) is
forwarded to the freelancer from "<contact> via Indezy", replying to it writing to the contact directly. When the AI is available to the freelancer, the answer is also sorted
(`ReplySortingAiService`, on the triage allowance): **Interested**, **Not now**, **No need**, **Do not contact** or
**Other answer**, shown on the exchange (`reply_kind`), and acted on (`AnswerFollowThroughService`): an **Interested**
answer to an email about no opportunity opens one at Contact with the contact's company (its role the subject without
"Re:", its rate the target daily rate), the email and its answer in its journal; a **Not now** answer sets the day to
write back (`write_back_on`: the date it gave, read by the AI within two years, else three months later), the contact
coming back in the follow-ups due on that day (**Asked to be written back on…**) unless an exchange followed; a **Do
not contact** answer ticks the contact's **Asked not to be contacted**, so later prospection leaves them out, and they never come up in the follow-ups due (nor the overnight
autopilot's drafts, nor the follow-up push), as an anonymized contact does not either. The
freelancer corrects a sort from the answer's menu in the contact's exchanges (`PUT /api/contacts/{id}/interactions/{id}/answer`,
an answer received only): a **Not now** one with its day to write back (three months later by default), **Do not contact**
ticking the contact's box and a sort away from it unticking it. The
campaigns' results count the interested answers. Without the
AI the answer is recorded unsorted. Without the reply domain, answers go straight to the freelancer and **Answered** is
set by hand.

## Calendar

**Calendar** shows **Upcoming** (planned interview steps and booked calls from now on, soonest first) or **Month** (the
month's dated steps by status, with booked calls, and the picked day's list below), the view kept in the address. The
**Calendar (.ics)** menu downloads all upcoming items as an `.ics` file (`GET /api/calendar/export.ics`, and per-step or
per-booking `.ics` exports) or copies a private subscribable `.ics` feed URL (`GET /api/calendar/feed-token`, rotated on
demand via `POST /api/calendar/feed-token/renew`, served at `GET /api/public/calendar/{token}.ics`) for Google Calendar,
Outlook, or Apple Calendar.

## Booking Link

The **Booking link** card under the calendar lets recruiters book a call on a public page, `/book/<16 letters and
digits>`, without an account.

- Settings: on or off, a title, a call's length (15 to 60 minutes), a gap around calls (0 to 30 minutes), the minimum notice (up
  to 48 hours), how far ahead (7 to 60 days) and up to four split ranges of hours per weekday, Paris time. **New link** replaces the
  address and the old one stops working.
- Free times leave out French public holidays and anything that would overlap with the gap, a booked call or a planned
  interview step (taken as one hour). The page shows them in the visitor's time zone and asks a name, an email, and
  optionally a company and a message. The link takes 5 bookings an hour from one address and 20 a day at most.
- Each call is emailed to the freelancer (unless turned off), emailed to the recruiter with an `.ics` invite
  (`GET /api/public/booking/ics/{token}`) and a self-service cancellation link (`/book/cancel/<token>`, hashed in
  `bookings.cancel_token`), sent to webhooks, listed on the card to cancel (which notifies the recruiter) or convert into
  a CRM Client/Contact/Opportunity (**Add to CRM**), and shown on the calendar.

## Job-Hunting Seasons

A season is a bounded job-hunting period with its own pipeline and dashboard, created from the dashboard's season
picker: a name, a start, an optional end (empty while it runs), an optional target daily rate (the profile's by
default) and an objective.

- Saving a season adopts the opportunities without a season created within its dates; a new opportunity joins the
  running season that started last unless another is picked.
- The picker scopes the dashboard and the board to one season or all, remembered in the browser; a season's dashboard
  opens with its dates, objective, success rate and average against target rate, compared with all seasons.
- Closing a season ends it the day before; deleting one keeps its opportunities. Contact reminders stay workspace-wide.

## Clients, ESNs, And Contacts

A **client** is a final client or an intermediary such as an ESN, with its address, domain, notes, a 1 to 5 rating, a
blacklist flag with its reason, its SIREN and VAT number for invoices, and its
[activity report template](#monthly-activity-reports-cra). A client still linked to missions cannot be deleted; deleting
one deletes its contacts. **Import contacts** on a client's page adds the contacts of pasted CSV (a LinkedIn, Google Contacts or Outlook export, or
a sheet Excel saved, separated by commas, semicolons or tabs, its headers in English or French, a label column skipped for
its value) or vCard content (Apple's grouped, folded and escaped lines read), skipping emails the workspace or the file already has, case aside; a cell that is no email (`N/A`) is left out, the contact kept. One import adds 1,000 contacts at most: a file holding more is refused whole, saying so.

A **contact** belongs to one client and holds a name, optional job title (`jobTitle`), email, phone, notes and the legal basis for keeping their
details. The list shows each contact's last exchange and supports multi-company CSV/vCard import directly from the Contacts page; emptying a field in the form clears it.

### Company Lookup

Typing three characters or more of a new client's name (or its SIREN) offers up to five companies of the French public
directory (`recherche-entreprises.api.gouv.fr`, free and keyless, asked through `GET /api/companies/search?q=`), each with
its SIREN, legal form, town and NAF code, a closed one marked **closed**. Picking one fills in the legal name, the SIREN,
the head office's address and town, and the intra-EU VAT number computed from the SIREN (`FR` + key + SIREN); what the
directory does not give stays as typed. Answers are kept a day; an unreachable directory offers nothing.

### Company Health Check

A client or ESN with a SIREN is checked on its page and on its opportunities' pages: closed according to the public
directory, or under collective proceedings (safeguard, receivership, liquidation) according to its latest BODACC
announcement of the last three years (the DILA's open data, keyless), the page then says so with the announcement's date
(`Acme is under insolvency proceedings (receivership). Announced in the BODACC on May 3, 2026.`). Only the SIREN is sent,
answers are kept a day, and a company without a SIREN or that neither source answers for is not flagged
(`GET /api/clients/{id}/health`).

### Company Scorecard

Each client's or ESN's page sums up how it dealt with the workspace, from the workspace's own records only
(`GET /api/clients/{id}/scorecard`, `CompanyScorecardService`), under **Your record with them**: the opportunities with
it (as the client or the ESN), how many were won and how many are open; the **Offer rate**, the share of those past the
interviews (an offer, won or turned down) that reached an offer or were won; the **Process**, the median days from an
opportunity's creation to its last dated interview step, over those won or turned down; **Their margin**, the lowest and
highest share of the client's daily rate the ESN kept over the freelancer's, over the opportunities through it with both
rates; and how soon its contacts usually **Answer** (as on the follow-ups due). A figure shows once something backs it,
the section not at all without an opportunity; how the company pays is the payment delay line above it. Nothing of
this section is shared.

An ESN's page also shows **Across Indezy members** (network members only;
[ADR 0016](./adr/0016-esn-scorecards-across-members.md), `EsnScorecardService`, `GET /api/clients/{id}/scorecard/members`):
the same figures from every member's private scorecard of that ESN (matched by its folded name), one per freelancer,
the median offer rate, process, answer time and payment delay and the margin's middle half, each once 5 freelancers give
it, else how many freelancers dealt with it so far. Beside the network's feed, **ESN scorecards**
(`GET /api/network/esn-scorecards`) lists the ESNs 5 freelancers or more back, the most backed first (three, then
**Show all**). A member's records count unless **Count my records in the ESN scorecards** is turned off in Profile →
Privacy (`shareEsnRecords`), which takes them out at once; the figures are otherwise worked out again every 10 minutes at
most. The ESN is named, never a freelancer, a client or a contact.

### Contact Interaction History

A contact's **Exchanges** record a day (today at the latest), a channel (email, phone, LinkedIn, meeting, other), who
started it (**From me** / **From them**), whether the freelancer's message was answered, a summary of up to 500
characters and optionally the opportunity it was about; up to 500 a contact. The page reads from them the **Last
contact**, the **Response rate** (answered out of the freelancer's messages whose answer is known) and the **Preferred
channel**.

A recent exchange keeps a contact off the dashboard's contacts to reconnect with, as asking not to be contacted or an
anonymization does. A contact whose latest exchange is an
unanswered message from the freelancer appears in **Follow-ups due** after the follow-up delay (5 days by default, 1 to
60 in Preferences), until an answer or a newer exchange is recorded. Once its company (client or ESN) answered twice, the
row says how long it usually takes ("usually answers in 3 days": the median days from a message sent to one of its
contacts to that contact's next exchange), and the follow-up is due two days after that instead of after the delay.
When the message was about an opportunity, the row's **Draft a follow-up (AI)** opens [Draft a message (AI)](#ai-features)
on it, set to a follow-up (`projectId` on each follow-up due).

### Contact Network And Org Charts

**Reports to** on a contact's form names their manager, at any company, never the contact itself or someone it
manages. A contact's page shows its manager, team and whom it **Works with**: two-way links, often across a client and
its ESN, each with a note of up to 100 characters, up to 100 per contact. A deleted manager's team reports to nobody.
The client's **Contacts** tab draws the **Org chart**, with each person's links to other companies.

### Contact Privacy

The freelancer is the controller of their contacts' personal data; Indezy keeps it on their behalf. A contact's **Their
data** card shows the legal basis (legitimate interest by default, consent or contract), **Asked not to be contacted**
(`doNotContact`, ticked on the contact's form when they object to prospecting, in their data download; such a contact is
never offered in **Email my ESN contacts**), **Download their data** (a
JSON file of what the workspace holds about them, without other people's names — including email-only network invitations, name-matched unlinked/imported testimonials, and linked/email-matched/name-matched booked calls with name, email, and phone) and **Erase on their request** (the
contact goes with their exchanges, links, queued drafts, scheduled emails, campaign recipients, network invitations,
linked/email-matched/name-matched testimonials, and linked/email-matched/name-matched PII across bookings (clearing `cancelToken` and `contactId`), subcontracting records, project referrals (`referrer`, `note`), mission portal links, shared
compliance packs, shared CV links, forwarded expense drafts, inbox watcher records (clearing `contactId`), and activity report validator
names/comments + project CRA validator references, plus clearing email bounce/complaint diagnostics). Both requests are recorded in the account's activity by the contact's
number only. The `{{privacyNotice}}` email variable tells a recipient who keeps their details, why, and how to see,
correct or erase them.

**Profile → Preferences → Anonymize contacts without exchange for** sets a retention period: never, 1, 2,
3 or 5 years (3 years for accounts created since 2026-11-21, never for older ones, as the CNIL advises for prospects). Every night at 03:45 Paris time, a contact with no exchange, change or related opportunity change for that
long loses their name, email, phone, notes, email bounce/complaint diagnostics, exchange summaries and email/objection/reply/inbound tokens, link notes, project CRA validator references, network invitations, and linked/email-matched/name-matched
PII across bookings (including `cancelToken` and `contactId`), subcontracting records, project referrals (`referrer`, `note`), mission portal links, shared compliance packs, shared CV links,
testimonials (clearing `tokenHash` and `contactId`), forwarded expense drafts, inbox watcher records (clearing `contactId`), and activity report validator names/comments; the
contact and its exchanges' dates and
channels stay, so counts and org charts keep their shape.

## Sources

A **source** says where opportunities come from: a name, a type (job board, social media, email, call, SMS), a link, a
listing flag, popularity and usefulness ratings and notes. Sources feed the filters and the dashboard's source ROI;
deleting one keeps its opportunities. Every workspace starts, once, with the job boards Indezy knows (read or not) and
LinkedIn; a board deleted since stays deleted, and an offer added to the pipeline uses its board's source.

## Freelance Offer Feed

**Offers** lists, newest first, the freelance missions of the job boards Indezy reads, each on its own schedule (see
[Architecture](./architecture.md#offer-collection) and [ADR 0009](./adr/0009-collecting-job-offers.md)). An offer is
kept only when its site marks it as freelance and its title names no CDI or CDD job ("CDI/Freelance" is kept).

| Site | What Indezy reads | Refreshed |
| --- | --- | --- |
| Free-Work | contractor offers of its public API, except Digistrat, Propulse IT and Omicrone (fake listings) | every hour |
| Collective.work | job pages whose contract types include freelance | every hour |
| Cherry Pick | its freelance missions, not its salaried jobs | every 3 hours |
| LeHibou | its 10 newest missions, pro bono ones left out | every 30 minutes |
| Yeets | missions still open | every 6 hours |
| WorkDispo | sitemap jobs with a contractor posting and a Freelance contract | every 2 hours |
| Next Mondays | sitemap jobs | every 12 hours |
| Mindquest | sitemap missions with a contractor posting | every 3 hours |
| Freelance Factory | missions of its WordPress API | every 6 hours |
| LittleBig Connection | open missions of its nine categories, dated when first seen | every 6 hours |
| Silkhom | freelance cards of its offers page | every 6 hours |
| LeGratin | its missions page | every 3 hours |
| Freelance-Informatique | its freelance offers, page after page | every 2 hours |
| Beyond Skills IT | offers labelled Freelance | every 12 hours |
| Koïno | sitemap missions open to applications | every 12 hours |
| Sixième Homme | the missions its home page showcases (the only public ones) | every 12 hours |
| FreelanceRepublik | missions of its job board with a contractor posting | every 12 hours |
| EasyPartner | sitemap jobs with a contractor posting ("Prestation") | every 12 hours |
| Castor Network | Alten's freelance missions (engineering as well as IT) | every 12 hours |
| KatchMe | open freelance offers of its WordPress API | every 6 hours |
| OuiDesk | sitemap missions, dated when first seen (applying takes a referral) | every 12 hours |
| Kicklox | sitemap missions whose contract is "Prestation", without partners' salaried jobs or standing ads | every 3 hours |
| Codeur.com | fixed-price (`Forfait`) IT & freelance projects | every 3 hours |
| ProgOnline | fixed-price (`Forfait`) IT projects | every 6 hours |
| Graphiste.com | fixed-price (`Forfait`) design & web projects | every 6 hours |
| Freelancer.com | fixed-price (`Forfait`) projects | every 6 hours |
| Freelancermap | freelance & fixed-price IT projects | every 6 hours |
| BOAMP (Marchés publics IT) | public-sector IT tenders (`Forfait`) | every 12 hours |

Sites describing each offer on its own page are read a batch per run, so their backlog fills in over the first runs;
an offer set aside (salaried, older than 90 days, gone, or listed at an address no request can be made of) is not read
again for 30 days; a link's quotes or spaces are percent-encoded first, so they do not set it aside. The boards not
read are listed on the [Job boards](#site-health) page; the next ones are planned in
[TODO.md](../TODO.md#freelance-offer-feed-added-2026-10-19).

A card shows the site, title, publisher, daily rate, place with its distance from the profile's city (read from the places
already located, so the feed waits on no geocoding: a city just entered is located in the background and measured from
the next page), the trip there by
car and by public transport from off-peak to rush hour (`≈ 18 min – 26 min by car · ≈ 42 min – 48 min by transit`,
estimated from the straight line as described under [Commute-Time Sorting](#commute-time-sorting), none for a fully
remote mission), work mode (read from the text when the site gives none), duration, start, seniority, skills, an excerpt
and its age; unseen offers are marked **New**. The **distance** sort is also the commute order, the estimate growing
with the distance.

- **Filters** (kept in the address): keywords in the offer or the workspace's note, words to leave out (an offer naming
  any of them in its title, company, skills, place or description is not shown: a sector, a client), rate range, regions, departments,
  distance (10 to 200 km), work modes, remote days, duration, start date, seniority, skills, publication age, sites,
  unseen only, **Matches my profile** and **Hide suspicious offers**. Offers not stating a duration, start or seniority
  stay listed when filtering on them. **Sort** by newest, rate, distance or **Best match**. **Views**: all, saved,
  applied and hidden.
- **Add to pipeline** creates a Contact-stage opportunity from the offer (its highest rate, else the profile's target),
  with the publisher as client (created as an ESN when missing) and the board as source; an offer is added once.
- **I applied** records how (site form, email, phone) and when, adds the mission to the pipeline with an "Application
  sent" step and an optional follow-up step (after 7 days by default, 1 to 60); **Undo the application** forgets it.
- **Add a note** keeps up to 2,000 characters on an offer, found by the keyword filter and copied to its opportunity.
  Checkboxes save, hide, mark seen or add several offers at once.
- Copies of one mission on several boards (same title, and same publisher or opening text) show as one card with
  **Also on** links; acting on one copy acts on the mission.
- **Worked with** marks an offer whose publisher (its name folded, whatever the spelling) is the client or the ESN of a
  mission the workspace won; **Non-solicitation** marks one from the end client of a mission signed through an ESN whose
  [clause](#non-solicitation-clauses) still runs, its tooltip naming the ESN and the clause's last day; **Never answers
  you** marks one whose publisher's contacts were sent three messages or more in their [exchanges](#contact-interaction-history)
  and never answered any, nor started one, its tooltip giving how many; **Likely for …** names one of the workspace's
  end clients (companies marked final, and the clients of its missions through an ESN) that the offer's title or
  description names as a whole word, the longest name first, not the publisher itself (`relation` on each offer,
  `unanswered` and `endClient`).
- **Hide every offer from …**, or a name typed in **Profile → Offer feed**, blocks a publisher whatever its spelling, up
  to 200 per workspace. Above the results, a publisher of which the workspace hid five offers or more in 30 days (its
  spellings together), never kept nor applied to, is offered to block (**Hide all its offers**, three at most,
  `GET /api/offers/blocked-publishers/suggestions`); **Not now** leaves it, persisted on the account (`offer_suggestion_dismissals`) so it is not offered again across devices.
- Below it, a sector word that five or more of the offers hidden in 30 days mention, a quarter of them at least, and no
  offer kept or applied to, is offered to leave out (two at most, one per sector, `GET /api/offers/hidden-words/suggestions`).
  Only a fixed list of sector words is read (banque, bancaire, assurance, defense, energie, pharma, telecom,
  aeronautique, casino, crypto, immobilier…), so a suggestion never names a skill or a client. **Leave them out** adds the
  word to **Leave out offers mentioning** for this search (saving the search keeps it); a word the search leaves out
  already is not offered, and **Not now** is remembered on the account (`offer_suggestion_dismissals`).
- **Market** opens a snapshot of what the filters find: offer count, median and middle half of the rates, share
  reaching the profile's target with a rate histogram, work modes, top skills and publishers and daily publications
  over 30 days, refreshed once a minute at most, ending with [trends](#market-trends).

What a workspace does with offers (saved, hidden, seen, imported, notes, applications, blocks, excluded boards) is
private to it and in its data export. Offers older than 90 days or expired are removed every night unless the
workspace saved, applied to or imported them.

### Offer Page

**Open its page** (in a card's menu or on the dashboard) shows an offer at `/offers/<id>` with its full description,
copies, match and [history](#mission-history), the card's actions and **Copy the link**, to share with any Indezy
account. An offer no longer collected says why offers leave the feed.

### Saved Searches

**Save this search** keeps the filters and sort under a unique name, up to 20 per workspace. Each saved search shows the
offers found since it was last opened ("3 new", one per mission); the menu's **Offers** item counts them all.

### Saved Search Emails

The bell beside a saved search emails its new offers as they come (grouped every 30 minutes) or daily at a chosen hour,
Paris time, in the language the app was in: up to 20 offers each linking to its page in Indezy. There is no tracking
pixel; an offer counts as opened once opened in the app. After 60 days without an offer opened from them, the emails
stop and say so (turning them on again gives 60 more days). Each email has a **Stop these emails** link that works
without an account, and a one-click unsubscribe.

### Suggested Searches

**Suggested searches** proposes up to five searches drawn from the profile and the pipeline, at the target daily rate
or more (the pipeline's median rate without one): the job title within 30 km of the city; the first two skills alone
and the most asked pair among the first four, within 30 km; the first skill full remote, in the region, hybrid within
80 km, and starting within 30 days of the availability date; and the two skills of recent or won opportunities the
profile lacks. Searches finding nothing, already saved or dismissed are left out, those with the most good matches
first. **Preview** shows the offers, **Save** saves the search, and a dismissed search is never suggested again (200
dismissals kept). The list names the empty profile fields that would bring more. It opens by itself while the
workspace has no saved search.

### Profile Match

Once the profile names skills, every offer is scored out of 100:

| Part | Points | How |
| --- | --- | --- |
| Skills | up to 60 | 20 per profile skill the offer mentions, full marks from three. A skill counts when its words appear whole ("Java" is not in "JavaScript"); one shorter than three characters ("Go", "C#") only when listed among the offer's skills. Up to 20 profile skills. |
| Daily rate | 25 | 25 when the highest rate stated meets the target, 15 within 10 % below, 10 when no rate is stated. |
| Place | 15 | 15 when full remote or within 30 km (or within the profile's longest commute), 10 within 80 km (or one and a half times it), 5 farther with three remote days a week or more, or with no place stated. |
| Availability | 10 | 10 when it starts once the freelancer is available, 5 up to two weeks before or with no start stated. |

A profile without a target rate, city or availability date is scored on the other parts. The badge is green from 60 and
amber from 35, with a tooltip explaining it. **Matches my profile** keeps scores of 60 or more.

**What counts in the match score** on the profile weighs each part (`matchWeightSkills`, `matchWeightRate`,
`matchWeightPlace`, `matchWeightStart`): **Doesn't count** (0), **As usual** (1, the default) or **Counts double** (2),
the skills once or twice, never not at all. A part's points and its maximum are both multiplied, so the score stays out
of 100 (`OfferMatch.Weights`), alike on the cards and in the SQL that sorts by match and keeps **Matches my profile**.

### Deal-Breakers

Each offer card of the feed carries what can rule the offer out before it is opened,
read from the offer and its [profile match](#profile-match) without AI (`dealBreakers` on each offer,
`OfferDealBreaker`), shown in red under its title: **On site every day** (the site marks it on site), **Rate under
your target** (10 percent or more below the profile's target), **Beyond your commute** (farther than the profile's
longest commute reaches), **Starts before you are free** (before the profile's availability), **Portage required**
(its title or description asks for portage only, or no freelance) and **Permanent job** (a CDI offered rather than a
mission: "poste en CDI", "CDI uniquement"). A verdict in words stays **Should I apply? (AI)** on the offer's page.

### Rate Versus Market

A card stating a rate shows how it compares with the median of the open offers naming the same first skill (one per
mission): in the offer's region with ten offers or more, else in France, else nothing ("+12% vs. Java in
Île-de-France"; green from 5 % above, amber from 5 % below). Medians are computed nightly at 04:45 Paris time.

### Market Report

**Quarterly market report** (`/market-report`, open without an account, linked from the Market panel;
`GET /api/public/market-report?quarter=2026-Q3`, the last complete quarter by default, one of the last eight or the
running one) gives the daily rates the feed's offers published in the quarter state (the top of a range): the median
and middle half across skills, then for the 30 skills most missions name their median, middle half, change since the
previous quarter and median by seniority (the posting's), and the median of each region. A mission posted on several
sites counts once; every figure needs 10 missions or more, else it is left out. Members' own rates are never used:
those stay the members' [benchmark](#rate-benchmark) (ADR 0014). A report is computed once an hour at most.

### Market Trends

**Trends**, at the end of the **Market** panel, shows for a profile skill the median rate and open offers on the latest
night and their change over 30 days, 90 days and a year, in the one region the feed is narrowed to or in France. The
nightly medians are kept 400 days.

### Skills Gap

**Skills in demand you lack**, under the trends (`GET /api/offers/skills-gap`), compares the profile with the open
offers naming at least one of its skills: the share of those offers naming each skill the profile lacks, spellings and
aliases of one skill counted once ("Kubernetes 33 % · 14 offers"), shown from 10 matching offers for skills in at least
10 % of them and 3 offers, the six most asked first, with **Plan a training** to the Documents page's trainings. The
open offers' skills are read again at most every 10 minutes. **CPF trainings** on a skill lists, on request, the
CPF-eligible trainings whose title names it (`GET /api/offers/skills-gap/trainings?skill=`, `TrainingCatalog`), read
from the Mon Compte Formation catalogue the Caisse des Dépôts publishes as open data (`opendata.caissedesdepots.fr`,
dataset `moncompteformation_catalogueformation`, Licence Ouverte, refreshed daily; only the skill is sent, the answer
kept a day): each training once whatever the regions it is given in, those given remotely first, then those with the
most sessions, five at most, with the provider, the certification, the usual hours and price and the regions. **Plan
it** opens the training form filled with it (noted **CPF**) and adds it to the trainings. When the catalogue cannot be
read, the list says so.

### Mission History

When a site republishes an offer with other details, Indezy records the change (rate, start, description). The card
shows the latest change and how many times the site published the mission under a new reference in 60 days ("Rate
raised from €500 to €550 · Published 3 times in 60 days"), a sign of a mission hard to fill; the offer's page lists up
to ten changes. Only boards read through a list or an API report changes.

### Publisher Page

A card's publisher name opens what that publisher puts in the feed: its open missions, their median rate and age, how
many of its last 90 days' missions it republished, its sites, its newest offers, the workspace's client of that name and
**Hide its offers**. A mission several intermediaries publish shows how many and the spread of their rates.

### Suspicious Offers

**Looks suspicious** marks, with the reason, an offer that:

| Rule | When |
| --- | --- |
| No publisher, no description | names no publisher and has no description |
| Rate far from the market | states a rate below 40 % or above 250 % of its first skill's median |
| Same text, many publishers | shares its title and opening text with four publishers or more |
| Known for fake listings | comes from Digistrat, Propulse IT or Omicrone |
| Reposted, never changed | its mission was published under six references or more in 60 days, none of its details ever changed: a listing kept up to gather profiles |

The rules are applied to the open offers every hour.

### Site Health

**Job boards** (`/offers/sites`), linked from the feed, lists every board read, failing ones first, with its status,
last and next reading, recent and open offers, and its last error, flagging a board silent for a month or a reading that
found nothing.

- **Show in my feed** switched off keeps a board out of the workspace's feed, saved searches and snapshot.
- **Read now** reads a board at once, at most once every 15 minutes whoever asks.
- **Sites to visit yourself** lists, as cards, every site Indezy does not read, in three groups: where missions can
  still be found in person (HiTechPros, Opteamis, LookingForTechs, Capgemini TalentNet, LinkedIn, Mon Consultant
  Indépendant), matching services (Malt, Freelance.com, WheelOfWork, Comet, Amazing.dev, Crème de la Crème), and
  **Orienté CDI** (CDI-oriented): Indeed, HelloWork, Welcome to the Jungle, WeLoveDevs, Urban Linker, Bluecoders, UNLCK
  and Konekt, worth a visit when looking for a salaried position too. Each card says what it takes; **Mark as visited**
  records the last visit.

### From An Offer Link

**From an offer link**, beside the Kanban board's title and on the opportunities list, opens the new opportunity form on
its **Offer link** field. **Fill in** looks a pasted link up:

- an offer of the feed fills the form as **Add to pipeline** would, its new client or source created only on save;
  **Unlink** keeps the filled form as an opportunity of its own;
- an offer already in the pipeline (or a copy) links to its opportunity;
- an offer not collected yet is read at once, or its board is read on request;
- a page on another site is read for its schema.org job posting, or its title and summary, without joining the feed;
- salaried, expired or unreachable offers are refused with the reason.

Each workspace reads at most 20 links an hour.

### Browser Extension

The **Indezy: add this offer** extension for Chrome and Chromium browsers (`indezy-web/extension`) opens the new
opportunity form with the current page, or a right-clicked link (**Add this link to Indezy**), in the **Offer link**
field. It uses the browser's Indezy session, holds no password and reads nothing on the pages visited unless asked; its
options set the Indezy address, and optionally a personal API token (kept in the browser's local storage, never synced).

**Fill this form with my Indezy profile** (from the extension toolbar popup or right-click menu) is the form co-pilot.
The toolbar popup also offers **Add to pipeline** (which captures up to 20,000 characters of visible page text, forwarded
via the `#posting=` URL fragment to prefill login-walled postings), a **Glassdoor snapshot** importer on Glassdoor pages,
and inline **CV profile**, **Layout** (`NAMED`/`ANONYMOUS`) and **Format** (`PDF`/`DOCX`) selectors. With a read-only
personal API token (holding the dedicated **`EXTENSION`** scope) it reads `GET /api/application-profile` (name, email,
phone, city, address, company, LinkedIn, GitHub, website, title, bio, skills, target daily rate, availability, and
preferred language), then fills the page's empty fields — including open Shadow DOM inputs and bio/skills `<textarea>`s —
by what each says it is (`autocomplete`, name, id, placeholder, label, `aria-labelledby`, in French or English:
`extension/fill.js`), and attaches the CV (`GET /api/application-profile/cv`, choosing in order: explicit `kept=true`,
the `profileId` picked in the options/popup listed from `GET /api/application-profile/cv-profiles`, the CV profile
closest to the posting's first 2,000 characters sent as `posting`, the kept CV file when `NAMED` and matching format,
or a generated dossier de compétences in the user's preferred language) in the first empty file field asking for a CV or
accepting a matching PDF/DOCX/ODT dropzone upload; never a password, a cover-letter/ID/compliance file input, a
hidden/collapsed, read-only or disabled field, or one already typed in, and never submits the form. A
note in the page says how many fields it filled (or why it could not), and Indezy's new opportunity form for the page
opens beside it, unfocused, to keep the application. Another Indezy than the usual one (or a local one) is reached once
the browser allows its address, asked when the options are saved. Publishing it in the Chrome Web Store waits on a decision (TODO.md, Parked / Deferred Decisions).

## Monthly Activity Reports (CRA)

An accepted mission's page has an **Activity reports** card for the monthly compte rendu d'activité, and **Timesheets**
(`/activity-reports`) lists the missions in progress with theirs.

- Pick what to record from two menus, **Worked** (the default, a day worked without saying where, or **On site** or
  **Remote**) and **Absence** (**Full day** or **Half day**), or **Clear**, then tap the days: a day of the same kind
  tapped again becomes a half day (its morning), once more it is cleared, and a half day tapped with another kind takes
  it for its other half, so a day holds a morning and an afternoon of their own kinds (half on site and half remote,
  half worked and half absent; `period` `MORNING` or `AFTERNOON`, a half sent without one taking the first free). The
  calendar splits such a day on its diagonal; the PDF prints both places ("Sur site / Télétravail", "S/T" in the grid)
  and the half absence, and the totals, the invoice's days and the kilometres add the halves. **Fill business days** fills the empty business days with
  days worked, without saying where (`WORKED`); only a place picked records it. Weekends and French public holidays are
  shaded. Totals (days, on site, remote, absences, amount before VAT) update as you type; the on-site and remote ones,
  the PDF's split and the professional kilometres count only the days that say where. The card keeps one height from
  month to month, sized for its tallest (a month sent back for corrections: every calendar shows six weeks, and the
  room of the request, the brushes and the comment is kept), its actions at the foot, so the page does not jump.
- **Send for approval** locks the month and issues a validation link, valid 30 days. The mission's validator, one of
  the workspace's contacts with an email address (`Project.activityValidator`), is asked for on the first sending,
  among the ESN's and the client's contacts or added there, and kept for the months to come (**Approval:** on the card,
  **Change**; deleting the contact forgets it); **Send without email** goes without one. Indezy emails the validator the
  month with its PDF and two links, **Validate** and **Request corrections**, from the freelancer (answers go to them),
  once the month is saved (`ActivityReportEmails`); the links open the validation page at the name or at the
  corrections to describe (`?decision=`), the answer given there, so a mail scanner following a link decides nothing.
  The link is also shown once, to copy or to **Send by email** through the client email dialog. The client or ESN
  opens it without an account, signs with their name and validates, or requests corrections, saying which; a mission
  may also declare a second validator (`Project.secondaryActivityValidator`, e.g., end-client manager first, then ESN
  validator), advancing to the second validation step once the first approves. Each step is answered once, and the
  freelancer is emailed the answer. A month sent back shows the corrections to make above it and
  is open again. **Generate a new link** replaces a lost one, emailed to the validator too; **Reopen to edit** returns
  the month to draft and stops its link.
- **Download PDF** follows the template of the mission's ESN, else its client (title, portrait day list or landscape
  month grid, language, on-site / remote split, footer), optionally appends the month's **Weekly Mission Log** summary
  when requested, and prints who answered and when, a simple electronic
  signature. The freelancer's company heads it as on the invoices, from the same billing identity: the logo, name,
  tagline, address, email and phone beside the title, the legal mentions (legal form and capital, registration, SIRET,
  VAT number) in the page footer, so that a month with its comment and answer still fits one page.
- A month with days worked, unless sent back for corrections, can be [invoiced](#invoices).

**End the mission** records the day it ended and why; its reports, the CRA page, the dashboard, the yearly review and
the bench time then use that day as its last. **Resume** undoes it.

## Purchase Orders

A won mission's **Purchase orders** follow the client's orders and their amendments against its activity reports. An
order has a number, a start, an optional end and a ceiling in days, in euros before VAT, or both; **Add an amendment**
adds days, euros or a later end. Usage counts the days worked in the reports between start and end, at the daily rate.
From 80 % of a ceiling the order asks for an amendment, over 100 % it says it no longer covers the work, and the
dashboard lists running orders at 80 % or more.

## Invoices

**Invoices** lists the workspace's invoices with their status (draft, awaiting payment, overdue, paid, credited) and the
totals awaiting payment and overdue. **Revenue by client, last 12 months** shares the invoices issued in the last year
(excluding VAT, less their credit notes) between clients, largest first, and warns when one client paid half or more:
working mostly for one client weakens the independence URSSAF and the courts weigh before reclassifying a freelance
contract as employment. Each client's page, and the page of each opportunity it pays for (its ESN, else its client),
says how it really pays, from its paid invoices: "Pays in 52 days on average, 12 days late (4 paid invoices)"
(`GET /api/invoices/payment-delays`). A draft is made:

- **From an activity report**: a month with days worked, billed to the mission's ESN (else its client) in that client's
  report language, with the days at the daily rate. A rejected month cannot be invoiced, and a month only once.
- **By hand** (**New invoice**): a client, optionally a mission, a period, the language and up to 50 lines. A line with
  a negative quantity takes off (a discount, a deposit already invoiced); its price is never negative, as EN 16931
  asks, a quantity is never zero, and an invoice totalling less than zero is not issued (a credit note does that).
- **From a quote** (see [Quotes](#quotes)): its deposit invoice, then its final invoice.

A draft changes freely and its PDF says it is not an invoice. **Issuing** needs a complete
[billing identity](#billing-identity) and the client's address, takes a date (never later than today, never before the
last invoice), gives the year's next number with no gap (`<prefix><year>-0001`), sets the due date and freezes the
seller and buyer. An issued invoice can only be marked paid or unpaid, survives its mission or report (French law keeps
invoices ten years), and reads as overdue past its due date on the dashboard and in the digest. The PDF carries the
mentions French law asks, the VAT or its exemption, and the late payment penalties (at the billing identity's rate when
set, frozen with the seller). While overdue, an invoice states what it is owed on top (`lateFees`): its amount left to
pay, the days late, the interest at its rate (amount × rate × days late / 365, none without a rate) and the €40 recovery
indemnity (art. L441-10 and D441-5 du Code de commerce). Its menu's **Payment reminder** writes the reminder in the
invoice's language (its number, issue and due dates, the amount left to pay, the days late, the interest at its rate and
the indemnity, signed with the profile's name, to the client's accounts contact first when one reads so by
address, name or notes (`compta@`, invoicing, finance…); once the client was reminded, a **second reminder** recalling that day) to one of the client's contacts with an email, to open in the mail app,
copy, or send from Indezy with a copy to the freelancer, recorded in the contact's exchanges, the invoice then reading
**reminded on …** while overdue (`POST /api/invoices/{id}/reminded`, `invoices.reminded_on`; see
[Emails Sent From Indezy](#emails-sent-from-indezy)). Issued invoices and credit notes can also be emailed directly to a
client contact with their Factur-X PDF attached (`POST /api/invoices/{id}/email`), recording a `ContactInteraction`.

**Currency**: an invoice is in euros, or in US dollars, pounds sterling or Swiss francs for an international client.
In another currency its draft takes the value of one unit in euros at the issue date, which Indezy can look up live
from the European Central Bank reference rates (`GET /api/invoices/exchange-rate`) or the freelancer can type directly
(the bank's or the ECB's rate), without which it cannot be issued. The lines and totals are in that currency; the list
shows the euros beside, and the totals awaiting payment, overdue and by client are in euros. The PDF states the rate
and the amounts in euros, the VAT's included (art. 242 nonies A, annexe II du CGI); the Factur-X XML gives the
currency and the VAT in euros as well (BT-6, BT-111). The FEC entries are in euros with each line's amount in the
currency (`Montantdevise`, `Idevise`), a payment at the invoice's rate (an exchange gain or loss is the accountant's
to record), and the register gives the currency and the total in it. A credit note keeps its invoice's currency and rate. Quotes also support `EUR`,
`USD`, `GBP`, and `CHF` (carried over when converted to a deposit or balance invoice).

**Download as Word** gives an invoice, a credit note or a quote as a `.docx` laid out like its PDF from the same
content (`GET /api/invoices/{id}/docx`, `GET /api/quotes/{id}/docx`): the logo where the style puts it, the seller beside
the heading in the accent colour, the client, the lines, the totals, the mentions and notes, a quote's signature box and
its terms and conditions text on a new page, in the style's font, with the footer and the page number. It is written as
its XML parts, without a library. For an issued invoice it is a copy to read or archive: the invoice sent stays the PDF
(Factur-X), its number and contents frozen; a quote's terms PDF is not part of it.

**Word templates** (Profile → Billing, `GET/POST/DELETE /api/users/billing/templates[/{INVOICE|QUOTE}]`) replace that layout
with the freelancer's own: a `.docx` of 5 MB at most, without macros, checked by ClamAV, one for the invoices (credit
notes and deposit invoices too) and one for the quotes. Its placeholders (`GET /api/users/billing/templates/placeholders`)
are `{{document.title|number|issueDate|dueDate|period|validUntil|draft|currency|exchangeRate}}`, `{{seller.name|details|address|siret|vatNumber|iban|bic}}`,
`{{client.name|details|address|siren|vatNumber}}`, `{{totals.excludingVat|vat|toPay|excludingVatInEuros|vatInEuros|toPayInEuros}}`, `{{mentions}}`, `{{notes}}`,
`{{acceptance}}` and `{{logo}}`, `{{invoice.…}}` and `{{quote.…}}` standing for `{{document.…}}`, and the part between
`{{#lines}}` and `{{/lines}}` (its table row, or its paragraphs) is repeated per line with `{{line.description|quantity|unitPrice|vatRate|amount}}`;
a part between `{{#vatExempt}}` and `{{/vatExempt}}` shows only without VAT, after `{{^vatExempt}}` only with it. The help
center's **Document templates** article (`/help/document-templates`) lists every placeholder with its meaning and an
example, in both languages; `PlaceholderGuideTest` fails when it misses one the filler knows. **Download a template to
start from** (`GET /api/users/billing/templates/{INVOICE|QUOTE}/starter?language=FR|EN`, `StarterTemplate`) writes the
built-in layout as a `.docx` in the documents' font, accent colour (the quotes' own for a quote) and footer, every
placeholder in place (the logo, the seller and client, the number and dates, a lines table row between `{{#lines}}` and
`{{/lines}}`, the totals with the VAT only `{{^vatExempt}}`, the mentions, notes and, on quotes, the acceptance and a
signature box), in the **Order of the body** set (the signature box left out when it is): uploaded back as it is, it leaves nothing unknown nor missing. Its menu offers the documents' own layout or one of the three (`&theme=SIMPLE|MODERN|CLASSIC`: the modern one with a band of the accent colour across the top holding the logo and the title in white, the table header and the amount due filled with it; the classic one in a serif font, the logo centred, a rule under the heading and the mentions framed), and **A filled example** (`GET /api/users/billing/templates/{kind}/example`), the template filled with a sample numbered and dated today.

A **fillable PDF form** goes in the same place instead of a `.docx` (`PdfFormTemplate`, read by its `%PDF` start): its
fields are named after the placeholders, a field `number` inside a field `invoice` or a flat `invoice_number`, a line's
`line_description_1`, `line_amount_1`… for the first row, `_2` for the second, and a check box `vatExempt`. Refused
protected, with scripts that would stay in the PDF filled (document scripts, an action on opening other than going to a
page, triggers of the document or a page, a link that does more than open a page or a web address; the fields' own
scripts go with the flattening) or without any field; the analysis lists the fields known, those unknown and the mentions it
lacks. **Download as Word** then fills it in Liberation Sans (the field's size kept), flattens the form and answers a
PDF (`application/pdf`, the file name ending in `.pdf`): the lines past the form's rows and the mentions it has no field
for go on a page added at the end, the seller or the client by name and details. Like the Word copy it is a copy for the freelancer; the invoice sent stays the
built-in Factur-X PDF.
Word splits a typed placeholder across runs: a paragraph holding one is written as one run first, its breaks and tabs
kept. On upload the page shows the placeholders found, those unknown (left as written) and the mentions the template
lacks (number, date, seller, client, lines, totals, mentions), which the filled document adds at its end rather than
leaving out. **Preview** downloads it filled with the latest invoice or quote, or a sample one before the first
(`GET /api/invoices/template-preview`, `GET /api/quotes/template-preview`, 404 without a template). **Download as Word**
then fills the template; the PDF keeps the built-in layout and its style (the owner's choice: the template drives
the Word copy only).

**Create a credit note** on an issued invoice drafts one with the same lines, to reduce for a partial credit; it is
issued in the same numbering and cannot credit more than what is left. Fully credited, the invoice reads **Credited**.

### Bank Reconciliation

**Match my bank statement** on the Invoices page reads the CSV a bank exports (`POST /api/invoices/reconciliation` with
its text, 2 MB at most; `BankStatementCsv`, `BankReconciliationService`): the separator (`;`, `,` or tab) and the
header are found past any lines before it, the date, label and amount columns by their names in French or English (or a
credit column beside a debit one), amounts with a decimal comma or point, spaces and a currency sign, dates as
`31/12/2026`, `31-12-2026`, `31.12.2026`, `31/12/26` or `2026-12-31`. Each credit is matched with one invoice awaiting
payment at most (issued, not paid nor credited, not a credit note, issued on or before the credit's day, for its
total, in euros for another currency), by the strongest reason first: its number in the label (spaces and dashes
ignored), then its client's name in the label (each word of three letters or more), then the amount alone when no
other invoice awaits it. Nothing is recorded: the dialog lists every credit, the matches ticked, and **Mark N invoices
paid** records each kept one paid on its credit's day (`PUT /api/invoices/{id}/payment`, as by hand), unticking each
once paid: when one fails, those paid stay so on the Invoices page and trying again pays only the others. A connection to
the bank itself waits on Needs Input **Paid compliance providers**.

### Quotes

**Quotes** (`/quotes`) prepares fixed-price work (an audit, a training, a development): a draft names a client,
optionally a mission, the language, how long the offer holds (30 days by default, up to 365), an optional deposit on
order (1 to 100 %), notes and up to 50 lines. Its PDF says it has not been sent. **Send** needs a complete
[billing identity](#billing-identity) and the client's address, takes a date (never later than today), gives the year's
next quote number, apart from the invoices' (`D<year>-0001`), sets the day it holds until and freezes the seller, the
buyer and the payment term. The PDF states the VAT or its exemption, how long the offer holds, the deposit and its
amount, the payment term, the late payment penalties, that the quote is free, and a box for the client's signature
preceded by "Bon pour accord". The **Terms and conditions of sale** written in Profile → Billing (20,000 characters at
most, `quoteTerms`) follow on their own pages, the quote saying they apply; a sent quote keeps those it was sent with.
They can also be a PDF (`POST`/`DELETE /api/users/billing/quote-terms-file`, 5 MB and 20 pages at most, checked by the
platform's ClamAV, refused with a password), whose pages are appended after the quote; each upload is a new file
(`GET /api/users/billing/quote-terms-files/{id}`), so a sent quote keeps appending the one it was sent with. A sent quote is then **Accepted by the client** or **Refused by the client**, and reads
**Expired** past its validity until then. While sent, **Follow up** writes to one of the client's contacts in the quote's
language (its number, date, amount before VAT and the day it holds until, or, expired, an updated quote offered), through the
same email as the payment reminder (mail app, copy, or sent from Indezy). Finalized quotes can also be emailed directly
to a client contact with their PDF and attached terms (`POST /api/quotes/{id}/email`), recording a `ContactInteraction`. An accepted quote that asks a deposit gets **Invoice the deposit**: a draft
**deposit invoice** (facture d'acompte, Factur-X type 386) of that share of the amount before VAT, one line per VAT rate
of the quote, numbered with the other invoices once issued. **Invoice the balance** then drafts, once, the final invoice
with the quote's lines, client, mission and language, stating "Selon devis N° …", less each issued deposit invoice line
for line ("Acompte facturé N° … du …", quantity −1); it waits until the deposit invoice is issued, a credited deposit is
not taken off, and deleting the draft lets the quote be invoiced again. The page totals the sent quotes awaiting an answer and
the share of answered quotes accepted. Quotes are part of the data export.

### Revenue ceilings

**Ceilings {year}** on the Invoices page measures the year's revenue received (excluding VAT, on the day each invoice was
paid, less the credit notes issued on it by then, in euros) against the ceilings that change by law
(`GET /api/invoices/ceilings?year=`, `RevenueCeilingService`): the micro-entreprise ceiling for services (a
micro-entreprise only) and the VAT franchise thresholds (while exempt from VAT). From 80 % of a ceiling it says so; past
the micro-entreprise ceiling once, that a second year past it ends the regime on the next 1 January, and past it two years
in a row, the day it ends; past the franchise's base threshold, that the franchise ends on the next 1 January, past its
higher threshold, the day it was passed, and when the year before passed the base threshold, that it ended on 1 January.
What issued invoices still owe is given beside it, counted on the day it is paid. The card shows only when a ceiling
applies. The figures are a table per year in the code (`FrenchFigures`, updated each January from
service-public.gouv.fr; a year without its own figures uses the latest known): for 2026, 83 600 € for the
micro-entreprise and 37 500 € (41 250 € in the year) for the franchise, both for services (BIC services and BNC); for
2025, 77 700 €, 37 500 € and 41 250 €. The same table gives the micro-entrepreneur's 2026 contribution rates (BNC under
the SSI 25.6 %, under the CIPAV 23.2 %, BIC services 21.2 %).

### URSSAF contributions

**URSSAF declarations {year}** on the Invoices page estimates the contributions on the year's revenue received (as
**Ceilings** counts it) (`GET /api/invoices/contributions?year=`, `ContributionService`). For a micro-entreprise it
lists each month or quarter so far, the one to declare now first: the revenue received in it, the contributions at the
official rate of its activity (2026: 25.6 % for a liberal activity under the SSI, 23.2 % under the CIPAV, 21.2 % for
commercial services; plus 2.2 or 1.7 points of income tax with the versement libératoire) and the deadline: the end of
the next month when declaring monthly; 30 April, 31 July, 31 October and 31 January when declaring quarterly. A period
ended and not yet due reads **To declare by …**. Profile → Billing → **URSSAF contributions** sets the activity, the
frequency (monthly by default), the versement libératoire and the member's own rate in percent of the revenue, which
replaces the official one. For an EI under the real regime affiliated with the SSI (its activity not the CIPAV's) and
without an own rate, the year's contributions are computed on its profit so far, the revenue received less the
deductible expenses (**Expense reports**), at the rates applying from 2026 (`IndependentContributions`;
entreprendre.service-public.gouv.fr F33351, checked on 2026-11-24): the base is the profit less a flat 26 % abatement;
health and maternity on a rate rising with the base (0 % under 20 % of the PASS of 48,060 €, then in straight lines to
1.5 % at 40 %, 4 % at 60 %, 6.5 % at 110 %, 7.7 % at two PASS and 8.5 % at three, the table being followed where the
page's formula for the last band disagrees), daily allowances 0.5 % from 40 % of the PASS, the base pension 17.87 % up
to the PASS and 0.72 % on the whole base, the supplementary pension 8.1 % up to the PASS and 9.1 % up to four,
disability and death 1.3 % up to the PASS, family allowances rising from 0 % at 110 % of the PASS to 3.1 % at 140 %, the
CSG and CRDS 9.7 %, and the training contribution 0.25 % of the PASS; each line is listed, with the profit and the base.
Not estimated: a base past three PASS (the card then gives the profit and asks for an own rate), the first two years'
flat amounts and the minimum contributions of a very low income (the own rate then stands in). An EURL's majority manager gets the same computation (entreprendre.service-public.gouv.fr
F38152, the same rates) on the pay of the year they give in Profile → Billing → **My pay this year**
(`billing_manager_pay`, before contributions; an EURL taxed as a person gives its profit there) and their dividends past
10 % of the share capital (**Dividends this year**, `billing_manager_dividends`). A SASU president gets the payslip's
contributions on the gross pay of the year they give (**My gross pay this year**, the same column; dividends bear none),
at the payroll rates of 1 January 2026 (`PresidentContributions`; open.lefebvre-dalloz.fr's table, the employee rates
matching entreprendre.service-public.gouv.fr F2302, checked on 2026-11-24), the company's share and theirs line by line,
with the net before income tax: health 13 %, autonomy 0.30 %, family allowances 5.25 % (the full rates, the reduced ones
not applied), old-age 2.11 % + 0.40 % on the whole pay and 8.55 % + 6.90 % up to the PASS, FNAL 0.10 % up to the PASS,
social dialogue 0.016 %, accidents at work at the company's rate (**Accident-at-work rate**, `billing_accident_rate`,
left out without it), CSG and CRDS 9.7 % on 98.25 % of the pay up to four PASS, Agirc-Arrco 4.72 % + 3.15 % up to the
PASS and 12.95 % + 8.64 % up to eight, CEG 1.29 % + 0.86 % and 1.62 % + 1.08 %, CET 0.21 % + 0.14 % past one PASS. Left out:
unemployment, AGS and Apec (a president is not covered), the contributions that depend on the staff (training,
apprenticeship, the mobility levy from 11 employees, the executives' death insurance) and the payroll tax (not due when
charging VAT). For another legal form (SARL, portage), the own rate (from the URSSAF simulator, linked) gives the year's estimate, the card staying away without
one. A year whose official rates are not in
`FrenchFigures` yet says so and asks for an own rate. The amounts are estimates: URSSAF's declaration counts.

The official rates are kept as one table per year (`FrenchFigures`, `IndependentContributions`, `PresidentContributions`), the new year's added each January once URSSAF publishes them (decided 2026-11-29). A year after the latest table, as in January before it is added, is estimated at the latest year's official rates: `figuresYear` names that year and the card says the new year's rates are not in Indezy yet; never a later year's rates for an earlier year.

### Tax Calendar

**Tax calendar** on the Invoices page lists the deadlines of the next twelve months beside the URSSAF declarations
(`GET /api/invoices/tax-calendar`, `TaxCalendarService`): the CFE, paid by 15 December (its amount is on the notice; none
for portage); and, while charging VAT under the simplified regime with a year closed on 31 December, the two VAT
instalments, in July (55 % of the year before's VAT) and December (40 %), by month as the notice gives the day, and the
annual return (CA12) with the balance by the second working day after 1 May, each estimated from the VAT on the payments
received, before the VAT on expenses. A day falling on a weekend or a public holiday moves to the next working day. The
rules are service-public.gouv.fr's (checked on 2026-11-23). For a micro-entreprise or an EI without the versement
libératoire, the income-tax instalments (prélèvement à la source) are listed too, debited on the 15th: the next three
months when monthly, or 15 February, 15 May, 15 August and 15 November when quarterly (Profile → Billing → **Income-tax
instalments**, `incomeTaxFrequency`; impots.gouv.fr, checked on 2026-11-24), their amount the tax administration's.
Under the normal VAT regime (Profile → Billing → **VAT regime**, `vatRegime`: simplified, normal monthly, or normal
quarterly when the year's VAT stays under 4,000 €), the instalments and the annual return give way to the VAT return
(CA3) of each period, due the month after it: the next three when monthly, those of the next twelve months when
quarterly, each with the VAT on the payments received in its period so far (none for a period not begun). Its day is
impots.gouv.fr's ("Dates limites de transmission des CA3", checked on 2026-11-24), read from the billing address's
postcode, the legal form and the last name or the SIREN: in Paris (75), Hauts-de-Seine (92), Seine-Saint-Denis (93) and
Val-de-Marne (94), an individual business the 15th (last name A to H) or the 17th (I to Z), a company the 19th (SIREN
00 to 68), the 20th (69 to 78) or the 21st (79 to 99); elsewhere, an individual business the 16th (A to H) or the 19th
(I to Z), a company the 21st. Without the postcode, the name or the SIREN it needs, only the month shows.

### Expense Reports

**Expense reports** (**Notes de frais**, `/expenses`, in the menu after **Activity reports**) records the business
expenses month by month, as the activity reports go: first its receipt or invoice, required for every expense but a
mileage allowance (a PDF, PNG, JPEG or WebP file of 10 MB at most, its type read from its content; uploaded on its own,
`POST /api/expenses/receipts`, then named by the expense saved, `receiptId`, and shown in the page from the dialog or the
expense's menu; a receipt replaced or an expense deleted takes its file along, one no expense took for a day goes at
night, and a workspace holds 20 waiting at most; an expense written before receipts were asked reads **no receipt**
until one is added). With AI set up, a new expense's receipt is read as soon as it is added
(`POST /api/expenses/receipts/{id}/reading`, the **Reading a receipt** task, Haiku unless another model is chosen): the
photo or PDF goes to the model, a photo over 3.7 MB scaled down to 1,568 px as a JPEG first, and what it reads fills what
is still empty or untouched, the date, the category, the amount, the VAT rate (or, for a receipt mixing rates, **Several
rates or other** with the VAT read) and the merchant as the notes, under **Filled from the receipt: check before
saving.**; only what an expense may hold is kept (a day of the last five years and not after today, an amount of
999,999.99 at most, one of the French rates with its VAT computed as the server does, never a mileage allowance).
Without AI, or when nothing is read, the expense is typed as before, without a message; an expense being changed, or
written again after a save that failed, is not read. Then the date, a category picked by group, none beforehand
(transport: train, plane, taxi or ride-hailing, public transport, car rental, fuel, tolls, parking, other travel;
accommodation, meals alone and with clients, mileage allowances; workplace: telework, coworking, IT hardware, software
and subscriptions, office supplies, phone and internet; services: training, books and documentation, insurance, bank
fees, professional fees, postage; other), the amount VAT included, its VAT rate among the French ones (20, 10, 5.5, 2.1
or 0 %, `vatRate`), from which the VAT it includes is computed (amount × rate / (100 + rate), to the cent, by the server
whatever VAT is sent), optionally a won mission and notes. A new expense takes its category's usual rate until one is
picked (10 % for passenger transport, hotels and restaurants, 5.5 % for books, none for insurance, bank fees, postage and
mileage allowances, 20 % otherwise); **Several rates or other** (a receipt mixing rates, another country's) takes the
VAT typed instead, never more than the amount. An expense written before the rates opens on the rate its VAT matches to
the cent, or with its VAT typed. An expense of a mission can be **rebilled to the client** (`rebillable`): the invoice
drafted from the mission's activity report of that month (`POST /api/invoices/from-report`) adds a line per expense to
rebill and not rebilled yet, after the days ("Frais refacturés : Train du 5 octobre 2026", or "Expense rebilled: …" in
English), at its amount before VAT and the invoice's VAT rate when the seller charges VAT (the expense's VAT recovered),
its whole amount without VAT when exempt. Rebilled, the expense records its invoice (`invoiceId`, **refacturé** in the
list) and can be neither changed nor deleted until that draft is deleted, which frees it for the next one; the others
stay an internal cost (**à refacturer** until invoiced). A **mileage allowance** is written by its distance
(`distanceKm`, 1 to 99,999 km) instead of its amount and VAT, priced by the server from the kilometre scale
(`KilometreScale`, the one of the professional kilometres below) for the vehicle of Profile → Preferences, kept on the
expense (`vehicleType`, `vehicleHorsepower` as the scale reads it, `vehicleElectric`): the scale's amount depending on
the year's whole distance with a vehicle, the
year's allowances are priced again on every change, in the order driven, each the scale's amount for the distance up to
it less that for the distance before, so that they add up to the scale's amount for the year (past 5,000 km the rate
falls: 993 € for 2,000 km after 4,000 with a 5 CV car); one rebilled on an invoice keeps its amount, its distance still
counting, and each vehicle's distance counts apart (a motorcycle's or a moped's rate falls past 3,000 km: 550 € for
2,000 km after 2,000 on a 3 to 5 CV motorcycle). Without a vehicle in the profile (a car or a motorcycle without its
horsepower, a moped needing none) the dialog says to set it, linking
Profile → Preferences (`/profile?tab=preferences`), and the server refuses one (400); the dialog shows the allowance the
distance comes to after the year's distance before it, and the list the distance. With a mission picked, the dialog
offers its distance (`GET /api/commute/project/{id}`, the road distance by car, or the straight line when no road was
looked up, said as such): **One round trip** (twice the one-way distance, to the kilometre) and, when the mission's
activity report of the allowance's month counts days on site, that month's days times the round trip (**November: 12
days on site, 552 km**); a click fills the distance. An allowance typed before keeps its
amount until it is changed, written then by its distance. The month and the category organize them: the label they were once written with
is optional (`label`, kept on the expenses that have one and shown first). The page moves from month to month (never
past this one; a new expense starts today in this month, on the first of an earlier one, and the month of the one saved
is shown) and lists that month's expenses with their total. **Expense report (PDF)** beside the month downloads it as a
note de frais (`GET /api/expenses/report/{year}/{month}?language=FR|EN`, the page's language; `projectId` for one
mission's expenses alone, offered in the button's menu once the month's expenses went to missions, the file then named
after the mission; `ExpenseReportPdfRenderer`): headed with the company as the activity reports and invoices are
(logo, name, address, contact, the legal mentions in the footer), the consultant, the period and the mission, a numbered
line per expense in the order spent (its category, its label and notes, a mileage allowance's distance and vehicle, its
mission, **à refacturer**, its amounts before VAT, VAT and VAT included), the totals (with what is to rebill and the
mileage allowances among them), then each receipt after it in the expenses' order, under a caption naming its number,
day, category and amount: a PDF's pages as they are, a photo on a page of its own, and a page saying so for one that
cannot be attached (a protected PDF, a WebP photo); the file is `note-de-frais-2026-03.pdf` (`expense-report-…` in
English). It totals the year, its VAT and what the expenses cost
net, by month (each month a button that shows it) and by category, and says what they change under the legal status of
**Profile → Billing** (`GET /api/expenses/summary/{year}`):

- **Micro-entreprise**: not deductible, the flat allowance on the turnover already counts them; they cost their full amount.
- **EI au réel, EURL, SASU, SARL, SAS**: they lower the taxable profit by their amount, less the VAT recovered when the
  seller charges VAT; they cost that much times the profile's reversion rate (55 % when none is set), the rest being
  charges and tax not paid.
- **Portage**: the portage company reimburses them as professional expenses out of the turnover, before charges; they
  cost that much times the reversion rate.
- **No status**: only recorded, with a link to set it.

The expenses to rebill to a client (`rebilled`, VAT included) cost nothing, the client paying them back: they are left out
of what the expenses cost net, still lowering the taxable profit since their rebilling is turnover, and the page says how
much they are ("Dont 114,00 € refacturés à vos clients").

Expenses are part of the data export and go with the account.

### Billing Identity

**Profile → Billing** holds the seller's legal name and form, SIRET, VAT number and rate (20 % by default) or VAT
exemption (franchise en base, the default), a company's capital and registration, the billing address, IBAN and BIC,
the payment term (30 days by default, 60 at most), the invoice prefix (`F` by default) and the late-payment interest rate
the freelancer's terms state (0 to 100 % a year; left empty, the PDFs state the ECB rate plus 10 points without a figure). An IBAN with wrong check
digits, a SIRET without 14 digits or a malformed VAT number or BIC is refused. Invoices can be issued once a SIRET, an
address, an IBAN and, when VAT applies, a VAT number are set. Under portage the portage company invoices, so Indezy
does not. An **Accent colour** (`accentColor`, #RRGGBB, refused under a 3 to 1 contrast on white as too pale to read or
print) draws the title, the table header and the rules of invoices, credit notes and quotes; it is part of the seller
frozen at issue, so an issued document keeps the colour it had. A **Logo** (`POST`/`DELETE /api/users/billing/logo`, a
PNG or JPEG of 2 MB at most, scanned by ClamAV and drawn anew at most 600 pixels on its longest side) is printed on the left above the seller,
or centred or on the right above both the seller and the title (`logoPlacement`), small, medium or large (`logoSize`:
110 by 38, 160 by 56 or 220 by 80 points at most), both frozen at issue; each upload is a new logo (`GET /api/users/billing/logos/{id}`), so issued documents, which keep the id
they were issued with, still print theirs. Logos go with the workspace. The **Font of invoices and quotes** (`font`) is Liberation Sans or Liberation Serif, both
bundled under the SIL Open Font Licence and embedded as Factur-X needs, frozen at issue, or the workspace's own:
**Upload my font** takes a TrueType file of 5 MB at most and optionally its bold face (`POST /api/users/billing/font`,
`file` and `bold`), refused when its OpenType outlines are CFF (PDFBox embeds TrueType ones), when its licence flags
forbid embedding (OS/2 `fsType` restricted or bitmap-only) or when it lacks letters a French invoice prints (accents,
€, guillemets), and checked by ClamAV, as it goes into the documents sent to clients; it becomes the documents' font (`font` CUSTOM, `fontFileId`, `fontFamily`), the regular face printing
the bold text when no bold one was given. Each upload is a new file, frozen with the seller at issue; **Remove** (`DELETE
/api/users/billing/font`) goes back to Liberation Sans, and issued documents keep theirs. Word copies name its family.
A **Letterhead** (`POST /api/users/billing/letterhead`, a PDF of 5 MB at most) is drawn under every page of the invoices
and quotes, its first page under a document's first page and its second (or the first again) under the others, never
under a quote's appended terms PDF; it is refused unless it has one or two upright A4 pages, no password, no script or
action, and every font embedded (so that Factur-X stays PDF/A), and it is checked by ClamAV. Each upload is a new file
(`GET /api/users/billing/letterheads/{id}`), frozen with the seller at issue (`letterheadId`); `DELETE` stops using it.
The document is drawn in its usual place, or within **Room for its header** and **Room for its footer** when set (0 to
120 mm, `letterheadTop` and `letterheadBottom`, never less than the usual 14 mm, the footer line and page numbers just
above the room kept at the bottom), frozen with the seller at issue: a letterhead leaves the rest of the page free.
The **Layout** (`theme`, frozen at issue) is **Simple** (black on white, the logo above the seller), **Modern** (a band of
the accent colour, or a dark slate without one, across the top with the logo and the title in white, the table header
and the amount to pay filled with it) or **Classic** (Liberation Serif unless a font was uploaded, the logo centred, a
thin rule under the header and above the footer, every other line shaded and the bank details framed). Word copies keep
the built-in layout without the theme. **Preview** draws every page of an invoice in the style the form holds, saved
or not, as images (`POST /api/invoices/style-preview?page=N` with the form's identity, PNG, the page count in
`X-Preview-Pages`; the first six pages drawn): the latest invoice's client and lines, or a sample's before the first,
numbered and dated as if issued today, with the form's notes; the stored logo, font and letterhead are used, the form
setting the rest. **Preview a quote** draws a sample quote the same way (`quote=true`): its own colour and layout, its
notes, signature box and terms as the form sets them. Once shown, the preview is drawn again 0.8 seconds after each
change to the form, the blocks' order or their style, so the page seen is the one the server sends. **Quotes have their own colour and layout** gives the quotes a **Quotes' layout** and a
**Quotes' accent colour** (`quoteTheme`, `quoteAccentColor`, refused too pale like the other; null for the invoices'
ones), frozen with the quote's seller when it is sent, everything else shared; **Preview a quote** draws the preview in
them (`?quote=true`). **Order of the body** lists the blocks under the seller, the heading and the client (`bodyBlocks`: `LINES` with the totals, `MENTIONS`, `NOTES`, `SIGNATURE`; `BodyBlock`), each dragged by its handle or moved up or down with its arrows, printed in that order by the PDF, the preview and the Word copy of invoices and quotes; the lines, mentions and notes are always kept (a missing one goes back after the block that usually precedes it), only the quotes' signature box can be left out (**Printed** unticked); stored only when it differs from the usual order, and frozen with the seller at issue (`seller_body_blocks`). The lines table can have its header filled with the accent colour and every other row shaded whatever the layout (`blockStyles.LINES`, `framed` and `shaded`). A quote's signature box takes a height (`blockStyles.SIGNATURE.size`: small as usual, one and a half times or twice as tall) and a side (`align`: the right as usual, the left or the centre), in the PDF and the Word copy. The mentions and the notes take their own style there (`blockStyles`, `BlockStyle`: **Size** small, normal or large, **Alignment** left, centred or right, **Font** the documents', the sans-serif or the serif one (its faces loaded and embedded only when a block asks for them, named on the Word copy's runs), **Colour** the text's, the accent colour or grey, **Bold**, **Framed** and **Shaded**), drawn by the PDF (the frame and the grey under the whole block when it fits a page) and by the Word copy (a one-cell table when framed or shaded), stored only when it differs from the layout's and frozen at issue (`seller_block_styles`). A **Line under your name** (`header`, 150 characters: a tagline or contact details) is
printed under the seller's name, frozen at issue too. A **Footer** (`footer`, 200 characters, such
as the website and phone) is written small at the foot of every page, also frozen at issue; every document of several
pages (invoices, quotes, activity reports, dossiers) numbers them "1/2" at the bottom right. **Header and footer of the pages** adds the footer's centre and right zones (`footerCenter`, `footerRight`, the footer above being the left one) and a header on the pages after the first (`pageHeaderLeft`, `pageHeaderRight`), 200 characters each, written small on invoices and quotes, in the PDF and the Word copy (as its footer and a header skipping the first page), frozen at issue: text with placeholders, `{{logo}}` (the logo, 12 points high in the PDF and 14 in the Word copy, before the zone's text; left out without a logo), `{{page}}` and `{{pages}}` (the page's number and the count, Word's page fields in the Word copy), `{{document.title}}`, `{{document.number}}`, `{{document.issueDate}}`, `{{document.dueDate}}`, `{{seller.name}}`, `{{seller.siret}}` and `{{seller.vatNumber}}`; a right footer left empty keeps the page number there. The placeholders are inserted from the buttons under the zones' hint, never typed: each goes into the last zone focused, where its caret was. The **Notes a new invoice
starts with** and **Notes a new quote starts with** (`invoiceNotes`, `quoteNotes`, 2,000 characters) fill the notes of
a draft created without any, by hand or from an activity report; credit notes keep their own.

### Factur-X

Issued invoices and credit notes download as **Factur-X**: a PDF/A-3B carrying the same data as an attached
`factur-x.xml` (EN 16931 profile). Drafts stay plain PDFs. Sending through an approved e-invoicing platform is planned.

### Accounting Export

**Export for the accountant** on the Invoices page exports a year of issued invoices, credit notes and recorded business
expenses as **Journal entries (FEC)**, the file French accounting tools import (sales journal `VE` with clients on
`411000`, services on `706000` and VAT on `445710`; purchases journal `AC` with deductible VAT on `445660` and
supplier/owner accounts `401000`/`455000`; payments in the bank journal `BQ` on `512000`), or as an **Invoice register**
spreadsheet in the interface language.

## Compliance Documents

**Documents** keeps the papers ESNs ask for and shares them through one link.

- **Add a document**: URSSAF vigilance certificate, company registration extract (Kbis), professional insurance, bank
  details (RIB), identity or other (with a label), with its dates, as a PDF, PNG or JPEG of 50 MB at most (the type read
  from the content, checked by ClamAV since packs hand it to others). Without an expiry, an URSSAF certificate expires six months after issue and a registration
  extract three. Up to 30 documents.
- Documents expired or expiring within 30 days show on the dashboard (**Documents to renew**).
- **Share** picks a recipient, documents and a duration (7, 14 or 30 days); up to 20 links can be open. The link is
  shown once, its openings are counted, and **Revoke** closes it. The shared page needs no account.

### Training Record

The Documents page also keeps the **trainings** followed or planned: title and provider, dates, hours and cost, the
certification obtained with its end (valid, expiring within 30 days, expired, or without end, as documents are), and the
funding asked to the training fund (FIF PL for liberal professions, AGEFICE for traders, an OPCO or another body) with
its status (to request, requested, accepted, refused, paid), the fund's deadline for the request and the amount funded.
The deadline is typed from the fund's rules of the year, which Indezy does not encode. A request still to send within 14
days of its deadline, or past it, is shown in red and listed in the dashboard's reminders; valid certifications appear on
the [public profile](#public-profile). `GET`, `POST`, `PUT` and `DELETE` on `/api/trainings` keep them, 200 per
workspace, and the account export carries them.

## Dashboard And Analytics

The dashboard (`/dashboard`) unifies the **Overview**, **Opportunities** list (`?view=list`), and **Kanban** (`?view=kanban`)
modes behind a single top-level navigation entry, scoped by the [season](#job-hunting-seasons) picker. Legacy `/projects`
list links redirect to `/dashboard?view=list` while preserving all filter query parameters, and direct opportunity routes
(`/projects/new`, `/projects/map`, `/projects/:id`, `/projects/:id/edit`) remain unchanged. **Customize** shows, hides
and orders its six overview blocks, saved with the account; **Usual layout** resets them.

- **Key figures**: opportunities, average rate, estimated revenue of accepted missions (218 working days a year when a
  mission states none, up to the day it ended), the part still to come, active opportunities, and the target rate
  against the accepted missions' average.
- **Charts**: opportunities by stage and work mode, and the negotiated rates.
- **Reminders**: interviews this week, overdue invoices (each with its **Payment reminder** and the day of the last one), follow-ups due, stale opportunities, missions ending within six
  weeks, order renewals within the notice period (30 days by default; each counted from the mission's start, none once the mission is over by then), purchase orders near their ceiling, documents to
  renew, contacts without activity for six months, and "on this day" anniversaries. Each renewal also shows the current
  daily rate and the market median of the mission's first skill in the offer feed, with **Ask for the new rate**, which
  opens the opportunity's email on the built-in **Rate review at renewal** template.
- **Stages to update**: an exchange from a contact, recorded on an open opportunity in the last 21 days and not before
  the opportunity last changed, whose words turn it down ("non retenu", "pas donner suite", "poste pourvu", "not
  selected", "unfortunately"...) suggests **Move to Abandoned**, and one asking for an interview ("entretien", "visio",
  "disponibilités", "interview"...) while it is at first contact suggests **Move to Interview**; one per opportunity,
  from its latest such exchange, with the words quoted. **Leave it** hides it on that device (`statusSuggestions` in the
  dashboard's stats, words only, no AI).
- **This week's goal** (the bench planner), first among the reminders while the running mission ending soonest ends
  within 12 weeks, or between missions: when it ends, how many opportunities to add this week (8 within 4 weeks or
  between missions, 5 within 8, 3 beyond, two fewer for each at the interview or offer stage, at least 1), those added
  since Monday against it, the opportunities under way, and how long nothing was added once it is a week or more; with
  **Find offers**, **Add an opportunity** and **Announce my availability (AI)** (`POST /api/ai/availability`): a
  LinkedIn post and a shorter network post from the profile and the day after the mission ends (else the profile's
  availability date), editable, to copy, the network one kept as a network draft on request; nothing is posted. Below,
  **Email my ESN contacts** works without AI: see [Emails sent from Indezy](#emails-sent-from-indezy). A running
  open-ended mission shows none.
- **Recommended for you** (**New offers** without profile skills): the five unseen offers matching the profile best (the five newest without skills), with a matching profile ranked in one list with the missions members pass on that fit it best (35 or more, not in the pipeline, the network's **Best match first**): each by its score, an offer's moved by up to 5 points by its rate against the market median (a fifth of the gap), five at most; a mission opens its post.
- **Analytics**: [trends](#trends), outcomes and refusal reasons, source ROI, conversion funnels (overall and by source,
  client type and ESN), asked against obtained rates by year, bench time with its cost, time to signature per client or
  ESN, skills in demand and the year's prospection activity.
- **Recent opportunities**.

**Prospection activity** shows the last year as GitHub does: a tile a day (opportunities created and interview steps
held), a column a week from Monday, the months above and Monday, Wednesday and Friday beside, shaded in five steps, with
the year's total, the days with activity, the longest run of active days and the busiest day. A tile grows on hover or
focus and tells its day: the date, how many opportunities and interviews, and the first five of them with their client;
a click (or Enter) keeps its card open, each opportunity a click away, and Escape closes it. The arrows move a day up or
down and a week left or right, Home and End to the first and last day. The tiles share the card's width; on a phone the
year scrolls, opening on the latest weeks, the weekdays staying in view.

### Trends

**Last 90 days** compares opportunities added, interviews held, missions won and their average rate with the 90 days
before, in percent with the earlier value, for the selected season.

The analytics also show a **Commute** card once a trip is known (the driving list of
[Commute-Time Sorting](#commute-time-sorting)): the average monthly hours there and back of the open opportunities and
of the won missions, the share of days remote across both, and, when both exist, the average daily rate of the missions
over 20 hours a month against the shorter ones.

## Yearly Review

**Year in review** (`/review`) sums up a calendar year back to 2000: revenue, days worked, average rate and missions
against the year before; each mission of the year with its days (from its activity reports, else estimated and marked
with an asterisk); opportunities added, won and refused with the reasons; the five skills asked most; and the network
added. **Download PDF** exports it on one A4 page.

## Reversion Rate Calculator

The taux de réversion is the share of the gross daily rate the freelancer keeps. The opportunities list sets it, or
derives it from the income tax (100 % less the social charges and the tax; 55 % with 40 % of charges and 5 % of tax by
default), saves both on the profile, and shows the net daily, monthly and yearly revenue and the workable days net of French public holidays. The social
charges are the URSSAF rate when one is known (the micro-entreprise's official rate for its activity, the versement
libératoire included, or the member's own rate, as **URSSAF declarations** gives it, see
[URSSAF contributions](#urssaf-contributions)), else 40 %; a rate the member never set follows it.

## Commute-Time Sorting

**Sort by → Commute time** on the opportunities list orders missions by their monthly commute, by car or public
transport: one trip from the profile's address to the client's, at rush hour, there and back, times the days on site
(none when remote, listed first; else the mission's days, else 20 less its remote days, else 20 on site or 10 hybrid). A
mission without a time says why.

Without a Google Maps key (production's choice: free), both addresses are located through the national address search
(IGN's Géoplateforme, each address searched once and kept; after a failure the search is left alone for a minute, as
the communes' service is, so a list of opportunities waits on one timeout, not one an address) and the trip is estimated
from the straight line: roads 1.3
times longer; a car at 30 km/h for the first 5 km, 70 up to 20 km and 100 beyond, plus 5 minutes; public transport at 18
km/h for the first 10 km, 45 up to 40 km, 70 up to 150 km and 200 beyond (high-speed rail), plus 15 minutes (each speed
covers only its own kilometres, so a longer trip never takes less time). At rush hour (a weekday at 8:30) a car's first
10 km take 1.2 times as long and the rest 2.7 times on a trip touching Île-de-France (Issou to Montrouge: about 50
minutes, 1 h 45 at rush hour), 1.4 times elsewhere; public transport 1.15 times. The list shows `≈ 50 min (≈ 56 km) · ≈
1 h 45 at rush hour` marked **estimation**. With a key (set up as [Development](./development.md) describes), Google's
Distance Matrix gives the time and its time in traffic for that departure, answers kept a week.

An opportunity's **Place of work** (optional, up to 255 characters, shown on its page) is where its commute goes instead
of the client's address: a campus, La Défense, an ESN's premises. An offer added from the feed or from its link fills it
in with the offer's postal code and town (`92400 Courbevoie`).

The opportunity page shows a **Commute** card: the trip one way by car and by public transport with its distance,
off-peak and at rush hour, the month's time there and back, and what each remote day a week gives back on the quickest
way (`Each remote day a week gives you back 13.3 h a month.`), from `GET /api/commute/project/{id}`. A fully remote
mission shows its trips alone, saying no day on site is counted: it costs nothing a month and sorts first. Each Kanban
card carries its place with the distance (`Montrouge · ≈ 56 km`) and a chip with its drive off-peak then at rush hour
(`≈ 50 min – 1 h 45`), read from the same sorted list.

With the opportunity's daily rate, each way there also shows its **effective daily rate**: the rate less, on each day on
site, the hours there and back at rush hour priced at the rate's hourly rate (7 hours a day) and the day's cost, spread
over the month's 20 working days. The cost comes from the profile: **Cost per kilometre driven** (0 to 5 €, the round
trip's kilometres) and **Monthly transport pass** (0 to 1,000 €, spread over the days on site); without them only the
hours count, and the card says so.

### Opportunity Map

**Map** on the opportunities list opens `/projects/map`: each opportunity still on the board at its place of work or its
client's address, as a pin coloured by stage around the home address, on OpenStreetMap tiles (no key, its attribution
shown). A pin's popup names the role, the client, the stage and the place, and opens the opportunity. The places are
located on the server by the same address search as the commute estimate (each address once, then kept); the page says
how many opportunities could not be placed, and links the profile when it has no home address
(`GET /api/commute/map/{freelanceId}`). The list stays the main view on a phone.

### Professional Kilometres

**Professional kilometres** on the Timesheets page downloads this year's or last year's kilometres as CSV for the
accountant to claim mileage (frais réels or indemnités kilométriques): a row per month and mission with the client, the
days on site of its validated activity report (half days counting half), the round trip by car and their product, then
a total per client (its days on site and kilometres, clients by name, those without a known route left out) and the
year's total (`GET /api/commute/kilometres/{freelanceId}/{year}?language=FR`, French decimals and headers, or `EN`). A
mission whose route is unknown keeps its days with the kilometres left blank; client names stay text in spreadsheets.
With the vehicle given in Profile → Preferences (`vehicleType`: a car, its fiscal horsepower 3 CV and less to 7 CV and more; a motorcycle, 1 or 2 CV, 3 to 5 or more than 5, kept as 2, 5 or 6 in `vehicleHorsepower`, asked before saving; or a moped, without horsepower; and whether it is electric, `vehicleElectric`; none is a car, as before the two-wheelers), a last line gives the amount on the tax administration's kilometre scale for the year's total, naming the vehicle (`KilometreScale`: for a car, up to 5 000 km a rate per kilometre, from 5 001 to 20 000 km a rate plus a fixed amount, beyond a rate; for a motorcycle or a moped the same by 3 000 and 6 000 km, d × 0.395, d × 0.099 + 891, d × 0.248 for 1 or 2 CV, d × 0.468, d × 0.082 + 1,158, d × 0.275 for 3 to 5, d × 0.606, d × 0.079 + 1,583, d × 0.343 beyond, d × 0.315, d × 0.079 + 711, d × 0.198 for a moped; 20 % more for an electric vehicle), the scale of BOI-BAREME-000001 for the 2022 incomes, still the one impots.gouv.fr's simulator applies (checked 2026-11-24) and unchanged for the 2025 incomes (service-public.gouv.fr, 9 April 2026). The expenses' mileage allowances are priced with it too.

## Filtering And Search Surfaces

Every list filters as you type: opportunities, clients (words, type, city), contacts (words, client), sources (words,
type, usefulness) and the archive. The global search is under [Keyboard Shortcuts](#keyboard-shortcuts).

## Keyboard Shortcuts

`Alt+Shift+H` (or the account menu) shows the shortcuts: `Alt+Shift+N` new opportunity, `Alt+Shift+V` quick voice/note
capture, `Alt+Shift+F` opportunities search, `Alt+Shift+M` stage menu of the current opportunity or focused card, and `Ctrl+K` / `⌘+K` or `Alt+Shift+S` (or the top bar's
button) the **global search**: words of two characters or more found in one field of an opportunity, client, contact,
journal note, invoice, quote, expense or source, accents and case aside, up to 8 hits of each kind, highlighted; while the member network is on, a member
also finds members (by what their card shows), posts (among the latest 1,000) and their own messages, but those of
members blocked either way, each opening the member's page, the post's or the conversation. In the offer feed, `J` / `K` move between
offers, `O` opens, `S` saves, `H` hides, `A` adds to the pipeline, `D` shows details, `N` opens the note and `X` selects.
Shortcuts never run in editable fields, menus or dialogs. Every page works from the keyboard alone: signed in, the
first `Tab` reaches **Skip to content**, which moves the keyboard past the toolbar and the menu to the page, the one
`main` landmark of each page (the shell's, `#main-content`). A link to another page leaves the keyboard on that page,
not on the link, so a screen reader announces it (a field the page focuses itself keeps the focus).

## Page Titles

Each page names itself in the browser tab, its history and for screen readers, in the language chosen and again when it
changes: **Invoices – Indezy**, **Se connecter – Indezy** (`TranslatedTitleStrategy`, a route's `title` being a
translation key). An opportunity's, a client's, a contact's, an offer's, a help article's, a member's, a network event's and
a community's page are named after what they show once it has loaded (**Développeur Java · Acme – Indezy**,
`nameCurrentPage`; a help article's title in the language chosen, `nameCurrentPageAfter`), in the section's name until then; another page of a
section takes the section's name; a page without one, such as a shared CV, shows **Indezy**, never the name of the page
before. The home page and a public profile name themselves.

## Unsaved Changes

Adding or editing an opportunity, a client, a contact or a source, or the profile and its preferences (each saved by its
button), leaving the form changed and not saved (a link, the
menu, **Cancel**, the browser's Back) asks first: **Stay on the page** keeps what was typed, **Leave** loses it
(`unsavedChangesGuard`); closing or reloading the tab, the browser asks too. Saved, or unchanged, the form is left at once.
The dialogs holding a form (an invoice, a quote, an expense, a training, a document, a step, an email…) ask the same before
a click beside them or `Escape` closes them with something typed (`askBeforeClosing`); untouched, they close at once.
An opportunity, a client, a contact or a source changed elsewhere since its form opened (in another tab, on another device) is not saved over: the form
says so, and the page reloaded shows those changes to make one's own again (the version read goes back with the change).
A draft invoice or quote changed elsewhere since its dialog opened is not saved over either: the list says so and is read
again, showing the draft as it was saved, to open it and make one's change again. An interview step whose status or
checklist changed elsewhere is not saved over from its dialog or checklist either: they say so, to open the step again.
Nor is a season, from its dialog or when it is closed: closing one reads the seasons again as they were saved.

## Offline Use

In production the app installs as a progressive web app and shows, without a connection, what it last loaded of the
main workspace pages, kept seven days; online, a page falls back to it when the server takes over six seconds. Changes
need a connection. Downloads, sessions, tokens, exports, the admin console and public pages are never kept, and signing
out forgets everything.

## Simulators & Fiscal Optimization Workbench

**Simulators** (`/simulators`) is an input-first French freelance fiscal and financial modeling workbench backed by
`SimulatorEngine`, `SimulatorOptimizations`, `SimulatorAnalytics`, and versioned `TaxParametersRegistry` rules (2026
LFSS/LFI statutory parameters and 2027 provisional projections).

- **Shared Baseline, PAS & Inline Expenses Panel**: configure daily rate (TJM), work rhythm (billed days per year or days/month × months/year),
  forfait revenue, activity year (CFE/ACRE/ZFRR/JEI phase-out), tax zone (`ZFRR`, `ZFU_TE`, `JEI`), VAT opt-in, ACRE,
  Micro Versement Libératoire, household tax shares, personal PAS withholding rate (comparing real IR vs withheld PAS
  regularization), impatriate regime, CDHR minimum tax, and custom PFU rate. An inline collapsible **Frais pro & May.fr**
  strip directly on the first page lets you edit core business expenses (accountant, SaaS, home office, IK, hardware,
  meals, travel) and a dedicated annual **May.fr** benefits budget while seeing live CA extraction badges (deducted
  expenses, 0% net reimbursements, tax/social savings, and true net cost). One-click **Prefill from workspace** pulls
  active missions, billed days, expenses, vehicle, and billing settings.
- **Status Comparator**: compares 6 core single-activity statuses by default (`MICRO_BNC`, `EI_IR`, `EURL_IS`, `SASU_IS`,
  `PORTAGE`, `HOLDING_SASU_IS`) and up to 20 French legal statuses on demand (including `MICRO_BNC_CIPAV`,
  `MICRO_BIC_SERVICES`, `EI_IS`, `EURL_IR`, `SARL_MINORITAIRE`, `SASU_IR`, `CAE`, `SELARL_IS`, `SELAS_IS`,
  `HOLDING_EURL_IS`, and 4 multi-activity cumul statuses with strict distinct-activity compliance warnings — `CUMUL_MICRO_SASU`,
  `CUMUL_PORTAGE_MICRO`, `CUMUL_CDI_MICRO`, `CUMUL_CDI_SASU`, excluded from default single-activity winner badges).
  Displays stacked net-cash/perks/expenses/retained/social/tax charts, crossover curves across 40k–260k € revenue,
  social protection scorecard (retirement quarters, unemployment, IJ, PUMa), compliance alerts, and a full formula audit trail.
- **Interactive Expenses Simulator**: itemizes solo & client meals, IK mileage allowances vs company vehicle comparator
  (EV 70% AEN abatement, AND CO2 caps, TVS), company bike LLD (with 25% IS reduction strictly gated on ≥ 1 salaried employee),
  SaaS/telecoms, < 500 € vs amortized hardware, home-office utilities and rent, travel, Grand Déplacement URSSAF (salaried /
  Portage; actual receipts for solo directors), training, and subcontracting — showing recoverable VAT, lost VAT
  in Micro, tax savings, and true net personal cost.
- **Optimization Lab (Essential / Optimized / Expert)**: models remuneration mix (0–100% salary/dividend sweep chart,
  sweet-spot presets, auto-optimizer for 4 objectives, capital + CCA shield) and all statutory optimization levers with
  strict 2026 solo-director vs salaried eligibility enforcement: dedicated **May.fr** employee benefits / CSE wallet
  (user-configurable annual budget for Portage salarial or companies with ≥ 1 salaried employee, converting into 0% social /
  0% IR meal vouchers, URSSAF gift events, culture, and leisure perks), IK, company bike, Grand Déplacement, CESU
  préfinancé (25% CIF strictly gated on ≥ 1 employee), ANCV (30% SMIC cap for solo directors vs 1 SMIC for Portage / employees),
  FMD, remote allowance, 50% Navigo transit pass, company crèche + 50% CIF (salaried/employees only), PEE, PERCOL,
  Intéressement, PER Individuel, PER Madelin TNS, unused carry-forward, PPV, Madelin health/protection (with TNS
  reintegration), VPLR retirement quarter buyback, living-artist artwork, Mécénat, CIR, CII, trademark royalties,
  IP Box 10%, standard IR niches, Girardin Industriel, personal & Coluche donations — with ranked recommended levers,
  one-click apply, and an accessible **info tooltip** explaining rules, 2026 caps, eligibility, and tax impact on every
  single fiscal optimization item (FR & EN).
- **Holding, Mère-Fille & SCI**: models operating subsidiary → Holding dividend upstreaming (Mère-Fille 5% QPFC vs
  Intégration Fiscale 1% QPFC), treasury compounding, SCPI temporary usufruct amortization, and SCI (IS vs IR) equity.
- **Reverse TJM, ARE/ARCE & Staff ROI**: computes required TJM per status for a target net monthly income, compares
  France Travail Maintien ARE vs ARCE (60% capital) over 12–36 months, and evaluates the net ROI of hiring a part-time
  employee to unlock CSE/May and employee savings plans.
- **Multi-Year Trajectory & Saved Scenarios**: projects 3–10 year status transitions (e.g. Micro → SASU/EURL), saves up
  to 50 scenarios per workspace with side-by-side diff, exports CPA briefing PDFs (FR/EN) and CSV tables, and runs an
  optional AI fiscal trap check.

## Cashflow Forecast, Recurring Expenses & Unavailability

- **Cashflow Forecast & What-If** (`/cashflow`, `GET /api/finance/cashflow`, `POST /api/finance/cashflow/simulate`): projects
  6–18 months of cash inflows (unpaid invoices and active missions' uninvoiced billing) and outflows (statutory tax
  deadlines excluding informational DES filings, projected VAT remittances, URSSAF contributions, recurring
  subscriptions plus non-recurring variable expense baseline, and planned remuneration draws). Computes safe-to-pay
  reserves, runway months, and interactive What-If deltas (TJM override, bench/vacation weeks, renewal shift, and
  planned large expense with month selection).
- **Recurring Expenses & Receipt Forwarding** (`/expenses`, `/api/expenses/recurring/**`, `/api/expenses/forwarded/**`):
  manages monthly, quarterly, and annual subscriptions (with category/VAT-exempt default VAT rates, billing day, inline
  editing, and one-click monthly confirmation) alongside a personal email-to-expense forwarding address that parses
  forwarded receipts into reviewable drafts.
- **Unavailability Planner** (`/calendar`, `/api/calendar/unavailability/**`): schedules vacations, training, and bench blocks
  that automatically block booking slots and prefill CRA absences.

## 360° Company & ESN Reputation Intelligence

- **Dual-Track Freelancer Reviews**: splits reviews into **Mission Reviews** (won missions, with End-Client or ESN
  differentiated sub-axes, recommendation %, k-anonymous TJM brackets, and Verified Indezy Billing / SIRET badges) and
  **Interview Reviews** (process speed, communication, rate transparency, technical relevance, and structured process
  signal tags), with helpful votes, 12-month trend, structured Pros/Cons/Advice, and optional AI factual polish.
- **Reputation Hub & Watchlist** (`/network/companies`, `/network/companies/:companyKey`): searchable directory of
  companies and ESNs, k-anonymous Community Leaderboards & Red-Flag Watchlist, Watchlist alerts on new reviews, 1-click
  **Add to my CRM**, cached AI review consensus briefs, and cross-app reputation badges on Offer Feed cards, publishers,
  clusters, opportunities, and the Live Interview Cheat Sheet.
- **Dual-Lens External Benchmarks**: keeps **External Public Benchmarks** (INSEE open data, Egapro index, smart deep
  links, and user-captured Glassdoor snapshots from the browser extension) strictly separate from Indezy freelancer
  reviews, surfacing a CDI vs. Freelance Reality Gap insight when both lenses exist.

## Mission Delivery Extensions

- **Client Mission Portal** (`/mission-portal/:token`): shareable branded portal exposing a mission's CRAs (with
  one-click validation), invoices, purchase order gauges, compliance pack, and testimonial request.
- **Weekly Mission Log & Transition Plan**: records weekly accomplishments with impact tags (reusable in CRA comments
  and AI synthesis) and tracks offboarding/handover checklists.
- **Fixed-Price (Forfait) Tracking & Subcontracting**: manages forfait milestones (drafting milestone invoices),
  private time entries computing effective TJM vs. target rate, and subcontractor cost/margin tracking per mission.
- **Multi-Step Prospection Sequences & Voice Capture**: automates multi-step follow-up sequences per campaign and
  dictates/parses recruiter calls into CRM client, contact, interaction, and opportunity drafts.

## Account Storage Quota

**Profile → Account** displays a live storage usage card (`GET /api/users/storage`) tracking total bytes consumed against
the account's per-user quota (default 500 MB via `INDEZY_STORAGE_QUOTA_BYTES`) with a per-category breakdown across
opportunity attachments, compliance vault documents, expense receipts, profile CV, billing templates/assets, network
files, and support attachments. Uploads that would exceed the quota return HTTP `413` with a clear notification prompting
the user to delete unused files.

## Admin Console And Feature Flags

**Admin** (`/admin`) opens for the accounts the deployment names (see [Deployment](./deployment.md)).

- **Overview**: accounts, sign-ups of the last 30 days, disabled accounts, and each feature's use; monthly AI spend vs.
  the global cap (`GET /api/admin/ai-spend`); job-board scraper health per site (`GET /api/admin/offer-sites`); and
  **Help articles** showing how each article's readers answered **Was this helpful?** over the last 90 days, with the
  share that found it helpful, the most answered first (`GET /api/admin/help-feedback`).
- **Accounts**: search by email or name and filter by status (`ACTIVE`, `DISABLED`, `UNVERIFIED`, `ON_HOLD`); **Disable**
  signs an account out and refuses its sign-ins until **Enable** (keeping its data; administrators cannot be disabled),
  plus operational interventions to **Force sign-out** (`POST /api/admin/accounts/{id}/sign-out`), **Reset 2FA**
  (`POST /api/admin/accounts/{id}/reset-2fa`), and **Resend verification email**
  (`POST /api/admin/accounts/{id}/resend-verification`).
- **Moderation**: the member network's reports, decided as [Member Network](#member-network) tells, alongside a list of
  currently sanctioned accounts with one-click sanction lifting (`GET /api/admin/network/sanctioned`,
  `DELETE /api/admin/network/sanctioned/{memberId}`).
- **Support**: lists every member and visitor support request, open ones first, with replies and status management (`GET /api/admin/support/requests`, `PUT /api/admin/support/requests/{id}`, `POST /api/admin/support/requests/{id}/{close,reopen}`).
- **Features**: turns any of the 8 runtime feature flags — **Offer feed** (`OFFER_FEED`), **Public profiles** (`PUBLIC_PROFILES`), **Data import** (`DATA_IMPORT`), **Yearly review** (`YEARLY_REVIEW`), **Member network** (`SOCIAL_NETWORK`), **AI** (`AI`), **Webhooks** (`WEBHOOKS`), or **Bookings** (`BOOKINGS`) — off or on for every account without a redeploy, within 30 seconds; a feature off leaves the menu and its API refuses requests with `403`. Each is on until turned off.

## Internationalization

The interface is in French and English, chosen in **Profile → Preferences** and saved with the account.

## Known Gaps

Not implemented, even where a field or a dependency hints at it:

- non-Keycloak social login;
- a native mobile app (PWA + Web Push are implemented; see TODO.md);
- direct OAuth sync with Gmail, Outlook, LinkedIn, or two-way calendar sync (`.ics` export/subscription feeds and forwarded Inbox Watcher are implemented);
- sending invoices through a registered PDP e-invoicing platform, and pushing entries into accounting tool APIs (Factur-X PDF/A-3B and FEC exports are implemented);
- qualified electronic signature of activity reports.
