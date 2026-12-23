package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.model.enums.DocumentLanguage;

/** French and English text of the weekly digest. */
enum WeeklyDigestLabel {
    SUBJECT("Votre semaine Indezy du %s", "Your Indezy week of %s"),
    HEADING("Bonjour %s, voici votre semaine", "Hello %s, here is your week"),
    PIPELINE("Pipeline", "Pipeline"),
    PIPELINE_LINE("%s en cours : %s premier contact, %s, %s", "%s: %s first contact, %s interviewing, %s with an offer"),
    OVERDUE("Factures en retard de paiement", "Overdue invoices"),
    OVERDUE_LINE("%s, %s, %s, en retard de %s", "%s, %s, %s, %s late"),
    REMINDED_ON(", relancée le %s", ", reminded on %s"),
    INTERVIEWS("Entretiens des 7 prochains jours", "Interviews in the next 7 days"),
    FOLLOW_UPS("Relances à faire", "Follow-ups due"),
    FOLLOW_UP_LINE("%s, sans réponse depuis %s", "%s, no answer for %s"),
    STALE("Opportunités sans nouvelles", "Opportunities gone quiet"),
    STALE_LINE("%s, rien depuis %s", "%s, nothing for %s"),
    BENCH("Objectif de la semaine", "This week's goal"),
    BENCH_ENDS("Votre mission se termine dans %s : ajoutez %s cette semaine (%d en cours).",
        "Your mission ends in %s: add %s this week (%d under way)."),
    BENCH_ENDS_NOW("Votre mission se termine aujourd'hui : ajoutez %s cette semaine (%d en cours).",
        "Your mission ends today: add %s this week (%d under way)."),
    BENCH_BETWEEN("Entre deux missions : ajoutez %s cette semaine (%d en cours).",
        "Between missions: add %s this week (%d under way)."),
    ENDING("Missions qui se terminent", "Missions ending"),
    ENDING_LINE("%s, fin le %s", "%s, ends on %s"),
    OFFERS_ONE("1 nouvelle offre correspond à votre profil", "1 new offer matches your profile"),
    OFFERS_MANY("%d nouvelles offres correspondent à votre profil", "%d new offers match your profile"),
    MORE("Et %d de plus", "And %d more"),
    NETWORK("Les plus aimées des étiquettes que vous suivez", "Most liked in the tags you follow"),
    NETWORK_LINE("#%s · %s : « %s » (%d J'aime)", "#%s · %s: \"%s\" (%s)"),
    NETWORK_FOLLOWED("Les plus suivies chez les membres que vous suivez", "Most reacted to among the members you follow"),
    NETWORK_FOLLOWED_LINE("%s : « %s » (%s)", "%s: \"%s\" (%s)"),
    NETWORK_MISSIONS("Missions transmises qui correspondent à votre carte", "Missions passed on that match your card"),
    NETWORK_MISSION_LINE("%s : « %s »", "%s: \"%s\""),
    NETWORK_ACTIVITY("Votre réseau cette semaine", "Your network this week"),
    FOLLOWERS_ONE("1 nouvel abonné : %s", "1 new follower: %s"),
    FOLLOWERS_MANY("%d nouveaux abonnés : %s", "%d new followers: %s"),
    VIEWERS_ONE("1 membre a consulté votre page", "1 member viewed your page"),
    VIEWERS_MANY("%d membres ont consulté votre page", "%d members viewed your page"),
    OPEN("Ouvrir Indezy", "Open Indezy"),
    WHY("Vous recevez ce résumé car vous l'avez activé dans Profil → Notifications.",
        "You receive this digest because you turned it on in Profile → Notifications."),
    CHANGE("Gérer mes notifications", "Manage my notifications"),
    UNSUBSCRIBE("Se désinscrire", "Unsubscribe"),
    TEST_EMPTY("Rien à signaler cette semaine — cet e-mail de test confirme que votre résumé hebdomadaire fonctionne.",
        "Nothing to report this week — this test email confirms your weekly digest works.");

    private final String french;
    private final String english;

    WeeklyDigestLabel(String french, String english) {
        this.french = french;
        this.english = english;
    }

    String in(DocumentLanguage language) {
        return language == DocumentLanguage.EN ? english : french;
    }

    String format(DocumentLanguage language, Object... values) {
        return String.format(language.locale(), in(language), values);
    }
}
