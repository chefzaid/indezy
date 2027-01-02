package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.ProjectStatus;

import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure deterministic NLP extraction and workspace entity-matching heuristics for {@link VoiceCaptureAiService}.
 */
final class VoiceCaptureDeterministicParser {

    private static final Pattern EMAIL_PAT = Pattern.compile("([a-zA-Z0-9._%+\\-]+@[a-zA-Z0-9.\\-]+\\.[a-zA-Z]{2,})");
    private static final Pattern PHONE_PAT = Pattern.compile("(?:\\+33|0)[1-9](?:[\\s.\\-]?\\d{2}){4}");
    private static final Pattern RATE_PAT = Pattern.compile(
        "(?iu)(?:tjm|tarif|budget|à|at)?\\s*(\\d{1,2}[\\s\\u00a0]\\d{3}|\\d{3,4})(?:[.,]\\d{1,2})?\\s*(?:€|eur|euros?)");
    private static final Pattern REMOTE_WEEK_PAT = Pattern.compile("(?iu)(\\d)\\s*(?:j|jours?|days?)\\s*(?:de\\s*)?(?:remote|t[ée]l[ée]travail|tt)");
    private static final Pattern COMPANY_PAT = Pattern.compile(
        "(?iu)(?:chez|client|esn|soci[ée]t[ée]|cabinet|at|from)\\s+([A-Z][A-Za-z0-9&\\-']+(?:\\s+[A-Z][A-Za-z0-9&\\-']+){0,2})");
    private static final Pattern CONTACT_PAT = Pattern.compile(
        "(?iu)(?:avec|appel[ée]|vu|rencontr[ée]|contact[ée]|with|spoke\\s+(?:to|with))\\s+([A-ZÀ-Ý][a-zà-ÿ\\-]+)(?:\\s+([A-ZÀ-Ý][a-zà-ÿ\\-]+))?");
    private static final Pattern ROLE_PAT = Pattern.compile(
        "(?iu)(?:mission|poste|r[ôo]le|pour\\s+(?:un|une)|looking\\s+for\\s+a)\\s+([^.,;\\n]{4,60})");
    private static final Pattern IN_DAYS_PAT = Pattern.compile("(?i)(?:dans|in)\\s+(\\d{1,2})\\s*(?:jours?|days?)");
    private static final Pattern FR_DATE_PAT = Pattern.compile("\\b(\\d{1,2})/(\\d{1,2})/((?:20)\\d{2})\\b");
    private static final Pattern ISO_DATE_PAT = Pattern.compile("\\b((?:20)\\d{2}-\\d{2}-\\d{2})\\b");
    private static final Pattern NICE_LOCATION_PAT = Pattern.compile(
        "(?iu:(?<![\\p{L}\\p{N}])(?:à|a|sur|de|vers|in|near|chez)\\s+nice(?![\\p{L}\\p{N}]))|(?<=\\S\\s)Nice(?![\\p{L}\\p{N}])");

    private VoiceCaptureDeterministicParser() {
    }

    static Extracted extract(String transcript, LocalDate today) {
        String lower = transcript.toLowerCase(Locale.ROOT);
        String email = firstGroup(EMAIL_PAT, transcript, 1);
        String phone = firstMatch(PHONE_PAT, transcript);
        Integer rate = parseInt(firstGroup(RATE_PAT, transcript, 1));

        Integer remoteDays = null;
        if (lower.contains("full remote") || lower.contains("100% remote") || lower.contains("100 % remote") ||
            lower.contains("100% télétravail") || lower.contains("100 % télétravail") || lower.contains("télétravail complet")) {
            remoteDays = 20;
        } else {
            Integer perWeek = parseInt(firstGroup(REMOTE_WEEK_PAT, transcript, 1));
            if (perWeek != null && perWeek <= 5) {
                remoteDays = perWeek * 4;
            }
        }

        String company = firstGroup(COMPANY_PAT, transcript, 1);
        boolean isFinal = !lower.contains("esn") && !lower.contains("recrut") && !lower.contains("cabinet") &&
            !lower.contains("intermédiaire");

        String contactFirst = null;
        String contactLast = null;
        Matcher cm = CONTACT_PAT.matcher(transcript);
        if (cm.find()) {
            contactFirst = cm.group(1);
            contactLast = cm.group(2);
        }

        String role = firstGroup(ROLE_PAT, transcript, 1);
        boolean hasOpp = role != null || rate != null || remoteDays != null ||
            lower.contains("mission") || lower.contains("tjm") || lower.contains("entretien");
        if (hasOpp && role == null) {
            role = "Mission freelance";
        }

        String city = detectCity(transcript);
        LocalDate nextAction = detectFollowUpDate(transcript, lower, today);
        String nextLabel = nextAction != null ? "Relance suite appel" : null;

        InteractionChannel channel = InteractionChannel.PHONE;
        if (lower.contains("linkedin")) {
            channel = InteractionChannel.LINKEDIN;
        } else if (lower.contains("email") || lower.contains("mail")) {
            channel = InteractionChannel.EMAIL;
        } else if (lower.contains("entretien") || lower.contains("visio") || lower.contains("meeting") || lower.contains("café")) {
            channel = InteractionChannel.MEETING;
        }

        ProjectStatus status = lower.contains("entretien") || lower.contains("interview") ?
            ProjectStatus.INTERVIEW : ProjectStatus.CONTACT;

        String summary = transcript.length() > ContactInteraction.SUMMARY_MAX ?
            transcript.substring(0, ContactInteraction.SUMMARY_MAX - 1) + "…" : transcript;

        return new Extracted(transcript, company, city, isFinal, contactFirst, contactLast, null, email, phone,
            hasOpp, role, rate, remoteDays, city, null, status, channel, InteractionDirection.INCOMING,
            summary, nextAction, nextLabel);
    }

