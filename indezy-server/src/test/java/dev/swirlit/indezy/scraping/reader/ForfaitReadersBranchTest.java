package dev.swirlit.indezy.scraping.reader;

import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.scraping.OfferBatch;
import dev.swirlit.indezy.scraping.PageFetcher;
import dev.swirlit.indezy.scraping.ScrapedOffer;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ForfaitReadersBranchTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static PageFetcher returning(String body) {
        return new PageFetcher() {
            @Override
            public String get(String url) {
                return body;
            }

            @Override
            public String postJson(String url, String json) {
                return body;
            }
        };
    }

    @Test
    void progOnlineCoversAllCardSelectorsDatesRatesAndDuplicates() {
        ProgOnlineReader reader = new ProgOnlineReader();
        assertThat(reader.site()).isEqualTo(OfferSite.PROGONLINE);
        assertThat(reader.domain()).isEqualTo("progonline.com");
        assertThat(reader.pageUrl(2)).endsWith("page=2");

        String html = """
            <html><body>
              <a href="/projets/">no-slug</a>
              <a href="/projets/c">category-link</a>
              <article>
                <a href="https://www.progonline.com/projets/p1">Mission Java</a>
                <p>TJM 650 € / jour · il y a 3 jours</p>
                <span class="tag">Java</span><span class="skill">   </span>
                <span class="badge">this-skill-name-is-way-longer-than-forty-characters-limit</span>
              </article>
              <a href="https://www.progonline.com/projets/p1">Duplicate slug</a>
              <div class="project-card">
                <a href="https://www.progonline.com/projets/p2">   </a>
              </div>
              <ul><li class="item">
                <a href="https://www.progonline.com/projets/p3">Site Vitrine</a>
                <p>Forfait 8000 € · 12/10/2026</p>
              </li></ul>
              <div class="project">
                <a href="https://www.progonline.com/projets/p4">App Mobile</a>
                <p>Sans date ni budget</p>
              </div>
              <div><a href="https://www.progonline.com/projets/p5">Fallback Parent</a></div>
              <article>
                <a href="https://www.progonline.com/projets/p6">Max Rate Only</a>
                <p>Jusqu'à 650 € / jour</p>
              </article>
            </body></html>
            """;
        List<ScrapedOffer> offers = reader.offers(Jsoup.parse(html, "https://www.progonline.com"));
        assertThat(offers).hasSize(5);
        assertThat(offers.get(0).getPricingKind()).isEqualTo(OfferPricingKind.REGIE);
        assertThat(offers.get(0).getSkills()).containsExactly("Java");
        assertThat(offers.get(0).getPublishedAt()).isNotNull();
        assertThat(offers.get(1).getPricingKind()).isEqualTo(OfferPricingKind.FORFAIT);
        assertThat(offers.get(2).getPublishedAt()).isNull();
        assertThat(offers.get(4).getPricingKind()).isEqualTo(OfferPricingKind.REGIE);
        assertThat(offers.get(4).getRateMin()).isNull();
        assertThat(offers.get(4).getRateMax()).isEqualTo(650);
    }

    @Test
    void freelancermapCoversAllCardSelectorsDatesAndRates() {
        FreelancermapReader reader = new FreelancermapReader();
        assertThat(reader.site()).isEqualTo(OfferSite.FREELANCERMAP);
        assertThat(reader.domain()).isEqualTo("freelancermap.com");
        assertThat(reader.pageUrl(3)).endsWith("pagenr=3");

        String html = """
            <html><body>
              <a href="/project/">no-id</a>
              <article>
                <a href="https://www.freelancermap.com/project/id1">   </a>
              </article>
              <article>
                <a href="https://www.freelancermap.com/project/id2">Java Lead</a>
                <span class="company">Acme GmbH</span>
                <span class="city">Berlin</span>
                <time>15.10.2026</time>
                <span class="keyword">Java</span><span class="skill"> </span>
                <span class="badge">this-skill-name-is-way-longer-than-forty-characters-limit</span>
                <p>700 € / jour</p>
              </article>
              <article>
                <a href="https://www.freelancermap.com/project/id2">Duplicate</a>
              </article>
              <li>
                <a href="https://www.freelancermap.com/project/id3">ISO Date Project</a>
                <span class="company">   </span>
                <span class="created-date">2026-10-16</span>
                <p>Budget 8000 €</p>
              </li>
              <div class="project-container">
                <a href="https://www.freelancermap.com/project/id4">Bad Date</a>
                <span data-date="not-a-date">not-a-date</span>
              </div>
              <div class="project-card">
                <a href="https://www.freelancermap.com/project/id5">Blank Date</a>
                <span data-date="   ">   </span>
              </div>
              <div><a href="https://www.freelancermap.com/project/id6">Parent Fallback</a></div>
              <article>
                <a href="https://www.freelancermap.com/project/id7">Max Rate Only</a>
                <p>Jusqu'à 700 € / jour</p>
              </article>
            </body></html>
            """;
        List<ScrapedOffer> offers = reader.offers(Jsoup.parse(html, "https://www.freelancermap.com"));
        assertThat(offers).hasSize(6);
        assertThat(offers.get(0).getPricingKind()).isEqualTo(OfferPricingKind.REGIE);
        assertThat(offers.get(0).getCompany()).isEqualTo("Acme GmbH");
        assertThat(offers.get(1).getPublishedAt()).isNotNull();
        assertThat(offers.get(2).getPublishedAt()).isNull();
        assertThat(offers.get(5).getPricingKind()).isEqualTo(OfferPricingKind.REGIE);
        assertThat(offers.get(5).getRateMin()).isNull();
        assertThat(offers.get(5).getRateMax()).isEqualTo(700);
    }

    @Test
    void graphisteCoversAllCardSelectorsAndDateFallbacks() {
        GraphisteReader reader = new GraphisteReader();
        assertThat(reader.site()).isEqualTo(OfferSite.GRAPHISTE);
        assertThat(reader.domain()).isEqualTo("graphiste.com");
        assertThat(reader.pageUrl(1)).endsWith("page=1");

        String html = """
            <html><body>
              <a href="/projects/not-digits">Skip</a>
              <article><a href="https://graphiste.com/projects/10">   </a></article>
              <article>
                <a href="https://graphiste.com/projects/11">Refonte UI</a>
                <time datetime="2026-10-15T10:00:00Z">15 oct</time>
                <span class="category">UI</span><span class="tag"> </span>
                <span class="badge">this-skill-name-is-way-longer-than-forty-characters-limit</span>
                <p>Budget 3000 €</p>
              </article>
              <article><a href="https://graphiste.com/projects/11">Duplicate</a></article>
              <li>
                <a href="https://graphiste.com/projects/12">Logo</a>
                <time datetime="bad-iso">12 octobre 2026</time>
                <p>Publié le 12 octobre 2026</p>
              </li>
              <div class="project">
                <a href="https://graphiste.com/projects/13">Blank time</a>
                <time datetime="   "></time>
              </div>
              <div><a href="https://graphiste.com/projects/14">Fallback parent</a></div>
            </body></html>
            """;
        List<ScrapedOffer> offers = reader.offers(Jsoup.parse(html, "https://graphiste.com"));
        assertThat(offers).hasSize(4);
        assertThat(offers.get(0).isPublishedDayOnly()).isFalse();
        assertThat(offers.get(1).getPublishedAt()).isNotNull();
        assertThat(offers.get(2).getPublishedAt()).isNull();
    }

    @Test
    void boampFreelancerComAndCodeurCoverPaginationAndFieldFallbacks() throws Exception {
        BoampItTendersReader boamp = new BoampItTendersReader();
        assertThat(boamp.site()).isEqualTo(OfferSite.BOAMP);
        assertThat(boamp.domain()).isEqualTo("boamp.fr");
        assertThat(boamp.apiDomain()).contains("opendatasoft.com");

        assertThat(BoampItTendersReader.offer(MAPPER.readTree("{\"idweb\":\"1\"}"))).isNull();
        assertThat(BoampItTendersReader.offer(MAPPER.readTree("{\"objet\":\"Only title\"}"))).isNull();
        ScrapedOffer fullBoamp = BoampItTendersReader.offer(MAPPER.readTree("""
            {"idweb":"26-100","objet":"Développement logiciel 25000 €","url_avis":"https://boamp.fr/a",
             "nomacheteur":"Ville de Paris","code_departement":["75","92"],
             "dateparution":"2026-10-01","datelimitereponse":"2026-11-01T12:00:00Z",
             "nature_libelle":"Avis","procedure_libelle":"MAPA"}
            """));
        assertThat(fullBoamp.getUrl()).isEqualTo("https://boamp.fr/a");
        assertThat(fullBoamp.getDepartmentName()).isEqualTo("75");
        assertThat(fullBoamp.getExpiresAt()).isNotNull();
        ScrapedOffer minimalBoamp = BoampItTendersReader.offer(MAPPER.readTree("""
            {"idweb":"26-101","objet":"Cloud","code_departement":"69","datelimitereponse":"2026-11-15",
             "procedure_libelle":"Adaptée"}
            """));
        assertThat(minimalBoamp.getUrl()).contains("26-101");
        assertThat(minimalBoamp.getExpiresAt()).isNotNull();
        ScrapedOffer emptyDeptBoamp = BoampItTendersReader.offer(MAPPER.readTree("""
            {"idweb":"26-102","objet":"Web","code_departement":[]}
            """));
        assertThat(emptyDeptBoamp.getDepartmentName()).isNull();

        List<ScrapedOffer> collected = new ArrayList<>();
        OfferBatch stopAfterOne = batch -> {
            collected.addAll(batch);
            return false;
        };
        boamp.read(returning("{\"results\":[]}"), stopAfterOne);
        boamp.read(returning("{\"results\":[{\"objet\":\"missing-id\"}]}"), stopAfterOne);
        boamp.read(returning("{\"results\":[{\"idweb\":\"1\",\"objet\":\"Test\"}]}"), stopAfterOne);
        assertThat(collected).hasSize(1);

        FreelancerComReader fl = new FreelancerComReader();
        assertThat(fl.site()).isEqualTo(OfferSite.FREELANCER_COM);
        assertThat(fl.domain()).isEqualTo("freelancer.com");
        assertThat(FreelancerComReader.offer(MAPPER.readTree("{\"id\":1}"))).isNull();
        assertThat(FreelancerComReader.offer(MAPPER.readTree("{\"title\":\"NoId\"}"))).isNull();
        ScrapedOffer flOffer = FreelancerComReader.offer(MAPPER.readTree("""
            {"id":42,"title":"API","seo_url":"/java/api","preview_description":"Preview text",
             "budget":{"minimum":500,"maximum":1500},"currency":{"code":"USD"},"time_submitted":1700000000,
             "jobs":[{"name":"Java"}]}
            """));
        assertThat(flOffer.getBudgetCurrency()).isEqualTo("USD");
        assertThat(flOffer.getDescription()).isEqualTo("Preview text");
        ScrapedOffer flMin = FreelancerComReader.offer(MAPPER.readTree("{\"id\":43,\"title\":\"Minimal\",\"description\":\"Desc\"}"));
        assertThat(flMin.getBudgetCurrency()).isEqualTo("EUR");
        assertThat(flMin.getPublishedAt()).isNull();
        fl.read(returning("{\"result\":{}}"), stopAfterOne);
        fl.read(returning("{\"result\":{\"projects\":[]}}"), stopAfterOne);
        fl.read(returning("{\"result\":{\"projects\":[{\"id\":1}]}}"), stopAfterOne);
        fl.read(returning("{\"result\":{\"projects\":[{\"id\":99,\"title\":\"Build\"}]}}"), stopAfterOne);
        // Full page of 100 items advances to next offset
        StringBuilder fullPage = new StringBuilder("{\"result\":{\"projects\":[");
        for (int i = 0; i < 100; i++) {
            if (i > 0) {
                fullPage.append(',');
            }
            fullPage.append("{\"id\":").append(i + 1).append(",\"title\":\"P").append(i).append("\"}");
        }
        fullPage.append("]}}");
        List<ScrapedOffer> paged = new ArrayList<>();
        fl.read(new PageFetcher() {
            @Override
            public String get(String url) {
                return url.endsWith("offset=0") ? fullPage.toString() : "{\"result\":{\"projects\":[]}}";
            }

            @Override
            public String postJson(String url, String json) {
                return "";
            }
        }, batch -> {
            paged.addAll(batch);
            return true;
        });
        assertThat(paged).hasSize(100);

        CodeurReader codeur = new CodeurReader();
        assertThat(codeur.site()).isEqualTo(OfferSite.CODEUR);
        assertThat(codeur.domain()).isEqualTo("codeur.com");
        String rss = """
            <rss><channel>
              <item><title>Missing link</title></item>
              <item><link>https://www.codeur.com/projects/500-app</link><title>   </title></item>
              <item>
                <link>https://www.codeur.com/projects/500-app</link>
                <guid>guid-500</guid>
                <title>App Java</title>
                <description>Budget : 2000 € - 5000 €</description>
                <category>Java</category><category>  </category>
                <pubDate>Tue, 15 Oct 2026 10:00:00 +0200</pubDate>
              </item>
              <item>
                <link>https://www.codeur.com/projects/500-app</link>
                <title>Duplicate</title>
              </item>
              <item>
                <link>https://www.codeur.com/other</link>
                <guid>https://www.codeur.com/projects/501-guid</guid>
                <title>Guid ID</title>
                <pubDate>invalid-date</pubDate>
              </item>
              <item>
                <link>https://www.codeur.com/plain</link>
                <title>Fallback ID</title>
                <description>Refonte site vitrine</description>
              </item>
              <item>
                <link>https://www.codeur.com/plain2</link>
                <guid>custom-guid-2</guid>
                <title>Fallback Guid</title>
              </item>
            </channel></rss>
            """;
        Set<String> seen = new LinkedHashSet<>();
        List<ScrapedOffer> rssOffers = CodeurReader.parseFeed(rss, "https://www.codeur.com", seen);
        assertThat(rssOffers).hasSize(4);
        assertThat(rssOffers.get(0).getBudgetMin()).isEqualTo(2000);
        assertThat(rssOffers.get(1).getExternalId()).isEqualTo("501");
        assertThat(rssOffers.get(1).getPublishedAt()).isNull();
        assertThat(rssOffers.get(2).getExternalId()).isEqualTo("https://www.codeur.com/plain");
        assertThat(rssOffers.get(3).getExternalId()).isEqualTo("custom-guid-2");
        codeur.read(returning(rss), batch -> false);
    }
}
