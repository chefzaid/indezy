package dev.swirlit.indezy.model.enums;

/**
 * What a business expense paid for: transport, accommodation and meals, mileage allowances, telework, equipment and
 * office, services, and other. The values stored before the list grew keep their names: {@link #TRAVEL} for the trips
 * that none of the transport values names, {@link #OFFICE} for office supplies, {@link #EQUIPMENT} for IT hardware.
 */
public enum ExpenseCategory {
    TRAIN("Train", "Train"),
    PLANE("Avion", "Plane"),
    /** A taxi or a ride-hailing car. */
    TAXI("Taxi ou VTC", "Taxi or ride-hailing"),
    PUBLIC_TRANSPORT("Transports en commun", "Public transport"),
    CAR_RENTAL("Location de voiture", "Car rental"),
    FUEL("Carburant", "Fuel"),
    TOLLS("Péages", "Tolls"),
    PARKING("Stationnement", "Parking"),
    /** Another trip: what none of the transport values above names. */
    TRAVEL("Déplacement", "Travel"),
    ACCOMMODATION("Hébergement", "Accommodation"),
    /** A meal alone, on a working day away from home. */
    MEALS("Repas", "Meal"),
    /** A meal with clients or prospects. */
    CLIENT_MEALS("Repas avec des clients", "Meal with clients"),
    /** Mileage allowances (indemnités kilométriques), from the official kilometre scale. */
    MILEAGE("Indemnités kilométriques", "Mileage allowances"),
    /** A share of the home used for work: rent, energy, internet, phone, furniture. */
    TELEWORK("Télétravail", "Telework"),
    /** IT hardware. */
    EQUIPMENT("Matériel informatique", "IT hardware"),
    SOFTWARE("Logiciels et abonnements", "Software and subscriptions"),
    /** Office supplies. */
    OFFICE("Fournitures de bureau", "Office supplies"),
    COWORKING("Coworking", "Coworking"),
    PHONE_INTERNET("Téléphone et internet", "Phone and internet"),
    TRAINING("Formation", "Training"),
    BOOKS("Livres et documentation", "Books and documentation"),
    INSURANCE("Assurances", "Insurance"),
    BANK_FEES("Frais bancaires", "Bank fees"),
    /** Professional fees: an accountant, a lawyer. */
    FEES("Honoraires", "Professional fees"),
    POSTAGE("Affranchissement", "Postage"),
    OTHER("Frais", "Expense");

    private final String french;
    private final String english;

    ExpenseCategory(String french, String english) {
        this.french = french;
        this.english = english;
    }

    /** What it is called on an invoice rebilling it, in the invoice's language. */
    public String label(DocumentLanguage language) {
        return language == DocumentLanguage.EN ? english : french;
    }
}
