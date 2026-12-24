package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.google.protobuf.ByteString;
import com.google.protobuf.CodedOutputStream;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsPartialSuccess;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceResponse;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsPartialSuccess;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse;
import io.opentelemetry.proto.collector.trace.v1.ExportTracePartialSuccess;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.logs.v1.LogRecord;
import io.opentelemetry.proto.metrics.v1.AggregationTemporality;
import io.opentelemetry.proto.metrics.v1.Metric;
import io.opentelemetry.proto.metrics.v1.NumberDataPoint;
import io.opentelemetry.proto.resource.v1.Resource;
import io.opentelemetry.proto.trace.v1.Span;
import io.opentelemetry.proto.trace.v1.Status;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Harm: a record is lost or doubled because its sender learned the wrong thing about it, a caller
 * is held up, or a value nobody listed leaves the process.
 */
@Timeout(60)
class RecordSenderTest {

    private static final String PLANTED = "marker-value";

    private static final String TRACE = "0af7651916cd43dd8448eb211c80319c";

    private static final String SPAN = "b7ad6b7169203331";

    /** 2026-01-02T03:04:05.000000006Z. */
    private static final Instant BEGUN = Instant.ofEpochSecond(1_767_323_045L, 6);

    private static final long BEGUN_NANOS = 1_767_323_045_000_000_006L;

    /** More than an answer takes on a busy machine. */
    private static final Duration LONG = Duration.ofSeconds(20);

    private static final Map<String, Object> UNLISTED =
            Map.of("porelo.task", PLANTED, "user.name", PLANTED);

    /** Each signal, as one small batch of it, and an answer that refuses some of it. */
    private enum Signal {
        LOGS(
                "/v1/logs",
                (sender, within) ->
                        sender.logs(
                                List.of(record(Map.of("porelo.record.kind", "run-ended"))), within),
                ExportLogsServiceResponse.newBuilder()
                        .setPartialSuccess(
                                ExportLogsPartialSuccess.newBuilder()
                                        .setRejectedLogRecords(3)
                                        .setErrorMessage("too old"))
                        .build()
                        .toByteArray()),
        SPANS(
                "/v1/traces",
                (sender, within) ->
                        sender.spans(List.of(span(Map.of("porelo.run.id", TRACE))), within),
                ExportTraceServiceResponse.newBuilder()
                        .setPartialSuccess(
                                ExportTracePartialSuccess.newBuilder()
                                        .setRejectedSpans(3)
                                        .setErrorMessage("too old"))
                        .build()
                        .toByteArray()),
        TOTALS(
                "/v1/metrics",
                (sender, within) ->
                        sender.totals(
                                List.of(total(7, Map.of("porelo.run.outcome", "done"))), within),
                ExportMetricsServiceResponse.newBuilder()
                        .setPartialSuccess(
                                ExportMetricsPartialSuccess.newBuilder()
                                        .setRejectedDataPoints(3)
                                        .setErrorMessage("too old"))
                        .build()
                        .toByteArray());

        private final String path;

        private final BiFunction<RecordSender, Duration, SendAnswer> batch;

        private final byte[] partly;

        Signal(
                final String path,
                final BiFunction<RecordSender, Duration, SendAnswer> batch,
                final byte[] partly) {
            this.path = path;
            this.batch = batch;
            this.partly = partly;
        }

        SendAnswer send(final URI collector, final Duration within) {
            return batch.apply(sender(collector), within);
        }
    }

    @Test
    void aBatchNotTakenArrivesWhenTheSameOneIsSentAgain() {
        try (Collector collector = new Collector()) {
            final RecordSender sender = sender(collector.address());
            final List<RecordSender.LogRecord> batch =
                    List.of(record(Map.of("porelo.record.sequence", 41)));
            collector.answers(503, Map.of(), new byte[0]);
            assertThat(sender.logs(batch, LONG))
                    .as("the answer while the collector takes nothing")
                    .isEqualTo(new SendAnswer.NotTaken(503, "", null));

            collector.answers(200, Map.of(), new byte[0]);
            assertThat(sender.logs(batch, LONG))
                    .as("the answer once it takes it")
                    .isEqualTo(new SendAnswer.Taken());
            assertThat(collector.bodies("/v1/logs"))
                    .as("the requests, the second as the first")
                    .hasSize(2)
                    .allMatch(
                            each -> new String(each, StandardCharsets.UTF_8).contains("run-ended"))
                    .satisfies(both -> assertThat(both.get(1)).isEqualTo(both.get(0)));
        }
    }

