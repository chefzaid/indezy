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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end verification of per-user storage quota queries, 413 enforcement, and HTTP rate-limit headers.
 */
@SpringBootTest(properties = {
    "indezy.security.permit-all=false",
    "indezy.storage.quota-bytes=1024",
    "indezy.rate-limit.api-per-minute=100"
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

    @Test
    void returnsStorageUsageAndRejectsUploadsExceedingPerUserQuotaWith413() throws Exception {
        String token = openSessionToken("storage-quota-test@example.com");

        // 1. Storage endpoint executes every real SQL/JPQL SUM query and returns rate-limit headers
        mockMvc.perform(get("/users/storage")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(header().string("X-RateLimit-Limit", "100"))
            .andExpect(header().exists("X-RateLimit-Remaining"))
            .andExpect(jsonPath("$.usedBytes").value(0))
            .andExpect(jsonPath("$.quotaBytes").value(1024))
            .andExpect(jsonPath("$.remainingBytes").value(1024));

        // 2. Uploading a 2 KB PDF CV when quota is 1 KB is rejected with HTTP 413 Storage Quota Exceeded
        byte[] oversizedPdf = ("%PDF-1.4\n" + "A".repeat(2048) + "\n%%EOF\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        MockMultipartFile cvFile = new MockMultipartFile("file", "cv.pdf", "application/pdf", oversizedPdf);
        mockMvc.perform(multipart("/users/cv")
                .file(cvFile)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isContentTooLarge())
            .andExpect(jsonPath("$.error").value("Storage Quota Exceeded"));
    }
}
