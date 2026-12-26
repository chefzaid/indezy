package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.CompanyHealthDto;
import dev.swirlit.indezy.model.Client;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class InterviewAiServiceTest {

    @Test
    void tellsTheCoachWhatTheRegistersSayOfTheCompany() {
        Client client = new Client();
        client.setCompanyName("Banque Exemple");

        assertThat(InterviewAiService.health(client, CompanyHealthDto.UNCHECKED)).isEmpty();
        assertThat(InterviewAiService.health(client, new CompanyHealthDto(true, false, null, null)))
            .contains("Health of Banque Exemple: in business, no insolvency proceedings");
        assertThat(InterviewAiService.health(client, new CompanyHealthDto(true, true, null, null)))
            .contains("Health of Banque Exemple: closed");
        assertThat(InterviewAiService.health(client, new CompanyHealthDto(true, false, CompanyHealthDto.Procedure.REDRESSEMENT,
            LocalDate.of(2026, 3, 2)))).contains("Health of Banque Exemple: under insolvency proceedings (redressement) since 2026-03-02");
    }

    @Test
    void readsADebriefIntoWhatComesNextKeepingTheNextRoundOnlyWhenThereIsOne() {
        AiService ai = org.mockito.Mockito.mock(AiService.class);
        dev.swirlit.indezy.repository.ProjectRepository projects = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        dev.swirlit.indezy.repository.InterviewStepRepository steps = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.InterviewStepRepository.class);
        dev.swirlit.indezy.model.Project project = new dev.swirlit.indezy.model.Project();
        project.setRole("Lead Java");
        project.setClient(new Client());
        org.mockito.Mockito.when(projects.findById(4L)).thenReturn(java.util.Optional.of(project));
        InterviewAiService service = new InterviewAiService(ai,
            dev.swirlit.indezy.service.Transactions.inline(), projects, steps, org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class),
            org.mockito.Mockito.mock(dev.swirlit.indezy.service.CompanyHealthService.class));
        org.mockito.Mockito.when(ai.structured(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.contains("x".repeat(InterviewAiService.DEBRIEF_MAX) + "\n</debrief>"), org.mockito.ArgumentMatchers.eq(InterviewAiService.Debrief.class),
            org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new InterviewAiService.Debrief(InterviewAiService.Outcome.REJECTED, dev.swirlit.indezy.model.enums.LostReason.NO_RESPONSE, "Entretien client", null, null, null))
            .thenReturn(new InterviewAiService.Debrief(null, dev.swirlit.indezy.model.enums.LostReason.RATE_TOO_LOW, "", java.util.List.of("a", "b", "c", "d", "e", "f", "g"), "Merci", "Bonjour"));

        // Turned down: no next round, whatever the AI named; nothing else said, nothing invented.
        InterviewAiService.Debrief rejected = service.debrief(1L, 4L, "x".repeat(InterviewAiService.DEBRIEF_MAX + 50), dev.swirlit.indezy.model.enums.DocumentLanguage.FR);
        assertThat(rejected.outcome()).isEqualTo(InterviewAiService.Outcome.REJECTED);
        assertThat(rejected.nextRound()).isNull();
        // Not answering is no refusal the debrief hears of: another reason, then.
        assertThat(rejected.reason()).isEqualTo(dev.swirlit.indezy.model.enums.LostReason.OTHER);
        assertThat(rejected.nextSteps()).isEmpty();
        assertThat(rejected.thankYouBody()).isEmpty();
        // No outcome said: waiting; six steps at most.
        InterviewAiService.Debrief waiting = service.debrief(1L, 4L, "x".repeat(InterviewAiService.DEBRIEF_MAX + 50), dev.swirlit.indezy.model.enums.DocumentLanguage.FR);
        assertThat(waiting.outcome()).isEqualTo(InterviewAiService.Outcome.WAITING);
        assertThat(waiting.nextSteps()).hasSize(6);
        assertThat(waiting.reason()).isNull();
    }

    /** A transaction manager that holds nothing, so that a transaction is actually active while the work runs. */
    private static final class Bare extends org.springframework.transaction.support.AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) {
        }
    }

    @Test
    void asksTheRegistersAboutTheCompaniesOnceTheMissionIsRead() {
        AiService ai = org.mockito.Mockito.mock(AiService.class);
        dev.swirlit.indezy.repository.ProjectRepository projects = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        dev.swirlit.indezy.service.CompanyHealthService health = org.mockito.Mockito.mock(dev.swirlit.indezy.service.CompanyHealthService.class);
        Client client = new Client();
        client.setCompanyName("Banque Exemple");
        client.setSiren("552100554");
        dev.swirlit.indezy.model.Project project = new dev.swirlit.indezy.model.Project();
        project.setRole("Lead Java");
        project.setClient(client);
        org.mockito.Mockito.when(projects.findById(4L)).thenReturn(java.util.Optional.of(project));
        // The registers can take seconds: they are asked with no transaction open.
        org.mockito.Mockito.when(health.check("552100554")).thenAnswer(invocation -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new CompanyHealthDto(true, true, null, null);
        });
        org.mockito.Mockito.when(ai.structured(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(InterviewAiService.Preparation.class),
            org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new InterviewAiService.Preparation(null, null, " Bonjour ", java.util.List.of(" Combien ? ", "")));
        InterviewAiService service = new InterviewAiService(ai, new dev.swirlit.indezy.service.Transactions(new Bare()), projects,
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.InterviewStepRepository.class),
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class), health);

        InterviewAiService.Preparation preparation = service.prepare(1L, 4L, dev.swirlit.indezy.model.enums.DocumentLanguage.EN);

        assertThat(preparation.pitch()).isEqualTo("Bonjour");
        assertThat(preparation.toAsk()).containsExactly("Combien ?");
        org.mockito.ArgumentCaptor<String> context = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(ai).structured(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString(),
            context.capture(), org.mockito.ArgumentMatchers.eq(InterviewAiService.Preparation.class), org.mockito.ArgumentMatchers.anyLong(),
            org.mockito.ArgumentMatchers.any());
        assertThat(context.getValue()).contains("Role: Lead Java", "Health of Banque Exemple: closed\n</mission>\n<steps>");
    }

    @Test
    void coversProfileSkillsMiddlemanStepsDebriefNextRoundAndHealthWithoutDate() {
        Client client = new Client();
        client.setCompanyName("Acme");
        assertThat(InterviewAiService.health(client, new CompanyHealthDto(true, false, CompanyHealthDto.Procedure.LIQUIDATION, null)))
            .contains("Health of Acme: under insolvency proceedings (liquidation)");

        AiService ai = org.mockito.Mockito.mock(AiService.class);
        dev.swirlit.indezy.repository.ProjectRepository projects = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        dev.swirlit.indezy.repository.InterviewStepRepository steps = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.InterviewStepRepository.class);
        dev.swirlit.indezy.repository.UserRepository users = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        dev.swirlit.indezy.service.CompanyHealthService health = org.mockito.Mockito.mock(dev.swirlit.indezy.service.CompanyHealthService.class);

        dev.swirlit.indezy.model.Freelance fl = new dev.swirlit.indezy.model.Freelance();
        fl.setEmail("dev@indezy.test");
        dev.swirlit.indezy.model.User user = new dev.swirlit.indezy.model.User();
        user.setPosition("Principal");
        user.setBio("Experienced architect");
        user.setSkills(java.util.List.of("Java", "Rust"));
        dev.swirlit.indezy.model.SkillDetail detail = new dev.swirlit.indezy.model.SkillDetail();
        detail.setYears(10);
        user.setSkillDetails(java.util.Map.of("Java", detail));
        org.mockito.Mockito.when(users.findByEmail("dev@indezy.test")).thenReturn(java.util.Optional.of(user));

        Client esn = new Client();
        esn.setCompanyName("Big ESN");
        dev.swirlit.indezy.model.Project project = new dev.swirlit.indezy.model.Project();
        project.setRole("Architect");
        project.setFreelance(fl);
        project.setClient(client);
        project.setMiddleman(esn);
        project.setDescription("Long description");
        org.mockito.Mockito.when(projects.findById(5L)).thenReturn(java.util.Optional.of(project));
        org.mockito.Mockito.when(projects.findById(99L)).thenReturn(java.util.Optional.empty());

        dev.swirlit.indezy.model.InterviewStep step1 = new dev.swirlit.indezy.model.InterviewStep();
        step1.setTitle("Tech");
        step1.setDate(java.time.LocalDateTime.of(2026, 6, 10, 14, 0));
        step1.setNotes("Went well");
        dev.swirlit.indezy.model.InterviewStep step2 = new dev.swirlit.indezy.model.InterviewStep();
        step2.setTitle("HR");
        org.mockito.Mockito.when(steps.findByProjectIdOrderByDate(5L)).thenReturn(java.util.List.of(step1, step2));
        org.mockito.Mockito.when(health.check(org.mockito.ArgumentMatchers.any())).thenReturn(CompanyHealthDto.UNCHECKED);

        org.mockito.Mockito.when(ai.structured(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.eq(InterviewAiService.Preparation.class), org.mockito.ArgumentMatchers.anyLong(),
            org.mockito.ArgumentMatchers.any()))
            .thenReturn(new InterviewAiService.Preparation(
                java.util.List.of(new InterviewAiService.Question(" Q1 ", " H1 "), new InterviewAiService.Question(" ", "x"),
                    new InterviewAiService.Question(null, null)),
                java.util.List.of(), "Pitch", java.util.List.of()));

        InterviewAiService service = new InterviewAiService(ai, dev.swirlit.indezy.service.Transactions.inline(), projects, steps, users, health);
        InterviewAiService.Preparation prep = service.prepare(1L, 5L, dev.swirlit.indezy.model.enums.DocumentLanguage.FR);
        assertThat(prep.technical()).hasSize(1);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.prepare(1L, 99L, dev.swirlit.indezy.model.enums.DocumentLanguage.FR))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        org.mockito.Mockito.when(ai.structured(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.eq(InterviewAiService.Debrief.class), org.mockito.ArgumentMatchers.anyLong(),
            org.mockito.ArgumentMatchers.any()))
            .thenReturn(new InterviewAiService.Debrief(InterviewAiService.Outcome.NEXT_ROUND, null, "R".repeat(150),
                java.util.List.of("  ", "Send CV"), "Thanks", "Body"))
            .thenReturn(new InterviewAiService.Debrief(InterviewAiService.Outcome.REJECTED, dev.swirlit.indezy.model.enums.LostReason.RATE_TOO_LOW,
                null, java.util.List.of(), "Thanks", "Body"));

        InterviewAiService.Debrief nextRound = service.debrief(1L, 5L, "Notes", dev.swirlit.indezy.model.enums.DocumentLanguage.EN);
        assertThat(nextRound.nextRound()).hasSize(120);
        assertThat(nextRound.nextSteps()).containsExactly("Send CV");
        InterviewAiService.Debrief rejectedRate = service.debrief(1L, 5L, "Notes", dev.swirlit.indezy.model.enums.DocumentLanguage.EN);
        assertThat(rejectedRate.reason()).isEqualTo(dev.swirlit.indezy.model.enums.LostReason.RATE_TOO_LOW);

        // Null toAsk compact constructor, null client in prepare() & debrief(), SkillDetail with null years, NEXT_ROUND with blank nextRound
        assertThat(new InterviewAiService.Preparation(null, null, "p", null).toAsk()).isEmpty();
        dev.swirlit.indezy.model.SkillDetail noYears = new dev.swirlit.indezy.model.SkillDetail();
        noYears.setLevel(dev.swirlit.indezy.model.enums.SkillLevel.EXPERT);
        user.setSkillDetails(java.util.Map.of("Java", noYears));
        project.setClient(null);
        project.setMiddleman(null);
        assertThat(service.prepare(1L, 5L, dev.swirlit.indezy.model.enums.DocumentLanguage.FR).pitch()).isEqualTo("Pitch");

        org.mockito.Mockito.when(ai.structured(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.eq(InterviewAiService.Debrief.class), org.mockito.ArgumentMatchers.anyLong(),
            org.mockito.ArgumentMatchers.any()))
            .thenReturn(new InterviewAiService.Debrief(InterviewAiService.Outcome.NEXT_ROUND, null, "   ",
                java.util.List.of(), "Thanks", "Body"));
        assertThat(service.debrief(1L, 5L, "Notes", dev.swirlit.indezy.model.enums.DocumentLanguage.FR).nextRound()).isNull();
    }
}
