package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.service.FacturXCheckerService;
import dev.swirlit.indezy.service.FacturXCheckerService.CheckReport;
import dev.swirlit.indezy.service.RecentAttempts;
import dev.swirlit.indezy.util.ClientAddress;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;

/**
 * Stateless public Factur-X & French Invoice Compliance Checker endpoint (10 checks/hour per IP, max 5 MB PDF,
 * checked purely in memory and immediately discarded).
 */
@RestController
@RequestMapping("/public/tools")
@RequiredArgsConstructor
@Tag(name = "Public Compliance Tools", description = "Stateless Factur-X & French invoice compliance verification")
public class PublicFacturXCheckerController {

    private static final int CHECKS_PER_HOUR = 10;

    private final FacturXCheckerService checker;
    private final Clock clock;
    private final RecentAttempts limiter = new RecentAttempts(CHECKS_PER_HOUR, Duration.ofHours(1), 5_000);

    @PostMapping(value = "/facturx-check", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Verify PDF/A-3, embedded Factur-X XML, totals consistency and mandatory French mentions in memory")
    public ResponseEntity<CheckReport> check(@RequestPart("file") MultipartFile file, HttpServletRequest http) throws IOException {
        String ip = ClientAddress.of(http);
        if (!limiter.tryAcquire(ip, clock.instant())) {
            throw new TooManyRequestsException("Rate limit exceeded (10 checks per hour). Please try again later.", Duration.ofHours(1));
        }
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Please upload a PDF file");
        }
        if (file.getSize() > FacturXCheckerService.MAX_BYTES) {
            throw new IllegalArgumentException("PDF exceeds the 5 MB limit");
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(checker.check(file.getBytes()));
    }
}
