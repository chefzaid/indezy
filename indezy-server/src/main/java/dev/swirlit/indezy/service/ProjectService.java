package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.constants.UserPreferenceDefaults;
import dev.swirlit.indezy.dto.KanbanBoardDto;
import dev.swirlit.indezy.dto.OfferMatchDto;
import dev.swirlit.indezy.dto.OfferSearchRequest;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceInUseException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.ProjectMapper;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.ProfileExperience;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.SavedOfferSearch;
import dev.swirlit.indezy.model.SkillDetail;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.RefusedBy;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.MissionLogEntryRepository;
import dev.swirlit.indezy.repository.MissionPortalLinkRepository;
import dev.swirlit.indezy.repository.MissionTransitionPlanRepository;
import dev.swirlit.indezy.repository.NetworkMissionTakeRepository;
import dev.swirlit.indezy.repository.ProfileExperienceRepository;
import dev.swirlit.indezy.repository.ProjectMilestoneRepository;
import dev.swirlit.indezy.repository.ProjectReferralRepository;
import dev.swirlit.indezy.repository.ProjectSubcontractorRepository;
import dev.swirlit.indezy.repository.ProjectTimeEntryRepository;
import dev.swirlit.indezy.repository.PurchaseOrderRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import dev.swirlit.indezy.repository.RecurringExpenseRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import dev.swirlit.indezy.repository.SubcontractorEntryRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferStateRepository;
import dev.swirlit.indezy.repository.ProjectAttachmentRepository;
import dev.swirlit.indezy.repository.ProjectChatMessageRepository;
import dev.swirlit.indezy.repository.ProjectNoteRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import dev.swirlit.indezy.util.SkillNames;
import dev.swirlit.indezy.util.TextFolding;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ProjectService {

    private final ProjectRepository projectRepository;
    private final FreelanceRepository freelanceRepository;
    private final ClientRepository clientRepository;
    private final SourceRepository sourceRepository;
    private final ProjectNoteRepository projectNoteRepository;
    private final ProjectChatMessageRepository projectChatMessageRepository;
    private final ProjectAttachmentRepository projectAttachmentRepository;
    private final ContactInteractionRepository contactInteractionRepository;
    private final ActivityReportRepository activityReportRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final ProjectReferralRepository projectReferralRepository;
    private final JobOfferStateRepository jobOfferStateRepository;
    private final dev.swirlit.indezy.repository.CvVersionRepository cvVersionRepository;
    private final dev.swirlit.indezy.repository.CvShareRepository cvShareRepository;
    private final ProjectMapper projectMapper;
    private final SeasonService seasonService;
    private OfferSearchService offerSearchService;

    @Autowired(required = false)
    void setOfferSearchService(OfferSearchService offerSearch) {
        this.offerSearchService = offerSearch;
    }

    /** 4-axis weighted profile match for an opportunity, or {@code null} when the profile has no skills. */
    @Transactional(readOnly = true)
    public OfferMatchDto match(Long projectId) {
        Project project = projectRepository.findById(projectId)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, projectId)));
        if (offerSearchService == null || project.getFreelance() == null) {
            return null;
        }
        return offerSearchService.matchProject(project.getFreelance().getId(), project);
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int EXPERIENCE_STACK_MAX = 500;

    private WebhookPublisher webhooks = WebhookPublisher.NONE;
    private InvoiceRepository invoiceRepository;
    private QuoteRepository quoteRepository;
    private ExpenseRepository expenseRepository;
    private AutopilotDraftRepository autopilotDraftRepository;
    private InboxEmailRepository inboxEmailRepository;
    private NetworkMissionTakeRepository networkMissionTakeRepository;
    private BookingRepository bookingRepository;
    private SubcontractorEntryRepository subcontractorEntryRepository;
    private ProjectSubcontractorRepository projectSubcontractorRepository;
    private ProjectMilestoneRepository projectMilestoneRepository;
    private ProjectTimeEntryRepository projectTimeEntryRepository;
    private MissionLogEntryRepository missionLogEntryRepository;
    private MissionTransitionPlanRepository missionTransitionPlanRepository;
    private MissionPortalLinkRepository missionPortalLinkRepository;
    private RecurringExpenseRepository recurringExpenseRepository;
    private UserRepository userRepository;
    private ProfileExperienceRepository profileExperienceRepository;
    private CvProfileRepository cvProfileRepository;
    private SavedOfferSearchRepository savedOfferSearchRepository;
    private Clock clock = Clock.systemUTC();

    /** Tells the workspace's webhooks of the changes; none until Spring sets it (unit tests build the service by hand). */
    @Autowired
    void setWebhooks(WebhookPublisher webhooks) {
        this.webhooks = webhooks;
    }

    @Autowired(required = false)
    void setClock(Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    @Autowired(required = false)
    void setBookingRepository(BookingRepository bookings) {
        this.bookingRepository = bookings;
    }

    @Autowired(required = false)
    void setDeletionRepositories(InvoiceRepository invoices, QuoteRepository quotes,
                                 ExpenseRepository expenses, AutopilotDraftRepository drafts,
                                 InboxEmailRepository inbox, NetworkMissionTakeRepository takes) {
        this.invoiceRepository = invoices;
        this.quoteRepository = quotes;
        this.expenseRepository = expenses;
        this.autopilotDraftRepository = drafts;
        this.inboxEmailRepository = inbox;
        this.networkMissionTakeRepository = takes;
    }

    @Autowired(required = false)
    void setMissionCleanupRepositories(SubcontractorEntryRepository subcontractorEntries,
                                       ProjectSubcontractorRepository subcontractors,
                                       ProjectMilestoneRepository milestones,
                                       ProjectTimeEntryRepository timeEntries) {
        this.subcontractorEntryRepository = subcontractorEntries;
        this.projectSubcontractorRepository = subcontractors;
        this.projectMilestoneRepository = milestones;
        this.projectTimeEntryRepository = timeEntries;
    }

    @Autowired(required = false)
    void setMissionPortalCleanupRepositories(MissionLogEntryRepository missionLogs,
                                             MissionTransitionPlanRepository transitionPlans,
                                             MissionPortalLinkRepository portalLinks,
                                             RecurringExpenseRepository recurringExpenses) {
        this.missionLogEntryRepository = missionLogs;
        this.missionTransitionPlanRepository = transitionPlans;
        this.missionPortalLinkRepository = portalLinks;
        this.recurringExpenseRepository = recurringExpenses;
    }

    @Autowired(required = false)
    void setSkillRenameRepositories(UserRepository users, ProfileExperienceRepository experiences,
                                    CvProfileRepository cvProfiles, SavedOfferSearchRepository savedSearches) {
        this.userRepository = users;
        this.profileExperienceRepository = experiences;
        this.cvProfileRepository = cvProfiles;
        this.savedOfferSearchRepository = savedSearches;
    }

    private static final List<ProjectStatus> KANBAN_COLUMN_ORDER = Arrays.asList(
        ProjectStatus.CONTACT,
        ProjectStatus.INTERVIEW,
        ProjectStatus.OFFER,
        ProjectStatus.LOST,
        ProjectStatus.WITHDRAWN,
        ProjectStatus.WON
    );

    @Transactional(readOnly = true)
    public ProjectDto findById(Long id) {
        log.debug("Finding project by id: {}", id);
        Project project = projectRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, id)));
        return projectMapper.toDto(project);
    }

    @Transactional(readOnly = true)
    public List<ProjectDto> findByFreelanceId(Long freelanceId) {
        log.debug("Finding projects by freelance id: {}", freelanceId);
        return projectRepository.findByFreelanceId(freelanceId)
            .stream()
            .map(projectMapper::toDto)
            .toList();
    }

    /** The longest skill name a rename gives, as the profile's skills take. */
    public static final int TAG_MAX = 60;
    /** The most cards one column's order holds: within what the database takes in one query. */
    public static final int KANBAN_REORDER_MAX = 2_000;

    /**
     * Renames a skill/tech-stack tag across every project of a freelance, and propagates the rename to profile skills
     * and details, past experiences, CV profiles, and saved offer searches. Matching is case-insensitive; duplicates
     * produced by the rename are collapsed without touching unrelated tags. Returns the number of projects that were
     * changed. A new name with a comma (it would be two skills), longer than {@value #TAG_MAX} characters, or leaving
     * an opportunity's skills too long to keep, is refused before anything changes.
     */
    @org.springframework.transaction.annotation.Transactional
    public int renameTag(Long freelanceId, String from, String to) {
        String fromTag = from == null ? "" : from.trim();
        String toTag = to == null ? "" : to.trim();
        if (fromTag.isEmpty() || toTag.isEmpty()) {
            throw new IllegalArgumentException("Both the current and new tag names are required");
        }
        if (toTag.contains(",") || toTag.length() > TAG_MAX) {
            throw new IllegalArgumentException("The new name must be one skill of at most " + TAG_MAX + " characters, without a comma");
        }

        List<Map.Entry<Project, String>> changes = new ArrayList<>();
        for (Project project : projectRepository.findByFreelanceId(freelanceId)) {
            String renamed = renameTechStack(project.getTechStack(), fromTag, toTag);
            if (renamed != null) {
                if (renamed.length() > Project.TECH_STACK_MAX) {
                    throw new IllegalArgumentException(String.format("Renamed, the skills of an opportunity would be longer than %d characters",
                        Project.TECH_STACK_MAX));
                }
                changes.add(Map.entry(project, renamed));
            }
        }
        List<Map.Entry<ProfileExperience, String>> experienceChanges = new ArrayList<>();
        if (profileExperienceRepository != null) {
            for (ProfileExperience experience : profileExperienceRepository.findByFreelanceId(freelanceId)) {
                String renamed = renameTechStack(experience.getStack(), fromTag, toTag);
                if (renamed != null) {
                    if (renamed.length() > EXPERIENCE_STACK_MAX) {
                        throw new IllegalArgumentException(String.format("Renamed, the skills of an experience would be longer than %d characters",
                            EXPERIENCE_STACK_MAX));
                    }
                    experienceChanges.add(Map.entry(experience, renamed));
                }
            }
        }
        if (!changes.isEmpty()) {
            List<Project> toSave = new ArrayList<>(changes.size());
            for (Map.Entry<Project, String> change : changes) {
                change.getKey().setTechStack(change.getValue());
                toSave.add(change.getKey());
            }
            projectRepository.saveAll(toSave);
        }
        if (!experienceChanges.isEmpty()) {
            List<ProfileExperience> toSave = new ArrayList<>(experienceChanges.size());
            for (Map.Entry<ProfileExperience, String> change : experienceChanges) {
                change.getKey().setStack(change.getValue());
                toSave.add(change.getKey());
            }
            profileExperienceRepository.saveAll(toSave);
        }
        propagateTagRenameToProfile(freelanceId, fromTag, toTag);
        propagateTagRenameToCvProfiles(freelanceId, fromTag, toTag);
        propagateTagRenameToSavedSearches(freelanceId, fromTag, toTag);
        return changes.size();
    }

    private void propagateTagRenameToProfile(Long freelanceId, String fromTag, String toTag) {
        if (userRepository == null) {
            return;
        }
        Freelance freelance = freelanceRepository.findById(freelanceId).orElse(null);
        if (freelance == null || freelance.getEmail() == null) {
            return;
        }
        User user = userRepository.findByEmail(freelance.getEmail()).orElse(null);
        if (user == null) {
            return;
        }
        boolean changed = false;
        List<String> renamedSkills = renameSkillList(user.getSkills(), fromTag, toTag);
        if (renamedSkills != null) {
            user.setSkills(renamedSkills);
            changed = true;
        }
        Map<String, SkillDetail> details = user.getSkillDetails();
        if (!details.isEmpty()) {
            String matchedKey = details.keySet().stream()
                .filter(k -> k.equalsIgnoreCase(fromTag) && !k.equals(toTag))
                .findFirst()
                .orElseGet(() -> details.keySet().stream()
                    .filter(k -> !k.equals(toTag) && SkillNames.same(k, fromTag))
                    .findFirst().orElse(null));
            if (matchedKey != null) {
                SkillDetail moved = details.remove(matchedKey);
                String targetKey = details.keySet().stream()
                    .filter(k -> k.equalsIgnoreCase(toTag))
                    .findFirst()
                    .orElseGet(() -> details.keySet().stream().filter(k -> SkillNames.same(k, toTag)).findFirst().orElse(toTag));
                SkillDetail existing = details.get(targetKey);
                if (existing == null) {
                    details.put(targetKey, moved);
                } else {
                    if (existing.getLevel() == null && moved.getLevel() != null) {
                        existing.setLevel(moved.getLevel());
                    }
                    if (existing.getYears() == null && moved.getYears() != null) {
                        existing.setYears(moved.getYears());
                    }
                }
                user.setSkillDetails(details);
                changed = true;
            }
        }
        if (changed) {
            userRepository.save(user);
        }
    }

    private void propagateTagRenameToCvProfiles(Long freelanceId, String fromTag, String toTag) {
        if (cvProfileRepository == null) {
            return;
        }
        for (CvProfile profile : cvProfileRepository.findByFreelanceIdOrderByCreatedAtAscIdAsc(freelanceId)) {
            if (profile.getSkills() == null || profile.getSkills().isBlank()) {
                continue;
            }
            try {
                List<String> current = JSON.readValue(profile.getSkills(), new TypeReference<List<String>>() { });
                List<String> renamed = renameSkillList(current, fromTag, toTag);
                if (renamed != null) {
                    profile.setSkills(JSON.writeValueAsString(renamed));
                    cvProfileRepository.save(profile);
                }
            } catch (Exception e) {
                log.debug("Skipping CV profile {} skills during tag rename: {}", profile.getId(), e.getMessage());
            }
        }
    }

    private void propagateTagRenameToSavedSearches(Long freelanceId, String fromTag, String toTag) {
        if (savedOfferSearchRepository == null) {
            return;
        }
        for (SavedOfferSearch search : savedOfferSearchRepository.findByFreelanceIdOrderByNameAsc(freelanceId)) {
            if (search.getFilters() == null || search.getFilters().isBlank()) {
                continue;
            }
            try {
                OfferSearchRequest filters = JSON.readValue(search.getFilters(), OfferSearchRequest.class);
                List<String> renamed = renameSkillList(filters.getSkills(), fromTag, toTag);
                if (renamed != null) {
                    filters.setSkills(renamed);
                    search.setFilters(JSON.writeValueAsString(filters));
                    savedOfferSearchRepository.save(search);
                }
            } catch (Exception e) {
                log.debug("Skipping saved search {} filters during tag rename: {}", search.getId(), e.getMessage());
            }
        }
    }

    private List<String> renameSkillList(List<String> skills, String fromTag, String toTag) {
        if (skills == null || skills.isEmpty()) {
            return null;
        }
        boolean matched = skills.stream().anyMatch(s -> s != null && s.trim().equalsIgnoreCase(fromTag));
        if (!matched) {
            return null;
        }
        List<String> renamed = new ArrayList<>();
        for (String raw : skills) {
            if (raw == null) {
                continue;
            }
            String tag = raw.trim();
            if (tag.isEmpty()) {
                continue;
            }
            boolean isMatch = tag.equalsIgnoreCase(fromTag);
            String next = isMatch ? toTag : tag;
            if ((isMatch || SkillNames.same(next, toTag)) && renamed.stream().anyMatch(existing -> SkillNames.same(existing, next))) {
                continue;
            }
            renamed.add(next);
        }
        return renamed.equals(skills) ? null : renamed;
    }

    private String renameTechStack(String techStack, String fromTag, String toTag) {
        if (techStack == null || techStack.isBlank()) {
            return null;
        }
        boolean matched = false;
        for (String rawTag : techStack.split(",")) {
            if (rawTag.trim().equalsIgnoreCase(fromTag)) {
                matched = true;
                break;
            }
        }
        if (!matched) {
            return null;
        }
        List<String> renamed = new ArrayList<>();
        for (String rawTag : techStack.split(",")) {
            String tag = rawTag.trim();
            if (tag.isEmpty()) {
                continue;
            }
            boolean isMatch = tag.equalsIgnoreCase(fromTag);
            String next = isMatch ? toTag : tag;
            // Renaming "JS" to "JavaScript" also folds a "JavaScript" already there, without touching unrelated tags.
            if ((isMatch || SkillNames.same(next, toTag)) && renamed.stream().anyMatch(existing -> SkillNames.same(existing, next))) {
                continue;
            }
            renamed.add(next);
        }
        String joined = String.join(", ", renamed);
        return joined.equals(techStack) ? null : joined;
    }

    @Transactional(readOnly = true)
    /** A company's opportunities, as its page lists them: those it is the client of and those it is the intermediary of. */
    public List<ProjectDto> findByClientId(Long clientId) {
        log.debug("Finding projects by client id: {}", clientId);
        return projectRepository.findByClientIdOrMiddlemanId(clientId, clientId)
            .stream()
            .map(projectMapper::toDto)
            .toList();
    }

    public ProjectDto create(ProjectDto projectDto) {
        log.debug("Creating new project: {}", projectDto.getRole());
        
        if (projectDto.getClientId() == null) {
            throw new IllegalArgumentException(ErrorMessages.PROJECT_CLIENT_REQUIRED);
        }

        Project project = projectMapper.toEntity(projectDto);
        
        // Default status if not provided
        if (project.getStatus() == null) {
            project.setStatus(ProjectStatus.CONTACT);
        }
        // Who refused and why only apply to refused opportunities, the end of a mission to won ones.
        project.clearOtherOutcomes();
        
        // Set required relationships
        if (projectDto.getFreelanceId() != null) {
            Freelance freelance = freelanceRepository.findById(projectDto.getFreelanceId())
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.FREELANCE_NOT_FOUND, projectDto.getFreelanceId())));
            project.setFreelance(freelance);
        }
        
        Client client = clientRepository.findById(projectDto.getClientId())
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.CLIENT_NOT_FOUND, projectDto.getClientId())));
        project.setClient(client);
        
        if (projectDto.getMiddlemanId() != null) {
            Client middleman = clientRepository.findById(projectDto.getMiddlemanId())
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.CLIENT_NOT_FOUND, projectDto.getMiddlemanId())));
            project.setMiddleman(middleman);
        }
        
        if (projectDto.getSourceId() != null) {
            Source source = sourceRepository.findById(projectDto.getSourceId())
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.SOURCE_NOT_FOUND, projectDto.getSourceId())));
            project.setSource(source);
        }

        // Explicit season (or explicit "no season"), otherwise the season running today (if any).
        Long freelanceId = project.getFreelance() != null ? project.getFreelance().getId() : null;
        if (projectDto.getSeasonId() != null) {
            project.setSeason(seasonService.getSeasonOfFreelance(projectDto.getSeasonId(), freelanceId));
        } else if (freelanceId != null && !Boolean.TRUE.equals(projectDto.getNoSeason())) {
            seasonService.findCurrentSeason(freelanceId).ifPresent(project::setSeason);
        }
        
        Project savedProject = projectRepository.save(project);
        webhooks.publish(freelanceId, WebhookEvent.OPPORTUNITY_CREATED, WebhookPayloads.project(savedProject, null));
        
        log.info("Created project with id: {}", savedProject.getId());
        return projectMapper.toDto(savedProject);
    }

    public ProjectDto update(Long id, ProjectDto projectDto) {
        log.debug("Updating project with id: {}", id);
        
        Project existingProject = projectRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, id)));
        // Saved from a version changed meanwhile (the same opportunity edited in another tab): refused, not overwritten.
        if (projectDto.getVersion() != null && !projectDto.getVersion().equals(existingProject.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(Project.class, id);
        }

        ProjectStatus previousStatus = existingProject.getStatus();
        projectMapper.updateEntity(projectDto, existingProject);

        // A payload without a status (older clients, partial forms) must not wipe the pipeline stage.
        if (existingProject.getStatus() == null) {
            existingProject.setStatus(previousStatus != null ? previousStatus : ProjectStatus.CONTACT);
        }
        existingProject.clearOtherOutcomes();
        
        // Update relationships if provided
        if (projectDto.getClientId() != null &&
            (existingProject.getClient() == null || !projectDto.getClientId().equals(existingProject.getClient().getId()))) {
            Client client = clientRepository.findById(projectDto.getClientId())
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.CLIENT_NOT_FOUND, projectDto.getClientId())));
            existingProject.setClient(client);
        }
        
        if (projectDto.getMiddlemanId() != null) {
            if (existingProject.getMiddleman() == null || !projectDto.getMiddlemanId().equals(existingProject.getMiddleman().getId())) {
                Client middleman = clientRepository.findById(projectDto.getMiddlemanId())
                    .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.CLIENT_NOT_FOUND, projectDto.getMiddlemanId())));
                existingProject.setMiddleman(middleman);
            }
        } else {
            existingProject.setMiddleman(null);
        }
        
        if (projectDto.getSourceId() != null) {
            if (existingProject.getSource() == null || !projectDto.getSourceId().equals(existingProject.getSource().getId())) {
                Source source = sourceRepository.findById(projectDto.getSourceId())
                    .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.SOURCE_NOT_FOUND, projectDto.getSourceId())));
                existingProject.setSource(source);
            }
        } else {
            existingProject.setSource(null);
        }

        if (projectDto.getSeasonId() != null) {
            if (existingProject.getSeason() == null || !projectDto.getSeasonId().equals(existingProject.getSeason().getId())) {
                Long ownerId = existingProject.getFreelance() != null ? existingProject.getFreelance().getId() : null;
                existingProject.setSeason(seasonService.getSeasonOfFreelance(projectDto.getSeasonId(), ownerId));
            }
        } else {
            existingProject.setSeason(null);
        }
        
        // Flushed, the answer carries the new version for the next change.
        Project updatedProject = projectRepository.saveAndFlush(existingProject);
        publishStatusChange(updatedProject, previousStatus);
        
        log.info("Updated project with id: {}", updatedProject.getId());
        return projectMapper.toDto(updatedProject);
    }

    public void delete(Long id) {
        log.debug("Deleting project with id: {}", id);
        
        if (!projectRepository.existsById(id)) {
            throw new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, id));
        }
        if ((invoiceRepository != null && invoiceRepository.existsByProjectId(id)) ||
            (quoteRepository != null && quoteRepository.existsByProjectId(id))) {
            throw new ResourceInUseException(String.format(ErrorMessages.PROJECT_HAS_DOCUMENTS, id));
        }

        // Interview steps cascade with the project; journal notes, files and activity reports are not mapped on it.
        contactInteractionRepository.clearProject(id);
        if (expenseRepository != null) {
            expenseRepository.clearProject(id);
        }
        if (autopilotDraftRepository != null) {
            autopilotDraftRepository.deleteByProjectId(id);
        }
        if (inboxEmailRepository != null) {
            inboxEmailRepository.clearProject(id);
        }
        if (networkMissionTakeRepository != null) {
            networkMissionTakeRepository.deleteByProjectId(id);
        }
        if (bookingRepository != null) {
            bookingRepository.clearProject(id);
        }
        if (recurringExpenseRepository != null) {
            recurringExpenseRepository.clearProject(id);
        }
        if (subcontractorEntryRepository != null) {
            subcontractorEntryRepository.deleteBySubcontractorProjectId(id);
        }
        if (projectSubcontractorRepository != null) {
            projectSubcontractorRepository.deleteByProjectId(id);
        }
        if (projectMilestoneRepository != null) {
            projectMilestoneRepository.deleteByProjectId(id);
        }
        if (projectTimeEntryRepository != null) {
            projectTimeEntryRepository.deleteByProjectId(id);
        }
        if (missionLogEntryRepository != null) {
            missionLogEntryRepository.deleteByProjectId(id);
        }
        if (missionTransitionPlanRepository != null) {
            missionTransitionPlanRepository.deleteByProjectId(id);
        }
        if (missionPortalLinkRepository != null) {
            missionPortalLinkRepository.deleteByProjectId(id);
        }
        projectNoteRepository.deleteByProjectId(id);
        projectChatMessageRepository.deleteByProjectId(id);
        projectAttachmentRepository.deleteByProjectId(id);
        cvShareRepository.deleteByVersionsOfProject(id);
        cvVersionRepository.deleteByProjectId(id);
        activityReportRepository.deleteByProjectId(id);
        purchaseOrderRepository.deleteByProjectId(id);
        projectReferralRepository.findByProjectId(id).ifPresent(projectReferralRepository::delete);
        // An offer imported as this project can be imported again.
        jobOfferStateRepository.clearImportedProject(id);
        projectRepository.deleteById(id);
        log.info("Deleted project with id: {}", id);
    }

    public ProjectDto updateStatus(Long id, ProjectStatus status, RefusedBy refusedBy, LostReason lostReason) {
        log.debug("Updating project status with id: {} to status: {}", id, status);
        Project project = projectRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, id)));
        ProjectStatus previousStatus = project.getStatus();
        project.setStatus(status);
        project.setRefusedBy(refusedBy);
        project.setLostReason(lostReason);
        // Who refused and why only apply to refused opportunities, the end of a mission to won ones.
        project.clearOtherOutcomes();
        Project updatedProject = projectRepository.save(project);
        publishStatusChange(updatedProject, previousStatus);
        log.info("Updated project status with id: {} to status: {}", id, status);
        return projectMapper.toDto(updatedProject);
    }

    /** Tells the webhooks an opportunity changed stage, when it did. */
    void publishStatusChange(Project project, ProjectStatus previousStatus) {
        if (project.getStatus() != previousStatus && project.getFreelance() != null) {
            webhooks.publish(project.getFreelance().getId(), WebhookEvent.OPPORTUNITY_STATUS_CHANGED, WebhookPayloads.project(project, previousStatus));
        }
    }

    /** Kanban board of a workspace, limited to one season's opportunities when a season is given. */
    @Transactional(readOnly = true)
    public KanbanBoardDto getKanbanBoard(Long freelanceId, Long seasonId) {
        log.debug("Getting kanban board for freelance: {} (season: {})", freelanceId, seasonId);

        List<Project> projects = (seasonId != null ?
            projectRepository.findByFreelanceIdAndSeasonId(freelanceId, seasonId) :
            projectRepository.findByFreelanceId(freelanceId)).stream()
            .filter(project -> project.getArchivedAt() == null)
            .toList();

        Map<String, List<KanbanBoardDto.ProjectCardDto>> columns = new LinkedHashMap<>();
        for (ProjectStatus status : KANBAN_COLUMN_ORDER) {
            columns.put(status.name(), new ArrayList<>());
        }

        Set<Long> duplicateIds = findPotentialDuplicateIds(projects);

        for (Project project : projects) {
            ProjectStatus status = project.getStatus() != null ? project.getStatus() : ProjectStatus.CONTACT;
            KanbanBoardDto.ProjectCardDto card = createProjectCard(project);
            card.setIsPotentialDuplicate(duplicateIds.contains(project.getId()));
            columns.get(status.name()).add(card);
        }

        // Pin favorites to the top, then honour the manual board position (cards without one last).
        Comparator<KanbanBoardDto.ProjectCardDto> byFavorite =
            Comparator.comparingInt(card -> Boolean.TRUE.equals(card.getIsFavorite()) ? 0 : 1);
        Comparator<KanbanBoardDto.ProjectCardDto> byPosition =
            Comparator.comparing(KanbanBoardDto.ProjectCardDto::getBoardPosition,
                Comparator.nullsLast(Comparator.naturalOrder()));
        columns.values().forEach(cards -> cards.sort(byFavorite.thenComparing(byPosition)));

        KanbanBoardDto kanbanBoard = new KanbanBoardDto();
        kanbanBoard.setInactivityDays(freelanceRepository.findInactivityDays(freelanceId)
            .orElse(UserPreferenceDefaults.INACTIVITY_DAYS));
        kanbanBoard.setColumns(columns);
        kanbanBoard.setColumnOrder(KANBAN_COLUMN_ORDER.stream().map(Enum::name).toList());
        return kanbanBoard;
    }

    /**
     * Ends a won mission on the day given, saying why: its activity reports stop with that month, and it leaves the
     * missions in progress once that month is over. It stays won; {@link #resumeMission} undoes it.
     */
    public ProjectDto endMission(Long id, LocalDate endedOn, String reason) {
        Project project = projectRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, id)));
        if (!ProjectStatus.WON.equals(project.getStatus())) {
            throw new InvalidStateException("Only an accepted mission can be ended");
        }
        if (project.getStartDate() != null && endedOn.isBefore(project.getStartDate())) {
            throw new IllegalArgumentException("A mission cannot end before it starts");
        }
        project.setEndedOn(endedOn);
        project.setEndReason(reason == null ? null : reason.strip());
        Project saved = projectRepository.save(project);
        log.info("Ended mission with id: {} on {}", id, endedOn);
        return projectMapper.toDto(saved);
    }

    /** Puts a mission ended by mistake back in progress. */
    public ProjectDto resumeMission(Long id) {
        Project project = projectRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, id)));
        if (project.getEndedOn() != null) {
            project.setEndedOn(null);
            project.setEndReason(null);
            project = projectRepository.save(project);
            log.info("Resumed mission with id: {}", id);
        }
        return projectMapper.toDto(project);
    }

    /**
     * Takes an opportunity out of the pipeline into the archive, or restores it to its Kanban column: its status is
     * kept either way, and restoring it counts as activity, so the inactivity period starts again.
     */
    public ProjectDto setArchived(Long id, boolean archived) {
        Project project = projectRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, id)));
        if (archived != (project.getArchivedAt() != null)) {
            project.setArchivedAt(archived ? LocalDateTime.now(clock.withZone(dev.swirlit.indezy.scraping.FrenchDates.PARIS)) : null);
            project = projectRepository.save(project);
            log.info("{} project with id: {}", archived ? "Archived" : "Restored", id);
        }
        return projectMapper.toDto(project);
    }

    public ProjectDto toggleFavorite(Long id) {
        log.debug("Toggling favorite flag for project with id: {}", id);
        Project project = projectRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, id)));
        project.setIsFavorite(!Boolean.TRUE.equals(project.getIsFavorite()));
        Project updatedProject = projectRepository.save(project);
        log.info("Toggled favorite flag for project with id: {} to: {}", id, updatedProject.getIsFavorite());
        return projectMapper.toDto(updatedProject);
    }

    /**
     * Persists the manual order of cards within a Kanban column: each project is assigned a
     * board position matching its index in {@code orderedProjectIds}. Ids that do not belong to
     * the given freelance are ignored, so a client cannot reorder another freelance's cards.
     */
    public void reorderKanbanColumn(Long freelanceId, List<Long> orderedProjectIds) {
        if (orderedProjectIds == null || orderedProjectIds.size() > KANBAN_REORDER_MAX) {
            throw new IllegalArgumentException("A column's order holds " + KANBAN_REORDER_MAX + " cards at most");
        }
        log.debug("Reordering {} kanban cards for freelance: {}", orderedProjectIds.size(), freelanceId);
        Map<Long, Project> projectsById = new HashMap<>();
        for (Project project : projectRepository.findAllById(orderedProjectIds.stream().filter(java.util.Objects::nonNull).distinct().toList())) {
            projectsById.put(project.getId(), project);
        }

        List<Project> toSave = new ArrayList<>();
        for (int position = 0; position < orderedProjectIds.size(); position++) {
            Project project = projectsById.get(orderedProjectIds.get(position));
            if (project != null && project.getFreelance() != null &&
                project.getFreelance().getId().equals(freelanceId)) {
                project.setBoardPosition(position);
                toSave.add(project);
            }
        }
        projectRepository.saveAll(toSave);
        log.info("Reordered {} kanban cards for freelance: {}", toSave.size(), freelanceId);
    }

    private KanbanBoardDto.ProjectCardDto createProjectCard(Project project) {
        KanbanBoardDto.ProjectCardDto card = new KanbanBoardDto.ProjectCardDto();
        card.setProjectId(project.getId());
        card.setRole(project.getRole());
        card.setStatus(project.getStatus() != null ? project.getStatus().name() : ProjectStatus.CONTACT.name());
        card.setClientName(project.getClient() != null ? project.getClient().getCompanyName() : null);
        card.setMiddlemanName(project.getMiddleman() != null ? project.getMiddleman().getCompanyName() : null);
        card.setPlace(project.getPlace());
        card.setDailyRate(project.getDailyRate());
        card.setPricingKind(project.getPricingKind() != null ? project.getPricingKind().name() : null);
        card.setFixedBudget(project.getFixedBudget());
        card.setWorkMode(project.getWorkMode() != null ? project.getWorkMode().toString() : null);
        card.setTechStack(project.getTechStack());
        card.setSourceName(project.getSource() != null ? project.getSource().getName() : null);
        card.setStartDate(project.getStartDate() != null ? project.getStartDate().toString() : null);
        card.setDurationInMonths(project.getDurationInMonths());
        card.setNotes(project.getNotes());
        card.setPersonalRating(project.getPersonalRating());
        card.setIsFavorite(project.getIsFavorite());
        card.setBoardPosition(project.getBoardPosition());
        card.setUpdatedAt(project.getUpdatedAt() != null ? project.getUpdatedAt().toString() : null);
        card.setRefusedBy(project.getRefusedBy() != null ? project.getRefusedBy().name() : null);
        card.setLostReason(project.getLostReason() != null ? project.getLostReason().name() : null);

        // The opportunity's own steps, read 50 opportunities at a time (default_batch_fetch_size) rather than one query each.
        List<InterviewStep> steps = project.getSteps();
        card.setTotalSteps(steps.size());
        card.setCompletedSteps((int) steps.stream().filter(InterviewStep::isCompleted).count());
        card.setFailedSteps((int) steps.stream().filter(InterviewStep::isFailed).count());

        return card;
    }

    /**
     * Flags opportunities that look like duplicates: the same client or intermediary (ESN) and the same normalized
     * role (case-, accent-, and punctuation-folded), e.g. a mission added manually under a final client via an ESN
     * and also imported from the feed under that ESN.
     */
    private Set<Long> findPotentialDuplicateIds(List<Project> projects) {
        Map<String, Set<Long>> byCompanyAndRole = new HashMap<>();
        for (Project project : projects) {
            if (project.getId() == null || project.getRole() == null) {
                continue;
            }
            String normalizedRole = TextFolding.words(project.getRole());
            if (normalizedRole.isEmpty()) {
                continue;
            }
            if (project.getClient() != null && project.getClient().getId() != null) {
                String key = project.getClient().getId() + "|" + normalizedRole;
                byCompanyAndRole.computeIfAbsent(key, k -> new HashSet<>()).add(project.getId());
            }
            if (project.getMiddleman() != null && project.getMiddleman().getId() != null) {
                String key = project.getMiddleman().getId() + "|" + normalizedRole;
                byCompanyAndRole.computeIfAbsent(key, k -> new HashSet<>()).add(project.getId());
            }
        }

        Set<Long> duplicateIds = new HashSet<>();
        for (Set<Long> ids : byCompanyAndRole.values()) {
            if (ids.size() > 1) {
                duplicateIds.addAll(ids);
            }
        }
        return duplicateIds;
    }

    /** Restores archive/end lifecycle metadata when importing an exported opportunity. */
    void restoreImportLifecycle(Long projectId, java.time.LocalDateTime archivedAt, java.time.LocalDate endedOn, String endReason) {
        projectRepository.findById(projectId).ifPresent(project -> {
            if (archivedAt != null) {
                project.setArchivedAt(archivedAt);
            }
            if (endedOn != null) {
                project.setEndedOn(endedOn);
            }
            if (endReason != null && !endReason.isBlank()) {
                project.setEndReason(endReason.strip());
            }
            projectRepository.save(project);
        });
    }
}