    @Test
    void aLogRecordArrivesWithExactlyWhatWasGiven() throws Exception {
        final Map<String, Object> listed =
                Map.ofEntries(
                        Map.entry("gen_ai.usage.input_tokens", 11L),
                        Map.entry("gen_ai.usage.output_tokens", 12L),
                        Map.entry("porelo.project", "example"),
                        Map.entry("porelo.record.kind", "run-numbers"),
                        Map.entry("porelo.record.sequence", 41L),
                        Map.entry("porelo.run.duration_seconds", 90L),
                        Map.entry("porelo.run.id", TRACE),
                        Map.entry("porelo.run.outcome", "failed"),
                        Map.entry("porelo.run.requests", 5L),
                        Map.entry("porelo.run.tool_calls", 6L),
                        Map.entry("porelo.task.id", "t1"),
                        Map.entry("process.exit.code", 1L));
        try (Collector collector = new Collector()) {
            assertThat(
                            sender(collector.address())
                                    .logs(
                                            List.of(
                                                    record(with(listed, UNLISTED)),
                                                    new RecordSender.LogRecord(
                                                            BEGUN, "bare", null, Map.of())),
                                            LONG))
                    .as("the answer")
                    .isEqualTo(new SendAnswer.Taken());

            assertThat(collector.requests()).as("the requests").hasSize(1);
            final var sent =
                    ExportLogsServiceRequest.parseFrom(collector.bodies("/v1/logs").getFirst())
                            .getResourceLogs(0);
            service(sent.getResource());
            final List<LogRecord> records = sent.getScopeLogs(0).getLogRecordsList();
            assertThat(records).as("the records").hasSize(2);
            final LogRecord first = records.getFirst();
            assertThat(first.getBody().getStringValue()).as("the body").isEqualTo("run-ended");
            assertThat(first.getTimeUnixNano()).as("the time").isEqualTo(BEGUN_NANOS);
            assertThat(hex(first.getTraceId())).as("the trace").isEqualTo(TRACE);
            assertThat(first.getSpanId().isEmpty()).as("whether no span is named").isTrue();
            assertThat(attributes(first.getAttributesList())).as("its keys").isEqualTo(listed);
            assertThat(records.get(1).getTraceId().isEmpty())
                    .as("whether the record without a trace has none")
                    .isTrue();
            assertThat(collector.everything()).as("every byte sent").doesNotContain(PLANTED);
        }
    }

    @Test
    void aSpanArrivesWithExactlyWhatWasGiven() throws Exception {
        final Map<String, Object> listed =
                Map.of(
                        "porelo.project",
                        "example",
                        "porelo.record.sequence",
                        41L,
                        "porelo.run.id",
                        TRACE,
                        "porelo.run.outcome",
                        "failed",
                        "porelo.task.id",
                        "t1",
                        "process.exit.code",
                        1L);
        try (Collector collector = new Collector()) {
            assertThat(
                            sender(collector.address())
                                    .spans(
                                            List.of(
                                                    span(with(listed, UNLISTED)),
                                                    new RecordSender.FinishedSpan(
                                                            "good",
                                                            TRACE,
                                                            "00000000000000ab",
                                                            BEGUN,
                                                            BEGUN,
                                                            false,
                                                            Map.of())),
                                            LONG))
                    .as("the answer")
                    .isEqualTo(new SendAnswer.Taken());

            assertThat(collector.requests()).as("the requests").hasSize(1);
            final var sent =
                    ExportTraceServiceRequest.parseFrom(collector.bodies("/v1/traces").getFirst())
                            .getResourceSpans(0);
            service(sent.getResource());
            final List<Span> spans = sent.getScopeSpans(0).getSpansList();
            assertThat(spans).as("the spans").hasSize(2);
            final Span first = spans.getFirst();
            assertThat(first.getName()).as("the name").isEqualTo("task run");
            assertThat(hex(first.getTraceId())).as("the trace").isEqualTo(TRACE);
            assertThat(hex(first.getSpanId())).as("the span's id").isEqualTo(SPAN);
            assertThat(first.getParentSpanId().isEmpty()).as("whether it has no parent").isTrue();
            assertThat(first.getStartTimeUnixNano()).as("the start").isEqualTo(BEGUN_NANOS);
            assertThat(first.getEndTimeUnixNano())
                    .as("the end")
                    .isEqualTo(BEGUN_NANOS + 90_000_000_000L);
            assertThat(attributes(first.getAttributesList())).as("its keys").isEqualTo(listed);
            assertThat(spans)
                    .as("whether each failed")
                    .extracting(each -> each.getStatus().getCode())
                    .containsExactly(
                            Status.StatusCode.STATUS_CODE_ERROR,
                            Status.StatusCode.STATUS_CODE_UNSET);
            assertThat(collector.everything()).as("every byte sent").doesNotContain(PLANTED);
        }
    }

