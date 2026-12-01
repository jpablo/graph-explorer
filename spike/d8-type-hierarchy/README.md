# D8 spike: the type hierarchy from TASTy and from SemanticDB

Temporary. This folder answers decision D8 of `docs/plan-notations.md`. Delete it
when the type hierarchy extractor of `gx` exists. The results are in
`docs/research/d8-tasty-query-vs-semanticdb.md`.

Two prototypes extract the type hierarchy of `sharedJVM`. Both fill the model in
`common/Model.scala`, so a diff of their text outputs shows where the data
sources disagree. Both can also write a DOT file in the type hierarchy notation.

| Folder | Reads | Library |
|---|---|---|
| `tasty/` | the `.tasty` files and a classpath | tasty-query 1.6.1 |
| `semanticdb/` | the `.semanticdb` files | `semanticdb-shared` 4.17.4 with no transitive dependencies, and `scalapb-runtime` |
| `views/` | | the DOT view of `org.jpablo.graphexplorer.viewer.models` from each prototype |

## Run it

1. Compile `sharedJVM`. The `.tasty` files are in `target/out/jvm/scala-3.7.1/shared/classes`.
2. Write the classpath of `sharedJVM` to `target/native-image-classpath.txt`:

   ```bash
   sbt --client sharedJVM/nativeImageClasspath
   ```

3. Remove the `shared` jar from that list, so that the prototype does not read the types two times. Put the result in `deps.txt`.
4. Run the tasty prototype:

   ```bash
   scala-cli run tasty common --main-class d8.TastyMain -- --classes target/out/jvm/scala-3.7.1/shared/classes --classpath deps.txt --text tasty.txt
   ```

5. Write SemanticDB for `sharedJVM` in the sbt server only. This does not change `build.sbt`:

   ```bash
   sbt --client "set shared.jvm / semanticdbEnabled := true; sharedJVM/compile"
   ```

6. Run the SemanticDB prototype on the `meta` folder:

   ```bash
   scala-cli run semanticdb common --main-class d8.SemanticdbMain -- --meta target/out/jvm/scala-3.7.1/shared/meta --text semanticdb.txt
   ```

7. Run `sbt --client reload` to remove the `set`.

Add `--dot <file> --scope <package>` to write a DOT view. Add `--jdk` to the tasty
prototype to read the JDK classes through `jrt:/` (JVM only).

To build a native image, use the GraalVM pin of `scripts/build-gx.sh`:

```bash
scala-cli --power package semanticdb common --main-class d8.SemanticdbMain --native-image \
  --graalvm-java-version 17 --graalvm-version 17.0.9 --graalvm-args --no-fallback -o sdb-native
```
