package org.jpablo.graphexplorer.graphviz.layout.ortho

import scala.collection.mutable.ArrayBuffer

/** The point type of lib/ortho (`pointf`). */
final case class PointF(x: Double, y: Double)

/** The box type of lib/ortho (`boxf`): lower-left and upper-right corners. */
final case class BoxF(llx: Double, lly: Double, urx: Double, ury: Double):
  def ll: PointF = PointF(llx, lly)

/** `trap.h`: the segment and trapezoid records and the C_EPS tests of the
  * trapezoid decomposition. */
private[ortho] object Trap:

  /** `C_EPS`: the tolerance for collinearity and left/right decisions. */
  val C_EPS = 1.0e-7

  /** The `SIZE_MAX` sentinel of a `size_t` trapezoid index. */
  val SizeMax: Int = -1

  /** `is_valid_trap`: the index is not 0 and not `SIZE_MAX`. */
  inline def isValidTrap(index: Int): Boolean = index != 0 && index != SizeMax

  inline def fpEqual(s: Double, t: Double): Boolean = math.abs(s - t) <= C_EPS

  def dfpCmp(f1: Double, f2: Double): Int =
    val d = f1 - f2
    if d < -C_EPS then -1
    else if d > C_EPS then 1
    else 0

  def equalTo(v0: PointF, v1: PointF): Boolean =
    fpEqual(v0.y, v1.y) && fpEqual(v0.x, v1.x)

  def greaterThan(v0: PointF, v1: PointF): Boolean =
    if v0.y > v1.y + C_EPS then true
    else if v0.y < v1.y - C_EPS then false
    else v0.x > v1.x

  /** `segment_t`. */
  final class Segment:
    var v0: PointF          = PointF(0, 0)
    var v1: PointF          = PointF(0, 0)
    var isInserted: Boolean = false
    var root0: Int          = 0
    var root1: Int          = 0
    var next: Int           = 0
    var prev: Int           = 0

  /** `trap_t`. A new trapezoid is all zero, as `(trap_t){0}` in C. */
  final class Trapezoid:
    var lseg: Int        = 0
    var rseg: Int        = 0
    var hi: PointF       = PointF(0, 0)
    var lo: PointF       = PointF(0, 0)
    var u0: Int          = 0
    var u1: Int          = 0
    var d0: Int          = 0
    var d1: Int          = 0
    var sink: Int        = 0
    var usave: Int       = 0
    var uside: Int       = 0
    var isValid: Boolean = false

    /** The struct copy of `traps_set(tr, i, traps_get(tr, j))`. */
    def copyFrom(o: Trapezoid): Unit =
      lseg = o.lseg; rseg = o.rseg; hi = o.hi; lo = o.lo
      u0 = o.u0; u1 = o.u1; d0 = o.d0; d1 = o.d1
      sink = o.sink; usave = o.usave; uside = o.uside; isValid = o.isValid

  /** `traps_t`: index 0 is a sentinel. */
  final class Traps:
    val buf = ArrayBuffer.empty[Trapezoid]
    def size: Int = buf.length
    def apply(i: Int): Trapezoid = buf(i)
    def newTrap(): Int =
      buf += Trapezoid()
      buf.length - 1

end Trap
