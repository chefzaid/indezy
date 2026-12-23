package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.service.ContactImportService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** Raw CSV or vCard payload to import contacts from. */
@Data
public class ContactImportRequest {
    @NotBlank(message = "Import content is required")
    @Size(max = ContactImportService.CONTENT_MAX, message = "Import at most 1,000 contacts at once")
    private String content;

    /** Optional fallback client when importing at workspace level without a Company/ORG column. */
    private Long defaultClientId;

    /** Whether newly auto-created companies should be marked as final clients (true, default) or ESNs (false). */
    private Boolean newClientsFinal;

    /** Optional default city for newly auto-created companies (defaults to France). */
    @Size(max = 100)
    private String defaultCity;
}
