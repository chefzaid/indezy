package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.model.CompanyWatch;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.repository.CompanyWatchRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CompanyWatchServiceTest {

    @Mock
    private NetworkService network;
    @Mock
    private CompanyWatchRepository watches;
    @Mock
    private CompanyReputationService reputation;
    @Mock
    private NetworkNotificationService notices;

    @Test
    void watchesUnwatchesListsAndNotifiesWatchersExceptAuthor() {
        CompanyWatchService service = new CompanyWatchService(network, watches, reputation, notices);

        CompanyWatch saved = new CompanyWatch();
        saved.setId(1L);
        saved.setUserId(10L);
        saved.setCompanyKey("siren:552100554");
        saved.setCompanyName("Acme");
        saved.setSiren("552100554");
        saved.setKind(NetworkReviewKind.CLIENT);
        saved.setCreatedAt(LocalDateTime.now());

        when(watches.findByUserIdAndCompanyKey(10L, "siren:552100554")).thenReturn(Optional.empty());
        when(watches.findByUserIdOrderByCreatedAtDescIdDesc(10L)).thenReturn(List.of(), List.of(saved));
        when(watches.save(any(CompanyWatch.class))).thenReturn(saved);

        CompanyReputationDtos.WatchedCompany watched = service.watch(10L, 100L,
            new CompanyReputationDtos.WatchRequest("siren:552100554", "Acme", "552100554", NetworkReviewKind.CLIENT));
        assertThat(watched.companyKey()).isEqualTo("siren:552100554");

        List<CompanyReputationDtos.WatchedCompany> list = service.list(10L, 100L);
        assertThat(list).hasSize(1);

        service.unwatch(10L, "siren:552100554");
        verify(watches).deleteByUserIdAndCompanyKey(10L, "siren:552100554");

        CompanyWatch authorWatch = new CompanyWatch();
        authorWatch.setUserId(20L);
        authorWatch.setCompanyKey("siren:552100554");
        CompanyWatch nullUserWatch = new CompanyWatch();
        nullUserWatch.setUserId(null);
        nullUserWatch.setCompanyKey("siren:552100554");
        CompanyWatch dupWatcher = new CompanyWatch();
        dupWatcher.setUserId(10L);
        dupWatcher.setCompanyKey("name:acme");
        when(watches.findByCompanyKeyIn(List.of("siren:552100554")))
            .thenReturn(List.of(nullUserWatch, saved, dupWatcher, authorWatch));

        service.notifyWatchersOfNewReview(20L, List.of("siren:552100554"));
        verify(notices).watchedCompanyReviews(java.util.Set.of(10L));
        verify(notices, never()).watchedCompanyReview(20L);

        // Edge cases: blank unwatch, null/empty keys notify, limit reached, key normalization fallback (null & blank), default kind
        service.unwatch(10L, null);
        service.unwatch(10L, "   ");
        service.notifyWatchersOfNewReview(20L, null);
        service.notifyWatchersOfNewReview(20L, List.of());

        when(watches.findByUserIdAndCompanyKey(10L, "name:beta")).thenReturn(Optional.empty());
        when(watches.findByUserIdOrderByCreatedAtDescIdDesc(10L)).thenReturn(List.of());
        service.watch(10L, 100L, new CompanyReputationDtos.WatchRequest(" ", "Beta", null, null));
        service.watch(10L, 100L, new CompanyReputationDtos.WatchRequest(null, "Beta", null, null));

        List<CompanyWatch> full = java.util.Collections.nCopies(CompanyWatchService.MAX_WATCHES, saved);
        when(watches.findByUserIdAndCompanyKey(10L, "siren:111222333")).thenReturn(Optional.empty());
        when(watches.findByUserIdOrderByCreatedAtDescIdDesc(10L)).thenReturn(full);
        assertThatThrownBy(() -> service.watch(10L, 100L,
            new CompanyReputationDtos.WatchRequest("", "FullCo", "111222333", NetworkReviewKind.ESN)))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
