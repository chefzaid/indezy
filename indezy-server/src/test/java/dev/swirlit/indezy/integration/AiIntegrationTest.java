package dev.swirlit.indezy.integration;

import com.sun.net.httpserver.HttpServer;
import dev.swirlit.indezy.ai.OfferTriageAiService;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.enums.OfferDatePrecision;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.JobOfferRepository;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The AI features over HTTP against a stand-in for Anthropic's API: the request the SDK sends, the answer read into an
 * opportunity's fields or a message, the usage counted against the account's allowance, the member's own key, a refusal
 * and a refused key.
 */
@org.springframework.test.context.bean.override.mockito.MockitoSpyBean(types = dev.swirlit.indezy.repository.OfferVerdictRepository.class)
class AiIntegrationTest extends TwoAccountsIntegrationTest {

    private static final HttpServer ANTHROPIC;
    private static final List<String> BODIES = new CopyOnWriteArrayList<>();
    private static final List<String> KEYS = new CopyOnWriteArrayList<>();
    private static final List<String> BETAS = new CopyOnWriteArrayList<>();

    static {
        try {
            ANTHROPIC = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        ANTHROPIC.createContext("/v1/messages", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            // The SDK sends the key as a bearer token, older ones as x-api-key.
            String bearer = exchange.getRequestHeaders().getFirst("Authorization");
            String key = bearer != null && bearer.startsWith("Bearer ") ? bearer.substring(7) : exchange.getRequestHeaders().getFirst("x-api-key");
            BODIES.add(body);
            KEYS.add(key);
            BETAS.add(String.valueOf(exchange.getRequestHeaders().getFirst("anthropic-beta")));
            int status = 200;
            String answer;
            if ("sk-ant-refused".equals(key)) {
                status = 401;
                answer = "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"invalid x-api-key\"}}";
            } else if (body.contains("You search a French freelance")) {
                // The records it was given: the note first, then the first opportunity, one invented, the note twice.
                java.util.regex.Matcher ids = java.util.regex.Pattern.compile("([ON]\\d+) \\|").matcher(body);
                List<String> given = new java.util.ArrayList<>();
                while (ids.find()) {
                    given.add(ids.group(1));
                }
                String note = given.stream().filter(id -> id.startsWith("N")).findFirst().orElse("N0");
                String opportunity = given.stream().filter(id -> id.startsWith("O")).findFirst().orElse("O0");
                answer = message("{\"found\":[{\"id\":\"" + note + "\",\"why\":\" Kafka was discussed. \"},{\"id\":\"" + opportunity +
                    "\",\"why\":\"A Kafka mission.\"},{\"id\":\"O999999\",\"why\":\"Invented.\"},{\"id\":\"" + note + "\",\"why\":\"Again.\"}]}",
                    "end_turn");
            } else if (body.contains("You adapt the email a French freelance")) {
                // Each contact given its own message, one unknown contact and one blank message beside them.
                java.util.regex.Matcher ids = java.util.regex.Pattern.compile("contact id=\\\\\"(\\d+)").matcher(body);
                StringBuilder messages = new StringBuilder();
                while (ids.find()) {
                    messages.append("{\"contactId\":").append(ids.group(1)).append(",\"body\":\" Bonjour, je serai disponible en janvier. \"},");
                }
                answer = message("{\"messages\":[" + messages + "{\"contactId\":999999,\"body\":\"Inventé\"},{\"contactId\":null,\"body\":\" \"}]}",
                    "end_turn");
            } else if (body.contains("You read a receipt or an invoice")) {
                // The VAT read beside a rate is computed again from it; the merchant trimmed.
                answer = message("{\"spentOn\":\"2026-11-03\",\"amount\":84,\"vat\":99,\"vatRate\":10,\"merchant\":\" SNCF Connect \"," +
                    "\"category\":\"TRAIN\"}", "end_turn");
            } else if (body.contains("PLEASE-REFUSE")) {
                answer = message("", "refusal");
            } else if (body.contains("You prepare a French freelance IT consultant's application")) {
                answer = message("{\"subject\":\"Candidature Lead Kotlin\",\"message\":\"" + "Bonjour ".repeat(60) + "\"," +
                    "\"screening\":[{\"question\":\"Disponibilité\",\"answer\":\"Dès janvier.\"},{\"question\":\" \",\"answer\":\"x\"}]," +
                    "\"rate\":620,\"rateReasons\":[\"Kotlin rare\",\" \"]}", "end_turn");
            } else if (body.contains("CV into their profile")) {
                answer = message("{\"firstName\":\"Alice\",\"lastName\":\" Martin \",\"phone\":\"\",\"city\":\"Lyon\",\"position\":\"Lead Java\"," +
                    "\"company\":null,\"bio\":\"Dix ans de Java.\",\"website\":null,\"linkedin\":null,\"github\":null," +
                    "\"languages\":[\"Anglais\",\" \"],\"skills\":[{\"name\":\"Java\",\"years\":10,\"level\":\"EXPERT\"},{\"name\":\"java\",\"years\":3}," +
                    "{\"name\":\"Kafka\",\"years\":99}],\"certifications\":[{\"name\":\"AWS Solutions Architect\",\"authority\":\" \"," +
                    "\"obtainedOn\":\"2024-03\",\"expiresOn\":\"bientôt\"},{\"name\":\"aws solutions architect\"},{\"name\":\" \"}]," +
                    "\"positions\":[{\"employer\":\"Banque X\",\"title\":\"Dev Java\",\"startsOn\":\"2015-09\",\"endsOn\":\"\"},{\"employer\":\" \"," +
                    "\"title\":\"Sans employeur\"}],\"education\":[{\"school\":\"INSA Lyon\",\"degree\":\"\",\"startYear\":2010,\"endYear\":3000}]}", "end_turn");
            } else if (body.contains("You turn what a French freelance")) {
                answer = message("{\"skills\":[\"Java\",\" Kafka \",\"Java\"],\"rateMin\":650,\"minRemoteDays\":2,\"workModes\":[\"HYBRID\"]," +
                    "\"regions\":[\"Île-de-France\",\"Atlantide\"],\"startBefore\":\"2027-03-01\",\"durationMin\":0,\"keywords\":\"\"," +
                    "\"avoid\":[\"banque\"]}", "end_turn");
            } else if (body.contains("You translate the blocks of a freelance")) {
                answer = message("{\"blocks\":[{\"key\":\"headline\",\"text\":\"Kafka lead\"},{\"key\":\"summary\",\"text\":\"Ten years of Java.\"}," +
                    "{\"key\":\"availability\",\"text\":\"From 5 January\"}]}",
                    "end_turn");
            } else if (body.contains("You read blocks of a French freelance")) {
                answer = message("{\"questions\":[{\"key\":\"mission-1\",\"question\":\"Combien de flux migrés ?\"}]}", "end_turn");
            } else if (body.contains("You refine one block")) {
                answer = message("{\"text\":\" Migration de la paie vers Kafka. \"}", "end_turn");
            } else if (body.contains("You rewrite a French freelance IT consultant's whole CV")) {
                answer = message("{\"headline\":\" Lead Java / Kafka \",\"summary\":\"Dix ans de Java et de flux.\",\"skills\":[\"Kafka\",\"Cobol\"]," +
                    "\"missions\":[{\"number\":1,\"description\":\"Migration de la paie vers Kafka.\"}]," +
                    "\"positions\":[{\"number\":1,\"description\":\"Logiciel de paie en Java.\"}]}", "end_turn");
            } else if (body.contains("You read the debrief")) {
                answer = message("{\"outcome\":\"NEXT_ROUND\",\"nextRound\":\" Entretien technique \",\"nextSteps\":[\"Envoyer deux références\",\" \"]," +
                    "\"thankYouSubject\":\"Merci pour l'échange\",\"thankYouBody\":\" Bonjour, merci pour ce temps. \"}", "end_turn");
            } else if (body.contains("You coach")) {
                answer = message("{\"technical\":[{\"question\":\"Kafka exactly-once ?\",\"hint\":\"Idempotence.\"},{\"question\":\" \",\"hint\":\"x\"}]," +
                    "\"behavioural\":[{\"question\":\"Un conflit ?\",\"hint\":null}],\"pitch\":\" Bonjour, je suis Alice. \",\"toAsk\":[\"Taille de l'équipe ?\",\"\"]}",
                    "end_turn");
            } else if (body.contains("You prepare a French freelance")) {
                answer = message("{\"counterOffer\":680,\"walkAway\":720,\"strategy\":\"Ancrer haut.\",\"arguments\":[\"Kafka rare\",\"\"]}",
                    "end_turn");
            } else if (body.contains("You write the posts")) {
                answer = message("{\"linkedin\":\"Disponible bientôt pour une mission Java.\",\"network\":\" Dispo en janvier. \"}", "end_turn");
            } else if (body.contains("You polish")) {
                answer = message("{\"subject\":\"Point sur la mission\",\"body\":\"Bonjour {{firstName}},\\n\\nOù en est-on ?\"}", "end_turn");
            } else if (body.contains("You suggest the daily rate")) {
                answer = message("{\"rate\":700,\"low\":650,\"high\":600,\"reasons\":[\"Kafka est rare\",\" \"]}", "end_turn");
            } else if (body.contains("You tailor")) {
                answer = message("{\"summary\":\"Développeur Java tourné vers les flux de paie.\",\"skills\":[\"Cobol\"]," +
                    "\"missions\":[{\"number\":1,\"description\":\"Migration de la paie vers Kafka, au cœur des flux.\"},{\"number\":9,\"description\":\"Inventée\"}]}",
                    "end_turn");
            } else if (body.contains("You triage")) {
                answer = message("{\"goodFit\":false,\"verdict\":\"Sur site tous les jours.\",\"dealBreakers\":[\"5 jours sur site\",\"\",\"TJM sous l'objectif\"]," +
                    "\"likelyClient\":\" une grande banque à Paris\\n\"}",
                    "end_turn");
            } else if (body.contains("You are the coach")) {
                answer = message("Préparez trois exemples de projets Kafka.", "end_turn");
            } else if (body.contains("<profile>")) {
                answer = message("{\"score\":140,\"verdict\":\"Une bonne mission.\",\"pros\":[\"Stack Java\",\" \",\"Télétravail\"]," +
                    "\"cons\":[\"Loin\"],\"softCriteria\":[\"Le style du manager\"],\"questions\":[\"Taille de l'équipe ?\"]," +
                    "\"rateAdvice\":\"Le TJM est dans le marché.\",\"suggestedRate\":700}", "end_turn");
            } else if (body.contains("<posting>")) {
                answer = message("{\"role\":\"Développeur Java Senior\",\"company\":\"Conseil X\",\"companyIsIntermediary\":true,\"endClient\":\"\"," +
                    "\"dailyRate\":650,\"techStack\":[\"Java\",\" Spring Boot \",\"Java\",\"\"],\"place\":\"92400 Courbevoie\"," +
                    "\"workMode\":\"HYBRID\",\"remoteDaysPerWeek\":2,\"startDate\":\"2027-01-04\",\"durationInMonths\":0," +
                    "\"summary\":\"Refonte d'un SI de paiement.\"}", "end_turn");
            } else {
                answer = message("{\"subject\":\"Mission Java Senior\",\"body\":\"Bonjour,\\n\\nJe reviens vers vous.\\n\\nAlice\"}", "end_turn");
            }
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        ANTHROPIC.start();
    }

    private static String message(String json, String stopReason) {
        String text = json.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-opus-5-5\",\"content\":[" +
            (json.isEmpty() ? "" : "{\"type\":\"text\",\"text\":\"" + text + "\"}") + "],\"stop_reason\":\"" + stopReason +
            "\",\"stop_sequence\":null,\"usage\":{\"input_tokens\":1000,\"output_tokens\":200}}";
    }

    @Autowired
    private JobOfferRepository offers;

    @Autowired
    private OfferTriageAiService triageService;

    @Autowired
    private dev.swirlit.indezy.repository.OfferVerdictRepository verdicts;

    @Autowired
    private dev.swirlit.indezy.repository.AutopilotDraftRepository autopilotDrafts;

    @Autowired
    private dev.swirlit.indezy.repository.AutopilotPackRepository autopilotPacks;

    private static JobOffer offer() {
        JobOffer offer = new JobOffer();
        offer.setSite(OfferSite.FREE_WORK);
        offer.setExternalId("ai-" + UUID.randomUUID());
        offer.setUrl("https://www.free-work.com/fr/tech-it/job-mission/kotlin/" + UUID.randomUUID());
        offer.setTitle("Lead Kotlin");
        offer.setCompany("Conseil Z");
        offer.setDescription("Sur site 5 jours");
        offer.setRateMin(450);
        offer.setRateMax(500);
        offer.setWorkMode(WorkMode.ONSITE);
        offer.setSkills(List.of("Kotlin"));
        offer.setSearchText("lead kotlin");
        Instant now = Instant.now();
        offer.setPublishedAt(now);
        offer.setDatePrecision(OfferDatePrecision.EXACT);
        offer.setFirstSeenAt(now);
        offer.setLastSeenAt(now);
        return offer;
    }

    @DynamicPropertySource
    static void anthropic(DynamicPropertyRegistry registry) {
        registry.add("indezy.ai.api-key", () -> "sk-ant-indezy");
        // Every task on Opus, so the allowance below counts the same price for each request.
        registry.add("indezy.ai.model", () -> "claude-opus-5-5");
        registry.add("indezy.ai.base-url", () -> "http://127.0.0.1:" + ANTHROPIC.getAddress().getPort());
        // 1.5 cents a month: two requests of 0.8 cents go (the second starts at 0.8), the third is refused.
        registry.add("indezy.ai.account-monthly-cap-usd", () -> "0.015");
    }

    @AfterAll
    static void stop() {
        ANTHROPIC.stop(0);
    }

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void readsPostingsAndDraftsMessagesWithinTheAllowanceOrWithTheMembersKey() throws IOException {
        assertThat(call(alice, HttpMethod.GET, "/ai/status", null, Map.class).getBody()).containsEntry("available", true)
            .containsEntry("ownKey", false).containsEntry("model", null).containsEntry("limitUsd", 0.015);
        assertThat((Map<String, Object>) call(alice, HttpMethod.GET, "/ai/status", null, Map.class).getBody().get("models"))
            .containsEntry("POSTING", "claude-opus-5-5").containsEntry("DOSSIER", "claude-opus-5-5");

        // A posting read into an opportunity's fields, through Indezy's key with the refusal fallback on.
        Map<String, Object> posting = call(alice, HttpMethod.POST, "/ai/posting", Map.of("text", "Mission Java Senior chez Conseil X..."),
            Map.class).getBody();
        assertThat(posting).containsEntry("role", "Développeur Java Senior").containsEntry("company", "Conseil X")
            .containsEntry("companyIsIntermediary", true).containsEntry("endClient", null).containsEntry("dailyRate", 650)
            .containsEntry("place", "92400 Courbevoie").containsEntry("workMode", "HYBRID").containsEntry("remoteDaysPerMonth", 8)
            .containsEntry("startDate", "2027-01-04").containsEntry("durationInMonths", null);
        assertThat((List<String>) posting.get("techStack")).containsExactly("Java", "Spring Boot");
        String sent = BODIES.getLast();
        assertThat(sent).contains("\"model\":\"claude-opus-5-5\"", "\"fallbacks\":\"default\"", "\"effort\":\"low\"", "json_schema",
            "Mission Java Senior chez Conseil X");
        assertThat(KEYS.getLast()).isEqualTo("sk-ant-indezy");
        assertThat(BETAS.getLast()).contains("server-side-fallback-2026-07-01");
        assertThat(((Number) call(alice, HttpMethod.GET, "/ai/status", null, Map.class).getBody().get("spentUsd")).doubleValue())
            .isEqualTo(0.008);

        // A message about Alice's opportunity; Bob cannot draft one about it.
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Java Senior", "dailyRate", 650, "status", "INTERVIEW",
            "clientId", aliceClientId, "freelanceId", alice.freelanceId(), "techStack", "Java, Spring"), Map.class));
        Map<String, Object> message = Map.of("projectId", project, "kind", "FOLLOW_UP", "language", "FR", "notes", "Rappeler ma dispo");
        assertThat(call(alice, HttpMethod.POST, "/ai/message", message, Map.class).getBody()).containsEntry("subject", "Mission Java Senior")
            .containsEntry("body", "Bonjour,\n\nJe reviens vers vous.\n\nAlice");
        assertThat(BODIES.getLast()).contains("a follow-up asking where the process stands", "Java Senior", "Rappeler ma dispo");
        assertThat(call(bob, HttpMethod.POST, "/ai/message", message, String.class).getStatusCode()).isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);

        // The allowance used up: refused, until the member brings their own key, which no limit applies to.
        assertThat(call(alice, HttpMethod.POST, "/ai/posting", Map.of("text", "Une autre mission"), String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.GET, "/ai/status", null, Map.class).getBody()).containsEntry("available", false)
            .containsEntry("reason", "ACCOUNT_LIMIT");
        assertThat(call(alice, HttpMethod.PUT, "/ai/key", Map.of("apiKey", "not-a-key"), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.PUT, "/ai/key", Map.of("apiKey", "sk-ant-alice-own", "model", "claude-haiku-5-5"), Map.class).getBody())
            .containsEntry("available", true).containsEntry("ownKey", true).containsEntry("model", "claude-haiku-5-5");
        assertThat(jdbcTemplate.queryForObject("SELECT ai_api_key FROM users WHERE email = ?", String.class, aliceEmail))
            .isNotNull().doesNotContain("sk-ant-alice-own");
        assertThat(call(alice, HttpMethod.POST, "/ai/posting", Map.of("text", "Une autre mission"), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        assertThat(KEYS.getLast()).isEqualTo("sk-ant-alice-own");
        assertThat(BODIES.getLast()).contains("\"model\":\"claude-haiku-5-5\"");

        // The opportunity weighed against the profile: the score kept within 0 to 100, blank points dropped.
        Map<String, Object> fit = call(alice, HttpMethod.POST, "/ai/fit", Map.of("projectId", project, "language", "FR",
            "priorities", "Pas plus de 2 jours sur site"), Map.class).getBody();
        assertThat(fit).containsEntry("score", 100).containsEntry("verdict", "Une bonne mission.").containsEntry("suggestedRate", 700);
        assertThat((List<String>) fit.get("pros")).containsExactly("Stack Java", "Télétravail");
        assertThat(BODIES.getLast()).contains("<profile>", "Java Senior", "Pas plus de 2 jours sur site", "\"effort\":\"medium\"");
        assertThat(call(bob, HttpMethod.POST, "/ai/fit", Map.of("projectId", project), String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);

        // A conversation about the opportunity, kept with it: the history goes back with each question.
        List<Map<String, Object>> chat = call(alice, HttpMethod.POST, "/ai/chat/" + project, Map.of("text", "Comment préparer l'entretien ?"),
            List.class).getBody();
        assertThat(chat).extracting(turn -> turn.get("text")).containsExactly("Comment préparer l'entretien ?",
            "Préparez trois exemples de projets Kafka.");
        call(alice, HttpMethod.POST, "/ai/chat/" + project, Map.of("text", "Et pour le TJM ?"), List.class);
        assertThat(BODIES.getLast()).contains("Comment préparer l'entretien ?", "Préparez trois exemples", "Et pour le TJM ?", "Java Senior");
        assertThat(call(alice, HttpMethod.GET, "/ai/chat/" + project, null, List.class).getBody()).hasSize(4);
        assertThat(call(bob, HttpMethod.GET, "/ai/chat/" + project, null, String.class).getStatusCode()).isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.DELETE, "/ai/chat/" + project, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(alice, HttpMethod.GET, "/ai/chat/" + project, null, List.class).getBody()).isEmpty();

        // A feed offer triaged and its verdict kept for Alice's workspace only, dropped once the offer is gone.
        long offerId = offers.save(offer()).getId();
        assertThat(call(alice, HttpMethod.GET, "/ai/offers/" + offerId + "/verdict", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
        Map<String, Object> verdict = call(alice, HttpMethod.POST, "/ai/offers/" + offerId + "/verdict?language=FR", null, Map.class).getBody();
        assertThat(verdict).containsEntry("goodFit", false).containsEntry("verdict", "Sur site tous les jours.");
        assertThat((List<String>) verdict.get("dealBreakers")).containsExactly("5 jours sur site", "TJM sous l'objectif");
        assertThat(verdict).containsEntry("likelyClient", "une grande banque à Paris");
        assertThat(BODIES.getLast()).contains("Lead Kotlin", "<profile>");
        assertThat(call(alice, HttpMethod.GET, "/ai/offers/" + offerId + "/verdict", null, Map.class).getBody()).containsEntry("goodFit", false);
        // Triaged again as another triage of it kept its verdict at the same moment: this one replaces it, the AI asked once.
        int asked = BODIES.size();
        RacedOnce.racedOnce(verdicts).findByFreelanceIdAndOfferId(alice.freelanceId(), offerId);
        assertThat(call(alice, HttpMethod.POST, "/ai/offers/" + offerId + "/verdict?language=FR", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        assertThat(BODIES).hasSize(asked + 1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM offer_ai_verdicts WHERE offer_id = ?", Integer.class, offerId)).isOne();
        assertThat(call(bob, HttpMethod.GET, "/ai/offers/" + offerId + "/verdict", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
        jdbcTemplate.update("DELETE FROM job_offer_skills WHERE offer_id = ?", offerId);
        offers.deleteById(offerId);
        triageService.dropOrphans();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM offer_ai_verdicts WHERE offer_id = ?", Integer.class, offerId)).isZero();

        // The dossier tailored to the opportunity: its wording changed, nothing added, no name, contact or client sent to the AI.
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650, "status", "WON", "clientId", aliceClientId,
            "startDate", "2025-03-01", "techStack", "Java, Kafka", "description", "Paie migrée vers Kafka."), Map.class);
        ResponseEntity<byte[]> tailored = call(alice, HttpMethod.POST, "/ai/dossier/" + project + "?layout=ANONYMOUS&language=FR", null, byte[].class);
        assertThat(tailored.getHeaders().getContentType().toString()).isEqualTo("application/pdf");
        assertThat(text(tailored.getBody())).contains("Développeur Java tourné vers les flux de paie.", "Migration de la paie vers Kafka")
            .doesNotContain("Inventée", "Cobol", "Paie migrée", aliceEmail);
        assertThat(BODIES.getLast()).contains("You tailor", "Lead Java", "Paie migrée vers Kafka.", "Java Senior")
            .doesNotContain(aliceEmail, "Alice Corp");
        call(alice, HttpMethod.POST, "/ai/dossier/" + project + "?layout=NAMED", null, byte[].class);
        assertThat(BODIES.getLast()).doesNotContain(aliceEmail, "Alice Corp");
        assertThat(call(bob, HttpMethod.POST, "/ai/dossier/" + project, null, String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);

        // A refusal, and a key Anthropic refuses, are told as such.
        assertThat(call(alice, HttpMethod.POST, "/ai/posting", Map.of("text", "PLEASE-REFUSE"), Map.class).getBody())
            .containsEntry("message", "The AI declined this request");
        call(alice, HttpMethod.PUT, "/ai/key", Map.of("apiKey", "sk-ant-refused"), Map.class);
        assertThat(call(alice, HttpMethod.POST, "/ai/posting", Map.of("text", "Une mission"), Map.class).getBody())
            .containsEntry("message", "The AI key was refused: check it");
        assertThat(call(alice, HttpMethod.DELETE, "/ai/key", null, Map.class).getBody()).containsEntry("ownKey", false)
            .containsEntry("available", false);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM ai_usage WHERE own_key = true", Integer.class)).isPositive();
    }

    /** An expense's receipt read as soon as it is uploaded: a photo as an image, a PDF as a document, another workspace's not. */
    @Test
    void readsAnExpensesReceiptToPrefillIt() throws IOException {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(40, 60, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", png);
        long photo = ((Number) uploadReceipt(alice, "billet.png", png.toByteArray(), Map.class).getBody().get("id")).longValue();
        Map<String, Object> reading = call(alice, HttpMethod.POST, "/expenses/receipts/" + photo + "/reading", null, Map.class).getBody();
        assertThat(reading).containsEntry("spentOn", "2026-11-03").containsEntry("amount", 84.0).containsEntry("vat", 7.64)
            .containsEntry("vatRate", 10).containsEntry("merchant", "SNCF Connect").containsEntry("category", "TRAIN");
        assertThat(BODIES.getLast()).contains("\"type\":\"image\"").contains("\"media_type\":\"image/png\"")
            .contains("\"model\":\"claude-opus-5-5\"");
        call(alice, HttpMethod.POST, "/expenses/receipts/" + receipt(alice) + "/reading", null, Map.class);
        assertThat(BODIES.getLast()).contains("\"type\":\"document\"").contains("\"media_type\":\"application/pdf\"");
        // Another workspace's receipt is not read.
        int asked = BODIES.size();
        assertThat(call(bob, HttpMethod.POST, "/expenses/receipts/" + photo + "/reading", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(BODIES).hasSize(asked);
    }

    @Test
    @SuppressWarnings("unchecked")
    void choosesAModelPerTaskWithTheMembersOwnKey() {
        // Without their own key, a member keeps Indezy's choices.
        assertThat(call(bob, HttpMethod.PUT, "/ai/key/models", Map.of("models", Map.of("MESSAGE", "claude-opus-5-5")), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        call(bob, HttpMethod.PUT, "/ai/key", Map.of("apiKey", "sk-ant-bob-own"), Map.class);
        assertThat(call(bob, HttpMethod.PUT, "/ai/key/models", Map.of("models", Map.of("MESSAGE", "gpt-5")), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        Map<String, Object> status = call(bob, HttpMethod.PUT, "/ai/key/models", Map.of("models", Map.of("MESSAGE", "claude-opus-5-5")),
            Map.class).getBody();
        assertThat((Map<String, Object>) status.get("chosen")).containsExactly(Map.entry("MESSAGE", "claude-opus-5-5"));
        assertThat((Map<String, Object>) status.get("models")).containsEntry("MESSAGE", "claude-opus-5-5");
        call(bob, HttpMethod.POST, "/ai/polish", Map.of("subject", "point", "body", "bonjour {{ firstName }}, ou en est on", "tone", "FORMAL"),
            Map.class);
        assertThat(BODIES.getLast()).contains("\"model\":\"claude-opus-5-5\"");
        // Going back to Indezy's key forgets the choices.
        assertThat((Map<String, Object>) call(bob, HttpMethod.DELETE, "/ai/key", null, Map.class).getBody().get("chosen")).isEmpty();
    }

    @Autowired
    private dev.swirlit.indezy.ai.AutopilotService autopilot;

    @Test
    void triagesOvernightTheNewOffersMatchingTheProfileOfAnAccountWithTheAutopilotOn() {
        // The schedule's own entry point: every account with the autopilot on, each offer triaged in its own request.
        call(alice, HttpMethod.PUT, "/ai/key", Map.of("apiKey", "sk-ant-alice-own"), Map.class);
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail,
            "skills", List.of("Kotlin")), Map.class);
        long offerId = offers.save(offer()).getId();
        autopilot.runNightly();
        assertThat(verdicts.findByFreelanceIdAndOfferId(alice.freelanceId(), offerId)).isEmpty();

        call(alice, HttpMethod.PUT, "/users/preferences", Map.of("autopilot", true), Map.class);
        autopilot.runNightly();
        assertThat(verdicts.findByFreelanceIdAndOfferId(alice.freelanceId(), offerId)).isPresent();
        assertThat(BODIES.getLast()).contains("You triage");
        // Run again the same night: the offer triaged already is not asked about again.
        int asked = BODIES.size();
        autopilot.runNightly();
        assertThat(BODIES).hasSize(asked);
        jdbcTemplate.update("DELETE FROM offer_ai_verdicts WHERE offer_id = ?", offerId);
        jdbcTemplate.update("DELETE FROM job_offer_skills WHERE offer_id = ?", offerId);
        offers.deleteById(offerId);
    }

    @Test
    @SuppressWarnings("unchecked")
    void listsWhatTheAutopilotPreparedOvernight() {
        call(alice, HttpMethod.PUT, "/ai/key", Map.of("apiKey", "sk-ant-alice-own"), Map.class);
        long offerId = offers.save(offer()).getId();
        call(alice, HttpMethod.POST, "/ai/offers/" + offerId + "/verdict?language=FR", null, Map.class);
        // The morning's list: the offers triaged in the last day, the autopilot off until turned on.
        Map<String, Object> queue = call(alice, HttpMethod.GET, "/ai/autopilot", null, Map.class).getBody();
        assertThat(queue).containsEntry("on", false);
        assertThat((List<Map<String, Object>>) queue.get("offers")).singleElement().satisfies(item ->
            assertThat(item).containsEntry("offerId", (int) offerId).containsEntry("goodFit", false).containsEntry("title", "Lead Kotlin"));
        assertThat(call(alice, HttpMethod.PUT, "/users/preferences", Map.of("autopilot", true), Map.class).getBody()).containsEntry("autopilot", true);
        assertThat(call(alice, HttpMethod.GET, "/ai/autopilot", null, Map.class).getBody()).containsEntry("on", true);
        assertThat((List<?>) call(bob, HttpMethod.GET, "/ai/autopilot", null, Map.class).getBody().get("offers")).isEmpty();
        // A follow-up drafted overnight for one of Alice's contacts: listed for her, set aside by her only.
        long lea = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Léa", "lastName", "Suivi", "clientId", aliceClientId), Map.class));
        dev.swirlit.indezy.model.AutopilotDraft draft = new dev.swirlit.indezy.model.AutopilotDraft();
        draft.setFreelanceId(alice.freelanceId());
        draft.setContactId(lea);
        draft.setSubject("Point sur la mission");
        draft.setBody("Bonjour Léa,");
        long draftId = autopilotDrafts.save(draft).getId();
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/ai/autopilot", null, Map.class).getBody().get("drafts"))
            .singleElement().satisfies(item -> assertThat(item).containsEntry("contact", "Léa Suivi").containsEntry("subject", "Point sur la mission").containsEntry("answer", false));
        assertThat(call(bob, HttpMethod.DELETE, "/ai/autopilot/drafts/" + draftId, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.DELETE, "/ai/autopilot/drafts/" + draftId, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat((List<?>) call(alice, HttpMethod.GET, "/ai/autopilot", null, Map.class).getBody().get("drafts")).isEmpty();
        // Léa answering after a follow-up was drafted: the draft leaves the list, pointless now.
        dev.swirlit.indezy.model.AutopilotDraft again = new dev.swirlit.indezy.model.AutopilotDraft();
        again.setFreelanceId(alice.freelanceId());
        again.setContactId(lea);
        again.setSubject("Point sur la mission");
        again.setBody("Bonjour Léa,");
        autopilotDrafts.save(again);
        assertThat((List<?>) call(alice, HttpMethod.GET, "/ai/autopilot", null, Map.class).getBody().get("drafts")).hasSize(1);
        call(alice, HttpMethod.POST, "/contacts/" + lea + "/interactions", Map.of("occurredOn", java.time.LocalDate.now().toString(),
            "channel", "PHONE", "direction", "INCOMING"), Map.class);
        assertThat((List<?>) call(alice, HttpMethod.GET, "/ai/autopilot", null, Map.class).getBody().get("drafts")).isEmpty();
        // An application prepared overnight for the offer: listed with its rate, set aside.
        dev.swirlit.indezy.model.AutopilotPack pack = new dev.swirlit.indezy.model.AutopilotPack();
        pack.setFreelanceId(alice.freelanceId());
        pack.setOfferId(offerId);
        pack.setSubject("Candidature Lead Kotlin");
        pack.setMessage("Bonjour,");
        pack.setScreening("Disponibilité — Janvier");
        pack.setRate(650);
        long packId = autopilotPacks.save(pack).getId();
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/ai/autopilot", null, Map.class).getBody().get("packs"))
            .singleElement().satisfies(item -> assertThat(item).containsEntry("title", "Lead Kotlin").containsEntry("rate", 650)
                .containsEntry("screening", List.of("Disponibilité — Janvier")));
        assertThat(call(bob, HttpMethod.DELETE, "/ai/autopilot/packs/" + packId, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.DELETE, "/ai/autopilot/packs/" + packId, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        jdbcTemplate.update("DELETE FROM offer_ai_verdicts WHERE offer_id = ?", offerId);
        jdbcTemplate.update("DELETE FROM job_offer_skills WHERE offer_id = ?", offerId);
        offers.deleteById(offerId);
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchesTheWorkspaceByMeaningAndWritesEachContactsProspectionEmail() {
        call(alice, HttpMethod.PUT, "/ai/key", Map.of("apiKey", "sk-ant-alice-own"), Map.class);
        // Bob has no records in his workspace yet: no AI asked.
        int asked = BODIES.size();
        assertThat(call(bob, HttpMethod.POST, "/ai/search", Map.of("q", "Kafka"), List.class).getBody()).isEmpty();
        assertThat(BODIES).hasSize(asked);
        assertThat(call(alice, HttpMethod.POST, "/ai/search", Map.of("q", " "), String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 650, "clientId", aliceClientId,
            "techStack", "Kafka"), Map.class));
        long note = idOf(call(alice, HttpMethod.POST, "/projects/" + project + "/notes", Map.of("content", "Parlé de Kafka avec Léa"), Map.class));
        List<Map<String, Object>> hits = call(alice, HttpMethod.POST, "/ai/search", Map.of("q", "Kafka"), List.class).getBody();
        // The records the AI named among those given, once each, the invented one left out.
        assertThat(hits).extracting(hit -> hit.get("kind") + " " + hit.get("why")).containsExactly("NOTE Kafka was discussed.", "OPPORTUNITY A Kafka mission.");
        assertThat(hits.getFirst()).containsEntry("noteId", (int) note).containsEntry("projectId", (int) project);
        assertThat(BODIES.getLast()).contains("<question>", "Kafka", "O" + project + " |", "N" + note + " |", "C" + aliceClientId + " |");
        // Bob's workspace has none of Alice's records.
        assertThat(call(bob, HttpMethod.POST, "/ai/search", Map.of("q", "Kafka"), List.class).getBody()).isEmpty();

        // Prospection: an agency's contact with an email gets their own message; a contact who is not one is refused.
        long agency = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Conseil Exemple", "city", "Lyon", "isFinal", false,
            "freelanceId", alice.freelanceId()), Map.class));
        long lea = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Léa", "lastName", "Martin", "email", "lea@conseil.example",
            "clientId", agency), Map.class));
        List<Map<String, Object>> written = call(alice, HttpMethod.POST, "/ai/prospection/messages", Map.of("subject", "Disponible en janvier",
            "body", "Bonjour,\n\nJe serai disponible en janvier.", "contactIds", List.of(lea)), List.class).getBody();
        assertThat(written).singleElement().satisfies(message -> assertThat(message).containsEntry("contactId", (int) lea)
            .containsEntry("body", "Bonjour, je serai disponible en janvier."));
        assertThat(BODIES.getLast()).contains("You adapt the email", "First name: Léa", "Disponible en janvier");
        assertThat(call(bob, HttpMethod.POST, "/ai/prospection/messages", Map.of("body", "Bonjour", "contactIds", List.of(lea)), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.POST, "/ai/prospection/messages", Map.of("body", "Bonjour", "contactIds", List.of()), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rewritesTheWholeCvThenRendersItAndWritesTheApprovedWordingBack() throws IOException {
        call(alice, HttpMethod.PUT, "/ai/key", Map.of("apiKey", "sk-ant-alice-own"), Map.class);
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "position", "Développeuse Java",
            "bio", "Dix ans de Java.", "skills", List.of("Java", "Kafka")), Map.class);
        long won = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650, "status", "WON", "clientId", aliceClientId,
            "startDate", "2025-03-01", "techStack", "Java, Kafka", "description", "Paie migrée vers Kafka."), Map.class));
        long position = idOf(call(alice, HttpMethod.POST, "/users/experiences", Map.of("employer", "Banque X", "title", "Développeuse",
            "startsOn", "2015-09-01", "endsOn", "2022-12-31", "description", "Paie en Java."), Map.class));

        Map<String, Object> rewrite = call(alice, HttpMethod.POST, "/ai/cv/rewrite", Map.of("positioning", "Staff Java / Kafka", "style", "TECHNICAL",
            "language", "FR"), Map.class).getBody();
        assertThat((Map<String, Object>) rewrite.get("headline")).containsEntry("after", "Lead Java / Kafka");
        assertThat((List<String>) rewrite.get("skills")).containsExactly("Kafka", "Java");
        assertThat((List<Map<String, Object>>) rewrite.get("positions")).singleElement().satisfies(item ->
            assertThat(item).containsEntry("id", (int) position).containsEntry("after", "Logiciel de paie en Java."));
        // Neither the author's name and contact, nor the clients and employers, go to the AI.
        assertThat(BODIES.getLast()).contains("Staff Java / Kafka", "technical depth", "Paie en Java.")
            .doesNotContain(aliceEmail, "Alice Corp", "Banque X", "Martin");

        // From the kept CV file too: its details reach the AI, what names Alice or her employer does not.
        assertThat(call(alice, HttpMethod.POST, "/ai/cv/rewrite", Map.of("fromFile", true), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        keepCv(dev.swirlit.indezy.ai.PostingPdfTextTest.pdf(false, "Alice Martin " + aliceEmail, "Banque X : paie de 3000 salariés migrée vers Kafka."));
        Map<String, Object> fromFile = call(alice, HttpMethod.POST, "/ai/cv/rewrite", Map.of("positioning", "Staff Java", "fromFile", true),
            Map.class).getBody();
        assertThat((String) fromFile.get("fileText")).contains("paie de 3000 salariés migrée vers Kafka").doesNotContain("Martin", "Banque X");
        assertThat(BODIES.getLast()).contains("<cv_file>", "paie de 3000 salari").doesNotContain(aliceEmail, "Banque X", "Martin");
        assertThat(call(alice, HttpMethod.POST, "/ai/dossier/posting/review?fromFile=true", Map.of("text", "Mission Kafka"), Map.class)
            .getBody().get("fileText")).isNotNull();
        assertThat(BODIES.getLast()).contains("You tailor", "<cv_file>").doesNotContain("Banque X");
        // Tailored to an opportunity, with the file too, or not.
        assertThat(call(alice, HttpMethod.POST, "/ai/dossier/" + won + "/review?fromFile=true", null, Map.class).getBody().get("fileText")).isNotNull();
        assertThat(BODIES.getLast()).contains("<cv_file>").doesNotContain("Banque X");
        assertThat(call(alice, HttpMethod.POST, "/ai/dossier/" + won + "/review", null, Map.class).getBody().get("fileText")).isNull();
        assertThat(BODIES.getLast()).doesNotContain("<cv_file>");

        // The reviewed wording as a PDF, without AI.
        int asked = BODIES.size();
        ResponseEntity<byte[]> pdf = call(alice, HttpMethod.POST, "/ai/cv/pdf?layout=NAMED&language=FR", Map.of("headline", "Lead Java / Kafka",
            "summary", "Dix ans de Java et de flux.", "skills", List.of("Kafka"), "positions", List.of(Map.of("number", 1, "description", "Logiciel de paie."))),
            byte[].class);
        assertThat(pdf.getHeaders().getContentType().toString()).isEqualTo("application/pdf");
        assertThat(text(pdf.getBody())).contains("Lead Java / Kafka", "Dix ans de Java et de flux.", "Logiciel de paie.");
        ResponseEntity<byte[]> word = call(alice, HttpMethod.POST, "/ai/cv/pdf?layout=ANONYMOUS&language=FR&format=DOCX", Map.of("headline", "Lead Java / Kafka"),
            byte[].class);
        assertThat(word.getHeaders().getContentDisposition().getFilename()).endsWith(".docx");
        assertThat(new String(dev.swirlit.indezy.pdf.BillingDocxTest.parts(word.getBody()).get("word/document.xml"),
            java.nio.charset.StandardCharsets.UTF_8)).contains("Lead Java / Kafka").doesNotContain("Martin");
        assertThat(BODIES).hasSize(asked);

        // Approved: the profile's headline and the past position change; another workspace's position is not touched.
        assertThat(call(alice, HttpMethod.PUT, "/ai/cv/profile", Map.of("headline", "Lead Java / Kafka", "positions",
            List.of(Map.of("id", position, "description", "Logiciel de paie en Java."))), String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(alice, HttpMethod.GET, "/users/profile", null, Map.class).getBody()).containsEntry("position", "Lead Java / Kafka")
            .containsEntry("bio", "Dix ans de Java.");
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/experiences", null, List.class).getBody())
            .anySatisfy(item -> assertThat(item).containsEntry("description", "Logiciel de paie en Java."));
        call(bob, HttpMethod.PUT, "/ai/cv/profile", Map.of("positions", List.of(Map.of("id", position, "description", "Volé"))), String.class);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/experiences", null, List.class).getBody())
            .noneSatisfy(item -> assertThat(item).containsEntry("description", "Volé"));
    }

    @Test
    void tailorsTheDossierToAFeedOfferOrAPastedPostingWithoutAddingItToThePipeline() throws IOException {
        call(alice, HttpMethod.PUT, "/ai/key", Map.of("apiKey", "sk-ant-alice-own"), Map.class);
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650, "status", "WON", "clientId", aliceClientId,
            "startDate", "2025-03-01", "techStack", "Java, Kafka", "description", "Paie migrée vers Kafka."), Map.class);
        Integer opportunities = jdbcTemplate.queryForObject("SELECT count(*) FROM projects", Integer.class);
        long offerId = offers.save(offer()).getId();

        ResponseEntity<byte[]> forOffer = call(alice, HttpMethod.POST, "/ai/offers/" + offerId + "/dossier?layout=ANONYMOUS&language=FR", null,
            byte[].class);
        assertThat(forOffer.getHeaders().getContentType().toString()).isEqualTo("application/pdf");
        assertThat(text(forOffer.getBody())).contains("Développeur Java tourné vers les flux de paie.").doesNotContain("Inventée", "Cobol");
        assertThat(BODIES.getLast()).contains("You tailor", "Role: Lead Kotlin", "Stack: Kotlin", "Sur site 5 jours")
            .doesNotContain(aliceEmail, "Alice Corp", "Conseil Z");

        ResponseEntity<byte[]> forPosting = call(alice, HttpMethod.POST, "/ai/dossier/posting?layout=NAMED&language=EN",
            Map.of("text", "Mission Kafka chez un assureur, 12 mois."), byte[].class);
        assertThat(forPosting.getHeaders().getContentType().toString()).isEqualTo("application/pdf");
        assertThat(BODIES.getLast()).contains("Answer in English", "Mission Kafka chez un assureur, 12 mois.").doesNotContain(aliceEmail, "Alice Corp");
        assertThat(call(alice, HttpMethod.POST, "/ai/dossier/posting", Map.of("text", " "), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.POST, "/ai/offers/0/dossier", null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        // Neither adds anything to the pipeline.
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM projects", Integer.class)).isEqualTo(opportunities);
        jdbcTemplate.update("DELETE FROM job_offer_skills WHERE offer_id = ?", offerId);
        offers.deleteById(offerId);
    }

    @Test
    @SuppressWarnings("unchecked")
    void reviewsATailoredDossierBlockByBlockAndRefinesOneBlockKeepingItsLockedPhrases() {
        call(alice, HttpMethod.PUT, "/ai/key", Map.of("apiKey", "sk-ant-alice-own"), Map.class);
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "position", "Développeuse Java",
            "bio", "Dix ans de Java.", "skills", List.of("Java", "Kafka")), Map.class);
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650, "status", "WON",
            "clientId", aliceClientId, "startDate", "2025-03-01", "techStack", "Java, Kafka", "description", "Paie migrée vers Kafka."), Map.class));

        Map<String, Object> review = call(alice, HttpMethod.POST, "/ai/dossier/" + project + "/review?language=FR", null, Map.class).getBody();
        assertThat((Map<String, Object>) review.get("headline")).containsEntry("before", "Développeuse Java").containsEntry("after", "Développeuse Java");
        assertThat((Map<String, Object>) review.get("summary")).containsEntry("after", "Développeur Java tourné vers les flux de paie.");
        assertThat((List<Map<String, Object>>) review.get("missions")).first().satisfies(item ->
            assertThat(item).containsEntry("before", "Paie migrée vers Kafka.").containsEntry("after", "Migration de la paie vers Kafka, au cœur des flux."));
        assertThat(BODIES.getLast()).contains("You tailor", "Role: Lead Java").doesNotContain(aliceEmail, "Alice Corp", "Martin");
        assertThat((Map<String, Object>) review.get("coverage")).containsEntry("covered", List.of("Java", "Kafka")).containsEntry("gaps", List.of());
        assertThat(call(bob, HttpMethod.POST, "/ai/dossier/" + project + "/review", null, String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);

        long offerId = offers.save(offer()).getId();
        assertThat((Map<String, Object>) call(alice, HttpMethod.POST, "/ai/offers/" + offerId + "/dossier/review", null, Map.class).getBody()
            .get("coverage")).containsEntry("gaps", List.of("Kotlin"));
        assertThat(BODIES.getLast()).contains("Role: Lead Kotlin");
        assertThat(call(alice, HttpMethod.POST, "/ai/dossier/posting/review?language=EN", Map.of("text", "Mission Kafka, 12 mois."), Map.class)
            .getBody()).containsKey("missions");
        assertThat(BODIES.getLast()).contains("Answer in English", "Mission Kafka, 12 mois.");
        jdbcTemplate.update("DELETE FROM job_offer_skills WHERE offer_id = ?", offerId);
        offers.deleteById(offerId);

        // One block refined, a locked phrase kept; one the AI dropped is refused.
        assertThat(call(alice, HttpMethod.POST, "/ai/cv/refine", Map.of("text", "Paie migrée vers Kafka.", "refinement", "HIGHLIGHT",
            "focus", "Kafka", "locked", List.of("Kafka")), Map.class).getBody()).containsEntry("text", "Migration de la paie vers Kafka.");
        assertThat(BODIES.getLast()).contains("You refine one block", "Bring out Kafka", "<locked>\\n- Kafka\\n</locked>");
        ResponseEntity<Map> refused = call(alice, HttpMethod.POST, "/ai/cv/refine", Map.of("text", "Paie migrée vers Kafka.",
            "refinement", "SHORTER", "locked", List.of("Paie migrée")), Map.class);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(refused.getBody()).containsEntry("message", "The AI changed a locked phrase: refine the block again or edit it by hand");
        assertThat(call(alice, HttpMethod.POST, "/ai/cv/refine", Map.of("text", " ", "refinement", "SHORTER"), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        // Impact questions on the vague blocks, one answered and woven in.
        assertThat(call(alice, HttpMethod.POST, "/ai/cv/questions", Map.of("blocks", List.of(Map.of("key", "mission-1", "text", "Paie migrée vers Kafka.")),
            "language", "FR"), List.class).getBody()).containsExactly(Map.of("key", "mission-1", "question", "Combien de flux migrés ?"));
        assertThat(BODIES.getLast()).contains("<block key=\\\"mission-1\\\">");
        assertThat(call(alice, HttpMethod.POST, "/ai/cv/questions", Map.of("blocks", List.of()), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        call(alice, HttpMethod.POST, "/ai/cv/refine", Map.of("text", "Paie migrée vers Kafka.", "refinement", "WEAVE", "answer", "12 flux"), Map.class);
        assertThat(BODIES.getLast()).contains("Weave the freelancer's answer", "<answer>\\n12 flux\\n</answer>");
    }

    @Test
    @SuppressWarnings("unchecked")
    void writesACvProfilesTwinInTheOtherLanguageDrawnWhenThatLanguageIsAsked() throws IOException {
        call(alice, HttpMethod.PUT, "/ai/key", Map.of("apiKey", "sk-ant-alice-own"), Map.class);
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "position", "Développeuse",
            "bio", "Dix ans de Java.", "skills", List.of("Java", "Kafka")), Map.class);
        long mission = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 650, "status", "WON",
            "clientId", aliceClientId, "startDate", "2025-03-01", "techStack", "Kafka", "description", "Flux de paie."), Map.class));
        long profile = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "headline", "Lead Kafka",
            "availability", "Dès le 5 janvier", "dailyRate", 650), Map.class));

        Map<String, Object> twin = call(alice, HttpMethod.POST, "/users/cv-profiles/" + profile + "/translate", null, Map.class).getBody();
        // The availability is translated with the rest; the rate stays.
        assertThat(twin).containsEntry("availability", "From 5 January").containsEntry("dailyRate", 650);
        assertThat(twin).containsEntry("name", "Backend (EN)").containsEntry("language", "EN").containsEntry("headline", "Kafka lead")
            .containsEntry("summary", "Ten years of Java.").containsEntry("twinId", (int) profile).containsEntry("isDefault", false);
        // The mission the AI did not translate keeps its wording; no name, contact or client went to the AI.
        assertThat((List<Map<String, Object>>) twin.get("missions")).containsExactly(Map.of("id", (int) mission, "text", "Flux de paie."));
        assertThat(BODIES.getLast()).contains("Translate into English", "<block key=\\\"headline\\\">", "Flux de paie.")
            .doesNotContain("Martin", aliceEmail, "Alice Corp");
        long twinId = ((Number) twin.get("id")).longValue();

        // Asked in English, the French profile's dossier is its twin's; translated again, the same twin is rewritten.
        assertThat(text(call(alice, HttpMethod.GET, "/users/cv-profiles/" + profile + "/dossier?language=EN", null, byte[].class).getBody()))
            .contains("Kafka lead", "Skills profile");
        assertThat(text(call(alice, HttpMethod.GET, "/users/dossier?language=EN", null, byte[].class).getBody())).contains("Kafka lead");
        assertThat(call(alice, HttpMethod.POST, "/users/cv-profiles/" + profile + "/translate", null, Map.class).getBody()).containsEntry("id", (int) twinId);
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles", null, List.class).getBody()).hasSize(2);
        // Deleting one leaves the other without a twin.
        call(alice, HttpMethod.DELETE, "/users/cv-profiles/" + twinId, null, String.class);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/cv-profiles", null, List.class).getBody()).singleElement()
            .satisfies(left -> assertThat(left).containsEntry("twinId", null));
        assertThat(call(bob, HttpMethod.POST, "/users/cv-profiles/" + profile + "/translate", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @SuppressWarnings("unchecked")
    void readsPdfsPolishesMessagesAndSuggestsRates() throws IOException {
        // Alice's own key: no allowance to mind here.
        call(alice, HttpMethod.PUT, "/ai/key", Map.of("apiKey", "sk-ant-alice-own"), Map.class);
        // A posting saved as a PDF gives its text to check, without AI; anything else is refused.
        org.springframework.util.LinkedMultiValueMap<String, Object> form = new org.springframework.util.LinkedMultiValueMap<>();
        form.add("file", new org.springframework.core.io.ByteArrayResource(dev.swirlit.indezy.ai.PostingPdfTextTest.pdf(false, "Mission Kafka")) {
            @Override
            public String getFilename() {
                return "annonce.pdf";
            }
        });
        int before = BODIES.size();
        HttpHeaders multipart = new HttpHeaders();
        multipart.setBearerAuth(alice.token());
        multipart.setContentType(MediaType.MULTIPART_FORM_DATA);
        assertThat(exchange("/ai/posting/pdf", HttpMethod.POST, new HttpEntity<>(form, multipart), Map.class).getBody())
            .containsEntry("text", "Mission Kafka").containsEntry("cut", false);
        assertThat(BODIES).hasSize(before);
        org.springframework.util.LinkedMultiValueMap<String, Object> notPdf = new org.springframework.util.LinkedMultiValueMap<>();
        notPdf.add("file", new org.springframework.core.io.ByteArrayResource("hello".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return "annonce.pdf";
            }
        });
        assertThat(exchange("/ai/posting/pdf", HttpMethod.POST, new HttpEntity<>(notPdf, multipart), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        // A message polished in the tone asked, its variables kept; one whose variables the AI lost is refused.
        assertThat(call(alice, HttpMethod.POST, "/ai/polish", Map.of("subject", "point mission", "body", "bonjour {{ firstName }}, ou en est on",
            "tone", "FORMAL"), Map.class).getBody()).containsEntry("subject", "Point sur la mission")
            .containsEntry("body", "Bonjour {{firstName}},\n\nOù en est-on ?");
        assertThat(BODIES.getLast()).contains("more formal", "ou en est on");
        assertThat(call(alice, HttpMethod.POST, "/ai/polish", Map.of("body", "bonjour {{firstName}}, {{myName}}"), Map.class).getBody())
            .containsEntry("message", "The AI changed the message's variables: polish it again or edit it by hand");
        assertThat(call(alice, HttpMethod.POST, "/ai/polish", Map.of("body", " "), String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // A negotiation prepared: the ESN's margin from its client rate, the walk-away kept at most at the counter-offer.
        long negotiated = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 600, "clientDailyRate", 750,
            "status", "OFFER", "clientId", aliceClientId, "techStack", "Kafka"), Map.class));
        Map<String, Object> preparation = call(alice, HttpMethod.POST, "/ai/negotiation/" + negotiated + "?language=FR", null, Map.class).getBody();
        assertThat(preparation).containsEntry("counterOffer", 680).containsEntry("walkAway", 680).containsEntry("marginEuros", 150)
            .containsEntry("marginPercent", 20).containsEntry("strategy", "Ancrer haut.");
        assertThat((List<String>) preparation.get("arguments")).containsExactly("Kafka rare");
        assertThat(BODIES.getLast()).contains("Rate offered: 600 EUR", "Rate the client pays the ESN: 750 EUR", "20 % of the client rate");
        assertThat(call(bob, HttpMethod.POST, "/ai/negotiation/" + negotiated, null, String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);

        // An application pack for a feed offer: the LinkedIn message cut to 300 characters, without a subject; an email keeps it.
        long packed = offers.save(offer()).getId();
        Map<String, Object> linkedin = call(alice, HttpMethod.POST, "/ai/offers/" + packed + "/pack?channel=LINKEDIN&language=FR", null,
            Map.class).getBody();
        assertThat((String) linkedin.get("message")).hasSizeLessThanOrEqualTo(300).endsWith("…");
        assertThat(linkedin).containsEntry("subject", "").containsEntry("rate", 620);
        assertThat((List<Map<String, Object>>) linkedin.get("screening")).hasSize(1);
        assertThat((List<String>) linkedin.get("rateReasons")).containsExactly("Kotlin rare");
        assertThat(BODIES.getLast()).contains("a LinkedIn message of 300 characters", "Lead Kotlin");
        assertThat(call(alice, HttpMethod.POST, "/ai/offers/" + packed + "/pack", null, Map.class).getBody())
            .containsEntry("subject", "Candidature Lead Kotlin");
        jdbcTemplate.update("DELETE FROM job_offer_skills WHERE offer_id = ?", packed);
        offers.deleteById(packed);

        // The next interview prepared from the opportunity, its steps and the profile; blank points dropped.
        Map<String, Object> interview = call(alice, HttpMethod.POST, "/ai/interview/" + negotiated + "?language=FR", null, Map.class).getBody();
        assertThat((List<Map<String, Object>>) interview.get("technical")).extracting(question -> question.get("question"))
            .containsExactly("Kafka exactly-once ?");
        assertThat((List<Map<String, Object>>) interview.get("behavioural")).first().asInstanceOf(
            org.assertj.core.api.InstanceOfAssertFactories.MAP).containsEntry("hint", "");
        assertThat(interview).containsEntry("pitch", "Bonjour, je suis Alice.");
        assertThat((List<String>) interview.get("toAsk")).containsExactly("Taille de l'équipe ?");
        assertThat(BODIES.getLast()).contains("You coach", "Lead Kafka", "<steps>");
        // The debrief turned into what comes next: the next round named, blank steps dropped, the thank-you trimmed.
        Map<String, Object> debrief = call(alice, HttpMethod.POST, "/ai/interview/" + negotiated + "/debrief?language=FR",
            Map.of("notes", "Bon feeling, un entretien technique la semaine prochaine, ils veulent deux références."), Map.class).getBody();
        assertThat(debrief).containsEntry("outcome", "NEXT_ROUND").containsEntry("nextRound", "Entretien technique").containsEntry("reason", null)
            .containsEntry("thankYouSubject", "Merci pour l'échange").containsEntry("thankYouBody", "Bonjour, merci pour ce temps.");
        assertThat((List<String>) debrief.get("nextSteps")).containsExactly("Envoyer deux références");
        assertThat(BODIES.getLast()).contains("<debrief>", "deux références", "Lead Kafka");
        assertThat(call(alice, HttpMethod.POST, "/ai/interview/" + negotiated + "/debrief", Map.of("notes", " "), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(bob, HttpMethod.POST, "/ai/interview/" + negotiated + "/debrief", Map.of("notes", "x"), String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);

        // The availability announced from the day after the running mission ends.
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Java", "dailyRate", 650, "status", "WON", "clientId", aliceClientId,
            "startDate", java.time.LocalDate.now().minusMonths(1).toString(), "durationInMonths", 3), Map.class);
        Map<String, Object> announcement = call(alice, HttpMethod.POST, "/ai/availability?language=FR", null, Map.class).getBody();
        assertThat(announcement).containsEntry("linkedin", "Disponible bientôt pour une mission Java.").containsEntry("network", "Dispo en janvier.")
            .containsEntry("availableFrom", java.time.LocalDate.now().minusMonths(1).plusMonths(3).toString());
        assertThat(BODIES.getLast()).contains("You write the posts", "Available from: ");

        // A CV read into the profile's fields, nothing kept; a file that is not a CV is refused.
        org.springframework.util.LinkedMultiValueMap<String, Object> cv = new org.springframework.util.LinkedMultiValueMap<>();
        cv.add("file", new org.springframework.core.io.ByteArrayResource(dev.swirlit.indezy.ai.PostingPdfTextTest.pdf(false, "Alice Martin",
            "Lead Java, 10 ans")) {
            @Override
            public String getFilename() {
                return "cv.pdf";
            }
        });
        Map<String, Object> read = exchange("/ai/profile-import", HttpMethod.POST, new HttpEntity<>(cv, multipart), Map.class).getBody();
        assertThat(read).containsEntry("firstName", "Alice").containsEntry("lastName", "Martin").containsEntry("phone", null)
            .containsEntry("position", "Lead Java").containsEntry("languages", List.of("Anglais"));
        assertThat((List<Map<String, Object>>) read.get("skills")).extracting(skill -> skill.get("name") + ":" + skill.get("years"))
            .containsExactly("Java:10", "Kafka:50");
        assertThat((List<Map<String, Object>>) read.get("skills")).extracting(skill -> skill.get("level")).containsExactly("EXPERT", null);
        // Certifications named once, their dates read where they can be.
        assertThat((List<Map<String, Object>>) read.get("certifications")).extracting(certification -> certification.get("name") + ":" +
            certification.get("authority") + ":" + certification.get("obtainedOn") + ":" + certification.get("expiresOn"))
            .containsExactly("AWS Solutions Architect:null:2024-03-01:null");
        assertThat((List<Map<String, Object>>) read.get("positions")).extracting(position -> position.get("employer") + ":" +
            position.get("startsOn") + ":" + position.get("endsOn")).containsExactly("Banque X:2015-09-01:null");
        assertThat((List<Map<String, Object>>) read.get("education")).extracting(school -> school.get("school") + ":" + school.get("degree") +
            ":" + school.get("startYear") + ":" + school.get("endYear")).containsExactly("INSA Lyon:null:2010:0");
        assertThat(BODIES.getLast()).contains("<cv>", "Lead Java, 10 ans");
        // A CV in Word's old format is read for its text too.
        org.springframework.util.LinkedMultiValueMap<String, Object> doc = new org.springframework.util.LinkedMultiValueMap<>();
        doc.add("file", new org.springframework.core.io.ByteArrayResource(dev.swirlit.indezy.media.WordDocTextTest.cv()) {
            @Override
            public String getFilename() {
                return "cv-alice.doc";
            }
        });
        assertThat(exchange("/ai/profile-import", HttpMethod.POST, new HttpEntity<>(doc, multipart), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        assertThat(BODIES.getLast()).contains("<cv>", "Lead Java freelance", "Compétences : Java, Kafka");
        assertThat(exchange("/ai/profile-import", HttpMethod.POST, new HttpEntity<>(notPdf, multipart), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        // What Alice looks for, read into the feed's filters: the regions by their code, what was not said left out.
        Map<String, Object> brief = call(alice, HttpMethod.POST, "/ai/offer-brief", Map.of("text", "Java Kafka, 650 € minimum, 2 jours de télétravail, " +
            "Île-de-France, pas de banque, avant mars"), Map.class).getBody();
        assertThat((List<String>) brief.get("skills")).containsExactly("Java", "Kafka");
        assertThat(brief).containsEntry("rateMin", 650).containsEntry("minRemoteDays", 2).containsEntry("regions", List.of("11"))
            .containsEntry("startBefore", "2027-03-01").containsEntry("durationMin", null).containsEntry("q", null)
            .containsEntry("avoid", List.of("banque")).containsEntry("workModes", List.of("HYBRID"));
        assertThat(call(alice, HttpMethod.POST, "/ai/offer-brief", Map.of("text", " "), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        // A rate suggested for an opportunity being written, its range kept around the rate.
        Map<String, Object> rate = call(alice, HttpMethod.POST, "/ai/rate", Map.of("role", "Lead Kafka", "techStack", "Kafka, Java",
            "workMode", "REMOTE", "durationInMonths", 6, "language", "FR"), Map.class).getBody();
        assertThat(rate).containsEntry("rate", 700).containsEntry("low", 650).containsEntry("high", 700).containsEntry("marketMedian", 0);
        assertThat((List<String>) rate.get("reasons")).containsExactly("Kafka est rare");
        assertThat(BODIES.getLast()).contains("Lead Kafka", "Kafka, Java", "REMOTE", "6 months");
        assertThat(call(alice, HttpMethod.POST, "/ai/rate", Map.of("role", "x".repeat(301)), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private void keepCv(byte[] pdf) {
        org.springframework.util.LinkedMultiValueMap<String, Object> form = new org.springframework.util.LinkedMultiValueMap<>();
        form.add("file", new org.springframework.core.io.ByteArrayResource(pdf) {
            @Override
            public String getFilename() {
                return "cv.pdf";
            }
        });
        HttpHeaders multipart = new HttpHeaders();
        multipart.setBearerAuth(alice.token());
        multipart.setContentType(MediaType.MULTIPART_FORM_DATA);
        assertThat(exchange("/users/cv", HttpMethod.POST, new HttpEntity<>(form, multipart), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Autowired
    private dev.swirlit.indezy.ai.AiUsageRecorder usageRecorder;

    @Test
    void countsEveryRequestWhenSeveralAreCountedAtOnce() throws Exception {
        Long userId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, aliceEmail);
        dev.swirlit.indezy.ai.AiUsageRecorder.Request request = new dev.swirlit.indezy.ai.AiUsageRecorder.Request(userId, "2099-01",
            dev.swirlit.indezy.ai.AiFeature.FIT, false, 10, 2, 7);
        usageRecorder.count(request);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            List<java.util.concurrent.Future<?>> runs = new java.util.ArrayList<>();
            for (int thread = 0; thread < 8; thread++) {
                runs.add(pool.submit(() -> {
                    for (int count = 0; count < 10; count++) {
                        usageRecorder.count(request);
                    }
                }));
            }
            for (java.util.concurrent.Future<?> run : runs) {
                run.get(60, java.util.concurrent.TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        // None lost to another counted at the same moment.
        assertThat(jdbcTemplate.queryForMap("SELECT requests, input_tokens, output_tokens, cost_micros FROM ai_usage WHERE user_id = ? AND " +
            "usage_month = '2099-01'", userId)).containsEntry("REQUESTS", 81L).containsEntry("INPUT_TOKENS", 810L)
            .containsEntry("OUTPUT_TOKENS", 162L).containsEntry("COST_MICROS", 567L);
    }
}
