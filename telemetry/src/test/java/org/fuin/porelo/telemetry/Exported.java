package org.fuin.porelo.telemetry;

import com.google.protobuf.InvalidProtocolBufferException;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.metrics.v1.Metric;
import io.opentelemetry.proto.metrics.v1.ResourceMetrics;
import io.opentelemetry.proto.resource.v1.Resource;
import io.opentelemetry.proto.trace.v1.Span;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Reads what a collector was sent. */
final class Exported {

    final List<Span> spans = new ArrayList<>();

    final List<ResourceMetrics> measures = new ArrayList<>();

    /** Every key on a resource, a scope, a span, an event, a link, a measure or a log line. */
    final Set<String> keys = new TreeSet<>();

    Exported(final Collector collector) throws InvalidProtocolBufferException {
        for (final byte[] body : collector.bodies("/v1/traces")) {
            for (final var from :
                    ExportTraceServiceRequest.parseFrom(body).getResourceSpansList()) {
                keys(from.getResource().getAttributesList());
                for (final var scope : from.getScopeSpansList()) {
                    keys(scope.getScope().getAttributesList());
                    scope.getSpansList().forEach(this::span);
                }
            }
        }
        for (final byte[] body : collector.bodies("/v1/logs")) {
            for (final var from : ExportLogsServiceRequest.parseFrom(body).getResourceLogsList()) {
                keys(from.getResource().getAttributesList());
                for (final var scope : from.getScopeLogsList()) {
                    keys(scope.getScope().getAttributesList());
                    scope.getLogRecordsList().forEach(line -> keys(line.getAttributesList()));
                }
            }
        }
        for (final byte[] body : collector.bodies("/v1/metrics")) {
            for (final var from :
                    ExportMetricsServiceRequest.parseFrom(body).getResourceMetricsList()) {
                measures.add(from);
                keys(from.getResource().getAttributesList());
                for (final var scope : from.getScopeMetricsList()) {
                    keys(scope.getScope().getAttributesList());
                    scope.getMetricsList().forEach(this::measure);
                }
            }
        }
    }

    private void span(final Span span) {
        spans.add(span);
        keys(span.getAttributesList());
        span.getEventsList().forEach(each -> keys(each.getAttributesList()));
        span.getLinksList().forEach(each -> keys(each.getAttributesList()));
    }

    private void measure(final Metric metric) {
        metric.getHistogram()
                .getDataPointsList()
                .forEach(
                        point -> {
                            keys(point.getAttributesList());
                            point.getExemplarsList()
                                    .forEach(each -> keys(each.getFilteredAttributesList()));
                        });
        metric.getSum().getDataPointsList().forEach(each -> keys(each.getAttributesList()));
        metric.getGauge().getDataPointsList().forEach(each -> keys(each.getAttributesList()));
    }

    private void keys(final List<KeyValue> attributes) {
        attributes.forEach(each -> keys.add(each.getKey()));
    }

    static Metric only(final ResourceMetrics measures) {
        return measures.getScopeMetrics(0).getMetrics(0);
    }

    /** A resource's value, or an empty text when it has no such key. */
    static String value(final Resource resource, final String key) {
        return resource.getAttributesList().stream()
                .filter(each -> each.getKey().equals(key))
                .map(each -> each.getValue().getStringValue())
                .findFirst()
                .orElse("");
    }
}
