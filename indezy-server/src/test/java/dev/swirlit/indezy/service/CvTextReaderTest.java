package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.ProfileImportAiService;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class CvTextReaderTest {

    static final String CV = """
        Alice Martin
        Lead développeuse Java
        12 rue de la République, 69002 Lyon
        06.12.34.56.78 · alice@example.test
        linkedin.com/in/alice-martin · https://github.com/alice · www.alice.dev

        Profil
        Dix ans de Java et de Kafka
        pour la banque et l'énergie.

        Compétences techniques
        Langages : Java, Kotlin, SQL
        Frameworks : Spring Boot, Angular

        Expérience professionnelle
        Lead Java - Alice Conseil
        janv. 2024 – aujourd'hui
        Flux Kafka et Java 21 pour une banque.
        Développeuse Java chez Banque Exemple | mars 2018 - décembre 2023
        Paie et virements en Spring Boot.
        Stagiaire, Startup X
        2017 - 2018

        Formation
        2010 - 2015 : Diplôme d'ingénieur, INSA Lyon
        Lycée du Parc, 2010

        Langues
        Anglais (courant), Espagnol : notions

        Certifications
        AWS Certified Solutions Architect (2024)

        Loisirs
        Escalade
        """;

    @Test
    void readsAPlainCvWithoutAi() {
        ProfileImportAiService.Reading reading = CvTextReader.read(CV, LocalDate.of(2026, 11, 23));

        assertThat(reading.firstName()).isEqualTo("Alice");
        assertThat(reading.lastName()).isEqualTo("Martin");
        assertThat(reading.phone()).isEqualTo("06 12 34 56 78");
        assertThat(reading.city()).isEqualTo("Lyon");
        assertThat(reading.position()).isEqualTo("Lead Java");
        assertThat(reading.company()).isEqualTo("Alice Conseil");
        assertThat(reading.bio()).isEqualTo("Dix ans de Java et de Kafka pour la banque et l'énergie.");
        assertThat(reading.linkedin()).isEqualTo("https://linkedin.com/in/alice-martin");
        assertThat(reading.github()).isEqualTo("https://github.com/alice");
        assertThat(reading.website()).isEqualTo("https://www.alice.dev");
        assertThat(reading.languages()).containsExactly("Anglais", "Espagnol");
        // The skills section, then the known skills named elsewhere (AWS, in the certifications).
        assertThat(reading.skills()).extracting(ProfileImportAiService.Skill::name).containsExactly("Java", "Kotlin", "SQL", "Spring Boot", "Angular", "AWS");
        // Java from March 2018 to now, the overlap counted once.
        assertThat(reading.skills()).filteredOn(skill -> skill.name().equals("Java")).extracting(ProfileImportAiService.Skill::years).containsExactly(8);
        assertThat(reading.positions()).extracting(position -> position.employer() + "/" + position.title() + "/" + position.startsOn() + "/" +
            position.endsOn()).containsExactly("Alice Conseil/Lead Java/2024-01-01/null", "Banque Exemple/Développeuse Java/2018-03-01/2023-12-01",
            "Startup X/Stagiaire/2017-01-01/2018-01-01");
        assertThat(reading.education()).containsExactly(new ProfileImportAiService.School("INSA Lyon", "Diplôme d'ingénieur", 2010, 2015),
            new ProfileImportAiService.School("Lycée du Parc", null, 0, 2010));
        assertThat(reading.certifications()).extracting(certification -> certification.name() + "/" + certification.obtainedOn())
            .containsExactly("AWS Certified Solutions Architect/2024-01-01");
    }

    @Test
    void readsDatesHeadingsAndPlaces() {
        assertThat(CvTextReader.period("depuis mars 2022")).isEqualTo(new LinkedInProfilePdf.Period(YearMonth.of(2022, 3), null));
        assertThat(CvTextReader.period("03/2019 à 06/2021")).isEqualTo(new LinkedInProfilePdf.Period(YearMonth.of(2019, 3), YearMonth.of(2021, 6)));
        assertThat(CvTextReader.period("Lyon - Paris")).isNull();
        assertThat(CvTextReader.city("Paris, France")).isEqualTo("Paris");
        assertThat(CvTextReader.city("92400 Courbevoie Cedex")).isEqualTo("Courbevoie");
        assertThat(CvTextReader.city("Java, Kafka")).isNull();
        assertThat(CvTextReader.looksLikeName("Jean-Pierre De La Tour")).isTrue();
        assertThat(CvTextReader.looksLikeName("Compétences")).isFalse();
        assertThat(CvTextReader.looksLikeName("développeur Java")).isFalse();
    }

    @Test
    void readsNothingFromWhatIsNotACv() {
        ProfileImportAiService.Reading reading = CvTextReader.read("liste de courses\npommes\npoires", LocalDate.of(2026, 11, 23));
        assertThat(reading.firstName()).isNull();
        assertThat(reading.positions()).isEmpty();
        assertThat(reading.skills()).isEmpty();
    }

    @Test
    void readsAnEmployerOnTheLineAboveTheTitleWithoutLendingItToThePositionBefore() {
        List<LinkedInProfileImport.Position> positions = CvTextReader.positions(List.of("Banque Exemple", "Lead Java", "2020 - 2023",
            "Paie et virements.", "Globex", "Développeur", "2018 - 2020", "Facturation."));

        assertThat(positions).extracting(LinkedInProfileImport.Position::company, LinkedInProfileImport.Position::title,
                LinkedInProfileImport.Position::description)
            .containsExactly(tuple("Banque Exemple", "Lead Java", "Paie et virements."), tuple("Globex", "Développeur", "Facturation."));
    }

    @Test
    void readsTheSchoolsAndTheirDegreesInEitherOrderSkippingLinesWithoutAYearOrASchool() {
        List<ProfileImportAiService.School> schools = CvTextReader.education(List.of("Formation initiale", "2010 - 2015",
            "INSA Lyon, Ingénieure 2010 - 2015", "Master Informatique - Université Lyon 1 (2008 – 2010)", "• Lycée du Parc 2008"));

        assertThat(schools).extracting(ProfileImportAiService.School::school, ProfileImportAiService.School::degree)
            .containsExactly(tuple("INSA Lyon", "Ingénieure"), tuple("Université Lyon 1", "Master Informatique"), tuple("Lycée du Parc", null));
        assertThat(schools).extracting(ProfileImportAiService.School::startYear).containsExactly(2010, 2008, 0);
        assertThat(schools).extracting(ProfileImportAiService.School::endYear).containsExactly(2015, 2010, 2008);
    }

    @Test
    void classifiesUppercaseLinkedInAndGitHubLinksWithoutLeakingIntoWebsite() {
        String cv = "Alice Martin\nHTTPS://WWW.LINKEDIN.COM/IN/ALICE · GitHub.com/alice · https://alice.dev\n" +
            "Compétences\nJava (Expert, 8 ans), Docker (Confirmé), Go (Intermédiaire), Rust (Débutant)\n";
        ProfileImportAiService.Reading reading = CvTextReader.read(cv, LocalDate.of(2026, 11, 23));

        assertThat(reading.linkedin()).isEqualTo("HTTPS://WWW.LINKEDIN.COM/IN/ALICE");
        assertThat(reading.github()).isEqualTo("https://GitHub.com/alice");
        assertThat(reading.website()).isEqualTo("https://alice.dev");
        assertThat(reading.skills()).extracting(s -> s.name() + ":" + s.years() + ":" + s.level())
            .contains("Java:8:EXPERT", "Docker:0:ADVANCED", "Go:0:INTERMEDIATE", "Rust:0:BEGINNER");
    }

    @Test
    void detectsUnaccentedUppercaseFrenchHeadingsAndEdgeSkillOrEducationFormats() {
        String cv = """
            Jean Dupont
            Architecte Cloud
            92400 Courbevoie-Cedex
            https://example.org/bio

            RESUME
            Expert Cloud et Kubernetes.

            COMPETENCES TECHNIQUES
            - Java (Senior, 10+ ans) - Kotlin (UnknownTag) - This is a way too long skill entry with five words -
            - Docker (Autonome, 4 years) / Go (Notions)

            EXPERIENCES PROFESSIONNELLES
            Tech Lead - Acme
            depuis 02/2023
            Architecture cloud.
            depuis invalid

            DIPLOMES
            Master Informatique -- Universite Paris 2012 - 2014

            INTERETS
            Photo
            """;

        ProfileImportAiService.Reading reading = CvTextReader.read(cv, LocalDate.of(2026, 11, 23));

        assertThat(reading.city()).isEqualTo("Courbevoie");
        assertThat(reading.bio()).isEqualTo("Expert Cloud et Kubernetes.");
        assertThat(reading.skills()).extracting(s -> s.name() + ":" + s.years() + ":" + s.level())
            .contains("Java:10:EXPERT", "Kotlin:0:null", "Docker:4:INTERMEDIATE", "Go:0:BEGINNER");
        assertThat(reading.positions()).extracting(p -> p.employer() + "/" + p.title() + "/" + p.startsOn())
            .containsExactly("Acme/Tech Lead/2023-02-01");
        assertThat(reading.education()).containsExactly(
            new ProfileImportAiService.School("Universite Paris", "Master Informatique", 2012, 2014));
        assertThat(CvTextReader.heading("A".repeat(45))).isNull();
        assertThat(CvTextReader.period("depuis bientôt")).isNull();
    }

    @Test
    void coversNestedParenthesesSkillLevelsLinksAndPositionEdgeCases() {
        String cv = """
            Marie Curie
            92400 Courbevoie
            Lead Cloud
            http://marie.dev/cv, invalidtoken, (www.portfolio.fr)
            https://example.org/extra

            Compétences
            - Java (Maîtrise, 6 yrs), Python (Avancé), Rust (Junior), Go (Beginner), Scala (Spring, Play - 3 years)
            - Unclosed (paren, , TooLongSkillNameExceedingFortyCharactersLimitHere

            Expérience
            DevOps @ CloudCorp
            since 2023
            CI/CD pipelines.
            Architect • FinTech · 2021 – 2022
            2019 - 2020
            Just a year range without title

            Formation
            2015 - 2018 : Master – – Ecole Centrale
            2010 - 2012 : Licence -- Universite
            2009 - 2010

            Certifications
            -
            Kubernetes CKA
            """;

        ProfileImportAiService.Reading reading = CvTextReader.read(cv, LocalDate.of(2026, 11, 23));
        assertThat(reading.website()).isEqualTo("http://marie.dev/cv");
        assertThat(reading.position()).isEqualTo("DevOps");
        assertThat(reading.company()).isEqualTo("CloudCorp");
        assertThat(reading.skills()).extracting(s -> s.name() + ":" + s.years() + ":" + s.level())
            .contains("Java:6:EXPERT", "Python:0:ADVANCED", "Rust:0:BEGINNER", "Go:0:BEGINNER");
        assertThat(reading.education()).hasSize(2);
        assertThat(reading.certifications()).extracting(ProfileImportAiService.Certification::name)
            .containsExactly("Kubernetes CKA");

        assertThat(CvTextReader.looksLikeName("Single")).isFalse();
        assertThat(CvTextReader.looksLikeName("One Two Three Four Five")).isFalse();
        assertThat(CvTextReader.looksLikeName("John 123")).isFalse();
        assertThat(CvTextReader.city("69002 LyonCedex")).isEqualTo("LyonCedex");
    }

    @Test
    void handlesNullInputHeaderTitleFallbackInvalidSlashMonthAndCertificationEdges() {
        ProfileImportAiService.Reading empty = CvTextReader.read(null, LocalDate.of(2026, 11, 23));
        assertThat(empty.firstName()).isNull();
        assertThat(empty.skills()).isEmpty();

        String cv = """
            Paul Durand
            Architecte Solutions
            +33 6 11 22 33 44

            Certifications
            2024
            """ + "C".repeat(130) + "\n";
        ProfileImportAiService.Reading reading = CvTextReader.read(cv, LocalDate.of(2026, 11, 23));
        assertThat(reading.position()).isEqualTo("Architecte Solutions");
        assertThat(reading.phone()).isEqualTo("+33 6 11 22 33 44");
        assertThat(reading.certifications()).isEmpty();
        assertThat(reading.bio()).isNull();

        assertThat(CvTextReader.period("13/2023 - 01/2024")).isNull();
        assertThat(CvTextReader.period("00/2023 - 01/2024")).isNull();
        assertThat(CvTextReader.positions(List.of("2020 - 2022", "2022 - 2024"))).isEmpty();

        // Skill annotations with unclosed parens, maitrise/advanced/debutant, explicit years, and separator tokens
        List<ProfileImportAiService.Skill> entries = CvTextReader.skillEntries(
            List.of("Java (maitrise, 7 ans), Spring (advanced), Docker (debutant), C# (unclosed, Too Many Words In One Skill Name"),
            "", List.of(), YearMonth.of(2026, 11));
        assertThat(entries).extracting(s -> s.name() + ":" + s.years() + ":" + s.level())
            .contains("Java:7:EXPERT", "Spring:0:ADVANCED", "Docker:0:BEGINNER");

        // Positions with diverse separators and first-line date without employer
        List<LinkedInProfileImport.Position> sepPos = CvTextReader.positions(List.of(
            "Solo Role | 2024 - 2025",
            "Dev — BigCo",
            "2022 - 2023",
            "Engineer at TechCo",
            "2020 - 2021"));
        assertThat(sepPos).hasSize(3);
        assertThat(sepPos.get(1).company()).isEqualTo("BigCo");
        assertThat(sepPos.get(2).company()).isEqualTo("TechCo");
    }

    @Test
    void coversHeadingNameCollisionUnmatchedParensSeparatorPrecedenceAndEdgeLinks() {
        // Two-word capitalized heading fails looksLikeName via heading(line) == null check
        assertThat(CvTextReader.looksLikeName("Work Experience")).isFalse();
        assertThat(CvTextReader.city("69002 Cedex")).isEqualTo("Cedex");
        assertThat(CvTextReader.period("depuis 13/2023")).isNull();

        // Separator precedence: ", " appears before " - " so pos < bestPos is true
        List<LinkedInProfileImport.Position> positions = CvTextReader.positions(List.of(
            "Lead Dev, Startup - Paris",
            "2023 - 2024",
            "2021 - 2022",
            "Solo Title",
            "2019 - 2020"));
        assertThat(positions).extracting(LinkedInProfileImport.Position::title, LinkedInProfileImport.Position::company)
            .containsExactly(tuple("Lead Dev", "Startup - Paris"), tuple("Solo Title", null));

        // Header skipping email/phone/http/linkedin/long-line, unmatched parens, empty skill base, invalid language tokens
        String cv = "Jean Dupont\n" +
            "jean@example.test\n" +
            "06 00 00 00 00\n" +
            "linkedin.com/in/jean\n" +
            "https://jean.dev\n" +
            "T".repeat(125) + "\n" +
            "Lead Engineer\n" +
            "Compétences\n" +
            "(Expert), Java (Expert, 5 ans) - Docker (2 ans; cloud / ops - k8s), Foo)\n" +
            "Langues\n" +
            "FR, 123, Anglais (C1)\n";
        ProfileImportAiService.Reading reading = CvTextReader.read(cv, LocalDate.of(2026, 11, 23));
        assertThat(reading.position()).isEqualTo("Lead Engineer");
        assertThat(reading.languages()).containsExactly("Anglais");
        assertThat(reading.skills()).extracting(ProfileImportAiService.Skill::name).contains("Java", "Docker");
        assertThat(CvTextReader.skills(List.of("(Expert), Java, Java"), "C and R and Java")).contains("Java");
    }

    @Test
    void coversSplitChunksDashEdgesNonWebDotTokensDuplicateSkillsAndAdjacentDates() {
        // Links with bare dots ("..."), non-web dot token ("v2.0"), and trailing punctuation
        String cv = """
            Lucie Bernard
            Architecte
            v2.0 ... https://lucie.dev/
            Compétences
            - Java (Expert, 5 ans) - - Java (Confirmé, 2 ans) - Spring (Boot - Cloud) - Docker
            - ( ) - - Kubernetes - -
            """;
        ProfileImportAiService.Reading reading = CvTextReader.read(cv, LocalDate.of(2026, 11, 23));
        assertThat(reading.website()).isEqualTo("https://lucie.dev/");
        assertThat(reading.skills()).filteredOn(s -> s.name().equals("Java"))
            .extracting(ProfileImportAiService.Skill::years).containsExactly(5);
        assertThat(reading.skills()).extracting(ProfileImportAiService.Skill::name)
            .contains("Java", "Spring", "Docker", "Kubernetes");

        // Positions: adjacent dated lines (rest empty & employer null right after dated line) + second separator AFTER first
        List<LinkedInProfileImport.Position> positions = CvTextReader.positions(List.of(
            "Lead Dev - BigCo, Paris",
            "2023 - 2024",
            "Solo Role",
            "2021 - 2022",
            "2019 - 2020",
            "Another Role",
            "2018 - 2019"));
        assertThat(positions).extracting(LinkedInProfileImport.Position::title, LinkedInProfileImport.Position::company)
            .containsExactly(
                tuple("Lead Dev", "BigCo, Paris"),
                tuple("Solo Role", null),
                tuple("Another Role", null));

        // Skill annotations: unclosed parens, whitespace-only meta, single-char skills, >40 chars base, and known skill from body only
        List<ProfileImportAiService.Skill> entries = CvTextReader.skillEntries(
            List.of("Rust (   ), Go (unclosed, " + "X".repeat(45) + ",  -  "),
            "Experience with PostgreSQL and Kafka",
            List.of(),
            YearMonth.of(2026, 11));
        assertThat(entries).extracting(ProfileImportAiService.Skill::name).contains("Rust", "PostgreSQL");
    }

    @Test
    void coversPreNameHeaderLineFiveWordSkillTopLevelDelimitersAndOutOfBoundsYears() {
        // Non-name line before name exercises dropWhile(!line.equals(found));
        // top-level ';', '•', '|', empty comma chunk ", , ", and 5-word <=40 char skill ("one two three four five")
        String cv = """
            curriculum vitae 2026
            Alice Martin
            Architecte Backend

            Compétences
            Java; Kotlin • Docker | Rust, , one two three four five
            """;
        ProfileImportAiService.Reading reading = CvTextReader.read(cv, LocalDate.of(2026, 11, 23));
        assertThat(reading.position()).isEqualTo("Architecte Backend");
        assertThat(reading.skills()).extracting(ProfileImportAiService.Skill::name)
            .containsExactly("Java", "Kotlin", "Docker", "Rust");

        // Out-of-bounds years (1900) match RANGE / SINCE regexes but LinkedInProfileImport.month returns null
        assertThat(CvTextReader.period("1900 - 2020")).isNull();
        assertThat(CvTextReader.period("depuis 1900")).isNull();
    }
}
