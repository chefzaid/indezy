package dev.swirlit.indezy.model.enums;

/**
 * How a freelance offer or opportunity is priced: a daily rate ({@link #REGIE}) or a total fixed-price project budget
 * ({@link #FORFAIT}). Fixed-price offers carry a project budget rather than a daily rate so they never skew TJM market
 * medians or rate benchmarks.
 */
public enum OfferPricingKind {
    REGIE,
    FORFAIT
}
