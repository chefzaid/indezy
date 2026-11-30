package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.HelpFeedbackDay;
import dev.swirlit.indezy.repository.HelpFeedbackDayRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An answer counted into the article's row of the day, the row created once, a race with another reader tried again. */
class HelpFeedbackServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);

    private final HelpFeedbackDayRepository days = mock(HelpFeedbackDayRepository.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final HelpFeedbackService service = new HelpFeedbackService(days,
        Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC), transactions);

    HelpFeedbackServiceTest() {
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    }

    @Test
    void addsToTheRowOfTheDayOrCreatesItOnce() {
        when(days.add("offers", TODAY, 1, 0)).thenReturn(1);
        assertThat(service.answer("offers", true)).isTrue();
        verify(days, never()).saveAndFlush(any());

        when(days.add("faq", TODAY, 0, 1)).thenReturn(0);
        assertThat(service.answer("faq", false)).isTrue();
        verify(days).saveAndFlush(any(HelpFeedbackDay.class));
    }

    @Test
    void countsIntoTheRowAnotherReaderCreatedAtTheSameMoment() {
        // The first try finds no row and creates it as another reader does: the second adds to that reader's row.
        when(days.add(eq("offers"), eq(TODAY), anyInt(), anyInt())).thenReturn(0, 1);
        when(days.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThat(service.answer("offers", true)).isTrue();
        verify(days, times(2)).add("offers", TODAY, 1, 0);
        verify(transactions, times(2)).getTransaction(any());
    }

    @Test
    void countsNothingWhenEveryTryRacesOrTheDayIsFullOrTheNameCannotBeAnArticles() {
        when(days.add(any(), any(), anyInt(), anyInt())).thenReturn(0);
        when(days.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));
        assertThat(service.answer("offers", true)).isFalse();

        when(days.countByDay(TODAY)).thenReturn((long) HelpFeedbackService.ARTICLES_A_DAY);
        assertThat(service.answer("faq", true)).isFalse();

        assertThat(service.answer("../etc", true)).isFalse();
        assertThat(service.answer(null, true)).isFalse();
    }

    @Test
    void countsAtMostTheHoursAnswersOfOneAddress() {
        when(days.add("offers", TODAY, 1, 0)).thenReturn(1);
        for (int answer = 0; answer < HelpFeedbackService.ANSWERS_AN_HOUR; answer++) {
            service.answer("203.0.113.7", "offers", true);
        }
        assertThat(service.answer("203.0.113.7", "offers", true)).isFalse();
        assertThat(service.answer("198.51.100.2", "offers", true)).isTrue();
    }
}
