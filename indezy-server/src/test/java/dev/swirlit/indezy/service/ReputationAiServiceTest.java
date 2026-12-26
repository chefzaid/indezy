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
}
