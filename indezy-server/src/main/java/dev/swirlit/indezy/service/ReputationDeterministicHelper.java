package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ExternalCompanySnapshot;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.ReviewProcessTag;
import dev.swirlit.indezy.util.TextEmails;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Deterministic fallback brief generation, defamation/PII sanitization, and text normalization helpers extracted from
 * {@link ReputationAiService}.
 */
final class ReputationDeterministicHelper {

    private static final Pattern BLOCKED_WORDS = buildBlockedWordsPattern();

    private ReputationDeterministicHelper() {
    }

    private static Pattern buildBlockedWordsPattern() {
        List<String> terms = new ArrayList<>(NetworkReviewFilter.ACCUSATIONS.size() + NetworkReviewFilter.INSULTS.size());
        terms.addAll(NetworkReviewFilter.ACCUSATIONS);
        terms.addAll(NetworkReviewFilter.INSULTS);
        StringBuilder regex = new StringBuilder("(?iu)\\b(?:");
        for (int i = 0; i < terms.size(); i++) {
            if (i > 0) {
                regex.append('|');
            }
            // Match French accented variants of folded 'e' words (e.g. illégal, débile, enculé).
            regex.append(terms.get(i).replace("e", "[eéèêë]"));
        }
        regex.append(")\\b");
        return Pattern.compile(regex.toString());
    }

    static CompanyReputationDtos.ReputationBrief deterministicBrief(CompanyReputationDtos.CompanyProfile profile,
                                                                    ExternalCompanySnapshot glassdoor) {
        CompanyReputationDtos.CompanySummary s = profile.summary();
        List<String> strengths = new ArrayList<>();
        List<String> watchOuts = new ArrayList<>();
        List<String> questions = new ArrayList<>();

        if (s.paymentAverage() != null && s.paymentAverage() >= 4.0) {
            strengths.add("Fiabilité de paiement saluée (" + s.paymentAverage() + "/5)");
        } else if (s.paymentAverage() != null && s.paymentAverage() < 3.5) {
            watchOuts.add("Retards ou tensions de paiement signalés (" + s.paymentAverage() + "/5)");
        }
        if (s.paymentDays() != null && s.paymentDays() <= 35) {
            strengths.add("Paiement vérifié rapide (" + s.paymentDays() + " jours en médiane)");
        } else if (s.paymentDays() != null && s.paymentDays() > 55) {
            watchOuts.add("Délai de paiement vérifié long (" + s.paymentDays() + " jours en médiane)");
        }
        if (s.wouldWorkAgainPercent() != null && s.wouldWorkAgainPercent() >= 75.0) {
            strengths.add(Math.round(s.wouldWorkAgainPercent()) + " % des freelances retravailleraient avec cette entreprise");
        } else if (s.wouldWorkAgainPercent() != null && s.wouldWorkAgainPercent() < 50.0) {
            watchOuts.add("Faible taux de recommandation freelance (" + Math.round(s.wouldWorkAgainPercent()) + " %)");
        }
        if (s.rateAverage() != null && s.rateAverage() >= 4.0) {
            strengths.add("Transparence TJM et périmètre appréciée (" + s.rateAverage() + "/5)");
        } else if (s.rateAverage() != null && s.rateAverage() < 3.5) {
            watchOuts.add("Transparence TJM ou périmètre jugée perfectible (" + s.rateAverage() + "/5)");
        }
        for (NetworkReviewDtos.Review r : profile.reviews()) {
            if (strengths.size() < 4 && r.pros() != null && !r.pros().isBlank()) {
                strengths.add(truncate(r.pros().strip(), 120));
            }
            if (watchOuts.size() < 4 && r.cons() != null && !r.cons().isBlank()) {
                watchOuts.add(truncate(r.cons().strip(), 120));
            }
        }
        for (ReviewProcessTag tag : s.topRedFlags()) {
            if (watchOuts.size() < 4) {
                watchOuts.add("Signal process récurrent : " + tagLabel(tag));
            }
        }
        if (strengths.isEmpty()) {
            strengths.add(s.reviewCount() + " retours freelances publiés sur " + s.companyName());
        }

        String takeaway = buildTakeaway(s, glassdoor);
        if (s.kind() == NetworkReviewKind.ESN) {
            questions.add("Quel est le TJM facturé au client final et la marge exacte appliquée sur cette mission ?");
            questions.add("Quels sont les délais contractuels de règlement après validation du CRA (30 j, 45 j ou 60 j) ?");
            questions.add("La clause de non-sollicitation est-elle strictement limitée au périmètre du client final ?");
        } else {
            questions.add("Quel est le circuit exact de validation des CRA et le délai réel de règlement des factures ?");
            questions.add("Comment est organisé le télétravail au quotidien dans l'équipe (jours imposés vs flexibilité) ?");
            questions.add("Quels sont les critères concrets de renouvellement de la mission à l'issue du premier bon de commande ?");
        }

        return new CompanyReputationDtos.ReputationBrief(
            true,
            false,
            s.reviewCount(),
            dedupe(strengths, 4),
            dedupe(watchOuts, 4),
            takeaway,
            questions);
    }

