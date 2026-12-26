package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.ProfileImportAiService;
import dev.swirlit.indezy.exception.FieldRejectedException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class LinkedInProfileImportTest {

    static byte[] zip(Map<String, String> files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                zip.write(file.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    public static byte[] archive() throws IOException {
        return zip(Map.of(
            "Basic_LinkedInDataExport_11-22-2026/Profile.csv", "﻿First Name,Last Name,Maiden Name,Address,Birth Date,Headline,Summary," +
                "Industry,Zip Code,Geo Location,Twitter Handles,Websites,Instant Messengers\n" +
                "Alice,Martin,,,,Lead Java freelance,\"Dix ans de Java,\n\"\"Kafka\"\" et Spring.\",IT,,\"Lyon, Auvergne-Rhône-Alpes, France\",," +
                "\"[PORTFOLIO:https://alice.dev,OTHER:https://github.com/alice]\",\n",
            "Basic_LinkedInDataExport_11-22-2026/PhoneNumbers.csv", "Extension,Number,Type\n,+33 6 12 34 56 78,Mobile\n",
            "Basic_LinkedInDataExport_11-22-2026/Positions.csv", "Company Name,Title,Description,Location,Started On,Finished On\n" +
                "Alice Conseil,Lead Java,Kafka et Java 21,Lyon,Jan 2024,\n" +
                "Banque Exemple,Développeuse Java,\"Java, Spring\",Paris,mars 2018,Dec 2023\n",
            "Basic_LinkedInDataExport_11-22-2026/Skills.csv", "Name\nJava\nKafka\nAngular\njava\n",
            "Basic_LinkedInDataExport_11-22-2026/Languages.csv", "Name,Proficiency\nEnglish,Full professional\nFrançais,Native\nBreton,\n",
            "Basic_LinkedInDataExport_11-22-2026/Certifications.csv", "Name,Url,Authority,Started On,Finished On,License Number\n" +
                "AWS Certified Solutions Architect,,Amazon Web Services,Mar 2024,Mar 2027,ABC\nProfessional Scrum Master I,,Scrum.org,2019,,\n",
            "Basic_LinkedInDataExport_11-22-2026/Education.csv", "School Name,Start Date,End Date,Notes,Degree Name,Activities\n" +
                "INSA Lyon,2010,2015,,Diplôme d'ingénieur,\nLycée du Parc,,2010,,,\n",
            "Basic_LinkedInDataExport_11-22-2026/messages.csv", "never,read\n"));
    }

    @Test
    void readsTheProfileFromLinkedInsArchive() throws IOException {
        ProfileImportAiService.Reading reading = LinkedInProfileImport.read(archive(), LocalDate.of(2026, 11, 22));

        assertThat(reading.firstName()).isEqualTo("Alice");
        assertThat(reading.lastName()).isEqualTo("Martin");
        assertThat(reading.phone()).isEqualTo("+33 6 12 34 56 78");
        assertThat(reading.city()).isEqualTo("Lyon");
        // The running position is the current one.
        assertThat(reading.position()).isEqualTo("Lead Java");
        assertThat(reading.company()).isEqualTo("Alice Conseil");
        assertThat(reading.bio()).isEqualTo("Dix ans de Java,\n\"Kafka\" et Spring.");
        assertThat(reading.website()).isEqualTo("https://alice.dev");
        assertThat(reading.github()).isEqualTo("https://github.com/alice");
        assertThat(reading.languages()).containsExactly("Anglais", "Français", "Breton");
        // Java from March 2018 to now, the overlap counted once; Kafka since January 2024; Angular named nowhere.
        assertThat(reading.skills()).extracting(skill -> skill.name() + ":" + skill.years()).containsExactly("Java:8", "Kafka:2", "Angular:0");
        assertThat(reading.certifications()).containsExactly(
            new ProfileImportAiService.Certification("AWS Certified Solutions Architect", "Amazon Web Services", "2024-03-01", "2027-03-01"),
            new ProfileImportAiService.Certification("Professional Scrum Master I", "Scrum.org", "2019-01-01", null));
    }

    @Test
    void readsThePastPositionsAndSchools() throws IOException {
        ProfileImportAiService.Reading reading = LinkedInProfileImport.read(archive(), LocalDate.of(2026, 11, 22));
        assertThat(reading.positions()).extracting(position -> position.employer() + "/" + position.title() + "/" + position.startsOn() + "/" +
            position.endsOn()).containsExactly("Alice Conseil/Lead Java/2024-01-01/null", "Banque Exemple/Développeuse Java/2018-03-01/2023-12-01");
        assertThat(reading.education()).containsExactly(new ProfileImportAiService.School("INSA Lyon", "Diplôme d'ingénieur", 2010, 2015),
            new ProfileImportAiService.School("Lycée du Parc", null, 0, 2010));
    }

    @Test
    void readsCertificationDates() {
        assertThat(ProfileImportAiService.date("2024-03")).isEqualTo("2024-03-01");
        assertThat(ProfileImportAiService.date(" 2024-3-9 ")).isEqualTo("2024-03-09");
        assertThat(ProfileImportAiService.date("2024-02-31")).isNull();
        assertThat(ProfileImportAiService.date("March 2024")).isNull();
        assertThat(ProfileImportAiService.date(null)).isNull();
    }

    @Test
    void readsLinkedInsDates() {
        assertThat(LinkedInProfileImport.month("Mar 2022")).isEqualTo(YearMonth.of(2022, 3));
        assertThat(LinkedInProfileImport.month("févr. 2021")).isEqualTo(YearMonth.of(2021, 2));
        assertThat(LinkedInProfileImport.month("2019-07-01")).isEqualTo(YearMonth.of(2019, 7));
        assertThat(LinkedInProfileImport.month("2015")).isEqualTo(YearMonth.of(2015, 1));
        assertThat(LinkedInProfileImport.month("someday")).isNull();
        assertThat(LinkedInProfileImport.month(null)).isNull();
    }

    @Test
    void findsTheHeaderUnderLinkedInsNotes() {
        assertThat(LinkedInProfileImport.rows("Notes:\n\"When exporting your connection data...\"\n\nName\nJava\n"))
            .containsExactly(Map.of("name", "Java"));
        assertThat(LinkedInProfileImport.rows("nothing,here\n")).isEmpty();
    }

    @Test
    void refusesWhatIsNotLinkedInsArchive() throws IOException {
        assertThatThrownBy(() -> LinkedInProfileImport.read("hello".getBytes(StandardCharsets.UTF_8), LocalDate.of(2026, 11, 22)))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> LinkedInProfileImport.read(zip(Map.of("notes.txt", "x")), LocalDate.of(2026, 11, 22)))
            .isInstanceOf(FieldRejectedException.class).hasMessageContaining("Get a copy of your data");
        assertThat(LinkedInProfileImport.read(zip(Map.of("Skills.csv", "Name\nJava\n")), LocalDate.of(2026, 11, 22)).skills())
            .extracting(ProfileImportAiService.Skill::name).isEqualTo(List.of("Java"));
    }

    @Test
    void readsRowsEndedTheWindowsWay() {
        assertThat(LinkedInProfileImport.rows("Name,Proficiency\r\nEnglish,Full professional\r\nFrançais,Native"))
            .containsExactly(Map.of("name", "English", "proficiency", "Full professional"), Map.of("name", "Français", "proficiency", "Native"));
    }

    @Test
    void refusesAnArchiveOfTooManyFilesOrAFileTooLargeToBeLinkedIns() throws IOException {
        LocalDate today = LocalDate.of(2026, 11, 22);
        ByteArrayOutputStream many = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(many)) {
            for (int index = 0; index <= 2_000; index++) {
                zip.putNextEntry(new ZipEntry("file" + index + ".txt"));
                zip.closeEntry();
            }
        }
        assertThatThrownBy(() -> LinkedInProfileImport.read(many.toByteArray(), today)).isInstanceOf(FieldRejectedException.class)
            .hasMessageContaining("too many files");

        assertThatThrownBy(() -> LinkedInProfileImport.read(zip(Map.of("Skills.csv", "Name\n" + "Java\n".repeat(1_100_000))), today))
            .isInstanceOf(FieldRejectedException.class).hasMessageContaining("too large");
    }

    @Test
    void refusesADamagedArchive() throws IOException {
        byte[] archive = zip(Map.of("Skills.csv", "Name\n" + "Java\n".repeat(1_000)));
        // The entry's data cut short and garbled after its header.
        byte[] damaged = java.util.Arrays.copyOf(archive, 60);
        java.util.Arrays.fill(damaged, 40, 60, (byte) 0x7f);
        assertThatThrownBy(() -> LinkedInProfileImport.read(damaged, LocalDate.of(2026, 11, 22))).isInstanceOf(FieldRejectedException.class);
    }

    @Test
    void parsesProjectsRecommendationsBirthDatesCaseInsensitiveUrlsAndSkillBoundaries() throws IOException {
        byte[] rich = zip(Map.of(
            "Profile.csv", "First Name,Last Name,Address,Birth Date,Headline,Websites\n" +
                "Bob,Roy,10 rue A,\"May 14, 1990\",Staff C++ Engineer,\"[https://GitHub.com/bob,https://WWW.LinkedIn.com/in/bob,https://bob.io]\"\n",
            "Positions.csv", "Company Name,Title,Description,Started On,Finished On\n" +
                "CoreSys,C++ Engineer,Built C++ and Docker engines,Jan 2020,Dec 2024\n",
            "Skills.csv", "Name\nC\nC++\n",
            "Projects.csv", "Title,Description,Url,Started On,Finished On\n" +
                "Indezy,Platform,https://indezy.fr,2024-01,2025-06\n",
            "Recommendations_Received.csv", "First Name,Last Name,Job Title,Company,Text,Status\n" +
                "Clara,Lin,CTO,CoreSys,Great architect who delivered our platform on time and mentored the team.,VISIBLE\n" +
                "Hidden,Guy,PM,Old,This hidden recommendation is long enough to pass length check.,HIDDEN\n"));

        ProfileImportAiService.Reading reading = LinkedInProfileImport.read(rich, LocalDate.of(2026, 11, 22));
        assertThat(reading.github()).isEqualTo("https://GitHub.com/bob");
        assertThat(reading.linkedin()).isEqualTo("https://WWW.LinkedIn.com/in/bob");
        assertThat(reading.website()).isEqualTo("https://bob.io");
        assertThat(reading.birthDate()).isEqualTo("1990-05-14");
        assertThat(reading.recommendations()).singleElement()
            .satisfies(rec -> assertThat(rec.authorName()).isEqualTo("Clara Lin"));
        // "C" must not falsely match "C++" in position text; "C++" gets 5 years.
        assertThat(reading.skills()).extracting(s -> s.name() + ":" + s.years()).containsExactly("C:0", "C++:5");
        assertThat(reading.positions()).hasSize(2);
        assertThat(LinkedInProfileImport.pastPositions(List.of(
            new LinkedInProfileImport.Position("Co", "Dev", "Desc", YearMonth.of(2020, 1), null)))).hasSize(1);
        assertThat(LinkedInProfileImport.month("1800-01")).isNull();
        assertThat(LinkedInProfileImport.month("2200")).isNull();
        assertThat(LinkedInProfileImport.yearOf("invalid")).isZero();
        assertThat(LinkedInProfileImport.extractStack("", "")).isNull();
    }

    @Test
    void handlesWindowsBackslashPathsDmyBirthDatesFinishedPositionsAndDirectoryEntries() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("Export\\"));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("Export\\Profile.csv"));
            zip.write(("First Name,Last Name,Birth Date,Headline\n" +
                "Luc,Moreau,\"14 mai 1988\",Senior Architect\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("Export\\Positions.csv"));
            zip.write(("Company Name,Title,Description,Started On,Finished On\n" +
                "OldCo,Dev,Java dev,Jan 2018,Dec 2020\n" +
                "NewerCo,Lead,Spring Boot,Jan 2021,Jun 2024\n" +
                "UndatedCo,Advisor,Cloud,,\n" +
                ",NoTitleOrCo,,,\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("Export\\Projects.csv"));
            zip.write(("Title,Description,Url,Started On,Finished On\n" +
                "UrlOnly,,https://proj.test,2024-01,\n" +
                "DescOnly,Built API,,2023-01,2023-06\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("Export\\Recommendations_Received.csv"));
            zip.write(("First Name,Last Name,Job Title,Company,Text,Status\n" +
                ",,CTO,Co,Missing author name text here,VISIBLE\n" +
                "Sam,,Director,,Solid engineer who delivered on schedule.,VISIBLE\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        ProfileImportAiService.Reading reading = LinkedInProfileImport.read(bytes.toByteArray(), LocalDate.of(2026, 11, 22));
        assertThat(reading.firstName()).isEqualTo("Luc");
        assertThat(reading.birthDate()).isEqualTo("1988-05-14");
        assertThat(reading.position()).isEqualTo("Lead");
        assertThat(reading.company()).isEqualTo("NewerCo");
        assertThat(reading.bio()).isEqualTo("Senior Architect");
        assertThat(reading.recommendations()).singleElement()
            .satisfies(r -> assertThat(r.authorName()).isEqualTo("Sam"));
        assertThat(LinkedInProfileImport.month("1900")).isNull();
        assertThat(LinkedInProfileImport.month("2150-01")).isNull();
        assertThat(LinkedInProfileImport.month("jan 1920")).isNull();
        assertThat(LinkedInProfileImport.month("unknown 2024")).isNull();
        assertThat(LinkedInProfileImport.rows("Name\n\n   \nJava\n")).hasSize(1);
    }

    @Test
    void coversUndatedPositionsFutureDatesBirthDateFallbacksEmptyRecsAndPastPositions() throws IOException {
        // Positions: only undated position (falls back to findFirst), plus future end date clamped to now,
        // ISO birth date, invalid birth date, recommendation with null text, project without title, short row
        byte[] edgeZip = zip(Map.of(
            "Profile.csv", "First Name,Last Name,Birth Date,Headline\n" +
                "Eva,Blanc,1992-08-15,Cloud Architect\n",
            "Positions.csv", "Company Name,Title,Description,Started On,Finished On\n" +
                ",OnlyTitle,Kubernetes and Go,,\n" +
                "OnlyCo,,Java 21,Jan 2025,Dec 2029\n",
            "Skills.csv", "Name\nJava\nKubernetes\n",
            "Projects.csv", "Title,Description,Url,Started On,Finished On\n" +
                ",NoTitle,https://x.test,,\n",
            "Recommendations_Received.csv", "First Name,Last Name,Job Title,Company,Text,Status\n" +
                "Bob,Ray,CTO,Co,,VISIBLE\n" +
                "Ana,Lin,,,Good teammate across multiple releases.,VISIBLE\n"));

        ProfileImportAiService.Reading r = LinkedInProfileImport.read(edgeZip, LocalDate.of(2026, 11, 22));
        assertThat(r.birthDate()).isEqualTo("1992-08-15");
        assertThat(r.position()).isEqualTo("Cloud Architect");
        assertThat(r.company()).isEqualTo("OnlyCo");
        assertThat(r.recommendations()).singleElement().satisfies(rec -> {
            assertThat(rec.authorName()).isEqualTo("Ana Lin");
            assertThat(rec.authorTitle()).isNull();
        });

        // Undated-only position falls back to findFirst()
        byte[] undatedZip = zip(Map.of(
            "Profile.csv", "First Name,Headline\nEva,Headline\n",
            "Positions.csv", "Company Name,Title,Description,Started On,Finished On\n" +
                ",OnlyTitle,Kubernetes,,\n"));
        assertThat(LinkedInProfileImport.read(undatedZip, LocalDate.of(2026, 11, 22)).position()).isEqualTo("OnlyTitle");

        // Invalid birth date & unknown month birth date return null
        byte[] badBirth = zip(Map.of(
            "Profile.csv", "First Name,Birth Date\nMax,\"NotMonth 14, 1990\"\n"));
        assertThat(LinkedInProfileImport.read(badBirth, LocalDate.of(2026, 11, 22)).birthDate()).isNull();
        byte[] badBirth2 = zip(Map.of(
            "Profile.csv", "First Name,Birth Date\nMax,\"14 NotMonth 1990\"\n"));
        assertThat(LinkedInProfileImport.read(badBirth2, LocalDate.of(2026, 11, 22)).birthDate()).isNull();
        byte[] badBirth3 = zip(Map.of(
            "Profile.csv", "First Name,Birth Date\nMax,someday\n"));
        assertThat(LinkedInProfileImport.read(badBirth3, LocalDate.of(2026, 11, 22)).birthDate()).isNull();

        // pastPositions with null start and non-null end + month > MAX_YEAR + lone CR line endings + short row
        assertThat(LinkedInProfileImport.pastPositions(List.of(
            new LinkedInProfileImport.Position("Co", "Dev", null, null, YearMonth.of(2022, 6))))).hasSize(1);
        assertThat(LinkedInProfileImport.month("jan 2200")).isNull();
        assertThat(LinkedInProfileImport.rows("Name,Proficiency\rEnglish\r")).hasSize(1);
        assertThat(LinkedInProfileImport.extractStack("Nothing here", "plain text")).isNull();

        // Forward-slash directory entry, position with both company & title empty, EOF closing quote, trailing comma empty field
        ByteArrayOutputStream dirZip = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(dirZip)) {
            zip.putNextEntry(new ZipEntry("Export/"));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("Export/Positions.csv"));
            zip.write("Company Name,Title,Description,Location,Started On,Finished On\n,,Just desc,Paris,Jan 2020,Dec 2020\n"
                .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        assertThat(LinkedInProfileImport.read(dirZip.toByteArray(), LocalDate.of(2026, 11, 22)).positions()).isEmpty();
        assertThat(LinkedInProfileImport.rows("Name\n\"Java\"")).containsExactly(Map.of("name", "Java"));
        assertThat(LinkedInProfileImport.rows("Name,Proficiency\nJava,")).containsExactly(Map.of("name", "Java", "proficiency", ""));

        // Total unpacked bytes exceeding MAX_TOTAL_UNPACKED across multiple <= MAX_FILE entries (1 row each to stay memory-light)
        String bigCsv = "Name\n" + "A".repeat(4_500_000); // ~4.5 MB each
        byte[] hugeTotal = zip(Map.of(
            "a/Skills.csv", bigCsv,
            "b/Languages.csv", bigCsv,
            "c/Positions.csv", bigCsv,
            "d/Projects.csv", bigCsv,
            "e/Education.csv", bigCsv,
            "f/Certifications.csv", bigCsv));
        assertThatThrownBy(() -> LinkedInProfileImport.read(hugeTotal, LocalDate.of(2026, 11, 22)))
            .isInstanceOf(FieldRejectedException.class).hasMessageContaining("too large");
    }
}
