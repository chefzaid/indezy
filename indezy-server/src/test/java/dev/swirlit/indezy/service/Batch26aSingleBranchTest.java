package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminProperties;
import dev.swirlit.indezy.ai.AiFeature;
import dev.swirlit.indezy.ai.AiProperties;
import dev.swirlit.indezy.config.OpenApiConfig;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.push.PushController;
import dev.swirlit.indezy.push.PushDtos;
import dev.swirlit.indezy.push.PushEvent;
import dev.swirlit.indezy.push.PushProperties;
import dev.swirlit.indezy.push.PushService;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkBookmarkRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkMessageRepository;
import dev.swirlit.indezy.repository.NetworkMissionTakeRepository;
import dev.swirlit.indezy.repository.NetworkPostImpressionRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.ProfileCvRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.scraping.GeoLocator;
import dev.swirlit.indezy.scraping.Json;
import dev.swirlit.indezy.scraping.OfferFingerprint;
import dev.swirlit.indezy.scraping.PageFacts;
import dev.swirlit.indezy.scraping.RobotsRules;
import dev.swirlit.indezy.tax.KilometreScale;
import dev.swirlit.indezy.util.AttachmentTypes;
import dev.swirlit.indezy.util.BankStatementCsv;
import dev.swirlit.indezy.util.ExpiringCache;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Batch26aSingleBranchTest {

    @Test
    void coversConfigPropertiesPushControllerAndScrapingUtilities() {
        assertThat(new AdminProperties(Arrays.asList(null, "  ", "Admin@Test.com")).emails()).containsExactly("admin@test.com");

        AiProperties aiProps = new AiProperties("sk-key", null, null, 10, 100, Map.of("CHAT", "   "));
        assertThat(aiProps.model(AiFeature.CHAT)).isNotBlank();

        @SuppressWarnings("unchecked")
        ObjectProvider<BuildProperties> absentBuild = mock(ObjectProvider.class);
        when(absentBuild.getIfAvailable()).thenReturn(null);
        OpenApiConfig openApiConfig = new OpenApiConfig();
        ReflectionTestUtils.setField(openApiConfig, "contextPath", "/api");
        assertThat(openApiConfig.customOpenAPI(absentBuild).getInfo().getVersion()).isEqualTo("development");

        assertThat(new PushProperties("pub", "   ").configured()).isFalse();
        assertThat(new PushProperties("pub", null).configured()).isFalse();
        assertThat(new PushProperties("   ", "priv").configured()).isFalse();

        PushService push = mock(PushService.class);
        PushController pushController = new PushController(push);
        assertThatThrownBy(() -> pushController.setEvents(null, null)).isInstanceOf(IllegalArgumentException.class);
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(7L, null, List.of()));
        try {
            pushController.key();
            pushController.events();
            pushController.setEvents(Map.of(PushEvent.values()[0], true), null);
            pushController.listSubscriptions();
            pushController.subscribe(new PushDtos.Subscription("https://push.test/1", new PushDtos.Keys("p256", "auth")));
            pushController.deleteSubscription(1L);
            pushController.unsubscribe(new PushDtos.Unsubscription("https://push.test/1"));
            pushController.sendTest();
            verify(push).sendTest(7L);
        } finally {
            SecurityContextHolder.clearContext();
        }

        assertThatThrownBy(() -> Json.parseFirst("   ")).isInstanceOf(IOException.class);
        assertThat(OfferFingerprint.publisherKey(OfferSite.values()[0], "Lead Java Developer", "   ")).isNotBlank();
        assertThat(PageFacts.of(Jsoup.parse("<div class='i'><span class='k'>K</span></div>").select(".i"), ".k", ".v")).isEmpty();

        RobotsRules tieRules = RobotsRules.parse("User-agent: *\nAllow: /jobs\nDisallow: /jobs\n", "IndezyBot");
        assertThat(tieRules.allows("/jobs")).isTrue();
    }

    @Test
    void coversNetworkServicesMapProfileCvAndWebhookUtilities() throws Exception {
        Clock clock = Clock.fixed(Instant.parse("2026-11-10T10:00:00Z"), ZoneOffset.UTC);

        NetworkAnalyticsService analytics = new NetworkAnalyticsService(
            mock(NetworkService.class), mock(NetworkPostRepository.class), mock(NetworkPostImpressionRepository.class),
            mock(NetworkBookmarkRepository.class), mock(NetworkFollowRepository.class),
            mock(NetworkMissionTakeRepository.class), clock);
        analytics.shown(1L, Arrays.asList((Long) null));

        NetworkConversationRepository convRepo = mock(NetworkConversationRepository.class);
        when(convRepo.countByCreatedByAndCreatedAtAfter(eq(1L), any())).thenReturn(0L);
        when(convRepo.countByCreatedByAndRequestStatusIsNotNullAndCreatedAtAfter(eq(1L), any()))
            .thenReturn((long) NetworkMessageLimits.REQUESTS_PER_DAY);
        NetworkMessageLimits limits = new NetworkMessageLimits(
            mock(NetworkLimits.class), mock(NetworkMessageRepository.class), convRepo, clock);
        assertThatThrownBy(() -> limits.request(1L)).isInstanceOf(TooManyRequestsException.class);

        FreelanceRepository flRepo = mock(FreelanceRepository.class);
        ProjectRepository projRepo = mock(ProjectRepository.class);
        Freelance fl = new Freelance();
        fl.setId(1L);
        Project p = new Project();
        p.setId(10L);
        p.setRole("Java");
        p.setPricingKind(null);
        when(flRepo.findById(1L)).thenReturn(Optional.of(fl));
        when(projRepo.findByFreelanceId(1L)).thenReturn(List.of(p));
        OpportunityMapService mapSvc = new OpportunityMapService(flRepo, projRepo, mock(GeoLocator.class), Transactions.inline());
        assertThat(mapSvc.map(1L)).isNotNull();

        // ProfileCvService rejects a valid NetworkDocuments spreadsheet (.xlsx) because FORMATS only allows pdf/docx/odt
        java.io.ByteArrayOutputStream xlsxOut = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(xlsxOut)) {
            zos.putNextEntry(new ZipEntry("xl/workbook.xml"));
            zos.write("<workbook/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        ProfileCvService cvService = new ProfileCvService(
            mock(ProfileCvRepository.class), mock(MalwareScanner.class), Transactions.inline());
        assertThatThrownBy(() -> cvService.keep(1L, "cv.xlsx", xlsxOut.toByteArray()))
            .isInstanceOf(FieldRejectedException.class);

        WebhookAddresses addresses = new WebhookAddresses(false);
        assertThatThrownBy(() -> addresses.requireValid("https://93.184.216.34:8443/hook"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(addresses.requireValid("https://93.184.216.34:443/hook").getPort()).isEqualTo(443);

        Quote quote = new Quote();
        quote.setCurrency(null);
        assertThat(WebhookPayloads.quote(quote)).containsEntry("currency", "EUR");
        assertThat(PostingSite.of(URI.create("mailto:test@example.com")).name()).isEmpty();
    }

    @Test
    void coversKilometreScaleAttachmentTypesBankStatementCsvAndExpiringCache() {
        assertThat(KilometreScale.amount(VehicleType.MOTORCYCLE, null, BigDecimal.valueOf(1000), false))
            .isEqualByComparingTo("395.00");

        assertThat(AttachmentTypes.detect("a.gif", "GIF87a123456".getBytes(StandardCharsets.US_ASCII))).isPresent();
        assertThat(AttachmentTypes.detect("b.gif", "GIF89a123456".getBytes(StandardCharsets.US_ASCII))).isPresent();

        // BankStatementCsv with > MAX_LINES rows and final row without trailing newline
        StringBuilder csv = new StringBuilder("Date;Libelle;Montant\n");
        for (int i = 0; i < BankStatementCsv.MAX_LINES + 1; i++) {
            csv.append("01/11/2026;Virement ").append(i).append(";100,00\n");
        }
        csv.append("01/11/2026;Overflow;50,00");
        assertThat(BankStatementCsv.credits(csv.toString())).hasSize(BankStatementCsv.MAX_LINES - 1);

        // ExpiringCache: expired entry refreshed on get()
        ExpiringCache<String, String> cache = new ExpiringCache<>(Duration.ofMinutes(5), 4);
        Instant t0 = Instant.parse("2026-11-10T10:00:00Z");
        assertThat(cache.get("k", t0, k -> "v1")).isEqualTo("v1");
        assertThat(cache.get("k", t0.plus(Duration.ofMinutes(10)), k -> "v2")).isEqualTo("v2");
    }
}
