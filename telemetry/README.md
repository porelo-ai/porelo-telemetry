# telemetry

The library `org.fuin.porelo:porelo-telemetry`. It holds the closed list of the attribute keys a span, a measure or a
log line may carry; it records and sends nothing.

- `AttributeKeys.ALL` is the list, held as constants and never read from a file.
- It must never depend on anything of Porelo; at run time it brings only JSpecify.
- `AttributeKeysTest` holds the list to its agreed copy in the test resources, on the JVM and in a native image.
