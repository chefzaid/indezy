package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.CvRewriteAiService;
import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.ContactPersonalDataDto;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.SourceDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.mapper.SourceMapper;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.AutopilotDraft;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.ContactRelation;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.CvVersion;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InboxEmail;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectAttachment;
import dev.swirlit.indezy.model.ScheduledContactEmail;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.Testimonial;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.CvShareRepository;
import dev.swirlit.indezy.repository.CvVersionRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.JobOfferStateRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.OfferSuggestionDismissalRepository;
import dev.swirlit.indezy.repository.ProjectAttachmentRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AttachmentCvAndSourceBranchTest {

    @Test
    void projectAttachmentCoversUploadMalwareRenameAndFilenameBranches() throws Exception {
        ProjectAttachmentRepository attachments = mock(ProjectAttachmentRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        CvProfileRepository cvProfiles = mock(CvProfileRepository.class);
        MalwareScanner scanner = mock(MalwareScanner.class);
        Transactions tx = mock(Transactions.class);
        when(tx.write(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());

        ProjectAttachmentService service = new ProjectAttachmentService(attachments, projects, cvProfiles);
        service.setUploadSupport(scanner, tx);

        assertThatThrownBy(() -> service.upload(1L, null, null)).isInstanceOf(IllegalArgumentException.class);
        MockMultipartFile empty = new MockMultipartFile("f", "a.pdf", "application/pdf", new byte[0]);
        assertThatThrownBy(() -> service.upload(1L, empty, null)).isInstanceOf(IllegalArgumentException.class);

        ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", pngOut);
        MockMultipartFile png = new MockMultipartFile("f", "dir\\img.png", "image/png", pngOut.toByteArray());

        when(scanner.scan(any())).thenReturn(Optional.of("EICAR"));
        assertThatThrownBy(() -> service.upload(1L, png, null)).isInstanceOf(IllegalArgumentException.class);

        when(scanner.scan(any())).thenReturn(Optional.empty());
        Freelance f = new Freelance();
        f.setId(5L);
        Project p = new Project();
        p.setId(1L);
        p.setFreelance(f);
        when(projects.findById(1L)).thenReturn(Optional.of(p));
        when(attachments.countByProjectId(1L)).thenReturn(0L);
        when(cvProfiles.findByIdAndFreelanceId(9L, 5L)).thenReturn(Optional.of(new CvProfile()));
        when(attachments.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(attachments.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service.upload(1L, png, 9L).cvProfileId()).isEqualTo(9L);

        ProjectAttachment existing = new ProjectAttachment();
        existing.setId(7L);
        existing.setFileName("old.pdf");
        existing.setContentType("application/pdf");
        when(attachments.findById(7L)).thenReturn(Optional.of(existing));
        assertThatThrownBy(() -> service.rename(7L, "   ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.rename(7L, null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.rename(7L, "new.pdf").fileName()).isEqualTo("new.pdf");
        assertThat(ProjectAttachmentService.fileName(null)).isEqualTo("attachment");
        assertThat(ProjectAttachmentService.fileName("a".repeat(300))).hasSize(ProjectAttachment.NAME_MAX);

        // Oversized file rejected
        MockMultipartFile oversized = new MockMultipartFile("f", "big.pdf", "application/pdf", "%PDF-1.7".getBytes()) {
            @Override
            public long getSize() {
                return ProjectAttachment.MAX_BYTES + 1L;
            }
        };
        assertThatThrownBy(() -> service.upload(1L, oversized, null)).isInstanceOf(IllegalArgumentException.class);

        // Scripted PDF rejected; encrypted PDF & unreadable PDF allowed by rejectScriptedPdf
        byte[] scriptedPdf;
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.getDocumentCatalog().getCOSObject().setItem(org.apache.pdfbox.cos.COSName.AA, new org.apache.pdfbox.cos.COSDictionary());
            doc.save(out);
            scriptedPdf = out.toByteArray();
        }
        assertThatThrownBy(() -> service.upload(1L, new MockMultipartFile("f", "bad.pdf", "application/pdf", scriptedPdf), null))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("scripts");

        byte[] encryptedPdf;
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.protect(new org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy("owner", "",
                new org.apache.pdfbox.pdmodel.encryption.AccessPermission()));
            doc.save(out);
            encryptedPdf = out.toByteArray();
        }
        // Minimal service without scanner/tx, with storageQuota wired, plus missing cvProfile & null freelance project
        ProjectAttachmentService bare = new ProjectAttachmentService(attachments, projects, cvProfiles);
        UserStorageQuotaService quota = mock(UserStorageQuotaService.class);
        bare.setStorageQuota(quota);
        when(cvProfiles.findByIdAndFreelanceId(88L, 5L)).thenReturn(Optional.empty());
        assertThat(bare.upload(1L, new MockMultipartFile("f", "enc.pdf", "application/pdf", encryptedPdf), 88L).cvProfileId()).isNull();
        verify(quota).checkWorkspaceQuota(5L, encryptedPdf.length, 0L);

        Project noFreelance = new Project();
        noFreelance.setId(2L);
        when(projects.findById(2L)).thenReturn(Optional.of(noFreelance));
        when(attachments.countByProjectId(2L)).thenReturn(0L);
        assertThat(bare.upload(2L, new MockMultipartFile("f", "corrupt.pdf", "application/pdf", "%PDF-1.7 broken".getBytes()), 9L)
            .cvProfileId()).isNull();
    }

    @Test
    void cvVersionCoversRenameReviewedExistsNamedAndRenumberingBranches() {
        CvVersionRepository versions = mock(CvVersionRepository.class);
        DossierService dossiers = mock(DossierService.class);
        CvRewriteAiService rewrites = mock(CvRewriteAiService.class);
        CvProfileService profiles = mock(CvProfileService.class);
        CareerService career = mock(CareerService.class);
        CvShareRepository shares = mock(CvShareRepository.class);

        CvVersionService service = new CvVersionService(versions, dossiers, rewrites, profiles, career, shares);

        when(versions.findByProjectIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of());
        assertThat(service.list(1L, 1L, 1L)).isEmpty();
        when(versions.countByProjectId(1L)).thenReturn((long) CvVersionService.VERSIONS_MAX);
        CvRewriteAiService.Reviewed rev = new CvRewriteAiService.Reviewed("Head", "Sum", List.of("Java"),
            List.of(new CvRewriteAiService.Text(1, "M1"), new CvRewriteAiService.Text(9, "OutOfBounds")),
            List.of(new CvRewriteAiService.Text(1, "P1")));
        assertThatThrownBy(() -> service.create(1L, 1L, 1L, new CvVersionService.VersionRequest("L", null, rev)))
            .isInstanceOf(InvalidStateException.class);

        CvVersion v = new CvVersion();
        v.setId(10L);
        v.setFreelanceId(1L);
        v.setProjectId(2L);
        v.setLabel("v1");
        v.setLanguage(DocumentLanguage.FR);
        v.setWording("{\"headline\":\"H\",\"summary\":\"S\",\"skills\":[\"Java\"],\"missions\":[{\"number\":1,\"description\":\"M\"}],\"positions\":[]}");
        v.setAnchors("{\"missions\":[100],\"positions\":[]}");
        when(versions.findByIdAndProjectId(10L, 2L)).thenReturn(Optional.of(v));
        when(versions.findById(10L)).thenReturn(Optional.of(v));
        when(versions.findByFreelanceIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(v));
        when(versions.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(dossiers.missionIds(1L)).thenReturn(List.of(200L, 100L));
        when(career.experiences(1L)).thenReturn(List.of(new CareerDtos.Experience(1L, "Dev", "Acme", LocalDate.now(), null, null, null, true, null)));
        when(profiles.facts(1L, 1L)).thenReturn(new CvProfileDtos.Facts(List.of("Java"), List.of(), Map.of()));

        assertThat(service.exists(1L, 2L, 10L)).isTrue();
        assertThat(service.named(1L)).containsKey(10L);
        assertThat(service.rename(1L, 1L, 2L, 10L, new CvVersionService.LabelRequest("  ")).label()).isNull();
        assertThat(service.reviewed(1L, 1L, 2L, 10L).wording().missions().getFirst().number()).isEqualTo(2);

        CvRewriteAiService.Reviewed renumbered = CvVersionService.renumbered(rev,
            new CvVersionService.Anchors(List.of(100L), List.of(50L)),
            new CvVersionService.Anchors(List.of(200L, 100L), List.of()));
        assertThat(renumbered.missions()).hasSize(1);
        assertThat(renumbered.positions()).isEmpty();
    }

    @Test
    void sourcePrivacyAndWordSuggestionsCoverRemainingBranches() {
        SourceRepository sources = mock(SourceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        SourceMapper mapper = mock(SourceMapper.class);
        SourceService sourceService = new SourceService(sources, projects, freelances, mapper);

        sourceService.deleteAll(null);
        sourceService.deleteAll(List.of());
        sourceService.deleteAll(List.of(1L, 1L));
        verify(sources).deleteAllById(List.of(1L));

        assertThatThrownBy(() -> sourceService.merge(1L, 1L)).isInstanceOf(IllegalArgumentException.class);
        Freelance f1 = new Freelance();
        f1.setId(1L);
        Freelance f2 = new Freelance();
        f2.setId(2L);
        Source s1 = new Source();
        s1.setId(1L);
        s1.setFreelance(f1);
        s1.setVersion(2L);
        Source s2 = new Source();
        s2.setId(2L);
        s2.setFreelance(f2);
        when(sources.findById(1L)).thenReturn(Optional.of(s1));
        when(sources.findById(2L)).thenReturn(Optional.of(s2));
        assertThatThrownBy(() -> sourceService.merge(1L, 2L)).isInstanceOf(IllegalArgumentException.class);

        SourceDto stale = new SourceDto();
        stale.setVersion(1L);
        stale.setFreelanceId(1L);
        assertThatThrownBy(() -> sourceService.update(1L, stale)).isInstanceOf(ObjectOptimisticLockingFailureException.class);

        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);
        JobOfferStateRepository states = mock(JobOfferStateRepository.class);
        OfferSuggestionDismissalRepository dismissals = mock(OfferSuggestionDismissalRepository.class);
        OfferWordSuggestionService words = new OfferWordSuggestionService(states, clock);
        words.dismissSuggestion(1L, "banque");
        words.setDismissals(dismissals);
        words.setFreelances(freelances);
        words.dismissSuggestion(1L, "   ");
        when(dismissals.existsByFreelanceIdAndSuggestionKey(eq(1L), any())).thenReturn(false, true);
        when(freelances.getReferenceById(1L)).thenReturn(f1);
        words.dismissSuggestion(1L, "a".repeat(35));
        words.dismissSuggestion(1L, "banque");
        when(states.findHiddenSearchTexts(eq(1L), any(), any()))
            .thenReturn(List.of("banque", "banque", "banque", "banque", "banque"));
        when(dismissals.findKeys(1L)).thenReturn(List.of());
        when(states.findKeptSearchTexts(eq(1L), any())).thenReturn(List.of());
        assertThat(words.suggestions(1L)).hasSize(1);
        assertThat(OfferWordSuggestionService.dismissalKey("  Crypto  ")).isEqualTo("wrd:crypto");
    }

    @Test
    void contactPrivacyCoversAllSupplementaryRepositories() {
        Freelance f1 = new Freelance();
        f1.setId(1L);
        f1.setFirstName("Zaid");
        f1.setLastName("Dev");
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        ContactRelationRepository relations = mock(ContactRelationRepository.class);
        ContactService contactService = mock(ContactService.class);
        AccountEventService accountEvents = mock(AccountEventService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);
        ContactPrivacyService privacy = new ContactPrivacyService(contacts, interactions, relations, contactService, accountEvents, clock);

        ScheduledContactEmailRepository sched = mock(ScheduledContactEmailRepository.class);
        AutopilotDraftRepository drafts = mock(AutopilotDraftRepository.class);
        InboxEmailRepository inbox = mock(InboxEmailRepository.class);
        TestimonialRepository testimonials = mock(TestimonialRepository.class);
        NetworkInvitationRepository invitations = mock(NetworkInvitationRepository.class);
        BookingRepository bookings = mock(BookingRepository.class);
        privacy.setSupplementaryRepositories(sched, drafts, inbox, testimonials, invitations);
        privacy.setBookingRepository(bookings);

        Contact c = new Contact();
        c.setId(5L);
        c.setFirstName("Claire");
        c.setLastName("Dupont");
        Client cl = new Client();
        cl.setCompanyName("Acme");
        c.setClient(cl);
        c.setFreelance(f1);
        Contact other = new Contact();
        other.setId(6L);
        ContactRelation rel = mock(ContactRelation.class);
        when(rel.other(5L)).thenReturn(other);
        when(contacts.findById(5L)).thenReturn(Optional.of(c));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(5L)).thenReturn(List.of(new ContactInteraction()));
        when(relations.findInvolving(List.of(5L))).thenReturn(List.of(rel));
        when(sched.findByContactIdOrderBySendAtAsc(5L)).thenReturn(List.of(new ScheduledContactEmail()));
        when(drafts.findByContactIdOrderByCreatedAtDesc(5L)).thenReturn(List.of(new AutopilotDraft()));
        when(inbox.findByContactIdOrderByCreatedAtDesc(5L)).thenReturn(List.of(new InboxEmail()));
        Testimonial t = new Testimonial();
        t.setStatus(TestimonialStatus.APPROVED);
        when(testimonials.findByContactIdOrderByIdDesc(5L)).thenReturn(List.of(t));
        when(invitations.existsByContactId(5L)).thenReturn(true);
        when(bookings.findByContactIdOrderByStartsAtAsc(5L)).thenReturn(List.of(new Booking()));

        ContactPersonalDataDto data = privacy.personalData(5L, 1L);
        assertThat(data.invitedToNetwork()).isTrue();
        assertThat(data.bookings()).hasSize(1);
        privacy.erase(5L, 1L);
    }
}
