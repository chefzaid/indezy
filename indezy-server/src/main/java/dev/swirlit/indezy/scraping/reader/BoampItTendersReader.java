package dev.swirlit.indezy.scraping.reader;

import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.scraping.FrenchDates;
import dev.swirlit.indezy.scraping.Json;
import dev.swirlit.indezy.scraping.OfferBatch;
import dev.swirlit.indezy.scraping.OfferReader;
import dev.swirlit.indezy.scraping.PageFetcher;
import dev.swirlit.indezy.scraping.ScrapedOffer;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * BOAMP (Bulletin officiel des annonces des marchés publics): keyless French government OpenDataSoft API v2.1 for
 * direct public-sector IT tenders ({@code type_marche=SERVICES}, {@code MAPA} small/adapted procedures).
 */
@Component
public class BoampItTendersReader implements OfferReader {

    static final int PAGE_SIZE = 50;
    static final String API = "https://boamp-datadila.opendatasoft.com/api/explore/v2.1/catalog/datasets/boamp/records" +
        "?where=type_marche%3D%22SERVICES%22%20AND%20procedure_categorise%3D%22MAPA%22" +
        "%20AND%20search(objet%2C%22informatique%20OR%20logiciel%20OR%20application%20OR%20web%20OR%20cloud%22)" +
        "&order_by=dateparution%20desc&limit=" + PAGE_SIZE + "&offset=";
    private static final String AVIS_URL = "https://www.boamp.fr/pages/avis/?q=idweb:";

    @Override
    public OfferSite site() {
        return OfferSite.BOAMP;
    }

    @Override
    public String domain() {
        return "boamp.fr";
    }

    @Override
    public Optional<String> apiDomain() {
        return Optional.of("opendatasoft.com");
    }

    @Override
    public void read(PageFetcher fetcher, OfferBatch batch) throws IOException, InterruptedException {
        for (int offset = 0; ; offset += PAGE_SIZE) {
            JsonNode root = Json.parse(fetcher.get(API + offset));
            JsonNode results = root.path("results");
            if (!results.isArray() || results.isEmpty()) {
                return;
            }
            List<ScrapedOffer> offers = Json.each(results, BoampItTendersReader::offer);
            if (offers.isEmpty() || !batch.add(offers)) {
                return;
            }
            if (results.size() < PAGE_SIZE) {
                return;
            }
        }
    }

    static ScrapedOffer offer(JsonNode record) {
        String id = Json.text(record.path("idweb"));
        String title = Json.text(record.path("objet"));
        if (id == null || title == null) {
            return null;
        }
        String url = Json.text(record.path("url_avis"));
        if (url == null) {
            url = AVIS_URL + id;
        }
        String buyer = Json.text(record.path("nomacheteur"));
        String department = firstDepartment(record.path("code_departement"));
        LocalDate published = Json.date(record.path("dateparution"));
        Instant expiresAt = Json.instant(record.path("datelimitereponse"));
        if (expiresAt == null) {
            LocalDate deadline = Json.date(record.path("datelimitereponse"));
            if (deadline != null) {
                expiresAt = FrenchDates.startOfDay(deadline.plusDays(1));
            }
        }
        String description = buildDescription(record);
        ForfaitBudget.Range budget = ForfaitBudget.parse(description);
        return ScrapedOffer.builder()
            .externalId(id)
            .url(url)
            .title(title)
            .company(buyer)
            .description(description)
            .pricingKind(OfferPricingKind.FORFAIT)
            .budgetMin(budget.min())
            .budgetMax(budget.max())
            .budgetCurrency("EUR")
            .departmentName(department)
            .countryCode("FR")
            .publishedAt(published != null ? FrenchDates.startOfDay(published) : null)
            .publishedDayOnly(true)
            .expiresAt(expiresAt)
            .build();
    }

    private static String firstDepartment(JsonNode node) {
        if (node.isArray() && !node.isEmpty()) {
            return Json.text(node.get(0));
        }
        return Json.text(node);
    }

    private static String buildDescription(JsonNode record) {
        StringBuilder sb = new StringBuilder();
        String nature = Json.text(record.path("nature_libelle"));
        String procedure = Json.text(record.path("procedure_libelle"));
        String objet = Json.text(record.path("objet"));
        if (nature != null) {
            sb.append(nature);
        }
        if (procedure != null) {
            if (!sb.isEmpty()) {
                sb.append(" — ");
            }
            sb.append(procedure);
        }
        if (objet != null) {
            if (!sb.isEmpty()) {
                sb.append("\n\n");
            }
            sb.append(objet);
        }
        return sb.isEmpty() ? null : sb.toString();
    }
}
