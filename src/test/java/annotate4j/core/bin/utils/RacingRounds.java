package annotate4j.core.bin.utils;

import org.testng.Assert;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Rounds of racing threads for the concurrency tests of the caches (loader performance
 * plan): every round begins with all threads running, so that the threads really meet
 * on the work of the round.
 *
 * <p>A round starts in two steps. Every thread counts down that it has arrived at the
 * round and then spins until the test thread releases the round; the test thread
 * releases a round once every thread has arrived. A thread that parks until a start
 * needs a wake-up to notice it, and on a machine with fewer cores than threads the
 * wake-ups come tens of microseconds apart — by the time the second thread starts, the
 * first has long finished the few microseconds a cold computation takes, and no two
 * threads ever meet inside it. A spinning thread sees the release within a microsecond
 * of the others.
 *
 * <p>Nothing is timed and no threshold is checked: the bound {@link #JOIN_MILLIS} only
 * turns a thread that never arrives or never finishes into a failure instead of a hang.
 * A thread that fails releases the spinning threads of its round and counts its own
 * arrivals down for the rounds to come, so that nobody waits for it; the test thread
 * rethrows its failure. Every thread is a daemon, so a load that never returns can not
 * keep the JVM alive either.
 *
 * @author Eugene Savin
 */
final class RacingRounds {

    /**
     * The bound the test thread waits for the arrival of a round and for the end of the
     * threads with. No performance claim hangs on it.
     */
    private static final long JOIN_MILLIS = TimeUnit.MINUTES.toMillis(1);

    private RacingRounds() {
    }

    /**
     * What every racing thread does in a round, after the round is released; the race
     * fails when it throws.
     */
    @FunctionalInterface
    interface Work {
        void run(int threadIndex, int round) throws Exception;
    }

    /**
     * Runs {@code rounds} rounds on {@code threadCount} threads at once: in every round
     * all threads do the work of the round, starting together.
     *
     * @param threadCount the threads that race; they are created, started and joined here
     * @param rounds      how many rounds every thread runs
     * @param threadNames the prefix of the names of the threads, for the failure messages
     * @param work        what a thread does in a round, with its index and the round
     * @throws AssertionError  if a thread fails or is still running after the bound: a
     *                         load that never returns is a deadlock, not a pass
     * @throws InterruptedException if the test thread is interrupted while it waits
     */
    static void race(int threadCount, int rounds, String threadNames, Work work) throws InterruptedException {
        final CountDownLatch[] ready = new CountDownLatch[rounds];
        for (int round = 0; round < rounds; round++) {
            ready[round] = new CountDownLatch(threadCount);
        }
        // a thread spins until the value is greater than its round; the failing thread
        // and the test thread set it beyond every round to release all spinners at once
        final AtomicInteger release = new AtomicInteger();
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread[] threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; i++) {
            final int threadIndex = i;
            threads[i] = new Thread(() -> {
                int round = 0;
                try {
                    for (; round < rounds; round++) {
                        ready[round].countDown();
                        while (release.get() <= round) {
                            Thread.onSpinWait();
                        }
                        work.run(threadIndex, round);
                    }
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                    release.set(Integer.MAX_VALUE);
                    // this thread will not arrive at the rounds to come: count its
                    // arrivals down, so that the test thread does not wait for it
                    for (; round < rounds; round++) {
                        ready[round].countDown();
                    }
                }
            }, threadNames + i);
            threads[i].setDaemon(true);
            threads[i].start();
        }
        try {
            for (int round = 0; round < rounds; round++) {
                if (!ready[round].await(JOIN_MILLIS, TimeUnit.MILLISECONDS)) {
                    throw new AssertionError("round " + round + " did not start within " + JOIN_MILLIS
                            + " ms: a racing thread never arrived");
                }
                // every thread has arrived at the round and is spinning: release it
                release.set(round + 1);
            }
        } finally {
            // a round that was not released must not leave a thread spinning
            release.set(Integer.MAX_VALUE);
        }
        for (Thread thread : threads) {
            thread.join(JOIN_MILLIS);
        }
        for (Thread thread : threads) {
            Assert.assertFalse(thread.isAlive(), "thread " + thread.getName()
                    + " must finish its rounds: a load that never returns is a deadlock, not a pass");
        }
        if (failure.get() != null) {
            throw new AssertionError("the racing threads must not fail", failure.get());
        }
    }
}
