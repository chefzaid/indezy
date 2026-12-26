package dev.swirlit.indezy.scraping.reader;

import dev.swirlit.indezy.scraping.FakeFetcher;
import dev.swirlit.indezy.scraping.ScrapedOffer;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class Batch27bReadersBranchTest {

    @Test
    void coversSingleMissedBranchesAcrossNineSiteReaders() throws Exception {
        // 1. CherryPickReader: missing meta.last_page stops on empty page 2
        FakeFetcher cpFetcher = new FakeFetcher() {
            @Override
            public String postJson(String url, String body) {
                return body.contains("\"page\":1") ? "{\"data\":[{\"id\":\"cp1\",\"status\":\"published\",\"name\":\"Java\"}],\"meta\":{}}" :
                    "{\"data\":[],\"meta\":{}}";
            }
        };
        List<ScrapedOffer> cpOffers = new ArrayList<>();
        new CherryPickReader().read(cpFetcher, page -> cpOffers.addAll(page));
        assertThat(cpOffers).hasSize(1);

        // 2. EasyPartnerReader: JobPosting without .ep-job-content skips override
        String epHtml = "<script type=\"application/ld+json\">{\"@type\":\"JobPosting\",\"title\":\"Dev\",\"employmentType\":\"CONTRACTOR\"}</script>";
        assertThat(new EasyPartnerReader().offer(null, Jsoup.parse(epHtml)).getTitle()).isEqualTo("Dev");

        // 3. FreelanceInformatiqueReader: icon-map containing "Télétravail" sets remoteText
        String fiHtml = "<div class=\"job-card-line\"><h2 class=\"job-title\"><a href=\"/mission-java-261110A001\">Java</a></h2>" +
            "<ul><li><i class=\"icon icon-map\"></i>Full remote</li></ul></div>";
        List<ScrapedOffer> fiOffers = new FreelanceInformatiqueReader().offers(Jsoup.parse(fiHtml));
        assertThat(fiOffers).singleElement().satisfies(o -> assertThat(o.getRemoteText()).isEqualTo("Full remote"));

        // 4. KoinoReader: page without lieu fact (place == null)
        String koinoHtml = "<main data-mission-etat=\"open\"><h1>Lead</h1><span class=\"mi-sur\">Freelance</span></main>";
        assertThat(new KoinoReader().offer(new DetailPagesReader.Entry("https://www.koino.fr/missions/lead", "lead", null),
            Jsoup.parse(koinoHtml)).getCity()).isNull();

        // 5. SixiemeHommeReader: non-ASAP debut fact (startAsap == null)
        String shHtml = "<div class=\"mission-details-header\"><h1>Arch</h1></div>" +
            "<div class=\"mission-row\"><span class=\"row-label\">Début</span><span class=\"row-value\">Janvier 2027</span></div>";
        assertThat(new SixiemeHommeReader().offer(null, Jsoup.parse(shHtml)).getStartAsap()).isNull();

        // 6. WorkDispoReader: JobPosting without demarrage fact (start == null)
        assertThat(new WorkDispoReader().offer(null, Jsoup.parse(epHtml)).getStartAsap()).isNull();

        // 7. MindquestReader: JobPosting with maxValue only (rateMin == null, rateMax != null)
        String mqHtml = "<script type=\"application/ld+json\">{\"@type\":\"JobPosting\",\"title\":\"Dev\",\"employmentType\":\"CONTRACTOR\"," +
            "\"baseSalary\":{\"value\":{\"unitText\":\"DAY\",\"maxValue\":700}}}</script>" +
            "<div><span>à partir de 3 nov</span></div><div><span>750 €/jour</span></div>";
        ScrapedOffer mq = new MindquestReader().offer(null, Jsoup.parse(mqHtml));
        assertThat(mq.getRateMax()).isEqualTo(700);
        assertThat(mq.getRateText()).isNull();
    }
}
