package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.service.FacturXCheckerService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PublicFacturXCheckerControllerTest {

    @Test
    void coversNullEmptyOversizedValidAndRateLimitedChecks() throws Exception {
        FacturXCheckerService checker = mock(FacturXCheckerService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-11-15T10:00:00Z"), ZoneOffset.UTC);
        PublicFacturXCheckerController controller = new PublicFacturXCheckerController(checker, clock);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("203.0.113.5");

        assertThatThrownBy(() -> controller.check(null, req)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.check(new MockMultipartFile("file", new byte[0]), req))
            .isInstanceOf(IllegalArgumentException.class);

        MultipartFile huge = mock(MultipartFile.class);
        when(huge.isEmpty()).thenReturn(false);
        when(huge.getSize()).thenReturn((long) FacturXCheckerService.MAX_BYTES + 1);
        assertThatThrownBy(() -> controller.check(huge, req)).isInstanceOf(IllegalArgumentException.class);

        FacturXCheckerService.CheckReport report = mock(FacturXCheckerService.CheckReport.class);
        when(checker.check(any())).thenReturn(report);
        MockMultipartFile ok = new MockMultipartFile("file", "inv.pdf", "application/pdf", new byte[] {1, 2, 3});
        assertThat(controller.check(ok, req).getBody()).isSameAs(report);

        // 4 attempts already consumed out of 10/hour -> consume remaining 6, then 11th throws 429
        for (int i = 0; i < 6; i++) {
            controller.check(ok, req);
        }
        assertThatThrownBy(() -> controller.check(ok, req)).isInstanceOf(TooManyRequestsException.class);
    }
}
