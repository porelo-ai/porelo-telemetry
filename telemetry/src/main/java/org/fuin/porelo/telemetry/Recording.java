package org.fuin.porelo.telemetry;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.trace.SpanBuilder;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.logs.export.BatchLogRecordProcessor;
import io.opentelemetry.sdk.metrics.Aggregation;
import io.opentelemetry.sdk.metrics.ExemplarFilter;
import io.opentelemetry.sdk.metrics.InstrumentSelector;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.View;
import io.opentelemetry.sdk.metrics.export.AggregationTemporalitySelector;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.metrics.export.PeriodicMetricReader;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import java.io.PrintStream;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.fuin.porelo.contracts.http.ClientTracer;
import org.fuin.porelo.contracts.http.ContractRoutes;
import org.fuin.porelo.forge.http.HttpObserver;
import org.jspecify.annotations.Nullable;

/** Records with the OpenTelemetry SDK, set up by hand. */
final class Recording implements Telemetry {

    /** The longest the end takes to send what is left, whatever the collector does. */
    static final Duration ENDING = Duration.ofMillis(450);

    /** The longest it takes after that to let go of the connections. */
    private static final Duration LEAVING = Duration.ofMillis(50);

    /** How long a collector that did not answer is left alone. */
    static final Duration AGAIN = Duration.ofSeconds(60);

    private static final String SCOPE = "porelo-telemetry";

    /** The SDK prints each failed send with its stack; kept here, or its level is lost. */
    private static final Logger LIBRARY = Logger.getLogger("io.opentelemetry");

    static {
        LIBRARY.setLevel(Level.OFF);
    }

    /**
     * What is current on a thread.
     *
     * @param span The span.
     * @param kept Whether it was handed on, so that it stays current after it was closed.
     * @param below What is current again once the span is closed.
     */
    private record Place(RecordedSpan span, boolean kept, @Nullable Place below) {}

    private final Watch watch;

    private final Exporters exporters;

    private final PrintStream lines;

    /** The trace the process was started with, or null. */
    private final @Nullable SpanContext started;

    private final SdkTracerProvider traces;

    private final SdkMeterProvider meters;

    private final SdkLoggerProvider logs;

    private final Tracer tracer;

    private final Measures measures;

    private final ThreadLocal<@Nullable Place> place = new ThreadLocal<>();

    private final AtomicBoolean closed = new AtomicBoolean();

    /** Open until the end is over. */
    private final CountDownLatch over = new CountDownLatch(1);

    Recording(
            final Resource resource,
            final Exporters to,
            final Watch watch,
            final @Nullable SpanContext started,
            final PrintStream lines) {
        this.watch = watch;
        this.started = started;
        this.lines = lines;
        this.exporters = to.onlyWhile(watch);
        this.traces =
                SdkTracerProvider.builder()
                        .setResource(resource)
                        // A caller's flag never decides whether a call is recorded.
                        .setSampler(Sampler.alwaysOn())
                        .addSpanProcessor(BatchSpanProcessor.builder(exporters.spans()).build())
                        .build();
        this.meters = meters(resource, exporters.measures());
        this.logs =
                SdkLoggerProvider.builder()
                        .setResource(resource)
                        .addLogRecordProcessor(
                                BatchLogRecordProcessor.builder(exporters.lines()).build())
                        .build();
        this.tracer = traces.get(SCOPE);
        this.measures = new Measures(meters.get(SCOPE), this::records);
    }

    /** Measures nothing of the SDK itself, whose measures carry names and keys of no list. */
    static SdkMeterProvider meters(final Resource resource, final MetricExporter to) {
        return SdkMeterProvider.builder()
                .setResource(resource)
                .setExemplarFilter(ExemplarFilter.alwaysOff())
                .registerView(
                        InstrumentSelector.builder().setName("otel.*").build(),
                        View.builder().setAggregation(Aggregation.drop()).build())
                .registerMetricReader(PeriodicMetricReader.create(to))
                .build();
    }

