package org.jpablo.graphexplorer.viewer.backends.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.VizJS
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The drawing shows no tooltip with the name of the graph.
  *
  * Graphviz writes the name of the graph as a `<title>` in the root group of the svg, and the sheet of the drawing is
  * in that group. A browser shows a `<title>` as a native tooltip: when the pointer stayed on an empty part of the
  * drawing, the name showed, for example "callers of dspy4s.harness.kernel.SessionState.evolve". A native tooltip
  * draws above everything, so it covered an open menu of the toolbar (found on 2026-11-30).
  *
  * The titles of the nodes, the arrows and the groups stay: the app reads the ids from them.
  */
class GraphTitleTooltipSpec extends FunSuite:

  private def draw(dot: String): Future[dom.svg.SVG] =
    VizJS.instance().toFuture.map: viz =>
      Graphviz(viz).textToSvg(DotText(dot)).get.svg.ref

  /** The `<title>` children of the root group: the group directly under the svg. */
  private def rootTitles(svg: dom.svg.SVG): Seq[String] =
    svg.querySelectorAll(":scope > g > title").toSeq.map(_.textContent)

  test("the root group of the drawing has no title with the name of the graph"):
    draw("""digraph "callers of evolve" { a -> b }""").map: svg =>
      assertEquals(rootTitles(svg), Nil)

  test("the nodes, the arrows and the groups keep their titles"):
    draw("""digraph "my graph" { subgraph cluster_g { a } a -> b }""").map: svg =>
      val titles = svg.querySelectorAll("title").toSeq.map(_.textContent).toSet
      assert(Set("a", "b", "cluster_g").subsetOf(titles), s"titles: $titles")
      assert(titles.exists(_.contains("a") && titles.exists(_.contains("b"))), s"no arrow title: $titles")
