package org.fuin.porelo.telemetry;

import java.io.PrintStream;
import java.net.URI;
import java.util.Map;
import org.fuin.porelo.contracts.http.ClientTracer;
import org.fuin.porelo.contracts.http.ContractRoutes;
import org.fuin.porelo.forge.http.HttpObserver;
import org.jspecify.annotations.Nullable;

/**
 * Records the spans, measures and log lines of one process and sends them to a collector.
 *
 * <p>It may be used from several threads at once. Nothing it does fails its caller, and where
 * telemetry is off or no collector answers, the same calls do nothing. Only the keys of {@link
 * AttributeKeys} are kept; any other is dropped.
 */
public interface Telemetry extends AutoCloseable {

    /**
     * Opens the telemetry of a program that keeps running. Its measures are running totals, and a
     * collector that does not answer is looked for again while the program runs.
     *
     * @param name The service's name, such as {@code porelod}.
     * @param version The program's version.
     * @param environment The settings, as the process's own environment names them.
     * @return The telemetry, which prints its log lines to standard error.
     */
    static Telemetry service(String name, String version, Map<String, String> environment) {
        return service(name, version, environment, System.err);
    }

    /**
     * Opens the telemetry of a program that keeps running and prints to a stream of its own.
     *
     * @param name The service's name.
     * @param version The program's version.
     * @param environment The settings.
     * @param lines Where the log lines are printed.
     * @return The telemetry.
     */
    static Telemetry service(
            String name, String version, Map<String, String> environment, PrintStream lines) {
        return Quiet.ask(
                () -> Recording.service(name, version, environment, lines, Recording.AGAIN),
                new Unrecorded(lines));
    }

    /**
     * Opens the telemetry of a short process. Its measures are the amounts it added, and its spans
     * continue the trace its environment names.
     *
     * @param name The service's name, such as {@code porelo}.
     * @param version The program's version.
     * @param environment The settings, and the trace the process was started with.
     * @return The telemetry, which prints its log lines to standard error.
     */
    static Telemetry process(String name, String version, Map<String, String> environment) {
        return process(name, version, environment, System.err);
    }

    /**
     * Opens the telemetry of a short process that prints to a stream of its own.
     *
     * @param name The service's name.
     * @param version The program's version.
     * @param environment The settings, and the trace the process was started with.
     * @param lines Where the log lines are printed.
     * @return The telemetry.
     */
    static Telemetry process(
            String name, String version, Map<String, String> environment, PrintStream lines) {
        return Quiet.ask(
                () -> Recording.process(name, version, environment, lines), new Unrecorded(lines));
    }

    /**
     * Gives the address a program with these settings sends to, for one that hands them on or lets
     * another program reach that address. It asks nobody whether a collector answers there.
     *
     * @param environment The settings.
     * @return The address, or {@code null} when telemetry is off or the address given is refused; a
     *     refused one may hold a secret and is neither repeated nor handed on.
     */
    static @Nullable URI collector(Map<String, String> environment) {
        final Settings settings = Settings.of(environment);
        return settings.off() ? null : settings.collector();
    }

    /**
     * Checks an address a program was given for a collector, by the rule the settings follow.
     *
     * @param text The address.
     * @return The address, or {@code null} when it is no {@code http} or {@code https} address, or
     *     has a user, a query or a fragment; such a one may hold a secret and is not to be
     *     repeated.
     */
    static @Nullable URI address(String text) {
        return Settings.address(text.strip());
    }

    /**
     * Gives a telemetry that records nothing and prints its log lines to standard error.
     *
     * @return The telemetry.
     */
    static Telemetry off() {
        return new Unrecorded(System.err);
    }

    /**
     * Prepares a span. Without {@link SpanStart#parent} or {@link SpanStart#root} it stands under
     * the current one.
     *
     * @param name Fixed words of the program, never a text from a request, a person or an error.
     * @return What starts it.
     */
    SpanStart span(String name);

    /**
     * Gives the span that is current on this thread.
     *
     * @return The span; one that does nothing when there is none.
     */
    Span current();

    /**
     * Hands this thread's current trace on to another thread.
     *
     * @param work What another thread is to run.
     * @return The same work, run with that trace.
     */
    Runnable carried(Runnable work);

    /**
     * Gives the observer that makes a client span and its measures of each HTTP request.
     *
     * @return The observer for the shared HTTP block.
     */
    HttpObserver observer();

    /**
     * Gives the tracer that makes a client span of each call of a contract.
     *
     * @return The tracer for a contract's client.
     */
    ClientTracer tracer();

    /**
     * Makes a server span and its measure of each call a contract's routes answer.
     *
     * @param routes The routes.
     * @param trusted Whether the caller's trace is the span's parent; else it is only linked and
     *     the span opens a trace of its own, since a task chooses what it sends.
     * @return The same routes, each handler inside its span.
     */
    ContractRoutes served(ContractRoutes routes, boolean trusted);

    /**
     * Gives a measure of durations.
     *
     * @param name A name of the collector's list, such as {@code porelo.command.duration}.
     * @return The measure.
     */
    DurationMeasure duration(String name);

    /**
     * Gives a logger, whose lines are printed as they are and exported with the current trace.
     *
     * @param name What the lines are about, fixed words of the program.
     * @return The logger.
     */
    Log logger(String name);

    /** Ends it within a bounded time, whether or not a collector answers. */
    @Override
    void close();
}
