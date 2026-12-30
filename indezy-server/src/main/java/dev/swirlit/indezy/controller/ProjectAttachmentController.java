package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.ProjectAttachmentDto;
import dev.swirlit.indezy.model.ProjectAttachment;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ProjectAttachmentService;
import dev.swirlit.indezy.util.AttachmentTypes;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/projects")
@RequiredArgsConstructor
@Tag(name = "Project attachments", description = "Files kept with an opportunity")
public class ProjectAttachmentController {

    private final ProjectAttachmentService attachmentService;
    private final AccessGuard accessGuard;

    @Operation(summary = "An opportunity's files, newest first, without their content")
    @GetMapping("/{projectId}/attachments")
    public List<ProjectAttachmentDto> list(@PathVariable Long projectId) {
        accessGuard.requireProject(projectId);
        return attachmentService.list(projectId);
    }

    @Operation(summary = "Attach a PDF, image, Word, OpenDocument or text file of up to 50 MB to an opportunity")
    @PostMapping(value = "/{projectId}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ProjectAttachmentDto> upload(@PathVariable Long projectId, @RequestParam("file") MultipartFile file,
                                                       @RequestParam(required = false) Long cvProfileId) throws IOException {
        accessGuard.requireProject(projectId);
        return ResponseEntity.status(HttpStatus.CREATED).body(attachmentService.upload(projectId, file, cvProfileId));
    }

    /**
     * A file's content: PDF and images to show in the page, anything else to download. The type is the one read from
     * the content when it was attached, and the response may not run anything in the browser.
     */
    @Operation(summary = "A file's content, inline for PDF and images")
    @GetMapping("/attachments/{id}/content")
    public ResponseEntity<byte[]> content(@PathVariable Long id) {
        accessGuard.requireProjectAttachment(id);
        ProjectAttachment attachment = attachmentService.get(id);
        return DocumentResponses.of(attachment.getFileName(), attachment.getContentType(), attachment.getContent(),
            AttachmentTypes.isInline(attachment.getContentType()));
    }

    public record RenameRequest(@NotBlank @Size(max = ProjectAttachment.NAME_MAX) String fileName, Long version) {

        public RenameRequest(String fileName) {
            this(fileName, null);
        }
    }

    @Operation(summary = "Rename a file of an opportunity")
    @PatchMapping("/attachments/{id}")
    public ProjectAttachmentDto rename(@PathVariable Long id, @Valid @RequestBody RenameRequest request) {
        accessGuard.requireProjectAttachment(id);
        return attachmentService.rename(id, request.fileName(), request.version());
    }

    @Operation(summary = "Delete a file of an opportunity")
    @DeleteMapping("/attachments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        accessGuard.requireProjectAttachment(id);
        attachmentService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
