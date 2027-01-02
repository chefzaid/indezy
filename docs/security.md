# Security Reference

This reference documents the current security posture. It is an implementation reference, not a compliance guarantee.

## Security Posture Summary

Current implemented pieces:

- password hashing with BCrypt
- JWT generation after login and registration
- stateless Spring Security session policy
- Angular route guard for authenticated pages
- Angular auth interceptor for bearer tokens
- CORS configuration from application properties
- OpenAPI/Swagger endpoints gated by `springdoc.api-docs.enabled` (disabled in production `kubernetes` profile)
- configurable JWT secret and expiration (with `indezy.security.require-strong-secret: true` in production failing startup on weak/default secrets)
- backend HTTP security headers (`X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: strict-origin-when-cross-origin`, `Permissions-Policy: camera=(), microphone=(), geolocation=()`)
- multi-tier HTTP rate limiting (`ApiRateLimitFilter`, per client IP on public/auth routes and per authenticated user on API, export/heavy, upload, and AI routes, emitting `X-RateLimit-Limit`, `X-RateLimit-Remaining`, and `429` with `Retry-After`) backed by Traefik edge `rateLimit` and `inFlightReq` middlewares (`infra/k8s/ingress.yaml`) and Tomcat Slowloris/header/post limits (`application.yml`)
- per-user total storage quota (`UserStorageQuotaService`, default 500 MB via `INDEZY_STORAGE_QUOTA_BYTES`) enforced across all 11 database-backed file surfaces (project attachments, compliance documents, expense receipts, profile CV, billing templates/logos/fonts/letterheads/terms, member network files, and support attachments) with `413 Content Too Large` on exhaustion and live usage visibility via `GET /api/users/storage`
- optional TOTP two-factor authentication, enforced at local password login (constant-time verification + per-step replay protection)
- AES-256-GCM at-rest encryption for stored secrets (`users.ai_api_key`, `users.two_factor_secret`, `webhooks.secret`, `freelances.calendar_feed_token_enc`) via `INDEZY_ENCRYPTION_KEY` (with `jwt.secret` fallback)
- JWT bearer-token authentication enforced server-side: `JwtAuthenticationFilter` validates the `Authorization: Bearer` header and `SecurityConfig` requires authentication for all non-public endpoints (`anyRequest().authenticated()`)

Test escape hatch:

- `indezy.security.permit-all` (default `false`) relaxes the catch-all rule to `permitAll`. It is enabled only in `src/test/resources/application-test.properties` so integration tests can call endpoints without authenticating. It must never be enabled in a deployed environment.

## Authentication

Production supports both local email/password accounts (with email verification) and centralized SSO through the shared Keycloak `swirl` realm. The Traefik Ingress sends `/api/auth/sso` through the cluster OAuth2 Proxy Middleware (`indezy-sso`), while regular `/api` routes authenticate directly via Indezy's own JWT bearer token (and `/api/network/stream` uses a dedicated non-buffering Ingress). Actuator health/metrics run internally on management port `8081` (never routed through Traefik), and OpenAPI/Swagger are disabled in the `kubernetes` profile. On startup, Angular calls `GET /api/auth/sso`; Spring validates the forwarded Keycloak access token's signature, issuer, expiry, and `oauth2-proxy` audience through the realm JWKS before linking its verified email to an existing account or creating an Indezy profile. Only then does the API issue Indezy's existing local bearer token.

The Keycloak password never reaches Indezy. In production the UI is public, `/api/auth/sso` passes through the `indezy-sso` Middleware, and workspace API endpoints verify the Indezy bearer token directly.

This integration uses the platform's `oauth2-proxy` client. It requires no
Indezy-specific Keycloak client or platform-side application registration.
This repository owns the ingress authentication Middleware, issuer/JWKS
configuration, audience checks and local account lifecycle.

Implemented auth endpoints:

- `POST /api/auth/register`
- `POST /api/auth/login`
- `GET /api/auth/sso` and `POST /api/auth/sso/restore`
- `POST /api/auth/verify-email` and `POST /api/auth/verify-email/resend`
- `POST /api/auth/password/forgot` and `POST /api/auth/password/reset`

The API accepts authentication through the explicit `Authorization: Bearer`
header. CSRF middleware is disabled because API cookies and existing servlet
sessions cannot authenticate writes. `SecurityConfigTest` verifies both their
rejection and successful bearer-authenticated writes without a CSRF token or a
session cookie. Revisit this choice if cookie-based API authentication is added.

Successful auth returns a JWT. The frontend stores and attaches that token through `authInterceptor`.

