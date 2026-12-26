package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferVerdict;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.OfferVerdictRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.Transactions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An offer triaged against the member's profile: what the AI reads, the verdict kept within bounds, once even when raced. */
class OfferTriageAiServiceTest {

    private final AiService ai = mock(AiService.class);
    private final JobOfferRepository offers = mock(JobOfferRepository.class);
    private final OfferVerdictRepository verdicts = mock(OfferVerdictRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final OfferTriageAiService service = new OfferTriageAiService(ai, Transactions.inline(), offers, verdicts, users,
        Clock.fixed(Instant.parse("2026-11-30T23:30:00Z"), ZoneOffset.UTC));
    private final JobOffer offer = new JobOffer();

    @BeforeEach
    void setUp() {
        offer.setTitle("Lead Java");
        offer.setCompany("ESN Conseil");
        offer.setRateMin(600);
        offer.setRateMax(700);
        offer.setCity("Lyon");
        offer.setSkills(List.of("Java", "Kafka"));
        when(offers.findById(5L)).thenReturn(Optional.of(offer));
        User user = new User();
        user.setSkills(List.of("Java"));
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(verdicts.findByFreelanceIdAndOfferId(7L, 5L)).thenReturn(Optional.empty());
        when(verdicts.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private void answers(OfferTriageAiService.Triage triage) {
        when(ai.structured(anyLong(), eq(AiFeature.TRIAGE), any(), any(), eq(OfferTriageAiService.Triage.class), anyLong(), any()))
            .thenReturn(triage);
    }

    private String context() {
        ArgumentCaptor<String> context = ArgumentCaptor.forClass(String.class);
        verify(ai).structured(anyLong(), eq(AiFeature.TRIAGE), any(), context.capture(), eq(OfferTriageAiService.Triage.class), anyLong(),
            any());
        return context.getValue();
    }

    @Test
    void keepsTheVerdictWithinBounds() {
        answers(new OfferTriageAiService.Triage(true, "  " + "v".repeat(400) + "  ",
            List.of("Pas de télétravail\nexigé", " ", "b".repeat(250), "c", "d", "e", "f"), "  Une grande banque\nà Paris  "));

        OfferTriageAiService.Verdict verdict = service.triage(1L, 7L, 5L, DocumentLanguage.FR);

        assertThat(verdict.goodFit()).isTrue();
        assertThat(verdict.verdict()).hasSize(300);
        // Five at most, the blank one left out, each on one line and cut.
        assertThat(verdict.dealBreakers()).containsExactly("Pas de télétravail exigé", "b".repeat(200), "c", "d", "e");
        assertThat(verdict.likelyClient()).isEqualTo("Une grande banque à Paris");
        // Paris's day, though it is still the 30th in UTC.
        assertThat(context()).startsWith("Answer in French. Today is 2026-12-01.\n<offer>\nTitle: Lead Java\nCompany: ESN Conseil\n" +
            "Pricing: REGIE (daily rate)\nRate: 600-700 EUR\nPlace: Lyon \n").contains("Skills: Java, Kafka\n")
            .contains("<profile>\nSkills: Java\nTarget daily rate: not set\n");
    }

    @Test
    void keepsNoClientNorDealBreakerWhenNoneIsSaid() {
        answers(new OfferTriageAiService.Triage(false, null, null, "   "));

        OfferTriageAiService.Verdict verdict = service.triage(1L, 7L, 5L, DocumentLanguage.EN);

        assertThat(verdict.verdict()).isEmpty();
        assertThat(verdict.dealBreakers()).isEmpty();
        assertThat(verdict.likelyClient()).isNull();
        assertThat(context()).startsWith("Answer in English.");
    }

    @ParameterizedTest(name = "{0} to {1} reads [{2}]")
    @CsvSource(nullValues = "NULL", value = {"NULL, NULL, unknown", "600, NULL, 600 EUR", "NULL, 700, 700 EUR", "650, 650, 650 EUR"})
    void readsTheRateAsTheOfferStatesIt(Integer min, Integer max, String rate) {
        offer.setRateMin(min);
        offer.setRateMax(max);
        answers(new OfferTriageAiService.Triage(true, "ok", List.of(), null));

        service.triage(1L, 7L, 5L, DocumentLanguage.FR);

        assertThat(context()).contains("\nRate: " + rate + "\n");
    }

    @Test
    void keepsTheVerdictOnceWhenTriagedTwiceAtTheSameMomentWithoutAskingTheAiAgain() {
        answers(new OfferTriageAiService.Triage(true, "ok", List.of(), null));
        OfferVerdict kept = new OfferVerdict();
        kept.setOfferId(5L);
        when(verdicts.findByFreelanceIdAndOfferId(7L, 5L)).thenReturn(Optional.empty(), Optional.of(kept));
        when(verdicts.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("uk_offer_verdicts"))
            .thenAnswer(invocation -> invocation.getArgument(0));

        OfferTriageAiService.Verdict verdict = service.triage(1L, 7L, 5L, DocumentLanguage.FR);

        assertThat(verdict.verdict()).isEqualTo("ok");
        verify(verdicts, times(2)).saveAndFlush(any());
        verify(ai, times(1)).structured(anyLong(), any(), any(), any(), eq(OfferTriageAiService.Triage.class), anyLong(), any());
    }

    @Test
    void readsAKeptVerdictAndRefusesAnUnknownOffer() {
        OfferVerdict kept = new OfferVerdict();
        kept.setOfferId(5L);
        kept.setVerdict("ok");
        kept.setDealBreakers("Pas de télétravail\nLyon");
        when(verdicts.findByFreelanceIdAndOfferId(7L, 5L)).thenReturn(Optional.of(kept));
        assertThat(service.stored(7L, 5L)).get().satisfies(verdict ->
            assertThat(verdict.dealBreakers()).containsExactly("Pas de télétravail", "Lyon"));
        kept.setDealBreakers(" ");
        assertThat(service.stored(7L, 5L)).get().satisfies(verdict -> assertThat(verdict.dealBreakers()).isEmpty());

        when(offers.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.triage(1L, 7L, 9L, DocumentLanguage.FR)).isInstanceOf(ResourceNotFoundException.class);
        when(verdicts.deleteOrphans()).thenReturn(3);
        service.dropOrphans();
        verify(verdicts).deleteOrphans();
        when(verdicts.deleteOrphans()).thenReturn(0);
        service.dropOrphans();
    }

    @Test
    void coversForfaitPricingCopyGroupLookupStalenessDetectionAndMissingUser() {
        offer.setId(5L);
        offer.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        offer.setBudgetMin(25000);
        offer.setBudgetMax(35000);
        offer.setRemoteDaysPerWeek(3);
        offer.setDurationMonths(12);
        User user = new User();
        user.setSkills(List.of("Java"));
        user.setTargetDailyRate(700);
        when(users.findById(1L)).thenReturn(Optional.of(user));
        answers(new OfferTriageAiService.Triage(true, "Fits", List.of(), "c".repeat(150)));

        OfferTriageAiService.Verdict v = service.triage(1L, 7L, 5L, DocumentLanguage.FR);
        assertThat(v.likelyClient()).hasSize(120);
        assertThat(context()).contains("Pricing: FORFAIT", "25000-35000 EUR", "3 remote days a week", "12 months", "700 EUR");

        when(users.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.triage(99L, 7L, 5L, DocumentLanguage.FR)).isInstanceOf(ResourceNotFoundException.class);

        // Copy group + staleness detection via OfferChangeRepository
        JobOffer sibling = new JobOffer();
        sibling.setId(6L);
        when(offers.findCopyGroupOf(offer)).thenReturn(List.of(offer, sibling));
        OfferVerdict vOlder = new OfferVerdict();
        vOlder.setOfferId(6L);
        vOlder.setVerdict("older");
        vOlder.setCreatedAt(java.time.LocalDateTime.of(2026, 11, 1, 10, 0));
        OfferVerdict vNewer = new OfferVerdict();
        vNewer.setOfferId(5L);
        vNewer.setVerdict("newer");
        vNewer.setUpdatedAt(java.time.LocalDateTime.of(2026, 11, 10, 10, 0));
        when(verdicts.findByFreelanceIdAndOfferIdIn(7L, List.of(5L, 6L))).thenReturn(List.of(vOlder, vNewer));

        dev.swirlit.indezy.repository.OfferChangeRepository changeRepo = mock(dev.swirlit.indezy.repository.OfferChangeRepository.class);
        service.setOfferChanges(changeRepo);
        dev.swirlit.indezy.model.OfferChange later = new dev.swirlit.indezy.model.OfferChange();
        later.setChangedAt(Instant.parse("2026-11-20T10:00:00Z"));
        when(changeRepo.findByOfferIds(List.of(5L, 6L))).thenReturn(List.of(later));
        assertThat(service.stored(7L, 5L)).get().satisfies(found -> {
            assertThat(found.verdict()).isEqualTo("newer");
            assertThat(found.stale()).isTrue();
        });

        // Empty changes -> not stale; null changedAt -> not stale; earlier changedAt -> not stale; null timestamp -> not stale
        dev.swirlit.indezy.model.OfferChange nullAt = new dev.swirlit.indezy.model.OfferChange();
        nullAt.setChangedAt(null);
        when(changeRepo.findByOfferIds(List.of(5L, 6L))).thenReturn(List.of(nullAt));
        assertThat(service.stored(7L, 5L)).get().satisfies(found -> assertThat(found.stale()).isFalse());

        dev.swirlit.indezy.model.OfferChange earlier = new dev.swirlit.indezy.model.OfferChange();
        earlier.setChangedAt(Instant.parse("2026-11-05T10:00:00Z"));
        when(changeRepo.findByOfferIds(List.of(5L, 6L))).thenReturn(List.of(earlier));
        assertThat(service.stored(7L, 5L)).get().satisfies(found -> assertThat(found.stale()).isFalse());

        when(changeRepo.findByOfferIds(List.of(5L, 6L))).thenReturn(List.of());
        assertThat(service.stored(7L, 5L)).get().satisfies(found -> assertThat(found.stale()).isFalse());
        vNewer.setUpdatedAt(null);
        vNewer.setCreatedAt(null);
        when(verdicts.findByFreelanceIdAndOfferIdIn(7L, List.of(5L, 6L))).thenReturn(List.of(vNewer));
        assertThat(service.stored(7L, 5L)).get().satisfies(found -> assertThat(found.stale()).isFalse());
        when(verdicts.findByFreelanceIdAndOfferIdIn(7L, List.of(5L, 6L))).thenReturn(List.of());
        assertThat(service.stored(7L, 5L)).isEmpty();

        // Deal-breakers containing blank items are filtered cleanly
        answers(new OfferTriageAiService.Triage(false, "Mixed", List.of("   ", "On-site only"), null));
        assertThat(service.triage(1L, 7L, 5L, DocumentLanguage.FR).dealBreakers()).containsExactly("On-site only");
    }
}
