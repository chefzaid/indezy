package dev.swirlit.indezy.scraping.reader;

import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.scraping.HtmlText;
import dev.swirlit.indezy.scraping.OfferBatch;
import dev.swirlit.indezy.scraping.OfferReader;
import dev.swirlit.indezy.scraping.PageFetcher;
import dev.swirlit.indezy.scraping.ScrapedOffer;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Codeur.com: France's fixed-price project-bid board, read politely from its public category RSS 2.0 feeds
 * ({@code /projects/c/developpement.rss}, {@code /web.rss}, {@code /e-commerce.rss}, {@code /ia.rss}).
 */
@Component
public class CodeurReader implements OfferReader {

    static final List<String> FEEDS = List.of(
        "https://www.codeur.com/projects/c/developpement.rss",
        "https://www.codeur.com/projects/c/web.rss",
        "https://www.codeur.com/projects/c/e-commerce.rss",
        "https://www.codeur.com/projects/c/ia.rss"
    );
    private static final Pattern PROJECT_ID = Pattern.compile("/projects/(\\d+)");
    private static final Pattern BUDGET_LINE = Pattern.compile("(?i)budget\\s*+[:\\-]?\\s*+([^\\n]+)");

    @Override
    public OfferSite site() {
        return OfferSite.CODEUR;
    }

    @Override
    public String domain() {
        return "codeur.com";
    }

    @Override
    public void read(PageFetcher fetcher, OfferBatch batch) throws IOException, InterruptedException {
        Set<String> seen = new LinkedHashSet<>();
        for (String feed : FEEDS) {
            List<ScrapedOffer> offers = parseFeed(fetcher.get(feed), feed, seen);
            if (!offers.isEmpty() && !batch.add(offers)) {
                return;
            }
        }
    }

    static List<ScrapedOffer> parseFeed(String xml, String baseUrl, Set<String> seen) {
        Document doc = Jsoup.parse(xml, baseUrl, Parser.xmlParser());
        List<ScrapedOffer> offers = new ArrayList<>();
        for (Element item : doc.select("item")) {
            String link = text(item.selectFirst("link"));
            String guid = text(item.selectFirst("guid"));
            String title = text(item.selectFirst("title"));
            if (link == null || title == null) {
                continue;
            }
            String id = projectId(guid, link);
            if (id == null || !seen.add(id)) {
                continue;
            }
            String rawDescription = text(item.selectFirst("description"));
            String description = HtmlText.toText(rawDescription);
            ForfaitBudget.Range budget = extractBudget(description);
            List<String> skills = item.select("category").stream()
                .map(Element::text)
                .map(String::strip)
                .filter(skill -> !skill.isEmpty())
                .toList();
            offers.add(ScrapedOffer.builder()
                .externalId(id)
                .url(link)
                .title(title)
                .description(description)
                .pricingKind(OfferPricingKind.FORFAIT)
                .budgetMin(budget.min())
                .budgetMax(budget.max())
                .budgetCurrency("EUR")
                .countryCode("FR")
                .workMode(WorkMode.REMOTE)
                .skills(skills)
                .publishedAt(parsePubDate(text(item.selectFirst("pubDate"))))
                .build());
        }
        return offers;
    }

    private static ForfaitBudget.Range extractBudget(String description) {
        if (description == null) {
            return ForfaitBudget.Range.NONE;
        }
        Matcher matcher = BUDGET_LINE.matcher(description);
        return matcher.find() ? ForfaitBudget.parse(matcher.group(1)) : ForfaitBudget.Range.NONE;
    }

    private static String projectId(String guid, String link) {
        for (String candidate : new String[] {link, guid}) {
            if (candidate != null) {
                Matcher matcher = PROJECT_ID.matcher(candidate);
                if (matcher.find()) {
                    return matcher.group(1);
                }
            }
        }
        return guid != null ? guid : link;
    }

    private static Instant parsePubDate(String pubDate) {
        if (pubDate == null) {
            return null;
        }
        try {
            return ZonedDateTime.parse(pubDate.strip(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static String text(Element element) {
        if (element == null) {
            return null;
        }
        String value = element.text().strip();
        return value.isEmpty() ? null : value;
    }
}
