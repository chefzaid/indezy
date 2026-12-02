package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.ContactRelationRequest;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.CvShareDtos;
import dev.swirlit.indezy.dto.EmailTemplateDto;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.PipelineTemplateStepsRequest;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.ContactRelationRepository;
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
        CvShareService service = spy(new CvShareService(shares, profiles, mock(CvAuditService.class), Clock.systemUTC(), null));
        CvShareDtos.Share open = mock(CvShareDtos.Share.class);
        when(open.active()).thenReturn(true);
        CvShareDtos.Share closed = mock(CvShareDtos.Share.class);
        List<CvShareDtos.Share> listed = new java.util.ArrayList<>(Collections.nCopies(CvShareService.MAX_ACTIVE, open));
        listed.add(closed);
        doReturn(listed).when(service).list(WORKSPACE);

        assertThatThrownBy(() -> service.create(4L, WORKSPACE, new CvShareDtos.ShareRequest(5L, "Alten", null, 7)))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("20 links");
        verify(shares, never()).save(any());
    }
}
