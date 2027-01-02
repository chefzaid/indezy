package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.ClientDto;
import dev.swirlit.indezy.dto.ContactDto;
import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.dto.ContactRelationDto;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.EmailTemplateDto;
import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.dto.MissionLogDtos;
import dev.swirlit.indezy.dto.MissionTransitionDtos;
import dev.swirlit.indezy.dto.PipelineTemplateDto;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.dto.ProjectNoteDto;
import dev.swirlit.indezy.dto.ProjectReferralDtos;
import dev.swirlit.indezy.dto.PurchaseOrderDtos;
import dev.swirlit.indezy.dto.QuoteDtos;
import dev.swirlit.indezy.dto.RecurringExpenseDtos;
import dev.swirlit.indezy.dto.SavedOfferSearchDto;
import dev.swirlit.indezy.dto.SeasonDto;
import dev.swirlit.indezy.dto.SourceDto;
import dev.swirlit.indezy.dto.SubcontractingDtos;
import dev.swirlit.indezy.dto.TestimonialDtos;
import dev.swirlit.indezy.dto.TrainingDtos;
import dev.swirlit.indezy.dto.UnavailabilityDtos;
import dev.swirlit.indezy.dto.WorkspaceImportFile;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.JobOfferState;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.CampaignSequenceStepRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.JobOfferStateRepository;
import dev.swirlit.indezy.repository.ProspectionCampaignRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.simulator.SimulatorDtos;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pass 22 branch-coverage unit tests covering {@link WorkspaceImportFile}, {@link ImageDimensions},
 * {@link ContactRetentionService}, {@link OfferStateService#groupStates}, and
 * {@link ProspectionSequenceService#stopForContacts}.
 */
class Pass22BranchCoverageTest {

    @Test
    void coversWorkspaceImportFileEmptyAndBillingBranches() {
        WorkspaceImportFile empty = new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        assertThat(empty.isEmpty()).isTrue();
        assertThat(empty.hasBillingData()).isFalse();

        BillingIdentityDto blankBilling = mock(BillingIdentityDto.class);
        when(blankBilling.legalName()).thenReturn(" ");
        when(blankBilling.siret()).thenReturn("");
        assertThat(withBilling(blankBilling).hasBillingData()).isFalse();
        assertThat(withBilling(blankBilling).isEmpty()).isTrue();

        BillingIdentityDto namedBilling = mock(BillingIdentityDto.class);
        when(namedBilling.legalName()).thenReturn("Acme SAS");
        assertThat(withBilling(namedBilling).hasBillingData()).isTrue();
        assertThat(withBilling(namedBilling).isEmpty()).isFalse();

        // Exercise every non-empty section branch of WorkspaceImportFile.isEmpty()
        assertThat(new WorkspaceImportFile(
            List.of(mock(SourceDto.class)), null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, List.of(mock(ClientDto.class)), null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, List.of(mock(ContactDto.class)), null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, List.of(mock(SeasonDto.class)), null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, List.of(mock(ProjectDto.class)), null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, List.of(mock(ProjectNoteDto.class)), null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, List.of(mock(InvoiceDtos.Invoice.class)), null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, List.of(mock(QuoteDtos.Quote.class)), null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, List.of(mock(ExpenseDtos.Expense.class)), null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, List.of(mock(ActivityReportDto.class)), null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, List.of(mock(PurchaseOrderDtos.Order.class)),
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            List.of(mock(ContactInteractionDto.class)), null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, List.of(mock(ContactRelationDto.class)), null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, List.of(mock(CareerDtos.Experience.class)), null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, List.of(mock(CareerDtos.Education.class)), null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, List.of(mock(TrainingDtos.Training.class)), null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, List.of(mock(CvProfileDtos.Profile.class)), null, null, null, null, null, null,
            null, null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, List.of(mock(TestimonialDtos.Testimonial.class)), null, null, null, null, null,
            null, null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, List.of(mock(EmailTemplateDto.class)), null, null, null, null,
            null, null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, List.of(mock(PipelineTemplateDto.class)), null, null, null,
            null, null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, List.of(mock(SavedOfferSearchDto.class)), null, null,
            null, null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, List.of(mock(SimulatorDtos.ScenarioDto.class)), null,
            null, null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, List.of(mock(RecurringExpenseDtos.RecurringView.class)),
            null, null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null,
            List.of(mock(UnavailabilityDtos.PeriodView.class)), null, null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, List.of(mock(ProjectReferralDtos.View.class)), null, null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, List.of(mock(ForfaitTrackingDtos.MilestoneView.class)), null, null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, List.of(mock(ForfaitTrackingDtos.TimeEntryView.class)), null, null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, List.of(mock(MissionLogDtos.EntryView.class)), null, null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, List.of(mock(SubcontractingDtos.SubcontractorView.class)), null, null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, List.of(mock(SubcontractingDtos.EntryView.class)), null).isEmpty()).isFalse();
        assertThat(new WorkspaceImportFile(
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, List.of(mock(MissionTransitionDtos.PlanView.class))).isEmpty()).isFalse();
    }

    @Test
    void coversImageDimensionsWebpHeaderVariantsAndBounds() {
        ImageDimensions.checkMaxPixels(null, 100);
        ImageDimensions.checkMaxPixels(new byte[0], 100);
        ImageDimensions.checkMaxPixels("not-an-image".getBytes(), 100);

        // VP8X header: 100x100 passes 10_000, fails 5_000
        byte[] vp8x = new byte[30];
        System.arraycopy("RIFFxxxxWEBPVP8X".getBytes(), 0, vp8x, 0, 16);
        vp8x[24] = 99;
        vp8x[27] = 99;
        ImageDimensions.checkMaxPixels(vp8x, 10_000);
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8x, 5_000))
            .isInstanceOf(IllegalArgumentException.class);

        // VP8L header: 64x64 lossless
        byte[] vp8l = new byte[25];
        System.arraycopy("RIFFxxxxWEBPVP8L".getBytes(), 0, vp8l, 0, 16);
        vp8l[20] = 0x2F;
        int packed = (63) | (63 << 14);
        vp8l[21] = (byte) (packed & 0xFF);
        vp8l[22] = (byte) ((packed >>> 8) & 0xFF);
        vp8l[23] = (byte) ((packed >>> 16) & 0xFF);
        vp8l[24] = (byte) ((packed >>> 24) & 0xFF);
        ImageDimensions.checkMaxPixels(vp8l, 4096);
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8l, 100))
            .isInstanceOf(IllegalArgumentException.class);

        // VP8 lossy header: 50x40 and zero-width edge case
        byte[] vp8 = new byte[30];
        System.arraycopy("RIFFxxxxWEBPVP8 ".getBytes(), 0, vp8, 0, 16);
        vp8[23] = (byte) 0x9D;
        vp8[24] = 0x01;
        vp8[25] = 0x2A;
        vp8[26] = 50;
        vp8[28] = 40;
        ImageDimensions.checkMaxPixels(vp8, 2_000);
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8, 1_000))
            .isInstanceOf(IllegalArgumentException.class);
        vp8[26] = 0;
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8, 2_000))
            .isInstanceOf(IllegalArgumentException.class);

        // Truncated RIFF/WEBP with unknown chunk falls through safely
        byte[] unknownWebp = "RIFFxxxxWEBPANIM1234567890".getBytes();
        ImageDimensions.checkMaxPixels(unknownWebp, 100);
    }

    @Test
    void coversContactRetentionServiceOptionalDependenciesAndEmptyLists() {
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        AccountEventService events = mock(AccountEventService.class);
        ContactRetentionService service = new ContactRetentionService(freelances, contacts, events);
        service.setTransactions(null);

        when(freelances.findContactRetentionWorkspaces()).thenReturn(List.<Object[]>of(
            new Object[] {10L, 20L, 3},
            new Object[] {11L, 21L, 2}));
        when(contacts.findDormant(eq(10L), any(), any())).thenReturn(List.of());
        when(contacts.findDormant(eq(11L), any(), any())).thenReturn(List.of(100L));

        int count = service.anonymizeDormant(LocalDateTime.of(2026, 6, 1, 9, 0));
        assertThat(count).isEqualTo(1);
        verify(contacts).anonymize(eq(List.of(100L)), eq(ContactRetentionService.PLACEHOLDER), any());
        verify(events).record(eq(21L), any(), eq("1"));
    }

    @Test
    void coversOfferStateServiceGroupStatesMissingCopyCreationAndStopForContactsEdgeCases() {
        JobOfferRepository offers = mock(JobOfferRepository.class);
        JobOfferStateRepository states = mock(JobOfferStateRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        OfferStateService offerStates = new OfferStateService(offers, states, freelances,
            Clock.fixed(Instant.parse("2026-10-20T10:00:00Z"), ZoneOffset.UTC));

        JobOffer o1 = new JobOffer();
        o1.setId(1L);
        JobOffer o2 = new JobOffer();
        o2.setId(2L);
        JobOfferState s1 = new JobOfferState();
        s1.setOffer(o1);
        // Deliberately leave s1.freelance null so groupStates resolves freelance lazily for missing copy o2
        Freelance f = new Freelance();
        f.setId(5L);
        when(states.findByFreelanceIdAndOfferId(5L, 1L)).thenReturn(Optional.of(s1));
        when(offers.findCopyGroupOf(o1)).thenReturn(List.of(o1, o2));
        when(states.findByFreelanceIdAndOfferIdIn(5L, List.of(2L))).thenReturn(List.of());
        when(freelances.findById(5L)).thenReturn(Optional.of(f));

        List<JobOfferState> group = offerStates.groupStates(5L, 1L);
        assertThat(group).hasSize(2);
        assertThat(group.get(1).getOffer()).isSameAs(o2);
        assertThat(group.get(1).getFreelance()).isSameAs(f);

        // ProspectionSequenceService.stopForContacts edge cases: null, empty, only-nulls, single, multi-empty, multi-active
        CampaignRecipientRepository recipientRepo = mock(CampaignRecipientRepository.class);
        ScheduledContactEmailRepository scheduledRepo = mock(ScheduledContactEmailRepository.class);
        ProspectionSequenceService seqService = new ProspectionSequenceService(
            mock(ProspectionCampaignRepository.class), mock(CampaignSequenceStepRepository.class),
            recipientRepo, mock(ContactRepository.class), scheduledRepo,
            mock(ProspectionCampaignService.class), Clock.fixed(Instant.parse("2026-10-20T10:00:00Z"), ZoneOffset.UTC));

        assertThat(seqService.stopForContacts(null, CampaignRecipientStatus.OPTED_OUT)).isZero();
        assertThat(seqService.stopForContacts(List.of(), CampaignRecipientStatus.OPTED_OUT)).isZero();
        assertThat(seqService.stopForContacts(Arrays.asList((Long) null), CampaignRecipientStatus.OPTED_OUT)).isZero();
        when(recipientRepo.findByContactIdAndStatusIn(eq(1L), anyCollection())).thenReturn(List.of());
        assertThat(seqService.stopForContacts(List.of(1L), CampaignRecipientStatus.OPTED_OUT)).isZero();
        when(recipientRepo.findByContactIdInAndStatusIn(eq(List.of(2L, 3L)), anyCollection())).thenReturn(List.of());
        assertThat(seqService.stopForContacts(List.of(2L, 3L), CampaignRecipientStatus.OPTED_OUT)).isZero();
        verify(scheduledRepo, never()).deleteByContactIdInAndCampaignIdIn(anyCollection(), anyCollection());

        CampaignRecipient r = new CampaignRecipient();
        r.setContactId(2L);
        r.setCampaignId(9L);
        r.setStatus(CampaignRecipientStatus.ACTIVE);
        when(recipientRepo.findByContactIdInAndStatusIn(eq(List.of(2L, 3L)), anyCollection())).thenReturn(List.of(r));
        assertThat(seqService.stopForContacts(List.of(2L, 3L), CampaignRecipientStatus.STOPPED_DNC)).isEqualTo(1);
        assertThat(r.getStatus()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);
        verify(scheduledRepo).deleteByContactIdInAndCampaignIdIn(List.of(2L), List.of(9L));
    }

    private static WorkspaceImportFile withBilling(BillingIdentityDto billing) {
        return new WorkspaceImportFile(
            null, null, null, null, null, null, billing, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }
}
