package org.jpablo.graphexplorer.viewer.backends.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.VizJS
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** An arrow touches the rounded border of a node with `style=rounded`.
  *
  * Graphviz clips an arrow at the plain box of the node, also when the node draws rounded corners. An arrow that
  * leaves near a corner then starts in the empty space outside the round corner (found on 2026-12-01; native dot does
  * the same). The viewer moves each end of such an arrow along its curve to the rounded border. The layout itself does
  * not change.
  */
class RoundedArrowEndsSpec extends FunSuite:

  private def draw(dot: String): Future[dom.svg.SVG] =
    VizJS.instance().toFuture.map: viz =>
      val svg = Graphviz(viz).textToSvg(DotText(dot)).get.svg.ref
      dom.document.body.appendChild(svg) // getPointAtLength needs a rendered element
      svg

  private val dot =
    """digraph G {
      |  rankdir=LR;
      |  node [shape=box, style="rounded,filled", fillcolor=white];
      |  main -> inspect;
      |  main -> listText;
      |  main -> session;
      |}""".stripMargin

  /** The nearest distance from `(x, y)` to the outline of the node `name` (sampled from its drawn shape). */
  private def distanceToOutline(svg: dom.svg.SVG, name: String, x: Double, y: Double): Double =
    val node = svg.querySelectorAll("g.node").toSeq.find(_.querySelector("title").textContent == name).get
    val shape = node.querySelector("path, polygon").asInstanceOf[js.Dynamic]
    val len   = shape.getTotalLength().asInstanceOf[Double]
    (0 to 400).map { i =>
      val p = shape.getPointAtLength(len * i / 400)
      math.hypot(p.x.asInstanceOf[Double] - x, p.y.asInstanceOf[Double] - y)
    }.min

  test("each arrow starts on the rounded border of its tail node"):
    draw(dot).map: svg =>
      try
        svg.querySelectorAll("g.edge").toSeq.foreach: e =>
          val path  = e.querySelector(SelectableElement.splineSelector).asInstanceOf[js.Dynamic]
          val start = path.getPointAtLength(0)
          val d     = distanceToOutline(svg, "main", start.x.asInstanceOf[Double], start.y.asInstanceOf[Double])
          assert(d < 0.75, s"${e.querySelector("title").textContent}: the arrow starts $d units away from the border of main")
      finally svg.remove()

  // Graphviz stops the polygon tip of an arrowhead a small distance before the border of a FLAT side (about 1.5 to 1.8
  // units for the default arrow and pen), and the miter of the stroke fills that gap. A head at a rounded corner must
  // end at that same distance: not farther (a gap), and not nearer (the miter then goes over the border).
  private val FlatTipGap = (1.0, 2.0)

  test("each arrowhead tip ends as near to the rounded border as Graphviz ends it at a flat side"):
    draw(dot).map: svg =>
      try
        svg.querySelectorAll("g.edge").toSeq.foreach: e =>
          val title = e.querySelector("title").textContent
          val head  = title.split("->").last
          val poly  = e.querySelector("polygon").getAttribute("points").trim.split("\\s+").map(_.split(",").map(_.toDouble))
          val d     = poly.map(p => distanceToOutline(svg, head, p(0), p(1))).min
          assert(d >= FlatTipGap._1 && d <= FlatTipGap._2, s"$title: the arrowhead tip is $d units from the border of $head")
      finally svg.remove()

  // Found on 2026-12-28 in a call graph from top to bottom: an arrow from the port `s` of a low node started at
  // the top of the node, and it went through the name.
  Seq("TB" -> ("s", "n"), "BT" -> ("n", "s"), "LR" -> ("e", "w"), "RL" -> ("w", "e")).foreach: (rankdir, ports) =>
    test(s"rankdir=$rankdir: an arrow between ports starts and ends on the sides of its ports"):
      val (tail, head) = ports
      // The nodes are 32.4 points in the two directions: less than the longest move of an end (36 points).
      // The arrow has an id, as in the app: with ports, its title does not give its position.
      val small =
        s"""digraph G {
           |  rankdir=$rankdir;
           |  node [shape=box, style="rounded,filled", fillcolor=white, label="", fixedsize=true, width=0.45, height=0.45];
           |  a:$tail -> b:$head [id="arrow:a->b/1", arrowhead=none];
           |}""".stripMargin
      draw(small).map: svg =>
        try
          val path = svg.querySelector("g.edge").querySelector(SelectableElement.splineSelector).asInstanceOf[js.Dynamic]
          val len  = path.getTotalLength().asInstanceOf[Double]
          def check(node: String, port: String, at: Double): Unit =
            val shape = svg.querySelectorAll("g.node").toSeq.find(_.querySelector("title").textContent == node).get
            val box   = shape.querySelector("path").asInstanceOf[dom.svg.Path].getBBox()
            val p     = path.getPointAtLength(at)
            val (x, y) = (p.x.asInstanceOf[Double], p.y.asInstanceOf[Double])
            val gap = port match
              case "n" => y - box.y
              case "s" => y - (box.y + box.height)
              case "w" => x - box.x
              case _   => x - (box.x + box.width)
            assert(math.abs(gap) < 0.5, s"the arrow is $gap units from the side $port of $node")
          check("a", tail, 0)
          check("b", head, len)
        finally svg.remove()
