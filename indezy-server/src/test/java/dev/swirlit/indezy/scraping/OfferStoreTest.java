package dev.swirlit.indezy.scraping;

import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferAppearance;
import dev.swirlit.indezy.model.OfferChange;
import dev.swirlit.indezy.model.enums.OfferChangeField;
import dev.swirlit.indezy.model.enums.OfferDatePrecision;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.model.OfferSkip;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.OfferAppearanceRepository;
import dev.swirlit.indezy.repository.OfferChangeRepository;
import dev.swirlit.indezy.repository.OfferSkipRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OfferStoreTest {

    private final JobOfferRepository offers = mock(JobOfferRepository.class);
    private final OfferSkipRepository skips = mock(OfferSkipRepository.class);
    private final OfferChangeRepository changes = mock(OfferChangeRepository.class);
    private final OfferAppearanceRepository appearances = mock(OfferAppearanceRepository.class);
    private final OfferStore store = new OfferStore(offers, skips, changes, appearances);

    @Test
    @SuppressWarnings("unchecked")
    void addsNewOffersAndRefreshesKnownOnes() {
        JobOffer known = offer("1", "Ancien titre", OfferDatePrecision.FIRST_SEEN, Instant.parse("2026-10-01T00:00:00Z"));
        known.setSkills(List.of("Java"));
        when(offers.findBySiteAndExternalIdIn(eq(OfferSite.FREE_WORK), any())).thenReturn(List.of(known));
        JobOffer refreshed = offer("1", "Nouveau titre", OfferDatePrecision.FIRST_SEEN, Instant.parse("2026-10-19T00:00:00Z"));
        refreshed.setSkills(List.of("Java", "Kafka"));
        JobOffer created = offer("2", "Data engineer", OfferDatePrecision.EXACT, Instant.parse("2026-10-19T08:00:00Z"));

        int added = store.save(OfferSite.FREE_WORK, List.of(refreshed, created, offer("2", "Doublon", OfferDatePrecision.EXACT, null)));

        assertThat(added).isEqualTo(1);
        assertThat(known.getTitle()).isEqualTo("Nouveau titre");
        assertThat(known.getSkills()).containsExactly("Java", "Kafka");
        assertThat(known.getPublishedAt()).isEqualTo(Instant.parse("2026-10-01T00:00:00Z"));
        ArgumentCaptor<List<JobOffer>> saved = ArgumentCaptor.forClass(List.class);
        verify(offers).saveAll(saved.capture());
        assertThat(saved.getValue()).extracting(JobOffer::getTitle).containsExactly("Data engineer");
    }

    @Test
    @SuppressWarnings("unchecked")
    void recordsWhatItsSiteChangedAndTheReferencesNewOffersCameUnder() {
        JobOffer known = offer("1", "Titre", OfferDatePrecision.EXACT, Instant.parse("2026-10-01T00:00:00Z"));
        known.setRateMax(500);
        known.setDescription("Ancienne description");
        when(offers.findBySiteAndExternalIdIn(eq(OfferSite.FREE_WORK), any())).thenReturn(List.of(known));
        JobOffer read = offer("1", "Titre", OfferDatePrecision.EXACT, Instant.parse("2026-10-19T00:00:00Z"));
        read.setRateMin(500);
        read.setRateMax(550);
        read.setStartAsap(true);
        read.setDescription("Nouvelle description");
        JobOffer fresh = offer("2", "Data engineer", OfferDatePrecision.EXACT, Instant.parse("2026-10-19T08:00:00Z"));
        fresh.setPublisherKey("data-engineer");
        JobOffer backAgain = offer("3", "Data engineer", OfferDatePrecision.EXACT, Instant.parse("2026-10-19T08:00:00Z"));
        backAgain.setPublisherKey("data-engineer");
        when(appearances.findKnownIds(OfferSite.FREE_WORK, List.of("2", "3"))).thenReturn(List.of("3"));

        store.save(OfferSite.FREE_WORK, List.of(read, fresh, backAgain, offer("4", "Sans clé", OfferDatePrecision.EXACT, null)));

        ArgumentCaptor<List<OfferChange>> changed = ArgumentCaptor.forClass(List.class);
        verify(changes).saveAll(changed.capture());
        assertThat(changed.getValue()).extracting(OfferChange::getField, OfferChange::getBefore, OfferChange::getAfter)
            .containsExactly(tuple(OfferChangeField.RATE, "|500", "500|550"), tuple(OfferChangeField.START, null, "ASAP"),
                tuple(OfferChangeField.DESCRIPTION, null, null));
        assertThat(changed.getValue()).extracting(OfferChange::getOffer).containsOnly(known);
        assertThat(changed.getValue()).extracting(OfferChange::getChangedAt).containsOnly(Instant.parse("2026-10-19T00:00:00Z"));
        // The third one was read before, under the same reference: its first appearance is kept.
        ArgumentCaptor<List<OfferAppearance>> remembered = ArgumentCaptor.forClass(List.class);
        verify(appearances).saveAll(remembered.capture());
        assertThat(remembered.getValue()).extracting(OfferAppearance::getExternalId, OfferAppearance::getPublisherKey)
            .containsExactly(tuple("2", "data-engineer"));
    }

    @Test
    void leavesOutWhatASiteStopsStating() {
        JobOffer known = offer("1", "Titre", OfferDatePrecision.EXACT, Instant.parse("2026-10-01T00:00:00Z"));
        known.setRateMax(500);
        known.setStartDate(LocalDate.of(2026, 11, 2));
        when(offers.findBySiteAndExternalIdIn(eq(OfferSite.FREE_WORK), any())).thenReturn(List.of(known));
        JobOffer read = offer("1", "Titre", OfferDatePrecision.EXACT, Instant.parse("2026-10-19T00:00:00Z"));
        read.setDescription("Une description apparaît");

        store.save(OfferSite.FREE_WORK, List.of(read));

        verify(changes).saveAll(List.of());
        verify(appearances, never()).findKnownIds(any(), any());
    }

    @Test
    void movesTheDateOfARepublishedOffer() {
        JobOffer known = offer("1", "Titre", OfferDatePrecision.EXACT, Instant.parse("2026-10-01T00:00:00Z"));
        when(offers.findBySiteAndExternalIdIn(eq(OfferSite.FREE_WORK), any())).thenReturn(List.of(known));

        store.save(OfferSite.FREE_WORK, List.of(offer("1", "Titre", OfferDatePrecision.EXACT, Instant.parse("2026-10-19T00:00:00Z"))));

        assertThat(known.getPublishedAt()).isEqualTo(Instant.parse("2026-10-19T00:00:00Z"));
    }

    @Test
    void groupsANewOfferWithItsCopyOnAnotherSite() {
        JobOffer collected = keyed(offer("2", "Architecte", OfferDatePrecision.EXACT, Instant.parse("2026-10-19T08:00:00Z")), 9L, "75");
        JobOffer copy = keyed(offer("c-5", "Architecte", OfferDatePrecision.EXACT, Instant.parse("2026-10-18T08:00:00Z")), 5L, null);
        copy.setSite(OfferSite.COLLECTIVE);
        when(offers.findCopyCandidates(OfferSite.FREE_WORK, "publisher", "opening")).thenReturn(List.of(copy));

        store.save(OfferSite.FREE_WORK, List.of(collected));

        assertThat(collected.getCopyGroup()).isEqualTo(5L);
        assertThat(copy.getCopyGroup()).isEqualTo(5L);
    }

    @Test
    void mergesTheGroupsOfCopiesAndLeavesOutOffersPlacedElsewhere() {
        JobOffer collected = keyed(offer("2", "Architecte", OfferDatePrecision.EXACT, Instant.parse("2026-10-19T08:00:00Z")), 3L, "69");
        JobOffer lyonElsewhere = keyed(offer("w-5", "Architecte", OfferDatePrecision.EXACT, null), 5L, "75");
        lyonElsewhere.setOpeningKey("other text");
        JobOffer sameText = keyed(offer("w-8", "Architecte", OfferDatePrecision.EXACT, null), 8L, "75");
        sameText.setPublisherKey("other publisher");
        sameText.setCopyGroup(6L);
        JobOffer groupedBefore = keyed(offer("y-6", "Architecte", OfferDatePrecision.EXACT, null), 6L, null);
        groupedBefore.setCopyGroup(6L);
        when(offers.findCopyCandidates(any(), any(), any())).thenReturn(List.of(lyonElsewhere, sameText));
        when(offers.findByCopyGroupIn(Set.of(6L))).thenReturn(List.of(sameText, groupedBefore));

        store.save(OfferSite.FREE_WORK, List.of(collected));

        assertThat(List.of(collected, sameText, groupedBefore)).extracting(JobOffer::getCopyGroup).containsOnly(3L);
        assertThat(lyonElsewhere.getCopyGroup()).isNull();
    }

    @Test
    void givesOffersStoredWithoutKeysTheirKeysAndGroupsThem() {
        JobOffer stored = offer("2", "Architecte cloud", OfferDatePrecision.EXACT, null);
        stored.setId(4L);
        stored.setCompany("Celad");
        JobOffer untitled = offer("3", " ", OfferDatePrecision.EXACT, null);
        when(offers.findByPublisherKeyIsNullOrderById(any())).thenReturn(List.of(stored, untitled));

        assertThat(store.keyStoredOffers()).isEqualTo(1);

        assertThat(stored.getPublisherKey()).isEqualTo(OfferFingerprint.publisherKey(OfferSite.FREE_WORK, "Architecte cloud", "Celad"));
        assertThat(untitled.getPublisherKey()).isNull();
        verify(offers).findCopyCandidates(OfferSite.FREE_WORK, stored.getPublisherKey(), null);
    }

    @Test
    void keysThePublishersOfOffersStoredBeforeTheyHadAKeyBatchAfterBatch() {
        JobOffer stored = offer("2", "Architecte cloud", OfferDatePrecision.EXACT, null);
        stored.setId(4L);
        stored.setCompany("Celad");
        ReflectionTestUtils.setField(stored, "companyKey", null);
        JobOffer wordless = offer("3", "Architecte", OfferDatePrecision.EXACT, null);
        wordless.setId(9L);
        wordless.setCompany("—");
        when(offers.findByCompanyIsNotNullAndCompanyKeyIsNullAndIdGreaterThanOrderById(eq(0L), any())).thenReturn(List.of(stored, wordless));

        assertThat(store.keyStoredCompanies(0L)).isEqualTo(9L);
        assertThat(stored.getCompanyKey()).isEqualTo("celad");
        assertThat(wordless.getCompanyKey()).isNull();
        // The next batch starts after the last offer looked at, so names without words are not read again.
        assertThat(store.keyStoredCompanies(9L)).isNull();
    }

    @Test
    void cleansDescriptionsStoredWithMarkupEscapedTwice() {
        JobOffer marked = offer("2", "Consultant sécurité", OfferDatePrecision.EXACT, null);
        marked.setId(4L);
        marked.setDescription("mission\nLe consultant :<br /><br />Construction.");
        JobOffer comparison = offer("3", "Développeur", OfferDatePrecision.EXACT, null);
        comparison.setId(7L);
        comparison.setDescription("Java < 5 ans > 3 ans");
        comparison.setSearchText("unchanged");
        when(offers.findWithMarkupAfter(eq(0L), any())).thenReturn(List.of(marked, comparison));

        assertThat(store.cleanStoredDescriptions(0L)).isEqualTo(7L);
        assertThat(marked.getDescription()).isEqualTo("mission\nLe consultant :\n\nConstruction.");
        assertThat(marked.getSearchText()).isEqualTo("consultant securite mission le consultant construction.");
        assertThat(comparison.getDescription()).isEqualTo("Java < 5 ans > 3 ans");
        assertThat(comparison.getSearchText()).isEqualTo("unchanged");
        assertThat(store.cleanStoredDescriptions(7L)).isNull();
    }

    @Test
    void readsTheRemotePolicyOfOffersStoredWithoutAWorkMode() {
        JobOffer stated = offer("2", "Développeur Java", OfferDatePrecision.EXACT, null);
        stated.setId(4L);
        stated.setDescription("Localisation : Lyon\nTélétravail : 2 jours par semaine");
        JobOffer silent = offer("3", "Développeur Java", OfferDatePrecision.EXACT, null);
        silent.setId(6L);
        silent.setDescription("Un environnement cloud hybride.");
        when(offers.findWithoutWorkModeAfter(eq(0L), any())).thenReturn(List.of(stated, silent));

        assertThat(store.readStoredRemotePolicies(0L)).isEqualTo(6L);
        assertThat(stated.getWorkMode()).isEqualTo(WorkMode.HYBRID);
        assertThat(stated.getRemoteDaysPerWeek()).isEqualTo(2);
        assertThat(silent.getWorkMode()).isNull();
        assertThat(store.readStoredRemotePolicies(6L)).isNull();
    }

    @Test
    void looksForNoCopiesOfAnOfferWithoutKeys() {
        store.save(OfferSite.FREE_WORK, List.of(offer("2", "Architecte", OfferDatePrecision.EXACT, null)));

        verify(offers, never()).findCopyCandidates(any(), any(), any());
    }

    @Test
    void savesNothingForAnEmptyPage() {
        assertThat(store.save(OfferSite.YEETS, List.of())).isZero();
        verifyNoInteractions(offers);
    }

    @Test
    @SuppressWarnings("unchecked")
    void remembersOffersLeftOutOnceAndOnlyWhenTheyFit() {
        when(skips.findSkippedIds(eq(OfferSite.WORKDISPO), any())).thenReturn(List.of("cdi-1"));
        Instant now = Instant.parse("2026-10-19T10:00:00Z");

        store.skip(OfferSite.WORKDISPO, java.util.Arrays.asList("cdi-1", "cdi-2", null, "x".repeat(200), "cdi-2"), now);
        store.skip(OfferSite.WORKDISPO, List.of(), now);

        ArgumentCaptor<List<OfferSkip>> saved = ArgumentCaptor.forClass(List.class);
        verify(skips).saveAll(saved.capture());
        assertThat(saved.getValue()).extracting(OfferSkip::getExternalId).containsExactly("cdi-2");
        assertThat(saved.getValue().get(0).getSkippedAt()).isEqualTo(now);
    }

    @Test
    void knowsStoredAndSkippedOffers() {
        when(offers.findKnownIds(OfferSite.MINDQUEST, List.of("1", "2", "3"))).thenReturn(List.of("1"));
        when(skips.findSkippedIds(OfferSite.MINDQUEST, List.of("1", "2", "3"))).thenReturn(List.of("2"));

        assertThat(store.known(OfferSite.MINDQUEST, List.of("1", "2", "3"))).containsExactlyInAnyOrder("1", "2");
        assertThat(store.known(OfferSite.MINDQUEST, List.of())).isEmpty();
        assertThat(store.stored(OfferSite.MINDQUEST, List.of())).isEmpty();

        // Direct isCopy branch checks: null openingKey, null/same/different departmentCode, mismatching publisherKey
        JobOffer a = keyed(offer("10", "Dev", OfferDatePrecision.EXACT, null), 10L, "75");
        JobOffer b = keyed(offer("11", "Dev", OfferDatePrecision.EXACT, null), 11L, "75");
        a.setOpeningKey(null);
        assertThat(OfferStore.isCopy(a, b)).isTrue();
        a.setDepartmentCode(null);
        assertThat(OfferStore.isCopy(a, b)).isTrue();
        a.setDepartmentCode("75");
        b.setDepartmentCode("69");
        assertThat(OfferStore.isCopy(a, b)).isFalse();
        b.setPublisherKey("other");
        assertThat(OfferStore.isCopy(a, b)).isFalse();
    }

    /** An offer as stored, with its id, keys and department. */
    private static JobOffer keyed(JobOffer offer, Long id, String departmentCode) {
        offer.setId(id);
        offer.setPublisherKey("publisher");
        offer.setOpeningKey("opening");
        offer.setDepartmentCode(departmentCode);
        return offer;
    }

    private static JobOffer offer(String externalId, String title, OfferDatePrecision precision, Instant publishedAt) {
        JobOffer offer = new JobOffer();
        offer.setSite(OfferSite.FREE_WORK);
        offer.setExternalId(externalId);
        offer.setUrl("https://www.free-work.com/" + externalId);
        offer.setTitle(title);
        offer.setDatePrecision(precision);
        offer.setPublishedAt(publishedAt);
        offer.setFirstSeenAt(publishedAt);
        offer.setLastSeenAt(publishedAt);
        return offer;
    }
}
