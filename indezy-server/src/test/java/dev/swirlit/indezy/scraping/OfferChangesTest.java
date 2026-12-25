package dev.swirlit.indezy.scraping;

import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferChange;
import dev.swirlit.indezy.model.enums.OfferChangeField;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OfferChangesTest {

    @Test
    void detectsRateBudgetStartAndDescriptionChangesAndIgnoresUnchangedOrDroppedDetails() {
        Instant now = Instant.parse("2026-06-15T10:00:00Z");

        // No fields set on either -> no changes
        JobOffer emptyStored = new JobOffer();
        JobOffer emptyCollected = new JobOffer();
        emptyCollected.setLastSeenAt(now);
        assertThat(OfferChanges.between(emptyStored, emptyCollected)).isEmpty();
        assertThat(OfferChanges.rate(emptyStored)).isNull();
        assertThat(OfferChanges.budget(emptyStored)).isNull();
        assertThat(OfferChanges.start(emptyStored)).isNull();

        // Single-sided min/max rate & budget + ASAP start
        JobOffer stored = new JobOffer();
        stored.setRateMin(600);
        stored.setBudgetMin(20000);
        stored.setStartAsap(true);
        stored.setDescription("Initial description");

        JobOffer same = new JobOffer();
        same.setRateMin(600);
        same.setBudgetMin(20000);
        same.setStartAsap(true);
        same.setDescription("Initial description");
        same.setLastSeenAt(now);
        assertThat(OfferChanges.between(stored, same)).isEmpty();

        // All 4 fields changed (rateMax only, budgetMax only, dated start, new description)
        JobOffer updated = new JobOffer();
        updated.setRateMax(750);
        updated.setBudgetMax(35000);
        updated.setStartDate(LocalDate.of(2026, 9, 1));
        updated.setDescription("Updated description");
        updated.setLastSeenAt(now);

        List<OfferChange> changes = OfferChanges.between(stored, updated);
        assertThat(changes).extracting(OfferChange::getField)
            .containsExactly(OfferChangeField.RATE, OfferChangeField.BUDGET, OfferChangeField.START, OfferChangeField.DESCRIPTION);
        assertThat(changes.get(0).getBefore()).isEqualTo("600|");
        assertThat(changes.get(0).getAfter()).isEqualTo("|750");
        assertThat(changes.get(1).getBefore()).isEqualTo("20000|");
        assertThat(changes.get(1).getAfter()).isEqualTo("|35000");
        assertThat(changes.get(2).getBefore()).isEqualTo("ASAP");
        assertThat(changes.get(2).getAfter()).isEqualTo("2026-09-01");

        // Description added when stored had none, or dropped when collected has none -> not flagged
        JobOffer storedNoDesc = new JobOffer();
        assertThat(OfferChanges.between(storedNoDesc, updated))
            .extracting(OfferChange::getField)
            .doesNotContain(OfferChangeField.DESCRIPTION);
        assertThat(OfferChanges.between(stored, emptyCollected)).isEmpty();
    }
}
