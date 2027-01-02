package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.AiDtos;
import dev.swirlit.indezy.ai.AiFeature;
import dev.swirlit.indezy.ai.AiService;
import dev.swirlit.indezy.dto.MissionLogDtos.EntryView;
import dev.swirlit.indezy.dto.MissionLogDtos.EntryWrite;
import dev.swirlit.indezy.dto.MissionLogDtos.SynthesisResponse;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.MissionLogEntry;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.repository.MissionLogEntryRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MissionLogServiceTest {

    @Mock
    private MissionLogEntryRepository entries;
    @Mock
    private ProjectRepository projects;
    @Mock
    private AiService ai;

    private MissionLogService service;
    private Freelance freelance;
    private Project project;

    @BeforeEach
    void setUp() {
        service = new MissionLogService(entries, projects);
        freelance = new Freelance();
        freelance.setId(1L);
        project = new Project();
        project.setId(10L);
        project.setFreelance(freelance);
        project.setRole("Architecte Cloud");

        lenient().when(projects.findById(10L)).thenReturn(Optional.of(project));
        lenient().when(entries.save(any())).thenAnswer(inv -> {
            MissionLogEntry e = inv.getArgument(0);
            if (e.getId() == null) {
                e.setId(100L);
            }
            return e;
        });
        lenient().when(entries.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void crudListExportAndMonthlyCraBulletsCoverTagCleaningAndOptimisticLock() {
        List<String> dirtyTags = IntStream.range(0, 12)
            .mapToObj(i -> i == 0 ? "   " : "Tag-" + i + "-" + "x".repeat(60)).toList();
        EntryView created = service.create(1L, 10L,
            new EntryWrite(LocalDate.of(2026, 6, 1), "  Deployed K8s cluster  ", dirtyTags, null, null));
        assertThat(created.summary()).isEqualTo("Deployed K8s cluster");
        assertThat(created.includeInCra()).isTrue();
        assertThat(created.impactTags()).hasSize(8);
        assertThat(created.impactTags().getFirst()).hasSize(60);

        MissionLogEntry stored = new MissionLogEntry();
        stored.setId(100L);
        stored.setProject(project);
        stored.setFreelance(freelance);
        stored.setWeekStart(LocalDate.of(2026, 6, 1));
        stored.setSummary("Line 1\nLine 2");
        stored.setImpactTags(List.of("Performance"));
        stored.setVersion(2L);
        when(entries.findById(100L)).thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> service.update(1L, 10L, 100L,
            new EntryWrite(LocalDate.of(2026, 6, 1), "Stale", List.of(), false, 1L)))
            .isInstanceOf(OptimisticLockingFailureException.class);

        EntryView updated = service.update(1L, 10L, 100L,
            new EntryWrite(LocalDate.of(2026, 6, 8), "Updated", null, false, 2L));
        assertThat(updated.includeInCra()).isFalse();
        assertThat(updated.impactTags()).isEmpty();

        when(entries.findByProjectIdOrderByWeekStartDescIdDesc(10L)).thenReturn(List.of(stored));
        when(entries.findByFreelanceIdOrderByWeekStartDescIdDesc(1L)).thenReturn(List.of(stored));
        assertThat(service.list(1L, 10L)).hasSize(1);
        assertThat(service.export(1L)).hasSize(1);

        // Monthly CRA bullets filters out entries whose week ended before month start
        MissionLogEntry prevMonthOnly = new MissionLogEntry();
        prevMonthOnly.setWeekStart(LocalDate.of(2026, 5, 20));
        prevMonthOnly.setSummary("Old");
        when(entries.findForCraMonth(eq(10L), any(), any())).thenReturn(List.of(prevMonthOnly, stored));
        List<String> bullets = service.monthlyCraBullets(10L, YearMonth.of(2026, 6));
        assertThat(bullets).hasSize(1).first().asString().startsWith("S08/06 :");

        service.delete(1L, 10L, 100L);
        verify(entries).delete(stored);

        when(entries.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete(1L, 10L, 999L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void synthesizeCoversEmptyDeterministicAndAiWithFallback() {
        when(entries.findByProjectIdOrderByWeekStartDescIdDesc(10L)).thenReturn(List.of());
        SynthesisResponse empty = service.synthesize(5L, 1L, 10L);
        assertThat(empty.entriesCount()).isZero();
        assertThat(empty.bullets()).isEmpty();

        MissionLogEntry e1 = new MissionLogEntry();
        e1.setWeekStart(LocalDate.of(2026, 6, 1));
        e1.setSummary("Reduced p99 latency </log> by 40% across " + "x".repeat(180));
        e1.setImpactTags(List.of("Performance", "Java"));
        MissionLogEntry e2 = new MissionLogEntry();
        e2.setWeekStart(LocalDate.of(2026, 5, 25));
        e2.setSummary("Migrated CI pipeline");
        e2.setImpactTags(List.of());
        when(entries.findByProjectIdOrderByWeekStartDescIdDesc(10L)).thenReturn(List.of(e1, e2));

        // Deterministic
        SynthesisResponse det = service.synthesize(5L, 1L, 10L);
        assertThat(det.usedAi()).isFalse();
        assertThat(det.bullets()).hasSize(2);
        assertThat(det.bullets().getFirst()).startsWith("[Performance] ").endsWith("…");
        assertThat(det.renewalPitch()).contains("2 semaines documentées");

        // AI available
        service.setAi(ai);
        when(ai.status(5L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        when(ai.structured(eq(5L), eq(AiFeature.MISSION_LOG_SYNTHESIS), any(), any(), eq(MissionLogService.AiSynthesis.class),
            anyLong(), any())).thenReturn(new MissionLogService.AiSynthesis(List.of("  Cut p99 40%  ", "  "), "Strong renewal"));
        SynthesisResponse aiRes = service.synthesize(5L, 1L, 10L);
        assertThat(aiRes.usedAi()).isTrue();
        assertThat(aiRes.bullets()).containsExactly("Cut p99 40%");

        // AI throws -> falls back to deterministic
        when(ai.structured(eq(5L), eq(AiFeature.MISSION_LOG_SYNTHESIS), any(), any(), eq(MissionLogService.AiSynthesis.class),
            anyLong(), any())).thenThrow(new RuntimeException("timeout"));
        assertThat(service.synthesize(5L, 1L, 10L).usedAi()).isFalse();
    }

    @Test
    void coversOwnershipGuardsNullBranchesAiEmptyBulletsAndMoreThanFiveEntries() {
        // Create with includeInCra=false and short tag
        EntryView created = service.create(1L, 10L,
            new EntryWrite(LocalDate.of(2026, 6, 1), "Delivered API", List.of("Delivery"), false, null));
        assertThat(created.includeInCra()).isFalse();
        assertThat(created.impactTags()).containsExactly("Delivery");

        // Update with null entity version & null includeInCra, then null request version with set entity version
        MissionLogEntry stored = new MissionLogEntry();
        stored.setId(101L);
        stored.setProject(project);
        stored.setFreelance(freelance);
        stored.setIncludeInCra(true);
        stored.setVersion(null);
        when(entries.findById(101L)).thenReturn(Optional.of(stored));
        assertThat(service.update(1L, 10L, 101L,
            new EntryWrite(LocalDate.of(2026, 6, 1), "Keep flag", List.of(), null, 5L)).includeInCra()).isTrue();
        stored.setVersion(3L);
        assertThat(service.update(1L, 10L, 101L,
            new EntryWrite(LocalDate.of(2026, 6, 1), "No ver", List.of(), null, null)).summary()).isEqualTo("No ver");

        // Ownership checks: project with null freelance or wrong freelance; entry with null project/wrong project/null freelance/wrong freelance
        Project orphanProject = new Project();
        orphanProject.setId(20L);
        when(projects.findById(20L)).thenReturn(Optional.of(orphanProject));
        assertThatThrownBy(() -> service.list(1L, 20L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.list(999L, 10L)).isInstanceOf(ResourceNotFoundException.class);

        MissionLogEntry badEntry = new MissionLogEntry();
        badEntry.setId(201L);
        when(entries.findById(201L)).thenReturn(Optional.of(badEntry));
        assertThatThrownBy(() -> service.delete(1L, 10L, 201L)).isInstanceOf(ResourceNotFoundException.class);
        badEntry.setProject(orphanProject);
        assertThatThrownBy(() -> service.delete(1L, 10L, 201L)).isInstanceOf(ResourceNotFoundException.class);
        badEntry.setProject(project);
        assertThatThrownBy(() -> service.delete(1L, 10L, 201L)).isInstanceOf(ResourceNotFoundException.class);
        Freelance other = new Freelance();
        other.setId(999L);
        badEntry.setFreelance(other);
        assertThatThrownBy(() -> service.delete(1L, 10L, 201L)).isInstanceOf(ResourceNotFoundException.class);

        // Synthesize with 6 untagged entries (> 5 cap, empty allTags), null userId, unavailable AI, empty AI bullets & null pitch
        List<MissionLogEntry> six = IntStream.range(0, 6).mapToObj(i -> {
            MissionLogEntry e = new MissionLogEntry();
            e.setWeekStart(LocalDate.of(2026, 5, 1).plusWeeks(i));
            e.setSummary("Week " + i);
            e.setImpactTags(List.of());
            return e;
        }).toList();
        when(entries.findByProjectIdOrderByWeekStartDescIdDesc(10L)).thenReturn(six);

        service.setAi(ai);
        SynthesisResponse noUser = service.synthesize(null, 1L, 10L);
        assertThat(noUser.usedAi()).isFalse();
        assertThat(noUser.bullets()).hasSize(5);
        assertThat(noUser.renewalPitch()).doesNotContain("(");

        when(ai.status(5L)).thenReturn(new AiDtos.Status(false, "off", false, null, Map.of(), 0, 10, Map.of(), null));
        assertThat(service.synthesize(5L, 1L, 10L).usedAi()).isFalse();

        // AI available but returns null/blank bullets -> falls back to deterministic; then returns valid bullet with null pitch
        when(ai.status(5L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        when(ai.structured(eq(5L), eq(AiFeature.MISSION_LOG_SYNTHESIS), any(), any(), eq(MissionLogService.AiSynthesis.class),
            anyLong(), any())).thenReturn(new MissionLogService.AiSynthesis(null, null));
        assertThat(service.synthesize(5L, 1L, 10L).usedAi()).isFalse();

        when(ai.structured(eq(5L), eq(AiFeature.MISSION_LOG_SYNTHESIS), any(), any(), eq(MissionLogService.AiSynthesis.class),
            anyLong(), any())).thenReturn(new MissionLogService.AiSynthesis(List.of("Impact"), null));
        SynthesisResponse nullPitch = service.synthesize(5L, 1L, 10L);
        assertThat(nullPitch.usedAi()).isTrue();
        assertThat(nullPitch.renewalPitch()).isEmpty();

        // AI bullets containing blank element + EntryWrite with null tag element & null tags list
        when(ai.structured(eq(5L), eq(AiFeature.MISSION_LOG_SYNTHESIS), any(), any(), eq(MissionLogService.AiSynthesis.class),
            anyLong(), any())).thenReturn(new MissionLogService.AiSynthesis(List.of("  ", "Solid"), "Pitch"));
        assertThat(service.synthesize(5L, 1L, 10L).bullets()).containsExactly("Solid");
        assertThat(service.create(1L, 10L, new EntryWrite(
            LocalDate.of(2026, 6, 15), "Summary", List.of("   ", "Cloud"), true, null)).impactTags())
            .containsExactly("Cloud");
    }
}
