package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.ProfileImportAiService;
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
    private static final Pattern YEARS = Pattern.compile("\\b((?:19|20)\\d{2})\\b");
    private static final Pattern BULLET = Pattern.compile("^[•▪●◦*·>-]\\s*");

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
            .flatMap(line -> CvSkillAndExperienceParser.splitList(BULLET.matcher(line).replaceFirst("")).stream())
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

    /** Parses skills along with any explicit level or years annotation in the skills section (e.g. {@code Java (Expert, 8 ans)}). */
    static List<ProfileImportAiService.Skill> skillEntries(List<String> section, String text,
                                                           List<LinkedInProfileImport.Position> positions, YearMonth now) {
        return CvSkillAndExperienceParser.skillEntries(section, text, positions, now);
    }

    /** The skills section's entries, then the known skills the rest of the CV names, each once. */
    public static List<String> skills(List<String> section, String text) {
        return CvSkillAndExperienceParser.skills(section, text);
    }

    static List<LinkedInProfileImport.Position> positions(List<String> lines) {
        return CvSkillAndExperienceParser.positions(lines);
    }

    /** A line's date range, its end null while it runs; null when it holds none. */
    static LinkedInProfilePdf.Period period(String line) {
        return CvSkillAndExperienceParser.period(line);
    }

    /** The Education section's schools: a line with its years, the school and degree split at a comma or a dash. */
    static List<ProfileImportAiService.School> education(List<String> lines) {
        return CvSkillAndExperienceParser.education(lines);
    }

    private static Optional<String> first(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? Optional.of(matcher.group()) : Optional.empty();
    }
}
