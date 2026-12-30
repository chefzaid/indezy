package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.ai.ContractAnalysisAiService;
import dev.swirlit.indezy.dto.ContractAnalysisDtos;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/** AI-assisted Contract & Purchase Order (Bon de Commande) PDF/DOCX Analyzer API. */
@RestController
@RequestMapping("/projects/{projectId}/contract-analysis")
@RequiredArgsConstructor
@Tag(name = "Contract Analysis", description = "Analyze client/ESN contracts and Purchase Orders (PDF/DOCX) for terms and risk clauses")
public class ContractAnalysisController {

    private final ContractAnalysisAiService service;
    private final AccessGuard accessGuard;

    @Operation(summary = "Analyze an uploaded PDF or DOCX contract or Purchase Order")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ContractAnalysisDtos.AnalysisResult analyze(@PathVariable Long projectId,
                                                       @RequestParam("file") MultipartFile file) throws IOException {
        Long freelanceId = accessGuard.requireWorkspace(null);
        if (file == null || file.isEmpty() || file.getSize() > ContractAnalysisAiService.MAX_BYTES) {
            throw new dev.swirlit.indezy.exception.FieldRejectedException("file", "File must be between 1 byte and 10 MB");
        }
        return service.analyze(SecurityUtils.getCurrentUserId(), freelanceId, projectId,
            file.getOriginalFilename(), file.getBytes());
    }

    @Operation(summary = "Apply selected PO fields, non-solicitation duration, end date and contract checklist notes")
    @PostMapping("/apply")
    public ContractAnalysisDtos.ApplyResponse apply(@PathVariable Long projectId,
                                                    @Valid @RequestBody ContractAnalysisDtos.ApplyRequest request) {
        return service.apply(accessGuard.requireWorkspace(null), projectId, request);
    }
}