    @Test
    void totalsArriveAsSumsThatOnlyGrowCountedFromTheirStart() throws Exception {
        final Map<String, Object> listed =
                Map.of(
                        "gen_ai.token.type", "input",
                        "porelo.project", "example",
                        "porelo.run.outcome", "done");
        final Instant before = Instant.now();
        try (Collector collector = new Collector()) {
            assertThat(
                            sender(collector.address())
                                    .totals(
                                            List.of(
                                                    total(7, with(listed, UNLISTED)),
                                                    new RecordSender.Total(
                                                            "porelo.planted",
                                                            "{run}",
                                                            1,
                                                            BEGUN,
                                                            Map.of()),
                                                    total(
                                                            8,
                                                            Map.of("gen_ai.token.type", "output"))),
                                            LONG))
                    .as("the answer")
                    .isEqualTo(new SendAnswer.Taken());

            assertThat(collector.requests()).as("the requests").hasSize(1);
            final var sent =
                    ExportMetricsServiceRequest.parseFrom(
                                    collector.bodies("/v1/metrics").getFirst())
                            .getResourceMetrics(0);
            service(sent.getResource());
            final List<Metric> measures = sent.getScopeMetrics(0).getMetricsList();
            assertThat(measures)
                    .as("the measures, one for each listed name")
                    .extracting(Metric::getName, Metric::getUnit)
                    .containsExactly(tuple("porelo.task.tokens", "{token}"));
            assertThat(measures.getFirst().getSum().getIsMonotonic())
                    .as("whether it only grows")
                    .isTrue();
            assertThat(measures.getFirst().getSum().getAggregationTemporality())
                    .as("what it counts from")
                    .isEqualTo(AggregationTemporality.AGGREGATION_TEMPORALITY_CUMULATIVE);
            final List<NumberDataPoint> points = measures.getFirst().getSum().getDataPointsList();
            assertThat(points)
                    .as("the values")
                    .extracting(NumberDataPoint::getAsInt)
                    .containsExactly(7L, 8L);
            assertThat(points)
                    .as("the start of each")
                    .extracting(NumberDataPoint::getStartTimeUnixNano)
                    .containsOnly(BEGUN_NANOS);
            assertThat(points)
                    .as("the time each holds for")
                    .allMatch(
                            each ->
                                    each.getTimeUnixNano() / 1_000_000 >= before.toEpochMilli()
                                            && each.getTimeUnixNano() / 1_000_000
                                                    <= Instant.now().toEpochMilli());
            assertThat(attributes(points.getFirst().getAttributesList()))
                    .as("its keys")
                    .isEqualTo(listed);
            assertThat(collector.everything())
                    .as("every byte sent")
                    .doesNotContain(PLANTED)
                    .doesNotContain("porelo.planted");
        }
    }

    @Test
    void theSameSpanAndTheSameTotalSentTwiceAreTheSameButForTheTimeOfSending() throws Exception {
        try (Collector collector = new Collector()) {
            for (int i = 0; i < 2; i++) {
                Signal.SPANS.send(collector.address(), LONG);
                Signal.TOTALS.send(collector.address(), LONG);
            }
            final List<byte[]> spans = collector.bodies(Signal.SPANS.path);
            assertThat(spans).as("the requests with the span").hasSize(2);
            assertThat(spans.get(1)).as("the second one's bytes").isEqualTo(spans.get(0));
            final List<byte[]> totals = collector.bodies(Signal.TOTALS.path);
            assertThat(totals).as("the requests with the total").hasSize(2);
            assertThat(untimed(totals.get(1)))
                    .as("the second one's bytes without the time of sending")
                    .isEqualTo(untimed(totals.get(0)));
        }
    }

