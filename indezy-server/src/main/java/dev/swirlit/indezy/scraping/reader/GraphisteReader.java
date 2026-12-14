package dev.swirlit.indezy.scraping.reader;

import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.scraping.FrenchDates;
import dev.swirlit.indezy.scraping.HtmlText;
import dev.swirlit.indezy.scraping.ScrapedOffer;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Graphiste.com: Codeur SAS's sister platform for UI/UX, web design and site-vitrine fixed-price briefs, read from its
 * public {@code /projects} list pages.
 */
@Component
public class GraphisteReader extends HtmlListReader {

    static final String LIST_URL = "https://graphiste.com/projects?page=";
    private static final Pattern PROJECT_ID = Pattern.compile("/projects/(\\d+)");

    @Override
    public OfferSite site() {
        return OfferSite.GRAPHISTE;
    }

    @Override
    public String domain() {
        return "graphiste.com";
    }

    @Override
    String pageUrl(int page) {
        return LIST_URL + page;
    }

    @Override
    List<ScrapedOffer> offers(Document page) {
        List<ScrapedOffer> offers = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        LocalDate today = LocalDate.now(FrenchDates.PARIS);
        for (Element link : page.select("a[href*=/projects/]")) {
            Matcher idMatcher = PROJECT_ID.matcher(link.attr("href"));
            if (!idMatcher.find()) {
                continue;
            }
            String id = idMatcher.group(1);
            String title = link.text().strip();
            if (title.isEmpty() || !seen.add(id)) {
                continue;
            }
            Element card = cardOf(link);
            String text = HtmlText.toText(card.html());
            ForfaitBudget.Range budget = ForfaitBudget.parse(text);
            Element time = card.selectFirst("time[datetime]");
            Instant published = parseTime(time != null ? time.attr("datetime") : null, text, today);
            List<String> skills = card.select(".category, .tag, .skill, .badge").stream()
                .map(Element::text)
                .map(String::strip)
                .filter(skill -> !skill.isEmpty() && skill.length() <= 40)
                .distinct()
                .toList();
            offers.add(ScrapedOffer.builder()
                .externalId(id)
                .url(link.absUrl("href"))
                .title(title)
                .description(text)
                .pricingKind(OfferPricingKind.FORFAIT)
                .budgetMin(budget.min())
                .budgetMax(budget.max())
                .budgetCurrency("EUR")
                .countryCode("FR")
                .workMode(WorkMode.REMOTE)
                .skills(skills)
                .publishedAt(published)
                .publishedDayOnly(time == null)
                .build());
        }
        return offers;
    }

    private static Element cardOf(Element link) {
        for (Element parent : link.parents()) {
            String tag = parent.tagName();
            if ("article".equals(tag) || "li".equals(tag) || parent.hasClass("project")) {
                return parent;
            }
        }
        return link.parent() != null ? link.parent() : link;
    }

    private static Instant parseTime(String datetime, String text, LocalDate today) {
        if (datetime != null && !datetime.isBlank()) {
            try {
                return Instant.parse(datetime.strip());
            } catch (Exception ignored) {
                // Fall back to French date parsing below.
            }
        }
        LocalDate date = FrenchDates.parse(text, today);
        return date != null ? FrenchDates.startOfDay(date) : null;
    }
}
