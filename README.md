# porelo-telemetry

<img src="doc/images/crazy-chicken.svg" width="350" alt="Crazy chicken - just hatched">

> **Crazy chicken - just hatched.** Interfaces, formats and even the purpose may change any day. Use it only to try ideas, never to build on.

`porelo-telemetry` is the shared telemetry of Porelo's Java programs, one library. It holds the closed list of the
attribute keys a span, a measure or a log line may carry; it records and sends nothing.

**The documentation:** [what the library is, with an example, and how to install it](doc/index.md), and
[the decisions](doc/decisions.md).

## Building

The library is one module, [telemetry](telemetry/README.md). It needs JDK 25:

```
./mvnw -B -s settings.xml verify
```

How a change is proposed is in [CONTRIBUTING](CONTRIBUTING.md).

## License

LGPL-3.0-or-later, see [LICENSE](LICENSE).
