package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.PublicProfileDto;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.service.PublicProfileService;
import dev.swirlit.indezy.service.RecentAttempts;
import dev.swirlit.indezy.util.ClientAddress;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;

@RestController
@RequestMapping("/public/profiles")
@RequiredArgsConstructor
@Tag(name = "Public profiles", description = "Freelancers' profiles shown to anyone with the link")
public class PublicProfileController {

    private static final int CV_DOWNLOADS_PER_MINUTE = 20;

    private final PublicProfileService profiles;
    private final RecentAttempts cvLimiter = new RecentAttempts(CV_DOWNLOADS_PER_MINUTE, Duration.ofMinutes(1), 2_000);

    @Operation(summary = "A public profile by its address name", description = "404 for an unknown name and a profile turned off alike")
    @GetMapping("/{slug}")
    public PublicProfileDto view(@PathVariable String slug) {
        return profiles.view(slug);
    }

    @Operation(summary = "Download the public CV/dossier PDF or kept CV attached to a public profile")
    @GetMapping("/{slug}/cv.pdf")
    public ResponseEntity<byte[]> publicCv(@PathVariable String slug, HttpServletRequest http) {
        if (!cvLimiter.tryAcquire(ClientAddress.of(http), Instant.now())) {
            throw new TooManyRequestsException("Too many CV downloads: try again shortly", Duration.ofMinutes(1));
        }
        PublicProfileService.PublicCvDownload download = profiles.publicCvFile(slug);
        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        headers.setContentType(org.springframework.http.MediaType.parseMediaType(
            download.contentType() == null ? "application/pdf" : download.contentType()));
        headers.setContentDisposition(org.springframework.http.ContentDisposition.attachment().filename(download.fileName()).build());
        return ResponseEntity.ok().headers(headers).body(download.content());
    }
}
