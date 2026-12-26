package dev.swirlit.indezy.scraping.reader;

import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.Seniority;
import dev.swirlit.indezy.scraping.FakeFetcher;
import dev.swirlit.indezy.scraping.ScrapedOffer;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Silkhom, LeGratin, Freelance-Informatique, Beyond Skills IT, Koïno, Sixième Homme, Castor Network and OuiDesk, read from
 * samples of their pages.
 */
class HtmlSitesReaderTest {

    @Test
    void readsSilkhomFreelanceCardsOnly() throws Exception {
        FakeFetcher fetcher = new FakeFetcher().resource(SilkhomReader.LIST_URL, "silkhom-list.html");
        WorkDispoReaderTest.Batch batch = new WorkDispoReaderTest.Batch(Set.of());
        SilkhomReader reader = new SilkhomReader();

        reader.read(fetcher, batch);

        assertThat(fetcher.requests()).containsExactly(SilkhomReader.LIST_URL);
        assertThat(batch.offers).extracting(ScrapedOffer::getExternalId).containsExactly("519314", "519280");
        ScrapedOffer iot = batch.offers.get(0);
        assertThat(iot.getTitle()).isEqualTo("Ingénieur Logiciel Embarqué / IoT");
        assertThat(iot.getUrl()).isEqualTo("https://www.silkhom.com/annonce/ingenieur-logiciel-embarque-iot/");
        assertThat(iot.getCity()).isEqualTo("Bordeaux");
        assertThat(iot.getPublishedAt()).isEqualTo(Instant.parse("2026-10-14T22:00:00Z"));
        assertThat(iot.isPublishedDayOnly()).isTrue();
        assertThat(iot.getDescription()).contains("Secteur de l’IoT").contains("Développement du logiciel embarqué");
        ScrapedOffer react = batch.offers.get(1);
        assertThat(react.getUrl()).isEqualTo("https://www.silkhom.com/annonce/developpeur-react/");
        assertThat(react.getPublishedAt()).isNull();
        assertThat(react.getDescription()).isNull();
        assertThat(reader.site()).isEqualTo(OfferSite.SILKHOM);
        assertThat(reader.domain()).isEqualTo("silkhom.com");
    }

    @Test
    void readsLeGratinMissionsDatedByTheirId() throws Exception {
        FakeFetcher fetcher = new FakeFetcher().resource(LeGratinReader.LIST_URL, "legratin-missions.html");
        WorkDispoReaderTest.Batch batch = new WorkDispoReaderTest.Batch(Set.of());
        LeGratinReader reader = new LeGratinReader();

        reader.read(fetcher, batch);

        assertThat(batch.offers).extracting(ScrapedOffer::getExternalId).containsExactly("6ad63054216c85828c5fe428", "6a9ea6ed6064d3d87ada7208");
        ScrapedOffer fullstack = batch.offers.get(0);
        assertThat(fullstack.getUrl()).isEqualTo("https://www.legratin.io/offer/6ad63054216c85828c5fe428");
        assertThat(fullstack.getTitle()).isEqualTo("Développeur Fullstack C# / Angular – IT Risk");
        assertThat(fullstack.getPublishedAt()).isEqualTo(Instant.ofEpochSecond(0x6ad63054L));
        assertThat(fullstack.getRateText()).isEqualTo("607€/j");
        assertThat(fullstack.getDescription()).isEqualTo("Environnement à préciser\n\nContexte : Banque & assurances");
        assertThat(fullstack.getCity()).isEqualTo("Paris");
        assertThat(fullstack.getRemoteText()).isEqualTo("2 jours de télétravail / semaine");
        assertThat(fullstack.getDurationMonths()).isEqualTo(6);
        ScrapedOffer flux = batch.offers.get(1);
        assertThat(flux.getCity()).isEqualTo("Lyon");
        assertThat(flux.getRemoteText()).isNull();
        assertThat(flux.getDescription()).isNull();
        assertThat(reader.site()).isEqualTo(OfferSite.LEGRATIN);
        assertThat(reader.domain()).isEqualTo("legratin.io");
    }

