package org.jpablo.graphexplorer.gxcore.extract

import java.io.File
import java.nio.file.Path

/** The SemanticDB that Scala 3.7.1 wrote for the fixture sources (`semanticdb-fixture/src`). Its README tells how to
  * make it again.
  */
object SemanticDbFixture:

  /** The nearest folder with `build.sbt`, from the working folder of the test. */
  lazy val repoRoot: Path =
    Iterator
      .iterate(File(sys.props("user.dir")).getCanonicalFile)(_.getParentFile)
      .takeWhile(_ != null)
      .find(d => File(d, "build.sbt").isFile)
      .getOrElse(sys.error("repo root (build.sbt) not found"))
      .toPath

  /** The folder that holds `META-INF/semanticdb`, as sbt writes it. */
  lazy val metaDir: Path = repoRoot.resolve("gx-core/jvm/src/test/resources/semanticdb-fixture/meta")
