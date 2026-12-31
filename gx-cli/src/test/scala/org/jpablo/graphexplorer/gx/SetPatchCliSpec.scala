package org.jpablo.graphexplorer.gx

import munit.FunSuite

import java.nio.file.{Files, Path}

/** `gx set` on a DOT file writes a small text patch (design D2, first slice). Each character outside the patch stays
  * the same, also the comments. Thus a set needs no `--reformat`. When the planner has no patch, `gx set` prints the
  * whole file again, as before.
  */
class SetPatchCliSpec extends FunSuite:

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("gx-set-patch").toRealPath(),
    teardown = TestRun.deleteTree
  )

  /** The example of A.5 in `docs/structure-editor/analysis.md`. */
  private val Payments =
    """// Architecture of the payment service
      |digraph "Payments" {
      |  rankdir=LR;
      |  node [shape=box, style=rounded, fontname="Helvetica"];
      |
      |  /* The front tier */
      |  subgraph cluster_front {
      |    label="Front";
      |    color=blue;
      |    node [fillcolor=lightyellow, style="rounded,filled"];
      |    web;   // the web app
      |    mobile;
      |  }
      |
      |  subgraph cluster_back {
      |    label="Back";
      |    api [label="API\ngateway"];
      |    db  [shape=cylinder];
      |  }
      |
      |  web -> api;
      |  mobile -> api [style=dashed];
      |  api -> db;
      |  graph [labelloc=b];
      |}
      |""".stripMargin

  private def write(dir: Path, name: String, text: String): Path =
    val f = dir.resolve(name)
    Files.writeString(f, text)
    f

  tmp.test("A.5: set a color on a node of a file with comments changes one line, with no --reformat") { dir =>
    val f = write(dir, "payments.dot", Payments)
    val r = TestRun(dir)
    assertEquals(r("set", "payments.dot", "node:web", "color=red"), ExitCode.Ok, r.stderr)
    assertEquals(Files.readString(f), Payments.replace("    web;   // the web app", "    web [color=red];   // the web app"))
  }

  tmp.test("an empty value removes the attribute with a patch") { dir =>
    val f = write(dir, "payments.dot", Payments)
    val r = TestRun(dir)
    assertEquals(r("set", "payments.dot", "node:api", "label="), ExitCode.Ok, r.stderr)
    assertEquals(Files.readString(f), Payments.replace("""    api [label="API\ngateway"];""", "    api;"))
  }

  tmp.test("a remove gives the value of a node statement again, with a patch (ADR 0007)") { dir =>
    val f = write(dir, "payments.dot", Payments)
    val r = TestRun(dir)
    assertEquals(r("set", "payments.dot", "node:db", "shape="), ExitCode.Ok, r.stderr)
    assertEquals(Files.readString(f), Payments.replace("    db  [shape=cylinder];", "    db;"))
    val a = TestRun(dir)
    assertEquals(a("attrs", "payments.dot", "node:db", "--json"), ExitCode.Ok, a.stderr)
    assert(a.stdout.contains("box"), a.stdout)
  }

  tmp.test("a remove of a value that the node only has from a node statement writes nothing") { dir =>
    val f = write(dir, "payments.dot", Payments)
    val r = TestRun(dir)
    assertEquals(r("set", "payments.dot", "node:web", "fontname=", "style=", "fillcolor="), ExitCode.Ok, r.stderr)
    assertEquals(Files.readString(f), Payments)
  }

  tmp.test("reset removes the own values with a patch: the comments and the node statements stay") { dir =>
    val f = write(dir, "payments.dot", Payments)
    val r = TestRun(dir)
    assertEquals(r("reset", "payments.dot", "node:db", "node:api", "node:web", "mobile..api"), ExitCode.Ok, r.stderr)
    assertEquals(
      Files.readString(f),
      Payments.replace("    db  [shape=cylinder];", "    db;").replace("  mobile -> api [style=dashed];", "  mobile -> api;")
    )
  }

  tmp.test("set on two elements patches the two statements") { dir =>
    val f = write(dir, "payments.dot", Payments)
    val r = TestRun(dir)
    assertEquals(r("set", "payments.dot", "node:web", "node:db", "color=red"), ExitCode.Ok, r.stderr)
    assertEquals(
      Files.readString(f),
      Payments
        .replace("    web;   // the web app", "    web [color=red];   // the web app")
        .replace("    db  [shape=cylinder];", "    db  [shape=cylinder, color=red];")
    )
  }

  tmp.test("set --diagram patches the root graph") { dir =>
    val f = write(dir, "payments.dot", Payments)
    val r = TestRun(dir)
    assertEquals(r("set", "payments.dot", "--diagram", "rankdir=TB"), ExitCode.Ok, r.stderr)
    assertEquals(Files.readString(f), Payments.replace("  rankdir=LR;", "  rankdir=TB;"))
  }

  tmp.test("a CRLF file keeps its line endings, and the new line gets CRLF too") { dir =>
    val text = "digraph {\r\n  a -> b;\r\n}\r\n"
    val f    = write(dir, "crlf.dot", text)
    val r    = TestRun(dir)
    assertEquals(r("set", "crlf.dot", "node:a", "color=red"), ExitCode.Ok, r.stderr)
    assertEquals(Files.readString(f), "digraph {\r\n  a -> b;\r\n  a [color=red];\r\n}\r\n")
  }

  tmp.test("a file with mixed line endings keeps each byte outside the patch") { dir =>
    val text = "digraph {\r\n  a [color=blue];\n  b;\r\n}\r\n"
    val f    = write(dir, "mixed.dot", text)
    val r    = TestRun(dir)
    assertEquals(r("set", "mixed.dot", "node:a", "color=red"), ExitCode.Ok, r.stderr)
    assertEquals(Files.readString(f), "digraph {\r\n  a [color=red];\n  b;\r\n}\r\n")
  }

  tmp.test("with no patch, set prints the whole file again: a file with comments needs --reformat, as before") { dir =>
    // The node list gives the color to `b` too. A remove of it from `a` has no patch.
    val text = "// generated\ndigraph G {\n  a, b [color=red];\n}\n"
    val f    = write(dir, "c.dot", text)
    val r    = TestRun(dir)
    assertEquals(r("set", "c.dot", "node:a", "color="), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("the comments"), r.stderr)
    assert(r.stderr.contains("--reformat"), r.stderr)
    assert(r.stderr.contains("a node list sets color"), s"the message gives the reason for no patch: ${r.stderr}")
    assertEquals(Files.readString(f), text, "a refused change wrote the file")
  }

  tmp.test("an edit that changes nothing writes nothing") { dir =>
    val f = write(dir, "payments.dot", Payments)
    val r = TestRun(dir)
    assertEquals(r("set", "payments.dot", "node:db", "shape=cylinder"), ExitCode.Ok, r.stderr)
    assertEquals(Files.readString(f), Payments)
  }