    @Test
    void aBatchTakenInPartTellsHowManyWereRefused() {
        try (Collector collector = new Collector()) {
            for (final Signal each : Signal.values()) {
                collector.answers(200, protobuf(), each.partly);
                assertThat(each.send(collector.address(), LONG))
                        .as("%s partly refused", each)
                        .isEqualTo(new SendAnswer.TakenInPart(3));
            }
        }
    }

    /** Such a batch must not be sent again, whatever stands in the body. */
    @Test
    void aGoodAnswerWithAnUnreadableBodyCountsAsTaken() {
        try (Collector collector = new Collector()) {
            for (final String body : List.of("{\"partialSuccess\":{}}", "<html>", "\n", "ok")) {
                collector.answers(200, Map.of(), body.getBytes(StandardCharsets.UTF_8));
                assertThat(Signal.LOGS.send(collector.address(), LONG))
                        .as("the answer to 200 with '%s'", body)
                        .isEqualTo(new SendAnswer.Taken());
            }
        }
    }

    @Test
    void aCollectorThatCannotTakeItNowLeavesTheBatchToBeSentAgain() {
        try (Collector collector = new Collector()) {
            for (final Signal each : Signal.values()) {
                for (final int status : List.of(429, 502, 503, 504)) {
                    collector.answers(
                            status, Map.of(), "come back".getBytes(StandardCharsets.UTF_8));
                    assertThat(each.send(collector.address(), LONG))
                            .as("%s answered with %s", each, status)
                            .isEqualTo(new SendAnswer.NotTaken(status, "come back", null));
                }
            }
        }
    }

    @Test
    void theWaitABusyCollectorAsksForIsTold() {
        try (Collector collector = new Collector()) {
            for (final int status : List.of(429, 503)) {
                collector.answers(status, Map.of("Retry-After", "17"), new byte[0]);
                assertThat(Signal.LOGS.send(collector.address(), LONG))
                        .as("%s with a wait in seconds", status)
                        .isEqualTo(new SendAnswer.NotTaken(status, "", Duration.ofSeconds(17)));
            }
            collector.answers(
                    503, Map.of("Retry-After", at(Instant.now().plusSeconds(3600))), new byte[0]);
            assertThat(Signal.LOGS.send(collector.address(), LONG))
                    .as("503 with a time to wait for")
                    .isInstanceOfSatisfying(
                            SendAnswer.NotTaken.class,
                            each ->
                                    assertThat(each.retryAfter())
                                            .isBetween(
                                                    Duration.ofSeconds(3500),
                                                    Duration.ofSeconds(3600)));
            collector.answers(503, Map.of("Retry-After", at(BEGUN)), new byte[0]);
            assertThat(Signal.LOGS.send(collector.address(), LONG))
                    .as("503 with a time that is over")
                    .isEqualTo(new SendAnswer.NotTaken(503, "", Duration.ZERO));
            collector.answers(503, Map.of("Retry-After", "soon"), new byte[0]);
            assertThat(Signal.LOGS.send(collector.address(), LONG))
                    .as("503 with a wait that is none")
                    .isEqualTo(new SendAnswer.NotTaken(503, "", null));
        }
    }

    @Test
    void anyOtherAnswerIsARefusalWithItsStatusAndTheCollectorsWords() {
        try (Collector collector = new Collector()) {
            for (final Signal each : Signal.values()) {
                for (final int status : List.of(302, 400, 401, 404, 413, 500)) {
                    collector.answers(
                            status, Map.of(), "no such thing".getBytes(StandardCharsets.UTF_8));
                    assertThat(each.send(collector.address(), LONG))
                            .as("%s answered with %s", each, status)
                            .isEqualTo(new SendAnswer.Refused(status, "no such thing"));
                }
            }
        }
    }

