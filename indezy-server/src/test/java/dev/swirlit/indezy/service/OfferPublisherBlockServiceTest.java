package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferPublisherBlockDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.OfferPublisherBlock;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.OfferPublisherBlockRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfferPublisherBlockServiceTest {

    private final OfferPublisherBlockRepository blocks = mock(OfferPublisherBlockRepository.class);
    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final dev.swirlit.indezy.repository.JobOfferStateRepository states = mock(dev.swirlit.indezy.repository.JobOfferStateRepository.class);
    private final OfferPublisherBlockService service = new OfferPublisherBlockService(blocks, freelances, states,
        java.time.Clock.fixed(java.time.Instant.parse("2026-11-22T10:00:00Z"), java.time.ZoneOffset.UTC));

    @Test
    void blocksAPublisherOnceUnderTheNameItWasGiven() {
        Freelance freelance = new Freelance();
        when(freelances.getReferenceById(3L)).thenReturn(freelance);
        when(blocks.save(any())).thenAnswer(invocation -> {
            OfferPublisherBlock saved = invocation.getArgument(0);
            saved.setId(8L);
            return saved;
        });

        assertThat(service.block(3L, "  Exemple Conseil ")).isEqualTo(new OfferPublisherBlockDto(8L, "Exemple Conseil"));

        ArgumentCaptor<OfferPublisherBlock> saved = ArgumentCaptor.forClass(OfferPublisherBlock.class);
        verify(blocks).save(saved.capture());
        assertThat(saved.getValue().getPublisherKey()).isEqualTo("exemple conseil");
        assertThat(saved.getValue().getFreelance()).isSameAs(freelance);
        when(blocks.findByFreelanceIdAndPublisherKey(3L, "exemple conseil")).thenReturn(Optional.of(saved.getValue()));
        // Another spelling of the same publisher answers the same block.
        assertThat(service.block(3L, "EXEMPLE-conseil")).isEqualTo(new OfferPublisherBlockDto(8L, "Exemple Conseil"));
    }

    @Test
    void refusesANameWithoutWordsAndBlocksPastTheLimit() {
        assertThatThrownBy(() -> service.block(3L, " — ")).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("A publisher's name needs a letter or a digit");
        when(blocks.countByFreelanceId(3L)).thenReturn((long) OfferPublisherBlockService.MAX_BLOCKS);
        assertThatThrownBy(() -> service.block(3L, "Acme")).isInstanceOf(InvalidStateException.class)
            .hasMessage("A workspace blocks at most 200 publishers");
        verify(blocks, never()).save(any());
    }

    @Test
    void listsAndUnblocksTheWorkspacesPublishersOnly() {
        OfferPublisherBlock block = new OfferPublisherBlock();
        block.setId(8L);
        block.setName("Acme");
        when(blocks.findByFreelanceIdOrderByNameAsc(3L)).thenReturn(List.of(block));
        when(blocks.findByIdAndFreelanceId(8L, 3L)).thenReturn(Optional.of(block));

        assertThat(service.list(3L)).containsExactly(new OfferPublisherBlockDto(8L, "Acme"));
        service.unblock(3L, 8L);
        verify(blocks).delete(block);
        assertThatThrownBy(() -> service.unblock(4L, 8L)).isInstanceOf(ResourceNotFoundException.class)
            .hasMessage("Blocked publisher not found with id: 8");
    }

    @Test
    void offersToBlockThePublishersWhoseOffersKeepBeingHidden() {
        OfferPublisherBlock blocked = new OfferPublisherBlock();
        blocked.setPublisherKey("deja bloque");
        when(blocks.findByFreelanceIdOrderByNameAsc(3L)).thenReturn(List.of(blocked));
        when(states.findKeptPublishers(3L)).thenReturn(List.of("Gardé SAS"));
        java.time.LocalDateTime expectedCutoff = java.time.LocalDateTime.now(
            java.time.Clock.fixed(java.time.Instant.parse("2026-11-22T10:00:00Z"), java.time.ZoneId.systemDefault())).minusDays(30);
        when(states.countHiddenByPublisher(3L, expectedCutoff)).thenReturn(List.of(
            new Object[] {"Conseil Y", 3L}, new Object[] {"CONSEIL Y", 3L}, new Object[] {"Petite ESN", 4L},
            new Object[] {"Déjà bloqué", 9L}, new Object[] {"Gardé SAS", 8L}, new Object[] {"Grosse ESN", 7L}));

        // Spellings fold together; a publisher kept from or blocked, or hidden fewer than five times, is not offered.
        assertThat(service.suggestions(3L)).containsExactly(new OfferPublisherBlockDto.Suggestion("Grosse ESN", 7),
            new OfferPublisherBlockDto.Suggestion("Conseil Y", 6));
    }

    @Test
    void invalidatesMarketOnBlockUnblockAndHandlesSuggestionDismissals() {
        OfferMarketService market = mock(OfferMarketService.class);
        dev.swirlit.indezy.repository.OfferSuggestionDismissalRepository dismissals =
            mock(dev.swirlit.indezy.repository.OfferSuggestionDismissalRepository.class);
        service.setMarketService(market);

        // Dismiss with null dismissals repo or punctuation-only name -> safe no-op
        service.dismissSuggestion(3L, "Acme");
        service.setDismissals(dismissals);
        service.dismissSuggestion(3L, " — ");

        // Dismiss fresh publisher -> saved; duplicate dismissal -> not saved again
        String key = OfferPublisherBlockService.dismissalKey("acme esn");
        when(freelances.getReferenceById(3L)).thenReturn(new Freelance());
        when(dismissals.existsByFreelanceIdAndSuggestionKey(3L, key)).thenReturn(false, true);
        service.dismissSuggestion(3L, "Acme \"ESN\"");
        service.dismissSuggestion(3L, "Acme ESN");
        verify(dismissals).save(any());

        // Suggestions exclude dismissed keys and punctuation-only publisher names
        when(blocks.findByFreelanceIdOrderByNameAsc(3L)).thenReturn(List.of());
        when(states.findKeptPublishers(3L)).thenReturn(List.of());
        when(dismissals.findKeys(3L)).thenReturn(List.of(key));
        when(states.countHiddenByPublisher(org.mockito.ArgumentMatchers.eq(3L), any())).thenReturn(List.of(
            new Object[] {" — ", 10L}, new Object[] {"Acme ESN", 9L}, new Object[] {"Other ESN", 6L}));
        assertThat(service.suggestions(3L)).containsExactly(new OfferPublisherBlockDto.Suggestion("Other ESN", 6));

        // Block & unblock invalidate market cache
        OfferPublisherBlock saved = new OfferPublisherBlock();
        saved.setId(15L);
        saved.setName("Other ESN");
        when(blocks.save(any())).thenReturn(saved);
        service.block(3L, "Other ESN");
        verify(market).invalidate(3L);
        when(blocks.findByIdAndFreelanceId(15L, 3L)).thenReturn(Optional.of(saved));
        service.unblock(3L, 15L);
        verify(market, org.mockito.Mockito.times(2)).invalidate(3L);
    }
}
