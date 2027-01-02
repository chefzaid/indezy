package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.MissionPortalDtos;
import dev.swirlit.indezy.service.ComplianceDocumentService;
import dev.swirlit.indezy.service.MissionPortalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Passwordless public mission portal opened by a client or ESN via a magic link. */
@RestController
@RequestMapping("/public/mission-portal")
@RequiredArgsConstructor
@Validated
@Tag(name = "Public Mission Portal", description = "Unified branded client/ESN portal for CRAs, invoices, purchase orders and compliance documents")
public class PublicMissionPortalController {

    private final MissionPortalService service;

    @Operation(summary = "Open the mission portal view for a magic link token")
    @GetMapping("/{token}")
    public ResponseEntity<MissionPortalDtos.PublicPortal> open(@PathVariable @Size(max = 160) String token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.open(token));
    }

    @Operation(summary = "Download a mission activity report (CRA) PDF from the portal")
    @GetMapping("/{token}/cras/{reportId}/pdf")
    public ResponseEntity<byte[]> craPdf(@PathVariable @Size(max = 160) String token, @PathVariable Long reportId) {
        return PdfResponses.attachment(service.craPdf(token, reportId));
    }

    @Operation(summary = "Validate or request corrections on a submitted activity report from the portal")
    @PostMapping("/{token}/cras/{reportId}/decision")
    public ResponseEntity<MissionPortalDtos.PortalCra> decideCra(
            @PathVariable @Size(max = 160) String token, @PathVariable Long reportId,
            @Valid @RequestBody MissionPortalDtos.CraDecisionRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.decideCra(token, reportId, request));
    }

    @Operation(summary = "Download an issued mission invoice PDF from the portal")
    @GetMapping("/{token}/invoices/{invoiceId}/pdf")
    public ResponseEntity<byte[]> invoicePdf(@PathVariable @Size(max = 160) String token, @PathVariable Long invoiceId) {
        return PdfResponses.attachment(service.invoicePdf(token, invoiceId));
    }

    @Operation(summary = "Download a live non-expired compliance document from the portal")
    @GetMapping("/{token}/compliance/{docId}")
    public ResponseEntity<byte[]> complianceDoc(@PathVariable @Size(max = 160) String token, @PathVariable Long docId) {
        ComplianceDocumentService.StoredFile file = service.complianceDoc(token, docId);
        return DocumentResponses.of(file.fileName(), file.contentType(), file.content(), false);
    }
}