    @Test
    void theMessageOfAProtobufAnswerIsReadFromIt() throws IOException {
        final ByteArrayOutputStream status = new ByteArrayOutputStream();
        final CodedOutputStream out = CodedOutputStream.newInstance(status);
        out.writeInt32(1, 16);
        out.writeString(2, "key expired");
        out.flush();
        try (Collector collector = new Collector()) {
            collector.answers(401, protobuf(), status.toByteArray());
            assertThat(Signal.LOGS.send(collector.address(), LONG))
                    .as("the answer")
                    .isEqualTo(new SendAnswer.Refused(401, "key expired"));

            // The second one reads as the start of a field that ends too early.
            for (final String text : List.of("no key", "bad key")) {
                collector.answers(401, protobuf(), text.getBytes(StandardCharsets.UTF_8));
                assertThat(Signal.LOGS.send(collector.address(), LONG))
                        .as("the answer to a text that only calls itself protobuf")
                        .isEqualTo(new SendAnswer.Refused(401, text));
            }

            final ByteArrayOutputStream wordless = new ByteArrayOutputStream();
            final CodedOutputStream details = CodedOutputStream.newInstance(wordless);
            details.writeInt32(1, 16);
            details.writeString(3, "details");
            details.flush();
            collector.answers(401, protobuf(), wordless.toByteArray());
            assertThat(Signal.LOGS.send(collector.address(), LONG))
                    .as("the answer to a protobuf status without a message")
                    .isEqualTo(new SendAnswer.Refused(401, ""));
        }
    }

    @Test
    void theCollectorsWordsHoldNoControlCharacterNoAddressAndAreCut() {
        try (Collector collector = new Collector()) {
            collector.answers(
                    400,
                    Map.of(),
                    "bad\r\nline\u001b[2J\u0000 at http://u:marker-value@example.org/p?q=marker-value"
                            .getBytes(StandardCharsets.UTF_8));
            assertThat(Signal.LOGS.send(collector.address(), LONG))
                    .as("the answer to words with control characters")
                    .isEqualTo(new SendAnswer.Refused(400, "bad line[2J at http://example.org"));

            collector.answers(400, Map.of(), "x".repeat(200_000).getBytes(StandardCharsets.UTF_8));
            assertThat(Signal.LOGS.send(collector.address(), LONG))
                    .as("the answer to a long text")
                    .isEqualTo(new SendAnswer.Refused(400, "x".repeat(500)));
        }
    }

    @Test
    void noCollectorIsAnsweredAsNotTaken() {
        final URI nobody = URI.create("http://127.0.0.1:" + Collector.freePort());
        for (final Signal each : Signal.values()) {
            assertThat(each.send(nobody, LONG))
                    .as("%s without a collector", each)
                    .isEqualTo(new SendAnswer.NotTaken(0, "no connection", null));
        }
    }

    @Test
    void aHangingCollectorHoldsUpNobodyLongerThanTheTimeGiven() throws IOException {
        try (Hanging hanging = new Hanging()) {
            final URI collector = URI.create(hanging.environment().get(Settings.ENDPOINT));
            for (final Signal each : Signal.values()) {
                final long begun = System.nanoTime();
                assertThat(each.send(collector, Duration.ofMillis(300)))
                        .as("%s to a collector that hangs", each)
                        .isEqualTo(new SendAnswer.NotTaken(0, "no answer in time", null));
                assertThat(Duration.ofNanos(System.nanoTime() - begun))
                        .as("how long %s took", each)
                        .isBetween(Duration.ofMillis(250), Duration.ofSeconds(5));
            }
        }
    }

    /** A batch the collector took must not be sent again for the sake of a lost body. */
    @Test
    void theHeadOfAnAnswerDecidesThoughItsBodyHangs() throws IOException {
        decidedByTheHead(false, Duration.ofSeconds(2));
    }

    @Test
    void theHeadOfAnAnswerDecidesThoughItsBodyBreaksOff() throws IOException {
        decidedByTheHead(true, LONG);
    }

    private static void decidedByTheHead(final boolean closes, final Duration within)
            throws IOException {
        final byte[] counted = Arrays.copyOf(Signal.LOGS.partly, 6);
        final byte[] words = "no ke".getBytes(StandardCharsets.UTF_8);
        assertThat(
                        List.of(
                                broken(200, "", new byte[0], closes, within),
                                broken(200, "", counted, closes, within),
                                broken(401, "", words, closes, within),
                                broken(503, "Retry-After: 17\r\n", words, closes, within)))
                .as("the answers to 200 without a body, 200 with a count, 401 and 503")
                .containsExactly(
                        new SendAnswer.Taken(),
                        new SendAnswer.TakenInPart(3),
                        new SendAnswer.Refused(401, "no ke"),
                        new SendAnswer.NotTaken(503, "no ke", Duration.ofSeconds(17)));
    }

