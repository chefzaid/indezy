package dev.swirlit.indezy.model.enums;

/**
 * What a business expense paid for: transport, accommodation and meals, mileage allowances, telework, equipment and
 * office, services, and other. The values stored before the list grew keep their names: {@link #TRAVEL} for the trips
 * that none of the transport values names, {@link #OFFICE} for office supplies, {@link #EQUIPMENT} for IT hardware.
 */
public enum ExpenseCategory {
    TRAIN,
    PLANE,
    /** A taxi or a ride-hailing car. */
    TAXI,
    PUBLIC_TRANSPORT,
    CAR_RENTAL,
    FUEL,
    TOLLS,
    PARKING,
    /** Another trip: what none of the transport values above names. */
    TRAVEL,
    ACCOMMODATION,
    /** A meal alone, on a working day away from home. */
    MEALS,
    /** A meal with clients or prospects. */
    CLIENT_MEALS,
    /** Mileage allowances (indemnités kilométriques), from the official kilometre scale. */
    MILEAGE,
    /** A share of the home used for work: rent, energy, internet, phone, furniture. */
    TELEWORK,
    /** IT hardware. */
    EQUIPMENT,
    SOFTWARE,
    /** Office supplies. */
    OFFICE,
    COWORKING,
    PHONE_INTERNET,
    TRAINING,
    BOOKS,
    INSURANCE,
    BANK_FEES,
    /** Professional fees: an accountant, a lawyer. */
    FEES,
    POSTAGE,
    OTHER
}
