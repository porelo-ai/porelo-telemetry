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

- **Every attribute key outside the closed list `AttributeKeys`** on what the library records of itself (the
  [named records](#sending-named-records) have lists of their own) is dropped without a word, and so is a value that is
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

## Sending named records

`RecordSender` sends log records, finished spans and totals a program hands in, and tells what the collector did with
each batch. It is apart from `Telemetry`: it reads no setting, has key lists of its own and changes nothing of what a
program records of itself.

```java
URI collector = Telemetry.address("https://collector.example.org:4318"); // null when it is refused
RecordSender sender = new RecordSender(collector, "example", "1.0", "instance-1");
SendAnswer answer =
        sender.logs(
                List.of(
                        new RecordSender.LogRecord(
                                Instant.now(), "run-ended", null, Map.of("porelo.run.outcome", "done"))),
                Duration.ofSeconds(5));
```

- `logs`, `spans` and `totals` each send one batch of one signal and take no longer than the time given. Nothing is
  queued or sent again, nobody asks beforehand whether a collector answers, and no connection or thread stays open.
- The ids and times are the caller's, so the same span sent twice is the same bytes. A total goes out as a sum that only
  grows, counted from the start given; the time it holds for is the time of sending.
- An address follows the rule of the settings: `http` or `https`, without a user, a query or a fragment.
- An id that is none, a total below zero, or one name with two units in a batch is refused with an
  `IllegalArgumentException`.

| Answer | When | May the batch be sent again |
|---|---|---|
| `Taken` | a status from 200 to 299 | no |
| `TakenInPart` | the same, and the answer names how many were refused | no |
| `NotTaken` | no connection, no answer in time, or 429, 502, 503 or 504; it holds the status, 0 without an answer, the collector's own message or what stood in the way, and the wait a 429 or 503 asks for in `Retry-After` | yes |
| `Refused` | any other status, a redirect too; it holds the status and the collector's own message | that depends on the status |

- A message is read from the first 64 KiB of the answer, freed of control characters, left with only the scheme, host
  and port of an address, and cut to 500 characters.
- Once the status and the headers are there, they decide, even if the body hangs, breaks off or the time ends; the
  message and the number refused are then taken from the part read.
- With no time left nothing is sent, and the answer is `NotTaken`.
- A good answer whose body cannot be read counts as `Taken`, since a batch answered so must not be sent again.
- A request the collector took but whose status was lost is `NotTaken`, so sending it again can double it.

`RecordKeys` holds the closed lists, and what is outside them is dropped without a word:

| Signal | Keys |
|---|---|
| Log records | `porelo.task.id`, `porelo.run.id`, `porelo.record.sequence`, `porelo.record.kind`, `porelo.project`, `process.exit.code`, `porelo.run.outcome`, `porelo.run.duration_seconds`, `porelo.run.requests`, `porelo.run.tool_calls`, `gen_ai.usage.input_tokens`, `gen_ai.usage.output_tokens` |
| Spans | `porelo.task.id`, `porelo.run.id`, `porelo.record.sequence`, `porelo.project`, `porelo.run.outcome`, `process.exit.code` |
| Totals | `porelo.project`, `porelo.run.outcome`, `gen_ai.token.type` |

A total is named `porelo.task.runs`, `porelo.task.run.time`, `porelo.task.requests`, `porelo.task.tool_calls` or
`porelo.task.tokens`; one of another name is dropped whole. A value is a text or a whole number, and any other is
dropped. A batch of which nothing is left is not sent and counts as `Taken`.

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
