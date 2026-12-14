package dev.swirlit.indezy.scraping.reader;

import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.scraping.FakeFetcher;
import dev.swirlit.indezy.scraping.OfferBatch;
import dev.swirlit.indezy.scraping.ScrapedOffer;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Tests the six fixed-price (forfait) project board readers and the budget parser. */
class ForfaitSitesReaderTest {

    @Test
    void parsesFixedPriceBudgetRangesAndBounds() {
        assertThat(ForfaitBudget.parse("Budget : 1 000 € à 10 000 €")).isEqualTo(new ForfaitBudget.Range(1000, 10000));
        assertThat(ForfaitBudget.parse("Moins de 500 €")).isEqualTo(new ForfaitBudget.Range(null, 500));
        assertThat(ForfaitBudget.parse("Plus de 10 000 €")).isEqualTo(new ForfaitBudget.Range(10000, null));
        assertThat(ForfaitBudget.parse("300 à 1 000 €")).isEqualTo(new ForfaitBudget.Range(300, 1000));
        assertThat(ForfaitBudget.parse("Budget estimé : 4 500 €")).isEqualTo(new ForfaitBudget.Range(4500, 4500));
        assertThat(ForfaitBudget.parse("Sans indication")).isEqualTo(ForfaitBudget.Range.NONE);
    }