    @Test
    void readsFreelanceInformatiqueOffersPageAfterPage() throws Exception {
        FakeFetcher fetcher = new FakeFetcher()
            .resource(FreelanceInformatiqueReader.LIST_URL + 1, "freelance-informatique-list.html")
            .page(FreelanceInformatiqueReader.LIST_URL + 2, "<html><body><p>Aucune offre</p></body></html>");
        WorkDispoReaderTest.Batch batch = new WorkDispoReaderTest.Batch(Set.of());
        FreelanceInformatiqueReader reader = new FreelanceInformatiqueReader();

        reader.read(fetcher, batch);

        assertThat(fetcher.requests()).containsExactly(FreelanceInformatiqueReader.LIST_URL + 1, FreelanceInformatiqueReader.LIST_URL + 2);
        assertThat(batch.offers).extracting(ScrapedOffer::getExternalId).containsExactly("261019C005", "261019C006", "261018N001");
        ScrapedOffer fullstack = batch.offers.get(0);
        assertThat(fullstack.getUrl()).isEqualTo("https://www.freelance-informatique.fr/mission-developpeur-fullstack-sur-paris-261019C005");
        assertThat(fullstack.getPublishedAt()).isEqualTo(Instant.parse("2026-10-18T22:00:00Z"));
        assertThat(fullstack.getSkills()).containsExactly("Angular", ".NET");
        assertThat(fullstack.getDepartmentName()).isEqualTo("Paris");
        assertThat(fullstack.getCity()).isEqualTo("Paris");
        assertThat(fullstack.getStartDate()).isEqualTo(LocalDate.of(2026, 11, 2));
        assertThat(fullstack.getDurationMonths()).isEqualTo(8);
        assertThat(fullstack.getDescription()).startsWith("Nous recherchons un Développeur Fullstack");
        ScrapedOffer workplace = batch.offers.get(1);
        assertThat(workplace.getUrl()).endsWith("/mission-chef-de-projet-workplace-sur-st-denis-261019C006");
        assertThat(workplace.getDepartmentName()).isEqualTo("Seine-Saint-Denis");
        assertThat(workplace.getCity()).isEqualTo("Saint Denis");
        assertThat(workplace.getStartAsap()).isTrue();
        assertThat(workplace.getDurationMonths()).isEqualTo(22);
        ScrapedOffer sap = batch.offers.get(2);
        assertThat(sap.getRemoteText()).isEqualTo("Télétravail");
        assertThat(sap.getCity()).isNull();
        assertThat(sap.getStartDate()).isNull();
        assertThat(reader.site()).isEqualTo(OfferSite.FREELANCE_INFORMATIQUE);
        assertThat(reader.domain()).isEqualTo("freelance-informatique.fr");
    }

