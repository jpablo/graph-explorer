package org.jpablo.graphexplorer.viewer.models

/** The compass point of a drop in a box: a record cell, a table cell, or a plain node.
  *
  * The box is in Graphviz coordinates: `y` goes up, so the top side is `ury`. Along each side there is a band. Its
  * depth is 25% of the box size on that axis, but at most [[MaxBand]] points. A drop in the band of one side gives
  * that side (`n`, `e`, `s`, `w`). A drop in the bands of two sides gives the corner (`ne`, `se`, `sw`, `nw`). A drop
  * in the middle gives no compass point: Graphviz then picks the side. A drop out of the box counts as a drop on the
  * nearest point of the box, so it gives the nearest side or corner.
  */
object CompassZone:

  /** The maximum depth of a band, in points. */
  val MaxBand: Double = 12.0

  /** The part of the box size that sets the depth of a band. */
  val BandShare: Double = 0.25

  def at(llx: Double, lly: Double, urx: Double, ury: Double, x: Double, y: Double): Option[String] =
    val cx = x.max(llx).min(urx)
    val cy = y.max(lly).min(ury)
    val ns = side(lly, ury, cy, high = "n", low = "s")
    val ew = side(llx, urx, cx, high = "e", low = "w")
    Option(ns + ew).filter(_.nonEmpty)

  /** The depth of the bands on an axis where the box has the size `size`. */
  def band(size: Double): Double = (size * BandShare).min(MaxBand)

  /** The side of one axis: `high` near `max`, `low` near `min`, else an empty text. When the two bands overlap (a
    * small box), the nearer side wins.
    */
  private def side(min: Double, max: Double, v: Double, high: String, low: String): String =
    val band   = CompassZone.band(max - min)
    val toHigh = max - v
    val toLow  = v - min
    if toHigh < band && toHigh <= toLow then high
    else if toLow < band then low
    else ""
