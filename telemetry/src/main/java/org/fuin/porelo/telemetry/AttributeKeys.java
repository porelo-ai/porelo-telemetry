package org.fuin.porelo.telemetry;

import java.util.Set;

/** The closed list of the attribute keys a span, a measure or a log line may carry. */
public final class AttributeKeys {

    /** Every key that may be carried; the set cannot be changed. */
    public static final Set<String> ALL =
            Set.of(
                    "error.type",
                    "gen_ai.tool.name",
                    "host.name",
                    "http.request.body.size",
                    "http.request.method",
                    "http.request.resend_count",
                    "http.response.body.size",
                    "http.response.status_code",
                    "http.route",
                    "mcp.method.name",
                    "network.transport",
                    "porelo.action",
                    "porelo.board",
                    "porelo.cache.bytes",
                    "porelo.cache.cause",
                    "porelo.cache.file",
                    "porelo.cache.not_modified",
                    "porelo.cache.refresh",
                    "porelo.cache.requests",
                    "porelo.call.outcome",
                    "porelo.command",
                    "porelo.graphql.cost",
                    "porelo.graphql.operation",
                    "porelo.http.held_seconds",
                    "porelo.http.queued_seconds",
                    "porelo.http.retry_after_seconds",
                    "porelo.http.tries",
                    "porelo.mcp.mode",
                    "porelo.planner.branch",
                    "porelo.planner.commands",
                    "porelo.planner.items",
                    "porelo.planner.part",
                    "porelo.planner.reason",
                    "porelo.planner.view",
                    "porelo.ratelimit.remaining",
                    "porelo.repository",
                    "porelo.target",
                    "porelo.task",
                    "porelo.window.page",
                    "process.executable.name",
                    "process.exit.code",
                    "rpc.method",
                    "rpc.service",
                    "rpc.system",
                    "server.address",
                    "server.port",
                    "service.instance.id",
                    "service.name",
                    "service.version",
                    "sluice.outcome",
                    "telemetry.sdk.language",
                    "telemetry.sdk.name",
                    "telemetry.sdk.version",
                    "url.template");

    private AttributeKeys() {}
}
