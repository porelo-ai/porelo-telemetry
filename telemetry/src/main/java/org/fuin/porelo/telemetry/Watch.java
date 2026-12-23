package org.fuin.porelo.telemetry;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

/**
 * Knows whether a collector answers. It asks on threads of its own, so the program never waits for
 * it but at its end.
 */
final class Watch {

    /** The longest it takes to learn whether a collector answers. */
    static final Duration ASKING = Duration.ofMillis(200);

    /** What the thread that asks may be late by, and what it has to connect even then. */
    private static final Duration LATE = Duration.ofMillis(50);

    /** Until it is done, a collector may still answer. */
    private final CompletableFuture<Boolean> first = new CompletableFuture<>();

    private final long begun = System.nanoTime();

    private volatile boolean answers;

    private volatile boolean ended;

    private volatile @Nullable Thread watcher;

    private final @Nullable Duration again;

    private Watch(final @Nullable Duration again) {
        this.again = again;
    }

    /** A collector that always answers, for what is kept in memory. */
    static Watch always() {
        final Watch watch = new Watch(null);
        watch.answers = true;
        watch.first.complete(true);
        return watch;
    }

    /**
     * Starts to ask.
     *
     * @param collector Whom to ask.
     * @param again How long to wait before asking again, or null to ask once.
     * @param silent Run once, when nobody answers the first time.
     */
    static Watch over(final URI collector, final @Nullable Duration again, final Runnable silent) {
        final Watch watch = new Watch(again);
        watch.watcher =
                Quiet.thread(
                        "watch",
                        () -> {
                            try {
                                watch.watch(collector, silent);
                            } catch (final InterruptedException ex) {
                                // The telemetry was closed.
                            } finally {
                                watch.first.complete(false);
                            }
                        });
        return watch;
    }

    private void watch(final URI collector, final Runnable silent) throws InterruptedException {
        answers = asked(collector, left(Duration.ofNanos(System.nanoTime() - begun)));
        if (!answers) {
            // Said before the end can go on, or a short process is gone without its line.
            Quiet.run(silent);
        }
        first.complete(answers);
        while (again != null && !ended) {
            Thread.sleep(again);
            answers = asked(collector, ASKING);
        }
    }

    /** How long the first look may still take, once its thread runs. */
    static Duration left(final Duration passed) {
        final Duration left = ASKING.minus(passed);
        return left.compareTo(LATE) < 0 ? LATE : left;
    }

    /** How long a silent collector is left alone, or null when it is asked once. */
    @Nullable Duration again() {
        return again;
    }

    /** On a thread of its own, since looking up a host's name has no limit of its own. */
    private static boolean asked(final URI collector, final Duration within)
            throws InterruptedException {
        final int limit = Math.max(1, (int) within.toMillis());
        final FutureTask<Boolean> connected =
                new FutureTask<>(
                        () -> {
                            try (Socket socket = new Socket(Proxy.NO_PROXY)) {
                                socket.connect(
                                        new InetSocketAddress(
                                                collector.getHost(), Settings.port(collector)),
                                        limit);
                                return true;
                            } catch (final IOException ex) {
                                return false;
                            }
                        });
        try {
            Quiet.thread("ask", connected);
            return connected.get(limit, TimeUnit.MILLISECONDS);
        } catch (final ExecutionException | TimeoutException | OutOfMemoryError ex) {
            return false;
        }
    }

    /** Whether it is worth recording: a collector answers, or may still do so. */
    boolean mayAnswer() {
        return !ended && (answers || !first.isDone());
    }

    /** Waits for the first answer if it is still open, then says whether a collector answers. */
    boolean answers() {
        if (!first.isDone()) {
            final long left = ASKING.plus(LATE).minusNanos(System.nanoTime() - begun).toNanos();
            try {
                first.get(Math.max(0, left), TimeUnit.NANOSECONDS);
            } catch (final InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (final ExecutionException | TimeoutException ex) {
                return false;
            }
        }
        return answers && !ended;
    }

    void end() {
        ended = true;
        final Thread thread = watcher;
        if (thread != null) {
            thread.interrupt();
        }
    }
}
