package org.jpablo.graphexplorer.viewer.components.svgCanvas

import org.jpablo.graphexplorer.viewer.components.selection.{NodeElement, SelectableElement}
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.jpablo.graphexplorer.viewer.utils.{BBox, ClientPoint}
import org.scalajs.dom

import scala.scalajs.js

/** Shows the new-arrow controls of the selected node only while the pointer is on the node, or on the way from the node
  * to a control.
  *
  * The controls stay in the drawing, and the stylesheet hides each one that does not have [[ArrowControlHover.shownClass]].
  * A screen with no hover (a touch screen) always shows them: there, no other action can show them.
  *
  * The controls stand outside of the node, thus the pointer must leave the node to reach one. This is why the area that
  * keeps them is larger than the area that shows them (see [[ArrowControlHover.isShown]]).
  *
  * The listeners are on the svg element, as for `CountBadges.installHover`: one set for each svg element, and it covers
  * each layout that renders in it.
  */
final class ArrowControlHover(root: dom.Element, mainGroup: dom.Element):
  import ArrowControlHover.*

  /** The selected node, when it is the only selected element. */
  private var node: Option[dom.Element] = None

  /** The controls of [[node]] in the drawing now. A drag removes them. */
  private var controls: Seq[dom.Element] = Nil

  /** True while the controls of [[node]] show. */
  private var shown = false

  /** The element under the pointer at its last move. */
  private var lastTarget: Option[dom.Element] = None

  root.addEventListener("mousemove", ((e: dom.MouseEvent) => moved(e)): js.Function1[dom.MouseEvent, Unit])
  root.addEventListener("mouseleave", ((_: dom.MouseEvent) => left()): js.Function1[dom.MouseEvent, Unit])

  /** Call it after each build of the controls. The new controls of the same node keep the state: a press on a control
    * builds them again, and they must not go away under the pointer.
    *
    * This runs after the writes of a change of the selection. Thus it reads no layout: for a new node, it only asks if
    * the pointer was on the node at its last move.
    */
  def controlsBuilt(selected: Option[SelectableElement]): Unit =
    val next = selected.collect { case n: NodeElement => n.ref: dom.Element }
    if !(next.toSeq.sameElements(node.toSeq)) then
      node = next
      shown = next.exists(n => lastTarget.exists(n.contains))
    controls = mainGroup.querySelectorAllT[dom.Element](s"g.$controlClass")
    write()

  private def moved(e: dom.MouseEvent): Unit =
    lastTarget = e.target match
      case t: dom.Element => Some(t)
      case _              => None
    // During a press, the canvas is in a drag or in a pan: it removes the controls itself, and a read of a box after the
    // writes of the drag costs a layout.
    if e.buttons == 0 && controls.nonEmpty then
      for n <- node do
        // The boxes of the controls are read only when they can keep the state.
        val boxes = if shown then controls.map(screenBox) else Nil
        set(isShown(ClientPoint(e.clientX, e.clientY), screenBox(n), boxes, shown))

  private def left(): Unit =
    lastTarget = None
    set(false)

  private def set(next: Boolean): Unit =
    if next != shown then
      shown = next
      write()

  private def write(): Unit =
    controls.foreach: c =>
      if shown then c.classList.add(shownClass) else c.classList.remove(shownClass)

object ArrowControlHover:

  /** The class of each new-arrow control. */
  val controlClass = "new-arrow-control"

  /** The class of a control that shows. */
  val shownClass = "gx-control-shown"

  /** How far outside of its area the pointer counts as in it, in client px. The mark of the selection is in this margin,
    * so the pointer on the ring is on the node.
    */
  private[svgCanvas] val MarginPx = 6.0

  /** True when the controls show, for a pointer at `p`. `node` and `controls` are boxes on the screen.
    *
    * Hidden controls show when the pointer comes to the node. Controls that show stay while the pointer is in the box
    * that holds the node and the controls.
    */
  private[svgCanvas] def isShown(p: ClientPoint, node: BBox, controls: Seq[BBox], shownBefore: Boolean): Boolean =
    val boxes  = if shownBefore then node +: controls else Seq(node)
    val left   = boxes.map(_.x).min - MarginPx
    val top    = boxes.map(_.y).min - MarginPx
    val right  = boxes.map(b => b.x + b.width).max + MarginPx
    val bottom = boxes.map(b => b.y + b.height).max + MarginPx
    left <= p.x && p.x <= right && top <= p.y && p.y <= bottom

  private def screenBox(e: dom.Element): BBox =
    val r = e.getBoundingClientRect()
    BBox(r.left, r.top, r.width, r.height)
