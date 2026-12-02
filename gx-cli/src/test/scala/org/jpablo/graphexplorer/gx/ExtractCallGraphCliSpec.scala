package org.jpablo.graphexplorer.gx

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.extract.{InspectorOutput, InspectorRequest}

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

/** `gx extract --notation call-graph`: gx finds the TASTy files and their Scala version, the inspector reads them, and
  * gx writes a locked DOT file in the call graph notation (ADR 0006).
  *
  * The tests give the facts in place of scala-cli: a fake inspector keeps each request and gives the facts. The
  * TASTy files of the tests have only a header, because gx reads only the header.
  */
class ExtractCallGraphCliSpec extends FunSuite:

  private val tmp = FunFixture[Path](
    setup = _ =>
      val dir = Files.createTempDirectory("gx-extract-cg").toRealPath()
      Files.createDirectories(dir.resolve("classes/p"))
      Files.write(dir.resolve("classes/p/Api.tasty"), header("Scala 3.7.1"))
      Files.write(dir.resolve("classes/p/Service.tasty"), header("Scala 3.6.4"))
      Files.writeString(dir.resolve("cp.txt"), s"/x/scala-library.jar${File.pathSeparator}/x/dep.jar\n")
      dir,
    teardown = TestRun.deleteTree
  )

  private def header(tool: String): Array[Byte] =
    val text = tool.getBytes(StandardCharsets.UTF_8)
    Array(0x5c, 0xa1, 0xab, 0x1f, 0x9c, 0x87, 0x80).map(_.toByte) ++ Array((0x80 | text.length).toByte) ++ text ++
      Array.fill[Byte](16)(1)

  private val Facts =
    """N	p.Api$.handle	def	p.Api$	object	p	src/p/Api.scala:5
      |N	p.Service.run	def	p.Service	trait	p	src/p/Service.scala:2
      |N	p.ServiceImpl.run	def	p.ServiceImpl	class	p	src/p/Service.scala:5
      |N	p.Config$.timeout	val	p.Config$	object	p	src/p/Config.scala:2
      |E	p.Api$.handle	p.Service.run	1	src/p/Api.scala:6
      |E	p.ServiceImpl.run	p.Config$.timeout	1	src/p/Service.scala:6
      |O	p.Service.run	p.ServiceImpl.run	src/p/Service.scala:5
      |""".stripMargin

  /** A fake inspector: it keeps the requests, and it gives `answer`. */
  private final class Inspector(answer: Either[String, InspectorOutput] = Right(InspectorOutput(Facts, Vector.empty))):
    val requests = Vector.newBuilder[(Path, InspectorRequest)]
    def run(dir: Path): TestRun = TestRun(dir, _.copy(inspectTasty = (work, request) => { requests += work -> request; answer }))

  private val First = Vector("--notation", "call-graph", "--tasty", "classes", "--classpath", "cp.txt")

  private def extract(dir: Path, file: String, more: String*): (TestRun, Inspector) =
    val inspector = Inspector()
    val r         = inspector.run(dir)
    assertEquals(r((("extract" +: file +: First) ++ more)*), ExitCode.Ok, r.stderr)
    (r, inspector)

  tmp.test("extract makes a call graph with the notation and its parameters, and the library locks it") { dir =>
    val (r, _) = extract(dir, "calls.dot", "--focus", "ServiceImpl.run")
    val file   = dir.resolve("calls.dot")
    val text   = Files.readString(file)
    for attr <- Seq(
        "notation=\"call-graph\"",
        "gx_extract=\"call-graph\"",
        "gx_tasty=\"classes\"",
        "gx_classpath=\"cp.txt\"",
        "gx_focus=\"ServiceImpl.run\"",
        "gx_callers=\"all\"",
        "gx_callees=\"1\"",
        "\"p.Service.run\" -> \"p.ServiceImpl.run\" [kind=\"dispatch\"",
        "\"p.Api.handle\" -> \"p.Service.run\" [kind=\"call\""
      )
    do assert(text.contains(attr), s"no $attr in\n$text")
    assertEquals(r.entry(file).map(_.metadata.locked), Some(true))
    assert(r.stdout.startsWith(file.toString), r.stdout)
  }

  tmp.test("the inspector gets each TASTy file, the newest Scala version, the class path, and a folder in the cache") { dir =>
    val (_, inspector) = extract(dir, "calls.dot")
    val Vector((work, request)) = inspector.requests.result(): @unchecked
    assertEquals(request.scalaVersion, "3.7.1")
    assertEquals(request.tastyFiles, Vector(dir.resolve("classes/p/Api.tasty"), dir.resolve("classes/p/Service.tasty")))
    assertEquals(request.classpath, Vector("/x/scala-library.jar", "/x/dep.jar"))
    assertEquals(work, dir.resolve("gx-home/cache/call-graph"))
  }

  tmp.test("a file that is not TASTy is a warning, and the inspector does not get it") { dir =>
    Files.writeString(dir.resolve("classes/p/Bad.tasty"), "not tasty")
    val (r, inspector) = extract(dir, "calls.dot")
    assert(r.stderr.contains("Bad.tasty") && r.stderr.contains("warning"), r.stderr)
    assert(!inspector.requests.result().head._2.tastyFiles.exists(_.toString.endsWith("Bad.tasty")))
  }

  tmp.test("a later run takes the parameters from the file, and a flag replaces a parameter") { dir =>
    extract(dir, "calls.dot", "--focus", "ServiceImpl.run")
    val file   = dir.resolve("calls.dot")
    val before = Files.readString(file)
    val again  = Inspector().run(dir)
    assertEquals(again("extract", "calls.dot"), ExitCode.Ok, again.stderr)
    assertEquals(Files.readString(file), before)
    assert(again.stdout.contains("unchanged"), again.stdout)
    val changed = Inspector().run(dir)
    assertEquals(changed("extract", "calls.dot", "--callers", "0", "--callees", "all"), ExitCode.Ok, changed.stderr)
    val text = Files.readString(file)
    assert(text.contains("gx_callers=\"0\"") && text.contains("gx_callees=\"all\""), text)
    assert(!text.contains("\"p.Api.handle\""), text)
  }

  tmp.test("the file keeps the folders relative to its own folder, so a run from another folder works") { dir =>
    Files.createDirectories(dir.resolve("views"))
    extract(dir, "views/calls.dot")
    val text = Files.readString(dir.resolve("views/calls.dot"))
    assert(text.contains("gx_tasty=\"../classes\"") && text.contains("gx_classpath=\"../cp.txt\""), text)
    val other = Files.createDirectories(dir.resolve("other"))
    val run   = TestRun(dir, (env: CliEnv) => env.copy(cwd = other, inspectTasty = (_, _) => Right(InspectorOutput(Facts, Vector.empty))))
    assertEquals(run("extract", "../views/calls.dot"), ExitCode.Ok, run.stderr)
    assert(run.stdout.contains("unchanged"), run.stdout)
  }

  tmp.test("a new call graph needs the TASTy folders and the class path") { dir =>
    val r = Inspector().run(dir)
    assertEquals(r("extract", "new.dot", "--notation", "call-graph", "--tasty", "classes"), ExitCode.Usage)
    assert(r.stderr.contains("--tasty") && r.stderr.contains("--classpath"), r.stderr)
    assert(!Files.exists(dir.resolve("new.dot")))
  }

  tmp.test("a flag of the other notation is a usage error") { dir =>
    val r = Inspector().run(dir)
    assertEquals(r((("extract" +: "new.dot" +: First) ++ Seq("--semanticdb", "meta"))*), ExitCode.Usage)
    assert(r.stderr.contains("--semanticdb is not a flag of --notation call-graph"), r.stderr)
    val t = Inspector().run(dir)
    assertEquals(t("extract", "new.dot", "--notation", "type-hierarchy", "--semanticdb", "meta", "--tasty", "classes"), ExitCode.Usage)
    assert(t.stderr.contains("--tasty is not a flag of --notation type-hierarchy"), t.stderr)
  }

  tmp.test("a depth that is not a number or all is a usage error") { dir =>
    val r = Inspector().run(dir)
    assertEquals(r((("extract" +: "new.dot" +: First) ++ Seq("--callers", "-1"))*), ExitCode.Usage)
    assert(r.stderr.contains("--callers takes a number or all"), r.stderr)
  }

  tmp.test("a folder with no TASTy file gives the way to make the data, and gx writes nothing") { dir =>
    Files.createDirectories(dir.resolve("empty"))
    val inspector = Inspector()
    val r         = inspector.run(dir)
    assertEquals(r("extract", "new.dot", "--notation", "call-graph", "--tasty", "empty", "--classpath", "cp.txt"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains(".tasty"), r.stderr)
    assert(inspector.requests.result().isEmpty)
    assert(!Files.exists(dir.resolve("new.dot")))
  }

  tmp.test("a class path file that does not exist gives the way to make it") { dir =>
    val r = Inspector().run(dir)
    assertEquals(r("extract", "new.dot", "--notation", "call-graph", "--tasty", "classes", "--classpath", "none.txt"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("none.txt") && r.stderr.contains("export"), r.stderr)
  }

  tmp.test("a failure of the inspector stops the run, and gx writes nothing") { dir =>
    val r = Inspector(Left("scala-cli stopped with exit code 1")).run(dir)
    assertEquals(r(("extract" +: "new.dot" +: First)*), ExitCode.Unknown)
    assert(r.stderr.contains("scala-cli stopped with exit code 1"), r.stderr)
    assert(!Files.exists(dir.resolve("new.dot")))
  }

  tmp.test("a TASTy file that the inspector skipped is a warning") { dir =>
    val r = Inspector(Right(InspectorOutput(Facts, Vector("p/Odd.tasty: a reason")))).run(dir)
    assertEquals(r(("extract" +: "new.dot" +: First)*), ExitCode.Ok, r.stderr)
    assert(r.stderr.contains("gx: warning: the inspector skipped p/Odd.tasty: a reason"), r.stderr)
  }

  tmp.test("a focus that no member has is an error, and gx writes nothing") { dir =>
    val r = Inspector().run(dir)
    assertEquals(r((("extract" +: "new.dot" +: First) ++ Seq("--focus", "nothing"))*), ExitCode.Usage)
    assert(r.stderr.contains("no member is named nothing"), r.stderr)
    assert(!Files.exists(dir.resolve("new.dot")))
  }

  tmp.test("--focus takes more members with a comma between them, and a later run keeps them") { dir =>
    extract(dir, "calls.dot", "--focus", "Api.handle, Config.timeout")
    val file = dir.resolve("calls.dot")
    val text = Files.readString(file)
    assert(text.contains("gx_focus=\"Api.handle,Config.timeout\""), text)
    assertEquals(" focus=\"true\"".r.findAllIn(text).size, 2, text)
    assert(text.contains("label=\"Calls of p.Api.handle and p.Config.timeout\""), text)
    val again = Inspector().run(dir)
    assertEquals(again("extract", "calls.dot"), ExitCode.Ok, again.stderr)
    assert(again.stdout.contains("unchanged"), again.stdout)
  }

  tmp.test("each focus of the list that no member has is in the error, and gx writes nothing") { dir =>
    val r = Inspector().run(dir)
    assertEquals(r((("extract" +: "new.dot" +: First) ++ Seq("--focus", "nothing,Api.handle,none"))*), ExitCode.Usage)
    assert(r.stderr.contains("no member is named nothing; no member is named none"), r.stderr)
    assert(!Files.exists(dir.resolve("new.dot")))
  }

  tmp.test("--json gives the path, the hash, the counts, and whether gx wrote the file") { dir =>
    val r = Inspector().run(dir)
    assertEquals(r((("extract" +: "calls.dot" +: First) :+ "--json")*), ExitCode.Ok, r.stderr)
    val json = ujson.read(r.stdout)
    assertEquals(json("changed").bool, true)
    assertEquals(json("members").num, 4.0)
    assertEquals(json("arrows").num, 3.0)
    assertEquals(json("isolated").num, 0.0)
  }
