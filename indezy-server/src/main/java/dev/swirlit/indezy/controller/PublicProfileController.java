package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.PublicProfileDto;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.service.PublicProfileService;
import dev.swirlit.indezy.service.RecentAttempts;
import dev.swirlit.indezy.util.ClientAddress;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;

@RestController
@RequestMapping("/public/profiles")
@RequiredArgsConstructor
@Validated
@Tag(name = "Public profiles", description = "Freelancers' profiles shown to anyone with the link")
public class PublicProfileController {

    private static final int CV_DOWNLOADS_PER_MINUTE = 20;

    private final PublicProfileService profiles;
    private final RecentAttempts cvLimiter = new RecentAttempts(CV_DOWNLOADS_PER_MINUTE, Duration.ofMinutes(1), 2_000);
    private Clock clock = Clock.systemUTC();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setClock(Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    @Operation(summary = "A public profile by its address name", description = "404 for an unknown name and a profile turned off alike")
    @GetMapping("/{slug}")
    public PublicProfileDto view(@PathVariable @Size(max = 160) String slug) {
        return profiles.view(slug);
    }

    @Operation(summary = "Download the public CV/dossier PDF or kept CV attached to a public profile")
    @GetMapping("/{slug}/cv.pdf")
    public ResponseEntity<byte[]> publicCv(@PathVariable @Size(max = 160) String slug, HttpServletRequest http) {
        if (!cvLimiter.tryAcquire(ClientAddress.of(http), clock.instant())) {
            throw new TooManyRequestsException("Too many CV downloads: try again shortly", Duration.ofMinutes(1));
        }
        PublicProfileService.PublicCvDownload download = profiles.publicCvFile(slug);
        String contentType = download.contentType() == null ? "application/pdf" : download.contentType();
        return DocumentResponses.of(download.fileName(), contentType, download.content(), false);
    }
}
