package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.AiUsageRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AiServiceTest {

    private final AiUsageRepository usage = mock(AiUsageRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final AiClient client = mock(AiClient.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-22T10:00:00Z"), ZoneOffset.UTC);

    private AiService service(String key) {
        User user = new User();
        user.setId(7L);
        when(users.findById(7L)).thenReturn(Optional.of(user));
        return new AiService(new AiProperties(key, "claude-opus-5-5", "https://api.anthropic.com", 2.0, 100.0), client,
            new AiKeyCipher("secret"), usage, users, clock, new AiUsageRecorder(usage));
    }

    @Test
    void saysAiIsNotAvailableWithoutAKey() {
        AiService service = service(null);
        assertThat(service.status(7L).available()).isFalse();
        assertThat(service.status(7L).reason()).isEqualTo("NO_KEY");
        assertThatThrownBy(() -> service.structured(7L, AiFeature.POSTING, "s", "t", String.class, 10, OutputConfig.Effort.LOW))
            .isInstanceOf(InvalidStateException.class).hasMessage("AI is not available yet");
        verifyNoInteractions(client);
    }

    @Test
    void stopsEveryoneOnceIndezysMonthlyCapIsReached() {
        AiService service = service("sk-ant-indezy");
        when(usage.spentOnIndezyKey(7L, "2026-11")).thenReturn(10_000L);
        when(usage.spentOnIndezyKey(anyString())).thenReturn(100_000_000L);
        assertThat(service.status(7L).reason()).isEqualTo("MONTHLY_LIMIT");
        assertThat(service.status(7L).spentUsd()).isEqualTo(0.01);
        assertThatThrownBy(() -> service.structured(7L, AiFeature.MESSAGE, "s", "t", String.class, 10, OutputConfig.Effort.LOW))
            .hasMessage("Indezy's AI allowance for this month is used up: add your own key to go on");
    }

    @Test
    void putsEachTaskOnItsModelUnlessOneIsChosen() {
        AiProperties byTask = new AiProperties("sk-ant-indezy", "", "https://api.anthropic.com", 2.0, 100.0);
        assertThat(byTask.model(AiFeature.POSTING)).isEqualTo("claude-haiku-5-5");
        assertThat(byTask.model(AiFeature.TRIAGE)).isEqualTo("claude-haiku-5-5");
        assertThat(byTask.model(AiFeature.MESSAGE)).isEqualTo("claude-sonnet-5-5");
        assertThat(byTask.model(AiFeature.DOSSIER)).isEqualTo("claude-sonnet-5-5");
        assertThat(byTask.model(AiFeature.RATE)).isEqualTo("claude-sonnet-5-5");
        assertThat(byTask.model(AiFeature.FIT)).isEqualTo("claude-opus-5-5");
        assertThat(byTask.model(AiFeature.CHAT)).isEqualTo("claude-opus-5-5");
        assertThat(byTask.model(AiFeature.NEGOTIATION)).isEqualTo("claude-opus-5-5");
        assertThat(byTask.model(AiFeature.INTERVIEW)).isEqualTo("claude-opus-5-5");
        assertThat(AiProperties.BY_TASK).containsOnlyKeys(AiFeature.values());

        AiProperties one = new AiProperties("sk-ant-indezy", "claude-sonnet-5-5", "https://api.anthropic.com", 2.0, 100.0,
            java.util.Map.of("chat", " claude-haiku-5-5 "));
        assertThat(one.model(AiFeature.POSTING)).isEqualTo("claude-sonnet-5-5");
        assertThat(one.model(AiFeature.CHAT)).isEqualTo("claude-haiku-5-5");
        assertThat(one.toString()).doesNotContain("sk-ant-indezy");
    }

    @Test
    void tellsTheModelOfEachTaskAndTheOneChosenWithTheMembersKey() {
        User user = new User();
        user.setId(8L);
        when(users.findById(8L)).thenReturn(Optional.of(user));
        AiService service = new AiService(new AiProperties("sk-ant-indezy", null, "https://api.anthropic.com", 2.0, 100.0), client,
            new AiKeyCipher("secret"), usage, users, clock, new AiUsageRecorder(usage));
        AiDtos.Status byTask = service.status(8L);
        assertThat(byTask.model()).isNull();
        assertThat(byTask.models()).containsEntry(AiFeature.POSTING, "claude-haiku-5-5").containsEntry(AiFeature.FIT, "claude-opus-5-5");

        service.setOwnKey(8L, new AiDtos.OwnKey("sk-ant-own", null));
        assertThat(service.status(8L).model()).isNull();
        assertThat(service.status(8L).models()).containsEntry(AiFeature.MESSAGE, "claude-sonnet-5-5");
        service.setOwnKey(8L, new AiDtos.OwnKey("sk-ant-own", "claude-haiku-5-5"));
        assertThat(service.status(8L).model()).isEqualTo("claude-haiku-5-5");
        assertThat(service.status(8L).models()).containsEntry(AiFeature.FIT, "claude-haiku-5-5");
    }

    @Test
    void readsTheModelsChosenPerTaskKeepingTheValidOnes() {
        assertThat(AiService.taskModels(null)).isEmpty();
        assertThat(AiService.taskModels("MESSAGE=claude-opus-5-5,GONE=claude-haiku-5-5,FIT=gpt-5,POSTING=claude-sonnet-5-5"))
            .containsExactlyInAnyOrderEntriesOf(java.util.Map.of(AiFeature.MESSAGE, "claude-opus-5-5", AiFeature.POSTING, "claude-sonnet-5-5"));
    }

    @Test
    void countsARequestWhoseMonthRowAnotherCreatedAtOnceAndKeepsTheAnswerWhateverHappens() {
        AiService service = service("sk-ant-indezy");
        when(usage.spentOnIndezyKey(anyString())).thenReturn(0L);
        when(client.chat(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new AiClient.Answer<>("Bonjour", 100, 20));
        // No row yet: the insert loses to the other request's, and this one is then added to that row.
        when(usage.add(eq(7L), eq("2026-11"), eq(AiFeature.CHAT), eq(false), eq(100L), eq(20L), org.mockito.ArgumentMatchers.anyLong()))
            .thenReturn(0, 1);
        when(usage.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenThrow(new org.springframework.dao.DataIntegrityViolationException("uk_ai_usage"))
            .thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(service.chat(7L, AiFeature.CHAT, "s", List.of(), 10, OutputConfig.Effort.LOW)).isEqualTo("Bonjour");
        verify(usage, times(2)).add(eq(7L), eq("2026-11"), eq(AiFeature.CHAT), eq(false), eq(100L), eq(20L),
            org.mockito.ArgumentMatchers.anyLong());
        verify(usage, times(1)).saveAndFlush(org.mockito.ArgumentMatchers.any());

        // Failing twice, it is only logged: the answer still comes back.
        when(usage.add(eq(7L), eq("2026-11"), eq(AiFeature.CHAT), eq(false), eq(100L), eq(20L), org.mockito.ArgumentMatchers.anyLong()))
            .thenReturn(0);
        when(usage.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenThrow(new org.springframework.dao.DataIntegrityViolationException("uk_ai_usage"));
        assertThat(service.chat(7L, AiFeature.CHAT, "s", List.of(), 10, OutputConfig.Effort.LOW)).isEqualTo("Bonjour");
    }

    @Test
    void coversTaskModelsRemoveKeyTransactionGuardAccountLimitAndStructuredAbout() {
        User user = new User();
        user.setId(7L);
        when(users.findById(7L)).thenReturn(Optional.of(user));
        AiService service = new AiService(new AiProperties("sk-ant-indezy", "claude-opus-5-5", "https://api.anthropic.com", 2.0, 100.0),
            client, new AiKeyCipher("secret"), usage, users, clock, new AiUsageRecorder(usage));

        // setTaskModels requires own key
        assertThatThrownBy(() -> service.setTaskModels(7L, new AiDtos.TaskModels(java.util.Map.of(AiFeature.CHAT, "claude-haiku-5-5"))))
            .isInstanceOf(InvalidStateException.class);

        // ACCOUNT_LIMIT unavailable message
        when(usage.spentOnIndezyKey(7L, "2026-11")).thenReturn(5_000_000L);
        assertThatThrownBy(() -> service.structuredAbout(7L, AiFeature.POSTING, "s",
            new AiClient.File("application/pdf", new byte[] {1}), String.class, 10, OutputConfig.Effort.LOW))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("Your AI allowance");

        // Own key + setTaskModels (non-empty and empty) + structuredAbout + transaction warning & refusal + removeOwnKey with corrupt ciphertext
        service.setOwnKey(7L, new AiDtos.OwnKey("sk-ant-own", null));
        service.setTaskModels(7L, new AiDtos.TaskModels(java.util.Map.of(AiFeature.CHAT, "claude-haiku-5-5")));
        assertThat(user.getAiTaskModels()).contains("CHAT=claude-haiku-5-5");
        service.setTaskModels(7L, new AiDtos.TaskModels(java.util.Map.of()));
        assertThat(user.getAiTaskModels()).isNull();

        when(client.structuredAbout(anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.any(), eq(String.class),
            org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new AiClient.Answer<>("ok", 10, 5));
        try {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
            service.setRefuseInsideTransaction(false);
            assertThat(service.structuredAbout(7L, AiFeature.POSTING, "s",
                new AiClient.File("application/pdf", new byte[] {1}), String.class, 10, OutputConfig.Effort.LOW))
                .isEqualTo("ok");
            service.setRefuseInsideTransaction(true);
            assertThatThrownBy(() -> service.structuredAbout(7L, AiFeature.POSTING, "s",
                new AiClient.File("application/pdf", new byte[] {1}), String.class, 10, OutputConfig.Effort.LOW))
                .isInstanceOf(IllegalStateException.class);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }

        user.setAiApiKey("corrupted-ciphertext");
        service.removeOwnKey(7L);
        assertThat(user.getAiApiKey()).isNull();
        service.removeOwnKey(7L);

        assertThat(AiService.taskModels("   ")).isEmpty();
        assertThat(AiService.taskModels("MALFORMED_PAIR")).isEmpty();
    }
}
