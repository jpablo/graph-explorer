package org.jpablo.graphexplorer.viewer.hub

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.hub.mermaid.MermaidClass
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.notation.{ClassDiagram, Value}
import org.scalacheck.Prop.{forAll, propBoolean}
import upickle.default.read

import scala.collection.immutable.VectorMap

/** "Lower" to level D and "lift" back (law L6): directly, and through the DOT text that the app saves and loads. */
class LoweringSpec extends ScalaCheckSuite:

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(500)

  private val n       = ClassDiagram.notation
  private val sources = HubCorpus.files("mermaid", ".mmd").map(f => MermaidClass.parse(HubCorpus.read(f)).toOption.get)

  /** The DOT text of `g` read again, on the path that the app uses for a DOT file. */
  private def throughDot(g: ViewerGraph): ViewerGraph =
    val result = ScalaGraphviz.renderFormats(viewerGraphToText(g, omitInternal = true), Seq("dot_json"))
    val json   = result.output.getOrElse("dot_json", throw AssertionError(s"parse failed: ${result.errors.mkString("; ")}"))
    dotJsonToViewerGraph(read[SimpleGraph](json))

  property("L6: lift(lower(m)) == m"):
    forAll(HubGen.model(sources, looks = true)): (_, m) =>
      Schema.check(n, m).isEmpty ==> {
        val back = Lowering.lift(n, Lowering.lower(n, m))
        (back == Right(m)) :| back.fold(_.mkString("; "), HubDiff(_, m))
      }

  // The model of the CI seed `YCi__OhiBL_5TgPqUc7g-kwQ01xfh0bJYFKy-RJv15C=`: a group look has a value of the graph.
  test("L6 keeps a group look value that is the same as a graph value"):
    val sameLook = SGraph(
      ClassDiagram.Id,
      look = VectorMap("tooltip" -> "red"),
      groups = VectorMap(
        "BaseShapes" -> Group("BaseShapes", "namespace", look = VectorMap("fillcolor" -> "#AABBCC", "tooltip" -> "red"))
      ),
      things = VectorMap("Kshape" -> Thing("Kshape", "class", group = Some("BaseShapes")))
    )
    // `direction` lowers to the graph attribute `rankdir`.
    val sameAttr = sameLook.copy(
      attrs = VectorMap("direction" -> Value.Text("LR")),
      groups = VectorMap("BaseShapes" -> Group("BaseShapes", "namespace", look = VectorMap("rankdir" -> "LR")))
    )
    for m <- Seq(sameLook, sameAttr) do
      assertEquals(Schema.check(n, m), Vector.empty)
      assertEquals(Lowering.lift(n, Lowering.lower(n, m)), Right(m))

  /** True when a group has a value of the graph: Graphviz gives each cluster the values of the graph, so the DOT path
    * cannot tell this value from an inherited one, and drops it.
    */
  private def inheritsAmbiguously(m: SGraph): Boolean =
    val graph = Lowering.lower(n, m).elements.graphAttributes.values.map((k, v) => k.value -> v.toString).toMap
    m.groups.values.exists(g => g.look.exists((k, v) => graph.get(k).contains(v)))

  /** True when the graph has a `fillcolor`: the style expansion of the `dot_json` reader of the app
    * (`VizViewerGraphElements.expandStyleAttributes`) drops it. This is a loss of the app, not of the hub.
    */
  private def graphFill(m: SGraph): Boolean = m.look.contains("fillcolor")

  /** True when two links have the same ends: the DOT writer of the app writes the arrows at the top of the graph in
    * the order of a hash map (`ViewerGraphElementsToText`), so the order of parallel arrows, and their keys `a->b#n`,
    * can change on the DOT path. This is a loss of the app, not of the hub.
    */
  private def parallel(m: SGraph): Boolean = m.links.values.groupBy(l => (l.from, l.to)).exists(_._2.size > 1)

  property("L6 through DOT: the DOT text of lower(m) lifts back to m"):
    forAll(HubGen.model(sources, looks = true)): (_, m) =>
      (Schema.check(n, m).isEmpty && !inheritsAmbiguously(m) && !graphFill(m) && !parallel(m)) ==> {
        val back = Lowering.lift(n, throughDot(Lowering.lower(n, m)))
        (back == Right(m)) :| back.fold(_.mkString("; "), HubDiff(_, m))
      }

  test("L6 on each model of the corpus, directly and through DOT"):
    for src <- sources do
      assertEquals(Lowering.lift(n, Lowering.lower(n, src.model)), Right(src.model))
      assertEquals(Lowering.lift(n, throughDot(Lowering.lower(n, src.model))), Right(src.model))

  test("the members are rows of the label, and each row has the trace of its part"):
    val m     = MermaidClass.parse("classDiagram\n  class A {\n    +int x\n    +run(a) int\n    -id$\n  }\n").toOption.get.model
    val g     = Lowering.lower(n, m)
    val label = g.nodes(NodeId("A")).attributes.values.collectFirst { case (k, v) if k.value == "label" => v.toString }.get
    assert(label.contains("""ID="attribute:0:A">+int x</TD>"""), label)
    assert(label.contains("""ID="method:1:A">+run(a) : int</TD>"""), label)
    assert(label.contains("""ID="attribute:2:A"><U>-id</U></TD>"""), label)
    val text = viewerGraphToText(g, omitInternal = true)
    assert(text.contains("notation=\"class-diagram\"") || text.contains("notation=class-diagram"), text)
    assert(text.contains("kind=\"class\"") || text.contains("kind=class"), text)

  test("the DOT path of the app drops a graph `fillcolor` (a loss of the app, not of the hub)"):
    val m = SGraph(ClassDiagram.Id, scala.collection.immutable.VectorMap.empty, scala.collection.immutable.VectorMap("fillcolor" -> "red"),
      scala.collection.immutable.VectorMap.empty, scala.collection.immutable.VectorMap("A" -> Thing("A", "class")))
    assertEquals(Lowering.lift(n, throughDot(Lowering.lower(n, m))).map(_.look), Right(scala.collection.immutable.VectorMap.empty[String, String]))
