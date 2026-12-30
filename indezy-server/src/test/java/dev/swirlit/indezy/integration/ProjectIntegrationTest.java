package dev.swirlit.indezy.integration;

import tools.jackson.databind.ObjectMapper;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.MissionLogEntry;
import dev.swirlit.indezy.model.MissionPortalLink;
import dev.swirlit.indezy.model.MissionTransitionPlan;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectMilestone;
import dev.swirlit.indezy.model.ProjectSubcontractor;
import dev.swirlit.indezy.model.ProjectTimeEntry;
import dev.swirlit.indezy.model.RecurringExpense;
import dev.swirlit.indezy.model.SubcontractorEntry;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.ExpenseFrequency;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.MissionLogEntryRepository;
import dev.swirlit.indezy.repository.MissionPortalLinkRepository;
import dev.swirlit.indezy.repository.MissionTransitionPlanRepository;
import dev.swirlit.indezy.repository.ProjectMilestoneRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.ProjectSubcontractorRepository;
import dev.swirlit.indezy.repository.ProjectTimeEntryRepository;
import dev.swirlit.indezy.repository.RecurringExpenseRepository;
import dev.swirlit.indezy.repository.SubcontractorEntryRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.Instant;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureWebMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import jakarta.annotation.PostConstruct;
import java.time.LocalDate;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.*;

/**
 * Integration tests for Project functionality
 * Tests the complete flow from controller to database
 */
