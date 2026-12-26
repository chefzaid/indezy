package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.OfferDto;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WeeklyDigestComposerTest {

    private static final LocalDate WEEK = LocalDate.of(2026, 10, 26);

    private final WeeklyDigestComposer composer = new WeeklyDigestComposer(
        new MailProperties("re_test", "Indezy <noreply@swirlit.dev>", "https://indezy.example/", "https://api.resend.test"));

    private static DashboardStatsDto stats() {
        return DashboardStatsDto.builder()
            .projectsByStatus(Map.of("CONTACT", 2L, "INTERVIEW", 1L, "OFFER", 0L, "WON", 4L))
            .upcomingInterviews(List.of(DashboardStatsDto.UpcomingInterview.builder().title("Entretien <technique>").role("Lead Java")
                .clientName("Acme").date(LocalDateTime.of(2026, 10, 29, 14, 0)).build()))
            .followUpsDue(List.of(DashboardStatsDto.FollowUpDue.builder().name("Léa Martin").clientName("Alten").daysWaiting(6).build()))
            .staleOpportunities(List.of(DashboardStatsDto.StaleOpportunity.builder().role("Architecte").daysSinceActivity(21).build()))
            .missionsEndingSoon(List.of(DashboardStatsDto.MissionEndingSoon.builder().role("Dev Kotlin").clientName("Thales")
                .endDate(LocalDate.of(2026, 11, 30)).build()))
            .overdueInvoices(List.of(DashboardStatsDto.OverdueInvoice.builder().number("F2026-0003").clientName("Alten")
                .total(new BigDecimal("4200.00")).daysLate(12).remindedOn(LocalDate.of(2026, 10, 20)).build()))
            .build();
    }

    private static DashboardStatsDto quiet() {
        return DashboardStatsDto.builder().projectsByStatus(Map.of("WON", 3L)).upcomingInterviews(List.of()).followUpsDue(List.of())
            .staleOpportunities(List.of()).missionsEndingSoon(List.of()).build();
    }

    @Test
    void writesTheWeekInFrenchWithEverySectionEscaped() {
        OfferDto offer = mock(OfferDto.class);
        when(offer.id()).thenReturn(42L);
        when(offer.title()).thenReturn("Lead Java");
        Email email = composer.compose(new WeeklyDigestComposer.Digest(7L, "Zaid", "zaid@example.com", DocumentLanguage.FR, "tok", WEEK,
            WeeklyDigestComposer.Week.of(stats()), List.of(offer), 8,
            List.of(new NetworkDtos.DigestPost("kafka", "Léo Martin", "Retour sur <Kafka> Streams", 12)), null));

        assertThat(email.subject()).isEqualTo("Votre semaine Indezy du 26 octobre 2026");
        assertThat(email.text()).contains("Bonjour Zaid, voici votre semaine", "3 opportunités en cours : 2 premier contact, 1 entretien, 0 offre",
            "jeu. 29 oct., 14h00 · Entretien <technique> · Lead Java (Acme)", "Léa Martin (Alten), sans réponse depuis 6 jours",
            "Architecte, rien depuis 21 jours", "Factures en retard de paiement",
            "F2026-0003, Alten, 4\u202F200,00\u00A0€, en retard de 12 jours, relancée le 20 octobre 2026", "Dev Kotlin (Thales), fin le 30 novembre 2026", "8 nouvelles offres correspondent",
            "https://indezy.example/offers/42", "Et 7 de plus", "Les plus aimées des étiquettes que vous suivez",
            "#kafka · Léo Martin : « Retour sur <Kafka> Streams » (12 J'aime)", "https://indezy.example/network/tags/kafka");
        assertThat(email.html()).contains("Entretien &lt;technique&gt;", "&lt;Kafka&gt;").doesNotContain("<technique>", "<Kafka>");
        assertThat(email.headers()).containsEntry("List-Unsubscribe", "<https://indezy.example/api/public/weekly-digest/unsubscribe/tok>")
            .containsEntry("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
        assertThat(email.idempotencyKey()).isEqualTo("weekly-digest/7/2026-10-26");
        assertThat(email.toString()).doesNotContain("zaid@example.com");
    }

    @Test
    void leavesOutWhatHasNothingToSay() {
        DashboardStatsDto stats = stats();
        stats.setUpcomingInterviews(List.of());
        stats.setFollowUpsDue(List.of());
        Email email = composer.compose(new WeeklyDigestComposer.Digest(7L, "Zaid", "zaid@example.com", DocumentLanguage.EN, "tok", WEEK,
            WeeklyDigestComposer.Week.of(stats), List.of(), 0, List.of(), null));

        assertThat(email.subject()).isEqualTo("Your Indezy week of 26 October 2026");
        assertThat(email.text()).contains("3 open opportunities", "Opportunities gone quiet").doesNotContain("Interviews", "Follow-ups",
            "match your profile");
    }

    @Test
    void tellsTheNetworksWeek() {
        NetworkDtos.NetworkWeek network = new NetworkDtos.NetworkWeek("zaid_c",
            List.of(new NetworkDtos.DigestLine(4L, "Léo Martin", "Retour sur Kafka", 9)), List.of(new NetworkDtos.DigestLine(5L, "Inès B", "Lead Spark à Lyon", 0)),
            2, List.of("Léa Durand", "Paul Roy"), 1);
        Email email = composer.compose(new WeeklyDigestComposer.Digest(7L, "Zaid", "zaid@example.com", DocumentLanguage.FR, "tok", WEEK,
            WeeklyDigestComposer.Week.of(quiet()), List.of(), 0, List.of(), network));
        assertThat(email.text()).contains("Les plus suivies chez les membres que vous suivez", "Léo Martin : « Retour sur Kafka » (9 réactions)",
            "https://indezy.example/network/posts/4", "Missions transmises qui correspondent à votre carte", "Inès B : « Lead Spark à Lyon »",
            "https://indezy.example/network/posts/5", "Votre réseau cette semaine", "2 nouveaux abonnés : Léa Durand, Paul Roy",
            "1 membre a consulté votre page", "https://indezy.example/m/zaid_c");
    }

    @Test
    void tellsAnEmptyWeek() {
        assertThat(new WeeklyDigestComposer.Digest(7L, "Zaid", "z@example.com", DocumentLanguage.EN, "tok", WEEK, WeeklyDigestComposer.Week.of(quiet()), List.of(), 0,
            List.of(), null).isEmpty()).isTrue();
        assertThat(new WeeklyDigestComposer.Digest(7L, "Zaid", "z@example.com", DocumentLanguage.EN, "tok", WEEK, WeeklyDigestComposer.Week.of(quiet()), List.of(), 2,
            List.of(), null).isEmpty()).isFalse();
        assertThat(new WeeklyDigestComposer.Digest(7L, "Zaid", "z@example.com", DocumentLanguage.EN, "tok", WEEK, WeeklyDigestComposer.Week.of(quiet()), List.of(), 0,
            List.of(new NetworkDtos.DigestPost("java", "Inès", "Bonjour", 1)), null).isEmpty()).isFalse();
        assertThat(new WeeklyDigestComposer.Digest(7L, "Zaid", "z@example.com", DocumentLanguage.EN, "tok", WEEK, WeeklyDigestComposer.Week.of(quiet()), List.of(), 0,
            List.of(), new NetworkDtos.NetworkWeek("zaid", List.of(), List.of(), 0, List.of(), 3)).isEmpty()).isFalse();
        assertThat(WeeklyDigestComposer.Week.of(DashboardStatsDto.builder().build()).open()).isZero();
    }

    @Test
    void tellsThisWeeksGoalAgainstTheBench() {
        DashboardStatsDto stats = quiet();
        stats.setBenchPlan(DashboardStatsDto.BenchPlan.builder().projectId(4L).weeksLeft(7).weeklyGoal(3).activeOpportunities(2).build());
        WeeklyDigestComposer.Digest digest = new WeeklyDigestComposer.Digest(7L, "Zaid", "z@example.com", DocumentLanguage.EN, "tok", WEEK,
            WeeklyDigestComposer.Week.of(stats), List.of(), 0, List.of(), null);
        assertThat(digest.isEmpty()).isFalse();
        assertThat(composer.compose(digest).text()).contains("This week's goal",
            "Your mission ends in 7 weeks: add 3 opportunities this week (2 under way).", "https://indezy.example/dashboard");

        stats.setBenchPlan(DashboardStatsDto.BenchPlan.builder().weeklyGoal(8).build());
        assertThat(composer.compose(new WeeklyDigestComposer.Digest(7L, "Zaid", "z@example.com", DocumentLanguage.FR, "tok", WEEK,
            WeeklyDigestComposer.Week.of(stats), List.of(), 0, List.of(), null)).text())
            .contains("Entre deux missions : ajoutez 8 opportunités cette semaine (0 en cours).");
        assertThat(WeeklyDigestComposer.Week.of(stats).only(java.util.Set.of()).bench()).isNull();

        // One week left and one opportunity to add read in the singular; a mission ending today says so.
        stats.setBenchPlan(DashboardStatsDto.BenchPlan.builder().projectId(4L).weeksLeft(1).weeklyGoal(1).activeOpportunities(1).build());
        assertThat(composer.compose(new WeeklyDigestComposer.Digest(7L, "Zaid", "z@example.com", DocumentLanguage.EN, "tok", WEEK,
            WeeklyDigestComposer.Week.of(stats), List.of(), 0, List.of(), null)).text())
            .contains("Your mission ends in 1 week: add 1 opportunity this week (1 under way).");
        stats.setBenchPlan(DashboardStatsDto.BenchPlan.builder().projectId(4L).weeksLeft(0).weeklyGoal(8).activeOpportunities(0).build());
        assertThat(composer.compose(new WeeklyDigestComposer.Digest(7L, "Zaid", "z@example.com", DocumentLanguage.FR, "tok", WEEK,
            WeeklyDigestComposer.Week.of(stats), List.of(), 0, List.of(), null)).text())
            .contains("Votre mission se termine aujourd'hui : ajoutez 8 opportunités cette semaine (0 en cours).");
    }

    @Test
    void coversComposeTestDigestEmptyChecksOfferFactsAndSingularPluralNetworkActivity() {
        WeeklyDigestComposer.Digest quietDigest = new WeeklyDigestComposer.Digest(7L, "Zaid", "z@example.com", DocumentLanguage.EN, "tok", WEEK,
            WeeklyDigestComposer.Week.of(quiet()), List.of(), 0, List.of(), null);
        assertThat(quietDigest.toString()).isEqualTo("Digest[7, 2026-10-26]");
        Email testEmpty = composer.composeTest(quietDigest, "test-empty-key");
        assertThat(testEmpty.idempotencyKey()).isEqualTo("test-empty-key");
        assertThat(testEmpty.text()).contains("Nothing to report this week");

        // Each individual non-empty section makes Digest.isEmpty() false
        DashboardStatsDto onlyInterview = quiet();
        onlyInterview.setUpcomingInterviews(List.of(DashboardStatsDto.UpcomingInterview.builder().title("Call").role("Dev")
            .clientName("   ").date(LocalDateTime.of(2026, 10, 29, 10, 0)).build()));
        assertThat(new WeeklyDigestComposer.Digest(7L, "Z", "z@e.com", DocumentLanguage.FR, "t", WEEK,
            WeeklyDigestComposer.Week.of(onlyInterview), List.of(), 0, List.of(), null).isEmpty()).isFalse();

        DashboardStatsDto onlyFollowUp = quiet();
        onlyFollowUp.setFollowUpsDue(List.of(DashboardStatsDto.FollowUpDue.builder().name("Ana").clientName("   ").daysWaiting(3).build()));
        assertThat(new WeeklyDigestComposer.Digest(7L, "Z", "z@e.com", DocumentLanguage.FR, "t", WEEK,
            WeeklyDigestComposer.Week.of(onlyFollowUp), List.of(), 0, List.of(), null).isEmpty()).isFalse();

        DashboardStatsDto onlyStale = quiet();
        onlyStale.setStaleOpportunities(List.of(DashboardStatsDto.StaleOpportunity.builder().role("Dev").daysSinceActivity(15).build()));
        assertThat(new WeeklyDigestComposer.Digest(7L, "Z", "z@e.com", DocumentLanguage.FR, "t", WEEK,
            WeeklyDigestComposer.Week.of(onlyStale), List.of(), 0, List.of(), null).isEmpty()).isFalse();

        DashboardStatsDto onlyEnding = quiet();
        onlyEnding.setMissionsEndingSoon(List.of(DashboardStatsDto.MissionEndingSoon.builder().role("Dev").endDate(WEEK.plusDays(10)).build()));
        assertThat(new WeeklyDigestComposer.Digest(7L, "Z", "z@e.com", DocumentLanguage.FR, "t", WEEK,
            WeeklyDigestComposer.Week.of(onlyEnding), List.of(), 0, List.of(), null).isEmpty()).isFalse();

        DashboardStatsDto onlyOverdue = quiet();
        onlyOverdue.setOverdueInvoices(List.of(DashboardStatsDto.OverdueInvoice.builder().number("F2026-99").clientName("Acme")
            .total(new BigDecimal("1000.00")).daysLate(5).remindedOn(null).build()));
        assertThat(new WeeklyDigestComposer.Digest(7L, "Z", "z@e.com", DocumentLanguage.FR, "t", WEEK,
            WeeklyDigestComposer.Week.of(onlyOverdue), List.of(), 0, List.of(), null).isEmpty()).isFalse();

        DashboardStatsDto onlyOpen = quiet();
        onlyOpen.setProjectsByStatus(Map.of("CONTACT", 1L));
        assertThat(new WeeklyDigestComposer.Digest(7L, "Z", "z@e.com", DocumentLanguage.FR, "t", WEEK,
            WeeklyDigestComposer.Week.of(onlyOpen), List.of(), 0, List.of(), null).isEmpty()).isFalse();

        // composeTest on non-empty digest + overdue invoice with null remindedOn + blank clientName + offer with facts
        // + singular follower (1) + plural viewers (4) + null handle
        OfferDto richOffer = mock(OfferDto.class);
        when(richOffer.id()).thenReturn(88L);
        when(richOffer.title()).thenReturn("Staff Engineer");
        when(richOffer.city()).thenReturn("Paris");
        NetworkDtos.NetworkWeek oneFollowerManyViewers = new NetworkDtos.NetworkWeek(null, List.of(), List.of(),
            1, List.of("Léa Durand"), 4);
        DashboardStatsDto combined = quiet();
        combined.setUpcomingInterviews(onlyInterview.getUpcomingInterviews());
        combined.setOverdueInvoices(onlyOverdue.getOverdueInvoices());
        WeeklyDigestComposer.Digest full = new WeeklyDigestComposer.Digest(7L, "Zaid", "z@example.com", DocumentLanguage.EN, "tok", WEEK,
            WeeklyDigestComposer.Week.of(combined), List.of(richOffer), 1,
            List.of(new NetworkDtos.DigestPost("java", "Léo", "Excerpt", 1)), oneFollowerManyViewers);
        Email testNonEmpty = composer.composeTest(full, "test-full-key");
        assertThat(testNonEmpty.text())
            .contains("F2026-99", "Staff Engineer", "Paris", "Léa Durand", "4")
            .doesNotContain("reminded on");
    }
}
