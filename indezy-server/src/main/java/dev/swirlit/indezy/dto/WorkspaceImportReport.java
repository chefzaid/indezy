package dev.swirlit.indezy.dto;

import java.util.List;

/**
 * What an import of an account export adds to a workspace, section by section: each record new, already there (a
 * duplicate, left as it is) or invalid (left out, with why). A preview reports it without writing anything.
 */
public record WorkspaceImportReport(boolean applied, List<Section> sections) {

    /** Records listed per section; the counts cover them all. */
    public static final int ITEMS_MAX = 200;

    public WorkspaceImportReport {
        sections = List.copyOf(sections);
    }

    public enum Kind {
        SOURCES,
        CLIENTS,
        CONTACTS,
        SEASONS,
        PROJECTS,
        PROJECT_NOTES,
        BILLING,
        INVOICES,
        QUOTES,
        EXPENSES,
        ACTIVITY_REPORTS,
        PURCHASE_ORDERS,
        CONTACT_INTERACTIONS,
        CONTACT_RELATIONS,
        EXPERIENCES,
        EDUCATIONS,
        TRAININGS,
        CV_PROFILES,
        TESTIMONIALS,
        EMAIL_TEMPLATES,
        PIPELINE_TEMPLATES,
        OFFER_SEARCHES,
        SIMULATION_SCENARIOS,
        RECURRING_EXPENSES,
        UNAVAILABILITY_PERIODS,
        PROJECT_REFERRALS,
        PROJECT_MILESTONES,
        PROJECT_TIME_ENTRIES,
        MISSION_LOG_ENTRIES,
        PROJECT_SUBCONTRACTORS,
        SUBCONTRACTOR_ENTRIES,
        MISSION_TRANSITION_PLANS
    }

    public enum Status { NEW, DUPLICATE, INVALID }

    public record Section(Kind kind, int total, int added, int duplicates, int invalid, List<Item> items) {

        public Section {
            items = List.copyOf(items);
        }
    }

    /** One record, named as the workspace shows it; {@code reason} says why an invalid one is left out. */
    public record Item(String label, Status status, String reason) {

        // Spring MVC logs bodies through toString at DEBUG: the status only, never a client's or contact's name.
        @Override
        public String toString() {
            return "Item[status=" + status + "]";
        }
    }
}
