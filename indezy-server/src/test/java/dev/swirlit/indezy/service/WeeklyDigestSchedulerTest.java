package dev.swirlit.indezy.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WeeklyDigestSchedulerTest {

    private final WeeklyDigestService digests = mock(WeeklyDigestService.class);
    private final BookingNoticeService bookingNotices = mock(BookingNoticeService.class);
    private final NetworkMessageEmailService messageEmails = mock(NetworkMessageEmailService.class);
    private final NetworkNoticeEmailService noticeEmails = mock(NetworkNoticeEmailService.class);
    private final NetworkMeetupService meetups = mock(NetworkMeetupService.class);
    private final WeeklyDigestScheduler scheduler = new WeeklyDigestScheduler(digests, bookingNotices, messageEmails, noticeEmails, meetups);

    @AfterEach
    void clearInterrupt() {
        Thread.interrupted();
    }

    @Test
    void eachRunSendsWhatIsDue() throws InterruptedException {
        scheduler.sendDue();
        scheduler.remindEvents();
        scheduler.sendMessageEmails();
        scheduler.sendNoticeEmails();
        scheduler.sendBookingNotices();

        verify(digests).sendDue();
        verify(meetups).remindDue();
        verify(messageEmails).sendDue();
        verify(noticeEmails).sendDue();
        verify(bookingNotices).sendDue();
    }

    @Test
    void theNotificationsEmailsDoNotWaitOnTheMessagesOnes() throws InterruptedException {
        when(messageEmails.sendDue()).thenThrow(new IllegalStateException("mail server down"));

        assertThatThrownBy(scheduler::sendMessageEmails).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(noticeEmails);
        scheduler.sendNoticeEmails();
        verify(noticeEmails).sendDue();
    }

    @Test
    void anInterruptedRunKeepsTheThreadInterrupted() throws InterruptedException {
        when(digests.sendDue()).thenThrow(new InterruptedException());
        scheduler.sendDue();
        assertThat(Thread.interrupted()).isTrue();

        when(messageEmails.sendDue()).thenThrow(new InterruptedException());
        scheduler.sendMessageEmails();
        assertThat(Thread.interrupted()).isTrue();

        when(noticeEmails.sendDue()).thenThrow(new InterruptedException());
        scheduler.sendNoticeEmails();
        assertThat(Thread.interrupted()).isTrue();

        when(bookingNotices.sendDue()).thenThrow(new InterruptedException());
        scheduler.sendBookingNotices();
        assertThat(Thread.interrupted()).isTrue();
    }
}
