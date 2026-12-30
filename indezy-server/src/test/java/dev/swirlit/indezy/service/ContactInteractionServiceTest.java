package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.dto.ContactInteractionsDto;
import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import static dev.swirlit.indezy.model.enums.InteractionChannel.EMAIL;
import static dev.swirlit.indezy.model.enums.InteractionChannel.LINKEDIN;
import static dev.swirlit.indezy.model.enums.InteractionChannel.PHONE;
import static dev.swirlit.indezy.model.enums.InteractionDirection.INCOMING;
import static dev.swirlit.indezy.model.enums.InteractionDirection.OUTGOING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContactInteractionServiceTest {

    @Test
    void anEmptyHistorySaysNothing() {
        ContactInteractionsDto summary = ContactInteractionService.summarize(List.of());

        assertThat(summary.interactions()).isEmpty();
        assertThat(summary.lastContactedOn()).isNull();
        assertThat(summary.asked()).isZero();
        assertThat(summary.responseRate()).isNull();
        assertThat(summary.preferredChannel()).isNull();
    }

    @Test
    void readsTheResponseRateFromTheAnswersKnown() {
        ContactInteractionsDto summary = ContactInteractionService.summarize(List.of(
            interaction(4, EMAIL, OUTGOING, null),
            interaction(3, EMAIL, OUTGOING, false),
            interaction(2, PHONE, OUTGOING, true),
            interaction(1, EMAIL, OUTGOING, false)));

        assertThat(summary.lastContactedOn()).isEqualTo(LocalDate.of(2026, 9, 4));
        assertThat(summary.asked()).isEqualTo(3);
        assertThat(summary.answered()).isEqualTo(1);
        assertThat(summary.responseRate()).isEqualTo(33);
        // Unanswered emails say nothing about how the contact likes to talk.
        assertThat(summary.preferredChannel()).isEqualTo(PHONE);
    }

    @Test
    void prefersTheChannelTheContactEngagesOnMostAndTheLatestOnATie() {
        assertThat(ContactInteractionService.summarize(List.of(
            interaction(4, LINKEDIN, INCOMING, null),
            interaction(3, EMAIL, OUTGOING, true),
            interaction(2, EMAIL, INCOMING, null),
            interaction(1, LINKEDIN, OUTGOING, true))).preferredChannel()).isEqualTo(LINKEDIN);
        assertThat(ContactInteractionService.summarize(List.of(
            interaction(4, PHONE, INCOMING, null),
            interaction(3, EMAIL, INCOMING, null),
            interaction(2, EMAIL, OUTGOING, true),
            interaction(1, PHONE, INCOMING, null),
            interaction(0, EMAIL, INCOMING, null))).preferredChannel()).isEqualTo(EMAIL);
    }

    @Test
    void asksTheDatabaseNothingForNoContacts() {
        ContactInteractionRepository repository = mock(ContactInteractionRepository.class);
        ContactInteractionService service = new ContactInteractionService(repository, mock(ContactRepository.class),
            mock(ProjectRepository.class), Clock.systemUTC());

        assertThat(service.lastContacted(List.of())).isEmpty();
        verifyNoInteractions(repository);
    }

    @Test
    void refusesAnExchangeBeyondTheLimit() {
        ContactInteractionRepository repository = mock(ContactInteractionRepository.class);
        when(repository.countByContactId(1L)).thenReturn((long) ContactInteractionService.MAX_INTERACTIONS);
        ContactInteractionService service = new ContactInteractionService(repository, mock(ContactRepository.class),
            mock(ProjectRepository.class), Clock.systemUTC());

        assertThatThrownBy(() -> service.create(1L, new ContactInteractionDto(null, null, null, LocalDate.of(2026, 9, 1), EMAIL,
            OUTGOING, null, null, null, null, null, null, null, null)))
            .isInstanceOf(InvalidStateException.class)
            .hasMessage("A contact keeps at most 500 interactions");
        verify(repository, never()).save(any());
    }

    @Test
    void listsTheContactsWhoseLatestMessageWaitsPastTheFollowUpPeriod() {
        ContactInteractionRepository repository = mock(ContactInteractionRepository.class);
        ContactInteraction waiting = interaction(1, EMAIL, OUTGOING, null);
        dev.swirlit.indezy.model.Project about = new dev.swirlit.indezy.model.Project();
        about.setId(42L);
        waiting.setProject(about);
        ContactInteraction older = interaction(-10, PHONE, OUTGOING, null);
        older.setContact(contact(2L, "Bob"));
        ContactInteraction answeredLater = interaction(3, EMAIL, INCOMING, null);
        answeredLater.setContact(contact(3L, "Zoé"));
        ContactInteraction before = interaction(1, EMAIL, OUTGOING, null);
        before.setContact(contact(3L, "Zoé"));
        ContactInteraction recent = interaction(9, LINKEDIN, OUTGOING, null);
        recent.setContact(contact(4L, "Dan"));
        when(repository.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(7L))
            .thenReturn(List.of(waiting, older, answeredLater, before, recent));
        ContactInteractionService service = new ContactInteractionService(repository, mock(ContactRepository.class),
            mock(ProjectRepository.class), Clock.systemUTC());

        List<DashboardStatsDto.FollowUpDue> due = service.followUpsDue(7L, 5, LocalDate.of(2026, 9, 12));

        assertThat(due).extracting(DashboardStatsDto.FollowUpDue::getName, DashboardStatsDto.FollowUpDue::getDaysWaiting)
            .containsExactly(tuple("Bob", 22L), tuple("Alice", 11L));
        assertThat(due.get(1).getChannel()).isEqualTo(EMAIL);
        assertThat(due.get(1).getSentOn()).isEqualTo(LocalDate.of(2026, 9, 1));
        // The follow-up is drafted from the opportunity the message was about.
        assertThat(due.get(1).getProjectId()).isEqualTo(42L);
        assertThat(due.get(0).getProjectId()).isNull();
    }

    @Test
    void neverRemindsToFollowUpSomeoneWhoAskedNotToBeContactedOrWasAnonymized() {
        ContactInteractionRepository repository = mock(ContactInteractionRepository.class);
        Contact refused = contact(2L, "Bob");
        refused.setDoNotContact(true);
        ContactInteraction toRefused = interaction(-10, PHONE, OUTGOING, null);
        toRefused.setContact(refused);
        Contact erased = contact(3L, "Zoé");
        erased.setAnonymizedAt(java.time.LocalDateTime.of(2026, 9, 5, 10, 0));
        ContactInteraction toErased = interaction(-5, EMAIL, OUTGOING, null);
        toErased.setContact(erased);
        ContactInteraction waiting = interaction(1, EMAIL, OUTGOING, null);
        when(repository.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(7L)).thenReturn(List.of(waiting, toRefused, toErased));
        ContactInteractionService service = new ContactInteractionService(repository, mock(ContactRepository.class),
            mock(ProjectRepository.class), Clock.systemUTC());

        assertThat(service.followUpsDue(7L, 5, LocalDate.of(2026, 9, 12))).extracting(DashboardStatsDto.FollowUpDue::getName)
            .containsExactly("Alice");
    }

    @Test
    void timesAFollowUpFromTheCompanysUsualAnswerTime() {
        Client esn = new Client();
        esn.setId(50L);
        Contact lea = contact(6L, "Léa");
        lea.setClient(esn);
        Contact paul = contact(7L, "Paul");
        paul.setClient(esn);
        // Léa answered after 3, 2 and 5 days: the median is 3.
        List<ContactInteraction> leas = new java.util.ArrayList<>();
        int[][] exchanges = {{25, 1}, {20, 0}, {12, 1}, {10, 0}, {4, 1}, {1, 0}};
        for (int[] exchange : exchanges) {
            ContactInteraction interaction = interaction(exchange[0], EMAIL, exchange[1] == 1 ? INCOMING : OUTGOING, null);
            interaction.setContact(lea);
            leas.add(interaction);
        }
        ContactInteraction waiting = interaction(28, EMAIL, OUTGOING, null);
        waiting.setContact(paul);
        List<ContactInteraction> all = new java.util.ArrayList<>(leas);
        all.add(waiting);
        assertThat(ContactInteractionService.usualAnswerDays(all)).containsExactly(java.util.Map.entry(50L, 3));

        ContactInteractionRepository repository = mock(ContactInteractionRepository.class);
        when(repository.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(7L)).thenReturn(all);
        ContactInteractionService service = new ContactInteractionService(repository, mock(ContactRepository.class),
            mock(ProjectRepository.class), Clock.systemUTC());
        // Paul waits 5 days: past Conseil's usual 3 days and its 2 days' grace, though the workspace's delay is 10.
        List<DashboardStatsDto.FollowUpDue> due = service.followUpsDue(7L, 10, LocalDate.of(2026, 9, 1).plusDays(32));
        assertThat(due).extracting(DashboardStatsDto.FollowUpDue::getName, DashboardStatsDto.FollowUpDue::getUsualAnswerDays)
            .containsExactly(tuple("Paul", 3));
        assertThat(service.followUpsDue(7L, 10, LocalDate.of(2026, 9, 1).plusDays(31))).isEmpty();
        // One answer is not enough to say.
        assertThat(ContactInteractionService.usualAnswerDays(leas.subList(4, 6))).isEmpty();
    }

    @Test
    void flagsTheCompaniesThatNeverAnswered() {
        Client silent = new Client();
        silent.setId(60L);
        silent.setCompanyName("Conseil Muet");
        Client talking = new Client();
        talking.setId(61L);
        talking.setCompanyName("Conseil Bavard");
        Contact max = contact(8L, "Max");
        max.setClient(silent);
        Contact ana = contact(9L, "Ana");
        ana.setClient(talking);
        List<ContactInteraction> all = new java.util.ArrayList<>();
        for (int day = 1; day <= 3; day++) {
            ContactInteraction toMax = interaction(day, EMAIL, OUTGOING, null);
            toMax.setContact(max);
            all.add(toMax);
            ContactInteraction toAna = interaction(day, EMAIL, OUTGOING, day == 2 ? true : null);
            toAna.setContact(ana);
            all.add(toAna);
        }
        assertThat(ContactInteractionService.unansweredCompanies(all)).containsExactly(java.util.Map.entry("Conseil Muet", 3));
        // Two messages are not enough to say.
        assertThat(ContactInteractionService.unansweredCompanies(all.subList(0, 4))).isEmpty();
    }

    @Test
    void sortAnswerAsDoNotContactStopsActiveProspectionSequences() {
        ContactInteractionRepository repository = mock(ContactInteractionRepository.class);
        ProspectionSequenceService sequences = mock(ProspectionSequenceService.class);
        ContactInteraction incoming = interaction(5, EMAIL, INCOMING, null);
        incoming.setId(99L);
        when(repository.findByIdAndContactId(99L, 1L)).thenReturn(java.util.Optional.of(incoming));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        ContactInteractionService service = new ContactInteractionService(repository, mock(ContactRepository.class),
            mock(ProjectRepository.class), Clock.systemUTC());
        service.setProspectionSequences(sequences);

        service.sortAnswer(1L, 99L, new dev.swirlit.indezy.dto.AnswerSortDto(dev.swirlit.indezy.model.enums.ReplyKind.DO_NOT_CONTACT, null));

        assertThat(incoming.getContact().getDoNotContact()).isTrue();
        verify(sequences).stopForContact(1L, dev.swirlit.indezy.model.enums.CampaignRecipientStatus.STOPPED_DNC);
    }

    @Test
    void coversCrudCvNamesSortingExportAndLookupBranches() {
        ContactInteractionRepository repository = mock(ContactInteractionRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        dev.swirlit.indezy.repository.CvProfileRepository cvProfiles = mock(dev.swirlit.indezy.repository.CvProfileRepository.class);
        dev.swirlit.indezy.repository.CvVersionRepository cvVersions = mock(dev.swirlit.indezy.repository.CvVersionRepository.class);
        ProspectionSequenceService sequences = mock(ProspectionSequenceService.class);
        Clock fixed = Clock.fixed(java.time.Instant.parse("2026-09-10T10:00:00Z"), java.time.ZoneOffset.UTC);
        ContactInteractionService service = new ContactInteractionService(repository, contacts, projects, fixed);

        // create: missing contact, future date, missing project, and happy path (incoming clears replied + stops sequences)
        Contact alice = contact(1L, "Alice");
        when(contacts.findById(99L)).thenReturn(java.util.Optional.empty());
        assertThatThrownBy(() -> service.create(99L, dto(LocalDate.of(2026, 9, 10), INCOMING, true, "hi", null, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        when(contacts.findById(1L)).thenReturn(java.util.Optional.of(alice));
        assertThatThrownBy(() -> service.create(1L, dto(LocalDate.of(2026, 9, 15), OUTGOING, null, "hi", null, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.FieldRejectedException.class);
        when(projects.findById(77L)).thenReturn(java.util.Optional.empty());
        assertThatThrownBy(() -> service.create(1L, dto(LocalDate.of(2026, 9, 10), OUTGOING, null, "  ", 77L, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        dev.swirlit.indezy.model.Project project = new dev.swirlit.indezy.model.Project();
        project.setId(5L);
        project.setRole("Lead Java");
        when(projects.findById(5L)).thenReturn(java.util.Optional.of(project));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        ContactInteractionDto created = service.create(1L, dto(LocalDate.of(2026, 9, 10), INCOMING, true, "  Called  ", 5L, null));
        assertThat(created.replied()).isNull();
        assertThat(created.summary()).isEqualTo("Called");
        assertThat(created.projectRole()).isEqualTo("Lead Java");

        service.setProspectionSequences(sequences);
        ContactInteractionDto createdBlank = service.create(1L, dto(LocalDate.of(2026, 9, 10), OUTGOING, false, "   ", null, null));
        assertThat(createdBlank.summary()).isNull();
        assertThat(createdBlank.replied()).isFalse();
        verify(sequences).stopForContact(1L, dev.swirlit.indezy.model.enums.CampaignRecipientStatus.REPLIED);

        // update & delete & not found
        ContactInteraction existing = interaction(10, EMAIL, OUTGOING, null);
        existing.setId(11L);
        existing.setVersion(2L);
        when(repository.findByIdAndContactId(11L, 1L)).thenReturn(java.util.Optional.of(existing));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        assertThat(service.update(1L, 11L, new ContactInteractionDto(null, null, null, LocalDate.of(2026, 9, 10), PHONE,
            OUTGOING, true, null, null, null, null, null, null, 2L)).channel()).isEqualTo(PHONE);
        service.delete(1L, 11L);
        verify(repository).delete(existing);
        when(repository.findByIdAndContactId(404L, 1L)).thenReturn(java.util.Optional.empty());
        assertThatThrownBy(() -> service.delete(1L, 404L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // sortAnswer: outgoing rejected, NOT_NOW default & explicit date, DNC without sequences, undo DNC, non-DNC transition
        ContactInteractionService noSeq = new ContactInteractionService(repository, contacts, projects, fixed);
        assertThatThrownBy(() -> noSeq.sortAnswer(1L, 11L, new dev.swirlit.indezy.dto.AnswerSortDto(
            dev.swirlit.indezy.model.enums.ReplyKind.INTERESTED, null)))
            .isInstanceOf(dev.swirlit.indezy.exception.FieldRejectedException.class);

        ContactInteraction inc = interaction(10, EMAIL, INCOMING, null);
        inc.setId(12L);
        when(repository.findByIdAndContactId(12L, 1L)).thenReturn(java.util.Optional.of(inc));
        assertThat(noSeq.sortAnswer(1L, 12L, new dev.swirlit.indezy.dto.AnswerSortDto(
            dev.swirlit.indezy.model.enums.ReplyKind.NOT_NOW, null)).writeBackOn()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(noSeq.sortAnswer(1L, 12L, new dev.swirlit.indezy.dto.AnswerSortDto(
            dev.swirlit.indezy.model.enums.ReplyKind.NOT_NOW, LocalDate.of(2026, 11, 1))).writeBackOn())
            .isEqualTo(LocalDate.of(2026, 11, 1));
        noSeq.sortAnswer(1L, 12L, new dev.swirlit.indezy.dto.AnswerSortDto(
            dev.swirlit.indezy.model.enums.ReplyKind.DO_NOT_CONTACT, null));
        assertThat(inc.getContact().getDoNotContact()).isTrue();
        noSeq.sortAnswer(1L, 12L, new dev.swirlit.indezy.dto.AnswerSortDto(
            dev.swirlit.indezy.model.enums.ReplyKind.INTERESTED, null));
        assertThat(inc.getContact().getDoNotContact()).isFalse();
        assertThat(inc.getWriteBackOn()).isNull();
        noSeq.sortAnswer(1L, 12L, new dev.swirlit.indezy.dto.AnswerSortDto(
            dev.swirlit.indezy.model.enums.ReplyKind.NO_NEED, null));
        assertThat(inc.getContact().getDoNotContact()).isFalse();
    }

    @Test
    void coversListCvNamesSentEmailFollowUpWriteBackAndStatsEdges() {
        ContactInteractionRepository repository = mock(ContactInteractionRepository.class);
        dev.swirlit.indezy.repository.CvProfileRepository cvProfiles = mock(dev.swirlit.indezy.repository.CvProfileRepository.class);
        dev.swirlit.indezy.repository.CvVersionRepository cvVersions = mock(dev.swirlit.indezy.repository.CvVersionRepository.class);
        ContactInteractionService service = new ContactInteractionService(repository, mock(ContactRepository.class),
            mock(ProjectRepository.class), Clock.systemUTC());

        ContactInteraction withProfile = interaction(2, EMAIL, OUTGOING, true);
        withProfile.setCvProfileId(10L);
        withProfile.setEmailSentAt(java.time.Instant.parse("2026-09-02T09:00:00Z"));
        withProfile.setEmailToken("tok");
        withProfile.setEmailOpens(3);
        ContactInteraction withVersion = interaction(1, EMAIL, OUTGOING, null);
        withVersion.setCvVersionId(20L);
        withVersion.setEmailSentAt(java.time.Instant.parse("2026-09-01T09:00:00Z"));

        // Without CV repos injected
        when(repository.findByContactIdOrderByOccurredOnDescIdDesc(1L)).thenReturn(List.of(withProfile, withVersion));
        ContactInteractionsDto withoutRepos = service.list(1L);
        assertThat(withoutRepos.interactions().get(0).email().cv().name()).isNull();
        assertThat(withoutRepos.interactions().get(1).email().opens()).isZero();

        // With CV repos injected (including null/blank names)
        service.setCvs(cvProfiles, cvVersions);
        dev.swirlit.indezy.model.CvProfile p10 = new dev.swirlit.indezy.model.CvProfile();
        p10.setId(10L);
        p10.setName("Java Lead");
        dev.swirlit.indezy.model.CvProfile p11 = new dev.swirlit.indezy.model.CvProfile();
        p11.setId(11L);
        dev.swirlit.indezy.model.CvVersion v20 = new dev.swirlit.indezy.model.CvVersion();
        v20.setId(20L);
        v20.setLabel("  ");
        dev.swirlit.indezy.model.CvVersion v21 = new dev.swirlit.indezy.model.CvVersion();
        v21.setId(21L);
        ContactInteraction withBlankCv = interaction(3, EMAIL, OUTGOING, null);
        withBlankCv.setCvProfileId(11L);
        withBlankCv.setEmailSentAt(java.time.Instant.parse("2026-09-03T09:00:00Z"));
        ContactInteraction withNullVer = interaction(4, EMAIL, OUTGOING, null);
        withNullVer.setCvVersionId(21L);
        withNullVer.setEmailSentAt(java.time.Instant.parse("2026-09-04T09:00:00Z"));
        when(cvProfiles.findAllById(any())).thenReturn(List.of(p10, p11));
        when(cvVersions.findAllById(any())).thenReturn(List.of(v20, v21));
        when(repository.findByProjectIdOrderByOccurredOnDescIdDesc(5L))
            .thenReturn(List.of(withProfile, withVersion, withBlankCv, withNullVer));
        List<ContactInteractionDto> forProject = service.listForProject(5L);
        assertThat(forProject.get(0).email().cv().name()).isEqualTo("Java Lead");
        assertThat(forProject.get(1).email().cv().name()).isNull();
        assertThat(forProject.get(2).email().cv().name()).isNull();

        // recordedSince, lastContacted, lastContactedInWorkspace, statusSuggestions, usualAnswerDays, export
        assertThat(service.recordedSince(List.of(), java.time.LocalDateTime.now())).isEmpty();
        when(repository.findByContactIdInAndCreatedAtAfter(eq(List.of(1L)), any())).thenReturn(List.of(withProfile));
        assertThat(service.recordedSince(List.of(1L), java.time.LocalDateTime.now())).containsKey(1L);
        ContactInteractionRepository.LastInteraction row = mock(ContactInteractionRepository.LastInteraction.class);
        when(row.getContactId()).thenReturn(1L);
        when(row.getLastOn()).thenReturn(LocalDate.of(2026, 9, 2));
        when(repository.findLastByContactIds(List.of(1L))).thenReturn(List.of(row));
        when(repository.findLastByFreelanceId(7L)).thenReturn(List.of(row));
        assertThat(service.lastContacted(List.of(1L))).containsEntry(1L, LocalDate.of(2026, 9, 2));
        assertThat(service.lastContactedInWorkspace(7L)).containsEntry(1L, LocalDate.of(2026, 9, 2));

        // followUpsDue write-back due vs future write-back & even median usualAnswerDays & unansweredCompanies edge nulls
        Client esn = new Client();
        esn.setId(55L);
        esn.setCompanyName("ESN");
        Contact dueWriteBackContact = contact(10L, "Nina");
        dueWriteBackContact.setClient(esn);
        ContactInteraction wbDue = interaction(1, EMAIL, INCOMING, null);
        wbDue.setContact(dueWriteBackContact);
        wbDue.setWriteBackOn(LocalDate.of(2026, 9, 10));
        ContactInteraction wbFuture = interaction(1, EMAIL, INCOMING, null);
        wbFuture.setContact(contact(11L, "Omar"));
        wbFuture.setWriteBackOn(LocalDate.of(2026, 9, 20));
        ContactInteraction repliedOut = interaction(1, EMAIL, OUTGOING, false);
        repliedOut.setContact(contact(12L, "Zed"));
        when(repository.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(7L))
            .thenReturn(List.of(wbDue, wbFuture, repliedOut));
        assertThat(service.followUpsDue(7L, 5, LocalDate.of(2026, 9, 12)))
            .extracting(DashboardStatsDto.FollowUpDue::getName, DashboardStatsDto.FollowUpDue::getClientName)
            .containsExactly(tuple("Nina", "ESN"));
        assertThat(service.statusSuggestions(7L, LocalDate.of(2026, 9, 12))).isEmpty();
        assertThat(service.usualAnswerDays(7L)).isEmpty();
        assertThat(service.export(7L)).hasSize(3);
    }

    @Test
    void coversUsualAnswerDaysEvenMedianAndUnansweredCompaniesNullGuards() {
        Client esn = new Client();
        esn.setId(55L);
        esn.setCompanyName("ESN");
        // usualAnswerDays even count + consecutive outgoing + incoming before outgoing + null client
        Contact cEven = contact(20L, "Eve");
        cEven.setClient(esn);
        ContactInteraction i5 = interaction(10, EMAIL, INCOMING, null);
        i5.setContact(cEven);
        ContactInteraction i4 = interaction(6, EMAIL, OUTGOING, null);
        i4.setContact(cEven);
        ContactInteraction i3 = interaction(5, EMAIL, OUTGOING, null);
        i3.setContact(cEven);
        ContactInteraction i2 = interaction(3, EMAIL, INCOMING, null);
        i2.setContact(cEven);
        ContactInteraction i1 = interaction(1, EMAIL, OUTGOING, null);
        i1.setContact(cEven);
        ContactInteraction i0 = interaction(0, EMAIL, INCOMING, null);
        i0.setContact(cEven);
        ContactInteraction noClient = interaction(1, EMAIL, OUTGOING, null);
        assertThat(ContactInteractionService.usualAnswerDays(List.of(i5, i4, i3, i2, i1, i0, noClient)))
            .containsEntry(55L, 4);

        // unansweredCompanies skips null contact / null client / null id / null companyName and counts incoming as reply
        ContactInteraction nullContact = new ContactInteraction();
        Client noId = new Client();
        noId.setCompanyName("NoId");
        Contact cNoId = contact(30L, "A");
        cNoId.setClient(noId);
        ContactInteraction ciNoId = interaction(1, EMAIL, OUTGOING, null);
        ciNoId.setContact(cNoId);
        Client noName = new Client();
        noName.setId(88L);
        Contact cNoName = contact(31L, "B");
        cNoName.setClient(noName);
        ContactInteraction ciNoName = interaction(1, EMAIL, OUTGOING, null);
        ciNoName.setContact(cNoName);
        ContactInteraction ciIncoming = interaction(1, EMAIL, INCOMING, null);
        ciIncoming.setContact(cEven);
        assertThat(ContactInteractionService.unansweredCompanies(List.of(nullContact, noClient, ciNoId, ciNoName, ciIncoming))).isEmpty();
    }

    private static ContactInteractionDto dto(LocalDate on, InteractionDirection dir, Boolean replied, String summary,
                                             Long projectId, Long version) {
        return new ContactInteractionDto(null, null, null, on, EMAIL, dir, replied, summary, projectId, null, null, null, null, version);
    }

    private static Contact contact(Long id, String firstName) {
        Contact contact = new Contact();
        contact.setId(id);
        contact.setFirstName(firstName);
        return contact;
    }

    private static ContactInteraction interaction(int day, InteractionChannel channel, InteractionDirection direction,
                                                  Boolean replied) {
        ContactInteraction interaction = new ContactInteraction();
        interaction.setContact(contact(1L, "Alice"));
        interaction.setOccurredOn(LocalDate.of(2026, 9, 1).plusDays(day - 1L));
        interaction.setChannel(channel);
        interaction.setDirection(direction);
        interaction.setReplied(replied);
        return interaction;
    }
}