    @Test
    void readsBeyondSkillsFreelanceOffersFromTheirPageDatedBySitemap() throws Exception {
        String architect = BeyondSkillsItReader.LIST_URL + "/architecte-frontend-vuejs-freelance";
        String golang = BeyondSkillsItReader.LIST_URL + "/senior-backend-golang";
        FakeFetcher fetcher = new FakeFetcher()
            .resource(BeyondSkillsItReader.SITEMAP, "beyond-skills-sitemap.xml")
            .resource(BeyondSkillsItReader.LIST_URL, "beyond-skills-list.html")
            .resource(architect, "beyond-skills-offer.html")
            .page(golang, "<html><body><div class=\"offres_title\"><h1>Senior Backend Golang</h1></div></body></html>");
        WorkDispoReaderTest.Batch batch = new WorkDispoReaderTest.Batch(Set.of());
        BeyondSkillsItReader reader = new BeyondSkillsItReader();

        reader.read(fetcher, batch);

        // The CDI offer's page is never read.
        assertThat(fetcher.requests()).containsExactly(BeyondSkillsItReader.SITEMAP, BeyondSkillsItReader.LIST_URL, architect, golang);
        assertThat(batch.offers).extracting(ScrapedOffer::getExternalId).containsExactly("architecte-frontend-vuejs-freelance", "senior-backend-golang");
        ScrapedOffer offer = batch.offers.get(0);
        assertThat(offer.getTitle()).isEqualTo("Architecte Frontend Vue.js");
        assertThat(offer.getUrl()).isEqualTo(architect);
        assertThat(offer.getCity()).isEqualTo("Paris");
        assertThat(offer.getRemoteText()).isEqualTo("Remote");
        assertThat(offer.getRateText()).isEqualTo("600-650€/jour");
        assertThat(offer.getSkills()).containsExactly("Vue.js", "TypeScript");
        assertThat(offer.getDescription()).isEqualTo("🏢 L'entreprise\n\nUn éditeur SaaS en forte croissance.\n\n🎯 Le rôle\n\n• Définir l'architecture frontend");
        assertThat(offer.getPublishedAt()).isEqualTo(Instant.parse("2026-10-12T00:00:00Z"));
        assertThat(offer.isPublishedDayOnly()).isTrue();
        assertThat(offer.isFreelance()).isTrue();
        // A page that no longer says Freelance is set aside.
        ScrapedOffer bare = batch.offers.get(1);
        assertThat(bare.isFreelance()).isFalse();
        assertThat(bare.getPublishedAt()).isNull();
        assertThat(bare.getCity()).isNull();
        assertThat(bare.getRateText()).isNull();
        assertThat(reader.offer(new DetailPagesReader.Entry(golang, "x", null), Jsoup.parse("<p>Offre pourvue</p>"))).isNull();
        assertThat(reader.offerId(architect)).contains("architecte-frontend-vuejs-freelance");
        assertThat(reader.site()).isEqualTo(OfferSite.BEYOND_SKILLS_IT);
        assertThat(reader.domain()).isEqualTo("beyondskillsit.com");

        // Edge cases: card without id, duplicate URL, missing contract, non-numeric rate, non-freelance detail category
        org.jsoup.nodes.Document edgeList = Jsoup.parse(
            "<div class=\"job-item\"><a href=\"/offres-disponibles/\">Empty</a><span fs-cmsfilter-field=\"contrat\">Freelance</span></div>" +
                "<div class=\"job-item\"><a href=\"/offres-disponibles/ok-1\">Ok</a><span fs-cmsfilter-field=\"contrat\">Freelance</span></div>" +
                "<div class=\"job-item\"><a href=\"/offres-disponibles/ok-1\">Dup</a><span fs-cmsfilter-field=\"contrat\">Freelance</span></div>" +
                "<div class=\"job-item\"><a href=\"/offres-disponibles/no-cat\">NoCat</a></div>",
            BeyondSkillsItReader.LIST_URL);
        assertThat(reader.freelance(edgeList, java.util.Map.of())).extracting(DetailPagesReader.Entry::externalId).containsExactly("ok-1");

        org.jsoup.nodes.Document cdiDetail = Jsoup.parse(
            "<div class=\"offres_title\"><h1>Lead Java</h1></div>" +
                "<div class=\"offres_category\"><a class=\"jobs_category-link\">CDI</a></div>" +
                "<div class=\"offres_title-wrapper\"><div class=\"blogpost_details-wrapper\">TJM : À négocier</div></div>");
        ScrapedOffer cdiOffer = reader.offer(new DetailPagesReader.Entry(golang, "cdi", null), cdiDetail);
        assertThat(cdiOffer.getRateText()).isNull();
        assertThat(cdiOffer.isFreelance()).isFalse();
    }

