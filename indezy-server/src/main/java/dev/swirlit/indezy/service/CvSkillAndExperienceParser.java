package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.ProfileImportAiService;
import dev.swirlit.indezy.model.enums.SkillLevel;
import dev.swirlit.indezy.util.SkillNames;
import dev.swirlit.indezy.util.TextEdges;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses skills, positions, date periods, and education lines from plain CV text, extracted from {@link CvTextReader}.
 */
final class CvSkillAndExperienceParser {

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
    private static final Pattern EXPLICIT_YEARS = Pattern.compile("(?iu)\\b(\\d{1,2})\\+? ?(?:ans?|years?|yrs?)\\b");
    private static final List<String> SEPARATOR_TOKENS = List.of(" - ", " – ", " — ", " | ", " @ ", " · ", " • ", " chez ", " at ", ", ");

    private CvSkillAndExperienceParser() {
    }

    static List<ProfileImportAiService.Skill> skillEntries(List<String> section, String text,
                                                           List<LinkedInProfileImport.Position> positions, YearMonth now) {
        Map<String, ProfileImportAiService.Skill> annotated = new LinkedHashMap<>();
        for (String line : section) {
            String entries = line.contains(":") ? line.substring(line.indexOf(':') + 1) : line;
            for (String raw : splitList(BULLET.matcher(entries).replaceFirst(""))) {
                String trimmed = raw.strip();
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

    static List<String> skills(List<String> section, String text) {
        Set<String> skills = new LinkedHashSet<>();
        Set<String> keys = new HashSet<>();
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
                if (named.matcher(text).find() && keys.add(SkillNames.key(known))) {
                    skills.add(known);
                    break;
                }
            }
        }
        return List.copyOf(skills);
    }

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

    static List<String> splitList(String text) {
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

    private static SkillLevel parseSkillLevel(String meta) {
        if (meta.isBlank()) {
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
        if (meta.isBlank()) {
            return 0;
        }
        Matcher matcher = EXPLICIT_YEARS.matcher(meta);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private static YearMonth when(String text) {
        Matcher slash = Pattern.compile("^(\\d{1,2})/(\\d{4})$").matcher(text.strip());
        if (slash.matches()) {
            return YearMonth.of(Integer.parseInt(slash.group(2)), Integer.parseInt(slash.group(1)));
        }
        return LinkedInProfileImport.month(text.replace(".", ""));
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
                result.add(normalized.substring(start, i).strip());
                start = i + 3;
                i += 2;
            }
        }
        result.add(normalized.substring(start).strip());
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
}
