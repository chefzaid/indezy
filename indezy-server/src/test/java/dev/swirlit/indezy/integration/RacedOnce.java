package dev.swirlit.indezy.integration;

import org.mockito.Mockito;
import org.mockito.stubbing.Answer;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.mockito.Mockito.doAnswer;

/** Plays a race on a spied repository: as another request had not yet created the row. */
final class RacedOnce {

    private RacedOnce() {
    }

    /**
     * The repository's next lookup answers there is none (the row not there yet for the request that raced), the ones
     * after it reading the database again; for {@code doAnswer(...).when(spy)}'s stubbing of the lookup.
     */
    static <T> T racedOnce(T spy) {
        Answer<?> database = Mockito.mockingDetails(spy).getMockCreationSettings().getDefaultAnswer();
        AtomicBoolean raced = new AtomicBoolean();
        Answer<?> none = invocation -> invocation.getMethod().getReturnType() == boolean.class ? Boolean.FALSE : Optional.empty();
        return doAnswer(invocation -> raced.getAndSet(true) ? database.answer(invocation) : none.answer(invocation)).when(spy);
    }
}
