package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.EmploymentStatus;
import dev.swirlit.indezy.model.enums.SignInMethod;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.AccountSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end verification of cumulative per-user storage quota across upload surfaces, 413 enforcement,
 * quota reclamation on delete, and real HTTP 429 rate limiting with Retry-After.
 */
@SpringBootTest(properties = {
    "indezy.security.permit-all=false",
    "indezy.storage.quota-bytes=2048",
    "indezy.rate-limit.api-per-minute=8",
    "indezy.rate-limit.heavy-per-minute=8"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StorageQuotaAndRateLimitIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private FreelanceRepository freelanceRepository;
    @Autowired private AccountSessionService accountSessions;

    private String openSessionToken(String email) {
        User user = userRepository.findByEmail(email).orElseGet(() -> {
            User u = new User();
            u.setFirstName("Quota");
            u.setLastName("Tester");
            u.setEmail(email);
            u.setPasswordHash("not-a-real-hash");
            return userRepository.save(u);
        });
        freelanceRepository.findByEmail(email).orElseGet(() -> {
            Freelance f = new Freelance();
            f.setFirstName("Quota");
            f.setLastName("Tester");
            f.setEmail(email);
            f.setStatus(EmploymentStatus.FREELANCE);
            return freelanceRepository.save(f);
        });
        return accountSessions.open(user, SignInMethod.PASSWORD);
    }

    private static byte[] pdfOfSize(int payloadLength) {
        return ("%PDF-1.4\n" + "A".repeat(payloadLength) + "\n%%EOF\n").getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void enforcesCumulativeStorageQuotaAcrossSurfacesAndReclaimsOnDelete() throws Exception {
        String token = openSessionToken("storage-quota-test@example.com");

        // 1. Initial storage usage is zero and reports rate-limit headers
        mockMvc.perform(get("/users/storage")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(header().string("X-RateLimit-Limit", "8"))
            .andExpect(header().exists("X-RateLimit-Remaining"))
            .andExpect(jsonPath("$.usedBytes").value(0))
            .andExpect(jsonPath("$.quotaBytes").value(2048))
            .andExpect(jsonPath("$.remainingBytes").value(2048));

        // 2. Upload a ~900-byte PDF to /users/cv (fits within 2048-byte quota)
        byte[] cvBytes = pdfOfSize(900);
        MockMultipartFile cvFile = new MockMultipartFile("file", "cv.pdf", "application/pdf", cvBytes);
        mockMvc.perform(multipart("/users/cv")
                .file(cvFile)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk());

        // 3. Upload a ~900-byte PDF to /compliance-documents (cumulative ~1832 <= 2048)
        MockMultipartFile doc1 = new MockMultipartFile("file", "kbis.pdf", "application/pdf", pdfOfSize(900));
        mockMvc.perform(multipart("/compliance-documents")
                .file(doc1)
                .param("type", "COMPANY_REGISTRATION")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isCreated());

        // 4. Another ~900-byte compliance doc pushes cumulative usage past 2048 -> 413 Storage Quota Exceeded
        MockMultipartFile doc2 = new MockMultipartFile("file", "urssaf.pdf", "application/pdf", pdfOfSize(900));
        mockMvc.perform(multipart("/compliance-documents")
                .file(doc2)
                .param("type", "URSSAF_VIGILANCE")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isContentTooLarge())
            .andExpect(jsonPath("$.error").value("Storage Quota Exceeded"));

        // 5. Deleting the kept CV reclaims ~916 bytes so the URSSAF document now succeeds
        mockMvc.perform(delete("/users/cv")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isNoContent());

        mockMvc.perform(multipart("/compliance-documents")
                .file(doc2)
                .param("type", "URSSAF_VIGILANCE")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isCreated());
    }

    @Test
    void returns429WithRetryAfterWhenApiRateLimitExceeded() throws Exception {
        String token = openSessionToken("rate-limit-429-test@example.com");

        for (int i = 0; i < 8; i++) {
            mockMvc.perform(get("/users/storage")
                    .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string("X-RateLimit-Limit", "8"));
        }

        // 9th request in the same minute must be throttled with 429 and Retry-After
        mockMvc.perform(get("/users/storage")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isTooManyRequests())
            .andExpect(header().exists("Retry-After"))
            .andExpect(header().string("X-RateLimit-Remaining", "0"));
    }
}
