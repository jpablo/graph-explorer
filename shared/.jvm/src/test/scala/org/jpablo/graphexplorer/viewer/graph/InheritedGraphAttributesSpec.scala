package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.graphviz.dotlang.{AttrTarget, DotParser, Stmt, Subgraph}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import upickle.default.read

import java.io.File
import scala.io.Source

/** A whole reprint of a DOT file keeps the meaning of the inherited graph attributes.
  *
  * In cgraph, a subgraph copies the graph attributes of its parent when the parser makes it. Thus the place of a
  * root attribute statement among the subgraphs is part of the meaning: a subgraph before `graph [labelloc=b]` keeps
  * its label at the top. The decision M.15 (question 3, `docs/structure-editor/analysis.md`) says that the writer
  * keeps the source order of root attribute statements and subgraphs, and that a subgraph gets no own value for a
  * value that it only inherits.
  *
  * The two checks of each case:
  *   - The effective values of each subgraph (the values that cgraph gives, read from the structure JSON of the port)
  *     are the same for the source and for the reprint.
  *   - The reprint gives a subgraph an own graph attribute only for a key that the source sets in that subgraph.
  */
class InheritedGraphAttributesSpec extends FunSuite:

  private lazy val repoRoot: File =
    Iterator
      .iterate(File(sys.props("user.dir")).getCanonicalFile)(_.getParentFile)
      .takeWhile(_ != null)
      .find(d => File(d, "build.sbt").isFile)
      .getOrElse(sys.error("repo root (build.sbt) not found"))

  private def readFile(path: String): String =
    val src = Source.fromFile(File(repoRoot, path), "UTF-8")
    try src.mkString finally src.close()

  // Graphviz moves only the label of `cluster_late` to the bottom.
  private lazy val corpus413 = readFile("graphviz/corpus/413-root-label-order-nested.dot")
  // The `dot_json` of viz-js for 413: the parse path of the viewer for an engine other than `dot`.
  private lazy val vizJs413 = readFile("graphviz/golden/413-root-label-order-nested/dot_json")

  // The example of the experiment A.5 (`docs/structure-editor/examples/payments-before.dot`). The last statement
  // `graph [labelloc=b]` comes after both clusters, so Graphviz puts both cluster labels at the top.
  private val paymentsBefore =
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

  // `a` sets the inherited color and an empty tooltip, and `b` sets no key.
  private val equalValues = "color=red; subgraph cluster_a { color=red; tooltip=\"\"; x } subgraph cluster_b { y }"

  // The statement of `p` comes after its three groups. `a` and `b` set the same color, and `c` has no color.
  private val lateStatement =
    "subgraph cluster_p { subgraph cluster_a { color=red; x } subgraph cluster_b { color=red; y } subgraph cluster_c { z } color=red }"

  // The structure JSON of the port: the values of cgraph, with no layout.
  private def structureJson(dot: String): String =
    ScalaGraphviz.structureJson(dot).fold(err => fail(s"the port could not read the text: $err\n$dot"), identity)

  // The writer adds `cluster` to each subgraph. It does not change the drawing, so the checks ignore it.
  private val writerKeys = Set("cluster")

  /** The effective graph attributes of the root (key "") and of each subgraph (by name), from a structure JSON. */
  private def effectiveValues(json: String): Map[String, Map[String, String]] =
    val doc = ujson.read(json).obj
    val structural = Set("name", "directed", "strict", "bb", "_subgraph_cnt", "objects", "edges", "_gvid", "nodes",
      "subgraphs") ++ writerKeys
    def attrs(o: collection.Map[String, ujson.Value]): Map[String, String] =
      o.iterator.collect { case (k, ujson.Str(v)) if !structural(k) => k -> v }.toMap
    val subgraphCount = doc.get("_subgraph_cnt").map(_.num.toInt).getOrElse(0)
    val subgraphs = doc.get("objects").toList.flatMap(_.arr.take(subgraphCount))
      .map(o => o.obj("name").str -> attrs(o.obj))
    (("" -> attrs(doc)) :: subgraphs).toMap

  /** The keys of the own graph attributes of each subgraph (by name), from the text. */
  private def ownGraphKeys(dot: String): Map[String, Set[String]] =
    val graph = DotParser.parse(dot).fold(err => fail(s"the text does not parse: $err\n$dot"), identity)
    def subgraphsOf(stmts: List[Stmt]): List[Subgraph] =
      stmts.flatMap:
        case Stmt.SubStmt(sub) => sub :: subgraphsOf(sub.stmts)
        case _                 => Nil
    subgraphsOf(graph.stmts).flatMap: sub =>
      sub.id.map: id =>
        id.value -> sub.stmts.flatMap {
          case Stmt.AttrStmt(AttrTarget.Graph, attrs) => attrs.map(_._1.value)
          case Stmt.Assign(name, _)                   => List(name.value)
          case _                                      => Nil
        }.toSet
    .toMap

  private def reprint(graph: ViewerGraph): String = viewerGraphToText(graph, omitInternal = true)

  private def assertSameMeaning(source: String, reprinted: String)(using munit.Location): Unit =
    val before = effectiveValues(structureJson(source))
    val after  = effectiveValues(structureJson(reprinted))
    assertEquals(after.keySet, before.keySet, s"the subgraphs changed\n$reprinted")
    for name <- before.keySet.toList.sorted do
      assertEquals(after(name), before(name), s"the effective values of subgraph '$name' changed\n$reprinted")

  private def assertNoInheritedOwnValues(source: String, reprinted: String)(using munit.Location): Unit =
    val sourceOwn = ownGraphKeys(source)
    for (name, keys) <- ownGraphKeys(reprinted).toList.sortBy(_._1) do
      val gained = keys -- writerKeys -- sourceOwn.getOrElse(name, Set.empty)
      assert(gained.isEmpty, s"subgraph '$name' got own values that it only inherits: $gained\n$reprinted")

  private def checkReprint(source: String, graph: ViewerGraph)(using munit.Location): Unit =
    val reprinted = reprint(graph)
    assertSameMeaning(source, reprinted)
    assertNoInheritedOwnValues(source, reprinted)

  test("413, the port: a reprint keeps the effective values of each subgraph"):
    val graph = toViewerGraph(read[SimpleGraph](structureJson(corpus413)))
    assertSameMeaning(corpus413, reprint(graph))

  test("413, the port: a reprint gives no subgraph an own value that it only inherits"):
    val graph = toViewerGraph(read[SimpleGraph](structureJson(corpus413)))
    assertNoInheritedOwnValues(corpus413, reprint(graph))

  test("413, viz-js: a reprint keeps the meaning of the inherited graph attributes"):
    checkReprint(corpus413, toViewerGraph(read[SimpleGraph](vizJs413)))

  test("413: a second reprint gives the same text"):
    val once  = reprint(toViewerGraph(read[SimpleGraph](structureJson(corpus413))))
    val twice = reprint(toViewerGraph(read[SimpleGraph](structureJson(once))))
    assertNoDiff(twice, once)

  test("A.5 payments: a reprint keeps the cluster labels at the top"):
    checkReprint(paymentsBefore, toViewerGraph(read[SimpleGraph](structureJson(paymentsBefore))))

  test("413: an edit of the root label reaches the subgraphs that inherit it"):
    val graph  = toViewerGraph(read[SimpleGraph](structureJson(corpus413)))
    val edited = graph.copy(elements =
      graph.elements.copy(graphAttributes = graph.elements.graphAttributes + (Label.attrId -> AttrValue("New")))
    )
    val labels = effectiveValues(structureJson(reprint(edited))).view.mapValues(_.get("label")).toMap
    assertEquals(labels(""), Some("New"))
    // The subgraphs after `label="Root"` inherit the new label.
    assertEquals(labels("cluster_outer"), Some("New"))
    assertEquals(labels("cluster_inner"), Some("New"))
    assertEquals(labels("cluster_late"), Some("New"))
    // A subgraph before the statement, and a subgraph with an own label, keep their labels.
    assertEquals(labels("cluster_before"), Some(""))
    assertEquals(labels("cluster_own"), Some("Own"))
    assertEquals(labels("cluster_empty"), Some(""))

  // ------------------------------------------------------------ a graph with a notation (ADR 0006)

  private def fromStructure(dot: String): ViewerGraph = toViewerGraph(read[SimpleGraph](structureJson(dot)))

  // The JSON of an engine that does not give the own keys.
  private def fromDotJson(dot: String): ViewerGraph =
    toViewerGraph(read[SimpleGraph](ScalaGraphviz.renderFormats(dot, Seq("dot_json")).output("dot_json")))

  /** The own values of each group, with no internal attribute. */
  private def ownValues(graph: ViewerGraph): Map[String, Map[String, String]] =
    graph.groups.map: (id, group) =>
      id.value -> group.attributes.values.collect {
        case (key, value) if !Set("_gvid", "name", "cluster")(key.value) => key.value -> value.toString
      }.toMap
    .toMap

  private def withNotation(body: String, notation: String = "no-such-notation"): String =
    s"digraph G { notation=\"$notation\"; $body }"

  test("a notation: a group keeps each value that it sets, also an equal value and an empty value"):
    for notation <- List("type-hierarchy", "no-such-notation") do
      assertEquals(
        ownValues(fromStructure(withNotation(equalValues, notation))),
        Map("a" -> Map("color" -> "red", "tooltip" -> ""), "b" -> Map.empty)
      )

  test("a notation: a group that sets no color gets none when the other groups set the color of a later statement"):
    val red    = Map("color" -> "red")
    val source = withNotation(lateStatement)
    assertEquals(ownValues(fromStructure(source)), Map("p" -> red, "a" -> red, "b" -> red, "c" -> Map.empty))
    checkReprint(source, fromStructure(source))

  test("a notation: a group between two different kinds of its parent gets no kind"):
    val source = withNotation("subgraph cluster_p { kind=one; color=red; subgraph cluster_a { x } kind=two; color=blue }")
    // The model has one color statement for `p`, so `a` needs an own color for the drawing of Graphviz.
    assertEquals(ownValues(fromStructure(source)), Map("p" -> Map("kind" -> "two", "color" -> "blue"), "a" -> Map("color" -> "red")))

  test("a notation: a key that the reader does not copy gives no empty own value"):
    val source = withNotation("charset=latin1; subgraph cluster_a { charset=latin1; bb=\"0,0,9,9\"; xlp=\"1,2\"; layout=neato; rankdir=LR; x }")
    assertEquals(ownValues(fromStructure(source)), Map("a" -> Map.empty))

  test("with no notation, or with no own keys in the JSON, a group keeps only the values that are not equal"):
    for body <- List(equalValues, lateStatement) do
      val plain    = ownValues(fromStructure(s"digraph G { $body }"))
      val expected = if body == equalValues then Map("a" -> Map.empty, "b" -> Map.empty)
        else Map("p" -> Map("color" -> "red"), "a" -> Map.empty, "b" -> Map.empty, "c" -> Map("color" -> ""))
      assertEquals(plain, expected)
      assertEquals(ownValues(fromStructure(withNotation(body, ""))), expected, "an empty notation")
      assertEquals(ownValues(fromDotJson(withNotation(body))), expected, "dot_json")
