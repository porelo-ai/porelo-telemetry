# Decisions

| Area | Decision |
|---|---|
| Keys | [A closed list names what may be carried](#a-closed-list-names-what-may-be-carried) |
| Library | [The library depends on nothing of Porelo](#the-library-depends-on-nothing-of-porelo) |
| Build | [The library is tested in a native image](#the-library-is-tested-in-a-native-image) |

## A closed list names what may be carried

A list of what is forbidden misses the next secret; a list of what is allowed does not. So the keys are named one by
one, in the code rather than in a file, where nothing can change them once the library is built. A test holds the list
to its agreed copy and names each key that only one of the two holds.

## The library depends on nothing of Porelo

Any Java program of Porelo may use the library, so a dependency back on one of them would form a circle. The build
refuses every Porelo artifact among its dependencies.

## The library is tested in a native image

Programs of Porelo are native executables, where code that works on the JVM can fail. So the Build runs a test of the
library in a native image too, with no metadata but the library's own.
