package dev.swirlit.indezy.dto;

import lombok.AllArgsConstructor;
import lombok.Value;

import java.time.Instant;

/** A dismissed offer suggestion (saved-search, sector-word, or publisher-block), for the account data export. */
@Value
@AllArgsConstructor
public class OfferSuggestionDismissalDto {
    String kind;
    String target;
    OfferSearchRequest filters;
    Instant dismissedAt;

    public OfferSuggestionDismissalDto(OfferSearchRequest filters, Instant dismissedAt) {
        this("search", null, filters, dismissedAt);
    }
}
