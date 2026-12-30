package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.CvRewriteAiService;
import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.CvVersion;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.repository.CvShareRepository;
import dev.swirlit.indezy.repository.CvVersionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CvVersionServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Mock
    private CvVersionRepository versions;
    @Mock
    private DossierService dossiers;
    @Mock
    private CvRewriteAiService rewrites;
    @Mock
    private CvProfileService profiles;
    @Mock
    private CareerService career;
    @Mock
    private CvShareRepository shares;

    private CvVersionService service;
    private CvRewriteAiService.Reviewed sampleWording;
    private CvProfileDtos.Facts sampleFacts;

    @BeforeEach
    void setUp() {
        service = new CvVersionService(versions, dossiers, rewrites, profiles, career, shares);
        sampleWording = new CvRewriteAiService.Reviewed(
            "Architecte Java",
            "10 ans d'expérience",
            List.of("Java", "Spring"),
            List.of(new CvRewriteAiService.Text(1, "Mission A")),
            List.of(new CvRewriteAiService.Text(1, "Position X"))
        );
        sampleFacts = new CvProfileDtos.Facts(List.of("Java", "Spring"), List.of(), Map.of());

        lenient().when(dossiers.missionIds(1L)).thenReturn(List.of(100L));
        lenient().when(career.experiences(1L)).thenReturn(List.of(
            new CareerDtos.Experience(200L, "Acme", "Dev", null, null, null, null, false, null)));
        lenient().when(profiles.facts(5L, 1L)).thenReturn(sampleFacts);
        lenient().when(versions.save(any())).thenAnswer(inv -> {
            CvVersion v = inv.getArgument(0);
            if (v.getId() == null) {
                v.setId(10L);
            }
            return v;
        });
        lenient().when(versions.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void crudListExportRenameReviewedFileShareLookupAndDelete() {
        // Record constructors with null/default arguments
        assertThat(new CvVersionService.Anchors(null, null).missions()).isEmpty();
        assertThat(new CvVersionService.Version(1L, 2L, null, DocumentLanguage.FR, LocalDateTime.now(), sampleWording, null).changes())
            .isEmpty();
        assertThat(new CvVersionService.LabelRequest("Label").version()).isNull();

        // Empty list
        when(versions.findByProjectIdOrderByCreatedAtDescIdDesc(20L)).thenReturn(List.of());
        assertThat(service.list(5L, 1L, 20L)).isEmpty();

        // Create with blank label & null language -> defaults to null label and FR
        when(versions.countByProjectId(20L)).thenReturn(0L);
        CvVersionService.Version created = service.create(5L, 1L, 20L,
            new CvVersionService.VersionRequest("   ", null, sampleWording));
        assertThat(created.label()).isNull();
        assertThat(created.language()).isEqualTo(DocumentLanguage.FR);

        // Create with explicit label & EN
        CvVersionService.Version enVer = service.create(5L, 1L, 20L,
            new CvVersionService.VersionRequest("  For Acme  ", DocumentLanguage.EN, sampleWording));
        assertThat(enVer.label()).isEqualTo("For Acme");
        assertThat(enVer.language()).isEqualTo(DocumentLanguage.EN);

        // Cap at VERSIONS_MAX
        when(versions.countByProjectId(20L)).thenReturn((long) CvVersionService.VERSIONS_MAX);
        assertThatThrownBy(() -> service.create(5L, 1L, 20L, new CvVersionService.VersionRequest("X", DocumentLanguage.FR, sampleWording)))
            .isInstanceOf(InvalidStateException.class);

        // Stored version without anchors/facts (legacy) & with anchors/facts (current)
        CvVersion legacy = new CvVersion();
        legacy.setId(11L);
        legacy.setFreelanceId(1L);
        legacy.setProjectId(20L);
        legacy.setLabel("Legacy");
        legacy.setLanguage(DocumentLanguage.FR);
        legacy.setWording(JSON.writeValueAsString(new CvRewriteAiService.Reviewed("H", "S", List.of(), List.of(), List.of())));
        legacy.setVersion(1L);

        CvVersion stamped = new CvVersion();
        stamped.setId(12L);
        stamped.setFreelanceId(1L);
        stamped.setProjectId(20L);
        stamped.setLabel("Stamped");
        stamped.setLanguage(DocumentLanguage.EN);
        stamped.setWording(JSON.writeValueAsString(sampleWording));
        stamped.setAnchors(JSON.writeValueAsString(new CvVersionService.Anchors(List.of(100L), List.of(200L))));
        stamped.setFacts(JSON.writeValueAsString(sampleFacts));
        stamped.setVersion(2L);

        when(versions.findByProjectIdOrderByCreatedAtDescIdDesc(20L)).thenReturn(List.of(stamped, legacy));
        assertThat(service.list(5L, 1L, 20L)).hasSize(2);
        // List with only legacy (no facts) skips profiles.facts
        when(versions.findByProjectIdOrderByCreatedAtDescIdDesc(20L)).thenReturn(List.of(legacy));
        assertThat(service.list(5L, 1L, 20L)).hasSize(1);

        when(versions.findByFreelanceIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(stamped, legacy));
        assertThat(service.export(1L)).hasSize(2);
        Map<Long, CvVersionService.Named> named = service.named(1L);
        assertThat(named).containsKeys(11L, 12L);

        // Rename with facts & without facts, blank & non-blank
        when(versions.findByIdAndProjectId(11L, 20L)).thenReturn(Optional.of(legacy));
        when(versions.findByIdAndProjectId(12L, 20L)).thenReturn(Optional.of(stamped));
        assertThat(service.rename(5L, 1L, 20L, 11L, new CvVersionService.LabelRequest("  ", 1L)).label()).isNull();
        assertThat(service.rename(5L, 1L, 20L, 12L, new CvVersionService.LabelRequest(" Updated ", 2L)).label()).isEqualTo("Updated");

        // Reviewed (4-arg + 5-arg) on both legacy (null anchors) and stamped
        assertThat(service.reviewed(5L, 1L, 20L, 11L).id()).isEqualTo(11L);
        assertThat(service.reviewed(5L, 1L, 20L, 12L, 2L).id()).isEqualTo(12L);

        // exists, find, shapedDossier, file (both overloads), review, delete
        assertThat(service.exists(1L, 20L, 12L)).isTrue();
        assertThat(service.exists(99L, 20L, 12L)).isFalse();
        when(versions.findByIdAndProjectId(99L, 20L)).thenReturn(Optional.empty());
        assertThat(service.exists(1L, 20L, 99L)).isFalse();

        when(versions.findById(12L)).thenReturn(Optional.of(stamped));
        assertThat(service.find(1L, 12L).id()).isEqualTo(12L);
        assertThatThrownBy(() -> service.find(99L, 12L)).isInstanceOf(ResourceNotFoundException.class);
        when(versions.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.find(1L, 99L)).isInstanceOf(ResourceNotFoundException.class);

        DossierDto dossier = new DossierDto("Ada", "Headline", "Paris", List.of(), "Bio", List.of(),
            List.of(), List.of(), List.of(), List.of(), List.of(), null, null);
        when(dossiers.dossier(5L, 1L, DossierLayout.NAMED)).thenReturn(dossier);
        ActivityReportService.PdfFile pdf = new ActivityReportService.PdfFile("cv.pdf", new byte[]{1});
        when(dossiers.render(any(), any(), eq(DossierFormat.PDF), any())).thenReturn(pdf);
        assertThat(service.shapedDossier(5L, 1L, 12L, DossierLayout.NAMED)).isNotNull();
        assertThat(service.file(5L, 1L, 20L, 12L, DossierLayout.NAMED, DossierFormat.PDF)).isSameAs(pdf);
        assertThat(service.file(5L, 1L, 12L, DossierLayout.NAMED, DossierFormat.PDF)).isSameAs(pdf);

        CvRewriteAiService.CvRewrite restored = mock(CvRewriteAiService.CvRewrite.class);
        when(rewrites.restored(eq(5L), eq(1L), any())).thenReturn(restored);
        assertThat(service.review(5L, 1L, 20L, 12L)).isSameAs(restored);

        service.delete(20L, 12L);
        verify(shares).deleteByVersionId(12L);
        verify(versions).delete(stamped);
        assertThatThrownBy(() -> service.delete(20L, 99L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void renumberedHandlesNullsOutOfBoundsRemovedAndReorderedItems() {
        List<CvRewriteAiService.Text> texts = new ArrayList<>();
        texts.add(new CvRewriteAiService.Text(0, "zero"));
        texts.add(new CvRewriteAiService.Text(5, "out of bounds"));
        texts.add(new CvRewriteAiService.Text(1, "deleted mission"));
        texts.add(new CvRewriteAiService.Text(2, "moved mission"));
        CvRewriteAiService.Reviewed input = new CvRewriteAiService.Reviewed("H", "S", List.of(), texts, List.of());

        CvRewriteAiService.Reviewed out = CvVersionService.renumbered(
            input,
            new CvVersionService.Anchors(List.of(10L, 20L), List.of()),
            new CvVersionService.Anchors(List.of(30L, 20L), List.of())
        );
        assertThat(out.missions()).containsExactly(new CvRewriteAiService.Text(2, "moved mission"));

        // Version with facts & anchors containing out-of-range item numbers exercises items() filter bounds
        CvVersion outOfRangeItems = new CvVersion();
        outOfRangeItems.setId(16L);
        outOfRangeItems.setFreelanceId(1L);
        outOfRangeItems.setProjectId(20L);
        outOfRangeItems.setLanguage(DocumentLanguage.FR);
        outOfRangeItems.setWording(JSON.writeValueAsString(new CvRewriteAiService.Reviewed(
            "H", "S", List.of("Java"),
            List.of(new CvRewriteAiService.Text(0, "low"), new CvRewriteAiService.Text(99, "high"), new CvRewriteAiService.Text(1, "ok")),
            List.of())));
        outOfRangeItems.setAnchors(JSON.writeValueAsString(new CvVersionService.Anchors(List.of(100L), List.of(200L))));
        outOfRangeItems.setFacts(JSON.writeValueAsString(sampleFacts));
        outOfRangeItems.setVersion(1L);
        when(versions.findByProjectIdOrderByCreatedAtDescIdDesc(20L)).thenReturn(List.of(outOfRangeItems));
        assertThat(service.list(5L, 1L, 20L)).singleElement().satisfies(v -> assertThat(v.id()).isEqualTo(16L));

        // Rename with null label + version having facts != null and anchors == null
        CvVersion factsNoAnchors = new CvVersion();
        factsNoAnchors.setId(15L);
        factsNoAnchors.setFreelanceId(1L);
        factsNoAnchors.setProjectId(20L);
        factsNoAnchors.setLanguage(DocumentLanguage.FR);
        factsNoAnchors.setWording(JSON.writeValueAsString(sampleWording));
        factsNoAnchors.setFacts(JSON.writeValueAsString(sampleFacts));
        factsNoAnchors.setAnchors(null);
        factsNoAnchors.setVersion(1L);
        when(versions.findByIdAndProjectId(15L, 20L)).thenReturn(Optional.of(factsNoAnchors));
        assertThat(service.rename(5L, 1L, 20L, 15L, new CvVersionService.LabelRequest(null, 1L)).changes()).isEmpty();
    }
}