    @Test
    void readsKoinoMissionsAndSetsClosedOnesAside() throws Exception {
        String missions = "https://www.koino.fr/missions/";
        FakeFetcher fetcher = new FakeFetcher()
            .resource(KoinoReader.SITEMAP, "koino-sitemap.xml")
            .resource(missions + "business-analyst-run-applicatif-erp-plm", "koino-mission-open.html")
            .resource(missions + "architecte-ia-multi-agents-azure", "koino-mission-closed.html");
        WorkDispoReaderTest.Batch batch = new WorkDispoReaderTest.Batch(Set.of("expert-ia-agentique-gemini-enterprise-gcp"));
        KoinoReader reader = new KoinoReader();

        reader.read(fetcher, batch);

        assertThat(fetcher.requests()).containsExactly(KoinoReader.SITEMAP, missions + "business-analyst-run-applicatif-erp-plm");
        assertThat(batch.offers).extracting(ScrapedOffer::getExternalId).containsExactly("business-analyst-run-applicatif-erp-plm");
        ScrapedOffer analyst = batch.offers.get(0);
        assertThat(analyst.isFreelance()).isTrue();
        assertThat(analyst.getTitle()).isEqualTo("Business Analyst RUN applicatif ERP/PLM");
        assertThat(analyst.getCity()).isEqualTo("Paris");
        assertThat(analyst.getRemoteText()).isEqualTo("Télétravail, Paris");
        assertThat(analyst.getRateText()).isEqualTo("Selon profil");
        // The summary, then the full description, not the short sections it repeats.
        assertThat(analyst.getDescription()).startsWith("Support N2/N3 d'une application métier en production")
            .contains("Description du client").contains("• Prendre en charge le support applicatif N2/N3")
            .contains("pas ouverte au télétravail complet").doesNotContain("• Assurer le support applicatif")
            .doesNotContain("Lire la description complète").doesNotContain("Postuler").doesNotContain("Data Engineer Azure Databricks");
        assertThat(analyst.getPublishedAt()).isEqualTo(Instant.parse("2026-11-11T23:00:00Z"));
        assertThat(analyst.isPublishedDayOnly()).isTrue();
        // A link to a closed mission, which the sitemap no longer lists.
        ScrapedOffer closed = reader.readOne(fetcher, missions + "architecte-ia-multi-agents-azure").orElseThrow();
        assertThat(closed.getExternalId()).isEqualTo("architecte-ia-multi-agents-azure");
        assertThat(closed.isFreelance()).isFalse();
        assertThat(closed.getTitle()).isEqualTo("Architecte IA multi-agents Azure");
        assertThat(closed.getRemoteText()).isEqualTo("Télétravail");
        assertThat(closed.getCity()).isNull();
        assertThat(closed.getDescription()).contains("Le client").contains("• Co-construire avec l'équipe IT interne");
        assertThat(closed.getPublishedAt()).isEqualTo(Instant.parse("2026-08-09T22:00:00Z"));
        // An open mission without the site's "Mission freelance" label is not taken.
        assertThat(reader.offer(new DetailPagesReader.Entry(missions + "chef", "chef", null),
            Jsoup.parse("<main data-mission-etat=\"ouverte\"><h1>Chef de projet</h1></main>")).isFreelance()).isFalse();
        assertThat(reader.offer(null, Jsoup.parse("<p>Page introuvable</p>"))).isNull();
        assertThat(reader.site()).isEqualTo(OfferSite.KOINO);
        assertThat(reader.domain()).isEqualTo("koino.fr");

        // Edge cases for KoinoReader & KatchMeReader
        FakeFetcher koinoEdge = new FakeFetcher()
            .page(KoinoReader.SITEMAP, "<urlset><url><loc>https://www.koino.fr/contact</loc></url></urlset>");
        assertThat(reader.entries(koinoEdge)).isEmpty();
        DetailPagesReader.Entry koinoEntry = new DetailPagesReader.Entry("https://www.koino.fr/missions/x", "x", null);
        assertThat(reader.offer(koinoEntry, Jsoup.parse("<div>no main</div>"))).isNull();
        assertThat(reader.offer(koinoEntry, Jsoup.parse("<main data-mission-etat=\"ouverte\"><p>no h1</p></main>"))).isNull();
        ScrapedOffer koinoCdi = reader.offer(koinoEntry, Jsoup.parse(
            "<main data-mission-etat=\"ouverte\"><h1>Lead</h1><span class=\"mi-sur\">CDI</span></main>"));
        assertThat(koinoCdi.isFreelance()).isFalse();
        assertThat(koinoCdi.getCity()).isNull();
        ScrapedOffer koinoNoLabel = reader.offer(koinoEntry, Jsoup.parse(
            "<main data-mission-etat=\"ouverte\"><h1>Lead</h1><div class=\"mi-tuile\"><dt>Lieu</dt><dd>Paris, , Télétravail</dd></div></main>"));
        assertThat(koinoNoLabel.isFreelance()).isFalse();
        assertThat(koinoNoLabel.getCity()).isEqualTo("Paris");

        KatchMeReader katchMe = new KatchMeReader();
        FakeFetcher katchEdge = new FakeFetcher().page(KatchMeReader.API,
            "[{\"class_list\":[\"type-contrat-freelance\"]},{\"link\":\"https://www.katchme.fr/other\",\"class_list\":[\"type-contrat-freelance\"]}]");
        assertThat(katchMe.entries(katchEdge)).isEmpty();
        ScrapedOffer katchNoContract = katchMe.offer(
            new DetailPagesReader.Entry("https://www.katchme.fr/offre/dev", "dev", null),
            Jsoup.parse("<span class=\"elementor-post-info__terms-list-item\">Before</span>" +
                "<div id=\"topbtn\"><h1 class=\"elementor-heading-title\">Dev</h1></div>" +
                "<span class=\"elementor-post-info__terms-list-item\">!!!</span>" +
                "<span class=\"elementor-post-info__terms-list-item\">Lyon</span>"));
        assertThat(katchNoContract.getCity()).isEqualTo("Lyon");
        assertThat(katchNoContract.isFreelance()).isFalse();
    }

