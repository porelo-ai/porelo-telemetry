# telemetry

The library `org.fuin.porelo:porelo-telemetry`. It records the spans, measures and log lines of a Java program and
sends them to an OpenTelemetry Collector. It is no Java agent and configures nothing by itself.

- `AttributeKeys.ALL` is the list, held as constants and never read from a file.
- `Telemetry` opens it for a service or a short process; `TelemetryInMemory` keeps the same in memory for a test.
- `RecordSender` sends log records, spans and totals a program hands in and tells what became of each batch;
  `RecordKeys` holds their lists.
- It must never depend on anything of Porelo but `porelo-forge-http` and `porelo-contracts-http`, whose hooks it fills.
- No type of OpenTelemetry stands in a public signature.
- The settings and what never leaves are on [its page](../doc/telemetry.md).
- `AttributeKeysTest` holds the list to its agreed copy in the test resources, on the JVM and in a native image.
