package dev.swirlit.indezy.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The saved searches' emails and the nightly clean-ups, each run handing over to its service. */
class SchedulersTest {

    @AfterEach
    void clearInterrupt() {
        Thread.interrupted();
    }

    @Test
    void sendsTheSavedSearchesEmailsAndKeepsAnInterruptedThreadInterrupted() throws InterruptedException {
        SavedSearchEmailService emails = mock(SavedSearchEmailService.class);
        SavedSearchEmailScheduler scheduler = new SavedSearchEmailScheduler(emails);
        scheduler.sendDue();
        verify(emails).sendDue();

        when(emails.sendDue()).thenThrow(new InterruptedException());
        scheduler.sendDue();
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void anonymizesTheDormantContactsAndArchivesTheIdleOpportunitiesAsOfNow() {
        LocalDateTime before = LocalDateTime.now();
        LocalDateTime beforeParis = LocalDateTime.now(dev.swirlit.indezy.scraping.FrenchDates.PARIS);
        ContactRetentionService retention = mock(ContactRetentionService.class);
        new ContactRetentionScheduler(retention).anonymizeDormant();
        verify(retention).anonymizeDormant(argThat(now -> !now.isBefore(before)));

        ProjectArchivingService archiving = mock(ProjectArchivingService.class);
        new ProjectArchivingScheduler(archiving).archiveIdle();
        verify(archiving).archiveIdle(argThat(now -> !now.isBefore(before)),
            argThat(now -> !now.isBefore(beforeParis)));
    }
}
