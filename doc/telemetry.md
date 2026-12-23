# Telemetry of a Java program

What a program built on the library records, where it goes, what never leaves the process, and each setting.

## Settings

A program hands its environment to `Telemetry.service` or `Telemetry.process`. These variables are read, and no other:

| Variable | What it does | When it is not set |
|---|---|---|
| `OTEL_SDK_DISABLED` | `true` switches telemetry off; `false` says it is wanted, so a collector that does not answer is mentioned | on exactly while a collector answers |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | the collector's address, `http` or `https`, for OTLP over HTTP with protobuf | `http://127.0.0.1:4318` |
| `TRACEPARENT` | the trace a short process continues; a malformed one counts as none, and a service does not read it | each first span opens a trace |

- `/v1/traces`, `/v1/metrics` and `/v1/logs` are put behind the address.
- An address with a user, a query or a fragment is refused with one line, and telemetry stays off.
- `Telemetry.collector` tells the address used, or none when telemetry is off or the address is refused; a program that
  starts others asks it before it hands the address on.
- No header can be set, so a collector that asks for a key cannot be used directly.
- A proxy set for the JVM is not used.

## On a machine several people share

**While no collector runs, another account of the same machine can listen on `127.0.0.1:4318` and receive the traces.**
The library does not check whose program answers there. `OTEL_SDK_DISABLED=true`, or an address of one's own in
`OTEL_EXPORTER_OTLP_ENDPOINT`, avoids it.

## When it is on

| | Service | Short process |
|---|---|---|
| Looks for a collector | at the start, then every 60 seconds | once, at the start |
| Measures | running totals, with a `service.instance.id` made anew at each start | the amounts it added, without that key |

- The look takes 200 ms at most and runs beside the program's own work.
- While no collector answers, nothing is recorded or sent. If one was asked for by either variable, one line on the
  stream of the log lines says so once per start; otherwise nothing is said.
- Whether a collector answers means that its port takes a connection.
- Log lines are printed in every case. Nothing is ever written to standard output unless the program names it as the
  stream for its lines.

## What is recorded

- **Spans** of calls served and made between Porelo's parts, of HTTP requests, and of the program's own work.
- **Measures** of the durations of these, of the bytes of a request and its answer, of tries after the first, and of what
  a rate limit leaves.
- **Log lines**, with the trace they were written in.

A call between Porelo's parts carries `rpc.system` (`porelo`), `rpc.service`, `rpc.method` and `porelo.call.outcome`,
which is `ok` or the error's name. An answer that is an error of the contract counts as a failed call too.

## What never leaves

- **Every attribute key outside the closed list `AttributeKeys`** is dropped without a word, and so is a value that is
  neither a text nor a whole number.
- **`porelo.task` on a measure** is dropped; it stands on spans alone.
- **A full address**: of one written with its scheme, as `scheme://...`, only the scheme, host and port are left, in
  names, values and log lines. With an `@` behind the host the host goes too, since a password may hold a slash. An
  address without `scheme://`, such as `user@host/path`, is not recognized and passes as it is.
- **An error's text**: only a name is kept. A text with a space or other punctuation becomes `_OTHER`.
- **What the answering side of a call made up**: the outcome of a call this program makes is taken only as a word of at
  most 64 letters, without digits or signs. Anything else becomes `_OTHER`.
- **`tracestate`** of a caller. A link carries the trace alone.
- **The part of a log line that repeats another's words**, when the program passes the line in two parts.
- **An unusual HTTP method** becomes `_OTHER`.

The library cannot recognize a secret in a permitted value, in a span's name or in a line the program calls its own.
A program gives fixed words there.

## The end

`close()` sends what is left and takes 500 ms at most, whatever the collector does:

1. Up to 450 ms for spans, measures and log lines together, the wait for the first look at the collector
   included.
2. Up to 50 ms to stop a request still waiting and to close the connections. Without this a JVM that sent something waits
   about 300 ms more at its exit.

Where no collector answered, the end sends nothing. What a collector did not take in this time is lost. A second
`close()` waits for the first within the same 500 ms, and an interrupted thread sends what is left all the same. No
thread of the library keeps a process alive, and no failure inside it reaches the program.

An HTTP request is recorded when it is closed: a caller that never closes it loses its span and its measures.

## In a native image

The library needs no setting and no metadata of its own. Measured with a small program on x86-64 that records one span, one
log line and one measure:

| | Without the library | With it |
|---|---|---|
| Size of the executable | 5.1 MB | 26.9 MB |
| Start to its first line, on a quiet machine | 1.9 ms | 2.9 ms, or 3.4 ms with a collector that answers |
| Start to its first line, on a busy machine | 2.6 ms | 7.5 ms |

## In a test

`TelemetryInMemory` records as the real one does, asks no collector and sends nothing:

```java
try (TelemetryInMemory telemetry =
        TelemetryInMemory.service("example", "1", Map.of(), System.err)) {
    telemetry.span("refresh").start().close();
    telemetry.spans();    // one FinishedSpan named "refresh"
    telemetry.measures(); // what was measured, by its attributes
    telemetry.lines();    // the exported part of each log line
}
```

It reads its settings from the environment given, never from the process's own.
