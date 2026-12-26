package dev.swirlit.indezy.scraping;

import dev.swirlit.indezy.service.OfferClusteringService;
import dev.swirlit.indezy.service.OfferRateBenchmarkService;
import dev.swirlit.indezy.service.OfferSuspicionService;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfferSchedulerTest {

    private final OfferCollector collector = mock(OfferCollector.class);
    private final OfferRetention retention = mock(OfferRetention.class);
    private final OfferStore store = mock(OfferStore.class);
    private final OfferRelocation relocation = mock(OfferRelocation.class);
    private final OfferRateBenchmarkService benchmarks = mock(OfferRateBenchmarkService.class);
    private final OfferSuspicionService suspicions = mock(OfferSuspicionService.class);
    private final OfferClusteringService clustering = mock(OfferClusteringService.class);
    private final OfferScheduler scheduler = new OfferScheduler(collector, retention, store, relocation, benchmarks, suspicions, clustering);

    @Test
    void keysStoredOffersBatchAfterBatchUntilOneIsNotFull() {
        when(store.keyStoredOffers()).thenReturn(OfferStore.KEY_BATCH, OfferStore.KEY_BATCH, 12);
        when(store.keyStoredCompanies(0L)).thenReturn(812L);
        when(store.keyStoredCompanies(812L)).thenReturn(null);
        when(store.cleanStoredDescriptions(0L)).thenReturn(10L);
        when(store.cleanStoredDescriptions(10L)).thenReturn(null);
        when(store.readStoredRemotePolicies(0L)).thenReturn(20L);
        when(store.readStoredRemotePolicies(20L)).thenReturn(null);
        when(relocation.locateStoredOffers(0L)).thenReturn(50L);
        when(relocation.locateStoredOffers(50L)).thenReturn(null);

        scheduler.keyStoredOffers();

        verify(store, times(3)).keyStoredOffers();
        verify(store).keyStoredCompanies(812L);
        verify(store).cleanStoredDescriptions(10L);
        verify(store).readStoredRemotePolicies(20L);
        verify(relocation).locateStoredOffers(50L);
    }

    @Test
    void collectsAndPurgesOnSchedule() {
        scheduler.collectDueSites();
        scheduler.purgeOldOffers();

        verify(collector).collectDueSites();
        verify(retention).purge();
    }

    @Test
    void computesTheRateMediansEveryNightAndOnceAtStartWhenThereAreNone() {
        scheduler.computeRateBenchmarks();
        verify(benchmarks).refresh();
        verify(suspicions).refresh();
        scheduler.flagSuspiciousOffers();
        verify(suspicions, times(2)).refresh();
        verify(clustering).refresh();

        when(benchmarks.isEmpty()).thenReturn(false, true);
        scheduler.computeRateBenchmarksIfNone();
        verify(benchmarks).refresh();
        scheduler.computeRateBenchmarksIfNone();
        verify(benchmarks, times(2)).refresh();
    }
}
