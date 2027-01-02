# Data Model Reference

The JPA entities live in `indezy-server/src/main/java/dev/swirlit/indezy/model`, and their fields are documented there.
This reference gives the overview, who owns each table and when its rows go, and the rules a field list does not show.
Hibernate creates and updates the PostgreSQL schema from the entities in every runtime profile (see
[Database Initialization](#database-initialization)).

## Entity Relationship Overview

```mermaid
erDiagram
    USER |o..o| FREELANCE : "same email"
    FREELANCE ||--o{ PROJECT : tracks
    FREELANCE ||--o{ CLIENT : owns
    FREELANCE ||--o{ CONTACT : owns
    FREELANCE ||--o{ SOURCE : owns
    FREELANCE ||--o{ SEASON : plans
    FREELANCE ||--o{ PIPELINE_TEMPLATE : keeps
    FREELANCE ||..o{ INVOICE : issues
    FREELANCE ||..o{ EXPENSE : spends
    CLIENT ||--o{ CONTACT : employs
    CLIENT ||--o{ PROJECT : final_client
    CLIENT |o--o{ PROJECT : middleman
    SOURCE |o--o{ PROJECT : originates
    SEASON |o--o{ PROJECT : groups
    CONTACT |o--o{ CONTACT : manages
    CONTACT ||--o{ CONTACT_INTERACTION : exchanges
    CONTACT ||--o{ CONTACT_RELATION : works_with
    PROJECT |o--o{ CONTACT_INTERACTION : about
    PROJECT ||--o{ INTERVIEW_STEP : has
    PROJECT ||--o{ PROJECT_NOTE : journal
    PROJECT ||--o{ PROJECT_ATTACHMENT : files
    PROJECT ||--o{ ACTIVITY_REPORT : monthly
    PROJECT ||--o{ PURCHASE_ORDER : ordered
    JOB_OFFER ||--o{ JOB_OFFER_STATE : acted_on
    FREELANCE ||--o{ JOB_OFFER_STATE : keeps
    PROJECT |o--o| JOB_OFFER_STATE : imported_as
    JOB_OFFER ||--o{ OFFER_CHANGE : changed
    USER ||..o| NETWORK_MEMBER : joins
    NETWORK_MEMBER ||..o{ NETWORK_POST : writes
    NETWORK_POST ||..o{ NETWORK_COMMENT : under
    NETWORK_MEMBER ||..o{ NETWORK_FOLLOW : follows
    NETWORK_POST ||..o{ NETWORK_MISSION_TAKE : taken_as
    NETWORK_MISSION_TAKE |o..o| PROJECT : creates
    NETWORK_CONVERSATION ||..o{ NETWORK_CONVERSATION_MEMBER : gathers
    NETWORK_CONVERSATION ||..o{ NETWORK_MESSAGE : holds
    FREELANCE ||..o{ TESTIMONIAL : asks
```

Dotted lines are links by value, without a foreign key (every link of the member network is one). The account, offer
and network bookkeeping tables (likes, saves, votes, notifications, reports...) are left out of the diagram and listed in
[Entities](#entities).

`User` backs authentication and the account's settings; `Freelance` is the workspace that owns the business records.
They are matched by email: a request's workspace is the `Freelance` with its account's email, created at registration
or sign-in when missing. Do not tie workspace records to `User` until that boundary is settled.

## Shared Base Entity

Entities extend `BaseEntity`: an identity `id`, `createdAt` and `updatedAt` filled by Spring Data auditing, and an
optimistic-locking `version`. Use it for new entities. Shared lookup/bookkeeping and side-table entities (`OfferSkip`,
`OfferTerm`, `OfferMention`, `OfferSiteStatus`, `OfferCluster`, `GeoPlace`, `NetworkFileContent`, `CompanyWatch`) use
their own natural or surrogate keys instead.

## Entities

"By id" means the owner is held as a plain id column, without a foreign key or JPA relation.

| Entity | Tables | Owned by | Deleted |
| --- | --- | --- | --- |
| `User` | `users`, `user_skills`, `user_skill_details`, `user_languages` | the account itself | hard-deleted by nightly `AccountPurge` after the 30-day `deleted_at` hold (`disabled_at` marks an administrator-disabled account) |
| `Freelance` | `freelances` | the account with the same email | hard-deleted by `AccountPurge` alongside its `User` after the 30-day hold; its mapping cascades to its projects, clients, contacts and sources |
| `Project` | `projects`, `project_documents`, `project_contract_checks` | freelance | by hand or in bulk (see [Ownership Rules](#ownership-rules)) |
| `InterviewStep` | `interview_steps`, `interview_step_checklist` | project | by hand, or with its project (cascade) |
| `ProjectNote` | `project_notes` | project | by hand, or with its project |
| `ProjectAttachment` | `project_attachments` | project | by hand, or with its project |
| `ActivityReport` | `activity_reports`, `activity_report_days` | project | with its project |
| `ProjectReferral` | `project_referrals` | project, once | by hand, or with its project |
| `PurchaseOrder` | `purchase_orders` | project | by hand (an order with its amendments), or with its project |
| `Client` | `clients` | freelance | by hand, only while no project, invoice or quote references it (`409` otherwise) |
| `Contact` | `contacts` | freelance and client | by hand, or with its client |
| `ContactInteraction` | `contact_interactions` | contact; an email Indezy sent keeps when (`email_sent_at`) and, tracked, its image token (`email_token`, unique) with its first open and open count | by hand, or with its contact (`ON DELETE CASCADE`) |
| `ContactRelation` | `contact_relations` | two contacts | by hand, or with either contact (`ON DELETE CASCADE`) |
| `Source` | `sources` | freelance | by hand |
| `Season` | `seasons` | freelance | by hand |
| `EmailTemplate` | `email_templates` | freelance | by hand |
| `PipelineTemplate` | `pipeline_templates`, `pipeline_template_steps` | freelance, optionally a client | by hand |
| `Invoice` | `invoices`, `invoice_lines` | freelance (by id) | drafts by hand; issued invoices and credit notes never |
| `InvoiceCounter` | `invoice_counters` | freelance (by id), one per year | never |
| `Expense` | `expenses` | freelance (by id), optionally a mission (by id, its role copied) | by hand |
| `ExpenseReceipt` | `expense_receipts` | expense (by id) | by hand, or with its expense |
| `Quote` | `quotes`, `quote_lines` | freelance (by id) | drafts by hand; sent quotes never |
| `QuoteCounter` | `quote_counters` | freelance (by id), one per year | never |
| `DocumentTemplate` | `document_templates` | freelance (by id) | by hand |
| `DocumentLogo` | `document_logos` | freelance (by id) | never once referenced by an issued document; with its account |
| `DocumentLetterhead` | `document_letterheads` | freelance (by id) | never once referenced by an issued document; with its account |
| `DocumentFontFile` | `document_font_files` | freelance (by id) | never once referenced by an issued document; with its account |
| `DocumentTermsFile` | `document_terms_files` | freelance (by id) | never once referenced by a sent quote; with its account |
| `Training` | `trainings` | freelance (by id) | by hand |
| `ProfileCv` | `profile_cvs` | user (by id), one each | by hand, on replacement, or with its account |
| `ProfileExperience` | `profile_experiences` | user (by id) | by hand, or with its account |
| `ProfileEducation` | `profile_educations` | user (by id) | by hand, or with its account |
| `CvProfile` | `cv_profiles` | freelance (by id) | by hand, or with its account |
| `CvProfileRevision` | `cv_profile_revisions` | CV profile (by id) | with its CV profile |
| `CvVersion` | `cv_versions` | project (by id) | by hand, or with its project |
| `CvShare` | `cv_shares` | freelance (by id) | by hand once revoked, expired, or its CV profile is archived (active links must be revoked first); with its account |
| `ProspectionCampaign` | `prospection_campaigns` | freelance (by id) | with its account |
| `ScheduledContactEmail` | `scheduled_contact_emails` | freelance (by id) | by hand while queued, or with its account |
| `AutopilotDraft` | `autopilot_drafts` | freelance (by id) | dismissed by hand, after a week, or with its account |
| `AutopilotPack` | `autopilot_packs` | freelance (by id) | dismissed by hand, after a week, or with its account |
| `InboxEmail` | `inbox_emails` | user (by id) | with its account |
| `LoginFailure` | `login_failures` | email SHA-256 hash | nightly once window expires |
| `HelpFeedbackDay` | `help_feedback_days` | shared daily aggregate per article slug | never |
| `SupportAttachment` | `support_attachments` | support request (by id) | with its support request |
| `ComplianceDocument` | `compliance_documents` | freelance (by id) | by hand |
| `CompliancePack` | `compliance_packs`, `compliance_pack_documents` | freelance (by id) | never: revoked or expired links stay listed |
| `BookingPage` | `booking_pages`, `booking_windows` | freelance (by id), one each | never |
| `Booking` | `bookings` | freelance (by id) | never: cancelling sets `cancelled_at`; contact erasure or dormant anonymization scrubs linked, email-matched, and name-matched visitor PII (`name`, `email`, `company`, `phone`, `message`, `cancelToken`, `contactId`) |
| `Webhook` | `webhooks`, `webhook_events` | freelance (by id) | by hand |
| `WebhookDelivery` | `webhook_deliveries` | webhook (by id) | 30 days after it settles, or with its webhook |
| `AccountSession` | `account_sessions` | user (by id) | nightly, 30 days after it ended or expired |
| `AccountEvent` | `account_events` | user (by id) | nightly, after a year |
| `ApiToken` | `api_tokens`, `api_token_scopes` | user (by id) | never: revoking sets `revoked_at` |
| `SavedOfferSearch` | `saved_offer_searches` | freelance | by hand |
| `JobOfferState` | `job_offer_states` | freelance and offer | with its offer |
| `OfferSuggestionDismissal` | `offer_suggestion_dismissals` | freelance | beyond the workspace's 200 most recent |
| `OfferPublisherBlock` | `offer_publisher_blocks` | freelance | by hand |
| `OfferSiteExclusion` | `offer_site_exclusions` | freelance | when the board is shown in the feed again |
| `OfferBoardVisit` | `offer_board_visits` | freelance | when the visit is forgotten |
| `JobOffer` | `job_offers`, `job_offer_skills` | shared by every workspace | nightly, 90 days after publication or once expired, unless a workspace saved, applied to or imported it |
| `OfferChange` | `job_offer_changes` | offer | with its offer |
| `OfferAppearance` | `offer_appearances` | shared | 90 days after first seen, even once its offer is gone |
| `OfferTerm`, `OfferMention` | `offer_terms`, `offer_mentions` | shared | mentions with their offer (`ON DELETE CASCADE`) |
| `OfferRateBenchmark` | `offer_rate_benchmarks` | shared | replaced every night |
| `OfferRateHistory` | `offer_rate_history` | shared | after 400 days |
| `OfferSiteStatus` | `offer_site_statuses` | shared, one per board | never |
| `OfferSkip` | `offer_skips` | shared | after 30 days |
| `GeoPlace` | `geo_places` | shared geocoding cache | never |
| `FeatureFlagState` | `feature_flags` | the platform | never: a flag without a row is on |
| `NetworkMember` | `network_members` | user (by id), one each | never by the app: leaving or a ban sets it inactive (`banned_at` for a ban), keeping the handle; with its account |
| `NetworkPost` | `network_posts` (embeds `NetworkPostDetails` and `NetworkLinkPreview`), `network_post_tags` | member (by id) | by its author or the moderators, with everything under it; with its account |
| `NetworkPostVersion` | `network_post_versions` | post (by id) | with its post |
| `NetworkComment` | `network_comments` | member and post (by id) | by its author or the moderators, with its replies; with its post, or its author's account |
| `NetworkLike` | `network_likes` | member and post (by id) | by hand, or with its post or either account |
| `NetworkCommentLike` | `network_comment_likes` | member and comment (by id) | by hand, or with its comment, its post or either account |
| `NetworkPageView` | `network_page_views` | viewer and member (by id), once a day per pair | nightly, 90 days after it; with either account |
| `NetworkPostImpression` | `network_post_impressions` | post and viewer (by id), one row per pair with how many times | with its post, or the viewer's account |
| `NetworkCommunity` | `network_communities` | shared by its members, created by a member (nullable `creator_id`) | by its creator or an administrator (its posts stay, out of it); kept when its creator's account goes (`creator_id` cleared to `NULL` and earliest active member auto-promoted if no moderator remains) |
| `NetworkCommunityMember` | `network_community_members` | community and member (by id), a moderator or not, removed or not | on leaving, with its community, or with its account |
| `NetworkPollVote` | `network_poll_votes` | member and post (by id) | with its post or either account; a change rewrites it |
| `NetworkPostDismissal` | `network_post_dismissals` | member and post (by id), once each | with its post or the member's account |
| `NetworkMissionTake` | `network_mission_takes` | member and post (by id) | with its post, with its project, or with either account |
| `NetworkBookmark` | `network_bookmarks` | member and post (by id) | by hand, or with its post or either account |
| `NetworkDraft` | `network_drafts` | member (by id) | by hand, once published (by hand or at its time), or with its account |
| `NetworkHeld` | `network_held` | member (by id) | when an administrator publishes or rejects it, or with its account |
| `ProjectChatMessage` | `project_chat_messages` | project (by id) | cleared on request, with its project or its account |
| `OfferVerdict` | `offer_ai_verdicts` | freelance (by id) and offer (by id), one each | asked again, every night once the offer is gone, or with the account |
| `SupportRequest` | `support_requests` | account (by id) or anonymous visitor (`visitor_email`) | with its account (including anonymous visitor rows matching `LOWER(visitor_email)`) |
| `AiUsage` | `ai_usage` | account (by id), one per month, feature and key | with the account |
| `PushSubscription` | `push_subscriptions` | account (by id), one per browser (`endpoint` unique) | when the browser turns push off, its push service forgets it, or with the account |
| `NetworkReview` | `network_reviews` | member (by id), one per company and track (`company_key`, `track`: `MISSION` or `INTERVIEW`) | by its author, or with its account; a rejected or removed one stays, so it is not written again unseen |
| `NetworkReviewVote` | `network_review_votes` | member and review (by id), one helpful vote per pair | on unvote, with its review, or with its account |
| `CompanyWatch` | `company_watches` | member (by id), one per `company_key` | on unwatch, or with its account |
| `ExternalCompanySnapshot` | `external_company_snapshots` | freelance and client (by id), one per source | by hand, with its client, or with its account |
| `NetworkMeetupComment` | `network_meetup_comments` | member and event (by id) | by its author or moderators, with its event, or with its account |
| `SupportMessage` | `support_messages` | support request (by id) | with its support request |
| `OfferCluster` | `offer_clusters` | shared cluster aggregate across publishers | rebuilt on clustering runs |
| `SimulationScenario` | `simulation_scenarios` | freelance (by id), up to 50 per workspace | by hand, or with its account |
| `RecurringExpense` | `recurring_expenses` | freelance (by id), optionally a mission (cleared on project delete) | by hand, or with its account |
| `ForwardedExpenseDraft` | `forwarded_expense_drafts` | freelance (by id) | confirmed/dismissed in place, or with its account |
| `UnavailabilityPeriod` | `unavailability_periods` | freelance (by id) | by hand, or with its account |
| `CampaignSequenceStep` | `campaign_sequence_steps` | prospection campaign (by id) | with its campaign, or with its account |
| `CampaignRecipient` | `campaign_recipients` | prospection campaign and contact (by id) | with its campaign/contact, or with its account |
| `ProjectMilestone` | `project_milestones` | project (by id) | by hand, or with its project |
| `ProjectTimeEntry` | `project_time_entries` | project (by id) | by hand, or with its project |
| `ProjectSubcontractor` | `project_subcontractors` | project (by id); optional `network_member_id` nulled on partner purge (matching both `user_id` and `network_members.id`) | by hand, or with its project |
| `SubcontractorEntry` | `subcontractor_entries` | project and subcontractor (by id) | by hand, or with its project/subcontractor |
| `MissionPortalLink` | `mission_portal_links` | project (by id) | revoked/deleted by hand, or with its project |
| `MissionLogEntry` | `mission_log_entries`, `mission_log_entry_tags` | project (by id) | by hand, or with its project |
| `MissionTransitionPlan` | `mission_transition_plans` | project (by id), one per mission | by hand, or with its project |
| `NetworkFile` | `network_files` | member (by id), and its post, message or held post | with what it is attached to; nightly, a day after upload if never attached; with its account, but those of messages sent |
| `NetworkFileContent` | `network_file_contents` | file (by id), one each | with its file |
| `NetworkFollow` | `network_follows` | two members (by id) | by hand (unfollow, remove a follower), on a block, or with either account |
| `NetworkFollowRequest` | `network_follow_requests` | two members (by id) | once answered or withdrawn, on a block, when the card turns public (approved), or with either account |
| `NetworkRestriction` | `network_restrictions` | member (by id), on another | by hand, or with either account |
| `NetworkTagFollow` | `network_tag_follows` | member (by id) | by hand, or with its account |
| `NetworkIdea` | `network_ideas` | shared by the members, suggested by one (by id, none once their account is deleted) | by its author while only they support it, or by the administrators; kept when its author's account is deleted |
| `NetworkIdeaVote` | `network_idea_votes` | idea and member (by id), once each | taken back, moved when its idea is merged, with its idea or the member's account |
| `NetworkMeetup` | `network_meetups` | organizer (by id) | never by hand (cancelled instead), with its organizer's account |
| `NetworkMeetupAttendee` | `network_meetup_attendees` | event and member (by id), once each, going or interested | taken back, with its event or the member's account |
| `NetworkInvitation` | `network_invitations` | inviter (by id), the contact (by id) and the address as its SHA-256 | with the inviter's or invitee's account (`email_hash`), or on contact erasure/anonymization |
| `NetworkInvitationOptOut` | `network_invitation_opt_outs` | no account: an address's SHA-256 that declined every invitation | never |
| `NetworkNotification` | `network_notifications` | member (by id) | with its post, or the recipient's or actor's account; never otherwise, read or not |
| `NetworkReport` | `network_reports` | member (by id), on a post, comment, message or member | never once decided (the audit trail); with the reporter's or target's account |
| `NetworkConversation` | `network_conversations` | shared by its members | with its last member's account, its messages, their reactions and files with it |
| `NetworkConversationMember` | `network_conversation_members` | conversation and member (by id) | on leaving a group, or with its account |
| `NetworkMessage` | `network_messages` (embeds `NetworkOpportunityCard` and `NetworkLinkPreview`) | conversation and sender (by id) | never: deleting within 15 minutes, or by the moderators, empties it and sets `deleted_at`; kept with its sender's account |
| `NetworkMessageReaction` | `network_message_reactions` | member and message (by id) | by hand, when its message is deleted, or with its account |
| `Testimonial` | `testimonials` | freelance (by id); a contact (by id) or an external person by name and email, asked through a hashed one-time link | by hand, with its contact (or matched by email/`recipientName`/`authorName` on erasure/dormant anonymization), or with its account; an expired request stays |

Element collections (`user_skills`, `interview_step_checklist`, `invoice_lines`, `booking_windows`...) hold simple
values owned by one row and go with it. Use them for owned scalar lists; use an entity when values need identity,
auditing, search, permissions or relationships.

`network_usefuls` (the retired **Useful** reaction) has no entity: databases created before keep it, emptied at startup by
`RetiredUsefulReactions` (see [Migration Reality](#migration-reality)); a schema created since has no such table.

## Ownership Rules

- A project belongs to one freelance and has one client: the final client, or an ESN when the final client is unknown.
  It may have one middleman client, one source and one season of the same freelance.
- A contact belongs to one client and one freelance; its manager is a contact of the same workspace.
- Clients, sources, seasons, templates, invoices, compliance documents, the booking page and webhooks belong to one
  freelance. Sessions, account events and API tokens belong to one user.
- An activity report belongs to one project, one per month.
- A job offer belongs to no workspace; a job offer state belongs to one freelance and one offer.
- A network member belongs to one account (one each, its handle unique); posts, comments, reactions, votes, saves,
  drafts, files, follows, mutes, blocks, notifications and reports name members by account id, without a foreign key.
- A conversation belongs to no account: each member's reading, muting and archiving is theirs alone, in
  `network_conversation_members`. A testimonial belongs to one freelance.
- Every service checks that a record belongs to the caller's workspace; another workspace's record answers `404` or
  `403`, never its data.

Deletion rules:

- Deleting a project is refused (`409`) while any invoice or quote references it. Otherwise it deletes its interview
  steps, journal notes, files, activity reports, purchase orders, referrals, forfait milestones, time entries,
  subcontractors and subcontractor entries, mission log entries, transition plan, portal links, and network mission
  takes, clears `recurring_expenses.project_id`, `network_messages.card_taken_project_id`, and the exchanges about it,
  and clears the import of the offer it came from, so the offer can be imported again.
- A client still referenced by a project (as final client or intermediary), invoice, or quote cannot be deleted (`409`),
  although the JPA mapping would cascade: the service refuses first. Deleting a client deletes its contacts and external
  company snapshots, and clears its references from pipeline templates and network reviews.
- Before deleting contacts, the application clears in bulk the manager of those reporting to them (the column is also
  `ON DELETE SET NULL`), clears `project_subcontractors.contact_id`, and deletes linked testimonials and prospection
  campaign recipient rows, so loaded entities stay consistent.
- Deleting a source or a season keeps its projects, which lose that reference.
- Deleting a compliance document removes it from the packs that shared it.
- Invoices and quotes hold their client, project and activity report as plain ids; deleting a referenced client or
  project is refused (`409`) so billing history stays linked.
- Deleting a post deletes its likes, comment likes, votes, mission takes, comments, versions, saves, impressions,
  notifications and files; its reports stay, and its reposts stay, showing the original as gone. Deleting a comment deletes its replies
  and their likes, and unpins or unmarks it as the answer.
- Leaving the network, being banned or being on hold for deletion deletes nothing: the card is hidden, a former member
  comes back with the same card, and a banned one cannot. A scheduled draft waits while its author is away.
- An account deleted after its 30 days on hold takes its network rows with it: its card, posts with everything under
  them, comments, reactions, follows both ways, requests, mutes and blocks both ways, notifications it got or caused,
  reports it made or drew, drafts, held posts and files; surviving group conversations transfer `created_by` ownership
  to the earliest remaining member, surviving communities clear `creator_id` to `NULL` and auto-promote the earliest
  active non-removed, non-pending member to moderator when no moderator remains, and `network_messages.card_taken_project_id` references to purged projects are
  cleared. The conversations and the messages it sent, with their files, stay for the other side, from a former member.
- Files never attached to a post, a message or a held post are dropped every night a day after upload.
- `network_members.pinned_post_id` names the member's own post pinned on their page, cleared when that post is deleted;
  `about` and `show_missions` hold their About section and whether their won missions are listed (read from the
  workspace's projects, never stored twice).
- `network_posts.search_text` keeps each post's text folded (lower case, without accents or repeated spaces) for the
  search, set on every save; posts saved before it are folded once when the server is ready.
- `network_posts.community_id` names the community a post was posted in; deleting the community clears it, the post
  staying.
- `network_communities.private_community` makes a community joined on request (`network_community_members.pending`
  until a moderator answers) and its posts read by its members alone; `network_notifications.community_id` names the
  community a notification is about.
- `network_conversations.request_status` marks a conversation opened with a member neither followed: PENDING (one
  message from its creator, then waiting), ACCEPTED or DECLINED; none between members who follow each other.
  `network_members.message_requests` set to false refuses requests (none reads as taking them).
- `network_meetups` keeps Paris times (`ends_at` none reads as two hours after `starts_at`), its tags comma-separated,
  and `cancelled`; `network_meetup_attendees.reminded` marks the reminder sent the day before;
  `network_notifications.meetup_id` names the event a reminder or a cancellation is about.
- `network_ideas.status` is OPEN, PLANNED, IN_PROGRESS, DONE, DECLINED or MERGED (`merged_into_id` then naming the idea
  kept, its votes moved there); `network_notifications.idea_id` names the idea an `IDEA_STATUS` notification is about,
  deleted with the idea.
- Page views are dropped every night 90 days after they happened; `network_members.private_viewing` keeps a member
  out of the names their views show, and their own viewers' names from them.

## Entity Rules

### User And Freelance

- `users.email` and `freelances.email` are unique; so are `users.public_profile_slug` (3 to 40 lower-case letters,
  digits and single dashes) and `users.weekly_digest_token`.
- Columns added after accounts existed read a null as their default: `inactivity_days` as 14, `follow_up_days` as 5,
  `auto_archive` and `public_profile_enabled` as off, `booking_emails` and `new_offers_badge` as on,
  `onboarding_pending` as done.
- `skillDetails` is keyed by the skill as `skills` writes it, and keeps a detail only for a listed skill with a level or
  years.
- A soft-deleted or disabled account can neither sign in nor use a token issued before.
- `freelances.reversion_share` is the share of the gross daily rate the freelancer keeps, in percent.
- `users.ai_api_key` holds a member's own Anthropic key, encrypted, and `users.ai_model` its model; both null to use
  Indezy's key within its allowance ([ADR 0015](./adr/0015-ai-provider.md)).
- `users.share_rates` (null reads as off) is the account's opt-in to the rate benchmark; figures are computed on request
  from the won missions of the accounts that opted in, never stored ([ADR 0014](./adr/0014-aggregated-market-data.md)).
- The billing identity is embedded in `freelances` (`billing_*` columns, all nullable): an invoice copies it when
  issued, so later changes touch no issued invoice. `billing_late_payment_rate` (percent a year) is copied as
  `seller_late_payment_rate` on invoices and quotes; null states the statutory rate without a figure.
- `invoices.currency` (`EUR`, `USD`, `GBP`, `CHF`; null reads as `EUR`) and `invoices.exchange_rate` (euros for one
  unit, `numeric(14,6)`, null in euros) state an invoice's currency; amounts in euros are computed from them, never stored.

### Project

- A refused opportunity is `LOST` (abandoned by the recruiter) or `WITHDRAWN` (the freelancer withdrew). `refused_by`
  follows the status (`RECRUITER`, `FREELANCE`; a `LOST` sent with `FREELANCE`, as before the two statuses, becomes
  `WITHDRAWN`), and with `lost_reason` only means something for those two; `ended_on` and `end_reason` only for `WON`.
  The entity clears them whenever the opportunity leaves that status.
- `archived_at` takes the opportunity out of the pipeline without changing its status; clearing it restores it. It is
  set only by the archive actions and the nightly archiving, never by a project update.
- `board_position` is the manual order within a Kanban column; `tech_stack` holds comma-separated tags, 255
  characters at most.
- `ProjectStatus` keeps `WON` before `LOST` and `WITHDRAWN`, the funnel's order; the board shows the refused columns
  first.
- The mission's last day is `ended_on`, else its start plus its duration.

### Contacts

- `contact_relations` stores each pair once, lower contact id first, unique on (`first_contact_id`,
  `second_contact_id`).
- `contact_interactions.project_id` is `ON DELETE SET NULL`, and the application clears it in bulk before deleting a
  project; deleting or dormant-anonymizing a contact likewise clears `projects.activity_validator_id` and `projects.activity_validator_2_id`,
  and deleting an expense clears `subcontractor_entries.expense_id`.
- An anonymized contact keeps its row and its exchanges' dates and channels, with `anonymized_at` set and email
  bounce/complaint diagnostics (`email_bounce_reason`, `email_bounced_at`, `email_complained_at`) cleared; erasure and
  dormant retention also scrub linked, email-matched, and name-matched PII across `bookings`, `project_subcontractors`
  (`partner_name`, `notes`, `contact_id`), `project_referrals` (`referrer`, `note`), `mission_portal_links`
  (`recipient_email`), `compliance_packs` (`recipient`), `cv_shares` (`recipient`), `testimonials` (deleted on erasure;
  text/status/`token_hash`/`contact_id` cleared & hidden on dormant anonymization), `forwarded_expense_drafts`, `inbox_emails` (`contact_id` cleared alongside sender/subject), and
  `activity_reports` (`validator_name`, `decision_comment`), and delete linked `autopilot_drafts`,
  `scheduled_contact_emails`, `campaign_recipients`, and `network_invitations` (by `contact_id` and `email_hash`).

### Seasons

A season runs from its start to its end (inclusive), or from its start when it has no end. Saving a season attaches
the workspace's projects without a season created within its dates, and a new project without a season joins the
running season that started last.

### Activity Reports And Purchase Orders

- An activity report is unique per project, year and month (`uk_activity_reports_project_month`) and exists only for
  `WON` missions, staying reachable if the mission changes stage. A day appears once and belongs to the report's month;
  a day without an entry was not worked. Public holidays and business days are computed, not stored.
- Days and comment change only in `DRAFT` or `REJECTED`. Submitting issues a new link and clears an earlier decision;
  reopening returns to `DRAFT` and clears both. Only the SHA-256 of the validation token is stored, unique.
- A purchase order amendment points at its order through `amends_id`; usage against the ceilings is computed from the
  activity reports, not stored.

### Invoices

- `invoices.number` is unique per workspace and set at issue from `invoice_counters` (unique per workspace and year),
  read under a write lock so numbers never skip or repeat.
- Issuing freezes the seller (`seller_*`) and the buyer (`buyer_*`) columns. A credit note keeps the number and date of
  the invoice it credits. Amounts are computed from the lines (each line and its VAT to the cent), never stored.

### Account Security

- `account_sessions.session_key` is a unique UUID carried in the token's `sid` claim: a token works only while its
  session is open.
- `api_tokens` stores the token's SHA-256 (unique) and its first 12 characters, never the token. A token only reads;
  its `api_token_scopes` rows limit it to parts of the workspace, and none means all of it.

### Offers

- `job_offers` is unique per site and the site's identifier (`uk_job_offers_site_external_id`). `publisher_key`,
  `opening_key` and `copy_group` tell the copies of one mission on several sites; `company_key` is what publisher
  blocks match; `search_text` is the folded text keyword search reads; `suspicion` holds the suspicious-offer reasons
  as bits; `mentions_indexed_at` is null until the offer's mentions of profile terms are recorded in `offer_mentions`.
- On PostgreSQL, `OfferSearchIndex` builds a trigram index on `job_offers.search_text` at startup (see
  [Architecture](./architecture.md#offer-search-at-scale)).
- `job_offer_states` is unique per freelance and offer. The copies of a mission share their states: an action is
  written on each copy. `imported_project_id` is cleared when that project is deleted.
- Workspace settings are unique per freelance and their key: saved searches by name (at most 20, each with a unique
  unsubscribe `email_token`), dismissals by suggestion key, publisher blocks by `publisher_key` (at most 200), site
  exclusions and board visits by site.
- `offer_rate_benchmarks` is unique per skill and region, `offer_rate_history` per day, skill and region,
  `offer_skips` and `offer_appearances` per site and identifier. `offer_site_statuses` has one row per board, claimed
  by a run so two replicas never read the same board at once; `geo_places` caches unknown places too.

### Templates, Bookings And Webhooks

- Email and pipeline template names are unique per workspace whatever their case. A pipeline template's steps hold
  their checklist as lines of text.
- `booking_pages.freelance_id` and `booking_pages.slug` are unique; `bookings.notice_sent_at` claims the freelancer's
  email so it is sent once.
- A webhook delivery's `next_attempt_at` doubles as a two-minute lease while a replica sends it; 20 consecutive
  failures set the webhook inactive.

### Member Network

- `network_members.last_seen_at` is presence, not activity: the live stream sets it as it opens and at each 25-second
  heartbeat, and a member reads as online for 70 seconds after, only between two members who both show it.
- The network's rows name members and posts by plain id columns, without foreign keys: the services delete what
  hangs from a post, a comment or an account themselves (see [Ownership Rules](#ownership-rules)).

## Sensitive Data

Stored secrets that Indezy must decrypt are encrypted at rest by the application with AES-256-GCM (96-bit random nonce,
keyed from `INDEZY_ENCRYPTION_KEY` / `indezy.encryption.key` with fallback to `jwt.secret`): personal Anthropic API keys
(`users.ai_api_key`), TOTP secrets (`users.two_factor_secret`), webhook signing secrets (`webhooks.secret`), and private
`.ics` calendar feed tokens (`freelances.calendar_feed_token_enc`). Secrets it only checks are stored hashed: passwords
(BCrypt, in `users` and `freelances`), API tokens, 2FA recovery codes (`users.two_factor_recovery_codes`), password
reset / email verification tokens, activity report validation tokens, mission portal tokens
(`mission_portal_links.token_hash`), testimonial tokens (`testimonials.token_hash`), booking cancellation tokens,
compliance pack tokens, and CV share tokens (SHA-256). Unsubscribe
tokens of weekly digests and saved search emails are random opaque tokens stored in their rows. Uploaded files
(`project_attachments`, `compliance_documents`, `expense_receipts`, `support_attachments`, `profile_cvs`,
`document_*`) and the avatar (`users.avatar_image`, a data URL) are stored in the database. See
[Security](./security.md).

## Database Initialization

The local PostgreSQL container runs `infra/database/init/01-init.sql` once, when it creates its database. It enables
`pg_trgm` (for the offers' trigram index) and sets `jit = off`, `random_page_cost = 1.1` and `plan_cache_mode = force_custom_plan` for its role, as the
cluster's database setup hook does for the application's role. Tables are left to Hibernate.

`mask db-reset` runs the short-lived `seed` profile: Hibernate recreates the schema (`ddl-auto: create`), Spring loads
`data-dev.sql`, and the command prints the sample login. Tests run on H2 with `ddl-auto: create` and the seed files
under `indezy-server/src/test/resources` (`test-data.sql`, `project-test-data.sql` and their cleanup scripts).

## Migration Reality

There are no versioned migrations. `application.yml` sets `ddl-auto: update`, and no runtime profile overrides it, so
local runs, the devcontainer and production all let Hibernate add tables and columns at startup. The optional HA
overlay instead runs `update` once in its `indezy-schema-migration` Job, under a PostgreSQL advisory lock, and starts
the API replicas with `validate` (see [Deployment](./deployment.md)).

Hibernate `update` never drops, renames or narrows anything, and never rewrites a check constraint, so databases
created by older versions keep unused columns (such as `freelances.reversion_rate`, or the display settings of
`users` that were never applied: `date_format`, `time_format`, `currency`, `timezone`, `default_view`, `items_per_page`,
`auto_save`). Runners fix at startup what it
cannot, each doing nothing once the schema is current, in this order:

1. `ProjectStatusMigration`: when `projects_status_check` does not match `ProjectStatus`, moves retired statuses to
   `CONTACT` and rebuilds the constraint.
2. `NullableColumns`, `EnumCheckConstraints` and `ColumnLengths`: drop `NOT NULL` on columns relaxed in entities, widen every enum column's check constraint missing a value (the
   enum's values plus those it allowed before), and widen every varchar column shorter than its entity declares. Neither ever
   narrows, so stored rows and the version still running during a rollout keep working.
3. `RefusedByBackfill`: gives refused opportunities without `refused_by` the side their reason tells.
4. `ReversionRateMigration`: moves an old `reversion_rate` (the share taken) to `reversion_share` (100 less it) and
   empties the old column.
5. `RefusalStatusMigration`: moves the opportunities refused by the freelancer from `LOST` to `WITHDRAWN`, and says
   the recruiter refused the other `LOST` ones that did not say who.
6. `RetiredUsefulReactions`: empties `network_usefuls`, the **Useful** reaction being gone; the table stays, empty, for
   the version still running during a rollout.
7. `RetiredOfferSites`: deletes the rows of a job board the feed no longer reads (any value missing from `OfferSite`
   in a site column: its offers with what refers to them, runs, skips, copies and workspace exclusions), which
   Hibernate could not load.
8. `NetworkReviewSchemaMigration`: drops the legacy single-track unique constraint `uk_network_reviews_author_company`,
   relaxes `payment_rating` nullability for `INTERVIEW` reviews, backfills `track='MISSION'` and verification flags,
   and ensures the dual-track unique constraint `uk_network_reviews_author_company_track` and `idx_company_watch_key`.

`OfferSearchIndex` builds the trigram index and the index of the offers whose mentions are still to record, `JobBoardSourcesBackfill` gives workspaces that lack them the job
boards as sources, and `NetworkSearchTextBackfill` populates missing search text on member network rows once the server is ready. The constraint, index and column runners act on PostgreSQL only.

PostgreSQL indexes no foreign key by itself, so the entities declare an index (`@Index`) on every column a record is
read by: its workspace, its account, its opportunity, its client or contact, any record it belongs to or names, and the
owner of a list kept beside it (a report's days, a member's skills). `EntityIndexesTest` fails on a new one left
without, listing the few read only after another indexed column. `update` creates a newly declared index at the next
start with a plain `CREATE INDEX`, which blocks writes to its table while it builds: seconds for a workspace's tables;
for the large tables (the offers), build it beforehand with `CREATE INDEX CONCURRENTLY` under the same name, which
`update` then leaves alone.

Before data becomes more valuable: introduce Flyway or Liquibase, baseline the current schema, stop using
`ddl-auto: update` in deployed environments, validate migrations in CI, and document rollback and restore in
[Operations](./operations.md).

## Related Guides

- [Features](./features.md)
- [Development](./development.md)
- [Security](./security.md)
- [Architecture Overview and ADR Index](./architecture.md)
