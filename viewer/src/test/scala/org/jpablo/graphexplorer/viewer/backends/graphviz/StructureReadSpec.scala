package org.jpablo.graphexplorer.viewer.backends.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.VizJS
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import upickle.default.read

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The viewer reads the graph of a DOT text (`textToSimpleGraph`) with no layout.
  *
  * The read gives the nodes, the arrows, the groups and their attributes. A `dot` layout gives only the bounding box
  * of `dot_json` in addition, and the viewer does not read that box. On a big diagram the layout took about 2.4 s in
  * the browser on each load and on each edit, and the drawing then made a second layout of its own.
  *
  * `StructureAgreementSpec` (gx-core) shows on the whole corpus that the read with no layout gives the same graph.
  */
class StructureReadSpec extends FunSuite:

  override val munitTimeout = scala.concurrent.duration.Duration(120, "s")

  private def graphviz: Future[Graphviz] = VizJS.instance().toFuture.map(new Graphviz(_))

  /** A diagram that is big enough for a layout of some seconds: groups, and arrows that cross the groups. */
  private val big: String =
    // The layout became faster, so the diagram grew to keep the layout well above 50 ms: 12 groups of 10 nodes
    // took about 35 ms.
    val nGroups = 24
    val nNodes  = 12
    val groups =
      (0 until nGroups).map: g =>
        val nodes = (0 until nNodes).map(i => s"""    "n${g}_$i" [label="node $g $i"];""").mkString("\n")
        s"""  subgraph cluster_$g {\n    label="group $g";\n$nodes\n  }"""
    val arrows =
      for
        g <- 0 until nGroups
        i <- 0 until nNodes
      yield s"""  "n${g}_$i" -> "n${(g * 7 + i) % nGroups}_${(i * 3 + g) % nNodes}";"""
    s"digraph G {\n  rankdir=LR;\n${groups.mkString("\n")}\n${arrows.mkString("\n")}\n}"

  private def ms[A](body: => A): (A, Double) =
    val t = scala.scalajs.js.Date.now()
    val a = body
    (a, scala.scalajs.js.Date.now() - t)

  test("the read of a DOT text gives the same graph as the read through a layout"):
    graphviz.map: gv =>
      val viaLayout = read[SimpleGraph](ScalaGraphviz.renderFormats(big, Seq("dot_json")).output("dot_json"))
      val viaRead   = gv.textToSimpleGraph(big).get
      assertEquals(toViewerGraph(viaRead), toViewerGraph(viaLayout))

  test("the read of a DOT text does not lay out the graph"):
    graphviz.map: gv =>
      // One run of each first: the first run of a path also pays for the start of the JS engine.
      ScalaGraphviz.renderFormats(big, Seq("dot_json"))
      gv.textToSimpleGraph(big).get
      val (_, layoutMs) = ms(ScalaGraphviz.renderFormats(big, Seq("dot_json")))
      val (_, readMs)   = ms(gv.textToSimpleGraph(big).get)
      assert(layoutMs > 50, s"the layout took only $layoutMs ms: the diagram is too small for this test")
      assert(readMs * 5 < layoutMs, s"the read took $readMs ms, and a layout took $layoutMs ms: the read makes a layout")

  test("a text that is not DOT is still an error"):
    graphviz.map: gv =>
      assert(gv.textToSimpleGraph("digraph G { a -> }").isFailure)
