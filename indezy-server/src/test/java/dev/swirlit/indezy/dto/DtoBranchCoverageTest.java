package dev.swirlit.indezy.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DtoBranchCoverageTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void globalSearchResultDtoCoercesNullListsToEmpty() {
        GlobalSearchResultDto empty = new GlobalSearchResultDto(
            null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null);
        assertThat(empty.projects()).isEmpty();
        assertThat(empty.clients()).isEmpty();
        assertThat(empty.contacts()).isEmpty();
        assertThat(empty.notes()).isEmpty();
        assertThat(empty.members()).isEmpty();
        assertThat(empty.posts()).isEmpty();
        assertThat(empty.messages()).isEmpty();
        assertThat(empty.invoices()).isEmpty();
        assertThat(empty.quotes()).isEmpty();
        assertThat(empty.expenses()).isEmpty();
        assertThat(empty.sources()).isEmpty();
        assertThat(empty.purchaseOrders()).isEmpty();
        assertThat(empty.trainings()).isEmpty();
        assertThat(empty.documents()).isEmpty();
        assertThat(empty.interactions()).isEmpty();
        assertThat(empty.cvProfiles()).isEmpty();
        assertThat(empty.emailTemplates()).isEmpty();
        assertThat(empty.communities()).isEmpty();
        assertThat(empty.events()).isEmpty();
        assertThat(empty.ideas()).isEmpty();
    }

    @Test
    void workspaceImportFileIsEmptyAndHasBillingDataDetectEverySection() throws Exception {
        WorkspaceImportFile empty = mapper.readValue("{}", WorkspaceImportFile.class);
        assertThat(empty.isEmpty()).isTrue();
        assertThat(empty.hasBillingData()).isFalse();

        WorkspaceImportFile blankBilling = mapper.readValue("{\"billing\":{\"legalName\":\"   \"}}", WorkspaceImportFile.class);
        assertThat(blankBilling.hasBillingData()).isFalse();
        assertThat(blankBilling.isEmpty()).isTrue();

        List<String> nonEmptySnippets = List.of(
            "{\"sources\":[{\"name\":\"A\"}]}",
            "{\"clients\":[{\"companyName\":\"A\"}]}",
            "{\"contacts\":[{\"firstName\":\"A\"}]}",
            "{\"seasons\":[{\"name\":\"A\"}]}",
            "{\"projects\":[{\"role\":\"A\"}]}",
            "{\"projectNotes\":[{\"content\":\"A\"}]}",
            "{\"billing\":{\"legalName\":\"Acme\"}}",
            "{\"invoices\":[{\"number\":\"F1\",\"lines\":[]}]}",
            "{\"quotes\":[{\"number\":\"D1\",\"lines\":[]}]}",
            "{\"expenses\":[{\"label\":\"Train\"}]}",
            "{\"activityReports\":[{\"year\":2026,\"month\":1}]}",
            "{\"purchaseOrders\":[{\"number\":\"PO1\",\"amendments\":[]}]}",
            "{\"contactInteractions\":[{\"summary\":\"Hi\"}]}",
            "{\"contactRelations\":[{\"note\":\"Rel\"}]}",
            "{\"experiences\":[{\"employer\":\"A\"}]}",
            "{\"educations\":[{\"school\":\"A\"}]}",
            "{\"trainings\":[{\"title\":\"A\"}]}",
            "{\"cvProfiles\":[{\"name\":\"A\"}]}",
            "{\"testimonials\":[{\"authorName\":\"A\"}]}",
            "{\"emailTemplates\":[{\"name\":\"A\"}]}",
            "{\"pipelineTemplates\":[{\"name\":\"A\",\"steps\":[]}]}",
            "{\"offerSearches\":[{\"name\":\"A\"}]}"
        );
        for (String snippet : nonEmptySnippets) {
            WorkspaceImportFile f = mapper.readValue(snippet, WorkspaceImportFile.class);
            assertThat(f.isEmpty()).as(snippet).isFalse();
        }
    }
}
