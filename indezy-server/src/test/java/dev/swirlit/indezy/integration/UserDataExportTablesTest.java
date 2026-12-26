package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.service.account.AccountPurge;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static java.util.Map.entry;

/**
 * Every table holding an account's data is accounted for by its data export (the right to data portability): the export
 * key that carries it, the reason it is left out (derived, technical, or a secret), or, while it waits to be added, in
 * {@link #NOT_YET}. A table added to the purge and to none of them fails this test: decide where it goes.
 */
class UserDataExportTablesTest {

    /** The tables the export carries, and under which key. */
    static final Map<String, String> EXPORTED = Map.ofEntries(
        entry("users", "profile"), entry("user_skills", "profile"), entry("user_skill_details", "profile"), entry("user_languages", "profile"),
        entry("freelances", "freelance"), entry("network_members", "networkMembership"), entry("network_posts", "networkPosts"),
        entry("network_post_tags", "networkPosts"), entry("network_comments", "networkActivity"), entry("network_likes", "networkActivity"),
        entry("network_comment_likes", "networkActivity"), entry("network_bookmarks", "networkActivity"), entry("network_follows", "networkActivity"),
        entry("network_tag_follows", "networkActivity"), entry("network_conversation_members", "networkMessagesSent"),
        entry("network_reviews", "networkReviews"), entry("network_review_votes", "networkOtherActivity"),
        entry("company_watches", "networkOtherActivity"), entry("network_drafts", "networkDrafts"), entry("invoices", "invoices"),
        entry("invoice_lines", "invoices"), entry("quotes", "quotes"), entry("quote_lines", "quotes"), entry("expenses", "expenses"),
        entry("expense_receipts", "expenses"), entry("recurring_expenses", "recurringExpenses"),
        entry("forwarded_expense_drafts", "forwardedExpenseDrafts"),
        entry("projects", "projects"), entry("project_contract_checks", "projects"), entry("project_notes", "projectNotes"),
        entry("project_chat_messages", "aiConversations"), entry("interview_steps", "projects"),
        entry("interview_step_checklist", "projects"), entry("project_referrals", "projectReferrals"), entry("seasons", "seasons"),
        entry("clients", "clients"), entry("external_company_snapshots", "externalCompanySnapshots"), entry("contacts", "contacts"), entry("contact_interactions", "contactInteractions"),
        entry("contact_relations", "contactRelations"), entry("prospection_campaigns", "prospectionCampaigns"),
        entry("campaign_sequence_steps", "prospectionSequences"), entry("campaign_recipients", "prospectionSequences"),
        entry("scheduled_contact_emails", "scheduledEmails"), entry("sources", "sources"), entry("activity_reports", "activityReports"),
        entry("activity_report_days", "activityReports"), entry("purchase_orders", "purchaseOrders"),
        entry("compliance_documents", "complianceDocuments"), entry("trainings", "trainings"),
        entry("simulation_scenarios", "simulationScenarios"), entry("mission_portal_links", "missionPortalLinks"),
        entry("mission_log_entries", "missionLogEntries"), entry("mission_log_entry_tags", "missionLogEntries"),
        entry("mission_transition_plans", "missionTransitionPlans"),
        entry("project_milestones", "projectMilestones"), entry("project_time_entries", "projectTimeEntries"),
        entry("project_subcontractors", "projectSubcontractors"), entry("subcontractor_entries", "subcontractorEntries"), entry("profile_experiences", "experiences"),
        entry("profile_educations", "educations"), entry("profile_cvs", "cv"), entry("cv_profiles", "cvProfiles"),
        entry("cv_profile_revisions", "cvProfileRevisions"), entry("cv_versions", "cvVersions"), entry("testimonials", "testimonials"),
        entry("compliance_packs", "compliancePacks"), entry("compliance_pack_documents", "compliancePacks"), entry("booking_pages", "bookingPage"),
        entry("booking_windows", "bookingPage"), entry("bookings", "bookings"),
        entry("unavailability_periods", "unavailabilityPeriods"), entry("job_offer_states", "jobOffers"),
        entry("saved_offer_searches", "offerSearches"), entry("offer_suggestion_dismissals", "dismissedOfferSearchSuggestions"),
        entry("offer_site_exclusions", "excludedOfferSites"), entry("offer_board_visits", "offerSiteVisits"),
        entry("offer_publisher_blocks", "blockedOfferPublishers"), entry("pipeline_templates", "pipelineTemplates"),
        entry("pipeline_template_steps", "pipelineTemplates"), entry("project_attachments", "projectAttachments"),
        entry("email_templates", "emailTemplates"), entry("account_sessions", "sessions"), entry("account_events", "accountActivity"),
        entry("support_requests", "supportRequests"), entry("support_messages", "supportRequests"), entry("api_tokens", "apiTokens"), entry("api_token_scopes", "apiTokens"),
        entry("webhooks", "webhooks"), entry("webhook_events", "webhooks"), entry("cv_shares", "cvShares"),
        entry("network_meetups", "networkOtherActivity"), entry("network_meetup_attendees", "networkOtherActivity"),
        entry("network_meetup_comments", "networkOtherActivity"),
        entry("network_invitations", "networkOtherActivity"), entry("network_restrictions", "networkOtherActivity"),
        entry("network_reports", "networkOtherActivity"), entry("network_follow_requests", "networkOtherActivity"),
        entry("network_community_members", "networkOtherActivity"), entry("network_idea_votes", "networkOtherActivity"),
        entry("network_poll_votes", "networkOtherActivity"), entry("network_mission_takes", "networkOtherActivity"),
        entry("network_message_reactions", "networkOtherActivity"), entry("network_post_dismissals", "networkOtherActivity"),
        entry("network_held", "networkOtherActivity"), entry("network_post_versions", "networkOtherActivity"),
        entry("network_files", "networkOtherActivity"), entry("offer_ai_verdicts", "ai"), entry("autopilot_drafts", "ai"),
        entry("autopilot_packs", "ai"), entry("inbox_emails", "ai"));