@SpringBootTest
@AutoConfigureWebMvc
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:projecttestdb;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
@ActiveProfiles("test")
@Transactional
@WithMockUser
@Sql(scripts = "/project-test-data.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProjectIntegrationTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private FreelanceRepository freelanceRepository;

    @Autowired
    private ProjectSubcontractorRepository subcontractorRepository;

    @Autowired
    private SubcontractorEntryRepository subcontractorEntryRepository;

    @Autowired
    private ProjectMilestoneRepository milestoneRepository;

    @Autowired
    private ProjectTimeEntryRepository timeEntryRepository;

    @Autowired
    private MissionLogEntryRepository missionLogEntryRepository;

    @Autowired
    private MissionTransitionPlanRepository transitionPlanRepository;

    @Autowired
    private MissionPortalLinkRepository portalLinkRepository;

    @Autowired
    private RecurringExpenseRepository recurringExpenseRepository;

    @Autowired
    private EntityManager entityManager;

    private MockMvc mockMvc;

    @PostConstruct
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @Test
    void createProject_WithValidData_ShouldCreateAndReturnProject() throws Exception {
        ProjectDto projectDto = new ProjectDto();
        projectDto.setRole("Full Stack Developer");
        projectDto.setDescription("Integration test project");
        projectDto.setTechStack("Java, Spring Boot, Angular");
        projectDto.setDailyRate(600);
        projectDto.setWorkMode(WorkMode.REMOTE);
        projectDto.setStartDate(LocalDate.now());
        projectDto.setDurationInMonths(6);
        projectDto.setFreelanceId(100L);
        projectDto.setClientId(100L);
        projectDto.setSourceId(100L);

        mockMvc.perform(post("/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(projectDto)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role", is("Full Stack Developer")))
                .andExpect(jsonPath("$.description", is("Integration test project")))
                .andExpect(jsonPath("$.techStack", is("Java, Spring Boot, Angular")))
                .andExpect(jsonPath("$.dailyRate", is(600)))
                .andExpect(jsonPath("$.workMode", is("REMOTE")))
                .andExpect(jsonPath("$.freelanceId", is(100)))  // Updated to match project-test-data.sql
                .andExpect(jsonPath("$.clientId", is(100)))     // Updated to match project-test-data.sql
                .andExpect(jsonPath("$.sourceId", is(100)))     // Updated to match project-test-data.sql
                .andExpect(jsonPath("$.id", notNullValue()));
    }

    @Test
    void createProject_WithInvalidData_ShouldReturnValidationError() throws Exception {
        ProjectDto projectDto = new ProjectDto();
        // Missing required fields

        mockMvc.perform(post("/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(projectDto)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.error", is("Validation Failed")))
                .andExpect(jsonPath("$.validationErrors").exists());
    }

    @Test
    void getProject_WithExistingId_ShouldReturnProject() throws Exception {
        // First create a project
        ProjectDto projectDto = createValidProjectDto();
        
        String response = mockMvc.perform(post("/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(projectDto)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        ProjectDto createdProject = objectMapper.readValue(response, ProjectDto.class);

        // Then retrieve it
        mockMvc.perform(get("/projects/{id}", createdProject.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(createdProject.getId().intValue())))
                .andExpect(jsonPath("$.role", is("Full Stack Developer")))
                .andExpect(jsonPath("$.description", is("Integration test project")));
    }

    @Test
    void getProject_WithNonExistentId_ShouldReturnNotFound() throws Exception {
        mockMvc.perform(get("/projects/{id}", 999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.error", is("Resource Not Found")));
    }

    @Test
    void updateProject_WithValidData_ShouldUpdateAndReturnProject() throws Exception {
        // First create a project
        ProjectDto projectDto = createValidProjectDto();
        
        String response = mockMvc.perform(post("/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(projectDto)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        ProjectDto createdProject = objectMapper.readValue(response, ProjectDto.class);

        // Update the project
        createdProject.setRole("Senior Full Stack Developer");
        createdProject.setDailyRate(700);

        mockMvc.perform(put("/projects/{id}", createdProject.getId())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(createdProject)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role", is("Senior Full Stack Developer")))
                .andExpect(jsonPath("$.dailyRate", is(700)));
    }

    @Test
    void updateProject_ShouldReplaceItsDocuments() throws Exception {
        ProjectDto projectDto = createValidProjectDto();
        projectDto.setDocuments(List.of("Brief.pdf"));
        ProjectDto created = objectMapper.readValue(mockMvc.perform(post("/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(projectDto)))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString(), ProjectDto.class);

        created.setDocuments(List.of("Contract.pdf", "Test brief.pdf"));
        mockMvc.perform(put("/projects/{id}", created.getId())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(created)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.documents", contains("Contract.pdf", "Test brief.pdf")));
    }

    @Test
    void createProject_ShouldRefuseATechStackLongerThanItsColumn() throws Exception {
        ProjectDto projectDto = createValidProjectDto();
        projectDto.setTechStack("x".repeat(256));

        mockMvc.perform(post("/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(projectDto)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.validationErrors.techStack").exists());
    }

    @Test
    void createProject_ShouldRefuseARateOrADurationNoMissionHas() throws Exception {
        // Months past the calendar's reach would fail every page reckoning the mission's end; a rate past an int's, its value.
        for (java.util.function.Consumer<ProjectDto> unlikely : List.<java.util.function.Consumer<ProjectDto>>of(
                dto -> dto.setDurationInMonths(100_000_000), dto -> dto.setDailyRate(2_000_000_000), dto -> dto.setDailyRate(-600),
                dto -> dto.setClientDailyRate(2_000_000_000), dto -> dto.setRemoteDaysPerMonth(400), dto -> dto.setDaysPerYear(5000),
                dto -> dto.setOrderRenewalInMonths(100_000))) {
            ProjectDto projectDto = createValidProjectDto();
            unlikely.accept(projectDto);
            mockMvc.perform(post("/projects")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(projectDto)))
                .andExpect(status().isBadRequest());
        }
    }

    @Test
    void createProject_ShouldKeepItsFreeTextsToTheirLimit() throws Exception {
        ProjectDto kept = createValidProjectDto();
        kept.setDescription("d".repeat(dev.swirlit.indezy.model.FreeText.MAX));
        mockMvc.perform(post("/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(kept)))
            .andExpect(status().isCreated());
        ProjectDto projectDto = createValidProjectDto();
        projectDto.setDescription("d".repeat(dev.swirlit.indezy.model.FreeText.MAX + 1));
        projectDto.setAdvantages("a".repeat(dev.swirlit.indezy.model.FreeText.MAX + 1));
        projectDto.setNotes("n".repeat(dev.swirlit.indezy.model.FreeText.MAX + 1));

        mockMvc.perform(post("/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(projectDto)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.validationErrors.description").exists())
            .andExpect(jsonPath("$.validationErrors.advantages").exists())
            .andExpect(jsonPath("$.validationErrors.notes").exists());
    }

    @Test
    void createProject_ShouldRefuseTooManyOrOverlongDocuments() throws Exception {
        for (List<String> documents : List.of(java.util.Collections.nCopies(51, "contrat.pdf"), List.of("x".repeat(256)))) {
            ProjectDto projectDto = createValidProjectDto();
            projectDto.setDocuments(documents);
            mockMvc.perform(post("/projects")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(projectDto)))
                .andExpect(status().isBadRequest());
        }
    }

    @Test
    void deleteProject_WithExistingId_ShouldDeleteProject() throws Exception {
        // First create a project
        ProjectDto projectDto = createValidProjectDto();
        
        String response = mockMvc.perform(post("/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(projectDto)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        ProjectDto createdProject = objectMapper.readValue(response, ProjectDto.class);

        // Delete the project
        mockMvc.perform(delete("/projects/{id}", createdProject.getId()))
                .andExpect(status().isNoContent());

        // Verify it's deleted
        mockMvc.perform(get("/projects/{id}", createdProject.getId()))
                .andExpect(status().isNotFound());
    }

    @Test
    void endsAWonMissionWithItsReasonKeepsItThroughASaveAndResumesIt() throws Exception {
        ProjectDto mission = createValidProjectDto();
        mission.setStatus(ProjectStatus.WON);
        ProjectDto created = objectMapper.readValue(mockMvc.perform(post("/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mission)))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString(), ProjectDto.class);
        String today = LocalDate.now().toString();

        mockMvc.perform(patch("/projects/{id}/end", created.getId()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"endedOn\": \"" + today + "\", \"reason\": \"  \"}"))
            .andExpect(status().isBadRequest());
        mockMvc.perform(patch("/projects/{id}/end", created.getId()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"endedOn\": \"" + LocalDate.now().minusDays(1) + "\", \"reason\": \"Too early\"}"))
            .andExpect(status().isBadRequest());
        ProjectDto ended = objectMapper.readValue(mockMvc.perform(patch("/projects/{id}/end", created.getId()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"endedOn\": \"" + today + "\", \"reason\": \" The client cut the budget \"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.endedOn", is(today)))
            .andExpect(jsonPath("$.endReason", is("The client cut the budget")))
            .andReturn().getResponse().getContentAsString(), ProjectDto.class);

        // A save from the form, which does not send the end, keeps it.
        created.setVersion(ended.getVersion());
        created.setRole("Lead Full Stack Developer");
        mockMvc.perform(put("/projects/{id}", created.getId()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(created)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.endedOn", is(today)));

        mockMvc.perform(patch("/projects/{id}/resume", created.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.endedOn", nullValue()))
            .andExpect(jsonPath("$.endReason", nullValue()));
    }

    @Test
    void refusesToEndAnOpportunityThatIsNotAWonMission() throws Exception {
        ProjectDto created = objectMapper.readValue(mockMvc.perform(post("/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(createValidProjectDto())))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString(), ProjectDto.class);

        mockMvc.perform(patch("/projects/{id}/end", created.getId()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"endedOn\": \"" + LocalDate.now() + "\", \"reason\": \"Done\"}"))
            .andExpect(status().isConflict());
    }

    @Test
    void deleteProject_WithMissionChildrenAndPortalLinks_ShouldCleanUpAllReferences() throws Exception {
        ProjectDto created = objectMapper.readValue(mockMvc.perform(post("/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(createValidProjectDto())))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString(), ProjectDto.class);

        Project project = projectRepository.findById(created.getId()).orElseThrow();
        Freelance freelance = freelanceRepository.findById(100L).orElseThrow();

        ProjectSubcontractor sub = new ProjectSubcontractor();
        sub.setProject(project);
        sub.setFreelanceId(100L);
        sub.setPartnerName("Sub Co");
        sub.setDailyCostHt(BigDecimal.valueOf(450));
        sub = subcontractorRepository.save(sub);

        SubcontractorEntry subEntry = new SubcontractorEntry();
        subEntry.setSubcontractor(sub);
        subEntry.setFreelanceId(100L);
        subEntry.setEntryMonth("2026-06");
        subEntry.setCostHt(BigDecimal.valueOf(2250));
        subcontractorEntryRepository.save(subEntry);

        ProjectMilestone milestone = new ProjectMilestone();
        milestone.setProject(project);
        milestone.setFreelanceId(100L);
        milestone.setTitle("Phase 1");
        milestone.setAmountHt(BigDecimal.valueOf(5000));
        milestoneRepository.save(milestone);

        ProjectTimeEntry timeEntry = new ProjectTimeEntry();
        timeEntry.setProject(project);
        timeEntry.setFreelanceId(100L);
        timeEntry.setWorkedOn(LocalDate.of(2026, 6, 10));
        timeEntry.setDays(BigDecimal.ONE);
        timeEntryRepository.save(timeEntry);

        MissionLogEntry logEntry = new MissionLogEntry();
        logEntry.setProject(project);
        logEntry.setFreelance(freelance);
        logEntry.setWeekStart(LocalDate.of(2026, 6, 8));
        logEntry.setSummary("Delivered payment gateway");
        logEntry.setImpactTags(List.of("Architecture", "Backend"));
        missionLogEntryRepository.save(logEntry);

        MissionTransitionPlan plan = new MissionTransitionPlan();
        plan.setProject(project);
        plan.setFreelanceId(100L);
        plan.setTargetEndDate(LocalDate.of(2026, 9, 30));
        transitionPlanRepository.save(plan);

        MissionPortalLink portalLink = new MissionPortalLink();
        portalLink.setProjectId(project.getId());
        portalLink.setFreelanceId(100L);
        portalLink.setTokenHash("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        portalLink.setLabel("Client portal");
        portalLink.setExpiresAt(Instant.now().plusSeconds(3600));
        portalLinkRepository.save(portalLink);

        RecurringExpense recurring = new RecurringExpense();
        recurring.setFreelanceId(100L);
        recurring.setProjectId(project.getId());
        recurring.setLabel("Cloud hosting");
        recurring.setCategory(ExpenseCategory.SOFTWARE);
        recurring.setAmountTtc(BigDecimal.valueOf(120));
        recurring.setFrequency(ExpenseFrequency.MONTHLY);
        recurring = recurringExpenseRepository.save(recurring);

        entityManager.flush();
        entityManager.clear();

        mockMvc.perform(delete("/projects/{id}", created.getId()))
            .andExpect(status().isNoContent());

        entityManager.flush();
        entityManager.clear();

        org.assertj.core.api.Assertions.assertThat(projectRepository.existsById(created.getId())).isFalse();
        org.assertj.core.api.Assertions.assertThat(portalLinkRepository.findByProjectIdAndFreelanceIdOrderByCreatedAtDescIdDesc(created.getId(), 100L)).isEmpty();
        org.assertj.core.api.Assertions.assertThat(recurringExpenseRepository.findById(recurring.getId()).orElseThrow().getProjectId()).isNull();
    }

    private ProjectDto createValidProjectDto() {
        ProjectDto projectDto = new ProjectDto();
        projectDto.setRole("Full Stack Developer");
        projectDto.setDescription("Integration test project");
        projectDto.setTechStack("Java, Spring Boot, Angular");
        projectDto.setDailyRate(600);
        projectDto.setWorkMode(WorkMode.REMOTE);
        projectDto.setStartDate(LocalDate.now());
        projectDto.setDurationInMonths(6);
        projectDto.setFreelanceId(100L);  // Updated to match project-test-data.sql
        projectDto.setClientId(100L);     // Updated to match project-test-data.sql
        projectDto.setSourceId(100L);     // Updated to match project-test-data.sql
        return projectDto;
    }
}