    @Test
    void readsCodeurRssCategoryFeedsDeduplicatingProjectsAcrossCategories() throws Exception {
        String rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <item>
                <title>Développement application Spring Boot</title>
                <link>https://www.codeur.com/projects/421001-developpement-spring</link>
                <guid>https://www.codeur.com/projects/421001-developpement-spring</guid>
                <pubDate>Sat, 12 Dec 2026 09:30:00 +0100</pubDate>
                <category>Java</category>
                <category>Spring Boot</category>
                <description><![CDATA[<p>Création d'un portail client.</p><p>Budget : 1 000 € à 10 000 €</p>]]></description>
              </item>
              <item>
                <title>Petit correctif CSS</title>
                <link>https://www.codeur.com/projects/421002-correctif-css</link>
                <guid>421002</guid>
                <description><![CDATA[Budget : Moins de 500 €]]></description>
              </item>
            </channel></rss>
            """;
        FakeFetcher fetcher = new FakeFetcher();
        for (String feed : CodeurReader.FEEDS) {
            fetcher.page(feed, feed.endsWith("developpement.rss") || feed.endsWith("web.rss") ? rss : "<rss><channel/></rss>");
        }
        List<ScrapedOffer> collected = new ArrayList<>();
        OfferBatch batch = offers -> {
            collected.addAll(offers);
            return true;
        };

        CodeurReader reader = new CodeurReader();
        reader.read(fetcher, batch);

        assertThat(reader.site()).isEqualTo(OfferSite.CODEUR);
        assertThat(reader.domain()).isEqualTo("codeur.com");
        assertThat(collected).hasSize(2);
        assertThat(collected.get(0)).satisfies(offer -> {
            assertThat(offer.getExternalId()).isEqualTo("421001");
            assertThat(offer.getPricingKind()).isEqualTo(OfferPricingKind.FORFAIT);
            assertThat(offer.getBudgetMin()).isEqualTo(1000);
            assertThat(offer.getBudgetMax()).isEqualTo(10000);
            assertThat(offer.getBudgetCurrency()).isEqualTo("EUR");
            assertThat(offer.getSkills()).containsExactly("Java", "Spring Boot");
            assertThat(offer.getWorkMode()).isEqualTo(WorkMode.REMOTE);
            assertThat(offer.getPublishedAt()).isEqualTo(Instant.parse("2026-12-12T08:30:00Z"));
        });
        assertThat(collected.get(1).getBudgetMax()).isEqualTo(500);
    }

    @Test
    void readsProgOnlineTaggingFixedPriceAndDailyRateAccurately() throws Exception {
        String html = """
            <html><body>
              <article class="project-card">
                <a href="/projets/refonte-site-institutionnel-123">Refonte site institutionnel</a>
                <p>Budget : 5 000 € à 15 000 € · Publié il y a 2 jours</p>
                <span class="tag">PHP</span><span class="tag">Symfony</span>
              </article>
              <article class="project-card">
                <a href="/projets/lead-java-regie-456">Lead Java en régie</a>
                <p>TJM 650 € / jour · Publié il y a 1 jour</p>
              </article>
            </body></html>
            """;
        FakeFetcher fetcher = new FakeFetcher()
            .page(ProgOnlineReader.LIST_URL + 1, html)
            .page(ProgOnlineReader.LIST_URL + 2, "<html><body></body></html>");
        List<ScrapedOffer> collected = new ArrayList<>();

        ProgOnlineReader reader = new ProgOnlineReader();
        reader.read(fetcher, offers -> {
            collected.addAll(offers);
            return true;
        });

        assertThat(reader.site()).isEqualTo(OfferSite.PROGONLINE);
        assertThat(collected).hasSize(2);
        assertThat(collected.get(0)).satisfies(forfait -> {
            assertThat(forfait.getPricingKind()).isEqualTo(OfferPricingKind.FORFAIT);
            assertThat(forfait.getBudgetMin()).isEqualTo(5000);
            assertThat(forfait.getBudgetMax()).isEqualTo(15000);
            assertThat(forfait.getSkills()).containsExactly("PHP", "Symfony");
            assertThat(forfait.getPublishedAt()).isNotNull();
        });
        assertThat(collected.get(1)).satisfies(regie -> {
            assertThat(regie.getPricingKind()).isEqualTo(OfferPricingKind.REGIE);
            assertThat(regie.getRateMin()).isEqualTo(650);
            assertThat(regie.getRateMax()).isEqualTo(650);
        });
    }

    @Test
    void readsGraphisteFixedPriceDesignBriefs() throws Exception {
        String html = """
            <html><body>
              <article class="project">
                <a href="/projects/88912-maquette-figma">Maquette Figma application SaaS</a>
                <time datetime="2026-12-11T14:00:00Z">11 décembre</time>
                <p>Budget estimé : 1 000 à 3 000 €</p>
                <span class="tag">UI/UX</span><span class="tag">Figma</span>
              </article>
            </body></html>
            """;
        FakeFetcher fetcher = new FakeFetcher()
            .page(GraphisteReader.LIST_URL + 1, html)
            .page(GraphisteReader.LIST_URL + 2, "<html><body></body></html>");
        List<ScrapedOffer> collected = new ArrayList<>();

        GraphisteReader reader = new GraphisteReader();
        reader.read(fetcher, offers -> {
            collected.addAll(offers);
            return true;
        });

        assertThat(reader.site()).isEqualTo(OfferSite.GRAPHISTE);
        assertThat(collected).singleElement().satisfies(offer -> {
            assertThat(offer.getExternalId()).isEqualTo("88912");
            assertThat(offer.getPricingKind()).isEqualTo(OfferPricingKind.FORFAIT);
            assertThat(offer.getBudgetMin()).isEqualTo(1000);
            assertThat(offer.getBudgetMax()).isEqualTo(3000);
            assertThat(offer.getSkills()).containsExactly("UI/UX", "Figma");
            assertThat(offer.getPublishedAt()).isEqualTo(Instant.parse("2026-12-11T14:00:00Z"));
        });
    }

    @Test
    void readsFreelancerComFixedPriceJsonApi() throws Exception {
        String json = """
            {
              "result": {
                "projects": [
                  {
                    "id": 38900112,
                    "title": "API Node.js et React",
                    "seo_url": "nodejs/api-nodejs-et-react",
                    "preview_description": "Création d'une API REST sécurisée.",
                    "budget": { "minimum": 1500.0, "maximum": 3000.0 },
                    "currency": { "code": "EUR" },
                    "time_submitted": 1765530000,
                    "jobs": [{ "name": "Node.js" }, { "name": "React" }]
                  }
                ]
              }
            }
            """;
        FakeFetcher fetcher = new FakeFetcher().page(FreelancerComReader.API + 0, json);
        List<ScrapedOffer> collected = new ArrayList<>();

        FreelancerComReader reader = new FreelancerComReader();
        reader.read(fetcher, offers -> {
            collected.addAll(offers);
            return true;
        });

        assertThat(reader.site()).isEqualTo(OfferSite.FREELANCER_COM);
        assertThat(collected).singleElement().satisfies(offer -> {
            assertThat(offer.getExternalId()).isEqualTo("38900112");
            assertThat(offer.getUrl()).isEqualTo("https://www.freelancer.com/projects/nodejs/api-nodejs-et-react");
            assertThat(offer.getPricingKind()).isEqualTo(OfferPricingKind.FORFAIT);
            assertThat(offer.getBudgetMin()).isEqualTo(1500);
            assertThat(offer.getBudgetMax()).isEqualTo(3000);
            assertThat(offer.getBudgetCurrency()).isEqualTo("EUR");
            assertThat(offer.getSkills()).containsExactly("Node.js", "React");
            assertThat(offer.getPublishedAt()).isEqualTo(Instant.ofEpochSecond(1765530000L));
        });
    }

    @Test
    void readsFreelancermapEuropeanProjectListings() throws Exception {
        String html = """
            <html><body>
              <div class="project-container">
                <a href="/project/cloud-migration-771">Cloud Kubernetes Migration</a>
                <span class="company">EuroTech GmbH</span>
                <span class="city">Remote</span>
                <span class="created-date">12.12.2026</span>
                <p>Fixed project budget: 8 000 € à 12 000 €</p>
                <span class="keyword">Kubernetes</span><span class="keyword">Terraform</span>
              </div>
            </body></html>
            """;
        FakeFetcher fetcher = new FakeFetcher()
            .page(FreelancermapReader.LIST_URL + 1, html)
            .page(FreelancermapReader.LIST_URL + 2, "<html><body></body></html>");
        List<ScrapedOffer> collected = new ArrayList<>();

        FreelancermapReader reader = new FreelancermapReader();
        reader.read(fetcher, offers -> {
            collected.addAll(offers);
            return true;
        });

        assertThat(reader.site()).isEqualTo(OfferSite.FREELANCERMAP);
        assertThat(collected).singleElement().satisfies(offer -> {
            assertThat(offer.getExternalId()).isEqualTo("cloud-migration-771");
            assertThat(offer.getCompany()).isEqualTo("EuroTech GmbH");
            assertThat(offer.getPricingKind()).isEqualTo(OfferPricingKind.FORFAIT);
            assertThat(offer.getBudgetMin()).isEqualTo(8000);
            assertThat(offer.getBudgetMax()).isEqualTo(12000);
            assertThat(offer.getSkills()).containsExactly("Kubernetes", "Terraform");
            assertThat(offer.getPublishedAt()).isEqualTo(Instant.parse("2026-12-12T00:00:00Z"));
        });
    }

    @Test
    void readsBoampOpenDataSoftItMapaTenders() throws Exception {
        String json = """
            {
              "results": [
                {
                  "idweb": "26-142010",
                  "objet": "Refonte du portail web informatique et hébergement cloud",
                  "nomacheteur": "Ville de Nantes",
                  "code_departement": ["44"],
                  "nature_libelle": "Avis de marché",
                  "procedure_libelle": "Procédure adaptée",
                  "dateparution": "2026-12-10",
                  "datelimitereponse": "2027-01-15T12:00:00Z",
                  "url_avis": "https://www.boamp.fr/avis/detail/26-142010"
                }
              ]
            }
            """;
        FakeFetcher fetcher = new FakeFetcher().page(BoampItTendersReader.API + 0, json);
        List<ScrapedOffer> collected = new ArrayList<>();

        BoampItTendersReader reader = new BoampItTendersReader();
        reader.read(fetcher, offers -> {
            collected.addAll(offers);
            return true;
        });

        assertThat(reader.site()).isEqualTo(OfferSite.BOAMP);
        assertThat(reader.domain()).isEqualTo("boamp.fr");
        assertThat(reader.apiDomain()).contains("opendatasoft.com");
        assertThat(collected).singleElement().satisfies(offer -> {
            assertThat(offer.getExternalId()).isEqualTo("26-142010");
            assertThat(offer.getUrl()).isEqualTo("https://www.boamp.fr/avis/detail/26-142010");
            assertThat(offer.getCompany()).isEqualTo("Ville de Nantes");
            assertThat(offer.getDepartmentName()).isEqualTo("44");
            assertThat(offer.getPricingKind()).isEqualTo(OfferPricingKind.FORFAIT);
            assertThat(offer.getExpiresAt()).isEqualTo(Instant.parse("2027-01-15T12:00:00Z"));
            assertThat(offer.getDescription()).contains("Avis de marché", "Procédure adaptée");
        });
    }
}
