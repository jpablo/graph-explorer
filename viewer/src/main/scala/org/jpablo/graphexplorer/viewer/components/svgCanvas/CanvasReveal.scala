package org.jpablo.graphexplorer.viewer.components.svgCanvas

import org.jpablo.graphexplorer.viewer.state.FitMargins
import org.jpablo.graphexplorer.viewer.utils.BBox

/** The move of the canvas that brings an element into the free part of the canvas. */
object CanvasReveal:

  /** The smallest space between the element and each edge of the canvas, in px. The toolbar of a selected element is at
    * the top. It shows only after the selection, so the top margin always has its space.
    */
  val MarginsPx: FitMargins = FitMargins(top = 56, right = 16, bottom = 16, left = 16)

  /** The space between the element and the legend card, in px. */
  val CardGapPx = 12.0

  /** The smallest move that brings `target` into the free part of a canvas of `boxW` x `boxH` px. A positive number
    * scrolls to the right or down, as a wheel event does. An element that is in the free part gives no move.
    *
    * The legend card is at the bottom-right corner (see [[CanvasFit.legendCardOver]]). Thus the free part is the space at
    * the left of the card and the space above the card. When the element has no room in these two, the move ignores the
    * card. An element that is larger than the canvas on an axis uses only its center on that axis.
    *
    * @param target  the box of the element, in px from the top-left corner of the canvas.
    * @param margins the space at each edge that the element stays out of.
    * @param card    the box of the open legend card, in px from the same corner.
    */
  def move(target: BBox, boxW: Double, boxH: Double, margins: FitMargins, card: Option[BBox]): (Double, Double) =
    val all = Space(margins.left, margins.top, boxW - margins.right, boxH - margins.bottom)
    // On each axis, the element itself, or its center when the element is too large.
    val (x, w) = all.across(target.x, target.width)
    val (y, h) = all.down(target.y, target.height)
    def moveTo(s: Space) = (shift(x, w, s.left, s.right), shift(y, h, s.top, s.bottom))
    val plain = moveTo(all)
    card.fold(plain): c =>
      val (left, top) = (x - plain._1, y - plain._2)
      val isClear =
        left + w <= c.x - CardGapPx || left >= c.x + c.width + CardGapPx ||
          top + h <= c.y - CardGapPx || top >= c.y + c.height + CardGapPx
      if isClear then plain
      else
        Seq(all.copy(right = all.right min (c.x - CardGapPx)), all.copy(bottom = all.bottom min (c.y - CardGapPx)))
          .filter(s => s.right - s.left >= w && s.bottom - s.top >= h)
          .map(moveTo)
          .minByOption((dx, dy) => math.hypot(dx, dy))
          .getOrElse(plain)

  private case class Space(left: Double, top: Double, right: Double, bottom: Double):
    def across(start: Double, length: Double): (Double, Double) = orCenter(start, length, right - left)
    def down(start: Double, length: Double): (Double, Double)   = orCenter(start, length, bottom - top)

  private def orCenter(start: Double, length: Double, room: Double): (Double, Double) =
    if length <= room then (start, length) else (start + length / 2, 0)

  /** The smallest move of the interval from `start` into the interval `from` to `to`. An interval with no room gives the
    * move to its middle.
    */
  private def shift(start: Double, length: Double, from: Double, to: Double): Double =
    if to - from < length then start + length / 2 - (from + to) / 2
    else if start < from then start - from
    else if start + length > to then start + length - to
    else 0
