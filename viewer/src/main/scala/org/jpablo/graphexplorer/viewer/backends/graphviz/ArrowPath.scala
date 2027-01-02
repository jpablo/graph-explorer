package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.gxcore.layout.BendPath
import org.jpablo.graphexplorer.gxcore.layout.BendPath.Cubic
import org.scalajs.dom

/** The path of an arrow in the SVG: its full path, and the path that the page shows.
  *
  * The two are the same for most arrows. A [[FinishStep]] can leave out parts of an arrow (a gap at a crossing). Then
  * the attribute `d` has the pieces that the page shows, and the mark [[FullAttr]] has the full path.
  *
  * The mark is there only while `d` shows pieces of that full path. Each write of an arrow path goes through this
  * object, so no old mark stays after a new path. Each tool that works with the route of an arrow (the drag of a bend
  * or of an end, the move of a node, the animation of a new layout, the place of a badge) reads [[full]]. Thus it does
  * not see the gaps.
  *
  * The hit halo of an arrow always has the full path, so a press in a gap hits the arrow.
  */
object ArrowPath:

  /** The mark with the full path, on a `path` element that shows only pieces of it. */
  private val FullAttr = "data-gx-full-path"

  /** The attributes that this object writes: a copy of them is the drawing of the path. */
  val attributes: Seq[String] = Seq("d", FullAttr)

  /** The full path data of `path`. None for an element with no path data. */
  def full(path: dom.Element): Option[String] =
    Option(path.getAttribute(FullAttr)).orElse(Option(path.getAttribute("d")))

  /** The segments of the full path. An element with no path of a Graphviz arrow gives no segment. */
  def segments(path: dom.Element): Vector[Cubic] =
    full(path).fold(Vector.empty)(BendPath.parsePath)

  /** Draw the whole path `d`. It is then the full path. */
  def draw(path: dom.Element, d: String): Unit =
    path.setAttribute("d", d)
    path.removeAttribute(FullAttr)

  /** Show only `pieces` of the path. The full path does not change. */
  def showPieces(path: dom.Element, pieces: Vector[Vector[Cubic]]): Unit =
    full(path).foreach: whole =>
      path.setAttribute(FullAttr, whole)
      path.setAttribute("d", pieces.map(BendPath.pathData).mkString)

  /** What the page shows for a path, and its full path. */
  final case class Shown private[ArrowPath] (values: Seq[(String, Option[String])])

  /** The look of `path` now, for a later [[restore]]. */
  def shown(path: dom.Element): Shown =
    Shown(attributes.map(name => name -> Option(path.getAttribute(name))))

  /** Put back a look of `path`. */
  def restore(path: dom.Element, shown: Shown): Unit =
    shown.values.foreach:
      case (name, Some(value)) => path.setAttribute(name, value)
      case (name, None)        => path.removeAttribute(name)

  /** Remove each mark in `root`: a copy of the drawing that no tool edits (a thumbnail, an export). The look stays. */
  def forget(root: dom.Element): Unit =
    root.querySelectorAll(s"[$FullAttr]").foreach(_.removeAttribute(FullAttr))

end ArrowPath
