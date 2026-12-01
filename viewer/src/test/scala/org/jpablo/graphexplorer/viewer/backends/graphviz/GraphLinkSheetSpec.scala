package org.jpablo.graphexplorer.viewer.backends.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.VizJS
import org.jpablo.graphexplorer.viewer.components.svgCanvas.CanvasFit
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The canvas finds the sheet of a graph with a `URL`, an `href` or a `tooltip`.
  *
  * For such a graph, Graphviz puts the sheet (the polygon of the background) and the graph label in a link:
  * `<g id="a_graph0"><a …><polygon …/>…</a></g>` (`emit_page` in `lib/common/emit.c`). The port of Graphviz did not
  * write that link before. The canvas looked for the sheet as a direct child of the root group, so with the link it
  * found no sheet. Then a fit put the sheet in the bounds of the drawing.
  */
class GraphLinkSheetSpec extends FunSuite:

  private def draw(dot: String): Future[dom.svg.SVG] =
    VizJS.instance().toFuture.map: viz =>
      Graphviz(viz).textToSvg(DotText(dot)).get.svg.ref

  private def rootOf(svg: dom.svg.SVG): dom.Element =
    val root = Option(svg.querySelector(":scope > g.graph"))
    assert(root.isDefined, s"no root group: ${svg.outerHTML.take(400)}")
    root.get

  private val linked = """digraph G { tooltip="About"; URL="https://example.com"; a -> b }"""
  private val plain  = """digraph G { a -> b }"""

  test("the sheet of a graph with a URL and a tooltip is in the link of the graph"):
    draw(linked).map: svg =>
      val root = rootOf(svg)
      val link = Option(root.querySelector(":scope > g > a"))
      assert(link.isDefined, s"precondition: the root group has no link: ${root.outerHTML.take(600)}")
      val sheet = Graphviz.sheetOf(root)
      assert(sheet.isDefined, "the canvas finds no sheet")
      assertEquals(sheet.get.tagName, "polygon")
      assertEquals(sheet.get.getAttribute("fill"), "white")
      assert(sheet.get.parentNode eq link.get, "the sheet is not the polygon in the link of the graph")
      assert(Graphviz.sheetBlockOf(root).exists(_ eq link.get.parentNode), "the block of the sheet is not the link group")
      assert(Graphviz.isGraphLink(link.get), "the link around the sheet is not the link of the graph")

  test("the sheet of a graph with no link is a child of the root group"):
    draw(plain).map: svg =>
      val root  = rootOf(svg)
      val sheet = Graphviz.sheetOf(root)
      assert(sheet.isDefined, "the canvas finds no sheet")
      assert(sheet.get.parentNode eq root, "the sheet is not a child of the root group")
      assert(Graphviz.sheetBlockOf(root).exists(_ eq sheet.get), "the block of the sheet is not the sheet")

  test("the link of a node or of a group is not the link of the graph"):
    draw("""digraph G { a [URL="https://example.com/a"]; subgraph cluster_c { URL="https://example.com/c"; b } }""").map: svg =>
      val root  = rootOf(svg)
      val links = svg.querySelectorAll("g.node a, g.cluster a").toSeq.collect { case e: dom.Element => e }
      assertEquals(links.size, 2, s"precondition: the node and the group have no links: ${root.outerHTML.take(800)}")
      links.foreach(l => assert(!Graphviz.isGraphLink(l), s"a link of an element is the link of the graph: ${l.outerHTML}"))
      assert(Graphviz.sheetOf(root).exists(_.parentNode eq root), "the sheet is not the child of the root group")

  test("a fit does not count the sheet in the link of the graph"):
    for
      withLink <- draw(linked)
      noLink   <- draw(plain)
    yield
      val box = dom.document.createElement("div")
      dom.document.body.appendChild(box)
      try
        box.appendChild(withLink)
        box.appendChild(noLink)
        val a = CanvasFit.drawingBounds(withLink)
        val b = CanvasFit.drawingBounds(noLink)
        assert(a.isDefined && b.isDefined, s"no bounds: $a, $b")
        // The sheet is 4 points larger than the drawing on each side (the pad of Graphviz).
        def near(x: Double, y: Double) = math.abs(x - y) < 0.5
        assert(
          near(a.get.x, b.get.x) && near(a.get.y, b.get.y) && near(a.get.width, b.get.width) &&
            near(a.get.height, b.get.height),
          s"the bounds with the link $a are not the bounds with no link $b"
        )
      finally box.remove()
