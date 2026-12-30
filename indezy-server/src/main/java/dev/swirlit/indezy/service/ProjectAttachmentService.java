package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.ProjectAttachmentDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectAttachment;
import dev.swirlit.indezy.pdf.PdfFormTemplate;
import dev.swirlit.indezy.repository.ProjectAttachmentRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.util.AttachmentTypes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

/**
 * The files kept with an opportunity: up to {@value #MAX_PER_PROJECT} of 50 MB each, of the types
 * {@link AttachmentTypes} recognises from their content, scanned for malware outside any database transaction.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectAttachmentService {

    static final int MAX_PER_PROJECT = 20;

    private final ProjectAttachmentRepository attachments;
    private final ProjectRepository projects;
    private final dev.swirlit.indezy.repository.CvProfileRepository cvProfiles;
    private MalwareScanner scanner;
    private Transactions transactions;
    private UserStorageQuotaService storageQuota;

    @Autowired(required = false)
    void setUploadSupport(MalwareScanner malwareScanner, Transactions tx) {
        this.scanner = malwareScanner;
        this.transactions = tx;
    }

    @Autowired(required = false)
    void setStorageQuota(UserStorageQuotaService quota) {
        this.storageQuota = quota;
    }

    @Transactional(readOnly = true)
    public List<ProjectAttachmentDto> list(Long projectId) {
        return attachments.findSummaries(projectId).stream().map(ProjectAttachmentService::toDto).toList();
    }

    @Transactional(readOnly = true)
    public List<ProjectAttachmentDto> export(Long freelanceId) {
        return attachments.findSummariesByFreelanceId(freelanceId).stream().map(ProjectAttachmentService::toDto).toList();
    }

    /** The file, validated and scanned outside any transaction, then kept as an opportunity attachment. */
    public ProjectAttachmentDto upload(Long projectId, MultipartFile file, Long cvProfileId) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException(ErrorMessages.ATTACHMENT_EMPTY);
        }
        if (file.getSize() > ProjectAttachment.MAX_BYTES) {
            throw new IllegalArgumentException(ErrorMessages.ATTACHMENT_TOO_LARGE);
        }
        byte[] content = file.getBytes();
        String name = fileName(file.getOriginalFilename());
        AttachmentTypes.Type type = AttachmentTypes.detect(name, content)
            .orElseThrow(() -> new IllegalArgumentException(ErrorMessages.ATTACHMENT_TYPE));
        if (type.contentType().startsWith("image/")) {
            ImageDimensions.checkMaxPixels(content, ImageDimensions.MAX_PIXELS);
        } else if ("application/pdf".equals(type.contentType())) {
            rejectScriptedPdf(content);
        }
        MalwareScanner malware = this.scanner;
        if (malware != null) {
            malware.scan(content).ifPresent(signature -> {
                log.warn("Project {} attachment holding {}: refused", projectId, signature);
                throw new IllegalArgumentException(MalwareScanner.refusal(signature));
            });
        }
        Transactions tx = this.transactions;
        return tx == null ? persist(projectId, name, type, content, cvProfileId) :
            tx.write(() -> persist(projectId, name, type, content, cvProfileId));
    }

    private ProjectAttachmentDto persist(Long projectId, String name, AttachmentTypes.Type type, byte[] content, Long cvProfileId) {
        Project project = projects.findById(projectId).orElseThrow(() ->
            new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, projectId)));
        if (attachments.countByProjectId(projectId) >= MAX_PER_PROJECT) {
            throw new InvalidStateException(String.format(ErrorMessages.ATTACHMENTS_LIMIT, MAX_PER_PROJECT));
        }
        UserStorageQuotaService quota = this.storageQuota;
        if (quota != null && project.getFreelance() != null) {
            quota.checkWorkspaceQuota(project.getFreelance().getId(), content.length, 0L);
        }
        ProjectAttachment attachment = new ProjectAttachment();
        attachment.setProject(project);
        attachment.setFileName(name);
        attachment.setContentType(type.contentType());
        attachment.setSizeBytes(content.length);
        attachment.setContent(content);
        if (cvProfileId != null && project.getFreelance() != null &&
            cvProfiles.findByIdAndFreelanceId(cvProfileId, project.getFreelance().getId()).isPresent()) {
            attachment.setCvProfileId(cvProfileId);
        }
        ProjectAttachment saved = attachments.save(attachment);
        log.info("Attached a {} file of {} bytes to project {}", type.contentType(), content.length, projectId);
        return toDto(saved);
    }

    static void rejectScriptedPdf(byte[] content) {
        try (PDDocument document = Loader.loadPDF(content)) {
            if (!document.isEncrypted() && PdfFormTemplate.scripted(document, true)) {
                throw new IllegalArgumentException("This PDF runs scripts or actions: save it without them");
            }
        } catch (IOException ignored) {
            // Encrypted or non-standard PDFs are left alone here; scripted readable PDFs are refused.
        }
    }

    @Transactional(readOnly = true)
    public ProjectAttachment get(Long id) {
        return attachments.findById(id).orElseThrow(() ->
            new ResourceNotFoundException(String.format(ErrorMessages.ATTACHMENT_NOT_FOUND, id)));
    }

    @Transactional
    public ProjectAttachmentDto rename(Long id, String newName) {
        return rename(id, newName, null);
    }

    @Transactional
    public ProjectAttachmentDto rename(Long id, String newName, Long version) {
        ProjectAttachment attachment = get(id);
        OptimisticLocks.check(attachment, version);
        if (newName == null || newName.isBlank()) {
            throw new IllegalArgumentException("File name is required");
        }
        attachment.setFileName(fileName(newName));
        return toDto(attachments.saveAndFlush(attachment));
    }

    @Transactional
    public void delete(Long id) {
        attachments.delete(get(id));
    }

    /** The name a browser sent, without any folder or control character, at most 255 characters. */
    static String fileName(String original) {
        String name = original == null ? "" : original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty()) {
            return "attachment";
        }
        return name.length() > ProjectAttachment.NAME_MAX ? name.substring(0, ProjectAttachment.NAME_MAX) : name;
    }

    private static ProjectAttachmentDto toDto(ProjectAttachmentRepository.Summary summary) {
        return new ProjectAttachmentDto(summary.getId(), summary.getFileName(), summary.getContentType(), summary.getSizeBytes(),
            summary.getCreatedAt(), AttachmentTypes.isInline(summary.getContentType()), summary.getCvProfileId(), summary.getVersion());
    }

    private static ProjectAttachmentDto toDto(ProjectAttachment attachment) {
        return new ProjectAttachmentDto(attachment.getId(), attachment.getFileName(), attachment.getContentType(),
            attachment.getSizeBytes(), attachment.getCreatedAt(), AttachmentTypes.isInline(attachment.getContentType()),
            attachment.getCvProfileId(), attachment.getVersion());
    }
}
