package dev.swirlit.indezy.dto;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DtoBranchCoverageTest {

    @Test
    void coversNullListCompactConstructorsAndBillingIdentityValidationBranches() {
        var summary = new CompanyReputationDtos.CompanySummary(
            "name:acme", "Acme", null, null, 0, 0, 0, null, null, null, null, null, 0,
            null, null, null, null, 0, null, false, null);
        assertThat(summary.topRedFlags()).isEmpty();

        var profile = new CompanyReputationDtos.CompanyProfile(summary, null, null, null, null, null, null, null, null);
        assertThat(profile.tjmBrackets()).isEmpty();
        assertThat(profile.reviews()).isEmpty();
        assertThat(profile.externalLinks()).isEmpty();

        var leaderboards = new CompanyReputationDtos.Leaderboards(null, null, null, null);
        assertThat(leaderboards.fastestPaying()).isEmpty();
        assertThat(leaderboards.topRatedClients()).isEmpty();
        assertThat(leaderboards.mostTransparentEsns()).isEmpty();
        assertThat(leaderboards.redFlagWatchlist()).isEmpty();

        var brief = new CompanyReputationDtos.ReputationBrief(false, false, 0, null, null, null, null);
        assertThat(brief.strengths()).isEmpty();
        assertThat(brief.watchOuts()).isEmpty();
        assertThat(brief.interviewQuestions()).isEmpty();

        var portal = new MissionPortalDtos.PublicPortal(
            "Portal", null, "Lead", "Acme", null, null, true, true, true, true, true, null, null, null, null);
        assertThat(portal.cras()).isEmpty();
        assertThat(portal.invoices()).isEmpty();
        assertThat(portal.purchaseOrders()).isEmpty();
        assertThat(portal.complianceDocuments()).isEmpty();

        var pub = new PublicProfileDto(
            "A", "B", null, null, null, null, List.of(), List.of(), null, null, null, null, false,
            null, null, null, null, null, false);
        assertThat(pub.certifications()).isEmpty();
        assertThat(pub.testimonials()).isEmpty();
        assertThat(pub.experiences()).isEmpty();
        assertThat(pub.educations()).isEmpty();

        // BillingIdentityDto: blank header, blank accentColor, blank quoteAccentColor -> normalized to null; non-hex quoteAccentColor -> readable true
        var blankColors = new BillingIdentityDto(
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            "   ", null, null, null, null, null, null, null, null, null, null, null, "   ",
            null, null, null, null, null, null, null, "   ", null, null, null, null, null, null,
            null, null, null, null, null, null, null, null);
        assertThat(blankColors.header()).isNull();
        assertThat(blankColors.accentColor()).isNull();
        assertThat(blankColors.quoteAccentColor()).isNull();
        assertThat(blankColors.isQuoteAccentReadable()).isTrue();

        var badHexQuote = new BillingIdentityDto(
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, "not-hex", null, null, null, null, null, null,
            null, null, null, null, null, null, null, null);
        assertThat(badHexQuote.isQuoteAccentReadable()).isTrue();
    }
}
