# Porelo Telemetry

> **Just hatched.** Interfaces, formats and even the purpose may change any day. Use it only to try ideas, never to
> build on.

The shared telemetry of Porelo's Java programs, as one library.

- **One closed list of keys**: it names every attribute a span, a measure or a log line may carry.
- **Nothing is sent**: the library records nothing and opens no connection.

Asking whether a key may be carried:

```java
AttributeKeys.ALL.contains("http.route"); // true
AttributeKeys.ALL.contains("url.full");   // false
```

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

It needs Java 25 and brings only JSpecify with it.

## A short technical overview

- The list is held as constants in the class `AttributeKeys`, and a test holds it to its agreed copy.
- What holds and why is in the [decisions](decisions.md).
