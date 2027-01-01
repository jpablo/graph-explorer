package org.jpablo.graphexplorer.gxcore.command

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz
import org.jpablo.graphexplorer.graphviz.dotlang.CstParser
import org.jpablo.graphexplorer.gxcore.patch.DotIndex
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{LabelForms, SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabels
import org.jpablo.graphexplorer.viewer.graph.{DefaultTarget, SourceDefaults, ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.*
import upickle.default.{read, write}

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/** The model of a DOT text has the default statements of the text, and the statements that reach each element (ADR 0007,
  * step 1).
  */
class SourceDefaultsSpec extends FunSuite:

  override val munitTimeout = scala.concurrent.duration.Duration(120, "s")

  private val corpus: Path =
    val here = Paths.get("").toAbsolutePath.resolve("graphviz/corpus")
    if Files.isDirectory(here) then here
    else Paths.get("").toAbsolutePath.getParent.getParent.resolve("graphviz/corpus")

  private def parse(text: String): ViewerGraph = DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private def node(id: String): ElementId = NodeId(id)

  private def show(attrs: Attributes): Map[String, String] = attrs.values.map((k, v) => k.value -> v.toString).toMap

  private def base(graph: ViewerGraph, id: ElementId): Map[String, String] = show(graph.elements.baseOf(id))

  private def arrow(graph: ViewerGraph, source: String, target: String): ArrowId =
    graph.arrows.values.find(a => a.source == NodeId(source) && a.target == NodeId(target)).get.id

  // ------------------------------------------------------------- small texts

  test("the base of an element has the values of the statements that reach it, and not its own values"):
    val g = parse(
      """digraph {
        |  a [color=red]
        |  node [color=blue, shape=box]
        |  edge [color=green]
        |  subgraph cluster_s { node [color=gray]; b [color=red]; b -> c [color=black] }
        |}""".stripMargin)
    assertEquals(base(g, node("a")), Map.empty)
    assertEquals(base(g, node("b")), Map("color" -> "gray", "shape" -> "box"))
    assertEquals(base(g, arrow(g, "b", "c")), Map("color" -> "green"))
    assertEquals(base(g, GroupId("s")), Map.empty, "no statement reaches a group")
    val scopes = g.elements.sourceDefaults.statements.values.map(s => s.scope -> s.target).toVector
    assertEquals(
      scopes,
      Vector(None -> DefaultTarget.Node, None -> DefaultTarget.Edge, Some(GroupId("s")) -> DefaultTarget.Node)
    )

  test("the base has the form of the values of an element: the parts of the style, no empty value and no label \\N"):
    val g = parse(
      """digraph {
        |  node [style="filled,dashed", fillcolor=red, color=blue, label="\N"]
        |  node [style=rounded, color="", fontcolor=""]
        |  a
        |}""".stripMargin)
    // The last `style` replaces the whole earlier one. The fill color stays: `a [style=filled]` uses it.
    assertEquals(base(g, node("a")) - "fillcolor", show(g.nodes(NodeId("a")).attributes) -- Set("_gvid", "name"))
    assertEquals(base(g, node("a")).get("fillcolor"), Some("red"))
    assertEquals(base(g, node("a")).keySet.intersect(Set("color", "fontcolor", "label", "style")), Set.empty)

  test("an empty label of a node statement is a label"):
    val g = parse("""digraph { node [label=""]; a }""")
    assertEquals(base(g, node("a")), Map("label" -> ""))
    assertEquals(show(g.nodes(NodeId("a")).attributes).get("label"), Some(""))

  test("the base keeps the form of an HTML-like label"):
    val g = parse("""digraph { node [label=<x>]; edge [label="<b>y</b>"]; a -> b }""")
    def html(id: ElementId) = g.elements.baseOf(id).get(AttributeId("label")).map(HtmlLabels.isHtml(_))
    assertEquals(html(node("a")), Some(true))
    assertEquals(html(arrow(g, "a", "b")), Some(false))

  test("a Mermaid graph has no default statement"):
    val g = parse("flowchart TD\n  classDef default fill:#f9f\n  a --> b\n  linkStyle default stroke:red\n")
    assertEquals(g.elements.sourceDefaults, SourceDefaults.empty)

  test("the model with its statements survives the write and the read of its JSON"):
    val g = parse("digraph { node [color=red]; edge [style=dashed]; subgraph cluster_s { node [shape=box]; a -> b } }")
    assert(g.elements.sourceDefaults.statements.size == 3)
    assertEquals(read[ViewerGraphElements](write(g.elements)), g.elements)
    assert(!write(g.elements.withoutSourceDefaults).contains("sourceDefaults"), "a graph with no statement has no field")

  test("the drawn graph has no default statement of the source, and each element keeps its values"):
    val g     = parse("digraph { node [color=red]; edge [color=blue]; a -> b; b [color=green] }")
    val drawn = g.toVisibleGraph()
    assertEquals(drawn.elements.sourceDefaults, SourceDefaults.empty)
    assertEquals(drawn.nodes(NodeId("a")).attributes.get(AttributeId("color")).map(_.toString), Some("red"))
    assertEquals(drawn.nodes(NodeId("b")).attributes.get(AttributeId("color")).map(_.toString), Some("green"))

  // ----------------------------------------------- an engine with no statements

  private def layoutJson(text: String): SimpleGraph =
    read[SimpleGraph](Graphviz.renderFormats(text, Seq("dot_json")).output("dot_json"))
  private def structure(text: String): SimpleGraph = read[SimpleGraph](Graphviz.structureJson(text).fold(fail(_), identity))

  test("an engine with no statements in its JSON gets them from the structure"):
    val text = "digraph { node [color=red]; subgraph cluster_s { edge [style=dashed]; a -> b } }"
    val bare = layoutJson(text)
    assertEquals(toViewerGraph(bare).elements.sourceDefaults, SourceDefaults.empty)
    assertEquals(toViewerGraph(LabelForms.withFormsOf(bare, structure(text))), parse(text))

  test("an engine with different subgraph numbers gets no statements"):
    val text  = "digraph { subgraph cluster_s { node [color=red]; a } subgraph cluster_t { b } }"
    // The same text with the two subgraphs in the other order: `cluster_s` has a different number.
    val other = "digraph { subgraph cluster_t { b } subgraph cluster_s { node [color=red]; a } }"
    val merged = LabelForms.withFormsOf(layoutJson(other), structure(text))
    assertEquals(merged._defaults, None)
    assertEquals(merged.nodes.flatMap(_._reach), Nil)

  // ------------------------------------------------------------- the corpus

  /** Each file of the corpus that the parse reads, with its text and its model. */
  private lazy val files: Vector[(String, String, ViewerGraph)] =
    Files.list(corpus).iterator().asScala.toVector
      .filter(_.getFileName.toString.endsWith(".dot"))
      .sortBy(_.getFileName.toString)
      .flatMap: p =>
        val text = Files.readString(p)
        DiagramText.parse(text).toOption.map(g => (p.getFileName.toString, text, g))

  /** The `_gvid` of an arrow, or None for an arrow with no number. */
  private def gvidOf(arrow: Arrow): Option[Int] =
    arrow.attributes.get(AttributeId("_gvid")).flatMap(_.toString.toIntOption)

  test("I9: the statements of the engine give the same values as the index of the patch planner, for each corpus file"):
    var elements  = 0
    val different = Vector.newBuilder[String]
    val unknown   = Vector.newBuilder[String]
    for (name, text, graph) <- files do
      val index = DotIndex(CstParser.parse(text).fold(e => fail(s"$name: $e"), identity))
      def compare(id: ElementId, expected: Map[String, String]): Unit =
        elements += 1
        val actual = show(graph.elements.sourceDefaults.valuesOf(graph.elements.reaching(id)))
        if actual != expected then different += s"$name ${id.toSvg}: $actual, and the index has $expected"
      for id <- graph.nodes.keys do index.nodeDefaults.get(id.value).fold(unknown += s"$name ${id.value}")(compare(id, _))
      for a <- graph.arrows.values; gvid <- gvidOf(a) do compare(a.id, index.edges(index.edgeOfGvid(gvid)).defaults)
    println(s"[I9] compared $elements elements of ${files.size} files")
    assert(elements > 5000, s"only $elements elements")
    // The engine decodes an entity in the name of a node of a latin1 text. The index keeps the text of the name.
    assertEquals(unknown.result(), Vector("310-entity-latin1.dot n&m"))
    assertEquals(different.result().take(10), Vector.empty)

  test("each element with no values of its own has exactly its base, for each corpus file"):
    var elements  = 0
    val different = Vector.newBuilder[String]
    for (name, text, graph) <- files do
      val index = DotIndex(CstParser.parse(text).fold(e => fail(s"$name: $e"), identity))
      def compare(id: ElementId, attributes: Attributes): Unit =
        elements += 1
        val actual = show(attributes) -- Set("_gvid", "name")
        // The base has the ports as attributes, and a `fillcolor` with no fill (see `baseOf`). A loaded edge has
        // `label=""` when a different edge of the text has a label.
        val notLoaded = Set("tailport", "headport") ++ (Set("fillcolor") -- actual.keySet)
        val expected  = base(graph, id) -- notLoaded
        if actual.filterNot((k, v) => k == "label" && v.isEmpty && !expected.contains(k)) != expected then
          different += s"$name ${id.toSvg}: $actual, and the base is $expected"
      val mentioned = index.mentions.collect { case (id, ms) if ms.exists(_.stmt.lists.exists(_.attrs.nonEmpty)) => id }.toSet
      for (id, n) <- graph.nodes if !mentioned(id.value) do compare(id, n.attributes)
      for a <- graph.arrows.values; gvid <- gvidOf(a) if index.edges(index.edgeOfGvid(gvid)).stmts.forall(_.lists.forall(_.attrs.isEmpty)) do
        compare(a.id, a.attributes)
    println(s"[base] compared $elements elements with no values of their own")
    assert(elements > 3000, s"only $elements elements")
    assertEquals(different.result().take(10), Vector.empty)
