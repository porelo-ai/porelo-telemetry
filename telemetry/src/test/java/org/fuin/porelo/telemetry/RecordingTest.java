package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.contracts.http.ContractException;
import org.fuin.porelo.contracts.http.TraceContext;
import org.fuin.porelo.telemetry.TelemetryInMemory.ExportedLine;
import org.fuin.porelo.telemetry.TelemetryInMemory.FinishedSpan;
import org.fuin.porelo.telemetry.TelemetryInMemory.Kind;
import org.fuin.porelo.telemetry.TelemetryInMemory.Measured;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Harm: work that stands in another's trace, or in none, so a fault is looked for elsewhere. */
class RecordingTest {

    private static final String FIRST = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

    private static final String SECOND = "00-1af7651916cd43dd8448eb211c80319c-c7ad6b7169203331-00";

    private final ByteArrayOutputStream printed = new ByteArrayOutputStream();

    private final PrintStream lines = new PrintStream(printed, true, StandardCharsets.UTF_8);

    private final TelemetryInMemory telemetry =
            TelemetryInMemory.service("service", "1", Map.of(), lines);

    @AfterEach
    void close() {
        telemetry.close();
    }

    private FinishedSpan finished(final String name) {
        return telemetry.spans().stream()
                .filter(each -> each.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no span " + name + " was closed"));
    }

    @Test
    void aSpanWithTwoLinksAndNoParentAndOneWithAParentAndALinkArriveSo() {
        telemetry.span("linked").root().link(FIRST).link(SECOND).link("none").start().close();
        telemetry.span("both").parent(FIRST).link(SECOND).start().close();

        assertThat(finished("linked").parentId()).as("the parent of the linked span").isNull();
        assertThat(finished("linked").links()).as("its links").containsExactly(FIRST, SECOND);
        assertThat(FIRST)
                .as("the parent of the other")
                .contains(finished("both").traceId())
                .contains(String.valueOf(finished("both").parentId()));
        assertThat(finished("both").links()).as("its link").containsExactly(SECOND);
    }

    @Test
    void aSpanOfTheProgramAndAnEventStandUnderTheCurrentSpan() {
        try (Span outer = telemetry.span("outer").server().start()) {
            telemetry.current().event("waited", Map.of("porelo.cache.requests", 3));
            telemetry.span("inner").start().close();
            assertThat(telemetry.current()).as("current again").isSameAs(outer);
        }
        assertThat(telemetry.current().trace()).as("the trace after the last span").isNull();

        assertThat(finished("inner").kind()).as("its kind").isEqualTo(Kind.INTERNAL);
        assertThat(finished("inner").parentId())
                .as("the span above it")
                .isEqualTo(finished("outer").spanId());
        assertThat(finished("outer").events())
                .as("what happened")
                .containsExactly(
                        new TelemetryInMemory.Happened(
                                "waited", Map.of("porelo.cache.requests", 3L)));
    }

    @Test
    void aSpanClosedOnAnotherThreadIsNoLongerCurrentWhereItStarted() throws Exception {
        final Span outer = telemetry.span("outer").start();
        final Span inner = telemetry.span("inner").start();
        Thread.ofPlatform().start(inner::close).join();

        assertThat(telemetry.current()).as("the current span").isSameAs(outer);
        inner.put("server.port", 1).close();
        outer.close();
        assertThat(finished("inner").attributes()).as("set after the end").isEmpty();
        assertThat(telemetry.spans()).as("each span once").hasSize(2);
    }

    @Test
    @Timeout(30)
    void spansClosedOnAnotherThreadAreLetGoWhileALaterOneIsOpen() throws Exception {
        final Span outer = telemetry.span("outer").start();
        final WeakReference<Span> first = new WeakReference<>(telemetry.span("chain").start());
        Span last = outer;
        for (int i = 0; i < 3; i++) {
            final Span before = i == 0 ? first.get() : last;
            last = telemetry.span("chain").start();
            Thread.ofPlatform().start(before::close).join();
        }
        telemetry.span("inner").start().close();

        assertThat(finished("inner").parentId())
                .as("the span above a new one")
                .isEqualTo(last.trace().substring(36, 52));
        assertThat(isLetGo(first)).as("the first span is let go").isTrue();
        last.close();
        assertThat(telemetry.current()).as("the current span").isSameAs(outer);
        outer.close();
    }

    private static boolean isLetGo(final WeakReference<Span> span) throws InterruptedException {
        for (int i = 0; i < 50 && span.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }
        return span.get() == null;
    }

    @Test
    void carriedWorkStandsUnderTheSpanThatHandedItOnAlsoAfterItsEnd() throws Exception {
        final Runnable carried;
        try (Span outer = telemetry.span("outer").start()) {
            outer.put("server.port", 1);
            carried = telemetry.carried(() -> telemetry.span("inner").start().close());
        }
        Thread.ofPlatform().start(carried).join();

        assertThat(finished("inner").parentId())
                .as("the span above the carried work")
                .isEqualTo(finished("outer").spanId());
    }

    @Test
    void aLineIsPrintedWholeAndExportedInPartUnderItsTrace() {
        final Log log = telemetry.logger("tasks");
        final String trace;
        try (Span span = telemetry.span("work").start()) {
            trace = span.trace();
            log.line("git said marker-value", "git failed");
        }
        log.under(trace).line("after");
        log.under(null).line("alone");

        final FinishedSpan work = finished("work");
        assertThat(telemetry.lines())
                .as("the lines exported")
                .containsExactly(
                        new ExportedLine("tasks", "git failed", work.traceId(), work.spanId()),
                        new ExportedLine("tasks", "after", work.traceId(), work.spanId()),
                        new ExportedLine("tasks", "alone", null, null));
        assertThat(printed.toString(StandardCharsets.UTF_8).lines())
                .as("the lines printed")
                .containsExactly("git said marker-value", "after", "alone");
    }

    @Test
    void aTrustedCallersTraceIsTheParentAndAnothersOnlyALink() throws Exception {
        final TraceContext sent = new TraceContext(FIRST, null);
        final var routes = Contracts.routes((call, answers) -> {});
        Contracts.ask(telemetry.served(routes, true), sent);
        Contracts.ask(telemetry.served(routes, false), sent);

        final FinishedSpan trusted = telemetry.spans().getFirst();
        final FinishedSpan other = telemetry.spans().getLast();
        assertThat(FIRST)
                .as("the caller's trace")
                .contains(trusted.traceId())
                .contains(String.valueOf(trusted.parentId()))
                .doesNotContain(other.traceId());
        assertThat(other.parentId()).as("the parent of a call not trusted").isNull();
        assertThat(other.links()).as("its link").containsExactly(FIRST);
        assertThat(other.kind()).as("its kind").isEqualTo(Kind.SERVER);
    }

    @Test
    void aRefusedCallIsMeasuredByTheErrorsName() {
        final var routes =
                telemetry.served(
                        Contracts.routes(
                                (call, answers) -> {
                                    throw new ContractException("NoSuchTask", 404, Map.of());
                                }),
                        true);
        assertThatThrownBy(() -> Contracts.ask(routes, null))
                .as("the refusal goes on")
                .isInstanceOf(ContractException.class);

        final Map<String, Object> by =
                Map.of(
                        "rpc.system", "porelo",
                        "rpc.service", "org.example.Tasks",
                        "rpc.method", "List",
                        "porelo.call.outcome", "NoSuchTask",
                        "error.type", "NoSuchTask");
        assertThat(telemetry.spans().getFirst().attributes()).as("on the span").isEqualTo(by);
        assertThat(telemetry.spans().getFirst().failed()).as("the span failed").isTrue();
        assertThat(telemetry.measures())
                .as("the measure of the call and what it is counted by")
                .hasSize(1)
                .allMatch(each -> each.name().equals(Measures.SERVED_DURATION))
                .allMatch(each -> each.attributes().equals(by));
    }

    @Test
    void anOutcomeTheAnsweringSideChoseIsTakenOnlyAsAShortWord() {
        final List<String> sent =
                List.of("NoSuchTask", "marker-value", "Token1", "a".repeat(64), "a".repeat(65));
        sent.forEach(each -> telemetry.tracer().begin(Contracts.LIST).ended(each));

        final List<String> taken =
                List.of("NoSuchTask", "_OTHER", "_OTHER", "a".repeat(64), "_OTHER");
        for (final String key : List.of("porelo.call.outcome", "error.type")) {
            assertThat(telemetry.spans())
                    .extracting(each -> each.attributes().get(key))
                    .as(key + " on the spans")
                    .containsExactlyElementsOf(taken);
            assertThat(telemetry.measures())
                    .extracting(each -> each.attributes().get(key))
                    .as(key + " on the measures")
                    .containsOnlyElementsOf(taken);
        }
    }

    @Test
    void noMeasureCarriesATask() {
        telemetry
                .duration("porelo.command.duration")
                .record(
                        Duration.ofSeconds(2),
                        Map.of("porelo.task", "t1", "porelo.command", "task list"));

        assertThat(telemetry.measures())
                .as("what was measured")
                .containsExactly(
                        new Measured(
                                "porelo.command.duration",
                                "s",
                                Map.of("porelo.command", "task list"),
                                1,
                                2.0));
    }

    @Test
    void aProcessContinuesTheTraceItWasStartedWithAndNoMalformedOne() {
        final String malformed = FIRST.replace("00-0af", "00-XYZ");
        try (TelemetryInMemory good =
                        TelemetryInMemory.process("p", "1", Map.of(Settings.TRACE, FIRST), lines);
                TelemetryInMemory bad =
                        TelemetryInMemory.process(
                                "p", "1", Map.of(Settings.TRACE, malformed), lines)) {
            good.span("first").start().close();
            bad.span("first").start().close();

            final FinishedSpan first = good.spans().getFirst();
            assertThat(FIRST)
                    .as("the trace given")
                    .contains(first.traceId())
                    .contains(String.valueOf(first.parentId()));
            assertThat(bad.spans().getFirst().parentId())
                    .as("the parent with a malformed trace")
                    .isNull();
        }
    }

    @Test
    void whereItIsOffTheSameCallsRecordNothing() {
        try (TelemetryInMemory off =
                TelemetryInMemory.service("s", "1", Map.of(Settings.DISABLED, "true"), lines)) {
            off.span("work").start().close();
            off.logger("log").line("printed");

            assertThat(off.spans()).as("spans while off").isEmpty();
            assertThat(off.lines()).as("lines exported while off").isEmpty();
        }
        assertThat(printed.toString(StandardCharsets.UTF_8).lines())
                .as("the lines printed")
                .containsExactly("printed");
    }
}