    static Extracted fromAi(VoiceCaptureAiService.AiNote n, String transcript) {
        return new Extracted(
            transcript, n.companyName(), n.companyCity(), n.companyIsFinal() != null ? n.companyIsFinal() : false,
            n.contactFirstName(), n.contactLastName(), n.contactJobTitle(), n.contactEmail(), n.contactPhone(),
            Boolean.TRUE.equals(n.hasOpportunity()), n.role(), n.dailyRate(), n.remoteDaysPerMonth(),
            n.workCity(), parseIso(n.startDate()), n.status(), n.channel(), n.direction(),
            blankToNull(n.summary()) != null ? n.summary() : transcript,
            parseIso(n.nextActionOn()), n.nextActionLabel()
        );
    }

    static ClientSnapshot matchClient(String companyName, String foldTranscript, List<ClientSnapshot> all) {
        ClientSnapshot best = null;
        int bestScore = 0;
        for (ClientSnapshot c : all) {
            int s = scoreClient(c, companyName, foldTranscript);
            if (s > bestScore) {
                bestScore = s;
                best = c;
            }
        }
        return bestScore >= 50 ? best : null;
    }

    static int scoreClient(ClientSnapshot c, String extractedName, String foldTranscript) {
        String cn = fold(c.companyName());
        if (cn.length() < 2) {
            return 0;
        }
        String en = fold(extractedName);
        if (!en.isEmpty() && cn.equals(en)) {
            return 100;
        }
        if (!en.isEmpty() && (cn.contains(en) || en.contains(cn))) {
            return 80;
        }
        if (foldTranscript.contains(cn)) {
            return 70;
        }
        return 0;
    }

    static ContactSnapshot matchContact(String first, String last, String email, String foldTranscript, List<ContactSnapshot> all) {
        ContactSnapshot best = null;
        int bestScore = 0;
        for (ContactSnapshot c : all) {
            int s = scoreContact(c, first, last, email, foldTranscript);
            if (s > bestScore) {
                bestScore = s;
                best = c;
            }
        }
        return bestScore >= 60 ? best : null;
    }

    static int scoreContact(ContactSnapshot c, String first, String last, String email, String foldTranscript) {
        if (email != null && c.email() != null && c.email().equalsIgnoreCase(email)) {
            return 100;
        }
        String fn = fold(c.firstName());
        String ln = fold(c.lastName());
        String full = (fn + " " + ln).strip();
        if (full.length() >= 4 && foldTranscript.contains(full)) {
            return 90;
        }
        String ef = fold(first);
        String el = fold(last);
        if (!ef.isEmpty() && ef.equals(fn) && (!el.isEmpty() && el.equals(ln))) {
            return 95;
        }
        if (!ef.isEmpty() && ef.equals(fn) && el.isEmpty()) {
            return 60;
        }
        return 0;
    }

    static String fold(String raw) {
        if (raw == null) {
            return "";
        }
        return Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
            .toLowerCase(Locale.ROOT).strip();
    }

