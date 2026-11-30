package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.ai.ProfileImportAiService;
import dev.swirlit.indezy.model.DocumentFontFile;
import dev.swirlit.indezy.model.DocumentLetterhead;
import dev.swirlit.indezy.model.DocumentLogo;
import dev.swirlit.indezy.model.DocumentTemplate;
import dev.swirlit.indezy.model.DocumentTermsFile;
import dev.swirlit.indezy.service.LinkedInProfileImport;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each file the app takes in is refused, 400 saying how much it holds, one byte past its own limit, well under the 50 MB
 * every request may carry: a logo, a font, a Word template, a letterhead, the quotes' terms, a CV and LinkedIn's archive.
 */
class UploadLimitsIntegrationTest extends TwoAccountsIntegrationTest {

    @Test
    @SuppressWarnings("unchecked")
    void refusesEachFileOneBytePastItsLimit() {
        Map<String, Integer> limits = new java.util.LinkedHashMap<>();
        limits.put("/users/billing/logo", DocumentLogo.UPLOAD_MAX_BYTES);
        limits.put("/users/billing/font", DocumentFontFile.MAX_BYTES);
        limits.put("/users/billing/templates/INVOICE", DocumentTemplate.MAX_BYTES);
        limits.put("/users/billing/letterhead", DocumentLetterhead.MAX_BYTES);
        limits.put("/users/billing/quote-terms-file", DocumentTermsFile.MAX_BYTES);
        limits.put("/users/profile-import/cv", ProfileImportAiService.FILE_MAX_BYTES);
        limits.put("/users/profile-import/linkedin", LinkedInProfileImport.MAX_BYTES);
        limits.forEach((path, limit) -> {
            ResponseEntity<Map> refused = upload(path, new byte[limit + 1]);
            assertThat(refused.getStatusCode()).as(path).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat((String) refused.getBody().get("message")).as(path).contains(" MB");
        });
        // A CV is read up to 10 MB, as the app says, not up to the 20 MB of LinkedIn's archive.
        assertThat(ProfileImportAiService.FILE_MAX_BYTES).isEqualTo(10 * 1024 * 1024);
    }

    private ResponseEntity<Map> upload(String path, byte[] content) {
        LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return "file.pdf";
            }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(alice.token());
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return exchange(path, HttpMethod.POST, new HttpEntity<>(form, headers), Map.class);
    }
}
