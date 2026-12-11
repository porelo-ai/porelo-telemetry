# porelo-telemetry

The shared telemetry of Porelo's Java services: one library, `org.fuin.porelo:porelo-telemetry`, that every Java part
of Porelo uses to record its traces, metrics and logs over OpenTelemetry (W3C trace context, OTLP).

## What it is for

- **One copy for every Java service of Porelo**, so a call that crosses several of them is one trace, its durations
  and errors are measured alike, and each log line carries the trace and span it belongs to.
- **Sent only to a collector**, an OpenTelemetry Collector on the same machine by default (`http://127.0.0.1:4318`),
  or the endpoint a person configures; never to a service of its own.
- **Never a secret or a request's content**: no token, no request or answer body, no prompt, no command argument and
  no full URL leaves the process.
- **No Java agent and no automatic configuration**: the SDK is set up by hand, so it works in a native image.

## State

Nothing is built yet. porelo-ai/porelo-telemetry#1 and porelo-ai/porelo-telemetry#2 build it: this repository's Build, release and shared
rules, and the library itself.

## Who keeps it

The Porelo project keeps this repository; its issues are in this repository's GitHub Issues, on the Porelo project's
board.
