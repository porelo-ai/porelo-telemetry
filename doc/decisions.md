# Decisions

| Area | Decision |
|---|---|
| Keys | [A closed list names what may be carried](#a-closed-list-names-what-may-be-carried) |
| Library | [The library depends on two hooks of Porelo alone](#the-library-depends-on-two-hooks-of-porelo-alone) |
| End | [The end is bounded and never the SDK's shutdown](#the-end-is-bounded-and-never-the-sdks-shutdown) |
| Collector | [Whose collector answers is not checked](#whose-collector-answers-is-not-checked) |
| Records | [The exporters write a batch and the library sends it](#the-exporters-write-a-batch-and-the-library-sends-it) |
| Build | [The library is tested in a native image](#the-library-is-tested-in-a-native-image) |

## A closed list names what may be carried

A list of what is forbidden misses the next secret; a list of what is allowed does not. So the keys are named one by
one, in the code rather than in a file, where nothing can change them once the library is built. A test holds the list
to its agreed copy and names each key that only one of the two holds.

## The library depends on two hooks of Porelo alone

Any Java program of Porelo may use the library, so a dependency back on one of them would form a circle. It fills the
hooks of `porelo-forge-http` and `porelo-contracts-http`, which know nothing of it. The build refuses every other Porelo
artifact among its dependencies but `porelo-contracts-base`, which the second one needs.

## The end is bounded and never the SDK's shutdown

The shutdown of the SDK's providers waits for seconds for a collector that is gone. So the end is one flush with a limit,
on a thread of its own. After it the three exporters alone are shut down, within a limit too: that closes the HTTP
clients, whose threads otherwise hold up the exit of a JVM.

## Whose collector answers is not checked

With nothing set, the library sends to `127.0.0.1:4318`. While no collector runs, another account of the machine can
listen there and receive the traces: names, durations and the values of the listed keys. A person avoids it by switching
telemetry off or by setting another address; the [page on telemetry](telemetry.md) says so. The address is chosen in one
place of the library, where a check of the listening program's owner would go.

## The exporters write a batch and the library sends it

A sender of named records must know how many of a batch were refused and how long to wait. The exporters of
OpenTelemetry drop the body of a good answer, and the answer their HTTP sender may give them has no headers. That sender
can be replaced through their public API, so the exporters write the request as for the library's own telemetry, and the
library sends it with the JDK's HTTP client and reads its status, its headers and the first 64 KiB of its body. It uses
a client for each batch: that costs a connection each time and leaves nothing to close.

## The library is tested in a native image

Programs of Porelo are native executables, where code that works on the JVM can fail. So the Build runs a test of the
library in a native image too, with no metadata but the library's own.
