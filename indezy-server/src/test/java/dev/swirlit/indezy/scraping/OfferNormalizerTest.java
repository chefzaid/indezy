package dev.swirlit.indezy.scraping;

import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.enums.OfferDatePrecision;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.WorkMode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfferNormalizerTest {

    private static final Instant NOW = Instant.parse("2026-10-19T10:00:00Z");

    private final GeoLocator geoLocator = mock(GeoLocator.class);
    private final OfferNormalizer normalizer = new OfferNormalizer(geoLocator, new OfferProperties(true,
        java.time.Duration.ofMinutes(5), java.time.Duration.ofSeconds(2), 10, java.time.Duration.ofHours(1), 90, "IndezyBot/test",
        false, "http://127.0.0.1", "http://127.0.0.1:9/geocodage"));

    @Test
    void completesAFreelanceOffer() {
        when(geoLocator.locate("Courbevoie", "92400"))
            .thenReturn(Optional.of(new GeoLocator.Place("Courbevoie", "92", "11", 48.8976, 2.2574)));
        ScrapedOffer scraped = base()
            .company("  Agence   Exemple ")
            .description("  Ligne 1\nLigne 2  ")
            .rateText("TJM HT max 600 €")
            .remoteText("2 jours de télétravail par semaine")
            .city("Courbevoie")
            .postalCode("92400")
            .skills(List.of("Java", "java", " ", "Spring"))
            .publishedAt(Instant.parse("2026-10-18T09:00:00Z"))
            .build();

        JobOffer offer = normalizer.normalize(OfferSite.COLLECTIVE, scraped, NOW).orElseThrow();

        assertThat(offer.getSite()).isEqualTo(OfferSite.COLLECTIVE);
        assertThat(offer.getCompany()).isEqualTo("Agence Exemple");
        assertThat(offer.getDescription()).isEqualTo("Ligne 1\nLigne 2");
        assertThat(offer.getRateMin()).isNull();
        assertThat(offer.getRateMax()).isEqualTo(600);
        assertThat(offer.getWorkMode()).isEqualTo(WorkMode.HYBRID);
        assertThat(offer.getRemoteDaysPerWeek()).isEqualTo(2);
        assertThat(offer.getDepartmentCode()).isEqualTo("92");
        assertThat(offer.getRegionCode()).isEqualTo("11");
        assertThat(offer.getCountryCode()).isEqualTo("FR");
        assertThat(offer.getLatitude()).isEqualTo(48.8976);
        assertThat(offer.getSkills()).containsExactly("Java", "Spring");
        assertThat(offer.getPublishedAt()).isEqualTo(Instant.parse("2026-10-18T09:00:00Z"));
        assertThat(offer.getDatePrecision()).isEqualTo(OfferDatePrecision.EXACT);
        assertThat(offer.getFirstSeenAt()).isEqualTo(NOW);
        assertThat(offer.getSearchText()).isEqualTo("developpeur java agence exemple courbevoie hauts de seine java spring ligne 1 ligne 2");
        assertThat(offer.getPublisherKey()).isEqualTo(OfferFingerprint.publisherKey(OfferSite.FREE_WORK, offer.getTitle(), offer.getCompany()));
        // "Ligne 1 / Ligne 2" is too short to tell copies by their text.
        assertThat(offer.getOpeningKey()).isNull();
        assertThat(offer.getCopyGroup()).isNull();
    }

    @Test
    void dropsOffersClosedToFreelancersOrWithoutTitleLinkOrId() {
        assertThat(normalizer.normalize(OfferSite.FREE_WORK, base().freelance(false).build(), NOW)).isEmpty();
        assertThat(normalizer.normalize(OfferSite.FREE_WORK, base().title("  ").build(), NOW)).isEmpty();
        assertThat(normalizer.normalize(OfferSite.FREE_WORK, base().url("javascript:alert(1)").build(), NOW)).isEmpty();
        assertThat(normalizer.normalize(OfferSite.FREE_WORK, base().url("/relative").build(), NOW)).isEmpty();
        assertThat(normalizer.normalize(OfferSite.FREE_WORK, base().url("https://exa mple.com").build(), NOW)).isEmpty();
        assertThat(normalizer.normalize(OfferSite.FREE_WORK, base().externalId(null).build(), NOW)).isEmpty();
        // Marked freelance by its site, yet its title names a permanent job.
        assertThat(normalizer.normalize(OfferSite.WORKDISPO, base().title("Tech Lead IA – CDI (H/F)").build(), NOW)).isEmpty();
    }

    @Test
    void keepsALinkWithTheCharactersNoUriMayHoldEncoded() {
        String quoted = "https://ouidesk.com/mission/Développeur-Java-Angular-\"H-F\"-e53b18319b90bcf15c113b05d316ff7c";

        JobOffer offer = normalizer.normalize(OfferSite.OUIDESK, base().url(quoted).build(), NOW).orElseThrow();

        assertThat(offer.getUrl()).isEqualTo("https://ouidesk.com/mission/Développeur-Java-Angular-%22H-F%22-e53b18319b90bcf15c113b05d316ff7c");
        // Encoded, it would no longer fit.
        assertThat(OfferNormalizer.webLink("https://www.example.com/offre/" + "\"".repeat(400))).isNull();
    }

    @Test
    void dropsOffersTheFeedWouldRemoveAtOnce() {
        assertThat(normalizer.normalize(OfferSite.NEXT_MONDAYS, base().publishedAt(NOW.minus(java.time.Duration.ofDays(91))).build(), NOW))
            .isEmpty();
        assertThat(normalizer.normalize(OfferSite.FREE_WORK, base().expiresAt(NOW).build(), NOW)).isEmpty();
        assertThat(normalizer.normalize(OfferSite.FREE_WORK, base().publishedAt(NOW.minus(java.time.Duration.ofDays(89)))
            .expiresAt(NOW.plusSeconds(60)).build(), NOW)).isPresent();
    }

    @Test
    void keepsSiteCoordinatesAndPlacesByPostalCodeWithoutLookingUp() {
        ScrapedOffer scraped = base().city("Paris").postalCode("75008").countryCode("fr").latitude(48.85).longitude(2.35).build();

        JobOffer offer = normalizer.normalize(OfferSite.FREE_WORK, scraped, NOW).orElseThrow();

        assertThat(offer.getDepartmentCode()).isEqualTo("75");
        assertThat(offer.getRegionCode()).isEqualTo("11");
        assertThat(offer.getCountryCode()).isEqualTo("FR");
        assertThat(offer.getLongitude()).isEqualTo(2.35);
        verify(geoLocator, never()).locate(any(), any());
    }

    @Test
    void locatesAnOfferGivingHalfAPointThoughItsDepartmentIsKnown() {
        when(geoLocator.locate("Lyon", "69003")).thenReturn(Optional.of(new GeoLocator.Place("Lyon", "69", "84", 45.76, 4.85)));
        ScrapedOffer scraped = base().city("Lyon").postalCode("69003").countryCode("FR").latitude(45.7).build();

        JobOffer offer = normalizer.normalize(OfferSite.FREE_WORK, scraped, NOW).orElseThrow();

        assertThat(offer.getDepartmentCode()).isEqualTo("69");
        assertThat(offer.getLatitude()).isEqualTo(45.76);
        assertThat(offer.getLongitude()).isEqualTo(4.85);
    }

    @Test
    void placesByDepartmentOrRegionNameAndLeavesForeignCitiesAlone() {
        when(geoLocator.locate(any(), any())).thenReturn(Optional.empty());
        JobOffer byName = normalizer.normalize(OfferSite.LEHIBOU,
            base().city("Meudon").departmentName("Hauts-de-Seine").build(), NOW).orElseThrow();
        JobOffer byRegion = normalizer.normalize(OfferSite.FREE_WORK, base().regionName("Occitanie").build(), NOW).orElseThrow();
        JobOffer foreign = normalizer.normalize(OfferSite.COLLECTIVE, base().city("Bruxelles").countryCode("BE").build(), NOW).orElseThrow();

        assertThat(byName.getDepartmentCode()).isEqualTo("92");
        assertThat(byName.getCountryCode()).isEqualTo("FR");
        assertThat(byRegion.getRegionCode()).isEqualTo("76");
        assertThat(byRegion.getDepartmentCode()).isNull();
        assertThat(foreign.getCountryCode()).isEqualTo("BE");
        assertThat(foreign.getDepartmentCode()).isNull();
        verify(geoLocator, never()).locate("Bruxelles", null);
    }

    @Test
    void placesCitiesThatAreAreasOrBusinessDistricts() {
        when(geoLocator.locate(any(), any())).thenReturn(Optional.empty());
        when(geoLocator.locate("Puteaux", null)).thenReturn(Optional.of(new GeoLocator.Place("Puteaux", "92", "11", 48.88, 2.24)));
        when(geoLocator.locate("Paris", null)).thenReturn(Optional.of(new GeoLocator.Place("Paris", "75", "11", 48.8589, 2.347)));

        JobOffer department = normalizer.normalize(OfferSite.COLLECTIVE, base().city("Hauts-de-Seine").build(), NOW).orElseThrow();
        JobOffer region = normalizer.normalize(OfferSite.COLLECTIVE, base().city("Île-de-France").build(), NOW).orElseThrow();
        JobOffer district = normalizer.normalize(OfferSite.COLLECTIVE, base().city("La Défense").build(), NOW).orElseThrow();
        JobOffer paris = normalizer.normalize(OfferSite.COLLECTIVE, base().city("Paris").build(), NOW).orElseThrow();

        assertThat(department.getDepartmentCode()).isEqualTo("92");
        assertThat(department.getCountryCode()).isEqualTo("FR");
        assertThat(region.getRegionCode()).isEqualTo("11");
        assertThat(region.getDepartmentCode()).isNull();
        verify(geoLocator, never()).locate("Hauts-de-Seine", null);
        verify(geoLocator, never()).locate("Île-de-France", null);
        assertThat(district.getDepartmentCode()).isEqualTo("92");
        assertThat(district.getLatitude()).isEqualTo(48.88);
        assertThat(district.getCity()).isEqualTo("La Défense");
        assertThat(paris.getDepartmentCode()).isEqualTo("75");
        assertThat(paris.getLatitude()).isEqualTo(48.8589);

        // Area city ("Île-de-France") paired with a postal code passes null commune to geoLocator; swapped rates normalized
        when(geoLocator.locate(null, "75001")).thenReturn(Optional.of(new GeoLocator.Place("Paris", "75", "11", 48.86, 2.34)));
        JobOffer areaWithZip = normalizer.normalize(OfferSite.COLLECTIVE,
            base().city("Île-de-France").postalCode("75001").rateMin(800).rateMax(600).build(), NOW).orElseThrow();
        assertThat(areaWithZip.getRateMin()).isEqualTo(600);
        assertThat(areaWithZip.getRateMax()).isEqualTo(800);
        assertThat(areaWithZip.getLatitude()).isEqualTo(48.86);
    }

    @Test
    void locatesTheCommuneAPlaceNamesAmongOtherWords() {
        when(geoLocator.locate(any(), any())).thenReturn(Optional.empty());
        when(geoLocator.locate("Paris", null)).thenReturn(Optional.of(new GeoLocator.Place("Paris", "75", "11", 48.8589, 2.347)));
        when(geoLocator.locate("Toulouse", null)).thenReturn(Optional.of(new GeoLocator.Place("Toulouse", "31", "76", 43.6, 1.44)));

        JobOffer arrondissement = normalizer.normalize(OfferSite.FREELANCE_INFORMATIQUE, base().city("Paris 13ème").build(), NOW).orElseThrow();
        JobOffer remote = normalizer.normalize(OfferSite.COLLECTIVE, base().city("100% Télétravail (Toulouse)").build(), NOW).orElseThrow();
        JobOffer region = normalizer.normalize(OfferSite.LEGRATIN, base().city("Île-de-France et remote").build(), NOW).orElseThrow();

        assertThat(arrondissement.getLatitude()).isEqualTo(48.8589);
        assertThat(arrondissement.getCity()).isEqualTo("Paris 13ème");
        assertThat(remote.getDepartmentCode()).isEqualTo("31");
        assertThat(region.getRegionCode()).isEqualTo("11");
        assertThat(region.getLatitude()).isNull();
        verify(geoLocator, never()).locate("Île-de-France", null);
    }

    @Test
    void locatesAStoredOfferWhoseLookupFailedAndKeepsWhatItKnew() {
        JobOffer stored = new JobOffer();
        stored.setTitle("Développeur Java");
        stored.setCity("Rennes");
        stored.setDepartmentCode("35");
        when(geoLocator.locate("Rennes", null)).thenReturn(Optional.empty(), Optional.of(new GeoLocator.Place("Rennes", "35", "53", 48.11, -1.68)));

        // The service times out again: nothing changes.
        assertThat(normalizer.relocate(stored)).isFalse();
        assertThat(stored.getDepartmentCode()).isEqualTo("35");
        assertThat(normalizer.relocate(stored)).isTrue();
        assertThat(stored.getLatitude()).isEqualTo(48.11);
        assertThat(stored.getRegionCode()).isEqualTo("53");
        assertThat(stored.getCountryCode()).isEqualTo("FR");
        assertThat(stored.getSearchText()).contains("rennes", "ille et vilaine");
        // Already located, or abroad: not looked up.
        assertThat(normalizer.relocate(stored)).isFalse();
        JobOffer foreign = new JobOffer();
        foreign.setCity("Bruxelles");
        foreign.setCountryCode("BE");
        assertThat(normalizer.relocate(foreign)).isFalse();
        assertThat(normalizer.relocate(new JobOffer())).isFalse();
        verify(geoLocator, never()).locate("Bruxelles", null);
    }

    @Test
    void readsTheRemotePolicyFromTheTextWhenTheSiteGivesNone() {
        JobOffer fromText = normalizer.normalize(OfferSite.SILKHOM,
            base().description("Durée : 6 mois- Localisation : Cholet- Télétravail : 2 à 3 jours de télétravail par semaine").build(), NOW)
            .orElseThrow();
        JobOffer fromTitle = normalizer.normalize(OfferSite.MINDQUEST, base().title("Architecte AWS - Full remote").build(), NOW).orElseThrow();
        JobOffer stated = normalizer.normalize(OfferSite.FREE_WORK,
            base().remoteText("Sur site").description("Télétravail : 2 jours par semaine").build(), NOW).orElseThrow();

        assertThat(fromText.getWorkMode()).isEqualTo(WorkMode.HYBRID);
        assertThat(fromText.getRemoteDaysPerWeek()).isEqualTo(2);
        assertThat(fromTitle.getWorkMode()).isEqualTo(WorkMode.REMOTE);
        assertThat(stated.getWorkMode()).isEqualTo(WorkMode.ONSITE);

        JobOffer stored = new JobOffer();
        stored.setTitle("Développeur");
        stored.setDescription("Mission 100% sur site à Lille");
        assertThat(OfferNormalizer.readRemotePolicy(stored)).isTrue();
        assertThat(stored.getWorkMode()).isEqualTo(WorkMode.ONSITE);
        assertThat(OfferNormalizer.readRemotePolicy(stored)).isFalse();
    }

    @Test
    void readsTheDurationFromTheTitleOrTheDescription() {
        JobOffer fromTitle = normalizer.normalize(OfferSite.COLLECTIVE, base().title("PMO - freelance - 7 mois").build(), NOW).orElseThrow();
        JobOffer fromText = normalizer.normalize(OfferSite.COLLECTIVE,
            base().description("Contexte\nDurée : 6 mois renouvelables").build(), NOW).orElseThrow();
        JobOffer stated = normalizer.normalize(OfferSite.COLLECTIVE,
            base().title("PMO 7 mois").durationMonths(12).build(), NOW).orElseThrow();
        JobOffer none = normalizer.normalize(OfferSite.COLLECTIVE, base().description("5 ans d'expérience").build(), NOW).orElseThrow();

        assertThat(fromTitle.getDurationMonths()).isEqualTo(7);
        assertThat(fromText.getDurationMonths()).isEqualTo(6);
        assertThat(stated.getDurationMonths()).isEqualTo(12);
        assertThat(none.getDurationMonths()).isNull();
    }

    @Test
    void rejectsImplausibleValues() {
        ScrapedOffer scraped = base().rateMin(900).rateMax(450).durationMonths(120).remoteDaysPerWeek(9)
            .latitude(0.0).longitude(200.0).build();

        JobOffer offer = normalizer.normalize(OfferSite.YEETS, scraped, NOW).orElseThrow();

        assertThat(offer.getRateMin()).isEqualTo(450);
        assertThat(offer.getRateMax()).isEqualTo(900);
        assertThat(offer.getDurationMonths()).isNull();
        assertThat(offer.getRemoteDaysPerWeek()).isNull();
        assertThat(offer.getLatitude()).isNull();
        assertThat(offer.getLongitude()).isNull();

        JobOffer outOfRange = normalizer.normalize(OfferSite.YEETS, base().rateMin(50000).build(), NOW).orElseThrow();
        assertThat(outOfRange.getRateMin()).isNull();
    }

    @Test
    void forcesRemoteDaysToMatchFullRemoteAndOnSite() {
        JobOffer remote = normalizer.normalize(OfferSite.YEETS, base().workMode(WorkMode.REMOTE).build(), NOW).orElseThrow();
        JobOffer onsite = normalizer.normalize(OfferSite.YEETS, base().workMode(WorkMode.ONSITE).remoteDaysPerWeek(2).build(), NOW)
            .orElseThrow();

        assertThat(remote.getRemoteDaysPerWeek()).isEqualTo(5);
        assertThat(onsite.getRemoteDaysPerWeek()).isZero();
    }

    @Test
    void datesUndatedOffersWhenFirstSeenAndNeverInTheFuture() {
        JobOffer undated = normalizer.normalize(OfferSite.FREE_WORK, base().build(), NOW).orElseThrow();
        JobOffer future = normalizer.normalize(OfferSite.FREE_WORK, base().publishedAt(NOW.plusSeconds(3600)).build(), NOW).orElseThrow();
        JobOffer day = normalizer.normalize(OfferSite.FREE_WORK,
            base().publishedAt(Instant.parse("2026-10-18T00:00:00Z")).publishedDayOnly(true).build(), NOW).orElseThrow();

        assertThat(undated.getPublishedAt()).isEqualTo(NOW);
        assertThat(undated.getDatePrecision()).isEqualTo(OfferDatePrecision.FIRST_SEEN);
        assertThat(future.getPublishedAt()).isEqualTo(NOW);
        assertThat(day.getDatePrecision()).isEqualTo(OfferDatePrecision.DAY);
    }

    @Test
    void capsTextsSkillsAndDescriptions() {
        List<String> skills = IntStream.range(0, 40).mapToObj(i -> "skill-" + i).toList();
        ScrapedOffer scraped = base().title("t".repeat(400)).skills(skills)
            .skills(Collections.singletonList("s".repeat(80))).description("d".repeat(HtmlText.MAX_LENGTH + 10)).build();

        JobOffer offer = normalizer.normalize(OfferSite.FREE_WORK, scraped, NOW).orElseThrow();

        assertThat(offer.getTitle()).hasSize(300);
        assertThat(offer.getSkills()).hasSize(OfferNormalizer.MAX_SKILLS);
        assertThat(offer.getDescription()).hasSize(HtmlText.MAX_LENGTH);
        assertThat(OfferNormalizer.cap("s".repeat(80), OfferNormalizer.MAX_SKILL_LENGTH)).hasSize(60);
        assertThat(OfferNormalizer.cap(null, 10)).isNull();
        assertThat(OfferNormalizer.webLink(null)).isNull();
        assertThat(OfferNormalizer.webLink("https://x.fr/" + "a".repeat(1000))).isNull();
    }

    private static ScrapedOffer.ScrapedOfferBuilder base() {
        return ScrapedOffer.builder().externalId("42").url("https://www.example.com/offre/42").title("Développeur Java");
    }

    @Test
    void makesAPostingOfAnotherSiteAnOfferOfNoSite() {
        ScrapedOffer posting = ScrapedOffer.builder().title("  Développeur Java  ").url("https://www.acme-careers.fr/postes/42")
            .company("Acme").description("Mission de 6 mois. 2 jours de télétravail par semaine.").rateText("TJM 600 €")
            .postalCode("69002").city("Lyon").build();

        JobOffer offer = normalizer.posting(posting, NOW).orElseThrow();

        assertThat(offer.getSite()).isNull();
        assertThat(offer.getTitle()).isEqualTo("Développeur Java");
        assertThat(offer.getUrl()).isEqualTo("https://www.acme-careers.fr/postes/42");
        assertThat(offer.getRateMax()).isEqualTo(600);
        assertThat(offer.getDepartmentCode()).isEqualTo("69");
        assertThat(offer.getDurationMonths()).isEqualTo(6);
        assertThat(normalizer.posting(posting.toBuilder().url("ftp://acme/42").build(), NOW)).isEmpty();
        assertThat(normalizer.posting(posting.toBuilder().title(" ").build(), NOW)).isEmpty();
    }

    @Test
    void normalizesFixedPriceOffersWithoutLeakingDailyRates() {
        ScrapedOffer scraped = base()
            .pricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT)
            .rateMin(600)
            .rateMax(700)
            .budgetMin(8000)
            .budgetMax(3000)
            .budgetCurrency(" eur ")
            .build();

        JobOffer offer = normalizer.normalize(OfferSite.FREE_WORK, scraped, NOW).orElseThrow();

        assertThat(offer.getPricingKind()).isEqualTo(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        assertThat(offer.getRateMin()).isNull();
        assertThat(offer.getRateMax()).isNull();
        assertThat(offer.getBudgetMin()).isEqualTo(3000);
        assertThat(offer.getBudgetMax()).isEqualTo(8000);
        assertThat(offer.getBudgetCurrency()).isEqualTo("EUR");

        ScrapedOffer noCurrency = base()
            .pricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT)
            .budgetMin(1500)
            .build();
        JobOffer defaulted = normalizer.normalize(OfferSite.FREE_WORK, noCurrency, NOW).orElseThrow();
        assertThat(defaulted.getBudgetCurrency()).isEqualTo("EUR");

        // Invalid budget (<=0 or > MAX_BUDGET), non-ISO currency, blank countryCode still locates French city, NaN coords rejected
        ScrapedOffer invalidBudget = base()
            .pricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT)
            .budgetMin(-50)
            .budgetMax(50_000_000)
            .budgetCurrency("EURO")
            .build();
        JobOffer badBudgetOffer = normalizer.normalize(OfferSite.FREE_WORK, invalidBudget, NOW).orElseThrow();
        assertThat(badBudgetOffer.getBudgetMin()).isNull();
        assertThat(badBudgetOffer.getBudgetMax()).isNull();
        assertThat(badBudgetOffer.getBudgetCurrency()).isNull();

        ScrapedOffer badCurr = base()
            .pricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT)
            .budgetMax(4000)
            .budgetCurrency("12$")
            .build();
        assertThat(normalizer.normalize(OfferSite.FREE_WORK, badCurr, NOW).orElseThrow().getBudgetCurrency()).isEqualTo("EUR");

        when(geoLocator.locate("Nantes", null))
            .thenReturn(Optional.of(new GeoLocator.Place("Nantes", "44", "52", 47.218, -1.554)));
        JobOffer blankCountry = normalizer.normalize(OfferSite.FREE_WORK,
            base().city("Nantes").countryCode("   ").latitude(Double.NaN).longitude(2.0).build(), NOW).orElseThrow();
        assertThat(blankCountry.getCountryCode()).isEqualTo("FR");
        assertThat(blankCountry.getDepartmentCode()).isEqualTo("44");
        assertThat(blankCountry.getLatitude()).isEqualTo(47.218);

        // readRemotePolicy returns false when text has no remote clues, handles long descriptions
        JobOffer noRemote = new JobOffer();
        noRemote.setTitle("Développeur Java");
        noRemote.setDescription("x".repeat(4500));
        assertThat(OfferNormalizer.readRemotePolicy(noRemote)).isFalse();
    }

    @Test
    void coversRemainingNormalizerEdgeBranches() {
        // Blank description -> null; skills(null) -> empty; http:// webLink & hostless URI
        JobOffer blankDesc = normalizer.normalize(OfferSite.FREE_WORK,
            base().description("   ").remoteDaysPerWeek(-1).rateMin(50).rateMax(800).build(), NOW).orElseThrow();
        assertThat(blankDesc.getDescription()).isNull();
        assertThat(OfferNormalizer.skills(null)).isEmpty();
        assertThat(blankDesc.getRemoteDaysPerWeek()).isNull();
        assertThat(blankDesc.getRateMin()).isNull();
        assertThat(blankDesc.getRateMax()).isEqualTo(800);
        assertThat(OfferNormalizer.webLink("http://example.org/job/1")).isEqualTo("http://example.org/job/1");
        assertThat(OfferNormalizer.webLink("http:///no-host")).isNull();

        // FORFAIT with budgetMin <= budgetMax (no swap), valid USD currency, short currency fallback
        JobOffer usdForfait = normalizer.normalize(OfferSite.FREE_WORK,
            base().pricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT)
                .budgetMin(2000).budgetMax(5000).budgetCurrency("USD").build(), NOW).orElseThrow();
        assertThat(usdForfait.getBudgetMin()).isEqualTo(2000);
        assertThat(usdForfait.getBudgetCurrency()).isEqualTo("USD");

        // Remote text parsed while keeping explicit remoteDaysPerWeek; duration == 0 rejected
        JobOffer keptDays = normalizer.normalize(OfferSite.FREE_WORK,
            base().remoteText("Télétravail partiel").remoteDaysPerWeek(3).durationMonths(0).build(), NOW).orElseThrow();
        assertThat(keptDays.getWorkMode()).isEqualTo(WorkMode.HYBRID);
        assertThat(keptDays.getRemoteDaysPerWeek()).isEqualTo(3);
        assertThat(keptDays.getDurationMonths()).isNull();

        // Non-2-letter countryCode on foreign/unknown city -> null countryCode; half coordinate cleared when lookup fails;
        // geoLocator fills missing department when both coordinates are already valid
        when(geoLocator.locate("Nowhere", null)).thenReturn(Optional.empty());
        JobOffer badCountry = normalizer.normalize(OfferSite.FREE_WORK,
            base().city("Nowhere").countryCode("FRA").latitude(95.0).longitude(2.0).build(), NOW).orElseThrow();
        assertThat(badCountry.getCountryCode()).isNull();
        assertThat(badCountry.getLatitude()).isNull();

        when(geoLocator.locate("Bordeaux", null))
            .thenReturn(Optional.of(new GeoLocator.Place("Bordeaux", "33", "75", 44.84, -0.58)));
        JobOffer keepsCoords = normalizer.normalize(OfferSite.FREE_WORK,
            base().city("Bordeaux").latitude(44.85).longitude(-0.57).build(), NOW).orElseThrow();
        assertThat(keepsCoords.getDepartmentCode()).isEqualTo("33");
        assertThat(keepsCoords.getLatitude()).isEqualTo(44.85);

        // relocate by postalCode only (city == null) & preserves existing regionCode when filling departmentCode
        when(geoLocator.locate(null, "33000"))
            .thenReturn(Optional.of(new GeoLocator.Place("Bordeaux", "33", "75", 44.84, -0.58)));
        JobOffer byPostal = new JobOffer();
        byPostal.setTitle("Dev");
        byPostal.setPostalCode("33000");
        byPostal.setRegionCode("75");
        assertThat(normalizer.relocate(byPostal)).isTrue();
        assertThat(byPostal.getDepartmentCode()).isEqualTo("33");
        assertThat(byPostal.getRegionCode()).isEqualTo("75");

        // searchText truncates > 4000 char description
        JobOffer longDesc = new JobOffer();
        longDesc.setTitle("Java");
        longDesc.setDescription("alpha ".repeat(1000));
        assertThat(OfferNormalizer.searchText(longDesc).length()).isLessThan(4100);

        // FORFAIT budget swap, null-budget currency, invalid/blank currency fallback, out-of-range budget, future publishedAt, dayOnly
        JobOffer swappedForfait = normalizer.normalize(OfferSite.FREE_WORK,
            base().pricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT)
                .budgetMin(9000).budgetMax(3000).budgetCurrency("12A")
                .publishedAt(NOW.plusSeconds(3600)).publishedDayOnly(true).build(), NOW).orElseThrow();
        assertThat(swappedForfait.getBudgetMin()).isEqualTo(3000);
        assertThat(swappedForfait.getBudgetMax()).isEqualTo(9000);
        assertThat(swappedForfait.getBudgetCurrency()).isEqualTo("EUR");
        assertThat(swappedForfait.getPublishedAt()).isEqualTo(NOW);

        JobOffer emptyForfait = normalizer.normalize(OfferSite.FREE_WORK,
            base().pricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT)
                .budgetMin(-10).budgetMax(999_999_999).budgetCurrency("  ").build(), NOW).orElseThrow();
        assertThat(emptyForfait.getBudgetMin()).isNull();
        assertThat(emptyForfait.getBudgetCurrency()).isNull();

        // Title duration extraction + rate swap
        JobOffer titleDur = normalizer.normalize(OfferSite.FREE_WORK,
            base().title("Architecte Cloud - 12 mois").rateMin(800).rateMax(600).build(), NOW).orElseThrow();
        assertThat(titleDur.getDurationMonths()).isEqualTo(12);
        assertThat(titleDur.getRateMin()).isEqualTo(600);
        assertThat(titleDur.getRateMax()).isEqualTo(800);

        // Null pricingKind defaults to REGIE; rateMin <= rateMax keeps order; blank/non-alpha currencies fall back to EUR
        JobOffer nullKind = normalizer.normalize(OfferSite.FREE_WORK,
            base().pricingKind(null).rateMin(550).rateMax(700).build(), NOW).orElseThrow();
        assertThat(nullKind.getPricingKind()).isEqualTo(dev.swirlit.indezy.model.enums.OfferPricingKind.REGIE);
        assertThat(nullKind.getRateMin()).isEqualTo(550);
        assertThat(nullKind.getRateMax()).isEqualTo(700);

        JobOffer blankCurr = normalizer.normalize(OfferSite.FREE_WORK,
            base().pricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT)
                .budgetMin(2000).budgetCurrency("   ").build(), NOW).orElseThrow();
        assertThat(blankCurr.getBudgetCurrency()).isEqualTo("EUR");

        JobOffer shortCurr = normalizer.normalize(OfferSite.FREE_WORK,
            base().pricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT)
                .budgetMin(2000).budgetCurrency("EU").build(), NOW).orElseThrow();
        assertThat(shortCurr.getBudgetCurrency()).isEqualTo("EUR");

        JobOffer highAsciiCurr = normalizer.normalize(OfferSite.FREE_WORK,
            base().pricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT)
                .budgetMin(2000).budgetCurrency("AA~").build(), NOW).orElseThrow();
        assertThat(highAsciiCurr.getBudgetCurrency()).isEqualTo("EUR");

        // Postal-code-only location (named == null) + half coordinate (lat valid, lon null) + blank part in searchText
        when(geoLocator.locate(null, "75001"))
            .thenReturn(Optional.of(new GeoLocator.Place("Paris", "75", "11", 48.86, 2.34)));
        JobOffer postalOnly = normalizer.normalize(OfferSite.FREE_WORK,
            base().city(null).postalCode("75001").build(), NOW).orElseThrow();
        assertThat(postalOnly.getLatitude()).isEqualTo(48.86);

        JobOffer latOnly = normalizer.normalize(OfferSite.FREE_WORK,
            base().city("UnknownPlace").countryCode("XX").latitude(45.0).longitude(null).build(), NOW).orElseThrow();
        assertThat(latOnly.getLatitude()).isNull();
        assertThat(latOnly.getLongitude()).isNull();

        JobOffer withBlankCompany = new JobOffer();
        withBlankCompany.setTitle("Java");
        withBlankCompany.setCompany("   ");
        assertThat(OfferNormalizer.searchText(withBlankCompany)).isEqualTo("java");
    }
}
