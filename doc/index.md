# Porelo Telemetry

> **Just hatched.** Interfaces, formats and even the purpose may change any day. Use it only to try ideas, never to
> build on.

The shared telemetry of Porelo's Java programs, as one library.

- **Closed lists of keys**: they name every attribute a span, a measure or a log line may carry.
- **Sent only to a collector**: the one on the same machine, or the one a person sets. With none running, nothing is
  sent.
- **Never in the way**: no failure reaches the program, and its end takes 500 ms at most.

A command that records its work:

```java
try (Telemetry telemetry = Telemetry.process("example", "1.0", System.getenv());
        Span span = telemetry.span("task list").start()) {
    span.put("porelo.command", "task list");
    telemetry.logger("tasks").line("3 tasks found");
}
```

In detail: [each setting, what is recorded and what never leaves](telemetry.md).

## How to install it

The library is a Maven dependency. No release is published; each change of the code on the main branch publishes
`0.1.0-SNAPSHOT` to Maven Central's snapshot repository, which a build names itself:

```xml
<repository>
    <id>central-snapshots</id>
    <url>https://central.sonatype.com/repository/maven-snapshots/</url>
    <releases><enabled>false</enabled></releases>
    <snapshots><enabled>true</enabled></snapshots>
</repository>
```

```xml
<dependency>
    <groupId>org.fuin.porelo</groupId>
    <artifactId>porelo-telemetry</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

It needs Java 25. It brings the OpenTelemetry SDK, JSpecify, `porelo-forge-http` and `porelo-contracts-http` with it.

## A short technical overview

- The OpenTelemetry SDK is set up by hand and sends with the JDK's own HTTP client; none of its types stands in a
  public signature.
- The lists are held as constants in the classes `AttributeKeys` and `RecordKeys`, and tests hold them to their agreed
  copies.
- What holds and why is in the [decisions](decisions.md).