    /** Opens the telemetry of a service, or one that does nothing where it is off. */
    static Telemetry service(
            final String name,
            final String version,
            final Map<String, String> environment,
            final PrintStream lines,
            final Duration again) {
        return open(
                Settings.of(environment),
                lines,
                again,
                serviceResource(name, version),
                AggregationTemporalitySelector.alwaysCumulative(),
                null);
    }

    /** Opens the telemetry of a short process, or one that does nothing where it is off. */
    static Telemetry process(
            final String name,
            final String version,
            final Map<String, String> environment,
            final PrintStream lines) {
        return open(
                Settings.of(environment),
                lines,
                null,
                resource(name, version).build(),
                AggregationTemporalitySelector.deltaPreferred(),
                Traces.read(environment.get(Settings.TRACE)));
    }

    /**
     * Opens it as the settings say.
     *
     * @param again How long a silent collector is left alone, or null to ask once.
     * @param started The trace of work that has no other, or null.
     */
    static Telemetry open(
            final Settings settings,
            final PrintStream lines,
            final @Nullable Duration again,
            final Attributes resource,
            final AggregationTemporalitySelector temporality,
            final @Nullable SpanContext started) {
        if (settings.off()) {
            return new Unrecorded(lines);
        }
        final URI collector = settings.collector();
        if (collector == null) {
            lines.println(
                    "telemetry is off: "
                            + Settings.ENDPOINT
                            + " is no http or https address without a user, query and fragment");
            return new Unrecorded(lines);
        }
        final Runnable silent =
                () -> {
                    if (settings.on()) {
                        lines.println("telemetry: no collector answers at the address set");
                    }
                };
        final Watch watch = Watch.over(collector, again, silent);
        try {
            return new Recording(
                    Resource.getDefault().merge(Resource.create(resource)),
                    Exporters.otlp(collector, temporality),
                    watch,
                    started,
                    lines);
        } catch (final Throwable failure) {
            watch.end();
            throw failure;
        }
    }

    static Attributes serviceResource(final String name, final String version) {
        return resource(name, version)
                .put(AttributeKey.stringKey("service.instance.id"), UUID.randomUUID().toString())
                .build();
    }

    static AttributesBuilder resource(final String name, final String version) {
        return Attributes.builder()
                .put(AttributeKey.stringKey("service.name"), name)
                .put(AttributeKey.stringKey("service.version"), version);
    }

    /** Whether anything recorded now can still be sent. */
    boolean records() {
        return !closed.get() && watch.mayAnswer();
    }

    Watch watch() {
        return watch;
    }

    Measures measures() {
        return measures;
    }

    @Override
    public SpanStart span(final String name) {
        return records() ? new RecordedStart(this, name) : Unrecorded.NoStart.INSTANCE;
    }

    @Override
    public Span current() {
        final Place here = here();
        return here == null ? Unrecorded.NoSpan.INSTANCE : here.span();
    }

    /** The trace new work belongs to: the current span's, else the one the process came with. */
    @Nullable SpanContext trace() {
        final Place here = here();
        return here == null ? started : here.span().context();
    }

    /** Begins a span without making it current. */
    RecordedSpan begin(
            final String name,
            final SpanKind kind,
            final @Nullable SpanContext parent,
            final List<SpanContext> links) {
        final RecordedSpan.Clock clock = new RecordedSpan.Clock();
        final SpanBuilder builder =
                tracer.spanBuilder(Passing.cleaned(name))
                        .setSpanKind(kind)
                        .setStartTimestamp(clock.begun(), TimeUnit.NANOSECONDS)
                        .setParent(under(parent));
        links.forEach(builder::addLink);
        return new RecordedSpan(builder.startSpan(), clock);
    }

    static Context under(final @Nullable SpanContext trace) {
        return trace == null
                ? Context.root()
                : Context.root().with(io.opentelemetry.api.trace.Span.wrap(trace));
    }

    /** Makes a span this thread's current one until it is closed. */
    void enter(final RecordedSpan span) {
        place.set(new Place(span, false, here()));
    }

    /** What is current here, once every span closed since, on any thread, is taken off. */
    private @Nullable Place here() {
        final Place before = place.get();
        final Place here = open(before);
        if (here != before) {
            put(here);
        }
        return here;
    }

