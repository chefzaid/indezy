package dev.swirlit.indezy.scraping.reader;

import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.scraping.OfferBatch;
import dev.swirlit.indezy.scraping.PageFetcher;
import dev.swirlit.indezy.scraping.ScrapedOffer;
import dev.swirlit.indezy.scraping.SiteResponseException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FreelanceRepublikReaderTest {

    @Test
    void parsesEntriesAndOffersWithAndWithoutCommaCityOrDate() throws IOException, InterruptedException {
        FreelanceRepublikReader reader = new FreelanceRepublikReader();
        assertThat(reader.site()).isEqualTo(OfferSite.FREELANCE_REPUBLIK);
        assertThat(reader.domain()).isEqualTo("freelancerepublik.com");

        PageFetcher fetcher = mock(PageFetcher.class);
        when(fetcher.get(anyString())).thenReturn("""
            <html><body>
              <a href="/missions/lead-java-101"><span data-jb="date">10 novembre 2026</span></a>
              <a href="/missions/devops-102"><span>No date</span></a>
              <a href="/missions/"><span>Empty id</span></a>
            </body></html>
            """);
        List<DetailPagesReader.Entry> entries = reader.entries(fetcher);
        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).lastModified()).isNotNull();
        assertThat(entries.get(1).lastModified()).isNull();

        Document withCommaCity = Jsoup.parse("""
            <html><head><script type="application/ld+json">
            {"@type":"JobPosting","title":"Lead Java","description":"Desc",
             "jobLocation":{"address":{"addressLocality":"Paris, Paris, France"}}}
            </script></head></html>
            """, "https://www.freelancerepublik.com/missions/lead-java-101");
        assertThat(reader.offer(entries.get(0), withCommaCity).getCity()).isEqualTo("Paris");

        Document plainCity = Jsoup.parse("""
            <html><head><script type="application/ld+json">
            {"@type":"JobPosting","title":"DevOps","description":"Desc",
             "jobLocation":{"address":{"addressLocality":"Lyon"}}}
            </script></head></html>
            """, "https://www.freelancerepublik.com/missions/devops-102");
        assertThat(reader.offer(entries.get(1), plainCity).getCity()).isEqualTo("Lyon");

        Document noCity = Jsoup.parse("""
            <html><head><script type="application/ld+json">
            {"@type":"JobPosting","title":"Remote","description":"Desc"}
            </script></head></html>
            """, "https://www.freelancerepublik.com/missions/remote-103");
        assertThat(reader.offer(entries.get(1), noCity).getCity()).isNull();
        assertThat(reader.offer(entries.get(1), Jsoup.parse("<html></html>"))).isNull();
    }

    private static final class StubListReader extends HtmlListReader {
        @Override
        public OfferSite site() {
            return OfferSite.CASTOR_NETWORK;
        }

        @Override
        public String domain() {
            return "example.com";
        }

        @Override
        String pageUrl(int page) {
            return page <= 2 ? "https://example.com/p" + page : null;
        }

        @Override
        List<ScrapedOffer> offers(Document page) {
            return page.text().contains("item") ? List.of(ScrapedOffer.builder().externalId("1").title("T").build()) : List.of();
        }
    }

    @Test
    void htmlListReaderStopsOnEmptyPageFullBatchNullUrlAndPage2Plus404AndRethrowsOtherErrors() throws IOException, InterruptedException {
        HtmlListReader finite = new StubListReader();

        OfferBatch batch = mock(OfferBatch.class);
        when(batch.add(anyList())).thenReturn(true);
        PageFetcher fetcher = mock(PageFetcher.class);

        // Exhausts pages until pageUrl returns null
        when(fetcher.get(anyString())).thenReturn("<html>item</html>");
        finite.read(fetcher, batch);

        // Stops gracefully on 404 for page > 1
        when(fetcher.get("https://example.com/p1")).thenReturn("<html>item</html>");
        when(fetcher.get("https://example.com/p2")).thenThrow(new SiteResponseException(404, "not found"));
        finite.read(fetcher, batch);

        // Rethrows 404 on page 1 and 500 on page 2
        when(fetcher.get("https://example.com/p1")).thenThrow(new SiteResponseException(404, "not found"));
        assertThatThrownBy(() -> finite.read(fetcher, batch)).isInstanceOf(SiteResponseException.class);

        PageFetcher fetcher500 = mock(PageFetcher.class);
        when(fetcher500.get("https://example.com/p1")).thenReturn("<html>item</html>");
        when(fetcher500.get("https://example.com/p2")).thenThrow(new SiteResponseException(500, "err"));
        assertThatThrownBy(() -> finite.read(fetcher500, batch)).isInstanceOf(SiteResponseException.class);

        // Stops on empty offers and when batch.add returns false
        PageFetcher fetcherEmpty = mock(PageFetcher.class);
        when(fetcherEmpty.get(anyString())).thenReturn("<html>empty</html>");
        finite.read(fetcherEmpty, batch);
        when(fetcherEmpty.get(anyString())).thenReturn("<html>item</html>");
        when(batch.add(anyList())).thenReturn(false);
        finite.read(fetcherEmpty, batch);
    }
}