    static String sanitizeDeterministic(String raw, List<String> contactNames) {
        if (raw == null) {
            return "";
        }
        String out = TextEmails.strip(raw);
        out = NetworkReviewFilter.LINK.matcher(out).replaceAll("[lien retiré]");
        out = NetworkReviewFilter.PHONE.matcher(out).replaceAll("[numéro retiré]");
        for (String name : contactNames) {
            if (name != null && name.strip().length() >= 3) {
                out = Pattern.compile("(?iu)\\b" + Pattern.quote(name.strip()) + "\\b")
                    .matcher(out).replaceAll("un interlocuteur");
            }
        }
        out = BLOCKED_WORDS.matcher(out).replaceAll("pratique problématique");
        long letters = out.codePoints().filter(Character::isLetter).count();
        long capitals = out.codePoints().filter(Character::isUpperCase).count();
        if (letters >= NetworkReviewFilter.SHOUTING_LETTERS && capitals * 10 >= letters * 7) {
            String lower = out.toLowerCase(Locale.FRENCH);
            out = Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
        }
        return out.replaceAll("\\s{2,}", " ").strip();
    }

    static String sanitizeOptional(String value, List<String> contactNames) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String cleaned = sanitizeDeterministic(value, contactNames);
        return cleaned.isBlank() ? null : cleaned;
    }

    static List<String> contactNameTokens(Contact c) {
        List<String> tokens = new ArrayList<>();
        if (c.getFirstName() != null && !c.getFirstName().isBlank()) {
            tokens.add(c.getFirstName().strip());
        }
        if (c.getLastName() != null && !c.getLastName().isBlank()) {
            tokens.add(c.getLastName().strip());
        }
        if (c.getFirstName() != null && c.getLastName() != null) {
            tokens.add((c.getFirstName().strip() + " " + c.getLastName().strip()).strip());
        }
        return tokens;
    }

    static List<String> cleanList(List<String> raw, int limit) {
        if (raw == null) {
            return List.of();
        }
        return raw.stream().filter(s -> s != null && !s.isBlank()).map(String::strip).distinct().limit(limit).toList();
    }

    static String cleanText(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static String safe(String value) {
        return value == null ? "" : value.replace("</draft>", "[/draft]");
    }

    private static String buildTakeaway(CompanyReputationDtos.CompanySummary s, ExternalCompanySnapshot glassdoor) {
        Double indezy = s.missionOverall() != null ? s.missionOverall() : s.interviewOverall();
        if (glassdoor != null && glassdoor.getOverallRating() != null && indezy != null) {
            double gd = glassdoor.getOverallRating().doubleValue();
            if (indezy - gd >= 0.7) {
                return "CDI Glassdoor (" + gd + "/5) inférieur au vécu freelance Indezy (" + indezy + "/5) : expérience B2B plus favorable que le ressenti salarié.";
            }
            if (gd - indezy >= 0.7) {
                return "Note CDI Glassdoor élevée (" + gd + "/5) mais retours freelances Indezy plus nuancés (" + indezy + "/5) : vérifiez les conditions B2B et délais de paiement.";
            }
            return "Ressenti cohérent entre salariés Glassdoor (" + gd + "/5) et freelances Indezy (" + indezy + "/5).";
        }
        if (indezy != null) {
            return "Consensus freelance Indezy : " + indezy + "/5 sur " + s.reviewCount() + " avis publiés.";
        }
        return s.reviewCount() + " avis freelances publiés sur " + s.companyName() + ".";
    }

    private static String tagLabel(ReviewProcessTag tag) {
        return switch (tag) {
            case GHOSTING -> "Ghosting / absence de retour";
            case RATE_BAIT_AND_SWITCH -> "TJM revu à la baisse";
            case PHANTOM_MISSION -> "Mission fantôme / collecte de CV";
            case EXCESSIVE_STEPS -> "Process d'entretiens excessif";
            case FAST_AND_RESPECTFUL -> "Process rapide et respectueux";
            case CLEAR_TECHNICAL_FIT -> "Besoin technique clair";
        };
    }

    private static List<String> dedupe(List<String> raw, int limit) {
        return new ArrayList<>(new LinkedHashSet<>(raw)).stream().limit(limit).toList();
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1).strip() + "…";
    }
}
