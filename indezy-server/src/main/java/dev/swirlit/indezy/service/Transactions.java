package dev.swirlit.indezy.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

/**
 * Short transactions around a slow call that needs none, such as asking the AI: what it needs is read in one, what it
 * answered is saved in another, and no database connection is held while it answers.
 */
@Component
public class Transactions {

    private final TransactionTemplate reading;
    private final TransactionTemplate writing;

    @Autowired
    public Transactions(PlatformTransactionManager manager) {
        this.reading = new TransactionTemplate(manager);
        this.reading.setReadOnly(true);
        this.writing = new TransactionTemplate(manager);
    }

    private Transactions() {
        this.reading = null;
        this.writing = null;
    }

    /** Runs the work as it comes, for the unit tests of a service that uses these transactions. */
    public static Transactions inline() {
        return new Transactions();
    }

    /** Reads in a read-only transaction of its own. */
    public <T> T read(Supplier<T> work) {
        return reading == null ? work.get() : reading.execute(status -> work.get());
    }

    /** Writes in a transaction of its own. */
    public <T> T write(Supplier<T> work) {
        return writing == null ? work.get() : writing.execute(status -> work.get());
    }

    /** Writes in a transaction of its own, answering nothing. */
    public void run(Runnable work) {
        write(() -> {
            work.run();
            return null;
        });
    }
}
