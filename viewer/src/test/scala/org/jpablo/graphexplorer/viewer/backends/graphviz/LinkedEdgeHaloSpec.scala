package org.jpablo.graphexplorer.viewer.backends.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.VizJS
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** An arrow with a `tooltip`, a `URL` or an `href` gets its hit halo too.
  *
  * Graphviz puts the path of such an arrow in a link: `<g class="edge"><g id="a_edge1"><a xlink:title=…><path/>…`.
  * `addEdgeHitAreas` looked only for `g.edge > path`, so the arrow got no halo: a thin target for a click, and no
  * selection band (the band is drawn on the halo). Found on 2026-12-01 on a diagram where each arrow has a tooltip:
  * the selected arrows had no band.
  */
class LinkedEdgeHaloSpec extends FunSuite:

  private def draw(dot: String): Future[dom.svg.SVG] =
    VizJS.instance().toFuture.map(viz => Graphviz(viz).textToSvg(DotText(dot)).get.svg.ref)

  private val dot =
    """digraph G {
      |  a -> b [tooltip="a tip"];
      |  c -> d [URL="https://example.com/x"];
      |  e -> f [href="https://example.com/y", tooltip="both"];
      |  g -> h;
      |}""".stripMargin

  test("each arrow has exactly one hit halo, also an arrow in a link"):
    draw(dot).map: svg =>
      val edges = svg.querySelectorAll("g.edge").toSeq
      assertEquals(edges.size, 4)
      edges.foreach: e =>
        val halos = e.querySelectorAll(s"path.${SelectableElement.hitAreaClass}").length
        assertEquals(halos, 1, s"${e.id}: $halos halos")

  test("the halo of a linked arrow has the route of its path"):
    draw(dot).map: svg =>
      svg.querySelectorAll("g.edge").toSeq.foreach: e =>
        val path = e.querySelector(SelectableElement.splineSelector)
        val halo = e.querySelector(s"path.${SelectableElement.hitAreaClass}")
        assert(path != null && halo != null, s"${e.id}: no path or no halo")
        assertEquals(halo.getAttribute("d"), path.getAttribute("d"), e.id)
