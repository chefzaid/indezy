package dev.swirlit.indezy.model.enums;

/** What changed on an offer its site published again with other details (see docs/features.md#mission-history). */
public enum OfferChangeField {
    /** Its daily rate: the values are "min|max", either side empty when not stated. */
    RATE,
    /** Its fixed-price (forfait) budget: the values are "min|max", either side empty when not stated. */
    BUDGET,
    /** Its start: the values are an ISO day, "ASAP", or empty. */
    START,
    /** Its description, without values. */
    DESCRIPTION
}
