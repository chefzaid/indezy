package dev.swirlit.indezy.model.enums;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ApiTokenScopeTest {

    @Test
    void findsThePartOfTheWorkspaceAPathReads() {
        assertThat(ApiTokenScope.of("/projects/4/activity-reports/2026/11")).contains(ApiTokenScope.MISSIONS);
        assertThat(ApiTokenScope.of("/projects/4/purchase-orders")).contains(ApiTokenScope.MISSIONS);
        assertThat(ApiTokenScope.of("/purchase-orders/9")).contains(ApiTokenScope.MISSIONS);
        assertThat(ApiTokenScope.of("/projects/4")).contains(ApiTokenScope.OPPORTUNITIES);
        assertThat(ApiTokenScope.of("/projects/kanban/1")).contains(ApiTokenScope.OPPORTUNITIES);
        assertThat(ApiTokenScope.of("/interview-steps/by-freelance/1")).contains(ApiTokenScope.OPPORTUNITIES);
        assertThat(ApiTokenScope.of("/contacts")).contains(ApiTokenScope.CONTACTS);
        assertThat(ApiTokenScope.of("/invoices/export/2026")).contains(ApiTokenScope.INVOICES);
        assertThat(ApiTokenScope.of("/compliance-documents/3/content")).contains(ApiTokenScope.DOCUMENTS);
        assertThat(ApiTokenScope.of("/offers/feed")).contains(ApiTokenScope.OFFERS);
        assertThat(ApiTokenScope.of("/bookings")).contains(ApiTokenScope.BOOKINGS);
        assertThat(ApiTokenScope.of("/users/booking-page")).contains(ApiTokenScope.BOOKINGS);
        assertThat(ApiTokenScope.of("/email-templates")).contains(ApiTokenScope.TEMPLATES);
        assertThat(ApiTokenScope.of("/pipeline-templates")).contains(ApiTokenScope.TEMPLATES);
        assertThat(ApiTokenScope.of("/users/profile")).contains(ApiTokenScope.PROFILE);
        assertThat(ApiTokenScope.of("/users/experiences")).contains(ApiTokenScope.PROFILE);
        assertThat(ApiTokenScope.of("/users/educations")).contains(ApiTokenScope.PROFILE);
        assertThat(ApiTokenScope.of("/users/cv-profiles")).contains(ApiTokenScope.PROFILE);
        assertThat(ApiTokenScope.of("/users/cv/info")).contains(ApiTokenScope.PROFILE);
        assertThat(ApiTokenScope.of("/testimonials")).contains(ApiTokenScope.PROFILE);
        assertThat(ApiTokenScope.of("/application-profile")).contains(ApiTokenScope.EXTENSION);
        assertThat(ApiTokenScope.of("/application-profile/cv")).contains(ApiTokenScope.EXTENSION);
        assertThat(ApiTokenScope.of("/users/export")).isEmpty();
        assertThat(ApiTokenScope.of("/users/sessions")).isEmpty();
        assertThat(ApiTokenScope.of("/users/api-tokens")).isEmpty();
        assertThat(ApiTokenScope.of("/users/billing")).isEmpty();
        assertThat(ApiTokenScope.of("/projectsx")).isEmpty();
        assertThat(ApiTokenScope.of("/search")).isEmpty();
    }
}
