package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.ProfileImportAiService;
import dev.swirlit.indezy.model.enums.SkillLevel;
import dev.swirlit.indezy.util.SkillNames;
import dev.swirlit.indezy.util.TextEdges;
import dev.swirlit.indezy.util.TextEmails;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a CV's text into the profile's fields without AI (see docs/features.md#profile-import): contact details by their
 * patterns, the sections by their usual headings in French and English ("Expérience professionnelle", "Compétences",
 * "Formation", "Langues", "Certifications", "Profil"), positions by their date ranges ("mars 2022 – aujourd'hui",
 * "2019 - 2021"), and skills among the known skill names wherever the CV names them. It reads what a plain CV says; one
 * in columns or tables reads better with AI.
 */
public final class CvTextReader {

    private static final int TOP_LINES = 8;
    private static final int NAME_WORDS = 4;
    private static final int LINE_MAX = 120;
    private static final Pattern PHONE = Pattern.compile("(?<![\\d+])(?:\\+33\\s?|0)[1-9](?:[\\s.-]?\\d{2}){4}(?!\\d)");
    private static final Pattern POSTAL_CITY = Pattern.compile("\\b\\d{5}\\s+(\\p{Lu}[\\p{L}' -]{1,40})");
    private static final Pattern CITY_COUNTRY = Pattern.compile("^(\\p{Lu}[\\p{L}' -]{1,40}),\\s*France\\b");
    private static final String MONTH = "(?:janv(?:ier)?|f[ée]vr?(?:ier)?|mars|avr(?:il)?|mai|juin|juil(?:let)?|ao[uû]t|sept?(?:embre)?|oct(?:obre)?" +
        "|nov(?:embre)?|d[ée]c(?:embre)?|jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:tember)?" +
        "|october|november|dec(?:ember)?)\\.?";
    private static final String WHEN = "(?:(?:" + MONTH + "\\s+)?(?<![\\d/])(?:19|20)\\d{2}|(?<!\\d)(?:0?[1-9]|1[0-2])/(?:19|20)\\d{2})";
    private static final Pattern RANGE = Pattern.compile("(?iu)(?:de\\s+|from\\s+|depuis\\s+)?(" + WHEN + ")\\s*(?:[-–—]|à|a|to|au)\\s*(" + WHEN +
        "|aujourd['’]hui|pr[ée]sent|now|ce jour|en cours|actuel(?:lement)?)");
    private static final Pattern SINCE = Pattern.compile("(?iu)(?:depuis|since)\\s+(" + WHEN + ")");
    private static final Pattern YEARS = Pattern.compile("\\b((?:19|20)\\d{2})\\b");
    private static final Pattern BULLET = Pattern.compile("^[•▪●◦*·>-]\\s*");
    private static final Pattern DEGREE = Pattern.compile("(?iu)master|licence|bachelor|dipl[oô]me|bts|dut|mba|ing[ée]nieur|doctorat|phd|bac");
    private static final List<String> SEPARATOR_TOKENS = List.of(" - ", " – ", " — ", " | ", " @ ", " · ", " • ", " chez ", " at ", ", ");

    private enum Section { SUMMARY, SKILLS, EXPERIENCE, EDUCATION, LANGUAGES, CERTIFICATIONS, OTHER }

    private static final Map<String, Section> HEADINGS = Map.ofEntries(
        Map.entry("profil", Section.SUMMARY), Map.entry("profile", Section.SUMMARY), Map.entry("resume", Section.SUMMARY),
        Map.entry("summary", Section.SUMMARY), Map.entry("a propos", Section.SUMMARY),
        Map.entry("about", Section.SUMMARY), Map.entry("about me", Section.SUMMARY), Map.entry("presentation", Section.SUMMARY),
        Map.entry("competences", Section.SKILLS), Map.entry("competences techniques", Section.SKILLS), Map.entry("skills", Section.SKILLS),
        Map.entry("technical skills", Section.SKILLS), Map.entry("competences cles", Section.SKILLS), Map.entry("savoir-faire", Section.SKILLS),
        Map.entry("environnement technique", Section.SKILLS), Map.entry("experience", Section.EXPERIENCE), Map.entry("experiences", Section.EXPERIENCE),
        Map.entry("experience professionnelle", Section.EXPERIENCE), Map.entry("experiences professionnelles", Section.EXPERIENCE),
        Map.entry("parcours professionnel", Section.EXPERIENCE),
        Map.entry("work experience", Section.EXPERIENCE), Map.entry("professional experience", Section.EXPERIENCE),
        Map.entry("formation", Section.EDUCATION), Map.entry("formations", Section.EDUCATION), Map.entry("diplomes", Section.EDUCATION),
        Map.entry("etudes", Section.EDUCATION), Map.entry("education", Section.EDUCATION), Map.entry("langues", Section.LANGUAGES),
        Map.entry("languages", Section.LANGUAGES), Map.entry("certifications", Section.CERTIFICATIONS),
        Map.entry("certificats", Section.CERTIFICATIONS), Map.entry("loisirs", Section.OTHER), Map.entry("centres d'interet", Section.OTHER),
        Map.entry("interets", Section.OTHER), Map.entry("hobbies", Section.OTHER), Map.entry("interests", Section.OTHER),
        Map.entry("references", Section.OTHER), Map.entry("projets", Section.OTHER), Map.entry("projects", Section.OTHER));

    private CvTextReader() {
    }

    public static ProfileImportAiService.Reading read(String text, LocalDate today) {
        String safe = text == null ? "" : text;
        List<String> lines = safe.replace('\u00a0', ' ').lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
        Map<Section, List<String>> sections = new EnumMap<>(Section.class);
        List<String> top = new ArrayList<>();
        Section current = null;
        for (String line : lines) {
            Section heading = heading(line);
            if (heading != null) {
                current = heading;
                sections.computeIfAbsent(current, section -> new ArrayList<>());
            } else if (current == null) {
                top.add(line);
            } else {
                sections.get(current).add(line);
            }
        }
        String phone = first(PHONE, safe).map(number -> number.replaceAll("[.-]", " ").replaceAll("\\s+", " ").strip()).orElse(null);
        List<String> links = links(safe);
        String linkedin = links.stream().filter(link -> link.toLowerCase(Locale.ROOT).contains("linkedin.com/")).findFirst().orElse(null);
        String github = links.stream().filter(link -> link.toLowerCase(Locale.ROOT).contains("github.com/")).findFirst().orElse(null);
        String website = links.stream().filter(link -> {
            String lower = link.toLowerCase(Locale.ROOT);
            return !lower.contains("linkedin.com") && !lower.contains("github.com");
        }).findFirst().orElse(null);
        List<String> header = top.stream().limit(TOP_LINES).filter(line -> !TextEmails.contains(line) && !PHONE.matcher(line).find() &&
            !line.toLowerCase(Locale.ROOT).contains("http") && !line.toLowerCase(Locale.ROOT).contains("linkedin")).toList();
        Optional<String> name = header.stream().filter(CvTextReader::looksLikeName).findFirst();
        String[] names = name.map(found -> found.split("\\s+", 2)).orElse(new String[0]);
        String title = name.flatMap(found -> header.stream().dropWhile(line -> !line.equals(found)).skip(1)
            .filter(line -> city(line) == null && line.length() <= LINE_MAX).findFirst()).orElse(null);
        String city = top.stream().map(CvTextReader::city).filter(found -> found != null).findFirst().orElse(null);
        List<LinkedInProfileImport.Position> positions = positions(sections.getOrDefault(Section.EXPERIENCE, List.of()));
        YearMonth now = YearMonth.from(today);
        List<ProfileImportAiService.Skill> skills = skillEntries(sections.getOrDefault(Section.SKILLS, List.of()), safe, positions, now);
        List<String> languages = sections.getOrDefault(Section.LANGUAGES, List.of()).stream()
            .flatMap(line -> splitList(BULLET.matcher(line).replaceFirst("")).stream())
            .map(entry -> TextEdges.upToAny(entry, ":(–-").strip()).filter(entry -> entry.matches("\\p{L}{3,15}"))
            .map(LinkedInProfileImport::language).distinct().toList();
        List<ProfileImportAiService.Certification> certifications = sections.getOrDefault(Section.CERTIFICATIONS, List.of()).stream()
            .map(line -> BULLET.matcher(line).replaceFirst("").strip()).filter(line -> !line.isEmpty() && line.length() <= LINE_MAX)
            .map(line -> {
                Matcher year = YEARS.matcher(line);
                String obtained = year.find() ? year.group(1) + "-01" : null;
                String certification = TextEdges.strip(YEARS.matcher(line).replaceAll(""), TextEdges.WHITESPACE + "(),–-").strip();
                return new ProfileImportAiService.Certification(certification, null, obtained, null);
            }).filter(certification -> !certification.name().isEmpty()).toList();
        Optional<LinkedInProfileImport.Position> latest = positions.stream().findFirst();
        String summary = sections.containsKey(Section.SUMMARY) ? String.join(" ", sections.get(Section.SUMMARY)) : null;
        return ProfileImportAiService.clean(new ProfileImportAiService.Reading(names.length > 0 ? names[0] : null,
            names.length > 1 ? names[1] : null, phone, city, latest.map(LinkedInProfileImport.Position::title).orElse(title),
            latest.map(LinkedInProfileImport.Position::company).orElse(null), summary, website, linkedin, github, languages, skills,
            certifications, LinkedInProfileImport.pastPositionsWithStack(positions),
            education(sections.getOrDefault(Section.EDUCATION, List.of())), null, null, List.of()));
    }

    /** The section a line heads, when it is one of the usual headings alone on its line (accent-insensitive). */
    static Section heading(String line) {
        String text = TextEdges.stripEnd(line, TextEdges.WHITESPACE + ":").strip();
        if (text.length() > 40) {
            return null;
        }
        String folded = Normalizer.normalize(text, Normalizer.Form.NFD)
            .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
            .toLowerCase(Locale.ROOT);
        return HEADINGS.get(folded);
    }

    /** A first and last name: two to four capitalised words, no digits. */
    static boolean looksLikeName(String line) {
        String[] words = line.split("\\s+");
        return words.length >= 2 && words.length <= NAME_WORDS && line.matches("[\\p{L}' -]+") &&
            java.util.Arrays.stream(words).allMatch(word -> Character.isUpperCase(word.codePointAt(0))) && heading(line) == null;
    }

    /** The town a line gives: after a postal code ("69002 Lyon") or before ", France". */
    static String city(String line) {
        Matcher postal = POSTAL_CITY.matcher(line);
        if (postal.find()) {
            return stripCedex(postal.group(1)).strip();
        }
        Matcher country = CITY_COUNTRY.matcher(line);
        return country.find() ? country.group(1).strip() : null;
    }

    private static String stripCedex(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT);
        int idx = lower.indexOf("cedex");
        if (idx > 0 && (Character.isWhitespace(raw.charAt(idx - 1)) || raw.charAt(idx - 1) == '-')) {
            return TextEdges.stripEnd(raw.substring(0, idx), TextEdges.WHITESPACE + "-");
        }
        return raw;
    }

    /** The web addresses the CV gives, e-mail domains apart, as links. */
    private static List<String> links(String text) {
        String withoutEmails = TextEmails.strip(text);
        Set<String> links = new LinkedHashSet<>();
        for (String rawToken : withoutEmails.split("[\\s<>\"'()\\[\\],;]+")) {
            String found = TextEdges.stripEnd(rawToken, ".,;)");
            if (found.isEmpty() || !found.contains(".")) {
                continue;
            }
            String lower = found.toLowerCase(Locale.ROOT);
            boolean webLike = lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("www.") ||
                lower.contains("linkedin.com/") || lower.contains("github.com/");
            if (webLike) {
                links.add(lower.startsWith("http://") || lower.startsWith("https://") ? found : "https://" + found);
            }
        }
        return List.copyOf(links);
    }

    private static final Pattern EXPLICIT_YEARS = Pattern.compile("(?iu)\\b(\\d{1,2})\\+? ?(?:ans?|years?|yrs?)\\b");

    /** Parses skills along with any explicit level or years annotation in the skills section (e.g. {@code Java (Expert, 8 ans)}). */
    static List<ProfileImportAiService.Skill> skillEntries(List<String> section, String text,
                                                           List<LinkedInProfileImport.Position> positions, YearMonth now) {
        Map<String, ProfileImportAiService.Skill> annotated = new java.util.LinkedHashMap<>();
        for (String line : section) {
            String entries = line.contains(":") ? line.substring(line.indexOf(':') + 1) : line;
            for (String raw : splitList(BULLET.matcher(entries).replaceFirst(""))) {
                String trimmed = raw.strip();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String meta = "";
                String base = trimmed;
                if (trimmed.endsWith(")") && trimmed.contains("(")) {
                    int open = trimmed.indexOf('(');
                    base = trimmed.substring(0, open).strip();
                    meta = trimmed.substring(open + 1, trimmed.length() - 1).strip();
                }
                if (base.length() < 1 || base.length() > 40 || base.split("\\s+").length > 4) {
                    continue;
                }
                String canonical = SkillNames.canonical(base);
                String key = SkillNames.key(canonical);
                SkillLevel level = parseSkillLevel(meta);
                int explicitYears = parseExplicitYears(meta);
                int computedYears = explicitYears > 0 ? explicitYears : LinkedInProfileImport.years(canonical, positions, now);
                annotated.putIfAbsent(key, new ProfileImportAiService.Skill(canonical, computedYears, level));
            }
        }
        return skills(section, text).stream().map(skill -> {
            ProfileImportAiService.Skill found = annotated.get(SkillNames.key(SkillNames.canonical(skill)));
            return found != null ? found : new ProfileImportAiService.Skill(skill, LinkedInProfileImport.years(skill, positions, now));
        }).toList();
    }

    private static SkillLevel parseSkillLevel(String meta) {
        if (meta == null || meta.isBlank()) {
            return null;
        }
        String lower = meta.toLowerCase(Locale.ROOT);
        if (lower.contains("expert") || lower.contains("maîtrise") || lower.contains("maitrise") || lower.contains("senior")) {
            return SkillLevel.EXPERT;
        }
        if (lower.contains("confirm") || lower.contains("avanc") || lower.contains("advanced")) {
            return SkillLevel.ADVANCED;
        }
        if (lower.contains("interm") || lower.contains("autonome")) {
            return SkillLevel.INTERMEDIATE;
        }
        if (lower.contains("notion") || lower.contains("débutant") || lower.contains("debutant") || lower.contains("beginner") || lower.contains("junior")) {
            return SkillLevel.BEGINNER;
        }
        return null;
    }

    private static int parseExplicitYears(String meta) {
        if (meta == null || meta.isBlank()) {
            return 0;
        }
        Matcher matcher = EXPLICIT_YEARS.matcher(meta);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    /** The skills section's entries, then the known skills the rest of the CV names, each once. */
    public static List<String> skills(List<String> section, String text) {
        Set<String> skills = new LinkedHashSet<>();
        Set<String> keys = new java.util.HashSet<>();
        for (String line : section) {
            String entries = line.contains(":") ? line.substring(line.indexOf(':') + 1) : line;
            for (String entry : splitList(BULLET.matcher(entries).replaceFirst(""))) {
                String skill = (entry.endsWith(")") && entry.contains("(") ? entry.substring(0, entry.indexOf('(')) : entry).strip();
                if (skill.length() >= 1 && skill.length() <= 40 && skill.split("\\s+").length <= 4 && keys.add(SkillNames.key(SkillNames.canonical(skill)))) {
                    skills.add(SkillNames.canonical(skill));
                }
            }
        }
        for (String known : SkillNames.aliases().keySet()) {
            for (String variant : SkillNames.variants(known)) {
                Pattern named = Pattern.compile("(?<![\\p{L}\\p{N}+#.])" + Pattern.quote(variant) + "(?![\\p{L}\\p{N}+#])",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
                if (variant.length() > 1 && named.matcher(text).find() && keys.add(SkillNames.key(known))) {
                    skills.add(known);
                    break;
                }
            }
        }
        return List.copyOf(skills);
    }

    /**
     * The Experience section's positions, each found by its date range: the rest of that line, else the line above, names
     * the title and the employer, split at a dash, a comma, "chez" or "@"; the lines below up to the next one describe it.
     */
    static List<LinkedInProfileImport.Position> positions(List<String> lines) {
        List<Integer> dated = new ArrayList<>();
        List<LinkedInProfilePdf.Period> periods = new ArrayList<>();
        for (int index = 0; index < lines.size(); index++) {
            LinkedInProfilePdf.Period period = period(lines.get(index));
            if (period != null) {
                dated.add(index);
                periods.add(period);
            }
        }
        // Each position's title and employer, and the first line they take: the description before it ends above it.
        String[] titles = new String[dated.size()];
        String[] employers = new String[dated.size()];
        int[] tops = new int[dated.size()];
        for (int at = 0; at < dated.size(); at++) {
            int index = dated.get(at);
            String rest = TextEdges.strip(BULLET.matcher(RANGE.matcher(SINCE.matcher(lines.get(index)).replaceAll("")).replaceAll("")).replaceFirst(""),
                TextEdges.WHITESPACE + "|:,()–-").strip();
            int header = index;
            if (rest.length() < 2 && index > 0 && (at == 0 || dated.get(at - 1) < index - 1)) {
                rest = lines.get(index - 1);
                header = index - 1;
            }
            String[] parts = splitOnSeparator(rest);
            titles[at] = parts[0].strip();
            employers[at] = parts.length > 1 ? parts[1].strip() : null;
            tops[at] = header;
            if (employers[at] == null && header > 0 && (at == 0 || dated.get(at - 1) < header - 1)) {
                employers[at] = lines.get(header - 1);
                tops[at] = header - 1;
            }
        }
        List<LinkedInProfileImport.Position> positions = new ArrayList<>();
        for (int at = 0; at < dated.size(); at++) {
            int index = dated.get(at);
            int end = at + 1 < dated.size() ? tops[at + 1] : lines.size();
            String description = String.join(" ", lines.subList(Math.min(index + 1, lines.size()), Math.max(index + 1, end)));
            positions.add(new LinkedInProfileImport.Position(employers[at], titles[at].isEmpty() ? null : titles[at],
                description.isEmpty() ? null : description, periods.get(at).start(), periods.get(at).end()));
        }
        return positions.stream().filter(position -> position.title() != null).toList();
    }

    /** A line's date range, its end null while it runs; null when it holds none. */
    static LinkedInProfilePdf.Period period(String line) {
        Matcher range = RANGE.matcher(line);
        if (range.find()) {
            YearMonth start = when(range.group(1));
            return start == null ? null : new LinkedInProfilePdf.Period(start, when(range.group(2)));
        }
        Matcher since = SINCE.matcher(line);
        if (since.find() && when(since.group(1)) != null) {
            return new LinkedInProfilePdf.Period(when(since.group(1)), null);
        }
        return null;
    }

    private static YearMonth when(String text) {
        Matcher slash = Pattern.compile("^(\\d{1,2})/(\\d{4})$").matcher(text.strip());
        if (slash.matches()) {
            int month = Integer.parseInt(slash.group(1));
            return month >= 1 && month <= 12 ? YearMonth.of(Integer.parseInt(slash.group(2)), month) : null;
        }
        return LinkedInProfileImport.month(text.replace(".", ""));
    }

    /** The Education section's schools: a line with its years, the school and degree split at a comma or a dash. */
    static List<ProfileImportAiService.School> education(List<String> lines) {
        List<ProfileImportAiService.School> schools = new ArrayList<>();
        for (String line : lines) {
            Matcher year = YEARS.matcher(line);
            List<Integer> years = new ArrayList<>();
            while (year.find()) {
                years.add(Integer.parseInt(year.group(1)));
            }
            if (years.isEmpty()) {
                continue;
            }
            String rest = collapseDoubleDashes(
                TextEdges.strip(BULLET.matcher(YEARS.matcher(line).replaceAll("")).replaceFirst(""), TextEdges.WHITESPACE + "|:,()–-")).strip();
            if (rest.isEmpty()) {
                continue;
            }
            String[] parts = splitOnSeparator(rest);
            boolean degreeFirst = parts.length > 1 && DEGREE.matcher(parts[0]).find();
            String school = parts.length > 1 && degreeFirst ? parts[1] : parts[0];
            String degree = parts.length > 1 ? (degreeFirst ? parts[0] : parts[1]) : null;
            schools.add(new ProfileImportAiService.School(school.strip(), degree == null ? null : degree.strip(),
                years.size() > 1 ? years.getFirst() : 0, years.getLast()));
        }
        return schools;
    }

    private static List<String> splitList(String text) {
        List<String> result = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')' && depth > 0) {
                depth--;
            } else if (depth == 0 && (c == ',' || c == ';' || c == '•' || c == '|' || c == '/')) {
                addSplitChunks(result, text.substring(start, i));
                start = i + 1;
            }
        }
        addSplitChunks(result, text.substring(start));
        return result;
    }

    private static void addSplitChunks(List<String> result, String chunk) {
        String normalized = chunk.replaceAll("\\s+", " ").strip();
        if (normalized.isEmpty()) {
            return;
        }
        int depth = 0;
        int start = 0;
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')' && depth > 0) {
                depth--;
            } else if (depth == 0 && normalized.startsWith(" - ", i)) {
                String piece = normalized.substring(start, i).strip();
                if (!piece.isEmpty()) {
                    result.add(piece);
                }
                start = i + 3;
                i += 2;
            }
        }
        String tail = normalized.substring(start).strip();
        if (!tail.isEmpty()) {
            result.add(tail);
        }
    }

    private static String[] splitOnSeparator(String raw) {
        String normalized = raw.replaceAll("\\s+", " ");
        String lower = normalized.toLowerCase(Locale.ROOT);
        int bestPos = -1;
        int bestLen = 0;
        for (String token : SEPARATOR_TOKENS) {
            int pos = lower.indexOf(token);
            if (pos >= 0 && (bestPos < 0 || pos < bestPos)) {
                bestPos = pos;
                bestLen = token.length();
            }
        }
        if (bestPos < 0) {
            return new String[] {normalized};
        }
        return new String[] {normalized.substring(0, bestPos), normalized.substring(bestPos + bestLen)};
    }

    private static String collapseDoubleDashes(String raw) {
        String normalized = raw.replaceAll("\\s+", " ");
        return normalized.replace(" - - ", " - ").replace(" – – ", " - ").replace(" - – ", " - ")
            .replace(" – - ", " - ").replace("--", " - ").replace("––", " - ");
    }

    private static Optional<String> first(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? Optional.of(matcher.group()) : Optional.empty();
    }
}
