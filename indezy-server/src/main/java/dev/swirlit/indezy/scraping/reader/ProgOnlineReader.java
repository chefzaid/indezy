package dev.swirlit.indezy.scraping.reader;

import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.scraping.FrenchDates;
import dev.swirlit.indezy.scraping.HtmlText;
import dev.swirlit.indezy.scraping.OfferText;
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
 * ProgOnline: French IT RFP board mixing fixed-price builds and TJM missions. Reads the server-rendered
 * {@code /projets} list pages and tags fixed-price briefs vs daily-rate missions accurately.
 */
@Component
public class ProgOnlineReader extends HtmlListReader {

    static final String LIST_URL = "https://www.progonline.com/projets?page=";
    private static final Pattern PROJECT_PATH = Pattern.compile("/projets/([^/?#]+)");
    private static final Pattern DAYS_AGO = Pattern.compile("(?i)il y a\\s+(\\d+)\\s+jour");

    @Override
    public OfferSite site() {
        return OfferSite.PROGONLINE;
    }

    @Override
    public String domain() {
        return "progonline.com";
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
        for (Element link : page.select("a[href*=/projets/]")) {
            Matcher matcher = PROJECT_PATH.matcher(link.attr("href"));
            if (!matcher.find()) {
                continue;
            }
            String slug = matcher.group(1);
            if ("c".equals(slug) || !seen.add(slug)) {
                continue;
            }
            Element card = cardOf(link);
            String title = link.text().strip();
            if (title.isEmpty()) {
                continue;
            }
            String cardText = HtmlText.toText(card.html());
            OfferText.Rate dailyRate = OfferText.dailyRate(cardText);
            boolean hasDailyRate = dailyRate.min() != null || dailyRate.max() != null;
            ForfaitBudget.Range budget = hasDailyRate ? ForfaitBudget.Range.NONE : ForfaitBudget.parse(cardText);
            List<String> skills = card.select(".tag, .skill, .badge, [data-skill]").stream()
                .map(Element::text)
                .map(String::strip)
                .filter(skill -> !skill.isEmpty() && skill.length() <= 40)
                .distinct()
                .toList();
            ScrapedOffer.ScrapedOfferBuilder builder = ScrapedOffer.builder()
                .externalId(slug)
                .url(link.absUrl("href"))
                .title(title)
                .description(cardText)
                .countryCode("FR")
                .workMode(WorkMode.REMOTE)
                .skills(skills)
                .publishedAt(parseDate(cardText, today))
                .publishedDayOnly(true);
            if (hasDailyRate) {
                builder.pricingKind(OfferPricingKind.REGIE).rateMin(dailyRate.min()).rateMax(dailyRate.max());
            } else {
                builder.pricingKind(OfferPricingKind.FORFAIT)
                    .budgetMin(budget.min())
                    .budgetMax(budget.max())
                    .budgetCurrency("EUR");
            }
            offers.add(builder.build());
        }
        return offers;
    }

    private static Element cardOf(Element link) {
        for (Element parent : link.parents()) {
            String tag = parent.tagName();
            if ("article".equals(tag) || "li".equals(tag) || parent.hasClass("project-card") || parent.hasClass("project")) {
                return parent;
            }
        }
        return link.parent() != null ? link.parent() : link;
    }

    private static Instant parseDate(String text, LocalDate today) {
        if (text == null) {
            return null;
        }
        Matcher ago = DAYS_AGO.matcher(text);
        if (ago.find()) {
            int days = Integer.parseInt(ago.group(1));
            return FrenchDates.startOfDay(today.minusDays(days));
        }
        LocalDate parsed = FrenchDates.parse(text, today);
        return parsed != null ? FrenchDates.startOfDay(parsed) : null;
    }
}