    @Test
    void readsTheMissionsSixiemeHommeShowcases() throws Exception {
        String mission = "https://freelance.sixiemehomme.io/mission/";
        FakeFetcher fetcher = new FakeFetcher()
            .resource(SixiemeHommeReader.HOME_URL, "sixieme-home.html")
            .resource(mission + "5d62b7e4-1497-4d89-89e9-eed726c3e03f", "sixieme-mission.html");
        WorkDispoReaderTest.Batch batch = new WorkDispoReaderTest.Batch(Set.of());
        SixiemeHommeReader reader = new SixiemeHommeReader();

        reader.read(fetcher, batch);

        assertThat(batch.offers).extracting(ScrapedOffer::getExternalId)
            .containsExactly("5d62b7e4-1497-4d89-89e9-eed726c3e03f", "d19e75cd-4427-4e73-99b7-23798f4eb47e");

        // Edge cases: link without id skipped + non-ASAP start text leaves startAsap null
        FakeFetcher emptyIdHome = new FakeFetcher()
            .page(SixiemeHommeReader.HOME_URL, "<a href=\"https://freelance.sixiemehomme.io/mission/\">Empty</a>");
        assertThat(reader.entries(emptyIdHome)).isEmpty();
        ScrapedOffer plannedStart = reader.offer(new DetailPagesReader.Entry(mission + "abc", "abc", null), Jsoup.parse(
            "<div class=\"mission-details-header\"><h1>Lead</h1></div>" +
                "<div class=\"mission-row\"><span class=\"row-label\">Début</span><span class=\"row-value\">Septembre 2026</span></div>"));
        assertThat(plannedStart.getStartAsap()).isNull();
        ScrapedOffer risk = batch.offers.get(0);
        assertThat(risk.getTitle()).isEqualTo("Consultant risk management");
        assertThat(risk.getSkills()).containsExactly("Risque", "Gestion des risques");
        assertThat(risk.getStartAsap()).isTrue();
        assertThat(risk.getDurationMonths()).isEqualTo(6);
        assertThat(risk.getRateText()).isEqualTo("850€/jour");
        assertThat(risk.getCity()).isEqualTo("Paris");
        assertThat(risk.getRemoteText()).isEqualTo("Télétravail partiel");
        assertThat(risk.getDescription()).startsWith("Secteur de l'énergie").contains("• Registre des risques");
        assertThat(risk.getPublishedAt()).isNull();
        // The second showcased mission is gone (404): handed on as closed.
        assertThat(batch.offers.get(1).isFreelance()).isFalse();
        assertThat(reader.offer(null, Jsoup.parse("<p>Mission introuvable</p>"))).isNull();
        assertThat(reader.site()).isEqualTo(OfferSite.SIXIEME_HOMME);
        assertThat(reader.domain()).isEqualTo("sixiemehomme.io");
    }

    @Test
    void readsCastorNetworkMissionsWithTheirIconFacts() throws Exception {
        FakeFetcher fetcher = new FakeFetcher()
            .resource(CastorNetworkReader.LIST_URL + 1, "castor-list.html")
            .page(CastorNetworkReader.LIST_URL + 2, "<html><body><div class=\"availableMissions\">52 mission(s)</div></body></html>");
        WorkDispoReaderTest.Batch batch = new WorkDispoReaderTest.Batch(Set.of());
        CastorNetworkReader reader = new CastorNetworkReader();

        reader.read(fetcher, batch);

        assertThat(batch.offers).extracting(ScrapedOffer::getExternalId).containsExactly("3571", "3570");
        ScrapedOffer lead = batch.offers.get(0);
        assertThat(lead.getUrl()).isEqualTo("https://www.castor-network.com/fr/mission-freelance/3571/" +
            "developpement-de-a-a-z-d-un-projet-en-environnement-industriels-production");
        assertThat(lead.getTitle()).isEqualTo("Chef de Projet Industriel");
        assertThat(lead.getDescription()).startsWith("Développement de A à Z d'un projet en environnement industriels/production\n\n" +
            "Chef de Projet Industriel Freelance").contains("Piloter des projets industriels de bout en bout.");
        assertThat(lead.getCompany()).isEqualTo("ALTEN");
        assertThat(lead.getDurationMonths()).isEqualTo(6);
        assertThat(lead.getStartAsap()).isTrue();
        assertThat(lead.getCity()).isEqualTo("Auxerre");
        assertThat(lead.getSeniority()).isEqualTo(Seniority.CONFIRMED);
        assertThat(lead.getPublishedAt()).isEqualTo(Instant.parse("2026-10-11T22:00:00Z"));
        assertThat(lead.isPublishedDayOnly()).isTrue();
        assertThat(lead.isFreelance()).isTrue();
        ScrapedOffer embedded = batch.offers.get(1);
        assertThat(embedded.getStartDate()).isEqualTo(LocalDate.of(2026, 11, 2));
        assertThat(embedded.getStartAsap()).isNull();
        assertThat(embedded.getCompany()).isNull();
        assertThat(fetcher.requests()).containsExactly(CastorNetworkReader.LIST_URL + 1, CastorNetworkReader.LIST_URL + 2);
        assertThat(reader.site()).isEqualTo(OfferSite.CASTOR_NETWORK);
        assertThat(reader.domain()).isEqualTo("castor-network.com");
        assertThat(reader.offers(Jsoup.parse("<div class=\"missionListItem\"><a href=\"/fr/mission-freelance/9/x\"></a>" +
            "<div class=\"missionContainer-missionDescription\"><p>Publiée le 01/10/2026</p></div></div>"))).isEmpty();
    }

