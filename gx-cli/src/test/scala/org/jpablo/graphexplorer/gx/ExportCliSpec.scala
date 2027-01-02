package org.jpablo.graphexplorer.gx

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.gxcore.command.DiagramText
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{AttributeId, NodeId}

import java.nio.file.{Files, Path}

/** `gx export` (step 7 of `docs/plan-notations.md`): the DOT text with the full attributes, so plain Graphviz draws
  * what the app draws (ADR 0006). It prints to standard output and writes nothing.
  */
class ExportCliSpec extends FunSuite:

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("gx-export").toRealPath(),
    teardown = TestRun.deleteTree
  )

  private val Types =
    """digraph G {
      |  notation="type-hierarchy"
      |  subgraph cluster_p { kind="package"; label="p"; A [kind="trait" sealed="true"]; B [kind="class"] }
      |  C [kind="class" fillcolor="red" style="filled"]
      |  B -> A [kind="extends"]
      |  C -> A [kind="extends"]
      |}
      |""".stripMargin

  private def types(dir: Path): Path =
    val f = dir.resolve("types.dot")
    Files.writeString(f, Types)
    f

  private def exported(dir: Path, more: String*): TestRun =
    val r = TestRun(dir)
    assertEquals(r(("export" +: "types.dot" +: more)*), ExitCode.Ok, r.stderr)
    r

  private def parse(text: String): ViewerGraph = DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private def attr(g: ViewerGraph, node: String, name: String): Option[String] =
    g.nodes.get(NodeId(node)).flatMap(_.attributes.get(AttributeId(name))).map(_.toString)

  tmp.test("export prints the source with the looks of its notation, and the file does not change") { dir =>
    val f = types(dir)
    val g = parse(exported(dir).stdout)
    assertEquals(attr(g, "A", "shape"), Some("box"))
    assertEquals(attr(g, "A", "fillcolor"), Some("#56B4E9"))
    assertEquals(attr(g, "A", "peripheries"), Some("2"))
    assertEquals(attr(g, "B", "fillcolor"), Some("#009E73"))
    assertEquals(g.elements.graphAttributes.get(AttributeId("rankdir")).map(_.toString), Some("BT"))
    val heads = g.arrows.values.map(_.attributes.get(AttributeId("arrowhead")).map(_.toString)).toSet
    assertEquals(heads, Set[Option[String]](Some("onormal")))
    assertEquals(Files.readString(f), Types)
  }

  tmp.test("the text of the export has the style parts of the look") { dir =>
    types(dir)
    val text = exported(dir).stdout
    assert(text.contains("rounded") && text.contains("filled"), text)
  }

  tmp.test("an attribute in the source wins in the export") { dir =>
    types(dir)
    assertEquals(attr(parse(exported(dir).stdout), "C", "fillcolor"), Some("red"))
  }

  tmp.test("export leaves out the hidden elements of the library entry, and --all keeps them") { dir =>
    types(dir)
    assertEquals(TestRun(dir)("hide", "types.dot", "C"), ExitCode.Ok)
    val shown = parse(exported(dir).stdout)
    assert(!shown.nodeIds.contains(NodeId("C")), shown.nodeIds)
    assertEquals(shown.arrows.size, 1)
    val all = parse(exported(dir, "--all").stdout)
    assert(all.nodeIds.contains(NodeId("C")), all.nodeIds)
    assertEquals(attr(all, "C", "fillcolor"), Some("red"))
  }

  tmp.test("export collapses the collapsed groups of the library entry, and --all opens them") { dir =>
    types(dir)
    assertEquals(TestRun(dir)("collapse", "types.dot", "cluster_p"), ExitCode.Ok)
    val shown = parse(exported(dir).stdout)
    assert(!shown.nodeIds.contains(NodeId("A")) && !shown.nodeIds.contains(NodeId("B")), shown.nodeIds)
    val all = parse(exported(dir, "--all").stdout)
    assert(all.nodeIds.contains(NodeId("A")) && all.nodeIds.contains(NodeId("B")), all.nodeIds)
  }

  tmp.test("export draws the overrides of one method as one node, and --all draws each override") { dir =>
    val arrows = (1 to 5).map(i => s"""o$i [kind="function"]; base -> o$i [kind="dispatch"];""").mkString("\n")
    Files.writeString(dir.resolve("types.dot"), s"""digraph G { notation="call-graph"; base [kind="function"]; $arrows }""")
    val shown = parse(exported(dir).stdout)
    assertEquals(shown.nodeIds.size, 2, shown.nodeIds)
    val all = parse(exported(dir, "--all").stdout)
    assertEquals(all.nodeIds, (1 to 5).map(i => NodeId(s"o$i")).toSet + NodeId("base"))
  }

  tmp.test("with the columns of a call graph, export leaves out the detours and a note tells how many; --all keeps them") { dir =>
    val file = dir.resolve("types.dot")
    Files.writeString(file, """digraph G { notation="call-graph"; f [focus="true"]; a -> f; b -> f; a -> b }""")
    // No command of gx turns the columns on. So the test writes the choice of the app in the library entry.
    val run = TestRun(dir)
    assertEquals(run("tag", "types.dot", "t"), ExitCode.Ok, run.stderr)
    val entry = run.entry(file).getOrElse(fail("no library entry"))
    run.env.library.put(entry.copy(metadata = entry.metadata.copy(columns = true))).fold(e => fail(s"$e"), identity)
    val shown = exported(dir)
    assertEquals(parse(shown.stdout).arrows.size, 2)
    assert(shown.stderr.contains("1 arrow."), shown.stderr)
    val all = exported(dir, "--all")
    assertEquals(parse(all.stdout).arrows.size, 3)
    assertEquals(all.stderr, "")
  }

  tmp.test("a diagram with no notation exports its elements and attributes, with no look") { dir =>
    Files.writeString(dir.resolve("plain.dot"), "digraph G { a [color=red]; a -> b }\n")
    val r = TestRun(dir)
    assertEquals(r("export", "plain.dot"), ExitCode.Ok, r.stderr)
    val g = parse(r.stdout)
    assertEquals(g.nodeIds.map(_.value), Set("a", "b"))
    assertEquals(attr(g, "a", "color"), Some("red"))
    assertEquals(attr(g, "a", "fillcolor"), None)
  }

  tmp.test("export reads a locked file") { dir =>
    types(dir)
    assertEquals(TestRun(dir)("lock", "types.dot"), ExitCode.Ok)
    assertEquals(attr(parse(exported(dir).stdout), "A", "shape"), Some("box"))
  }

  tmp.test("export refuses a Mermaid file, because it writes DOT for Graphviz") { dir =>
    Files.writeString(dir.resolve("flow.mmd"), "flowchart LR\n  a --> b\n")
    val r = TestRun(dir)
    assertEquals(r("export", "flow.mmd"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("Mermaid"), r.stderr)
    assertEquals(r.stdout, "")
  }

  tmp.test("export takes exactly one file") { dir =>
    types(dir)
    val r = TestRun(dir)
    assertEquals(r("export", "types.dot", "types.dot"), ExitCode.Usage)
    assertEquals(r.stdout, "")
  }

  tmp.test("export draws the places of a free layout") { dir =>
    types(dir)
    Files.writeString(dir.resolve("types.dot.layout.json"), """{"version":1,"manual":true,"nodes":{"A":{"x":10,"y":20}}}""")
    val g = parse(exported(dir).stdout)
    assertEquals(attr(g, "A", "pos"), Some("10,20!"))
    assertEquals(g.elements.graphAttributes.get(AttributeId("layout")).map(_.toString), Some("neato"))
  }

  tmp.test("export reads the layout file of an older build, when no other diagram has its base name") { dir =>
    types(dir)
    Files.writeString(dir.resolve("types.layout.json"), """{"version":1,"manual":true,"nodes":{"A":{"x":10,"y":20}}}""")
    assertEquals(attr(parse(exported(dir).stdout), "A", "pos"), Some("10,20!"))
    Files.writeString(dir.resolve("types.mmd"), "flowchart LR\n  a --> b\n")
    assertEquals(attr(parse(exported(dir).stdout), "A", "pos"), None)
  }

  tmp.test("Graphviz draws the export with the colors of the looks") { dir =>
    types(dir)
    val result = ScalaGraphviz.renderFormats(exported(dir).stdout, Seq("svg"))
    assertEquals(result.errors.map(_.message), Vector.empty)
    val svg = result.output.getOrElse("svg", fail("no svg")).toLowerCase
    assert(svg.contains("#56b4e9") && svg.contains("#009e73"), "the SVG has no color of the notation")
  }
