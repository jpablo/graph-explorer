# SemanticDB test fixture

The SemanticDB that Scala 3.7.1 writes for the sources in `src/`. The tests of the
SemanticDB reader and the type hierarchy extractor (`gxcore/extract`) read `meta/`, and
`gx extract` tests in `gx-cli` copy it. sbt does not compile `src/`: it is a test resource.

The sources hold one case of each fact that the extractor reads or drops:

| Case | Where |
|---|---|
| a sealed trait, a case class, a case object, an abstract class, a class with two parents | `Shapes.scala` |
| a trait with a self type | `Drawing` |
| an object with a parent, and an object with no parent | `Origin`, `Registry` |
| a parent outside the project | `Task extends Runnable` |
| an enum with value cases, backtick names, a case with fields, and `derives` | `Answer` |
| a top-level alias and an opaque type | `Area`, `Id` |
| a given object, an alias given, and a `using` parameter (not an instance) | `Show` |
| a parent in a different package, an explicit companion object, an inner class, and a simple name that two packages have | `Solids.scala` |
| an alias in a package object | `package.scala` |

To make `meta/` again, for example after a change of the sources or of the Scala version:

```bash
gx-core/jvm/src/test/resources/semanticdb-fixture/regenerate.sh
```

The script needs `scala-cli`. Set `SCALA_VERSION` for a different compiler.
