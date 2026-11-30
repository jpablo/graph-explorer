# D8 spike: tasty-query or SemanticDB for the Scala extractors

Status: done, 2026-11-29. Decision D8 of `docs/plan-notations.md`: we selected
SemanticDB. Code: `spike/d8-type-hierarchy/`.

## Question

Which data source do the Scala extractors of `gx` read: TASTy through
tasty-query, or SemanticDB? D8 asked for a comparison of three points on the
type hierarchy of `shared/`:

- the classpath setup
- the time
- the fit in the native-image `gx`

## Method

Two prototypes extract the type hierarchy of `sharedJVM`: 93 sources and 294
`.tasty` files. Both fill one model: for each type, the kind of the notation,
`sealed`, the direct parents, the self type, and the right side of an alias.
Both print the same text form, so a diff of the outputs shows each
disagreement. Both also write a DOT file in the type hierarchy notation.

- tasty-query 1.6.1 reads the class folder of `sharedJVM`, with three classpaths:
  the folder alone, the folder and the dependency jars, and those with the JDK.
- `semanticdb-shared` 4.17.4 reads the `.semanticdb` files. The sbt server
  wrote them with `set shared.jvm / semanticdbEnabled := true`. `build.sbt` did
  not change.

All times are from one MacBook. The native images use the GraalVM pin of
`scripts/build-gx.sh` (17.0.9, Java 17, `--no-fallback`).

## Results

### The two sources give the same hierarchy

Each source found 734 types. 733 types are in both, and their lines are equal
except one:

| Difference | tasty-query | SemanticDB |
|---|---|---|
| `type Label = String` in `Tree` | `java.lang.String` (it follows the alias) | `scala.Predef.String` (as written) |
| an alias in a `package object` | `state.HiddenElements` | `state.package.HiddenElements` |

Each source needs its own cleanup, and the spike found each one:

| Source | Problem | Cleanup |
|---|---|---|
| SemanticDB | It lists the companion objects that the compiler makes (109 in `shared/`), and it has no `synthetic` property. | Keep an object only when the text has its definition occurrence. |
| SemanticDB | Scala 3.7.1 writes no definition occurrence for an enum value with a backtick name (`` case `true` ``). | Apply the test above to objects only. |
| SemanticDB | A class with no self type gets itself as its self type. | Drop a self type that names the type itself. |
| TASTy | The compiler adds `scala.deriving.Mirror.*` parents to companion objects. | Drop these parents. |
| TASTy | An object has its own singleton type as its self type. | Drop the self type of an object. |

### Classpath setup

SemanticDB needs no classpath. It needs one build setting
(`semanticdbEnabled := true` in sbt, `-Xsemanticdb` for the compiler). With this
setting, a full compile of `sharedJVM` took 16 s, against 13 s without it (one
sample; the sbt 2 compile cache hid a second sample). The files take 5.2 MB,
against 2.4 MB for the TASTy files.

TASTy exists after each Scala 3 compile, but tasty-query needs a classpath:

| Classpath | Result |
|---|---|
| the TASTy folder alone | The same parents, but `sealed` is lost on all 60 sealed types, and aliases such as `scala.package.List` stay aliases. tasty-query 1.6.1 finds `sealed` through the `Child` annotation class of `scala3-library`. |
| the folder and the dependency jars | The same result as with the JDK, when the parents `java.lang.Object` and `Serializable` are removed. The view removes them in any case. |
| the folder, the jars, and the JDK | All parents resolve. The JDK comes through `jrt:/`. |

Thus `gx` must get at least `scala-library` and `scala3-library` of the
project. Only the build tool knows the exact jars, for example
`sbt export Runtime/fullClasspath`.

### Versions

A tasty-query release reads TASTy only up to the Scala version that built it.
tasty-query 1.6.1 refused TASTy from Scala 3.8.1: "This TASTy file was produced
by a more recent, forwards incompatible release." The newest release (1.10.0)
is built with Scala 3.10.0, and a Scala 3.7.1 build cannot use it. So `gx`
could read a project only when the project uses the Scala version of `gx` or an
older one. Each new Scala release needs a new tasty-query, and thus a Scala
upgrade and a new release of `gx`.

SemanticDB has a stable protobuf schema. The bindings are built with Scala
3.3.x and work in any Scala 3 build. The Scala 2 and Scala 3 compilers both
write SemanticDB, so one extractor reads both.

### Time

| | SemanticDB | tasty-query (jars, no JDK) |
|---|---|---|
| JVM: read and extract | 0.2 to 0.6 s | 0.7 to 1.2 s |
| native image: whole run, three runs | 0.03 to 0.04 s | 0.33 to 0.34 s |

The JVM times changed much from run to run. Most of the tasty-query time is
the read of the dependency jars.

### Fit in the native-image `gx`

Both prototypes built as native images with `--no-fallback`, and each gave the
output of its JVM run.

| | SemanticDB | tasty-query |
|---|---|---|
| Binary size, standalone | 16 MB | 24 MB |
| Jars to add | `semanticdb-shared` 2.3 MB, `scalapb-runtime` 3.2 MB, `protobuf-java` 1.9 MB, scalameta `io` 0.07 MB | one jar, 1.9 MB |
| Native problems | none | `jrt:/` does not exist in a native image, so the JDK classes cannot be read. The hierarchy does not need them. |

Take `semanticdb-shared` with no transitive dependencies. Its full dependency
tree adds `scala-compiler` 2.13, `jline`, and `jna`, only for its `metap` tool.
The few fields that the extractor reads can also come from a small protobuf
reader with no dependency.

### Beyond the type hierarchy

The call graph and the string diagram need the bodies of methods. tasty-query
gives typed trees. SemanticDB gives the references with no enclosing
definition, so an extractor must also parse the source to find each caller.
This spike did not test the call graph.

## Recommendation

Use SemanticDB for the type hierarchy extractor (step 6 of the plan):

- The two sources give the same hierarchy.
- SemanticDB has no version coupling between `gx` and the project, and it reads Scala 2 and Scala 3.
- It needs no classpath, so `gx` needs no build tool integration to read it.
- Its native image is smaller and about ten times faster.

The cost is one build setting in the project, about 20% more compile time, and
5 MB of files.

Decide again when the call graph notation starts. tasty-query gives typed
method bodies, and that can be worth its version coupling.
