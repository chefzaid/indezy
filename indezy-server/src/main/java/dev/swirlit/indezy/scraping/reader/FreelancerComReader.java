package dev.swirlit.indezy.scraping.reader;

import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.scraping.HtmlText;
import dev.swirlit.indezy.scraping.Json;
import dev.swirlit.indezy.scraping.OfferBatch;
import dev.swirlit.indezy.scraping.OfferReader;
import dev.swirlit.indezy.scraping.PageFetcher;
import dev.swirlit.indezy.scraping.ScrapedOffer;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/**
 * Freelancer.com: official public REST API ({@code /api/projects/0.1/projects/active/}) filtered on active French
 * fixed-price IT projects.
 */
@Component
public class FreelancerComReader implements OfferReader {

    static final int PAGE_SIZE = 50;
    static final String API = "https://www.freelancer.com/api/projects/0.1/projects/active/" +
        "?project_types[]=fixed&languages[]=fr&job_details=true&limit=" + PAGE_SIZE + "&offset=";
    static final String PROJECT_URL = "https://www.freelancer.com/projects/";

    @Override
    public OfferSite site() {
        return OfferSite.FREELANCER_COM;
    }

    @Override
    public String domain() {
        return "freelancer.com";
    }

    @Override
    public void read(PageFetcher fetcher, OfferBatch batch) throws IOException, InterruptedException {
        for (int offset = 0; ; offset += PAGE_SIZE) {
            JsonNode root = Json.parse(fetcher.get(API + offset));
            JsonNode projects = root.path("result").path("projects");
            if (!projects.isArray() || projects.isEmpty()) {
                return;
            }
            List<ScrapedOffer> offers = Json.each(projects, FreelancerComReader::offer);
            if (offers.isEmpty() || !batch.add(offers)) {
                return;
            }
            if (projects.size() < PAGE_SIZE) {
                return;
            }
        }
    }

    static ScrapedOffer offer(JsonNode project) {
        String id = Json.text(project.path("id"));
        String title = Json.text(project.path("title"));
        String seoUrl = Json.text(project.path("seo_url"));
        if (id == null || title == null) {
            return null;
        }
        String url = seoUrl != null ? PROJECT_URL + seoUrl.replaceFirst("^/+", "") : PROJECT_URL + id;
        String description = HtmlText.toText(Json.text(project.path("description")));
        if (description == null) {
            description = HtmlText.toText(Json.text(project.path("preview_description")));
        }
        JsonNode budget = project.path("budget");
        Double min = Json.decimal(budget.path("minimum"));
        Double max = Json.decimal(budget.path("maximum"));
        String currency = Json.text(project.path("currency").path("code"));
        Long submitted = project.path("time_submitted").isNumber() ? project.path("time_submitted").longValue() : null;
        List<String> skills = Json.each(project.path("jobs"), job -> Json.text(job.path("name")));
        return ScrapedOffer.builder()
            .externalId(id)
            .url(url)
            .title(title)
            .description(description)
            .pricingKind(OfferPricingKind.FORFAIT)
            .budgetMin(min != null ? (int) Math.round(min) : null)
            .budgetMax(max != null ? (int) Math.round(max) : null)
            .budgetCurrency(currency != null ? currency : "EUR")
            .workMode(WorkMode.REMOTE)
            .skills(skills)
            .publishedAt(submitted != null ? Instant.ofEpochSecond(submitted) : null)
            .build();
    }
}