    private static SendAnswer broken(
            final int status,
            final String headers,
            final byte[] start,
            final boolean closes,
            final Duration within)
            throws IOException {
        try (BreakingOff collector = new BreakingOff(status, headers, start, closes)) {
            return Signal.LOGS.send(collector.address(), within);
        }
    }

    @Test
    void withNoTimeLeftNothingIsSent() throws Exception {
        try (BreakingOff collector = new BreakingOff(200, "", new byte[0], true)) {
            for (int i = 0; i < 50; i++) {
                assertThat(Signal.LOGS.send(collector.address(), Duration.ZERO))
                        .as("the answer")
                        .isEqualTo(new SendAnswer.NotTaken(0, "no answer in time", null));
            }
            Thread.sleep(300);
            assertThat(collector.connections()).as("the connections made").isZero();
        }
    }

    @Test
    void aTotalsUnitLosesWhatMayNotLeave() {
        try (Collector collector = new Collector()) {
            sender(collector.address())
                    .totals(
                            List.of(
                                    new RecordSender.Total(
                                            "porelo.task.runs",
                                            "http://u:marker-value@example.org/marker-value",
                                            1,
                                            BEGUN,
                                            Map.of())),
                            LONG);
            assertThat(collector.everything())
                    .as("every byte sent")
                    .contains("porelo.task.runs")
                    .doesNotContain(PLANTED);
        }
    }

    @Test
    void aNameWithTwoUnitsInOneBatchIsRefused() {
        try (Collector collector = new Collector()) {
            assertThatThrownBy(
                            () ->
                                    sender(collector.address())
                                            .totals(
                                                    List.of(
                                                            total(1, Map.of()),
                                                            new RecordSender.Total(
                                                                    "porelo.task.tokens",
                                                                    "1",
                                                                    1,
                                                                    BEGUN,
                                                                    Map.of())),
                                                    LONG))
                    .as("a batch that names one total in two units")
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("porelo.task.tokens");
            assertThat(collector.requests()).as("what was sent").isEmpty();
        }
    }

    @Test
    void anInterruptedCallerIsAnsweredAtOnceAndStaysInterrupted() throws IOException {
        try (Hanging hanging = new Hanging()) {
            Thread.currentThread().interrupt();
            final SendAnswer answer =
                    Signal.LOGS.send(
                            URI.create(hanging.environment().get(Settings.ENDPOINT)), LONG);
            assertThat(Thread.interrupted()).as("whether it is still interrupted").isTrue();
            assertThat(answer)
                    .as("the answer")
                    .isEqualTo(new SendAnswer.NotTaken(0, "interrupted", null));
        }
    }

    @Test
    void aBatchWithNothingListedIsNotSent() {
        try (Collector collector = new Collector()) {
            final RecordSender sender = sender(collector.address());
            assertThat(sender.logs(List.of(), LONG))
                    .as("the answer to an empty batch")
                    .isEqualTo(new SendAnswer.Taken());
            assertThat(
                            sender.totals(
                                    List.of(
                                            new RecordSender.Total(
                                                    "porelo.planted", "1", 1, BEGUN, Map.of())),
                                    LONG))
                    .as("the answer to a batch of a name nobody listed")
                    .isEqualTo(new SendAnswer.Taken());
            assertThat(collector.requests()).as("what was sent").isEmpty();
        }
    }

    /** A program sends again and again; threads left behind would gather in it. */
    @Test
    void noThreadIsLeftBehind() throws Exception {
        try (Collector collector = new Collector()) {
            final List<Thread> before = clients();
            for (int i = 0; i < 5; i++) {
                assertThat(Signal.LOGS.send(collector.address(), LONG))
                        .as("the answer")
                        .isEqualTo(new SendAnswer.Taken());
            }
            assertThat(collector.requests()).as("what was sent").hasSize(5);
            noneBut(before, "a batch was taken");
        }
        try (Hanging hanging = new Hanging()) {
            final URI collector = URI.create(hanging.environment().get(Settings.ENDPOINT));
            final List<Thread> before = clients();
            assertThat(Signal.LOGS.send(collector, Duration.ofMillis(300)))
                    .as("the answer of a collector that hangs")
                    .isEqualTo(new SendAnswer.NotTaken(0, "no answer in time", null));
            noneBut(before, "the time ended");

            Thread.currentThread().interrupt();
            final SendAnswer answer = Signal.LOGS.send(collector, LONG);
            assertThat(Thread.interrupted()).as("whether it is still interrupted").isTrue();
            assertThat(answer)
                    .as("the answer to an interrupted caller")
                    .isEqualTo(new SendAnswer.NotTaken(0, "interrupted", null));
            noneBut(before, "the caller was interrupted");
        }
    }