    @Test
    void readsOuiDeskMissionsAsTheyDescribeThemselves() throws Exception {
        String mission = "https://ouidesk.com/mission/Consultant-réseaux-et-sécurité-H-F-1196ae9a011ad6a2c1d91fdb23574712";
        // Its sitemap writes the quotes of a title as they are, which no URI may hold.
        String quoted = "https://ouidesk.com/mission/Développeur-Java-Angular-\"H-F\"-e53b18319b90bcf15c113b05d316ff7c";
        FakeFetcher fetcher = new FakeFetcher()
            .resource(OuiDeskReader.SITEMAP, "ouidesk-sitemap.xml")
            .resource(mission, "ouidesk-mission.html")
            .page(quoted, "<meta name=\"description\" content='Mission freelance de Développeur Java Angular \"H/F\" sur OuiDesk.'>" +
                "<h4 class=\"text-blue mb-4\"><!---->Développeur Java Angular \"H/F\"</h4>");
        WorkDispoReaderTest.Batch batch = new WorkDispoReaderTest.Batch(Set.of());
        OuiDeskReader reader = new OuiDeskReader();

        reader.read(fetcher, batch);

        // Only the mission pages: the talents' profiles and the search pages are left aside.
        assertThat(fetcher.requests()).containsExactly(OuiDeskReader.SITEMAP, mission, quoted);
        ScrapedOffer offer = batch.offers.get(0);
        assertThat(batch.offers).hasSize(2);
        assertThat(batch.offers.get(1)).extracting(ScrapedOffer::getExternalId, ScrapedOffer::getTitle, ScrapedOffer::isFreelance)
            .containsExactly("e53b18319b90bcf15c113b05d316ff7c", "Développeur Java Angular \"H/F\"", true);
        assertThat(offer.getExternalId()).isEqualTo("1196ae9a011ad6a2c1d91fdb23574712");
        assertThat(offer.getTitle()).isEqualTo("Consultant réseaux et sécurité H/F");
        assertThat(offer.getCity()).isEqualTo("Lille");
        assertThat(offer.getStartAsap()).isTrue();
        assertThat(offer.getDurationMonths()).isEqualTo(12);
        assertThat(offer.getRateText()).isEqualTo("550 €/jour");
        assertThat(offer.getDescription()).startsWith("Référence:\n\n20-AMOA-QO").contains("Intégré(e) au programme One Network")
            .contains("Déployer SD-WAN FortiGate.").doesNotContain("Rémunération").doesNotContain("SE CONNECTER");
        assertThat(offer.getPublishedAt()).isNull();
        assertThat(offer.isFreelance()).isTrue();
        // The same mission whatever its address's encoding.
        assertThat(reader.offerId("https://ouidesk.com/mission/Consultant-r%c3%a9seaux-et-s%c3%a9curit%c3%a9-H-F-1196ae9a011ad6a2c1d91fdb23574712/"))
            .contains("1196ae9a011ad6a2c1d91fdb23574712");
        assertThat(reader.offerId("https://ouidesk.com/profile/Geoffrey-28a01d2f8adc0a94e3f6e3db37b98406/")).isEmpty();
        assertThat(reader.offer(new DetailPagesReader.Entry(mission, "x", null), Jsoup.parse(
            "<meta name=\"description\" content=\"Poste en CDI\"><h4 class=\"text-blue\">Comptable</h4>")).isFreelance()).isFalse();
        assertThat(reader.offer(new DetailPagesReader.Entry(mission, "x", null), Jsoup.parse("<p>Mission introuvable</p>"))).isNull();
        // Cover missing meta, full-remote place, non-ASAP calendar, empty fact holder, and non-numeric / missing Rémunération sibling
        ScrapedOffer edgeOffer = reader.offer(new DetailPagesReader.Entry(mission, "x", null), Jsoup.parse(
            "<h4 class=\"text-blue\">Architecte</h4>" +
            "<div><svg class=\"feather-map-pin\"></svg>Full remote, France</div>" +
            "<div><svg class=\"feather-calendar\"></svg>Démarrage 01/11/2026 · 6 mois</div>" +
            "<section><h5>Projet</h5><p>Mission cloud</p>" +
            "<div><h5>Rémunération</h5><p>Selon profil</p></div>" +
            "<div><h5>Rémunération</h5></div></section>"));
        assertThat(edgeOffer.isFreelance()).isFalse();
        assertThat(edgeOffer.getRemoteText()).isEqualTo("Full remote");
        assertThat(edgeOffer.getStartAsap()).isNull();
        assertThat(edgeOffer.getDurationMonths()).isEqualTo(6);
        assertThat(edgeOffer.getRateText()).isNull();
        ScrapedOffer blankFact = reader.offer(new DetailPagesReader.Entry(mission, "x", null), Jsoup.parse(
            "<h4 class=\"text-blue\">Dev</h4><div><svg class=\"feather-map-pin\"></svg>   </div>"));
        assertThat(blankFact.getCity()).isNull();
        assertThat(reader.site()).isEqualTo(OfferSite.OUIDESK);
        assertThat(reader.domain()).isEqualTo("ouidesk.com");
    }

