package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.ContactRelationRequest;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.CvShareDtos;
import dev.swirlit.indezy.dto.EmailTemplateDto;
import dev.swirlit.indezy.dto.NetworkCommunityDtos;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.PipelineTemplateStepsRequest;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.CvVersionRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvShareRepository;
import dev.swirlit.indezy.repository.EmailTemplateRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkDraftRepository;
import dev.swirlit.indezy.repository.PipelineTemplateRepository;
import dev.swirlit.indezy.repository.ProfileEducationRepository;
import dev.swirlit.indezy.repository.ProfileExperienceRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** What a workspace keeps at most: one more is refused with 409, so the screens can say which limit, and nothing is saved. */
class WorkspaceLimitsTest {

    private static final Long WORKSPACE = 7L;

    @Test
    void keepsAHundredPositionsAndAHundredSchools() {
        ProfileExperienceRepository experiences = mock(ProfileExperienceRepository.class);
        ProfileEducationRepository educations = mock(ProfileEducationRepository.class);
        CareerService career = new CareerService(experiences, educations);
        when(experiences.countByFreelanceId(WORKSPACE)).thenReturn((long) CareerService.MAX_ENTRIES);
        when(educations.countByFreelanceId(WORKSPACE)).thenReturn((long) CareerService.MAX_ENTRIES);

        assertThatThrownBy(() -> career.createExperience(WORKSPACE, new CareerDtos.ExperienceDetails("Acme", "Lead", null, null, null, null, null)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("100 positions");
        assertThatThrownBy(() -> career.createEducation(WORKSPACE, new CareerDtos.EducationDetails("ENSIMAG", null, null, null, null)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("100 schools");
        verify(experiences, never()).save(any());
        verify(educations, never()).save(any());
    }

    @Test
    void keepsFiftyPipelineTemplatesAndFiftyEmailTemplates() {
        PipelineTemplateRepository pipelineTemplates = mock(PipelineTemplateRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        when(freelances.findById(WORKSPACE)).thenReturn(Optional.of(new Freelance()));
        when(pipelineTemplates.countByFreelanceId(WORKSPACE)).thenReturn((long) PipelineTemplateService.MAX_TEMPLATES);
        PipelineTemplateService pipelines = new PipelineTemplateService(pipelineTemplates, null, null, null, null, freelances);
        assertThatThrownBy(() -> pipelines.createFromSteps(WORKSPACE, new PipelineTemplateStepsRequest("Grand compte", WORKSPACE, List.of())))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("50");
        verify(pipelineTemplates, never()).save(any());

        EmailTemplateRepository emailTemplates = mock(EmailTemplateRepository.class);
        when(emailTemplates.countByFreelanceId(WORKSPACE)).thenReturn((long) EmailTemplateService.MAX_TEMPLATES);
        EmailTemplateService emails = new EmailTemplateService(emailTemplates, freelances);
        assertThatThrownBy(() -> emails.create(WORKSPACE, new EmailTemplateDto(null, "Relance", "Suite", "Bonjour")))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("50");
        verify(emailTemplates, never()).save(any());
    }

    @Test
    void linksAContactToAHundredOthersAtMost() {
        ContactRelationRepository relations = mock(ContactRelationRepository.class);
        when(relations.countInvolving(3L)).thenReturn((long) ContactRelationService.MAX_RELATIONS);
        ContactRelationService service = new ContactRelationService(relations, mock(ContactRepository.class));
        assertThatThrownBy(() -> service.link(3L, new ContactRelationRequest(9L, null)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("100");
        verify(relations, never()).save(any());
    }

    @Test
    void keepsFiftyNetworkDraftsAMember() {
        NetworkDraftRepository drafts = mock(NetworkDraftRepository.class);
        when(drafts.countByAuthorId(4L)).thenReturn((long) NetworkDraftService.MAX_DRAFTS);
        NetworkDraftService service = new NetworkDraftService(mock(NetworkService.class), mock(NetworkPostService.class), drafts, null,
            Clock.systemUTC());
        assertThatThrownBy(() -> service.create(4L, new NetworkDtos.DraftRequest("Bonjour", null)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("50 drafts");
        verify(drafts, never()).save(any());
    }

    @Test
    void keepsTwentyCvLinksOpenAtOnceRevokedOrExpiredOnesNotCounting() {
        CvShareRepository shares = mock(CvShareRepository.class);
        CvProfileService profiles = mock(CvProfileService.class);
        CvProfileDtos.Profile profile = mock(CvProfileDtos.Profile.class);
        when(profile.id()).thenReturn(5L);
        when(profiles.list(WORKSPACE)).thenReturn(List.of(profile));
        CvShareService service = spy(new CvShareService(shares, profiles, mock(CvAuditService.class), null, Clock.systemUTC(), null));
        CvShareDtos.Share open = mock(CvShareDtos.Share.class);
        when(open.active()).thenReturn(true);
        CvShareDtos.Share closed = mock(CvShareDtos.Share.class);
        List<CvShareDtos.Share> listed = new java.util.ArrayList<>(Collections.nCopies(CvShareService.MAX_ACTIVE, open));
        listed.add(closed);
        doReturn(listed).when(service).list(WORKSPACE);

        assertThatThrownBy(() -> service.create(4L, WORKSPACE, new CvShareDtos.ShareRequest(5L, "Alten", null, 7, null)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("20 links");
        verify(shares, never()).save(any());
    }

    @Test
    void keepsTwentyCvProfilesWhetherWrittenCopiedBroughtBackOrTranslatedTheLastBeforeTheAiIsAsked() {
        CvProfileRepository profiles = mock(CvProfileRepository.class);
        CvProfileService service = new CvProfileService(profiles, null, null, null, null, null, null, null, null, null);
        when(profiles.countByFreelanceIdAndArchivedFalse(WORKSPACE)).thenReturn((long) CvProfileService.PROFILES_MAX);
        CvProfile kept = new CvProfile();
        kept.setFreelanceId(WORKSPACE);
        kept.setArchived(true);
        when(profiles.findByIdAndFreelanceId(5L, WORKSPACE)).thenReturn(Optional.of(kept));

        assertThatThrownBy(() -> service.create(4L, WORKSPACE, mock(CvProfileDtos.Details.class))).isInstanceOf(InvalidStateException.class)
            .hasMessage(CvProfileService.LIMIT_REACHED);
        assertThatThrownBy(() -> service.duplicate(4L, WORKSPACE, 5L)).hasMessage(CvProfileService.LIMIT_REACHED);
        assertThatThrownBy(() -> service.archive(WORKSPACE, 5L, false)).hasMessage(CvProfileService.LIMIT_REACHED);
        // Its translation would be a new profile: refused while reading what to translate, so the AI is not asked.
        assertThatThrownBy(() -> service.wording(4L, WORKSPACE, 5L)).hasMessage(CvProfileService.LIMIT_REACHED);
        verify(profiles, never()).save(any());
    }

    @Test
    void keepsThirtyCvVersionsAnOpportunity() {
        CvVersionRepository versions = mock(CvVersionRepository.class);
        when(versions.countByProjectId(3L)).thenReturn((long) CvVersionService.VERSIONS_MAX);
        CvVersionService service = new CvVersionService(versions, null, null, null, null, null);
        assertThatThrownBy(() -> service.create(1L, WORKSPACE, 3L, new CvVersionService.VersionRequest(null, DocumentLanguage.FR, null)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("30 CV versions");
        verify(versions, never()).save(any());
    }

    @Test
    void letsAMemberCreateTenCommunities() {
        NetworkCommunityRepository communities = mock(NetworkCommunityRepository.class);
        when(communities.countByCreatorId(4L)).thenReturn((long) NetworkCommunityService.CREATED_MAX);
        NetworkCommunityService service = new NetworkCommunityService(mock(NetworkService.class), null, null, communities, null, null, null, null, null);
        assertThatThrownBy(() -> service.create(4L, new NetworkCommunityDtos.NewCommunity("Kafka Paris", null)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("10 communities");
        verify(communities, never()).save(any());
    }

    @Test
    void keepsTwoHundredEmailsWaitingAWorkspaceWhetherPlannedOrReminders() {
        ScheduledContactEmailRepository scheduled = mock(ScheduledContactEmailRepository.class);
        when(scheduled.countByFreelanceIdAndFailedAtIsNull(WORKSPACE)).thenReturn((long) ContactEmailScheduleService.WAITING_MAX - 1);
        ContactEmailScheduleService service = new ContactEmailScheduleService(scheduled, null, null, null, Clock.systemUTC(), null);
        List<ContactEmailScheduleService.Draft> two = List.of(new ContactEmailScheduleService.Draft(1L, "Dispo", "Bonjour"),
            new ContactEmailScheduleService.Draft(2L, "Dispo", "Bonjour"));
        assertThatThrownBy(() -> service.schedule(4L, WORKSPACE, new ContactEmailScheduleService.Plan(two, false, DocumentLanguage.FR, 2, 10)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("200 emails");
        assertThatThrownBy(() -> service.remind(4L, WORKSPACE, 9L, two, DocumentLanguage.FR))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("200 emails");
        verify(scheduled, never()).save(any());
    }
}
