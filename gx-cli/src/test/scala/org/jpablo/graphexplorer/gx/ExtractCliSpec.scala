package org.jpablo.graphexplorer.gx

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.fs.GxHome

import java.io.File
import java.nio.file.{Files, Path}

/** `gx extract` (step 6 of `docs/plan-notations.md`): an extracted diagram is a DOT file that the library marks
  * locked, and each run writes it again (ADR 0006). The file keeps the parameters of the run.
  *
  * The SemanticDB data is the fixture of gx-core (`semanticdb-fixture`). Each test copies it into a temporary
  * folder.
  */
class ExtractCliSpec extends FunSuite:

  private val tmp = FunFixture[Path](
    setup = _ =>
      val dir = Files.createTempDirectory("gx-extract").toRealPath()
      copyTree(fixtureMeta, dir.resolve("meta"))
      dir,
    teardown = TestRun.deleteTree
  )

  private lazy val fixtureMeta: Path =
    Iterator
      .iterate(File(sys.props("user.dir")).getCanonicalFile)(_.getParentFile)
      .takeWhile(_ != null)
      .find(d => File(d, "build.sbt").isFile)
      .getOrElse(sys.error("repo root (build.sbt) not found"))
      .toPath
      .resolve("gx-core/jvm/src/test/resources/semanticdb-fixture/meta")

  private def copyTree(from: Path, to: Path): Unit =
    Files.walk(from).forEach: p =>
      val target = to.resolve(from.relativize(p).toString)
      if Files.isDirectory(p) then Files.createDirectories(target) else Files.copy(p, target)

  private type Run = TestRun
  private val Run   = TestRun

  private val First = Vector("--notation", "type-hierarchy", "--semanticdb", "meta", "--package", "fixture.shapes")

  private def extract(dir: Path, file: String, more: String*): Run =
    val r = Run(dir)
    assertEquals(r((("extract" +: file +: First) ++ more)*), ExitCode.Ok, r.stderr)
    r

  tmp.test("extract makes a DOT file with the notation and its parameters, and the library locks it") { dir =>
    val r    = extract(dir, "types.dot")
    val file = dir.resolve("types.dot")
    val text = Files.readString(file)
    assert(text.contains("notation=\"type-hierarchy\""), text)
    assert(text.contains("gx_extract=\"type-hierarchy\""), text)
    assert(text.contains("gx_semanticdb=\"meta\""), text)
    assert(text.contains("gx_package=\"fixture.shapes\""), text)
    assert(text.contains("\"fixture.shapes.Shape\" [label=\"Shape\" kind=\"trait\" sealed=\"true\"]"), text)
    assertEquals(r.entry(file).map(_.metadata.locked), Some(true))
    assert(r.stdout.startsWith(file.toString), r.stdout)
  }

  tmp.test("a later run takes the parameters from the file, and writes nothing when the data is the same") { dir =>
    extract(dir, "types.dot")
    val file   = dir.resolve("types.dot")
    val before = Files.readString(file)
    val r      = Run(dir)
    assertEquals(r("extract", "types.dot"), ExitCode.Ok, r.stderr)
    assertEquals(Files.readString(file), before)
    assert(r.stdout.contains("unchanged"), r.stdout)
    assertEquals(r.entry(file).map(_.metadata.locked), Some(true))
  }

  tmp.test("a later run writes the locked file again, and a flag replaces the parameter in the file") { dir =>
    extract(dir, "types.dot")
    val file = dir.resolve("types.dot")
    val r    = Run(dir)
    assertEquals(r("extract", "types.dot", "--package", "fixture.solids"), ExitCode.Ok, r.stderr)
    val text = Files.readString(file)
    assert(text.contains("gx_package=\"fixture.solids\""), text)
    assert(text.contains("fixture.solids.Cube"), text)
    assert(!text.contains("\"fixture.shapes.Circle\""), text)
    assertEquals(r.entry(file).map(_.metadata.locked), Some(true))
  }

  tmp.test("an empty --focus or --package removes the parameter from the file") { dir =>
    extract(dir, "types.dot", "--focus", "Shape")
    val file = dir.resolve("types.dot")
    assert(Files.readString(file).contains("gx_focus"), Files.readString(file))
    val r = Run(dir)
    assertEquals(r("extract", "types.dot", "--focus", ""), ExitCode.Ok, r.stderr)
    assert(!Files.readString(file).contains("gx_focus"), Files.readString(file))
    val r2 = Run(dir)
    assertEquals(r2("extract", "types.dot", "--package", ""), ExitCode.Ok, r2.stderr)
    assert(!Files.readString(file).contains("gx_package"), Files.readString(file))
  }

  tmp.test("extract reads the library entry before it writes the file") { dir =>
    extract(dir, "types.dot")
    val file   = dir.resolve("types.dot")
    val before = Files.readString(file)
    // The library entry of the file can no longer be read.
    Files.walk(GxHome.metadataDir(dir.resolve("gx-home"))).filter(_.toString.endsWith(".json")).forEach(Files.writeString(_, "{"))
    val r = Run(dir)
    assertNotEquals(r("extract", "types.dot", "--package", "fixture.solids"), ExitCode.Ok)
    assertEquals(Files.readString(file), before, "gx wrote the file, and then it could not lock it")
  }

  tmp.test("a run locks the file again after a person unlocked it") { dir =>
    extract(dir, "types.dot")
    val file = dir.resolve("types.dot")
    assertEquals(Run(dir)("unlock", "types.dot"), ExitCode.Ok)
    val r = Run(dir)
    assertEquals(r("extract", "types.dot"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(file).map(_.metadata.locked), Some(true))
  }

  tmp.test("a change command refuses the extracted file, because it is locked") { dir =>
    extract(dir, "types.dot")
    val file   = dir.resolve("types.dot")
    val before = Files.readString(file)
    val r      = Run(dir)
    assertEquals(r("set", "types.dot", "fixture.shapes.Shape", "color=red"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("locked"), r.stderr)
    assertEquals(Files.readString(file), before)
  }

  tmp.test("extract refuses a file that it did not make, and the file stays") { dir =>
    val file = dir.resolve("arch.dot")
    Files.writeString(file, "digraph G { a -> b }\n")
    val r = Run(dir)
    assertEquals(r(("extract" +: "arch.dot" +: First)*), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("gx_extract"), r.stderr)
    assertEquals(Files.readString(file), "digraph G { a -> b }\n")
    assertEquals(r.entry(file), None)
  }

  tmp.test("a new file needs the notation and the SemanticDB folder") { dir =>
    val r = Run(dir)
    assertEquals(r("extract", "new.dot"), ExitCode.Usage)
    assert(r.stderr.contains("--notation") && r.stderr.contains("--semanticdb"), r.stderr)
    assert(!Files.exists(dir.resolve("new.dot")))
  }

  tmp.test("an unknown notation is a usage error that names the known notations") { dir =>
    val r = Run(dir)
    assertEquals(r("extract", "new.dot", "--notation", "string-diagram", "--semanticdb", "meta"), ExitCode.Usage)
    assert(r.stderr.contains("type-hierarchy") && r.stderr.contains("call-graph"), r.stderr)
  }

  tmp.test("a folder with no SemanticDB file gives the way to make the data") { dir =>
    Files.createDirectories(dir.resolve("empty"))
    val r = Run(dir)
    assertEquals(r("extract", "new.dot", "--notation", "type-hierarchy", "--semanticdb", "empty"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("semanticdbEnabled"), r.stderr)
    assert(!Files.exists(dir.resolve("new.dot")))
  }

  tmp.test("a focus that no type has is an error, and gx writes nothing") { dir =>
    val r = Run(dir)
    assertEquals(r((("extract" +: "new.dot" +: First) ++ Seq("--focus", "NoSuchType"))*), ExitCode.Usage)
    assert(r.stderr.contains("NoSuchType"), r.stderr)
    assert(!Files.exists(dir.resolve("new.dot")))
  }

  tmp.test("the file keeps the SemanticDB folder relative to its own folder, so a run from another folder works") { dir =>
    Files.createDirectories(dir.resolve("views"))
    extract(dir, "views/types.dot")
    val file = dir.resolve("views/types.dot")
    assert(Files.readString(file).contains("gx_semanticdb=\"../meta\""), Files.readString(file))
    val other = Files.createDirectories(dir.resolve("other"))
    val r     = Run(dir, other)
    assertEquals(r("extract", "../views/types.dot"), ExitCode.Ok, r.stderr)
    assert(r.stdout.contains("unchanged"), r.stdout)
  }

  test("the file keeps a relative SemanticDB folder only when the two share a folder below the root"):
    assertEquals(Cli.relativePath(Path.of("/a/b/f.dot"), Path.of("/a/meta")), "../meta")
    assertEquals(Cli.relativePath(Path.of("/a/b/f.dot"), Path.of("/a/b")), ".")
    assertEquals(Cli.relativePath(Path.of("/a/b/f.dot"), Path.of("/a/b/c/meta")), "c/meta")
    // A path through the root says nothing that the absolute path does not say, and it breaks when the file moves.
    assertEquals(Cli.relativePath(Path.of("/a/b/f.dot"), Path.of("/c/meta")), "/c/meta")
    assertEquals(Cli.relativePath(Path.of("/f.dot"), Path.of("/c/meta")), "c/meta")

  tmp.test("--json gives the path, the hash, the counts, and whether gx wrote the file") { dir =>
    val r = Run(dir)
    assertEquals(r((("extract" +: "types.dot" +: First) :+ "--json")*), ExitCode.Ok, r.stderr)
    val json = ujson.read(r.stdout)
    assertEquals(json("path").str, dir.resolve("types.dot").toString)
    assertEquals(json("changed").bool, true)
    assert(json("types").num > 0 && json("arrows").num > 0, r.stdout)
    assertEquals(json("isolated").num, 2.0)
    assertEquals(json("hash").str.length, 64)
  }