Brute-force protection: `LoginAttemptService` tracks failed logins per account (email, case-insensitive). After 5 failures within a 15-minute window the account is temporarily locked and `POST /api/auth/login` returns `429 Too Many Requests` until the window expires; a successful login clears the counter. Failed logins and lockouts are logged at `WARN` without the email (see [Logging](#logging)). The failures are counted in the database (`login_failures`, keyed by the SHA-256 of the normalized email, never the address itself), so every API replica (the `infra/overlays/ha` overlay runs two) counts the same ones and a restart keeps them; a window that ended is dropped every night at 4:25 Paris time. Beside it, a client address that failed 30 sign-ins in the last hour, whatever the emails tried, gets the same `429` until the oldest leaves the hour (`FailedLoginLimiter`, `indezy.auth.failed-logins-per-hour`; in memory, per replica, like the registration limit below), so one address cannot try a password on many accounts.

An address is one account whatever its case: registration keeps it in lower case and refuses one already registered in another case, and signing in, a password reset and a new confirmation link find the account however the address is typed (`AccountLookup`: its exact spelling, then lower case, then any case for accounts registered before).

Backend JWT settings:

```yaml
jwt:
  secret: ${JWT_SECRET:indezy-super-secret-key-change-in-production}
  expiration: 86400000
```

The default value must not be used for any internet-exposed deployment.

## Authorization

Current backend rules:

- `/auth/**` is public
- `/public/**` is public: the endpoints of the `Public*Controller` classes (activity report validation, booking pages and booking `.ics`/cancellation links, shared compliance packs, public profiles and their public CV PDFs, shared CV links, private `.ics` calendar subscription feeds, testimonial links, saved-search/weekly-digest/network-notice/network-message unsubscribe links, signed network file links, network invitation links, quarterly market report, TJM/status calculators `/api/public/calculators`, Factur-X checker `/api/public/tools/facturx-check`, mission portals `/api/public/mission-portal/**`, help feedback, public contact/support requests, and Resend inbound email webhooks). Each user-scoped surface is authorized by an unguessable token, HMAC signature, or webhook signature, and a public profile answers only when its owner turned it on (see the sections below)
- `/actuator/health`, `/actuator/health/**` and `/actuator/prometheus` are exposed on the internal management port `8081` in production (never routed through Traefik). The only other exposed actuator endpoint, `/actuator/info`, requires a JWT (`management.endpoints.web.exposure.include`), and health details are shown only to an authenticated caller (`show-details: when-authorized`)
- `/v3/api-docs/**`, `/swagger-ui/**` and `/swagger-ui.html` are permitted only when `springdoc.api-docs.enabled` is true (`SecurityConfig`); the `kubernetes` profile sets `INDEZY_API_DOCS_ENABLED=false` and `INDEZY_SWAGGER_UI_ENABLED=false`
- all other requests require a valid JWT (`anyRequest().authenticated()`); unauthenticated requests receive `401`
- `/admin/**` also requires an administrator, an account whose email `INDEZY_ADMIN_EMAILS` names (`AdminService`);
  anyone else receives `403`
- a feature an administrator turned off answers `403` on its paths, public ones included (`FeatureFlagInterceptor`,
  see [Admin Console And Feature Flags](./features.md#admin-console-and-feature-flags)); the member network's cards
  (`/network`) answer only to members

These are the backend's rules. In production, `/api` authenticates each request with Indezy's own token
(`indezy-api-ingress` and non-buffering `indezy-stream-api-ingress` in `infra/k8s/ingress.yaml`), and the `indezy-sso` ForwardAuth Middleware guards the Keycloak
exchange (`/api/auth/sso` via `indezy-sso-api-ingress`, whose access token the server checks against Keycloak's keys too). Registering, confirming
an email, resending the confirmation link, requesting a password reset and submitting a password reset count together, 10 an hour per client address
(`AccountRequestLimiter`, `indezy.auth.requests-per-hour`), and failed sign-ins lock an email for 15 minutes after 5. Inside the cluster, Prometheus scrapes `/actuator/prometheus` on internal management port `8081`
and the deploy job reads `/actuator/health` on port `8081` of the service, which the network policy admits.

A JWT authenticates only while its session is open and its account active. Each sign-in opens a session
(`account_sessions`) named by the token's `sid` claim, and `JwtAuthenticationFilter` checks on every request that the
session is neither ended nor expired and that the account is neither deleted nor disabled. A token therefore stops
working at once when its owner signs out (the app ends the session with a keepalive request before redirecting), ends
the session from **Profile → Security**, changes the password (every other session ends), or when an administrator
disables the account (every session ends), instead of staying valid until it expires. The Keycloak exchange the app makes on every load
(`GET /api/auth/sso`) continues the session of the token it sends, with a new token, instead of opening another one. Tokens issued before sessions
were kept carry no `sid` and are refused: their owners sign in again once. Disabled accounts are also refused at
password and Keycloak sign-in. Sign-ins, refused sign-ins of an existing account and security changes are recorded in
the account's activity log (`account_events`, kept a year), which only its owner reads; neither table keeps an IP
address or the full User-Agent.

Personal API tokens (`idz_` followed by 32 random bytes, Base64URL) authenticate `Authorization: Bearer` requests
without a session. Only their SHA-256 hash is stored (`api_tokens.token_hash`) with their first 12 characters for
display, so a copy of the database cannot call the API; the token is returned once, at creation. `JwtAuthenticationFilter`
accepts a token while it is neither revoked nor expired and its account is active, and grants it the `API_TOKEN`
authority; `ApiTokenScopeInterceptor` then refuses (`403`) any method but `GET` and `HEAD`, and every path under
`/users`, `/admin`, `/auth`, `/network`, `/ai`, `/support`, `/push` and `/actuator` (decoded as Spring MVC matches it), so a token can neither write nor manage
the account, its sessions or other tokens, nor read the member network, whose members and posts are not the workspace's
(the global search answers a token without them). A token created with scopes also gets one `API_SCOPE_<NAME>` authority
each across the 10 scopes (`MISSIONS`, `OPPORTUNITIES`, `CONTACTS`, `INVOICES`, `DOCUMENTS`, `OFFERS`, `BOOKINGS`,
`TEMPLATES`, `PROFILE`, `EXTENSION`), and the interceptor refuses (`403`) any path outside them (`ApiTokenScope` maps
each path to its part, missions before opportunities; `EXTENSION` scopes `/application-profile`, `/application-profile/cv-profiles`, and `/application-profile/cv`,
`BOOKINGS` also grants read-only access to `/users/booking-page`, and `PROFILE` grants read-only access to `/users/profile`, `/users/experiences`, `/users/educations`, `/users/cv-profiles`,
`/users/cv`, and `/testimonials`), so a token for an accountant's tool cannot read the pipeline or the global search.
An unscoped token reads all non-account workspace endpoints including `/application-profile`. Workspace checks apply as
for a session. An account holds 10 tokens at most.

Workspace isolation: `AccessGuard` resolves the caller's freelance workspace from the JWT account
(through `CurrentWorkspaceResolver`, once per request) and every controller checks ownership before
delegating. The workspace is the account's through their shared email, so neither the profile's update nor the workspace's
(`PUT /api/freelances/{id}`) changes it. Records of another workspace answer `404` (so their ids cannot be probed), an explicit
foreign workspace id answers `403`, and lists are read per workspace (`/by-freelance/{id}`): there is no endpoint listing every record, which could fall back to other workspaces' data. Seasons
follow the same rules, including the `seasonId` filter of the Kanban and dashboard endpoints.
`WorkspaceIsolationIntegrationTest` covers cross-owner reads, writes, references, listings and
seasons with two real accounts. The checks are skipped only when `indezy.security.permit-all` is
enabled for anonymous test runs.

## Frontend Route Protection

Routes and their guards are declared in `indezy-web/src/app/app.routes.ts`. Every workspace page uses `authGuard`;
`/admin` also needs `adminGuard`, and the pages of a feature that can be turned off (`/offers`, `/review`, `/network`) need
`featureGuard`: both read `GET /users/capabilities` and send anyone else to the dashboard.

Routes without a guard:

- `/` and `/en` (the presentation page: the session is exchanged there to know whether the visitor is signed in, but a
  visitor without one is never sent to Keycloak; served as static HTML first, see
  [Features](./features.md#presentation-page))
- `/login`, `/register`, `/forgot-password`, `/reset-password`, and `/verify-email`
- the public and shared-link pages (`/activity-report`, `/aide`, `/book`, `/calculateur-tjm`, `/contact`, `/documents-pack`, `/emails/unsubscribe`, `/en/facturx-checker`, `/en/help`, `/en/tjm-calculator`, `/forgot-password`, `/help`, `/legal`, `/market-report`, `/mission-portal`, `/network-invitation`, `/p`, `/reset-password`, `/shared-cv`, `/testimonial`, `/verificateur-facturx`, `/verify-email`, and `/404`), on which the app skips its Keycloak session exchange (`PUBLIC_PAGE_PATHS` in `auth.service.ts`)

`robots.txt` lets search engines index `/`, `/en`, `/aide`, `/en/help`, `/legal/`, `/contact`, `/market-report`, `/calculateur-tjm`, `/en/tjm-calculator`, `/verificateur-facturx`, and `/en/facturx-checker` (with the scripts, styles, fonts, and assets that render them), matching the public URLs in `sitemap.xml`; shared links, public profiles, and the app stay out.

Frontend route guards improve user experience but are not a security boundary. The backend must enforce access control.

Shared project links resolve to the same protected detail route and ownership-checked
API as ordinary project navigation. Password login preserves only local application
return paths; external and recursive login destinations fall back to the dashboard.

## Activity Report Validation Links

A client or ESN approves a monthly activity report without an Indezy account, through a link the freelance sends. The
link is a capability, so it is built to be unguessable, short-lived, revocable and absent from logs:

- submitting a report generates 32 random bytes (`SecureRandom`), Base64url encoded (43 characters); the API returns the
  token once, in `ActivityReportLinkDto`, and stores only its SHA-256 hash (`activity_reports.validation_token_hash`), so a
  database read does not give working links. A lost link is replaced (`POST .../link`), which revokes the previous one
- a link works for 30 days (`ActivityReportService.LINK_VALIDITY`); reopening the report (`POST .../reopen`) or
  resubmitting it revokes it at once. An unknown, revoked, expired, empty or oversized (over 128 characters) token
  answers the same `404` (`This validation link is invalid or has expired`)
- the token travels after the `#` of the link (`https://<host>/activity-report#<token>`), which browsers never send to
  a server, so neither NGINX nor Traefik access logs nor `Referer` headers hold it; the page sends it in the
  `X-Report-Token` header, never in the URL, and the Angular service tests check that no request URL contains it
- the public endpoints (`/api/public/activity-reports`, `.../pdf`, `.../decision`) need no JWT. In production the
  `indezy-public-api-ingress` Ingress routes `/api/public` without the `indezy-sso` ForwardAuth Middleware (the longer
  path wins over `/api`), and the Angular app skips its Keycloak session exchange on `/activity-report`
  (`PUBLIC_PAGE_PATHS` in `auth.service.ts`), which would otherwise send the visitor to sign in
- the public view leaves out ids, the daily rate and the amount; it shows the consultant's name, the client and ESN, the
  mission, the month and the comment, which the freelance chose to send
- a report is answered once (`409` afterwards); the validator signs with a typed name (at most 120 characters) and a
  rejection needs a reason. This is a simple electronic signature with its timestamp, not a qualified one
- the token never reaches the logs: the DTO excludes it from `toString`, the controllers log the path only, and
  `ActivityReportIntegrationTest` replays the whole flow with Spring MVC at `DEBUG` and checks that the captured log
  never contains it. The validator's name and comment are excluded from the DTOs' `toString` as personal data

## Testimonial Links

A client contact writes a testimonial without an Indezy account, through a link the freelancer sends. It is built like
the activity report links:

- asking (`POST /api/testimonials`) generates 32 random bytes (`Tokens.random()`); the API returns the token once, in
  `TestimonialDtos.Link`, whose `toString` leaves it out, and stores only its SHA-256 hash (`testimonials.token_hash`)
- a link works for 30 days (`TestimonialService.LINK_VALIDITY`) and is answered once (`409` afterwards); deleting the
  testimonial revokes it. An unknown, expired, empty or oversized token answers the same `404`. A workspace keeps at most
  50 unanswered requests at once
- the token travels after the `#` of the link (`https://<host>/testimonial#<token>`) and is sent in the
  `X-Testimonial-Token` header, never in the URL; `/testimonial` is one of the `PUBLIC_PAGE_PATHS`
- the public view shows only the freelancer's and the recipient's names. The author agrees to be named with their text;
  nothing shows on the public profile until the freelancer approves it, and hiding or deleting it takes it off

## Member Network

The member network (`/api/network`) is on unless an administrator turns it off (`SOCIAL_NETWORK`); while on:

- only members see members: every network endpoint but the membership's own answers `409` until the account joins, and
  a former member, like an unknown handle, is not found;
- a member's card shows only the fields they left on, and the directory searches those alone, so a hidden skill or
  city is never found;
- a block is both ways: neither follows the other, nor reads the other's posts, comments or lists, and the blocker's
  page answers `404` to the blocked member as for an unknown handle; a muted member's posts leave the feed;
- a private card's posts are read by its followers and its member only: every read of posts (feed, tag pages, a member's
  posts, saved posts, a repost's original, a post's comments and likes, the digest, the global search) leaves out the
  private members the reader does not follow (`NetworkFollowService.locked`), and a single post of theirs is not found;
  a follow request counts against the follow limit;
- a member may post 10 times, comment 60 times, follow 100 members and report 20 times an hour (`NetworkLimits`), and
  send 200 messages an hour and open 20 conversations a day, 10 of them message requests to members who follow neither way
  (`NetworkMessageLimits`); beyond, `429` with `Retry-After`;
- an invitation to the network goes once per contact, 20 a day at most, never to an address that declined, which is
  kept only as a SHA-256 hash (as is every address invited); its link reads who invites and declines, nothing else;
- a message request carries one message until its recipient accepts it; declined, its sender writes no more and is not
  told; a member who turns requests off is written to only by those they follow or who follow them;
- a group gathers only members who follow its creator (`409` naming the first who does not), 20 at most, and only its
  creator renames it or adds members; a member outside a conversation or a group reads, searches and downloads none of it;
- the suggestions through a shared ESN read the workspaces' ESNs (the intermediary, or a client not final) only between
  members who both turned them on, and name to each only the ESN as their own workspace calls it;
- a conversation opens only towards a member who follows the sender; once they stop following, either blocks the other
  or one leaves, new messages are refused (`409` with the reason); a conversation between two with a member who left,
  whose account is on hold or was deleted reads as with a former member (no card, no name), its past readable and
  closed; one with whom either blocks the other is not found, nor is one the reader is not in; only a message's sender edits or deletes it,
  within 15 minutes, a deletion emptying its text (and its opportunity card) for both; a card copies only the sender's
  own opportunity (`404` for another workspace's), never its client, and the opportunity it became shows to its
  recipient alone; a search reads only the reader's conversations still in
  reach, and a reported message's text goes to the moderators with the report (as a post's does), a removal emptying it
  for both; the unread messages email names the senders and counts their messages, never their text, and its
  one-click unsubscribe token (`/api/public/network-messages/unsubscribe/{token}`) only turns these emails off;
- the notifications email is claimed in a transaction before it goes out (given back when Resend refuses it), holds
  names, counts and the reader's own posts' first words, and its one-click unsubscribe
  (`/api/public/network-notifications/unsubscribe/{token}`, the same 256-bit token) only stops these emails;
- a post or a comment is scored before it goes out (`NetworkSpamFilter`): 2 points for 3 links or more, 1 for a link
  from a member who joined in the last day, 3 for the same text (case and spaces aside) as one of the author's posts,
  comments or held texts of the last day, 1 for 5 mentions or more, 1 for 30 letters or more mostly in capitals; at 3
  points it is held (`202`, nothing published) until an administrator publishes it as its author's or rejects it, the
  author then told it was removed and the rejection recorded in their activity log;
- a review of a client or an ESN is checked before it is shown (`NetworkReviewFilter`): a link, an email address, a
  phone number, the name of one of the author's contacts at the company, an insult, an accusation of an offence, a
  repeated text or shouting holds it until an administrator publishes it (edited or not) or rejects it; reviews are
  shown without their author, to members only, and a removed one cannot be written again for the same company;
- the rate benchmark counts only the accounts that opted in (`users.share_rates`), each once per skill, and gives no
  figure fewer than five freelancers back, never naming a freelancer, a client or a contact (ADR 0014);
- web push sends only to the push services of the major browsers (`fcm.googleapis.com`, `updates.push.services.mozilla.com`,
  `*.push.apple.com`, `*.notify.windows.com`, https on the default port): a subscription cannot make the server call
  another address; the payload is encrypted for the browser and carries no content beyond a generic line and a link;
- the inbox watcher's address holds 160 random bits, reaches only the workspace of the member it belongs to, and is
  replaced at will; what is forwarded to it is read once through the signed webhook, its text sent to the AI only when
  the member's AI is available and never stored (the sender, subject, kind and outcome are);
- AI requests send only the member's own text and the opportunity it is about; a member's own Anthropic key is stored
  encrypted (AES-256-GCM, derived from `INDEZY_ENCRYPTION_KEY` with fallback to `jwt.secret`), never returned or logged, and the request bodies'
  `toString` leaves their text out of the logs;
- a member reports only what they can read (a post or a comment of a member blocking them, like an unknown one, is not
  found), never themselves, and once while the report is open; the report keeps the text as it read, so the audit
  trail survives the removal, and its details and the moderator's note leave the logs;
- the moderation queue (`/api/admin/network/reports`) answers administrators only (`403` otherwise); a suspended member
  is refused all network write actions (posting, commenting, reposting, following/unfollowing/removing followers/blocking, messaging/typing/settings,
  communities (including leaving communities and leaving group conversations), meetups, ideas, bookmarks/unsaving, tag follows, company watches/unwatching, profile/privacy toggles, SIRET verification,
  pipeline takes, for-you dismissals, deleting posts/comments/reviews/drafts, discarding uploaded files, cancelling
  network invitations, marking/dismissing notifications, recording analytics impressions, and reporting) with `409` until the suspension ends, and a banned
  account is out of the network and refused joining again; each sanction is recorded in the account's activity log
  (`NETWORK_SANCTIONED`);
- posts, comments and messages are plain text: the page shows them as text nodes, `@handle` and `#tag` as links it builds, never
  HTML; their bodies leave the logs (`toString` gives the id or length only), as do the member cards' and the messages';
- a post's or a message's first link is read for its card in the background, after it was saved, through the same guard as a pasted offer link (`PublicHosts`:
  public names only, every address and redirect checked, no port but the default, a size cap), its title and
  description kept as text and no image;
- the verification sends the billing SIRET alone to the public registry, read afresh;
- deleting a post deletes its likes, comments (with their likes), earlier texts, saves and notifications, and deleting a
  comment its replies and their likes; the account export holds the membership, the posts, `networkActivity` (its
  comments, the posts and comments it liked, the posts it saved, and the members and tags it follows),
  `networkOtherActivity` (events/meetups, invitations, restrictions, reports, follow requests sent, communities
  including created communities `communitiesCreated` and removed memberships, authored ideas `ideasAuthored` and idea votes `ideasVotedFor`, poll votes, missions
  taken, message reactions, dismissed For-You posts, held items, earlier post versions, uploaded files, review helpful
  votes, watched companies, pages viewed `pagesViewed`, conversation memberships `conversationMemberships`, and
  `networkNotifications` with their `communityId`/`meetupId`/`ideaId` entity IDs), and
  the messages it sent (`networkMessagesSent`, with the recipient's handle).
- the network's files are kept in the database ([ADR 0013](./adr/0013-network-files-in-postgresql.md)) and checked on
  upload, their type read from their content, never from the name or what the browser says: images (PNG, JPEG, GIF)
  are decoded (refused beyond 50 million pixels, so that a small file cannot unpack into a huge picture), turned upright
  and written again at most 2048 pixels on their longest side, keeping none of the original file's metadata (EXIF place, camera, date);
  documents are PDF, OOXML or OpenDocument files, refused with macros (`vbaProject.bin`, `Basic/`, `Scripts/`, or a
  macro-enabled extension) and in the older binary formats, an archive read at most 150 MB unpacked and 5,000 entries; a
  member uploads 60 files a day at most, and attaches only their own files not attached yet; each document is scanned
  by the platform's ClamAV before it is kept (`MalwareScanner`, clamd's `INSTREAM` over TCP 3310 to
  `clamav.infra.svc.cluster.local`, run by swirl-cloud, not by Indezy): one found infected is refused (`400`, the
  signature logged with the member), as is one ClamAV cannot check or refuses by policy (a password to open it, past
  its scan limits, macros, content often used in attacks: `Heuristics.*` and `PUA.*`, told by their reason, not as
  malware, `MalwareScanner.refusal`), and while the scanner cannot answer within 90 seconds documents are refused (`503`, try again)
  rather than kept unchecked; images are not scanned, being decoded and written again from their pixels; without
  `INDEZY_CLAMAV_HOST` (a laptop, the tests) documents are not scanned;
- a file is served only through a signed address (`/api/public/network-files/{id}/{full|preview}?e=&s=`, HMAC-SHA256
  with a key derived from `INDEZY_ENCRYPTION_KEY` with `jwt.secret` fallback) handed to a reader who may read its post or message, valid until the end
  of the next hour (one to two hours), `404` once expired, forged or for a file gone; it is served `nosniff`, with a
  sandboxing `Content-Security-Policy`, `Cross-Origin-Resource-Policy: same-site`, `Referrer-Policy: no-referrer`,
  cached privately until it expires, inline for images and PDF and as a download otherwise;
- the text of a document is read on upload for the confidentiality check only, and not kept;
- the stream of what changes (`GET /api/network/stream`, server-sent events) opens with the bearer token for a member
  only (`401` without one, `404` away from the network), and names only which conversation changed, who is typing by
  first name, or that a notification came, never a message's text: the page reads what changed through the usual
  endpoints and their rights; an event goes only to the conversation's members, typing only to those in reach (no block
  either way) who show it while the writer shows it too, and read receipts only between two members who both show them;
  a member holds 5 streams at most, each closed after 15 minutes; between replicas events travel as PostgreSQL
  notifications inside the database, never over the network;

## Password Storage

The backend exposes a `PasswordEncoder` bean using BCrypt.

Password policy for local accounts:

- registration requires at least 8 characters (`RegisterRequest`, mirrored by the register form), and so does a password change for the new password (`PasswordChangeRequestDto.newPassword`, mirrored by the profile form); a shorter one answers `400` with a validation error on that field, so a request sent outside the form cannot set it, and the current password is kept
- a password change answers `400` with a validation error on `confirmPassword` (`New password and confirmation do not match`) when the confirmation differs from the new password, as the profile form checks, and on `currentPassword` (`Current password is incorrect`) when the current password is wrong; the field's name is the code the profile form translates and shows on that field, and the log names only the field (`Rejected field: currentPassword`)
- a password is at most 72 bytes in UTF-8, the most BCrypt hashes: Spring Security's BCrypt throws `IllegalArgumentException("password cannot be more than 72 bytes")` for a longer one instead of hashing it. An accented letter takes 2 bytes and an emoji 4, so 37 accented letters are already too long. The `@PasswordMaxBytes` constraint (`validation` package) checks the UTF-8 byte length of `RegisterRequest.password` and `PasswordChangeRequestDto.newPassword`, so registration and the password change answer `400` with a validation error on that field before BCrypt is reached
- the register and profile forms apply the same limit with the `passwordMaxBytes` validator (`shared/utils/password-max-bytes.ts`) and explain it in the field error (`Maximum 72 bytes (é = 2, emoji = 4)`)
- the login and current passwords have no minimum length (an account with a shorter legacy password still signs in and can replace it), with upper length bounds (`256` characters on `LoginRequest.password`, `128` characters on `PasswordChangeRequestDto.currentPassword`, and `maxlength="128"` on frontend password inputs) to guard against oversized payloads

Rules:

- enforce every password rule on the server; a form check only mirrors it for feedback
- never store plain text passwords
- never return password hashes from APIs
- never log passwords
- password reset tokens are short-lived (1 hour) and stored as SHA-256 hashes

## CORS

`CorsConfig` reads the `cors.*` properties and applies them to every path. Security integration tests verify that user
updates accept the configured origin and reject an untrusted origin.

- allowed origins: `http://localhost:4200` and `http://127.0.0.1:4200` (`application.yml` and the `devcontainer`
  profile); the `kubernetes` profile replaces this list with `https://indezy.swirlit.dev`
- allowed methods: `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS`; credentials disabled (`allow-credentials: false`, since auth uses explicit `Authorization: Bearer` headers)
- allowed headers: `properties.allowedHeaders()` (`*`)
- exposed headers: `Authorization`, `Retry-After` (when a job board or rate limiter asks to wait), `X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-Preview-Pages`, `X-Total-Count`, `X-Page`, and `X-Page-Size`

## Secrets

Production manifests contain no secret values: External Secrets projects them from Vault, as listed in
[Deployment](./deployment.md#secrets). Base64 in a Secret is encoding, not encryption.

- rotating `JWT_SECRET` invalidates active tokens; set a dedicated `INDEZY_ENCRYPTION_KEY` (`indezy.encryption.key`) to decouple at-rest AES-256-GCM encryption (`EncryptedStringConverter`, `AiKeyCipher`, `NetworkFileLinks`) from JWT signing secret rotation (decryption falls back to `jwt.secret` when rotating)
- production sets `indezy.security.require-strong-secret: true` (`JwtUtil`), refusing startup if `JWT_SECRET` is missing, weak, or left at the dev default
- restrict a Google Maps API key by API and server IP
- keep GitLab job-token permissions and the read-only registry deploy token scoped to the minimum

## Two-Factor Authentication

Local accounts can enable TOTP two-factor authentication from the profile page: `POST /api/users/security/2fa/enable`
(rate-limited per account via `AccountRequestLimiter`) returns a secret, its `otpauth` URI, and **8 one-time recovery
codes** (`XXXX-XXXX`, stored only as SHA-256 hashes and shown once during setup; there is no separate regeneration
endpoint—disabling and re-enabling 2FA generates a new set). `POST /api/users/security/2fa/verify` activates 2FA once a
code from the authenticator app is valid, and `POST /api/users/security/2fa/disable` removes it (accepting either a TOTP
code or one of the unused recovery codes). Both read `{"code": "..."}` into `TwoFactorCodeRequest`: a missing or blank
code is a `400` validation error, and any other wrong code, malformed or not, answers `false` on verify and `400` on
disable.

When 2FA is enabled, `POST /api/auth/login` requires the password and a `totpCode` (either a 6-digit TOTP code or an
unused one-time recovery code). A correct password without a code answers `401` with `twoFactorRequired: true` (not
counted as a failed attempt) so the login page asks for the code; a wrong code is a failed login. `TotpService` compares
candidate TOTP codes and recovery-code digests in constant time (`MessageDigest.isEqual`), records the last accepted
30-second step (`User.lastTotpStep`, claimed atomically) so a used TOTP code cannot be replayed within the same window,
and consumes each recovery code atomically upon use; the TOTP secret itself is encrypted at rest
(`EncryptedStringConverter`). Keycloak SSO sign-ins rely on the realm's own authentication policy instead.

The current `TotpService` keeps HMAC-SHA1 compatibility with its existing
`otpauth` enrollment URIs. Its tests verify the SHA1 vectors from
[RFC 6238 Appendix B](https://www.rfc-editor.org/rfc/rfc6238#appendix-B),
reduced to the configured six digits. This protocol use of a keyed MAC is
distinct from password hashing; changing its algorithm requires migrating
enrolled authenticators.

## Data Privacy

Indezy stores personal and commercially sensitive information:

- names and emails
- phone numbers
- addresses and city
- job prospects
- client and contact notes, and private notes on job offers
- saved searches and when an offer was opened from their emails
- rates and revenue estimates
- possible CV file path

Account deletion and data portability:

- an account deletes itself (`POST /api/users/me/deletion`, confirming with its typed email address, `currentPassword` for local non-SSO sessions, and a TOTP or one-time recovery code when 2FA is enabled; `AccountDeletionService`): `User.deletedAt` is set, every session and personal API token ends at once (its tokens stop working) and the account is on hold for 30 days, hidden from the network and its public profile, an email telling the day it goes; signing in during the hold answers `409` (`accountOnHold`, `purgeOn`) only once the password (and two-factor code) or the Keycloak identity is checked, so it tells nothing to someone without the credentials, and signing in with `restore` takes it off hold; after 30 days `AccountPurge` deletes every row the account and its workspace hold, table by table in one transaction (including anonymous visitor `support_requests` matching `LOWER(visitor_email)` with their messages and attachments, invitee `network_invitations` matching `email_hash`, and nulling `project_subcontractors.network_member_id` matching both `user_id` and `network_members.id`; a test fails when a table of the schema is neither purged nor named as shared), except the messages it sent and their files, kept for the members it wrote to; a disabled account is never purged; the identity in Keycloak is not removed by Indezy
- `GET /api/users/export` returns a GDPR data-portability export (`UserDataExportService`): a JSON document with the user's profile plus every project, client, contact, source and activity report they own, downloaded as an attachment, with dates in ISO-8601. It holds every other table of the account's data as well (from the opportunities' journal notes and files to the invoices, the CV profiles and the network's posts and messages sent), listed in [Features](./features.md#authentication-and-account-access); `UserDataExportTablesTest` fails on a table of an account's data left out.
- `GET /api/public/profiles/{slug}` is read without a token, like every `/api/public` path (the ingress lets it past the SSO): it answers only profiles their owner turned on, the same `404` for a hidden profile and an unknown address, no email, phone, address or workspace record, and only `http(s)` links, so a `javascript:` link saved on the profile is never served. Its `toString` prints nothing about the person.
- `POST /api/users/import/preview` and `POST /api/users/import` bring an export into the signed-in account's own workspace only, whatever ids or workspace the file names: every record is created afresh under the caller's workspace through the same services and validation as the API, references are remapped to the records just created or matched, and the upload is capped at 20 MB (`WorkspaceImportService.MAX_BYTES`). The report lists records by name, and its `toString` (logged at DEBUG) prints statuses only. The profile comes from the signed-in account and every other section from its workspace, found through the account's email like every other resource (`AccessGuard`), never from the account id: account and workspace ids are numbered separately.

Privacy expectations:

- avoid logging request bodies that may contain personal data
- avoid exposing cross-user records
- document retention and deletion behavior (e.g. purging an account's workspace on request)
- consider encrypting high-risk fields if threat model requires it

## Logging

Logs must not carry what a user typed. `GlobalExceptionHandler` applies these rules:

- client errors (4xx: not found, illegal argument, validation, constraint violation, malformed request, data conflict, and the other Spring MVC request errors below) are logged at `WARN`, never at `ERROR`, and without a stack trace
- the log line names only the field or parameter and the constraint (`Validation failed for contactDto: email (Email)`, or `Validation failed for <Controller>.<method>: page (Min)` for a constraint declared on a controller method parameter, such as `@RequestParam @Min(1) int page`), or the database constraint name and SQL state (`Data integrity violation: constraint <name>, SQL state 23505`)
- for these client errors, the binding, validation, JSON parser and database messages are never logged, because they quote the rejected values (emails, phone numbers, passwords) and the conflicting key values; an `IllegalArgumentException` is logged by the class, method and line that threw it, since its message can quote input such as an email that already exists
- the method-not-supported, upload-too-large and access-denied handlers log the framework or application message at `WARN`, which names the HTTP method, the upload size limit or the access rule and holds no field values
- the other Spring MVC request errors, which have no dedicated handler (an unsupported `Content-Type`, an unacceptable `Accept`, a missing header, and any later one implementing Spring's `ErrorResponse`), keep their own status (`415`, `406`, `400`, ...) and headers (such as `Accept`, listing the supported types) instead of becoming a `500`, and are logged at `WARN` by exception type and status only (`Rejected request: HttpMediaTypeNotSupportedException (415)`), since their message can quote request values such as the rejected `Content-Type`; a `406` answers without a body, since the client accepts no JSON, and a `405` lists the supported methods in `Allow`. One that Spring reports as a server error (5xx), such as a controller returning a value that breaks its own constraint, is logged like an unexpected error
- application exceptions (`ResourceNotFoundException`, `ResourceInUseException`, `InvalidStateException`, the `409` of a request that does not fit a resource's state) are logged with their message, so they must be built from ids and fixed text only, never from request values
- unexpected server errors (5xx) stay at `ERROR` with their message and stack trace, as they are needed to diagnose faults, and answer only `An unexpected error occurred`

The restriction applies to the server log only: error responses still return each invalid field with its message (a constraint message, which does not quote the rejected value), the message of an `IllegalArgumentException`, and Spring's description of a request error (`Content-Type 'text/plain' is not supported.`), to the client that sent the request. A client whose `Accept` header takes no JSON gets the status alone: a body it
refuses could not be written, and Spring would then answer through its own resolver, which logs the exception's message
at `WARN`. `GlobalExceptionHandlerTest` captures the log output to check the level of each line and that no rejected value appears, and `GlobalExceptionHandlerMvcTest` lets Spring MVC raise these errors on a probe controller to check that each reaches its handler.

The authentication flow (`AuthController`, `AuthService`) never logs the email, at any level, and keeps its responses:

- a wrong email, password or two-factor code (`Login rejected: invalid credentials`), a locked account (`Login blocked after too many failed attempts`) and an existing account at registration (`Registration rejected: an account already exists for this email`) are client errors logged at `WARN` without a stack trace
- a rejected Keycloak SSO exchange (missing, invalid, expired or unverified identity) is logged at `WARN` with its reason, which is fixed text or a token validation error, never a claim value
- any other `IllegalArgumentException` at registration answers `400`, not the `409` of an existing account, and is logged at `WARN` naming only where it was thrown (`Registration rejected at <class.method:line>`), since its message can quote the input; validation rejects the known case, a password over the 72 bytes BCrypt can hash, before it is reached (see [Password Storage](#password-storage))
- a database constraint error during login, registration or SSO (two requests creating the same account at once, a value too long for its column) is logged at `WARN` with the constraint name and SQL state (`Registration rejected by a database constraint: constraint <name>, SQL state 23505`), described by the same `ExceptionLogDetails` helper as `GlobalExceptionHandler`, without the database message, which quotes the email
- any other failure is a server fault logged at `ERROR` with its stack trace
- no account reference is logged, not even a hash, since hashing candidate addresses would reverse it; debug lines name an account by its user ID, and only once it is authenticated or created

`AuthControllerTest` checks the level of each case and that the email is absent; `AuthLoggingIntegrationTest` replays registration, a duplicate registration and wrong passwords up to the lockout over HTTP, with Spring MVC and the test client logging the request and response bodies at `DEBUG`, and checks that the whole log never contains the email, the name or a password.

Production logs the application (`dev.swirlit.indezy`) at `INFO`: `application.yml` sets it and the `kubernetes` profile keeps it, while the `devcontainer` and `test` profiles raise it to `DEBUG`. Debug lines name a record by its id, never by the names, emails or company names submitted (`Creating new contact`, then `Created contact with id: 12`). `LoggingLevelsTest` checks the production level, and `ContactServiceTest` that creating a contact logs neither of its names.

Spring MVC's `ExceptionHandlerExceptionResolver` logs every exception it resolves at `DEBUG` with its message, which for a validation error quotes the rejected values: every profile keeps that logger at `INFO`, `GlobalExceptionHandler` logging the safe line instead, and `PasswordLengthIntegrationTest` checks no rejected password reaches the log.

Spring MVC logs each request and response body at `DEBUG` through its `toString`, which Lombok's `@Data` generates with every field. Production keeps `org.springframework.web` at `WARN`, but the `test` profile raises it to `DEBUG`, as an operator may when diagnosing a deployment, so no DTO or entity prints a secret:

- `LoginRequest`, `RegisterRequest`, `PasswordChangeRequestDto`, `TwoFactorSetupDto`, `TwoFactorCodeRequest` and `LoginResponse` mark their passwords, two-factor codes, TOTP secret, provisioning URI (which embeds the secret and the email) and JWT with `@ToString.Exclude`
- a body holding a secret is read into such a DTO, never into a `Map`, whose `toString` prints every entry (`to [{code=123456}]`)
- the auth requests and the login response also leave out the email and the name, so a login is logged as `LoginRequest()` and its response as `LoginResponse(user=LoginResponse.UserInfo(id=1, accountId=1), twoFactorRequired=null)`
- the bodies about a person (`ContactDto`, `FreelanceDto`, `UserDto`: names, email, phone, address, birth date, profile links) print their id only, as `ContactDto(id=1)`
- an exchange with a contact (`ContactInteractionDto`) prints its id, channel and direction, never its summary
- a link between contacts (`ContactRelationDto`, `ContactRelationRequest`) prints the contact ids only, never a name or its note
- a global search hit (`GlobalSearchResultDto.Hit`) prints its id only, never a name or a passage of a note
- the `User` and `Freelance` entities, which hold the password hash and the two-factor secret, generate no `toString`
- JSON serialization is unchanged: the excluded fields are still read from requests and returned in responses

`SensitiveToStringTest` scans the `dto` and `model` packages — plus all records (and Lombok `@Value` classes) in `admin`, `ai`, `config`, `controller`, `mail`, `media`, `pdf`, `push`, `realtime`, `scraping`, `security`, `service`, `simulator`, and `util` — and fails when a class holding a field named like a password (or its hash), a secret, a token, a two-factor code (a bare `code` included), a backup code, an API key, or a Web Push key (`p256dh`/`auth`) prints it, when such a class, or a class nested in one, prints the email or a name, or when a class holding an email, phone, IBAN, BIC, SIRET, SIREN, VAT number, recipient name, consultant name, author name, freelancer name, contact name, client name, or postal code (`*Email`, `*Phone`, `*Iban`, `*Bic`, `*Siret`, `*Siren`, `*VatNumber`, `*RecipientName`, `*ConsultantName`, `*AuthorName`, `*FreelancerName`, `*ContactName(s)`, `*ClientName`, `*PostalCode`) prints a name, email, phone, IBAN, BIC, SIRET, SIREN, VAT number, or address. `UserManagementIntegrationTest` verifies and disables two-factor authentication over HTTP with these bodies logged at `DEBUG`, and checks that the log of each request shows `TwoFactorCodeRequest()` without the code.

## External APIs

Commute-time sorting sends the profile's address and the clients' addresses (no names) to the national address search
(IGN's Géoplateforme, `indezy.offers.address-url`, keyless), whose answers are kept in `geo_places` under the folded
address (or its SHA-256 when long); a failed search is logged by its exception type only. Google Maps Distance Matrix is
used instead only when a key is set: it then receives the same addresses, with the key in the query; neither the
addresses nor the key are logged, a failed request being logged by its exception type only, since its message quotes the address asked. The company lookup sends the words typed in a new
client's name to the public company directory (`indezy.companies.url`, keyless), and the health check sends a client's
SIREN to that directory and to the BODACC open data (`indezy.companies.bodacc-url`, keyless), and the member network's
verification sends the member's billing SIRET alone to the directory; each logs a failure by its exception type only. The offer collection calls the job boards and the
French government geocoding API, without keys (see [Job Offer Collection](#job-offer-collection)). Saved search emails
go through Resend, which receives the workspace's address and the email's offers, with a sending key kept in Vault
(see [Saved Search Emails](#saved-search-emails)). The opportunity map's tiles come from OpenStreetMap's tile server (`tile.openstreetmap.org`,
keyless, under its tile usage policy), which therefore receives the viewer's IP address and the map areas shown; the
places themselves are located on the server and never sent to it.

Rules:

- keep the API key out of frontend code
- restrict the key in Google Cloud
- handle missing key gracefully
- do not log full addresses unnecessarily
- document API cost and quota behavior before broad use

## Job Offer Collection

The backend reads public job boards for the offer feed ([ADR 0009](./adr/0009-collecting-job-offers.md)). Its rules:

- Requests go to fixed, built-in addresses only: each reader names its site's domain, and `SiteHttpClient` refuses any
  URL, redirect included, outside that domain or with a scheme other than `http` or `https`. The only fetched address
  that comes from a user is a pasted offer link ([From An Offer Link](./features.md#from-an-offer-link)), rewritten to
  `https` without credentials, port, fragment or tracking parameters, read through the same client and counted against
  the workspace's 20 such reads an hour. On one of the built-in domains it goes to that site's reader. On any other
  site (`PostingReader`), it is read only when its host is on the public internet (`PublicHosts`): IP literals,
  single-label names and private suffixes (`.internal`, `.local`, `.svc`, `.cluster.local`, `.home.arpa` and the like)
  are refused, and so is a name resolving to a loopback, private, link-local (the cloud metadata address included),
  carrier-grade NAT (the cluster's pod range), unique-local, multicast or unspecified address. The check runs before
  every request of the reading, each redirect (kept on the page's own site) and the `robots.txt` included, so a link
  cannot be turned against the cluster's services or another network (SSRF). A name resolving differently between
  the check and the request (DNS rebinding) is stopped by the network: the API's egress policy
  (`allow-indezy-server-egress` in `infra/k8s/network-policy.yaml`) admits DNS, PostgreSQL (`app: postgres` and
  `cnpg.io/cluster: postgres-ha`), Keycloak, and ClamAV (`3310`) in `infra` and public HTTP/HTTPS (`80`/`443`) only,
  refusing 10/8, 172.16/12, 192.168/16, 100.64/10, 169.254/16 and the loopback, unspecified and multicast ranges
  (while `deny-indezy-web-egress` blocks all egress from `indezy-web`). The page read is stored nowhere.
- `robots.txt` is honoured for the `IndezyBot` product token (RFC 9309: a missing file allows everything, an
  unreachable one stops the site's run); requests wait 2 seconds per host, time out after 30 seconds, identify Indezy
  with a contact URL and stop reading past 8 MB.
- Sites that forbid crawling (LinkedIn's `robots.txt` disallows every crawler) or keep missions behind a sign-in or a
  payment are not read.
- Collected content is untrusted: descriptions are converted to plain text with jsoup (scripts, attributes and markup
  dropped), links are kept only when absolute `http`/`https`, and the frontend renders them as text and opens offer
  links with `rel="noopener noreferrer"`. The readers skip the application contacts sites publish in their own
  fields (recruiter emails and phone numbers); a description keeps only what its text says.
- XML (sitemaps) is parsed with jsoup's XML parser, which never resolves external entities.
- What a workspace does with offers (`job_offer_states`) and its saved searches (`saved_offer_searches`) are read
  and written only for the caller's workspace; `freelanceId` is accepted only when security checks are off in tests,
  a foreign one is refused with `403`, and another workspace's saved search answers `404`. Both are part of the
  account data export. The badge's background count is sent with `SILENT_HTTP_ERRORS`, so its failures raise no
  message; an expired session still signs out.
- Places are looked up on the French government geocoding API (`geo.api.gouv.fr`) with the city and postal code of an
  offer or of the profile only, never a person's address.

## Saved Search Emails

- An email goes to the workspace's own address only, and only for a search whose emails the workspace turned on.
- The Resend key stays in Vault and the `indezy-mail` Secret; the server sends the address, the subject and the bodies
  to Resend over HTTPS and logs neither: an email's `toString` is its idempotency key, and Resend's errors are logged by
  their name only.
- No tracking pixel and no click-tracking redirect: the offer links open the offer's page in the app, which tells the
  server an email was read once the workspace is signed in (`POST /offers/searches/{id}/emails/opened`, its own searches
  only). A mailbox's link scanner opening the links records nothing.
- The unsubscribe link carries a 256-bit random token per search, after `#`, so it reaches neither access logs nor
  Referer headers; the page sends it in the `X-Email-Token` header to `/api/public/saved-search-emails`, which only
  shows the search's name and stops its emails, and only on a button press, so a link scanner opening the page stops
  nothing. The one-click unsubscribe of the `List-Unsubscribe` header (RFC 8058) must hold the token in its address
  (`POST /api/public/saved-search-emails/unsubscribe/{token}`); that address only stops the emails. Tokens longer than
  64 characters are refused before any lookup.
- Sending stops by itself after 60 days of emails without an offer opened from them, and says so.

## Emails Sent For Members

- An email to a contact goes only on the member's press of **Send from Indezy**, to a contact of their own workspace
  (`requireContact`), at most 50 a workspace in 24 hours, so an account cannot be used to send in bulk.
- It leaves from Indezy's verified sender address with the member's name before "via Indezy", the name stripped of
  quotes, angle brackets, commas, semicolons and control characters so it cannot add a header or an address; answers go
  to the workspace's own address through `reply_to`.
- The subject and message are neither stored nor logged: the exchange keeps the subject as its summary, as one typed by
  hand would; request bodies and emails log through `toString` without them.
- Open tracking is off unless asked on that email, and the email then says so. The CNIL asks for the recipient's consent
  to tracking pixels in emails; the owner chose this opt-in per email with a notice in it (TODO.md, Communications). The image's address holds a 256-bit random token, unique; `/api/public/emails/{token}.gif`
  answers the same image whatever the token, with `no-store`, so it tells nothing about which tokens exist, and counts
  only between 30 seconds and 30 days after sending. The plain-text part has no image, and the sender's copy has none.

## File Uploads And Attachments

Backend multipart limits are:

```yaml
spring:
  servlet:
    multipart:
      max-file-size: 50MB
      max-request-size: 51MB
```

The 50 MB multipart ceiling covers opportunity files, compliance documents, and network files; tighter per-surface limits apply to workspace JSON imports and LinkedIn archive imports (20 MB), expense receipts, kept CVs, and AI CV imports (10 MB), support attachments and billing templates/fonts/letterheads/quote-terms PDFs (5 MB), billing logos (2 MB), and avatars (512 KB in `UserService`). The 51 MB request limit leaves room for multipart encoding, under the
ingress's 52 MiB body limit (`indezy-upload-limit`) and the platform's ClamAV, which takes 52 MiB. Both standard and
devcontainer profiles enforce it.

Opportunity files (`/api/projects/{id}/attachments`, see [ADR 0010](./adr/0010-attachments-in-postgresql.md)):

- are stored in PostgreSQL, never on a disk the web server serves, and deleted with their opportunity;
- are accepted only when their first bytes are those of a PDF, PNG, JPEG, GIF or WebP file, a Word or OpenDocument
  archive with that extension, or UTF-8 text named `.txt` or `.md`: HTML, SVG, scripts and executables are refused,
  whatever the browser declares;
- keep a name without folders or control characters, of at most 255 characters;
- are read, listed and deleted only by their workspace (other workspaces get `404`);
- are served with the type recognised at upload, `Content-Disposition: inline` for PDF and images and `attachment`
  for the rest, `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox; default-src 'none'` and
  `Cache-Control: no-store, private`; the interface shows PDF and images from a `blob:` address of the content it read
  with the session's credentials.

When `INDEZY_CLAMAV_HOST` is configured (as in production), uploaded opportunity files, compliance documents, expense receipts,
kept CVs, billing assets (logos `/api/users/billing/logo`, fonts, letterheads, templates, quote terms PDFs), network/support documents,
profile/posting PDFs, contract-analysis uploads (`/api/projects/*/contract-analysis`), public Factur-X checker PDFs (`/api/public/tools/facturx-check`),
avatars, and workspace JSON imports are streamed to ClamAV before being processed or written to PostgreSQL; infected files are
rejected (`400`) and ClamAV timeouts fail closed with `503`.

## Shared Compliance Documents

The compliance vault holds sensitive papers (identity, bank details), stored in PostgreSQL like opportunity files: PDF,
PNG or JPEG recognised from their first bytes, 50 MB at most, read and changed only by their workspace (`404` to
another), served with `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox; default-src 'none'` and
`Cache-Control: no-store, private`.

A shared link:

- carries a token of 32 random bytes (base64url) after the `#` of its address, so it never reaches a server, proxy or
  referrer log; the page sends it in the `X-Pack-Token` header, never in the path or query;
- is stored as the SHA-256 of its token only; the token is answered once, when the link is created, and is part of no
  listing or export;
- works for 1 to 30 days and until revoked; an unknown, expired or revoked token answers `404`, whatever the reason;
- serves only the documents it names that are still in the vault, always as downloads (`Content-Disposition:
  attachment`), with the headers above;
- counts each opening (count and last time), shown to its owner.

At most 20 links are open at once per workspace.

## Browser Extension

The extension (`indezy-web/extension`, Manifest V3) declares `activeTab`, `contextMenus`, `storage` and `scripting`,
with `host_permissions` for `https://indezy.swirlit.dev/*` and `localhost`/`127.0.0.1` plus `optional_host_permissions`
(`https://*/*`) requested only when configured against another HTTPS instance. Its popup and context menu let the user
send the current page or a link to Indezy's new-opportunity form (using `?from=link&url=`, plus up to 20,000 characters
of visible page text truncated to 2,000 chars / 6,000 encoded chars in the URL fragment `#posting=`, keeping it out of
server and proxy logs; `?from=link&url=` applies the same SSRF guard and hourly limit as a pasted link and creates
nothing). For form filling, the user may optionally store a read-only personal API token in `chrome.storage.local`
(never synced) so the extension can call `/api/application-profile`, `/api/application-profile/cv` (including `?kept=true` for kept CVs, capped at `15 MiB` via `MAX_CV_BYTES` and restricted to canonical `application/*` CV MIME types), and
`/api/application-profile/cv-profiles` and inject `fill.js` into the active tab on demand. On Glassdoor company pages,
the popup also offers a user-initiated **Glassdoor snapshot** capture (`glassdoor.js`) that parses visible page metrics
and opens `/clients?gdRating=...` to prefill the workspace's external benchmark snapshot.

## Contacts' Data

Contacts are other people's personal data, kept by the freelancer as controller. Each records its legal basis; on a
contact's request the freelancer downloads what is held about them (served as an attachment with `Cache-Control:
no-store`, without the names of the people they work with) or erases them with their exchanges, links, queued drafts,
scheduled emails, campaign recipients, network invitations (by contact id and email hash), testimonials, and matching PII
across bookings, subcontracting records, project referrals (`referrer`, `note`), mission portal links, shared compliance packs, shared CV links, forwarded
expense drafts, inbox watcher entries, active CRA validator project assignments (`validatorAssignments` in Art. 15 export, and `Project.{activityValidator,secondaryActivityValidator}` cleared on erasure/retention), and activity report validator names/comments, plus clearing email bounce/complaint diagnostics. Both are
recorded in the account's activity by the contact's number only. An account may set a retention period after which
dormant contacts are anonymized every night (clearing identity, notes, email bounce/complaint diagnostics, exchange summaries, link notes, purging network
invitations, and scrubbing the same linked/email-matched PII across bookings, subcontracting, project referrals, mission portals, shared
compliance packs, shared CV links, testimonials, forwarded receipts, inbox watcher entries, and activity reports).
Contact DTOs keep their `toString` to the id, so
request logs never carry a person.

## Booking Link

The public booking page (`/api/public/booking/{link}`) needs no account, so:

- its address is 16 random letters and digits (about 80 bits) from `SecureRandom`, replaced on demand; a link off,
  replaced or unknown answers `404`, whatever the reason;
- it shows only the freelancer's name, the page's title, a call's length and the free times, never what keeps a time
  busy;
- a booking is checked again under a lock on the page (`SELECT ... FOR UPDATE`), so two visitors never get the same
  time (`409` for the second);
- a link takes at most 20 bookings a day, and one address at most 5 an hour (`429` with `Retry-After`). The address is
  the connection's, or the last `X-Forwarded-For` entry when the connection comes from a private address (the reverse
  proxy: loopback, RFC 1918, carrier-grade NAT `100.64.0.0/10` or IPv6 unique local `fc00::/7`), so a visitor cannot
  choose it (`ClientAddress`); the per-address counts are kept in memory and the addresses
  idle for an hour are forgotten past 1,000 (`RecentAttempts`);
- names, emails, companies and messages are stored as typed and only ever rendered as text; on booking confirmation
  Indezy emails the recruiter a confirmation with an `.ics` calendar invite (`GET /api/public/booking/ics/{token}`) and
  a private self-cancellation link (`/book/cancel/<token>`, only its SHA-256 hash stored in `bookings.cancel_token`;
  `POST /api/public/booking/cancel/{token}` is rate-limited), and emails them if the freelancer cancels.

The help center's **Was this helpful?** (`POST /api/public/help/{slug}/feedback`) needs no account either: it counts at
most 60 answers an hour from one address (`HelpFeedbackService`, the address as above), the others answered alike but
not counted, and at most 100 articles a day, so a script can neither skew the totals nor grow the table.

## Web Server Headers

The web image's nginx (`indezy-web/nginx.conf`) sends on every response, files included: `X-Frame-Options:
SAMEORIGIN`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin` (another site
is told the origin only, never a page's path or query; the emailed links carry their token after `#`, which no request
sends), `Permissions-Policy: camera=(), microphone=(self), geolocation=(), payment=(), usb=()`,
`Strict-Transport-Security: max-age=31536000; includeSubDomains` (when `X-Forwarded-Proto: https`), and this
Content-Security-Policy:

- scripts only from the app's own origin (`script-src 'self'`): no inline script, no `eval`, no other host. The
  production build turns off Angular's inline critical CSS, whose stylesheet loader is an inline `onload` handler;
- styles from the app and inline (Angular's component styles); fonts from the app (and `data:`) only. Inter and the
  Material Icons are bundled with the app (`@fontsource-variable/inter`, `material-icons`): the service worker fetches every
  request a page makes under its own copy of this policy, so with `connect-src 'self'` a font from Google Fonts failed
  once the worker ran and the icons showed their ligature names ("da", "tra"...);
- images from the app, `data:`, `blob:` and HTTPS (avatars, and the opportunity map's OpenStreetMap tiles, asked with
  `ngsw-bypass` so the browser loads them itself rather than the service worker under `connect-src 'self'`);
- requests (`connect-src`) to the app's own origin only, the API being under `/api`;
- frames from the app or a `blob:` address (a file's preview), with plugins disabled (`object-src 'none'`); the
  service worker from the app; forms and `<base>` to the app; framed only by the app itself.

`Cache-Control` is chosen by path in a `map` with one top-level `add_header`, because a location adding any header would
drop the others: the build's hashed files a year (immutable: its scripts and styles at the root and its fonts under
`/media`), and the files that keep their name across releases (the service worker and its manifest, the screenshots, brand
images and icons under `/assets`, the favicon and the web manifest) revalidated each time.

To check a policy change, build for production (`npx ng build --configuration production`), serve
`dist/indezy-web/browser` with the image's `nginx.conf`, and run a Playwright page through the main pages (with the
API mocked, `/api/auth/sso` included, and service workers blocked so the mocks apply) failing on any console message
"Refused to" or "Content Security Policy". Blocking the service worker hides that the worker's own fetches fall under
`connect-src`: check a policy change once more with the worker running (load a page, wait for
`navigator.serviceWorker.controller`, reload) and look for failed fonts or images (`document.fonts` reading `error`).

## Offline Copies

The service worker keeps the latest answers of the main read endpoints in the browser's cache storage for seven days
(`ngsw-config.json`, data group `workspace-reads`), so the app reads them offline. It keeps no download (PDF, export,
file, compliance document), no banking/billing PII (`/api/users/billing`), no live external-HTTP, capability, share-link, cross-member network, or operational-queue endpoint (`!/api/invoices/exchange-rate`,
`!/api/invoices/template-preview`, `!/api/invoices/invoiceable-reports`, `!/api/interview-steps/*/ics`, `!/api/contacts/*/personal-data`,
`!/api/clients/*/health`, `!/api/clients/*/external-benchmarks`, `!/api/clients/*/scorecard/members`, `!/api/contacts/emails/**`,
`!/api/contacts/*/emails/**`, `/api/network/reviews/**`, `/api/network/esn-scorecards`, `/api/bookings`, `/api/testimonials`,
`/api/compliance-documents`, `/api/users/capabilities`, `/api/projects/*/portal-links`,
`/api/compliance-packs`, `/api/expenses/forwarded`, `/api/network/companies*`,
or `/api/users/cv-profiles/{closest,results}`), no session, API token or account export, nothing of the admin console or of the public
pages, and no write. Signing out deletes that data group's caches (`clearOfflineData`) and clears user-scoped
`localStorage` keys (`USER_STORAGE_KEYS` and `USER_STORAGE_PREFIXES`: cashflow starting balance & per-year balances,
recent network searches, dismissed status suggestions & review nudges, declined offer block/word suggestions, offer
market/suggestions UI state, dashboard view, answered help-feedback flags, and selected season), so another person on
the same browser cannot read workspace traces; a browser left signed in keeps
them, like the pages it shows.

## Webhooks

A webhook makes the server post to an address the user typed, so it is guarded against server-side request forgery:

- the address must be `https://` on the standard HTTPS port (443), without credentials or fragment; its host is resolved when the webhook is written
  and again before every attempt, and refused when any of its addresses is loopback, private (RFC 1918), link-local
  (cloud metadata included), carrier-grade NAT (`100.64.0.0/10`), IETF/TEST-NET/benchmarking/reserved (`192.0.0.0/24`,
  `192.0.2.0/24`, `198.18.0.0/15`, `198.51.100.0/24`, `203.0.113.0/24`, `240.0.0.0/4`), unique-local IPv6, multicast,
  unspecified or `0.0.0.0/8`;
- redirects are not followed, the connection times out after 5 seconds and the answer after 10; its body is not read;
- tests lift the address check with `indezy.webhooks.allow-private-addresses=true` to reach a local receiver, never
  in production.

Each request is signed with HMAC-SHA256 over the timestamp and the body, so a receiver can check it comes from Indezy
and refuse replays by the timestamp. The secret (32 random bytes, hex) is stored encrypted at rest with AES-256-GCM
(`EncryptedStringConverter`, keyed by `INDEZY_ENCRYPTION_KEY` with `jwt.secret` fallback), shown
once when the webhook is added, and never listed nor exported. Webhooks are managed under `/users`, which API tokens
cannot reach. Payloads carry ids and business fields, not contacts' details.

## Spreadsheet Exports

CSV files meant for a spreadsheet (the accountant's project summary and the invoice register) write typed text through
`CsvText.text`: text starting with `=`, `+`, `-`, `@`, a tab or a carriage return gets an apostrophe first, so a client
named `=HYPERLINK(...)` shows as text instead of running as a formula (OWASP CSV injection), and `CsvText.row` quotes
fields holding the separator, a quote or a line break. Numbers and dates the server formats are written as they are.
Exports are downloaded with `Cache-Control: no-store` and hold only the signed-in workspace's data.

## Rate Limiting, Per-User Storage Quota And DoS Protection

Indezy defends against volumetric floods, CPU/memory exhaustion, Slowloris connections, and database storage exhaustion across three layers:

1. **Traefik Ingress Edge (`infra/k8s/ingress.yaml`)**:
   - `indezy-inflight-limit`: caps concurrent in-flight requests per client IP (`amount: 50`, `ipStrategy.depth: 1`).
   - `indezy-rate-limit`: throttles `/`, `/api`, `/api/auth/sso`, and `/api/network/stream` to `300 req/min` (burst `600`) per client IP.
   - `indezy-public-rate-limit`: throttles unauthenticated `/api/public` routes to `120 req/min` (burst `200`) per client IP.
   - `indezy-upload-limit`: caps request bodies at `54,525,952` bytes (~52 MiB, matching Spring's `51MB` multipart limit).
2. **Application HTTP Rate Limiter (`ApiRateLimitFilter`)**:
   - Runs immediately after `JwtAuthenticationFilter` so public/auth routes are keyed by proxy-safe client IP (`ClientAddress`) while authenticated routes are keyed per user ID (preventing NAT neighbors from starving each other).
   - Bounded in-memory sliding windows (evicting excess oldest buckets past `20,000` keys without wiping active windows globally) partitioned into six configurable tiers (`indezy.rate-limit.*`, defaults per minute):
     - `PUBLIC_HEAVY` (`20/min/IP`): unauthenticated PDF/CV/`.ics` downloads (`/public/calendar/*.ics`, `/public/booking/ics/*`, `/public/cv-shares/dossier`), compliance packs (including mission-portal compliance files), calculators, Factur-X checker (`/public/tools/facturx-check`), market report, network files, help feedback, all `/auth/**` routes (including `GET /auth/sso` and `POST`/`PUT`/`PATCH` under `/auth/{login,register,verify-email,verify-email/resend,password/forgot,password/reset,sso/restore}`), and public write endpoints (`POST`/`PUT`/`PATCH` to `/public/testimonials`, `/public/activity-reports/decision`, `/public/mission-portal/.../decision`, `/public/booking/...`, `/public/emails/object/...`, `/public/network-invitations*`, `/public/*/unsubscribe*`, and `/public/support/requests`).
     - `PUBLIC` (`120/min/IP`): all other `/public/**` routes (alongside `AccountRequestLimiter` and `FailedLoginLimiter`).
     - `AI` (`15/min/user`): `/ai/**`, `*/ai-review`, `*/ai-summary`, `*/contract-analysis`, `*/mission-log/synthesize`, `/network/reviews/client/*/polish`, `/users/cv-profiles/*/translate`, and `/expenses/receipts/*/reading` (preventing rapid bursts from exhausting monthly USD caps).
     - `UPLOAD` (`20/min/user`): all `multipart/form-data` uploads.
     - `HEAVY` (`30/min/user`): all `/admin/**` console/moderation/feature routes, PDF/DOCX/ZIP/CSV/`.ics` exports, GDPR `/users/export`, `/users/import*`, `/contacts/*/{personal-data,erase}`, `*/dossier`, `*/style-preview`, `*/template-preview`, `/users/cv-profiles/*/audit`, `GET /users/cv-profiles/{results,closest,closest-to-project/*}`, `PUT /users/cv-profiles/order`, `GET /users/storage`, `GET /simulators/prefill`, `/expenses/report/*`, `GET /expenses/summary/*`, blob downloads (`/compliance-documents/*/content`, `/expenses/receipts/*/content`, `/projects/attachments/*/content`, `/support/requests/*/attachments/*`, `GET /users/cv`, `GET /users/billing/{letterheads,logos,quote-terms-files}/*`), `GET /search`, `GET /network/search/{posts,members}`, `GET /network/conversations/search`, `GET /network/feed{,/newer,/for-you,/missions,/missions/matches}`, `GET /network/{activity,members,tags/trending,tags/suggest,suggestions,reviews/nudges}`, `GET /network/posts/*/stats`, `/invoices/*/email`, `/quotes/*/email`, `/contacts/*/emails`, `GET /contacts/emails/{cv-profiles,availability-recipients}`, `POST /contacts/emails/{scheduled,scheduled/*/retry,reminders,campaigns}`, `DELETE /contacts/emails/scheduled{,/campaign/*}`, `POST /users/notifications/{test-digest,unsubscribe-all}`, `POST /users/onboarding/complete`, `POST /{,users/}push/test`, `POST /push/subscriptions{,/remove}`, `POST /support/requests{,/*/reply,/*/resolve}`, `/network/posts/*/preview/refresh`, `POST /network/{posts,messages}/*/pipeline`, `POST /crm/capture-commit`, `POST /network/companies/add-to-crm`, `POST /network/companies/watchlist`, `DELETE /network/companies/watchlist/*`, `POST /network/drafts{,/*/publish}`, `POST /projects/*/activity-reports/*/*/{submit,link,reopen}`, `POST /network/invitations/contacts/*` and `POST /network/invitations/*/resend`, `POST /testimonials{,/*/renew}`, `POST /projects/*/portal-links{,/*/rotate}`, `POST /projects/*/cv-versions`, `GET /projects/referrals/*`, `GET /projects/*/match`, and `DELETE /projects/*/portal-links/*`, `POST /projects/*/milestones/*/invoice`, `POST /projects/*/contract-analysis/apply`, `GET /projects/transition-plans/active`, `PUT /projects/kanban/*/reorder`, `PATCH /interview-steps/by-project/*/reorder`, `POST /pipeline-templates/*/apply/*`, `GET /projects/*/interview-brief/*`, `POST /quotes/*/{send,invoice,deposit,duplicate,extend}`, `PUT /quotes/*/decision`, `POST /invoices/{from-report,*/issue,*/credit-note,*/reminded}`, `PUT /invoices/*/payment`, `POST /offers/{,*/,postings/}import`, `POST /testimonials/import`, `POST /contacts/import/*`, `GET /invoices/{payment-delays,ceilings,contributions,des/*/*,tax-calendar,invoiceable-reports}`, `GET /offers`, `GET /projects/kanban/*`, `POST /users/cv-profiles/*/{duplicate,history/*/restore}`, `POST /sources/*/merge`, `PUT /network/ideas/*/{merge,status}`, `POST /network/{posts,posts/impressions,posts/*/reposts,posts/*/comments,posts/*/poll/close,communities/*/posts,conversations,conversations/*/messages,conversations/*/typing,communities,groups,groups/*/members,events,events/*/comments,ideas,confidentiality,notifications/read,reviews/*/helpful,members/*/views}`, `PUT /network/{communities/*/{pin/*,requests/*,moderators/*,membership},posts/*/{comments-closed,pinned-comment,reposts-off,vote,like,bookmark,pin,answer},comments/*/{hidden,like},events/*/attendance,tags/*/follow,ideas/*/vote,messages/*/reaction,conversations/*/request,members/*/{block,mute,follow},follow-requests/*,reviews/client/*}`, `GET /network/{communities/*/banned,members/*/{followers,following}}`, `DELETE /network/{communities/**,events/*,notifications,membership,followers/*,posts/**,comments/**,reviews/client/*,tags/*/follow,ideas/*/vote,messages/*/reaction,feed/for-you/dismissals,conversations/*/request,follow-requests/*,groups/*/members/*}`, `DELETE /users/{billing/**,api-tokens/*,sessions/*}`, `POST /compliance-packs{,/*/revoke}`, `POST /users/cv-shares` and `PUT /users/cv-shares/*/revoke`, security/token rotations (`POST /users/change-password`, `POST /users/me/deletion`, `POST /users/api-tokens`, `POST /users/sessions/end-others`, `POST /users/security/2fa/{verify,enable,disable}`, `POST /users/webhooks/*/rotate-secret`, `POST /calendar/feed-token/renew`, `POST /expenses/forwarding-address/rotate`, `POST /users/booking-page/new-link`), `POST /bookings/*/{cancel,convert}`, `POST /invoices/reconciliation`, `GET /invoices/exchange-rate`, `POST /users/webhooks`, `PUT /users/webhooks/*`, `POST /users/webhooks/*/{ping,deliveries/*/retry}`, `POST /prospection-sequences{,/*/recipients/*/{pause,resume}}`, `POST /offers/link`, `POST /offers/*/application`, `PUT /offers/states`, `POST /offers/sites/*/refresh`, `GET /offers/{market,market/trends,publishers,publishers/*,*/cluster,searches/alerts,searches/suggestions,blocked-publishers/suggestions,hidden-words/suggestions}`, `POST /network/membership/verification`, `POST /network/*/report`, `GET /clients/*/{health,external-benchmarks,scorecard,scorecard/members}`, `GET /network/esn-scorecards`, `GET /companies/search`, `GET /network/companies{,/**}`, `GET /network/benchmark`, `GET /analytics/skill-roi`, `GET /projects/stats/dashboard/*`, `GET /projects/review/*`, `PUT /projects/by-freelance/*/tags/rename`, `GET /offers/skills-gap{,/trainings}`, `/commute/**`, `/finance/cashflow{,/simulate}`, `/users/billing/templates{,/*/{starter,example}}`, `/application-profile/cv`, `/users/cv-profiles/preview`, `/network/stream` SSE stream opens (in addition to the 5-concurrent-stream cap per member), bulk mutations (`POST /{clients,contacts,sources}/bulk-delete`, `PATCH /projects/bulk`), and all simulator compute endpoints (`simulate`, `expenses`, `vehicle`, `compare`, `levers`, `holding`, `are-arce`, `staff-roi`, `crossover`, `optimize`, `sweep`, `project`, `reverse`).
     - `GENERAL` (`300/min/user`): all remaining authenticated API routes (note that `POST /api/users/security/2fa/{verify,enable,disable}`, `POST /api/users/api-tokens`, `POST /api/users/change-password`, `POST /api/users/me/deletion`, `POST /api/users/notifications/test-digest`, and `POST /api/{,users/}push/test` are enforced under `HEAVY` above in addition to `AccountRequestLimiter`).
   - Skips `OPTIONS` preflights and `/actuator/**` probes.
   - Emits `X-RateLimit-Limit` and `X-RateLimit-Remaining` on every checked response and answers `429 Too Many Requests` with `Retry-After: 60` and a JSON error body when exceeded; logs only the tier, method, and a redacted coarse path prefix (`redactPath`, at most two static segments so capability tokens and IDs never reach logs) at `WARN` (never IPs or PII).
3. **Per-User Storage Quota (`UserStorageQuotaService`)**:
   - Enforces a configurable total byte ceiling per account + linked workspace (`indezy.storage.quota-bytes` / `INDEZY_STORAGE_QUOTA_BYTES`, default **500 MB**).
   - Aggregates live usage via lightweight SQL/JPQL `SUM` queries (never loading BLOBs into JVM memory) across all 11 database-backed file surfaces: opportunity attachments, compliance vault documents, expense receipts, profile CV, billing templates, logos, custom fonts, letterheads, quote terms PDFs, member network files, and support attachments.
   - Credits replaced bytes on in-place file replacement (compliance document replacement, CV update, template overwrite, and billing logo/font/letterhead/quote-terms replacements) and rejects over-quota uploads with `413 Content Too Large` (`StorageQuotaExceededException`, `Storage Quota Exceeded`).
   - Users inspect their live usage and per-category breakdown via `GET /api/users/storage` and in **Profile → Account**.
4. **Tomcat & Payload Bounds (`application.yml`, controllers & DTOs)**:
   - Tomcat connection hardening: `max-http-request-header-size: 16KB`, `connection-timeout: 15s`, `keep-alive-timeout: 30s`, `max-keep-alive-requests: 100`, `max-http-form-post-size: 2MB`, `max-swallow-size: 2MB`, `accept-count: 100`, `max-connections: 4096`.
   - Controller/DTO DoS bounds: `GlobalSearchController` rejects queries over 200 characters, `OptionalPagination` caps page size at 200, `SimulatorDtos` caps status lists at 25 and multi-year trajectories at 10 years, and `SimulatorScenarioService` caps saved scenarios at 50 per workspace.

## Software Supply Chain And Containers

The pipeline, its required `02-test` and Trivy `03-security` release gates, non-blocking Sonar reporting and release
publication are described in [Deployment](./deployment.md#delivery-pipeline). CI credentials stay in Vault, masked
project variables or short-lived GitLab job credentials.

### Runtime dependency maintenance

Spring Boot 4.2.0 supplies patched Jackson, Log4j, and PostgreSQL JDBC
dependencies, while `indezy-server/pom.xml` explicitly overrides Tomcat via
`<tomcat.version>11.0.29</tomcat.version>` (replacing bundled Tomcat 11.0.27) to
include the fix for CVE-2026-118028 alongside CVE-2026-65182, CVE-2026-65905,
and CVE-2026-68525.
The web runtime uses digest-pinned NGINX 1.30.9 on Alpine, and both
`Dockerfile.runtime` files run `apk upgrade` before dropping privileges. Rebuild
and scan packaged images to verify both application and OS dependencies.
NGINX runs directly as PID 1 and supervises its own workers; the web image and
Kubernetes workload do not depend on an additional init executable. Validate
the published image's startup and graceful termination as well as its scan.

### Container configuration hardening

The application workloads run with UID and GID 10001, above the host system-user
range, with a read-only root filesystem, all capabilities dropped, no privilege
escalation and the runtime default seccomp profile. Writable application data and
temporary files use explicit volumes.

The database setup hook and the server's `wait-for-db` init container use the
official PostgreSQL 18.7 Alpine image pinned by digest, run as UID 65534 with a
read-only root filesystem and need no registry credential; the application images
are pulled with the app-owned `indezy-registry-auth` credential.

## Review Checklist For Security-Sensitive Changes

Before merging:

- Does the backend enforce the permission, not only the frontend?
- Does every query scope by owner where needed?
- Are new secrets kept out of Git?
- Are errors useful without leaking internals?
- Are logs free of passwords, tokens, addresses, full request bodies, and rejected values (see [Logging](#logging))?
- Are tests covering anonymous access, authenticated access, and cross-owner access?
- Are new public endpoints intentionally public?
- Does the change affect GDPR export or account deletion expectations?

## Related Guides

- [Development](./development.md)
- [Deployment](./deployment.md)
- [Operations](./operations.md)
- [Data Model](./data-model.md)
- [Architecture Overview and ADR Index](./architecture.md)