    @Test
    void readsCardsWithMissingParts() {
        assertThat(new LeGratinReader().offers(Jsoup.parse("<article><a href=\"/offer/6ad63054216c85828c5fe428\">Voir</a></article>" +
            "<article><h2>Mission</h2><a href=\"/offer/6ad63054216c85828c5fe429\">Voir</a></article>")))
            .singleElement().satisfies(offer -> {
                assertThat(offer.getRateText()).isNull();
                assertThat(offer.getCity()).isNull();
            });
        assertThat(new FreelanceInformatiqueReader().offers(Jsoup.parse("<div class=\"job-card-line\"><p>Sans titre</p></div>" +
            "<div class=\"job-card-line\"><h2 class=\"job-title\">Sans lien</h2></div>" +
            "<div class=\"job-card-line\"><h2 class=\"job-title\"><a href=\"https://ailleurs.example/mission-x-261019C001\">Ailleurs</a></h2></div>" +
            "<div class=\"job-card-line\"><h2 class=\"job-title\"><a href=\"/mission-x-261399C001\">Date impossible</a></h2>" +
            "<ul><li><i class=\"icon icon-calendar\"></i> janvier</li></ul></div>")))
            .singleElement().satisfies(offer -> {
                assertThat(offer.getPublishedAt()).isNull();
                assertThat(offer.getStartAsap()).isNull();
                assertThat(offer.getStartDate()).isNotNull();
            });
        ScrapedOffer bare = new SixiemeHommeReader().offer(null, Jsoup.parse("<div class=\"mission-details-header\"><h1>PMO</h1></div>" +
            "<div class=\"mission-row\"><span class=\"row-label\">Début :</span><span class=\"row-value\">Janvier</span></div>"));
        assertThat(bare.getStartAsap()).isNull();
        assertThat(bare.getRemoteText()).isNull();
        assertThat(bare.getDescription()).isNull();
    }

    @Test
    void stopsListPagesWhenTheBatchHasEnough() throws Exception {
        FakeFetcher fetcher = new FakeFetcher().resource(FreelanceInformatiqueReader.LIST_URL + 1, "freelance-informatique-list.html");

        new FreelanceInformatiqueReader().read(fetcher, offers -> false);

        assertThat(fetcher.requests()).hasSize(1);
    }
}
