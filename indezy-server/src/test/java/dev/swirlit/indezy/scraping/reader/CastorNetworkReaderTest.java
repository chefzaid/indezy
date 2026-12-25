package dev.swirlit.indezy.scraping.reader;

import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.scraping.ScrapedOffer;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CastorNetworkReaderTest {

    private final CastorNetworkReader reader = new CastorNetworkReader();

    @Test
    void parsesCompleteSparseAndMalformedCastorCardsAndAllIconFacts() {
        assertThat(reader.site()).isEqualTo(OfferSite.CASTOR_NETWORK);
        assertThat(reader.domain()).isEqualTo("castor-network.com");
        assertThat(reader.pageUrl(2)).endsWith("?page=2");

        String html = """
            <html><body>
              <div class="missionListItem">
                <a href="/fr/mission-freelance/3571/lead-java">Voir</a>
                <div class="missionContainer-missionDescription">
                  <p>Publiée le 12/10/2026</p>
                  <p>Headline Java</p>
                  <p>Architecte Java</p>
                </div>
                <div class="line-clamp">Description détaillée</div>
                <div class="missionContainer-missionInfo"><i class="icon-etps"></i><p>Alten</p></div>
                <div class="missionContainer-missionInfo"><i class="icon-attente"></i><p>+ de 6 mois</p></div>
                <div class="missionContainer-missionInfo"><i class="icon-date"></i><p>Dès que possible</p></div>
                <div class="missionContainer-missionInfo"><i class="icon-map_pointer"></i><p>Paris</p></div>
                <div class="missionContainer-missionInfo"><i class="icon-xp"></i><p>Senior 8 ans</p></div>
                <div class="missionContainer-missionInfo"><i class="icon-other"></i><p>Ignored</p></div>
                <div class="missionContainer-missionInfo"><i class="icon-etps"></i><p>   </p></div>
                <div class="missionContainer-missionInfo"><p>No icon</p></div>
                <div class="missionContainer-missionInfo"><i class="icon-etps"></i></div>
              </div>
              <div class="missionListItem">
                <a href="/fr/mission-freelance/3572/dated">Voir</a>
                <div class="missionContainer-missionDescription">
                  <p>Publiée le 12/10/2026</p>
                  <p>Fallback Headline</p>
                  <p>   </p>
                </div>
                <div class="missionContainer-missionInfo"><i class="icon-date"></i><p>01/11/2026</p></div>
              </div>
              <div class="missionListItem">
                <a href="/fr/mission-freelance/3573/undated">Voir</a>
                <div class="missionContainer-missionDescription">
                  <p>Sans date</p>
                  <p>Undated Headline</p>
                  <p>DevOps</p>
                </div>
                <div class="missionContainer-missionInfo"><i class="icon-date"></i><p>01/11/2026</p></div>
              </div>
              <div class="missionListItem"><span>No link</span></div>
              <div class="missionListItem"><a href="/fr/mission-freelance/not-a-number/">Bad id</a></div>
              <div class="missionListItem">
                <a href="/fr/mission-freelance/9999/short">Short</a>
                <div class="missionContainer-missionDescription"><p>Only one line</p></div>
              </div>
            </body></html>
            """;
        Document doc = Jsoup.parse(html, "https://www.castor-network.com");
        List<ScrapedOffer> offers = reader.offers(doc);
        assertThat(offers).hasSize(3);

        ScrapedOffer first = offers.get(0);
        assertThat(first.getExternalId()).isEqualTo("3571");
        assertThat(first.getTitle()).isEqualTo("Architecte Java");
        assertThat(first.getCompany()).isEqualTo("Alten");
        assertThat(first.getCity()).isEqualTo("Paris");
        assertThat(first.getStartAsap()).isTrue();
        assertThat(first.getStartDate()).isNull();

        ScrapedOffer second = offers.get(1);
        assertThat(second.getTitle()).isEqualTo("Fallback Headline");
        assertThat(second.getStartAsap()).isNull();
        assertThat(second.getStartDate()).isNotNull();

        ScrapedOffer third = offers.get(2);
        assertThat(third.getStartDate()).isNull();
    }
}