    private static void noneBut(final List<Thread> before, final String after)
            throws InterruptedException {
        for (int i = 0; i < 100 && !before.containsAll(clients()); i++) {
            Thread.sleep(50);
        }
        assertThat(clients())
                .as("the HTTP clients' threads left after %s", after)
                .isSubsetOf(before);
    }

    @Test
    void anAddressIsCheckedAsTheSettingsCheckTheirs() {
        assertThat(Telemetry.address("https://collector.example.org:4318/otlp/"))
                .as("a usable address")
                .hasToString("https://collector.example.org:4318/otlp");
        for (final String refused :
                List.of(
                        "http://marker-value@example.org",
                        "http://example.org?q=marker-value",
                        "http://example.org#marker-value",
                        "ftp://example.org/marker-value",
                        "marker-value",
                        "")) {
            assertThat(Telemetry.address(refused)).as("the address '%s'", refused).isNull();
            assertThatThrownBy(() -> sender(URI.create(refused)))
                    .as("a sender for '%s'", refused)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining(PLANTED);
        }
    }

    @Test
    void anIdThatIsNoneIsRefusedInsteadOfSentAsZeros() {
        assertThatThrownBy(() -> new RecordSender.LogRecord(BEGUN, "b", "abc", Map.of()))
                .as("a record with a trace that is none")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new RecordSender.FinishedSpan(
                                        "n", TRACE, "0".repeat(16), BEGUN, BEGUN, false, Map.of()))
                .as("a span with an id of zeros")
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static RecordSender sender(final URI collector) {
        return new RecordSender(collector, "porelo", "1.2", "instance-1");
    }

    private static RecordSender.LogRecord record(final Map<String, ?> attributes) {
        return new RecordSender.LogRecord(BEGUN, "run-ended", TRACE, attributes);
    }

    private static RecordSender.FinishedSpan span(final Map<String, ?> attributes) {
        return new RecordSender.FinishedSpan(
                "task run", TRACE, SPAN, BEGUN, BEGUN.plusSeconds(90), true, attributes);
    }

    private static RecordSender.Total total(final long value, final Map<String, ?> attributes) {
        return new RecordSender.Total("porelo.task.tokens", "{token}", value, BEGUN, attributes);
    }

    private static Map<String, Object> with(
            final Map<String, Object> listed, final Map<String, Object> more) {
        final Map<String, Object> all = new TreeMap<>(listed);
        all.putAll(more);
        return all;
    }

    private static void service(final Resource resource) {
        assertThat(Exported.value(resource, "service.name")).as("the service").isEqualTo("porelo");
        assertThat(Exported.value(resource, "service.version")).as("its version").isEqualTo("1.2");
        assertThat(Exported.value(resource, "service.instance.id"))
                .as("its instance")
                .isEqualTo("instance-1");
    }

    private static Map<String, Object> attributes(final List<KeyValue> sent) {
        final Map<String, Object> found = new TreeMap<>();
        sent.forEach(
                each ->
                        found.put(
                                each.getKey(),
                                each.getValue().hasIntValue()
                                        ? (Object) each.getValue().getIntValue()
                                        : each.getValue().getStringValue()));
        return found;
    }

    /** A request with one total, without the time it was sent. */
    private static ByteString untimed(final byte[] body) throws IOException {
        final var request = ExportMetricsServiceRequest.parseFrom(body).toBuilder();
        request.getResourceMetricsBuilder(0)
                .getScopeMetricsBuilder(0)
                .getMetricsBuilder(0)
                .getSumBuilder()
                .getDataPointsBuilder(0)
                .clearTimeUnixNano();
        return request.build().toByteString();
    }

    private static Map<String, String> protobuf() {
        return Map.of("Content-Type", "application/x-protobuf");
    }

    private static String hex(final ByteString bytes) {
        return HexFormat.of().formatHex(bytes.toByteArray());
    }

    private static String at(final Instant time) {
        return DateTimeFormatter.RFC_1123_DATE_TIME.format(time.atZone(ZoneOffset.UTC));
    }

    private static List<Thread> clients() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(each -> each.getName().startsWith("HttpClient-"))
                .toList();
    }
}
