package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.AiDtos;
import dev.swirlit.indezy.ai.AiFeature;
import dev.swirlit.indezy.ai.AiService;
import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ExternalCompanySnapshot;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ExternalCompanySnapshotRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReputationAiServiceTest {

    @Mock
    private NetworkService network;
    @Mock
    private CompanyReputationService reputation;
    @Mock
    private ClientRepository clients;
    @Mock
    private ContactRepository contacts;
    @Mock
    private ExternalCompanySnapshotRepository snapshots;
    @Mock
    private AiService ai;

    @Test
    void returnsNotEligibleUnderThreeReviewsAndDeterministicBriefOtherwise() {
        ReputationAiService service = new ReputationAiService(network, reputation, clients, contacts);
        service.setSnapshots(snapshots);

        CompanyReputationDtos.CompanySummary smallSummary = new CompanyReputationDtos.CompanySummary(
            "siren:552100554", "Acme", "552100554", NetworkReviewKind.CLIENT,
            2, 2, 0, 4.4, 4.5, 4.3, null, 85.0, 2, 32, null, null, null, 0, List.of(), true, 10L);
        when(reputation.profile(1L, 10L, "siren:552100554"))
            .thenReturn(new CompanyReputationDtos.CompanyProfile(smallSummary, null, null, null, List.of(), List.of(), null, null, List.of()));

        CompanyReputationDtos.ReputationBrief ineligible = service.summarize(1L, 10L, "siren:552100554");
        assertThat(ineligible.eligible()).isFalse();
        assertThat(ineligible.reviewCount()).isEqualTo(2);

        CompanyReputationDtos.CompanySummary bigSummary = new CompanyReputationDtos.CompanySummary(
            "siren:552100554", "Acme", "552100554", NetworkReviewKind.ESN,
            4, 3, 1, 4.5, 4.6, 4.2, 3.8, 80.0, 3, 30, 15, 20, 40, 1, List.of(ReviewProcessTag.GHOSTING), true, 10L);
        NetworkReviewDtos.Review r1 = new NetworkReviewDtos.Review(
            1L, NetworkReviewKind.ESN, NetworkReviewTrack.MISSION, 5, 4, 4, true,
            null, null, null, null, null, null, null, null, null, null,
            List.of(), "Super mission fluide et équipe technique très solide.", "Paiement rapide à 30j", "Process parfois long", "Bien cadrer le périmètre",
            2026, 2, null, null, true, true, 2L, false, LocalDateTime.now(), false);
        when(reputation.profile(1L, 10L, "siren:552100554"))
            .thenReturn(new CompanyReputationDtos.CompanyProfile(bigSummary, null, null, null, List.of(), List.of(r1), null, null, List.of()));

        ExternalCompanySnapshot snap = new ExternalCompanySnapshot();
        snap.setOverallRating(BigDecimal.valueOf(3.1));
        when(snapshots.findByFreelanceIdAndClientIdAndSource(10L, 10L, "GLASSDOOR"))
            .thenReturn(Optional.of(snap));

        CompanyReputationDtos.ReputationBrief brief = service.summarize(1L, 10L, "siren:552100554");
        assertThat(brief.eligible()).isTrue();
        assertThat(brief.aiGenerated()).isFalse();
        assertThat(brief.strengths()).isNotEmpty();
        assertThat(brief.watchOuts()).isNotEmpty();
        assertThat(brief.cdiVsFreelanceTakeaway()).contains("Glassdoor").contains("Indezy");
        assertThat(brief.interviewQuestions()).hasSize(3);

        // Cached on second call
        CompanyReputationDtos.ReputationBrief cached = service.summarize(1L, 10L, "siren:552100554");
        assertThat(cached).isEqualTo(brief);
    }

    @Test
    void usesAiWhenAvailableAndPolishesDefamationAndPiiDeterministically() {
        ReputationAiService service = new ReputationAiService(network, reputation, clients, contacts);
        service.setAi(ai);

        Freelance freelance = new Freelance();
        freelance.setId(10L);
        Client client = new Client();
        client.setId(5L);
        client.setFreelance(freelance);
        client.setCompanyName("Acme ESN");
        when(clients.findById(5L)).thenReturn(Optional.of(client));

        Contact contact = new Contact();
        contact.setFirstName("Jean");
        contact.setLastName("Dupont");
        when(contacts.findByClientId(5L)).thenReturn(List.of(contact));

        when(ai.status(1L)).thenReturn(new AiDtos.Status(false, null, false, null, Map.of(), 0.0, 10.0, Map.of()));

        NetworkReviewDtos.PolishResponse polished = service.polish(1L, 10L, 5L, new NetworkReviewDtos.PolishRequest(
            "Jean Dupont est un escroc, appelez le 06 12 34 56 78 ou test@acme.fr sur https://acme.fr",
            "Bonne équipe",
            "ARNAQUE SUR LE TJM ET PAIEMENTS TARDIFS TOUS LES MOIS SANS REPONSE",
            null));

        assertThat(polished.aiGenerated()).isFalse();
        assertThat(polished.detectedReasons()).contains("EMAIL", "PHONE", "LINKS", "CONTACT_NAME", "ACCUSATION");
        assertThat(polished.text()).doesNotContain("Jean").doesNotContain("Dupont").doesNotContain("escroc")
            .doesNotContain("test@acme.fr").doesNotContain("06 12 34 56 78");
        assertThat(polished.cons()).doesNotContain("ARNAQUE");

        // AI path
        when(ai.status(1L)).thenReturn(new AiDtos.Status(true, "claude", false, null, Map.of(), 0.0, 10.0, Map.of()));
        when(ai.structured(eq(1L), eq(AiFeature.REVIEW_POLISH), any(), any(), eq(ReputationAiService.AiPolished.class), anyLong(), any()))
            .thenReturn(new ReputationAiService.AiPolished("Paiements constatés à 65 jours avec manque de visibilité.", "Équipe agréable", "Retards de règlement", "Formaliser les délais"));
        NetworkReviewDtos.PolishResponse aiPolished = service.polish(1L, 10L, 5L, new NetworkReviewDtos.PolishRequest(
            "Jean Dupont est un escroc sur le paiement.", "Équipe agréable", "Arnaque", null));
        assertThat(aiPolished.aiGenerated()).isTrue();
        assertThat(aiPolished.text()).contains("65 jours");
    }

    @Test
    void coversAiBriefFallbackErrorsNegativeThresholdsAllTagsAndClientQuestions() {
        ReputationAiService service = new ReputationAiService(network, reputation, clients, contacts);
        service.setAi(ai);
        service.setSnapshots(snapshots);

        // Client with low ratings, slow payments, low recommend %, all process tags, long pros/cons, and higher Glassdoor
        CompanyReputationDtos.CompanySummary lowClient = new CompanyReputationDtos.CompanySummary(
            "name:slowco", "SlowCo", null, NetworkReviewKind.CLIENT,
            4, 3, 1, 2.6, 2.8, 2.9, 2.5, 30.0, 1, 65, null, null, null, 4,
            List.of(ReviewProcessTag.GHOSTING, ReviewProcessTag.RATE_BAIT_AND_SWITCH,
                ReviewProcessTag.PHANTOM_MISSION, ReviewProcessTag.EXCESSIVE_STEPS,
                ReviewProcessTag.FAST_AND_RESPECTFUL, ReviewProcessTag.CLEAR_TECHNICAL_FIT),
            true, 20L);
        String longNote = "A".repeat(140);
        NetworkReviewDtos.Review r1 = new NetworkReviewDtos.Review(
            1L, NetworkReviewKind.CLIENT, NetworkReviewTrack.MISSION, 2, 2, 2, false,
            null, null, null, null, null, null, null, null, null, null,
            List.of(), "Retards récurrents sur facturation.", longNote, longNote, "Demander un acompte",
            2026, 1, null, null, false, false, 0L, false, LocalDateTime.now(), false);
        var profile = new CompanyReputationDtos.CompanyProfile(lowClient, null, null, null, List.of(), List.of(r1), null, null, List.of());
        when(reputation.profile(1L, 10L, "name:slowco")).thenReturn(profile);

        ExternalCompanySnapshot highGd = new ExternalCompanySnapshot();
        highGd.setOverallRating(BigDecimal.valueOf(4.2));
        when(snapshots.findByFreelanceIdAndClientIdAndSource(10L, 20L, "GLASSDOOR")).thenReturn(Optional.of(highGd));

        // AI throws -> falls back deterministically
        when(ai.status(1L)).thenReturn(new AiDtos.Status(true, "claude", false, null, Map.of(), 0.0, 10.0, Map.of()));
        when(ai.structured(eq(1L), eq(AiFeature.COMPANY_REPUTATION_SUMMARY), any(), any(), eq(ReputationAiService.AiBrief.class), anyLong(), any()))
            .thenThrow(new RuntimeException("rate limited"));

        CompanyReputationDtos.ReputationBrief fallback = service.summarize(1L, 10L, "name:slowco");
        assertThat(fallback.eligible()).isTrue();
        assertThat(fallback.aiGenerated()).isFalse();
        assertThat(fallback.cdiVsFreelanceTakeaway()).contains("4.2");
        assertThat(fallback.watchOuts()).isNotEmpty();
        assertThat(fallback.interviewQuestions()).hasSize(3);

        // AI success path on another company key
        CompanyReputationDtos.CompanySummary okClient = new CompanyReputationDtos.CompanySummary(
            "name:goodco", "GoodCo", null, NetworkReviewKind.CLIENT,
            3, 0, 3, null, null, null, 3.9, null, 0, null, null, null, null, 0, List.of(), false, null);
        when(reputation.profile(1L, 10L, "name:goodco"))
            .thenReturn(new CompanyReputationDtos.CompanyProfile(okClient, null, null, null, List.of(), List.of(r1), null, null, List.of()));
        when(ai.structured(eq(1L), eq(AiFeature.COMPANY_REPUTATION_SUMMARY), any(), any(), eq(ReputationAiService.AiBrief.class), anyLong(), any()))
            .thenReturn(new ReputationAiService.AiBrief(List.of("Bonne ambiance", " "), List.of("Process lent"), "Consensus positif.", List.of("Q1", "Q2", "Q3")));

        CompanyReputationDtos.ReputationBrief aiBrief = service.summarize(1L, 10L, "name:goodco");
        assertThat(aiBrief.aiGenerated()).isTrue();
        assertThat(aiBrief.strengths()).containsExactly("Bonne ambiance");
    }

    @Test
    void coversDeterministicEdgeCasesAndPolishFallbacks() {
        // Aligned Glassdoor takeaway + null ratings fallback + null sanitize
        CompanyReputationDtos.CompanySummary minimal = new CompanyReputationDtos.CompanySummary(
            "name:min", "MinCo", null, NetworkReviewKind.CLIENT,
            3, 0, 0, null, null, null, null, null, 0, null, null, null, null, 0, List.of(), false, null);
        var minProfile = new CompanyReputationDtos.CompanyProfile(minimal, null, null, null, List.of(), List.of(), null, null, List.of());
        CompanyReputationDtos.ReputationBrief minBrief = ReputationAiService.deterministicBrief(minProfile, null);
        assertThat(minBrief.strengths()).hasSize(1);
        assertThat(minBrief.cdiVsFreelanceTakeaway()).contains("MinCo");

        CompanyReputationDtos.CompanySummary aligned = new CompanyReputationDtos.CompanySummary(
            "name:al", "AlignedCo", null, NetworkReviewKind.CLIENT,
            3, 3, 0, 3.8, 3.7, 3.8, null, 60.0, 0, 45, null, null, null, 0, List.of(), false, null);
        ExternalCompanySnapshot alignedGd = new ExternalCompanySnapshot();
        alignedGd.setOverallRating(BigDecimal.valueOf(3.7));
        CompanyReputationDtos.ReputationBrief alignedBrief = ReputationAiService.deterministicBrief(
            new CompanyReputationDtos.CompanyProfile(aligned, null, null, null, List.of(), List.of(), null, null, List.of()), alignedGd);
        assertThat(alignedBrief.cdiVsFreelanceTakeaway()).contains("cohérent");

        assertThat(ReputationAiService.sanitizeDeterministic(null, List.of())).isEmpty();
        assertThat(ReputationAiService.sanitizeDeterministic("Normal text", List.of("ab", "   "))).isEqualTo("Normal text");

        // AI polish throwing exception falls back deterministically
        ReputationAiService service = new ReputationAiService(network, reputation, clients, contacts);
        service.setAi(ai);
        Freelance fl = new Freelance();
        fl.setId(10L);
        Client client = new Client();
        client.setId(7L);
        client.setFreelance(fl);
        client.setCompanyName("FallCo");
        when(clients.findById(7L)).thenReturn(Optional.of(client));
        when(contacts.findByClientId(7L)).thenReturn(List.of());
        when(ai.status(1L)).thenReturn(new AiDtos.Status(true, "claude", false, null, Map.of(), 0.0, 10.0, Map.of()));
        when(ai.structured(eq(1L), eq(AiFeature.REVIEW_POLISH), any(), any(), eq(ReputationAiService.AiPolished.class), anyLong(), any()))
            .thenThrow(new RuntimeException("timeout"));

        NetworkReviewDtos.PolishResponse res = service.polish(1L, 10L, 7L,
            new NetworkReviewDtos.PolishRequest("Voleur sur https://evil.fr", " ", "Arnaque", "Bon conseil"));
        assertThat(res.aiGenerated()).isFalse();
        assertThat(res.pros()).isNull();
        assertThat(res.advice()).isEqualTo("Bon conseil");
    }

    @Test
    void coversNullAiResponsesNullFieldsAndClientOwnershipGuards() {
        ReputationAiService service = new ReputationAiService(network, reputation, clients, contacts);
        service.setAi(ai);
        service.setSnapshots(snapshots);

        // AI brief returning null, empty strengths, null lists, blank takeaway, null glassdoor rating, null review fields
        CompanyReputationDtos.CompanySummary s = new CompanyReputationDtos.CompanySummary(
            "name:edge", "EdgeCo", null, NetworkReviewKind.CLIENT,
            3, 3, 0, 4.1, 4.0, 4.0, null, 75.0, 0, 35, null, null, null, 0, List.of(), true, 30L);
        NetworkReviewDtos.Review bareRev = new NetworkReviewDtos.Review(
            1L, NetworkReviewKind.CLIENT, NetworkReviewTrack.MISSION, 4, 4, 4, true,
            null, null, null, null, null, null, null, null, null, null,
            List.of(), "Avis neutre et factuel.", null, null, null,
            null, null, null, null, false, false, 0L, false, null, false);
        var prof = new CompanyReputationDtos.CompanyProfile(s, null, null, null, List.of(), List.of(bareRev), null, null, List.of());
        when(reputation.profile(1L, 10L, "name:edge")).thenReturn(prof);
        ExternalCompanySnapshot nullRatingSnap = new ExternalCompanySnapshot();
        nullRatingSnap.setOverallRating(null);
        when(snapshots.findByFreelanceIdAndClientIdAndSource(10L, 30L, "GLASSDOOR")).thenReturn(Optional.of(nullRatingSnap));
        when(ai.status(1L)).thenReturn(new AiDtos.Status(true, "claude", false, null, Map.of(), 0.0, 10.0, Map.of()));
        when(ai.structured(eq(1L), eq(AiFeature.COMPANY_REPUTATION_SUMMARY), any(), any(), eq(ReputationAiService.AiBrief.class), anyLong(), any()))
            .thenReturn(new ReputationAiService.AiBrief(List.of(), null, "  ", null));

        CompanyReputationDtos.ReputationBrief fellBack = service.summarize(1L, 10L, "name:edge");
        assertThat(fellBack.aiGenerated()).isFalse();

        // AI returning valid strengths with null watchOuts/questions/blank takeaway -> cleanList/cleanText null branches
        CompanyReputationDtos.CompanySummary s2 = new CompanyReputationDtos.CompanySummary(
            "name:edge2", "EdgeCo2", null, NetworkReviewKind.CLIENT,
            3, 3, 0, 4.1, 4.0, 4.0, null, 75.0, 0, 35, null, null, null, 0, List.of(), false, null);
        when(reputation.profile(1L, 10L, "name:edge2"))
            .thenReturn(new CompanyReputationDtos.CompanyProfile(s2, null, null, null, List.of(), List.of(bareRev), null, null, List.of()));
        when(ai.structured(eq(1L), eq(AiFeature.COMPANY_REPUTATION_SUMMARY), any(), any(), eq(ReputationAiService.AiBrief.class), anyLong(), any()))
            .thenReturn(new ReputationAiService.AiBrief(List.of("Point fort"), null, "   ", null));
        CompanyReputationDtos.ReputationBrief partialAi = service.summarize(1L, 10L, "name:edge2");
        assertThat(partialAi.aiGenerated()).isTrue();
        assertThat(partialAi.cdiVsFreelanceTakeaway()).isNull();
        assertThat(partialAi.watchOuts()).isEmpty();

        // Polish: AI returns blank text -> falls back; contact with partial names; missing/wrong client -> 404
        Freelance fl = new Freelance();
        fl.setId(10L);
        Client c = new Client();
        c.setId(8L);
        c.setFreelance(fl);
        c.setCompanyName("EdgeCo");
        Contact onlyFirst = new Contact();
        onlyFirst.setFirstName("Claire");
        Contact onlyLast = new Contact();
        onlyLast.setLastName("Moreau");
        Contact blankContact = new Contact();
        blankContact.setFirstName(" ");
        blankContact.setLastName(" ");
        when(clients.findById(8L)).thenReturn(Optional.of(c));
        when(contacts.findByClientId(8L)).thenReturn(List.of(onlyFirst, onlyLast, blankContact));
        when(ai.structured(eq(1L), eq(AiFeature.REVIEW_POLISH), any(), any(), eq(ReputationAiService.AiPolished.class), anyLong(), any()))
            .thenReturn(new ReputationAiService.AiPolished("  ", null, null, null));

        NetworkReviewDtos.PolishResponse blankAiFallback = service.polish(1L, 10L, 8L,
            new NetworkReviewDtos.PolishRequest("Claire Moreau ne répond jamais.", null, null, null));
        assertThat(blankAiFallback.aiGenerated()).isFalse();
        assertThat(blankAiFallback.text()).doesNotContain("Claire").doesNotContain("Moreau");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.polish(1L, 999L, 8L,
            new NetworkReviewDtos.PolishRequest("Text", null, null, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        c.setFreelance(null);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.polish(1L, 10L, 8L,
            new NetworkReviewDtos.PolishRequest("Text", null, null, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
    }

    @Test
    void coversAllProcessTagLabelsCacheEvictionNullAiAndSanitizeEdgeCases() {
        ReputationAiService service = new ReputationAiService(network, reputation, clients, contacts);
        service.setAi(ai);
        service.setSnapshots(snapshots);

        // Cover all 6 ReviewProcessTag switch arms in tagLabel() using null averages so watchOuts starts empty
        CompanyReputationDtos.CompanySummary tags1 = new CompanyReputationDtos.CompanySummary(
            "name:t1", "TagCo1", null, NetworkReviewKind.CLIENT,
            3, 0, 3, null, null, null, null, null, 0, null, null, null, null, 4,
            List.of(ReviewProcessTag.GHOSTING, ReviewProcessTag.RATE_BAIT_AND_SWITCH,
                ReviewProcessTag.PHANTOM_MISSION, ReviewProcessTag.EXCESSIVE_STEPS),
            false, null);
        CompanyReputationDtos.CompanySummary tags2 = new CompanyReputationDtos.CompanySummary(
            "name:t2", "TagCo2", null, NetworkReviewKind.CLIENT,
            3, 0, 3, null, null, null, null, null, 0, null, null, null, null, 2,
            List.of(ReviewProcessTag.FAST_AND_RESPECTFUL, ReviewProcessTag.CLEAR_TECHNICAL_FIT),
            false, null);
        ExternalCompanySnapshot gdOnly = new ExternalCompanySnapshot();
        gdOnly.setOverallRating(BigDecimal.valueOf(3.5));
        NetworkReviewDtos.Review blankProsCons = new NetworkReviewDtos.Review(
            1L, NetworkReviewKind.CLIENT, NetworkReviewTrack.INTERVIEW, null, 4, 4, null,
            null, null, null, null, null, null, null, null, 4, 4,
            List.of(), "Avis court.", "   ", "   ", "   ",
            null, null, null, null, false, false, 0L, false, null, false);
        assertThat(ReputationAiService.deterministicBrief(
            new CompanyReputationDtos.CompanyProfile(tags1, null, null, null, List.of(), List.of(blankProsCons), null, null, List.of()), gdOnly)
            .watchOuts()).hasSize(4);
        assertThat(ReputationAiService.deterministicBrief(
            new CompanyReputationDtos.CompanyProfile(tags2, null, null, null, List.of(), List.of(), null, null, List.of()), null)
            .watchOuts()).hasSize(2);

        // Prefill briefCache to MAX_CACHE_ENTRIES to trigger clear; userId == null; ai returning null / null strengths
        @SuppressWarnings("unchecked")
        Map<String, CompanyReputationDtos.ReputationBrief> cache =
            (Map<String, CompanyReputationDtos.ReputationBrief>) org.springframework.test.util.ReflectionTestUtils.getField(service, "briefCache");
        for (int i = 0; i < 200; i++) {
            cache.put("k-" + i, new CompanyReputationDtos.ReputationBrief(true, false, 3, List.of("x"), List.of(), null, List.of()));
        }
        var p1 = new CompanyReputationDtos.CompanyProfile(tags1, null, null, null, List.of(), List.of(), null, null, List.of());
        when(reputation.profile(null, null, "name:t1")).thenReturn(p1);
        assertThat(service.summarize(null, null, "name:t1").aiGenerated()).isFalse();
        assertThat(cache).hasSize(1);

        when(reputation.profile(1L, 10L, "name:t2"))
            .thenReturn(new CompanyReputationDtos.CompanyProfile(tags2, null, null, null, List.of(), List.of(), null, null, List.of()));
        when(ai.status(1L)).thenReturn(new AiDtos.Status(true, "claude", false, null, Map.of(), 0.0, 10.0, Map.of()));
        when(ai.structured(eq(1L), eq(AiFeature.COMPANY_REPUTATION_SUMMARY), any(), any(), eq(ReputationAiService.AiBrief.class), anyLong(), any()))
            .thenReturn(null, new ReputationAiService.AiBrief(null, null, null, null),
                new ReputationAiService.AiBrief(java.util.Arrays.asList(null, "Ok"), null, null, null));
        assertThat(service.summarize(1L, 10L, "name:t2").aiGenerated()).isFalse();
        cache.clear();
        assertThat(service.summarize(1L, 10L, "name:t2").aiGenerated()).isFalse();
        cache.clear();
        assertThat(service.summarize(1L, 10L, "name:t2").strengths()).containsExactly("Ok");

        // polish with null userId, null AI response, null text in AI response, null contact name, and email-only optional field becoming blank
        Freelance fl = new Freelance();
        fl.setId(10L);
        Client c = new Client();
        c.setId(9L);
        c.setFreelance(fl);
        c.setCompanyName("TagCo");
        when(clients.findById(9L)).thenReturn(Optional.of(c));
        when(contacts.findByClientId(9L)).thenReturn(List.of());
        assertThat(service.polish(null, 10L, 9L, new NetworkReviewDtos.PolishRequest("OK", "only@email.fr", null, null)).pros()).isNull();
        when(ai.structured(eq(1L), eq(AiFeature.REVIEW_POLISH), any(), any(), eq(ReputationAiService.AiPolished.class), anyLong(), any()))
            .thenReturn(null, new ReputationAiService.AiPolished(null, null, null, null));
        assertThat(service.polish(1L, 10L, 9L, new NetworkReviewDtos.PolishRequest("Avis factuel et long en minuscules.", null, null, null)).aiGenerated())
            .isFalse();
        assertThat(service.polish(1L, 10L, 9L, new NetworkReviewDtos.PolishRequest("Avis factuel.", null, null, null)).aiGenerated())
            .isFalse();
        assertThat(ReputationAiService.sanitizeDeterministic("Normal long lowercase review text here.", java.util.Arrays.asList(null, "ab")))
            .isEqualTo("Normal long lowercase review text here.");
    }

    @Test
    void coversAiUnavailableNullAiNullSnapshotsFourStrengthCapAndShortUppercaseSanitize() {
        // 1. summarize() with ai wired but unavailable -> deterministic; snapshots == null -> loadPrivateSnapshot empty
        ReputationAiService noSnapService = new ReputationAiService(network, reputation, clients, contacts);
        noSnapService.setAi(ai);
        when(ai.status(1L)).thenReturn(new AiDtos.Status(false, null, false, null, Map.of(), 0.0, 10.0, Map.of()));
        CompanyReputationDtos.CompanySummary fullGood = new CompanyReputationDtos.CompanySummary(
            "name:cap4", "Cap4Co", null, NetworkReviewKind.CLIENT,
            5, 5, 0, 4.6, 4.5, 4.4, null, 90.0, 5, 25, null, null, null, 0, List.of(), true, 40L);
        NetworkReviewDtos.Review revWithPros = new NetworkReviewDtos.Review(
            1L, NetworkReviewKind.CLIENT, NetworkReviewTrack.MISSION, 5, 5, 5, true,
            null, null, null, null, null, null, null, null, null, null,
            List.of(), "Super mission.", "Pro 1", "Con 1", null, 2026, 1, null, null, true, true, 0L, false, null, false);
        when(reputation.profile(1L, 10L, "name:cap4")).thenReturn(new CompanyReputationDtos.CompanyProfile(
            fullGood, null, null, null, List.of(), List.of(revWithPros, revWithPros), null, null, List.of()));
        // 4 metric strengths already added -> review pros hits strengths.size() < 4 == false
        CompanyReputationDtos.ReputationBrief capped = noSnapService.summarize(1L, 10L, "name:cap4");
        assertThat(capped.aiGenerated()).isFalse();
        assertThat(capped.strengths()).hasSize(4);

        // 2. polish() with ai == null
        ReputationAiService noAiService = new ReputationAiService(network, reputation, clients, contacts);
        Freelance fl = new Freelance();
        fl.setId(10L);
        Client c = new Client();
        c.setId(12L);
        c.setFreelance(fl);
        c.setCompanyName("NoAiCo");
        when(clients.findById(12L)).thenReturn(Optional.of(c));
        when(contacts.findByClientId(12L)).thenReturn(List.of());
        NetworkReviewDtos.PolishResponse detOnly = noAiService.polish(1L, 10L, 12L,
            new NetworkReviewDtos.PolishRequest("OK", null, null, null));
        assertThat(detOnly.aiGenerated()).isFalse();
        assertThat(detOnly.text()).isEqualTo("OK");

        // 3. sanitizeDeterministic: short uppercase (< SHOUTING_LETTERS) kept as-is
        assertThat(ReputationAiService.sanitizeDeterministic("OK MISSION", List.of())).isEqualTo("OK MISSION");
    }
}
