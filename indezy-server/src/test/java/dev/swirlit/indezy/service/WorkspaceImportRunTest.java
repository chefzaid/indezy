package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ClientDto;
import dev.swirlit.indezy.dto.ContactDto;
import dev.swirlit.indezy.dto.ContractCheckDto;
import dev.swirlit.indezy.dto.InterviewStepDto;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.dto.ProjectNoteDto;
import dev.swirlit.indezy.dto.SeasonDto;
import dev.swirlit.indezy.dto.SourceDto;
import dev.swirlit.indezy.dto.WorkspaceImportFile;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.model.enums.ContractPoint;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Path;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorkspaceImportRunTest {

    private static ImportWorkspaceIndex.Keys emptyKeys() {
        return new ImportWorkspaceIndex.Keys(new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>());
    }

    @SuppressWarnings("unchecked")
    private static <T> ConstraintViolation<T> violation(String path, String message) {
        ConstraintViolation<T> v = mock(ConstraintViolation.class);
        Path p = mock(Path.class);
        when(p.toString()).thenReturn(path);
        when(v.getPropertyPath()).thenReturn(p);
        when(v.getMessage()).thenReturn(message);
        return v;
    }

    private static WorkspaceImportFile importFile(List<SourceDto> sources, List<ClientDto> clients,
                                                  List<ContactDto> contacts, List<SeasonDto> seasons,
                                                  List<ProjectDto> projects, List<ProjectNoteDto> notes) {
        return new WorkspaceImportFile(sources, clients, contacts, seasons, projects, notes,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null);
    }

    private static ProjectDto fullProject(List<InterviewStepDto> steps) {
        ProjectDto project = new ProjectDto();
        project.setId(41L);
        project.setRole("Java Lead");
        project.setClientId(10L);
        project.setMiddlemanId(888L);
        project.setSourceId(888L);
        project.setSeasonId(888L);
        project.setStatus(ProjectStatus.WON);
        project.setArchivedAt(LocalDateTime.of(2026, 10, 1, 10, 0));
        project.setEndedOn(LocalDate.of(2026, 12, 31));
        project.setEndReason("COMPLETED");
        project.setContractChecks(List.of(new ContractCheckDto(ContractPoint.PAYMENT_TERMS, true, "30d")));
        project.setSteps(steps);
        return project;
    }

    @Test
    void previewCoversValidationDuplicatesOptionalRefWarningsAndNotes() {
        Validator validator = mock(Validator.class);
        when(validator.validate(any())).thenReturn(Set.of());

        SourceDto src = new SourceDto();
        src.setId(1L);
        src.setName("Malt");
        ClientDto client = new ClientDto();
        client.setId(10L);
        client.setCompanyName("Acme");
        ClientDto nullIdClient = new ClientDto();
        nullIdClient.setCompanyName("Beta");

        ContactDto orphanContact = new ContactDto();
        orphanContact.setClientId(999L);
        orphanContact.setLastName("Orphan");
        ContactDto validContact = new ContactDto();
        validContact.setId(20L);
        validContact.setClientId(10L);
        validContact.setFirstName("Léa");
        validContact.setLastName("Martin");
        validContact.setEmail("lea@acme.fr");

        SeasonDto badSeason = new SeasonDto();
        badSeason.setId(30L);
        badSeason.setName("Bad");
        badSeason.setStartDate(LocalDate.of(2026, 6, 1));
        badSeason.setEndDate(LocalDate.of(2026, 5, 1));
        SeasonDto goodSeason = new SeasonDto();
        goodSeason.setId(31L);
        goodSeason.setName("Autumn 2026");
        goodSeason.setStartDate(LocalDate.of(2026, 9, 1));

        ProjectDto orphanProject = new ProjectDto();
        orphanProject.setRole("NoClient");
        orphanProject.setClientId(999L);
        ProjectDto dupCheckProject = new ProjectDto();
        dupCheckProject.setId(40L);
        dupCheckProject.setRole("DupCheck");
        dupCheckProject.setClientId(10L);
        dupCheckProject.setContractChecks(List.of(
            new ContractCheckDto(ContractPoint.PAYMENT_TERMS, true, null),
            new ContractCheckDto(ContractPoint.PAYMENT_TERMS, false, null)));
        ProjectDto existingProject = new ProjectDto();
        existingProject.setId(42L);
        existingProject.setRole("AlreadyHere");
        existingProject.setClientId(10L);

        ProjectNoteDto emptyNote = new ProjectNoteDto();
        emptyNote.setProjectId(41L);
        emptyNote.setContent("   ");
        ProjectNoteDto dupProjectNote = new ProjectNoteDto();
        dupProjectNote.setProjectId(42L);
        dupProjectNote.setContent("Note on duplicate project");
        ProjectNoteDto orphanNote = new ProjectNoteDto();
        orphanNote.setProjectId(999L);
        orphanNote.setContent("Note on unknown project");
        ProjectNoteDto longValidNote = new ProjectNoteDto();
        longValidNote.setProjectId(41L);
        longValidNote.setContent("A".repeat(80));

        WorkspaceImportFile file = importFile(
            List.of(src), List.of(client, nullIdClient), List.of(orphanContact, validContact),
            List.of(badSeason, goodSeason), List.of(orphanProject, dupCheckProject, fullProject(null), existingProject),
            List.of(emptyNote, dupProjectNote, orphanNote, longValidNote));

        ImportWorkspaceIndex.Keys previewKeys = emptyKeys();
        previewKeys.projects().put(ImportWorkspaceIndex.project("AlreadyHere", "Acme", null), 500L);
        WorkspaceImportReport preview = new WorkspaceImportRun(7L, previewKeys, validator, null).run(file);
        assertThat(preview.applied()).isFalse();
        assertThat(preview.sections()).hasSize(6);
    }

    @Test
    void writeAppliesLifecycleChecklistStepsNotesAndViolationReasons() {
        Validator validator = mock(Validator.class);
        when(validator.validate(any())).thenReturn(Set.of());

        SourceService sourceSvc = mock(SourceService.class);
        ClientService clientSvc = mock(ClientService.class);
        ContactService contactSvc = mock(ContactService.class);
        SeasonService seasonSvc = mock(SeasonService.class);
        ProjectService projectSvc = mock(ProjectService.class);
        InterviewStepService stepSvc = mock(InterviewStepService.class);
        ProjectNoteService noteSvc = mock(ProjectNoteService.class);
        ContractCheckService checkSvc = mock(ContractCheckService.class);
        ImportWriters writers = new ImportWriters(sourceSvc, clientSvc, contactSvc, seasonSvc, projectSvc, stepSvc, checkSvc, noteSvc);

        when(sourceSvc.create(any())).thenAnswer(inv -> {
            SourceDto d = inv.getArgument(0);
            d.setId(101L);
            return d;
        });
        when(clientSvc.create(any())).thenAnswer(inv -> {
            ClientDto d = inv.getArgument(0);
            d.setId(201L);
            return d;
        });
        when(contactSvc.create(any())).thenAnswer(inv -> {
            ContactDto d = inv.getArgument(0);
            d.setId(301L);
            return d;
        });
        when(seasonSvc.create(any())).thenAnswer(inv -> {
            SeasonDto d = inv.getArgument(0);
            d.setId(401L);
            return d;
        });
        when(projectSvc.create(any())).thenAnswer(inv -> {
            ProjectDto d = inv.getArgument(0);
            d.setId(501L);
            return d;
        });

        SourceDto src = new SourceDto();
        src.setId(1L);
        src.setName("Malt");
        ClientDto client = new ClientDto();
        client.setId(10L);
        client.setCompanyName("Acme");
        ContactDto validContact = new ContactDto();
        validContact.setId(20L);
        validContact.setClientId(10L);
        validContact.setFirstName("Léa");
        validContact.setLastName("Martin");
        SeasonDto goodSeason = new SeasonDto();
        goodSeason.setId(31L);
        goodSeason.setName("Autumn 2026");

        InterviewStepDto step1 = new InterviewStepDto();
        step1.setTitle("Intro");
        step1.setDate(LocalDateTime.of(2026, 9, 2, 10, 0));
        InterviewStepDto stepNullDate = new InterviewStepDto();
        stepNullDate.setTitle("Later");
        List<InterviewStepDto> steps = new ArrayList<>();
        steps.add(stepNullDate);
        steps.add(null);
        steps.add(step1);

        ProjectDto badStepProject = new ProjectDto();
        badStepProject.setId(43L);
        badStepProject.setRole("BadStep");
        badStepProject.setClientId(10L);
        InterviewStepDto badStep = new InterviewStepDto();
        badStepProject.setSteps(List.of(badStep));

        ProjectNoteDto longValidNote = new ProjectNoteDto();
        longValidNote.setProjectId(41L);
        longValidNote.setContent("A".repeat(80));
        ProjectNoteDto badNote = new ProjectNoteDto();
        badNote.setProjectId(41L);
        badNote.setContent("Too bad");

        ConstraintViolation<InterviewStepDto> v1 = violation("title", "must not be blank");
        ConstraintViolation<InterviewStepDto> v2 = violation("city", "City is required");
        ConstraintViolation<ProjectNoteDto> v3 = violation("content", "too long");
        when(validator.validate(eq(badStep))).thenReturn(Set.of(v1, v2));
        when(validator.validate(eq(badNote))).thenReturn(Set.of(v3));

        WorkspaceImportFile writeFile = importFile(
            List.of(src), List.of(client), List.of(validContact), List.of(goodSeason),
            List.of(fullProject(steps), badStepProject),
            List.of(longValidNote, badNote));

        WorkspaceImportReport applied = new WorkspaceImportRun(7L, emptyKeys(), validator, writers).run(writeFile);
        assertThat(applied.applied()).isTrue();
        verify(projectSvc).restoreImportLifecycle(501L, LocalDateTime.of(2026, 10, 1, 10, 0),
            LocalDate.of(2026, 12, 31), "COMPLETED");
        verify(checkSvc).replace(eq(501L), any());
        verify(stepSvc).create(step1);
        verify(stepSvc).create(stepNullDate);
        verify(noteSvc).addNote(501L, "A".repeat(80));
    }

    @Test
    void coversRemainingSeasonSourceLifecycleAndNullNoteBranches() {
        Validator validator = mock(Validator.class);
        when(validator.validate(any())).thenReturn(Set.of());
        SourceService sourceSvc = mock(SourceService.class);
        ClientService clientSvc = mock(ClientService.class);
        SeasonService seasonSvc = mock(SeasonService.class);
        ProjectService projectSvc = mock(ProjectService.class);
        ImportWriters writers = new ImportWriters(sourceSvc, clientSvc, mock(ContactService.class),
            seasonSvc, projectSvc, mock(InterviewStepService.class),
            mock(ContractCheckService.class), mock(ProjectNoteService.class));
        when(seasonSvc.create(any())).thenAnswer(inv -> {
            SeasonDto d = inv.getArgument(0);
            d.setId(401L);
            return d;
        });
        when(sourceSvc.create(any())).thenAnswer(inv -> {
            SourceDto d = inv.getArgument(0);
            d.setId(101L);
            return d;
        });
        when(clientSvc.create(any())).thenAnswer(inv -> {
            ClientDto d = inv.getArgument(0);
            d.setId(201L);
            return d;
        });
        when(projectSvc.create(any())).thenAnswer(inv -> {
            ProjectDto d = inv.getArgument(0);
            d.setId(501L);
            return d;
        });
        SourceDto src = new SourceDto();
        src.setId(1L);
        src.setName("Malt");
        ClientDto client = new ClientDto();
        client.setId(10L);
        client.setCompanyName("Acme");

        SeasonDto noStartSeason = new SeasonDto();
        noStartSeason.setId(32L);
        noStartSeason.setName("NoStart");
        noStartSeason.setEndDate(LocalDate.of(2026, 6, 1));
        SeasonDto rangedSeason = new SeasonDto();
        rangedSeason.setId(33L);
        rangedSeason.setName("Ranged");
        rangedSeason.setStartDate(LocalDate.of(2026, 1, 1));
        rangedSeason.setEndDate(LocalDate.of(2026, 6, 1));

        SourceDto invalidSrc = new SourceDto();
        invalidSrc.setId(2L);
        invalidSrc.setName("BadSrc");
        ConstraintViolation<SourceDto> srcV = violation("name", "invalid");
        when(validator.validate(eq(invalidSrc))).thenReturn(Set.of(srcV));

        ProjectDto resolvedSourceEndedOnly = new ProjectDto();
        resolvedSourceEndedOnly.setId(50L);
        resolvedSourceEndedOnly.setRole("EndedOnly");
        resolvedSourceEndedOnly.setClientId(10L);
        resolvedSourceEndedOnly.setSourceId(1L);
        resolvedSourceEndedOnly.setEndedOn(LocalDate.of(2026, 11, 1));

        ProjectDto endReasonOnly = new ProjectDto();
        endReasonOnly.setRole("ReasonOnly");
        endReasonOnly.setClientId(10L);
        endReasonOnly.setEndReason("CANCELLED");

        ProjectDto invalidProj = new ProjectDto();
        invalidProj.setId(52L);
        invalidProj.setRole("InvalidProj");
        invalidProj.setClientId(10L);
        ConstraintViolation<ProjectDto> projV = violation("role", "bad role");
        when(validator.validate(eq(invalidProj))).thenReturn(Set.of(projV));

        ProjectDto plainProj = new ProjectDto();
        plainProj.setId(53L);
        plainProj.setRole("PlainProj");
        plainProj.setClientId(10L);

        ProjectNoteDto nullContentNote = new ProjectNoteDto();
        nullContentNote.setProjectId(50L);
        nullContentNote.setContent(null);

        WorkspaceImportFile extraFile = importFile(
            List.of(src, invalidSrc), List.of(client), List.of(),
            List.of(noStartSeason, rangedSeason),
            List.of(resolvedSourceEndedOnly, endReasonOnly, invalidProj, plainProj),
            List.of(nullContentNote));
        WorkspaceImportReport extra = new WorkspaceImportRun(7L, emptyKeys(), validator, writers).run(extraFile);
        assertThat(extra.applied()).isTrue();
    }
}
