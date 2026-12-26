package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.ai.KeptCvAiService;
import dev.swirlit.indezy.ai.KeptCvController;
import dev.swirlit.indezy.dto.BookingDtos;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.mapper.ClientMapper;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.push.PushService;
import dev.swirlit.indezy.realtime.NetworkEventRelay;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ActivityReportEmails;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.service.BookingService;
import dev.swirlit.indezy.service.CommuteService;
import dev.swirlit.indezy.service.OpportunityMapService;
import dev.swirlit.indezy.service.ProfessionalKilometresService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ControllerAndRealtimeBranchTest {

    @Test
    void coversRecordCompactConstructorsClientMapperAndControllerGuards() {
        assertThat(new KeptCvController.KeptRequest(null).paragraphs()).isEmpty();
        assertThat(new KeptCvController.KeptRequest(List.of(new KeptCvAiService.Kept(0, "old", "new"))).paragraphs()).hasSize(1);

        assertThat(new SourceController.BulkDeleteRequest(null).ids()).isEmpty();
        assertThat(new SourceController.BulkDeleteRequest(List.of(1L)).ids()).containsExactly(1L);

        // ClientMapper.averageDailyRate filters null and zero daily rates
        ClientMapper mapper = new ClientMapper() {
            @Override
            public dev.swirlit.indezy.dto.ClientDto toDto(Client client) {
                return null;
            }

            @Override
            public Client toEntity(dev.swirlit.indezy.dto.ClientDto dto) {
                return null;
            }

            @Override
            public void updateEntity(dev.swirlit.indezy.dto.ClientDto dto, Client client) {
            }
        };
        Project nullRate = new Project();
        Project zeroRate = new Project();
        zeroRate.setDailyRate(0);
        Project positiveRate = new Project();
        positiveRate.setDailyRate(650);
        Client client = new Client();
        client.setProjects(List.of(nullRate, zeroRate, positiveRate));
        assertThat(mapper.averageDailyRate(client)).isEqualTo(650.0);

        // ActivityReportController.setValidator with null request
        ActivityReportService reportService = mock(ActivityReportService.class);
        ActivityReportController reportController = new ActivityReportController(
            reportService, mock(ActivityReportEmails.class), mock(AccessGuard.class));
        reportController.setValidator(7L, 2026, 11, null);
        verify(reportService).setValidator(7L, YearMonth.of(2026, 11), null, null);

        // CommuteController.exportKilometres year range checks
        CommuteController commuteController = new CommuteController(
            mock(CommuteService.class), mock(AccessGuard.class),
            mock(ProfessionalKilometresService.class), mock(OpportunityMapService.class));
        assertThatThrownBy(() -> commuteController.exportKilometres(1L, 1999, DocumentLanguage.FR))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> commuteController.exportKilometres(1L, 2101, DocumentLanguage.FR))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void coversPublicBookingRateLimitsAndNetworkEventsWithAndWithoutTransaction() {
        BookingService bookings = mock(BookingService.class);
        when(bookings.icsByCancelToken("tok")).thenReturn("BEGIN:VCALENDAR");
        when(bookings.cancelByToken("tok")).thenReturn(mock(BookingDtos.Confirmation.class));
        PublicBookingController bookingController = new PublicBookingController(bookings);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.77");

        for (int i = 0; i < 60; i++) {
            assertThat(bookingController.downloadIcs("tok", req).getStatusCode().value()).isEqualTo(200);
        }
        assertThatThrownBy(() -> bookingController.downloadIcs("tok", req)).isInstanceOf(TooManyRequestsException.class);

        for (int i = 0; i < 20; i++) {
            bookingController.cancelByToken("tok", req);
        }
        assertThatThrownBy(() -> bookingController.cancelByToken("tok", req)).isInstanceOf(TooManyRequestsException.class);

        // NetworkEvents: both outside a transaction (direct) and inside an active transaction (afterCommit)
        NetworkEventRelay relay = mock(NetworkEventRelay.class);
        PushService push = mock(PushService.class);
        NetworkEvents events = new NetworkEvents(relay, push);
        events.notice(1L);
        verify(relay).send(any(), any());
        verify(push).notify(any(), any(), any(), any());

        TransactionSynchronizationManager.initSynchronization();
        try {
            events.notice(2L);
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        verify(relay, org.mockito.Mockito.times(2)).send(any(), any());
        verify(push, org.mockito.Mockito.times(2)).notify(any(), any(), any(), any());
    }
}