    /** The tables left out, each for its reason. */
    static final Map<String, String> LEFT_OUT = Map.ofEntries(
        entry("invoice_counters", "derived: the next numbers, read off the invoices"), entry("quote_counters", "derived: the next numbers"),
        entry("ai_usage", "technical: the AI's counted cost"), entry("push_subscriptions", "technical: a browser's push address"),
        entry("network_post_impressions", "technical: which posts were shown, for For you"),
        entry("network_page_views", "about others: who viewed the member's page, read on the page"),
        entry("network_notifications", "derived: what others did, told to the member"),
        entry("network_file_contents", "files: downloaded from their post"), entry("support_attachments", "files: downloaded from the request"),
        entry("project_documents", "files: downloaded from their opportunity"), entry("document_logos", "files: downloaded from Billing"),
        entry("document_terms_files", "files: downloaded from Billing"), entry("document_font_files", "files: kept in Billing"),
        entry("document_letterheads", "files: downloaded from Billing"), entry("document_templates", "files: downloaded from Billing"),
        entry("webhook_deliveries", "technical: the deliveries' log"));

    /** The tables the export does not carry yet: to add, then to move to {@link #EXPORTED}. */
    static final Set<String> NOT_YET = Set.of();

    @Test
    void accountsForEveryTableHoldingAnAccountsData() {
        Set<String> named = new HashSet<>(EXPORTED.keySet());
        named.addAll(LEFT_OUT.keySet());
        named.addAll(NOT_YET);
        assertThat(java.util.Collections.disjoint(EXPORTED.keySet(), LEFT_OUT.keySet())).as("a table both exported and left out").isTrue();
        assertThat(java.util.Collections.disjoint(EXPORTED.keySet(), NOT_YET)).as("a table both exported and not yet").isTrue();
        assertThat(java.util.Collections.disjoint(LEFT_OUT.keySet(), NOT_YET)).as("a table both left out and not yet").isTrue();
        assertThat(named).as("tables named here the purge no longer has").isSubsetOf(AccountPurge.purgedTables());
        assertThat(AccountPurge.purgedTables()).as("tables holding an account's data the export does not account for").isSubsetOf(named);
    }
}