    /**
     * Leaves out each place whose span was closed, those below an open one too: a thread whose
     * spans another one closes would gather them for ever.
     */
    private static @Nullable Place open(final @Nullable Place top) {
        final Deque<Place> open = new ArrayDeque<>();
        boolean left = false;
        for (Place each = top; each != null; each = each.below()) {
            if (each.kept() || !each.span().closed()) {
                open.push(each);
            } else {
                left = true;
            }
        }
        if (!left) {
            return top;
        }
        Place below = null;
        for (final Place each : open) {
            below = new Place(each.span(), each.kept(), below);
        }
        return below;
    }

    private void put(final @Nullable Place here) {
        if (here == null) {
            place.remove();
        } else {
            place.set(here);
        }
    }

    @Override
    public Runnable carried(final Runnable work) {
        final Place here = here();
        final Place handed = here == null ? null : new Place(here.span(), true, null);
        return () -> {
            final Place before = place.get();
            put(handed);
            try {
                work.run();
            } finally {
                put(before);
            }
        };
    }

    @Override
    public HttpObserver observer() {
        return new RecordedRequests(this);
    }

    @Override
    public ClientTracer tracer() {
        return Quiet.ask(() -> RecordedCalls.tracer(this), operation -> Unrecorded.NoCall.INSTANCE);
    }

    @Override
    public ContractRoutes served(final ContractRoutes routes, final boolean trusted) {
        return Quiet.ask(() -> RecordedCalls.served(this, routes, trusted), routes);
    }

    @Override
    public DurationMeasure duration(final String name) {
        return Quiet.ask(() -> measures.duration(name), Unrecorded.NoMeasure.INSTANCE);
    }

    @Override
    public Log logger(final String name) {
        final Log printed = new Unrecorded.Printed(lines);
        return Quiet.ask(
                () -> new RecordedLog(this, logs.get(Passing.cleaned(name)), printed), printed);
    }

    /** A second call waits for the first, or a program could exit while that still sends. */
    @Override
    public void close() {
        // Every wait of an interrupted thread ends at once, and what was recorded would be lost.
        final boolean interrupted = Thread.interrupted();
        try {
            if (closed.compareAndSet(false, true)) {
                Quiet.run(() -> flush(ENDING));
                Quiet.run(watch::end);
                Quiet.run(this::leave);
                over.countDown();
            } else {
                over.await(ENDING.plus(LEAVING).toMillis(), TimeUnit.MILLISECONDS);
            }
        } catch (final InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Sends what was recorded, within a limit. It never uses the shutdown of the SDK's providers,
     * which waits for a dead collector for seconds.
     */
    void flush(final Duration within) {
        final long begun = System.nanoTime();
        if (watch.answers()) {
            // Collecting the measures runs on the thread that asks for it, so not on this one.
            bounded(
                    "end",
                    within.minusNanos(System.nanoTime() - begun),
                    () ->
                            joined(
                                    within,
                                    traces.forceFlush(),
                                    meters.forceFlush(),
                                    logs.forceFlush()));
        }
    }

    /**
     * Shuts down the exporters alone, which stops a request still waiting and closes the HTTP
     * clients. A JVM waits about 300 ms at its exit for a client's thread that is still there.
     */
    private void leave() {
        bounded(
                "leave",
                LEAVING,
                () ->
                        joined(
                                LEAVING,
                                exporters.spans().shutdown(),
                                exporters.measures().shutdown(),
                                exporters.lines().shutdown()));
    }

    private static void joined(final Duration within, final CompletableResultCode... results) {
        CompletableResultCode.ofAll(List.of(results))
                .join(within.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** Runs it on a thread of its own and waits for it no longer than the limit. */
    private static void bounded(final String name, final Duration limit, final Runnable work) {
        final Thread thread = Quiet.thread(name, () -> Quiet.run(work));
        try {
            // A join of 0 would wait for ever.
            thread.join(Math.max(1, limit.toMillis()));
        } catch (final InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
