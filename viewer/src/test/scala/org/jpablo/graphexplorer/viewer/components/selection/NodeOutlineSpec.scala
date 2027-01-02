package org.jpablo.graphexplorer.viewer.components.selection

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.layout.BendPath.{NodeShape, Vec}
import org.jpablo.graphexplorer.gxcore.layout.OffsetOutline
import org.scalajs.dom

/** The outline of an element: the shape that the ring of the selection follows (see `NodeOutline`). */
class NodeOutlineSpec extends FunSuite:

  /** The outline of a node with the svg `content`. The node is in the document, because a path with arcs needs the
    * layout.
    */
  private def outlineOf(content: String): Option[NodeShape] =
    val box = dom.document.createElement("div")
    box.innerHTML = s"""<svg width="200" height="200"><g class="node" transform="translate(50, 60)">$content</g></svg>"""
    dom.document.body.appendChild(box)
    try NodeOutline.of(box.querySelector("g.node"))
    finally box.remove()

  private def rounded(b: (x: Double, y: Double, width: Double, height: Double)): Seq[Long] =
    Seq(b.x, b.y, b.width, b.height).map(math.round)

  private def boxOf(content: String): Option[Seq[Long]] = outlineOf(content).map(s => rounded(OffsetOutline.boxOf(s)))

  private def check(found: Any, expected: Any)(using CanEqual[Any, Any]): Unit =
    if found != expected then throw AssertionError(s"found $found, expected $expected")

  private given CanEqual[Any, Any] = CanEqual.derived

  test("a node with two circles has the outer circle"):
    val inner = """<ellipse cx="10" cy="20" rx="30" ry="30"/>"""
    val outer = """<ellipse cx="10" cy="20" rx="34" ry="34"/>"""
    check(outlineOf(inner + outer), Some(NodeShape.Ellipse(Vec(10, 20), 34, 34)))
    check(outlineOf(outer + inner), Some(NodeShape.Ellipse(Vec(10, 20), 34, 34)))

  test("a diamond has its four corners, and not its box"):
    outlineOf("""<polygon points="0,-20 40,0 0,20 -40,0 0,-20"/>""") match
      case Some(NodeShape.Polygon(ps)) => check(ps.toSet, Set(Vec(0, -20), Vec(40, 0), Vec(0, 20), Vec(-40, 0)))
      case other                       => throw AssertionError(s"$other is not a polygon")

  test("a rect with round corners has no sharp corner"):
    outlineOf("""<rect x="-40" y="-20" width="80" height="40" rx="10"/>""") match
      case Some(s @ NodeShape.Polygon(ps)) =>
        check(rounded(OffsetOutline.boxOf(s)), Seq(-40L, -20L, 80L, 40L))
        check(ps.exists(p => (p - Vec(40, 20)).length < 3), false)
      case other => throw AssertionError(s"$other is not a polygon")

  test("cells with no outer border have no outline: no shape covers the others"):
    val cells = """<polygon points="0,0 40,0 40,20 0,20"/><polygon points="0,20 40,20 40,60 0,60"/>"""
    check(outlineOf(cells), None)
    check(boxOf(cells + """<polygon points="-1,-1 41,-1 41,61 -1,61"/>"""), Some(Seq(-1L, -1L, 42L, 62L)))

  test("the label outside of the node is not in the outline"):
    check(boxOf("""<polygon points="0,0 40,0 40,20 0,20"/><text x="-60" y="40">outside</text>"""), Some(Seq(0L, 0L, 40L, 20L)))

  test("the marks of the selection, a hit band and a badge are not shapes of the node"):
    val big = """M-90,-90 L90,-90 L90,90 L-90,90 Z"""
    val chrome =
      s"""<path class="${SelectableElement.selectionRingClass}" d="$big"/><path class="${SelectableElement.selectionCasingClass}" d="$big"/>""" +
        s"""<path class="${SelectableElement.hitAreaClass}" d="$big"/>""" +
        s"""<g class="${SelectableElement.decorationClass}"><circle cx="0" cy="0" r="80"/></g>"""
    check(boxOf(chrome + """<polygon points="0,0 40,0 40,20 0,20"/>"""), Some(Seq(0L, 0L, 40L, 20L)))

  test("the outline is in the frame of the node: it has the translate of the shape and of its group"):
    check(
      boxOf("""<g transform="translate(5, 0)"><polygon transform="translate(-20, 10)" points="0,0 40,0 40,-20 0,-20"/></g>"""),
      Some(Seq(-15L, -10L, 40L, 20L))
    )

  test("a cylinder with arcs has the box of its path"):
    val cylinder = "M0,10 a40,10 0,0,0 80,0 a40,10 0,0,0 -80,0 l0,50 a40,10 0,0,0 80,0 l0,-50"
    check(boxOf(s"""<path transform="translate(-40, -35)" d="$cylinder"/>"""), Some(Seq(-40L, -35L, 80L, 70L)))

end NodeOutlineSpec
