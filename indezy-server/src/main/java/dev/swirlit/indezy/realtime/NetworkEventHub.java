package dev.swirlit.indezy.realtime;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.Collection;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * The streams open on this replica, by member: each page that listens holds one, kept 15 minutes before the page opens
 * another, with a heartbeat every 25 seconds so proxies keep it open; a member holds 5 at most, the oldest closed first.
 */
@Component
@Slf4j
public class NetworkEventHub {

    static final Duration TIMEOUT = Duration.ofMinutes(15);
    static final int MAX_PER_MEMBER = 5;

    private final Map<Long, Deque<Stream>> streams = new ConcurrentHashMap<>();

    /** Opens a stream for the member, told at once that it is open. */
    public SseEmitter open(Long userId) {
        Stream stream = new Stream(new SseEmitter(TIMEOUT.toMillis()));
        java.util.List<Stream> evicted = new java.util.ArrayList<>();
        streams.compute(userId, (id, existing) -> {
            Deque<Stream> mine = existing == null ? new ConcurrentLinkedDeque<>() : existing;
            mine.addLast(stream);
            while (mine.size() > MAX_PER_MEMBER) {
                Stream oldest = mine.pollFirst();
                if (oldest != null) {
                    evicted.add(oldest);
                }
            }
            return mine;
        });
        evicted.forEach(Stream::complete);
        stream.emitter.onCompletion(() -> close(userId, stream));
        stream.emitter.onTimeout(() -> close(userId, stream));
        stream.emitter.onError(error -> close(userId, stream));
        send(userId, stream, SseEmitter.event().name("ready").data("{}", MediaType.APPLICATION_JSON));
        return stream.emitter;
    }

    /** Tells each member's open streams on this replica. */
    public void deliver(Collection<Long> userIds, NetworkEvent event) {
        for (Long userId : userIds) {
            Deque<Stream> mine = streams.get(userId);
            if (mine != null) {
                mine.forEach(stream -> send(userId, stream, SseEmitter.event().name(event.type()).data(event, MediaType.APPLICATION_JSON)));
            }
        }
    }

    /** The members with a stream open on this replica: those who have the app open. */
    public Set<Long> members() {
        return Set.copyOf(streams.keySet());
    }

    /** How many streams are open on this replica. */
    public int streamCount() {
        return streams.values().stream().mapToInt(Deque::size).sum();
    }

    @Scheduled(initialDelayString = "PT25S", fixedDelayString = "PT25S")
    public void heartbeat() {
        streams.forEach((userId, mine) -> mine.forEach(stream -> send(userId, stream, SseEmitter.event().comment("ping"))));
    }

    /** Closes every stream before the replica stops, so that pages reconnect to another at once. */
    @EventListener(ContextClosedEvent.class)
    public void closeAll() {
        streams.values().forEach(mine -> mine.forEach(Stream::complete));
        streams.clear();
    }

    private void send(Long userId, Stream stream, SseEmitter.SseEventBuilder event) {
        try {
            stream.send(event);
        } catch (IOException | IllegalStateException e) {
            log.debug("A stream of member {} is gone: {}", userId, e.getClass().getSimpleName());
            close(userId, stream);
        }
    }

    private void close(Long userId, Stream stream) {
        streams.computeIfPresent(userId, (id, mine) -> {
            mine.remove(stream);
            return mine.isEmpty() ? null : mine;
        });
    }

    private static final class Stream {
        private final SseEmitter emitter;

        private Stream(SseEmitter emitter) {
            this.emitter = emitter;
        }

        synchronized void send(SseEmitter.SseEventBuilder event) throws IOException {
            emitter.send(event);
        }

        synchronized void complete() {
            emitter.complete();
        }
    }
}
