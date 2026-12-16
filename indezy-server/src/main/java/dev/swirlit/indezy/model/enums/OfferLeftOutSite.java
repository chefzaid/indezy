package dev.swirlit.indezy.model.enums;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Job boards Indezy looked at and does not read, each for a reason the site health page explains (the frontend
 * translates it by name; see docs/features.md#site-health). The page lists them all as sites to visit, by kind, with
 * what they take.
 */
public enum OfferLeftOutSite {
    HITECHPROS("HiTechPros", "https://www.hitechpros.com", Kind.VISIT, Access.MEMBERSHIP),
    OPTEAMIS("Opteamis", "https://www.opteamis.com", Kind.VISIT, Access.SIGN_IN),
    LOOKINGFORTECHS("LookingForTechs", "https://www.sharebound.fr", Kind.VISIT, Access.SIGN_IN),
    CAPGEMINI_TALENTNET("Capgemini TalentNet", "https://fr.capgemini.talentnet.community", Kind.VISIT, Access.CRAWLERS),
    LINKEDIN("LinkedIn", "https://www.linkedin.com", Kind.VISIT, Access.SIGN_IN),
    MON_CONSULTANT_INDEPENDANT("Mon Consultant Indépendant", "https://www.mon-consultant-independant.com", Kind.VISIT, Access.CRAWLERS),
    MALT("Malt", "https://www.malt.fr", Kind.MATCHING, Access.PROFILE),
    FREELANCE_COM("Freelance.com", "https://www.freelance.com", Kind.MATCHING, Access.PROFILE),
    WHEELOFWORK("WheelOfWork", "https://www.wheelofwork.com", Kind.MATCHING, Access.PROFILE),
    COMET("Comet", "https://www.comet.co", Kind.MATCHING, Access.PROFILE),
    AMAZING_DEV("Amazing.dev", "https://amazing.dev", Kind.MATCHING, Access.PROFILE),
    CREMEDELACREME("Crème de la Crème", "https://www.cremedelacreme.io", Kind.MATCHING, Access.PROFILE),
    UPWORK("Upwork", "https://www.upwork.com", Kind.FIXED_PRICE, Access.SIGN_IN),
    PEOPLEPERHOUR("PeoplePerHour", "https://www.peopleperhour.com", Kind.FIXED_PRICE, Access.CRAWLERS),
    COMEUP("ComeUp", "https://comeup.com", Kind.FIXED_PRICE, Access.PROFILE),
    WORKS_404("404Works", "https://www.404works.com", Kind.FIXED_PRICE, Access.PROFILE),
    FIVERR("Fiverr", "https://www.fiverr.com", Kind.FIXED_PRICE, Access.PROFILE),
    INDEED("Indeed", "https://fr.indeed.com", Kind.PERMANENT, null),
    HELLOWORK("HelloWork", "https://www.hellowork.com", Kind.PERMANENT, null),
    WELCOME_TO_THE_JUNGLE("Welcome to the Jungle", "https://www.welcometothejungle.com", Kind.PERMANENT, null),
    // Checked on 2026-12-16: 9 freelance listings among 1,040, most of them standing ads first posted years ago.
    WELOVEDEVS("WeLoveDevs", "https://welovedevs.com", Kind.PERMANENT, null),
    URBAN_LINKER("Urban Linker", "https://urbanlinker.com", Kind.PERMANENT, null),
    BLUECODERS("Bluecoders", "https://www.bluecoders.com", Kind.PERMANENT, null),
    UNLCK("UNLCK", "https://unlck.fr", Kind.PERMANENT, null),
    KONEKT("Konekt", "https://www.konekt.fr", Kind.PERMANENT, null);

    /** How a freelancer uses a site Indezy does not read. */
    public enum Kind {
        /** Missions are there to be seen in person: it takes an account, a membership or a referral, or crawlers are refused. */
        VISIT,
        /** A profile is created once and the service calls back when a mission matches. */
        MATCHING,
        /** Fixed-price project-bid and packaged-service platforms (bidding, packaged gigs, or profile inbound). */
        FIXED_PRICE,
        /** CDI-oriented: permanent jobs above all, worth a visit when looking for a salaried position too. */
        PERMANENT
    }

    /** What seeing a site's missions takes. */
    public enum Access {
        /** A paid membership. */
        MEMBERSHIP,
        /** An account. */
        SIGN_IN,
        /** Nothing for a person, but the site refuses crawlers. */
        CRAWLERS,
        /** A profile the service matches with missions. */
        PROFILE
    }

    private final String displayName;
    private final String homeUrl;
    private final Kind kind;
    private final Access access;

    OfferLeftOutSite(String displayName, String homeUrl, Kind kind, Access access) {
        this.displayName = displayName;
        this.homeUrl = homeUrl;
        this.kind = kind;
        this.access = access;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getHomeUrl() {
        return homeUrl;
    }

    public Kind getKind() {
        return kind;
    }

    public Access getAccess() {
        return access;
    }

    /**
     * A quick-launch search link filtered on freelance/independent contracts and prefilled with the member's
     * {@code keywords} and {@code city}, when the site exposes a stable freelance contract filter; {@code null}
     * otherwise.
     */
    public String freelanceSearchUrl(String keywords, String city) {
        return switch (this) {
            case INDEED -> searchUrl("https://fr.indeed.com/jobs?sc=0kf%3Ajt%28subcontract%29%3B", "q", keywords, "l", city);
            case HELLOWORK -> searchUrl("https://www.hellowork.com/fr-fr/emploi/recherche.html?c=Independant", "k", keywords, "l", city);
            case LINKEDIN -> searchUrl("https://www.linkedin.com/jobs/search/?f_JT=C", "keywords", keywords, "location", city);
            // Its search places a city through coordinates only, so the link narrows on the keywords.
            case WELOVEDEVS -> searchUrl("https://welovedevs.com/fr/app/jobs?refinementList%5BcontractTypes%5D%5B0%5D=freelance",
                "query", keywords, null, null);
            default -> null;
        };
    }

    private static String searchUrl(String base, String queryParam, String keywords, String locationParam, String city) {
        StringBuilder url = new StringBuilder(base);
        if (keywords != null && !keywords.isBlank()) {
            url.append('&').append(queryParam).append('=').append(URLEncoder.encode(keywords.trim(), StandardCharsets.UTF_8));
        }
        if (city != null && !city.isBlank()) {
            url.append('&').append(locationParam).append('=').append(URLEncoder.encode(city.trim(), StandardCharsets.UTF_8));
        }
        return url.toString();
    }
}
