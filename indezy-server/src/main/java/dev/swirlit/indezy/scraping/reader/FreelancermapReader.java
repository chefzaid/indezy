package dev.swirlit.indezy.scraping.reader;

import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.scraping.HtmlText;
import dev.swirlit.indezy.scraping.OfferText;
import dev.swirlit.indezy.scraping.ScrapedOffer;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Freelancermap: European remote IT project board (fixed-price and contract briefs), read from its public
 * {@code /projects/web-and-software-development} HTML list pages.
 */
@Component
public class FreelancermapReader extends HtmlListReader {

    static final String LIST_URL = "https://www.freelancermap.com/projects/web-and-software-development?pagenr=";
    private static final Pattern PROJECT_PATH = Pattern.compile("/project/([^/?#]+)");
    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    @Override
    public OfferSite site() {
        return OfferSite.FREELANCERMAP;
    }

    @Override
    public String domain() {
        return "freelancermap.com";
    }

    @Override
    String pageUrl(int page) {
        return LIST_URL + page;
    }

    @Override
    List<ScrapedOffer> offers(Document page) {
        List<ScrapedOffer> offers = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Element link : page.select("a[href*=/project/]")) {
            Matcher matcher = PROJECT_PATH.matcher(link.attr("href"));
            if (!matcher.find()) {
                continue;
            }
            String id = matcher.group(1);
            String title = link.text().strip();
            if (title.isEmpty() || !seen.add(id)) {
                continue;
            }
            Element card = cardOf(link);
            String text = HtmlText.toText(card.html());
            String company = textOf(card.selectFirst(".company, [data-company]"));
            String city = textOf(card.selectFirst(".city, .location, [data-city]"));
            String dateRaw = textOf(card.selectFirst(".created-date, time, [data-date]"));
            List<String> skills = card.select(".keyword, .skill, .badge").stream()
                .map(Element::text)
                .map(String::strip)
                .filter(skill -> !skill.isEmpty() && skill.length() <= 40)
                .distinct()
                .toList();
            OfferText.Rate dailyRate = OfferText.dailyRate(text);
            boolean hasDailyRate = dailyRate.min() != null || dailyRate.max() != null;
            ForfaitBudget.Range budget = hasDailyRate ? ForfaitBudget.Range.NONE : ForfaitBudget.parse(text);
            ScrapedOffer.ScrapedOfferBuilder builder = ScrapedOffer.builder()
                .externalId(id)
                .url(link.absUrl("href"))
                .title(title)
                .company(company)
                .city(city)
                .description(text)
                .skills(skills)
                .publishedAt(parseDate(dateRaw))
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
            if ("article".equals(tag) || "li".equals(tag) || parent.hasClass("project-container") || parent.hasClass("project-card")) {
                return parent;
            }
        }
        return link.parent() != null ? link.parent() : link;
    }

    private static String textOf(Element element) {
        if (element == null) {
            return null;
        }
        String value = element.text().strip();
        return value.isEmpty() ? null : value;
    }

    private static Instant parseDate(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String clean = raw.strip();
        try {
            return LocalDate.parse(clean, DMY).atStartOfDay().toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException ignored) {
            try {
                return LocalDate.parse(clean).atStartOfDay().toInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException ignoredAgain) {
                return null;
            }
        }
    }
}
