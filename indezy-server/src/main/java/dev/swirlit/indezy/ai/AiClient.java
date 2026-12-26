package dev.swirlit.indezy.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.Base64ImageSource;
import com.anthropic.models.messages.Base64PdfSource;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.DocumentBlockParam;
import com.anthropic.models.messages.ImageBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.StructuredMessage;
import com.anthropic.models.messages.StructuredOutputConfig;
import com.anthropic.models.messages.TextBlock;
import com.anthropic.models.messages.TextBlockParam;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ServiceUnavailableException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Calls Claude through the official SDK with a structured answer: the system prompt, the member's text, the class the
 * answer fills. The server-side refusal fallback is on; a refusal still standing is told as such, and a failed call as
 * the service being unavailable. One client per key is kept (Indezy's and each member's own).
 */
@Slf4j
@Component
public class AiClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(90);
    private static final int UNAUTHORIZED = 401;
    private static final int FORBIDDEN = 403;
    private static final int MAX_CACHED_CLIENTS = 200;
    private final AiProperties properties;
    private final int maxCachedClients;
    private final Map<String, ManagedClient> clients = new LinkedHashMap<>(16, 0.75f, true);

    /** Reference-counted client handle so LRU eviction or key removal never aborts an in-flight 90 s request. */
    private static final class ManagedClient {
        private final AnthropicClient client;
        private final AtomicInteger inFlight = new AtomicInteger();
        private final AtomicBoolean retired = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();

        private ManagedClient(AnthropicClient client) {
            this.client = client;
        }

        private void acquire() {
            inFlight.incrementAndGet();
        }

        private void release() {
            if (inFlight.decrementAndGet() == 0 && retired.get()) {
                closeOnce();
            }
        }

        private void retire() {
            retired.set(true);
            if (inFlight.get() == 0) {
                closeOnce();
            }
        }

        private void closeOnce() {
            if (closed.compareAndSet(false, true)) {
                client.close();
            }
        }
    }

    @Autowired
    public AiClient(AiProperties properties) {
        this(properties, MAX_CACHED_CLIENTS);
    }

    AiClient(AiProperties properties, int maxCachedClients) {
        this.properties = properties;
        this.maxCachedClients = maxCachedClients;
    }

    /** A structured answer and the tokens it used. */
    public record Answer<T>(T value, long inputTokens, long outputTokens) {
    }

    /** One turn of a conversation: the member's or the AI's. */
    public record Turn(boolean fromMember, String text) {
    }

    /** A plain answer to a conversation, its turns oldest first, the last one the member's. */
    public Answer<String> chat(String apiKey, String model, String system, List<Turn> turns, long maxTokens, OutputConfig.Effort effort) {
        MessageCreateParams.Builder params = MessageCreateParams.builder().model(model).maxTokens(maxTokens).system(system)
            .outputConfig(OutputConfig.builder().effort(effort).build())
            .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
            .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"));
        turns.forEach(turn -> {
            if (turn.fromMember()) {
                params.addUserMessage(turn.text());
            } else {
                params.addAssistantMessage(turn.text());
            }
        });
        ManagedClient handle = acquire(apiKey);
        try {
            Message message = handle.client.messages().create(params.build());
            stopped(message.stopReason());
            String text = message.content().stream().flatMap(block -> block.text().stream()).map(TextBlock::text)
                .reduce("", (left, right) -> left.isEmpty() ? right : left + "\n\n" + right).strip();
            if (text.isEmpty()) {
                throw new ServiceUnavailableException("The AI gave no answer", null);
            }
            return new Answer<>(text, message.usage().inputTokens(), message.usage().outputTokens());
        } catch (AnthropicServiceException e) {
            if (keyRefused(e)) {
                throw new InvalidStateException("The AI key was refused: check it");
            }
            throw new ServiceUnavailableException("The AI service is unavailable for now", e);
        } catch (AnthropicException e) {
            log.warn("AI request failed: {}", e.getClass().getSimpleName());
            throw new ServiceUnavailableException("The AI service is unavailable for now", e);
        } finally {
            handle.release();
        }
    }

    public <T> Answer<T> structured(String apiKey, String model, String system, String text, Class<T> type, long maxTokens,
                                    OutputConfig.Effort effort) {
        return structured(apiKey, model, system, List.of(text(text)), type, maxTokens, effort);
    }

    /** A file the AI reads: a PDF, or a PNG, JPEG, GIF or WebP image, by its content type. */
    public record File(String contentType, byte[] content) {
        public File {
            content = content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof File file && java.util.Objects.equals(file.contentType, contentType) &&
                java.util.Arrays.equals(file.content, content);
        }

        @Override
        public int hashCode() {
            return 31 * java.util.Objects.hashCode(contentType) + java.util.Arrays.hashCode(content);
        }

        @Override
        public String toString() {
            return "File[" + contentType + ", " + content.length + " bytes]";
        }
    }

    /** A structured answer about a file alone, the system prompt saying what to do with it. */
    public <T> Answer<T> structuredAbout(String apiKey, String model, String system, File file, Class<T> type, long maxTokens,
                                    OutputConfig.Effort effort) {
        String data = Base64.getEncoder().encodeToString(file.content());
        ContentBlockParam block = "application/pdf".equals(file.contentType()) ?
            ContentBlockParam.ofDocument(DocumentBlockParam.builder().source(Base64PdfSource.builder().data(data).build()).build()) :
            ContentBlockParam.ofImage(ImageBlockParam.builder().source(Base64ImageSource.builder().data(data)
                .mediaType(Base64ImageSource.MediaType.of(file.contentType())).build()).build());
        return structured(apiKey, model, system, List.of(block), type, maxTokens, effort);
    }

    private static ContentBlockParam text(String text) {
        return ContentBlockParam.ofText(TextBlockParam.builder().text(text).build());
    }

    private <T> Answer<T> structured(String apiKey, String model, String system, List<ContentBlockParam> content, Class<T> type,
                                     long maxTokens, OutputConfig.Effort effort) {
        ManagedClient handle = acquire(apiKey);
        try {
            StructuredMessage<T> message = handle.client.messages().create(MessageCreateParams.builder()
                .model(model)
                .maxTokens(maxTokens)
                .system(system)
                .addUserMessageOfContentBlockParams(content)
                .outputConfig(StructuredOutputConfig.<T>builder().effort(effort).format(type).build())
                // A refusal by the safety classifiers is retried on the model they choose.
                .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
                .build());
            stopped(message.stopReason());
            T value = message.content().stream().flatMap(block -> block.text().stream()).findFirst()
                .orElseThrow(() -> new ServiceUnavailableException("The AI gave no answer", null)).text();
            return new Answer<>(value, message.usage().inputTokens(), message.usage().outputTokens());
        } catch (AnthropicServiceException e) {
            if (keyRefused(e)) {
                throw new InvalidStateException("The AI key was refused: check it");
            }
            throw new ServiceUnavailableException("The AI service is unavailable for now", e);
        } catch (AnthropicException e) {
            log.warn("AI request failed: {}", e.getClass().getSimpleName());
            throw new ServiceUnavailableException("The AI service is unavailable for now", e);
        } finally {
            handle.release();
        }
    }

    private ManagedClient acquire(String apiKey) {
        ManagedClient evicted = null;
        ManagedClient selected;
        synchronized (clients) {
            selected = clients.get(apiKey);
            if (selected == null) {
                if (clients.size() >= maxCachedClients) {
                    var iterator = clients.entrySet().iterator();
                    evicted = iterator.next().getValue();
                    iterator.remove();
                }
                selected = new ManagedClient(AnthropicOkHttpClient.builder().apiKey(apiKey).baseUrl(properties.baseUrl())
                    .timeout(TIMEOUT).build());
                clients.put(apiKey, selected);
            }
            selected.acquire();
        }
        if (evicted != null) {
            evicted.retire();
        }
        return selected;
    }

    /** A refusal still standing, or an answer cut short, said as such. */
    private static void stopped(Optional<StopReason> reason) {
        if (reason.filter(StopReason.REFUSAL::equals).isPresent()) {
            throw new InvalidStateException("The AI declined this request");
        }
        if (reason.filter(StopReason.MAX_TOKENS::equals).isPresent()) {
            throw new InvalidStateException("The AI answer was cut short: shorten the text");
        }
    }

    /** Whether Anthropic refused the key, logging the failure either way. */
    private static boolean keyRefused(AnthropicServiceException e) {
        log.warn("AI request failed with status {}", e.statusCode());
        return e.statusCode() == UNAUTHORIZED || e.statusCode() == FORBIDDEN;
    }

    /** Forgets the client of a key the member removed; waits for any in-flight call before closing. */
    public void forget(String apiKey) {
        ManagedClient handle;
        synchronized (clients) {
            handle = clients.remove(apiKey);
        }
        if (handle != null) {
            handle.retire();
        }
    }

    @jakarta.annotation.PreDestroy
    void closeAll() {
        List<ManagedClient> toClose;
        synchronized (clients) {
            toClose = List.copyOf(clients.values());
            clients.clear();
        }
        toClose.forEach(ManagedClient::retire);
    }
}