    static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw.strip();
    }

    private static LocalDate detectFollowUpDate(String transcript, String lower, LocalDate today) {
        Matcher iso = ISO_DATE_PAT.matcher(transcript);
        if (iso.find()) {
            try {
                return LocalDate.parse(iso.group(1));
            } catch (RuntimeException ignored) {
                // fallback
            }
        }
        Matcher fr = FR_DATE_PAT.matcher(transcript);
        if (fr.find()) {
            try {
                return LocalDate.parse(fr.group(1) + "/" + fr.group(2) + "/" + fr.group(3),
                    DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT));
            } catch (RuntimeException ignored) {
                // fallback
            }
        }
        Integer inDays = parseInt(firstGroup(IN_DAYS_PAT, transcript, 1));
        if (inDays != null && inDays > 0 && inDays <= 90) {
            return today.plusDays(inDays);
        }
        if (lower.contains("demain") || lower.contains("tomorrow")) {
            return today.plusDays(1);
        }
        if (lower.contains("lundi") || lower.contains("monday")) {
            return today.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        }
        if (lower.contains("mardi") || lower.contains("tuesday")) {
            return today.with(TemporalAdjusters.next(DayOfWeek.TUESDAY));
        }
        if (lower.contains("mercredi") || lower.contains("wednesday")) {
            return today.with(TemporalAdjusters.next(DayOfWeek.WEDNESDAY));
        }
        if (lower.contains("jeudi") || lower.contains("thursday")) {
            return today.with(TemporalAdjusters.next(DayOfWeek.THURSDAY));
        }
        if (lower.contains("vendredi") || lower.contains("friday")) {
            return today.with(TemporalAdjusters.next(DayOfWeek.FRIDAY));
        }
        if (lower.contains("semaine prochaine") || lower.contains("next week")) {
            return today.plusWeeks(1);
        }
        return null;
    }

    private static String detectCity(String transcript) {
        for (String city : List.of("Paris", "Lyon", "Marseille", "Toulouse", "Bordeaux", "Nantes", "Lille", "Rennes", "Strasbourg")) {
            Pattern word = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])" + Pattern.quote(city) + "(?![\\p{L}\\p{N}])");
            if (word.matcher(transcript).find()) {
                return city;
            }
        }
        if (NICE_LOCATION_PAT.matcher(transcript).find()) {
            return "Nice";
        }
        return null;
    }

    private static String firstGroup(Pattern pat, String text, int group) {
        Matcher m = pat.matcher(text);
        return m.find() ? m.group(group).strip() : null;
    }

    private static String firstMatch(Pattern pat, String text) {
        Matcher m = pat.matcher(text);
        return m.find() ? m.group().strip() : null;
    }

    private static Integer parseInt(String raw) {
        if (raw == null) {
            return null;
        }
        return Integer.parseInt(raw.replaceAll("[\\s\\u00a0]+", ""));
    }

    private static LocalDate parseIso(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.strip());
        } catch (RuntimeException e) {
            return null;
        }
    }

    record ClientSnapshot(Long id, String companyName, String city, Boolean isFinal) {
        static ClientSnapshot of(Client c) {
            return c == null ? null : new ClientSnapshot(c.getId(), c.getCompanyName(), c.getCity(), c.getIsFinal());
        }

        @Override
        public String toString() {
            return "ClientSnapshot[id=" + id + ", isFinal=" + isFinal + "]";
        }
    }

    record ContactSnapshot(Long id, String firstName, String lastName, String fullName, String jobTitle,
                           String email, String phone, ClientSnapshot client) {
        static ContactSnapshot of(Contact c) {
            return c == null ? null : new ContactSnapshot(c.getId(), c.getFirstName(), c.getLastName(), c.getFullName(),
                c.getJobTitle(), c.getEmail(), c.getPhone(), ClientSnapshot.of(c.getClient()));
        }

        @Override
        public String toString() {
            return "ContactSnapshot[id=" + id + "]";
        }
    }

    record ProjectSnapshot(Long id, String role, Integer dailyRate, ClientSnapshot client, ClientSnapshot middleman, Long version) {
        static ProjectSnapshot of(Project p) {
            return p == null ? null : new ProjectSnapshot(p.getId(), p.getRole(), p.getDailyRate(),
                ClientSnapshot.of(p.getClient()), ClientSnapshot.of(p.getMiddleman()), p.getVersion());
        }
    }

    record Extracted(
        String rawTranscript,
        String companyName,
        String companyCity,
        boolean companyIsFinal,
        String contactFirst,
        String contactLast,
        String contactJobTitle,
        String contactEmail,
        String contactPhone,
        boolean hasOpportunity,
        String role,
        Integer dailyRate,
        Integer remoteDaysPerMonth,
        String workCity,
        LocalDate startDate,
        ProjectStatus status,
        InteractionChannel channel,
        InteractionDirection direction,
        String summary,
        LocalDate nextActionOn,
        String nextActionLabel) {

        @Override
        public String toString() {
            return "Extracted[hasOpportunity=" + hasOpportunity + ", status=" + status + "]";
        }
    }
}
