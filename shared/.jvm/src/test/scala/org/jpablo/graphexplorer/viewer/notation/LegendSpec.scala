package org.jpablo.graphexplorer.viewer.notation

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import upickle.default.read

/** The legend of a notation (ADR 0006): the app makes it from the kinds and the modifiers that the view shows. */
class LegendSpec extends FunSuite:

  /** DOT text → ViewerGraph, the same path that the app uses on load. */
  private def load(text: String): ViewerGraph =
    val result = ScalaGraphviz.renderFormats(text, Seq("dot_json"))
    val json   = result.output.getOrElse("dot_json", fail(s"parse failed: ${result.errors.mkString("; ")}"))
    dotJsonToViewerGraph(read[SimpleGraph](json))

  private def typeGraph(body: String): ViewerGraph =
    load(s"""digraph G { notation="type-hierarchy"; $body }""")

  private def legend(body: String): Legend =
    Legend.of(typeGraph(body)).getOrElse(fail("no legend"))

  private def row(l: Legend, name: String): LegendRow =
    l.rows.find(_.name == name).getOrElse(fail(s"no row '$name' in ${l.rows.map(_.name)}"))

  test("a diagram with no notation has no legend"):
    assertEquals(Legend.of(load("""digraph G { A [kind="trait"]; }""")), None)

  test("a diagram with a notation and no known kind or modifier has no legend"):
    assertEquals(Legend.of(typeGraph("""A; B [kind="no-such-kind"]; A -> B;""")), None)

  test("the legend has one row for each kind and each modifier that the view shows, in the order of the notation"):
    val l = legend(
      """subgraph cluster_p { kind="package"; O [kind="object"]; }
        |C [kind="class"]; T [kind="trait" sealed="true"]; T2 [kind="trait"]; U [kind="no-such-kind"];
        |C -> T [kind="extends"]; O -> T2 [kind="extends"]; C -> T2 [kind="implements" resolved="guess"];
        |""".stripMargin
    )
    assertEquals(
      l.rows.map(r => (r.part, r.name)),
      Seq(
        LegendPart.Node  -> "class",
        LegendPart.Node  -> "trait",
        LegendPart.Node  -> "object",
        LegendPart.Node  -> "sealed",
        LegendPart.Group -> "package",
        LegendPart.Arrow -> "extends",
        LegendPart.Arrow -> "implements",
        LegendPart.Arrow -> "resolved=guess"
      )
    )

  test("a kind row has the title of the notation, and the meaning and the look of the kind"):
    val l     = legend("""T [kind="trait"];""")
    val trait_ = TypeHierarchy.nodes.kind("trait").get
    assertEquals(l.title, "Type hierarchy")
    assertEquals(row(l, "trait").meaning, trait_.meaning)
    assertEquals(row(l, "trait").look, trait_.look)

  test("a modifier row draws the modifier on a plain box, and a source attribute does not change it"):
    val sealedRow = row(legend("""T [kind="trait" sealed="true" peripheries="3"];"""), "sealed")
    assertEquals(sealedRow.look.dot.get("shape"), Some("box"))
    assertEquals(sealedRow.look.dot.get("peripheries"), Some("2"))

  test("the full legend of a notation has a row for each kind and each modifier"):
    val n    = TypeHierarchy.notation
    val all  = Seq(n.nodes, n.groups, n.arrows).map(r => r.kinds.size + r.modifiers.size).sum
    assertEquals(Legend.full(n).rows.size, all)

  test("the sample of each row of each notation draws with no error"):
    for
      n <- Notation.all
      r <- Legend.full(n).rows
    do
      r.sampleSvg match
        case Right(svg)   => assert(svg.contains("<svg"), s"${n.id} ${r.name}: no svg\n${r.sampleDot}")
        case Left(errors) => fail(s"${n.id} ${r.name}: $errors\n${r.sampleDot}")

  test("a sample draws the look of its row"):
    val l = legend(
      """T [kind="trait"]; C [kind="class"]; C -> T [kind="implements"]; T -> C [kind="self-type"];"""
    )
    def svg(name: String) = row(l, name).sampleSvg.getOrElse(fail(s"no svg for $name")).toLowerCase
    assert(svg("trait").contains("#56b4e9"), svg("trait"))
    assert(svg("implements").contains("stroke-dasharray"), svg("implements"))
    assert(svg("self-type").contains("«self»"), svg("self-type"))

  test("the sample of an arrow is high enough for its arrow head"):
    val Height = """height="([0-9.]+)pt"""".r
    for r <- Legend.full(TypeHierarchy.notation).rows if r.part == LegendPart.Arrow do
      val svg = r.sampleSvg.getOrElse(fail(s"no svg for ${r.name}"))
      val height = Height.findFirstMatchIn(svg).map(_.group(1).toDouble).getOrElse(fail(s"no height: $svg"))
      // An arrow head of Graphviz is 10 points wide across the line, and the SVG cuts what is outside its box.
      assert(height >= 10, s"${r.name}: the sample is $height points high\n${r.sampleDot}")

  test("two samples of a legend have no common gradient, because they are in one page"):
    val Defined = """<linearGradient id="([^"]+)"""".r
    for n <- Notation.all do
      val ids = Legend.full(n).rows.flatMap(r => Defined.findAllMatchIn(r.sampleSvg.getOrElse("")).map(_.group(1)))
      assertEquals(ids.distinct, ids, n.id)
    // Without a gradient in some legend, this test proves nothing.
    assert(Legend.full(CallGraph.notation).rows.exists(_.sampleSvg.exists(_.contains("linearGradient"))))

  test("the full legend has a row for each grade of the nodes, and none for a grade of the arrows"):
    val rows = Legend.full(CallGraph.notation).rows
    assertEquals(rows.filter(r => Set("caller", "callee").contains(r.name)).map(_.part).distinct, Seq(LegendPart.Node))
    assertEquals(rows.count(_.name == "caller"), 1)
