# porelo-telemetry

<img src="doc/images/crazy-chicken.svg" width="350" alt="Crazy chicken - just hatched">

> **Crazy chicken - just hatched.** Interfaces, formats and even the purpose may change any day. Use it only to try ideas, never to build on.

`porelo-telemetry` is the shared telemetry of Porelo's Java programs, one library. It records spans,
measures and log lines, sends them to an OpenTelemetry Collector while one answers, and lets only the attribute keys of a
closed list pass.

**The documentation:** [what the library is, with an example, and how to install it](doc/index.md),
[each setting and what never leaves](doc/telemetry.md), and
[the decisions](doc/decisions.md).

## Building

The library is one module, [telemetry](telemetry/README.md). It needs JDK 25:

```
./mvnw -B -s settings.xml verify
```

How a change is proposed is in [CONTRIBUTING](CONTRIBUTING.md).

## License

LGPL-3.0-or-later, see [LICENSE](LICENSE).
