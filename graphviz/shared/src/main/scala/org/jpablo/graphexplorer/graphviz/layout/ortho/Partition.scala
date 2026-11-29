package org.jpablo.graphexplorer.graphviz.layout.ortho

import scala.collection.mutable.ArrayBuffer
import Trap.*

/** `lib/ortho/partition.c`: partition the free space around the node boxes
  * into rectangles. Two trapezoid decompositions (horizontal, and vertical
  * through a 90 degree flip) are intersected pairwise.
  *
  * The C code also builds monotone polygons (`make_new_monotone_poly`). That
  * data does not go into the result, and it does not change the traversal,
  * so this port does not keep it. */
private[ortho] object Partition:

  private val NPOINTS = 4 // only rectangles

  private val TR_FROM_UP = 1 // for the traverse direction
  private val TR_FROM_DN = 2

  /** musl `drand48` (emscripten libc, the oracle). The state is the 48-bit
    * linear congruential generator `X = a*X + c mod 2^48`. The result is
    * `X / 2^48`, which is exact in a double. */
  final class Rand48(seed: Int):
    private val A    = 0x5deece66dL
    private val C    = 0xbL
    private val Mask = (1L << 48) - 1
    // srand48: the high 32 bits are the seed, the low 16 bits are 0x330e
    private var x: Long = ((seed.toLong & 0xffffffffL) << 16 | 0x330eL) & Mask
    def next(): Double =
      x = (A * x + C) & Mask
      x.toDouble / (1L << 48).toDouble

  /** `convert`: the 4 corners of a box, counter-clockwise for the outer box
    * and clockwise for a node; `flip` turns the frame by 90 degrees. */
  private def convert(bb: BoxF, flip: Boolean, ccw: Boolean): Array[PointF] =
    val pts = new Array[PointF](4)
    pts(0) = PointF(bb.llx, bb.lly)
    pts(2) = PointF(bb.urx, bb.ury)
    if ccw then
      pts(1) = PointF(bb.urx, bb.lly)
      pts(3) = PointF(bb.llx, bb.ury)
    else
      pts(1) = PointF(bb.llx, bb.ury)
      pts(3) = PointF(bb.urx, bb.lly)
    if flip then
      var i = 0
      while i < NPOINTS do
        pts(i) = PointF(-pts(i).y, pts(i).x)
        i += 1
    pts

  /** `store`: link the 4 segments of one box into a cycle. */
  private def store(seg: Array[Segment], first: Int, pts: Array[PointF]): Int =
    val last = first + NPOINTS - 1
    var j = 0
    var i = first
    while i <= last do
      if i == first then
        seg(i).next = first + 1
        seg(i).prev = last
      else if i == last then
        seg(i).next = first
        seg(i).prev = last - 1
      else
        seg(i).next = i + 1
        seg(i).prev = i - 1
      seg(i).isInserted = false
      seg(i).v0 = pts(j)
      seg(seg(i).prev).v1 = pts(j)
      i += 1
      j += 1
    last + 1

  private def genSegments(cells: Array[BoxF], bb: BoxF, seg: Array[Segment], flip: Boolean): Unit =
    var i = 1
    i = store(seg, i, convert(bb, flip, true))
    var j = 0
    while j < cells.length do
      i = store(seg, i, convert(cells(j), flip, false))
      j += 1

  /** `generateRandomOrdering`: a random permutation of the segments 1..n. */
  private def generateRandomOrdering(n: Int, permute: Array[Int], rnd: Rand48): Unit =
    var i = 0
    while i < n do
      permute(i) = i + 1
      i += 1
    i = 0
    while i < n do
      val j = (i.toDouble + rnd.next() * (n - i).toDouble).toLong.toInt
      if j != i then
        val t = permute(i); permute(i) = permute(j); permute(j) = t
      i += 1

  /** `inside_polygon`: is the trapezoid a triangle inside the polygon? */
  private def insidePolygon(t: Trapezoid, seg: Array[Segment]): Boolean =
    val rseg = t.rseg
    if !t.isValid then false
    else if t.lseg <= 0 || t.rseg <= 0 then false
    else if (!isValidTrap(t.u0) && !isValidTrap(t.u1)) || (!isValidTrap(t.d0) && !isValidTrap(t.d1)) then
      greaterThan(seg(rseg).v1, seg(rseg).v0) // triangle
    else false

  /** `traverse_polygon`: visit all the trapezoids. The C code recurses and
    * does no work after its recursive calls, so an explicit stack that
    * pushes the calls in reverse order gives the same visit order. A stack
    * item is (trnum, from, dir). */
  private def traversePolygon(visited: Array[Boolean], decomp: ArrayBuffer[BoxF],
                              seg: Array[Segment], tr: Traps, trStart: Int, from0: Int,
                              flip: Boolean, dir0: Int): Unit =
    val stack = ArrayBuffer.empty[(Int, Int, Int)]
    stack += ((trStart, from0, dir0))
    while stack.nonEmpty do
      val (trnum, from, dir) = stack.remove(stack.length - 1)
      if isValidTrap(trnum) && !visited(trnum) then
        val t = tr(trnum)
        visited(trnum) = true

        if t.hi.y > t.lo.y + C_EPS && fpEqual(seg(t.lseg).v0.x, seg(t.lseg).v1.x) &&
           fpEqual(seg(t.rseg).v0.x, seg(t.rseg).v1.x) then
          val newbox =
            if flip then BoxF(t.lo.y, -seg(t.rseg).v0.x, t.hi.y, -seg(t.lseg).v0.x)
            else BoxF(seg(t.lseg).v0.x, t.lo.y, seg(t.rseg).v0.x, t.hi.y)
          decomp += newbox

        // the calls in the C order
        val calls = ArrayBuffer.empty[(Int, Int, Int)]
        inline def up(n: Int): Unit = calls += ((n, trnum, TR_FROM_UP))
        inline def dn(n: Int): Unit = calls += ((n, trnum, TR_FROM_DN))

        // special cases for triangles with cusps at the opposite ends
        if !isValidTrap(t.u0) && !isValidTrap(t.u1) then
          if isValidTrap(t.d0) && isValidTrap(t.d1) then // downward opening triangle
            if from == t.d1 then { up(t.d1); up(t.d0) }
            else { up(t.d0); up(t.d1) }
          else
            // just traverse all neighbours
            dn(t.u0); dn(t.u1); up(t.d0); up(t.d1)
        else if !isValidTrap(t.d0) && !isValidTrap(t.d1) then
          if isValidTrap(t.u0) && isValidTrap(t.u1) then // upward opening triangle
            if from == t.u1 then { dn(t.u1); dn(t.u0) }
            else { dn(t.u0); dn(t.u1) }
          else
            // just traverse all neighbours
            dn(t.u0); dn(t.u1); up(t.d0); up(t.d1)
        else if isValidTrap(t.u0) && isValidTrap(t.u1) then
          if isValidTrap(t.d0) && isValidTrap(t.d1) then // downward + upward cusps
            if (dir == TR_FROM_DN && t.d1 == from) || (dir == TR_FROM_UP && t.u1 == from) then
              dn(t.u1); up(t.d1); dn(t.u0); up(t.d0)
            else
              dn(t.u0); up(t.d0); dn(t.u1); up(t.d1)
          else // only downward cusp
            if equalTo(t.lo, seg(t.lseg).v1) then
              if dir == TR_FROM_UP && t.u0 == from then
                dn(t.u0); up(t.d0); dn(t.u1); up(t.d1)
              else
                dn(t.u1); up(t.d0); up(t.d1); dn(t.u0)
            else
              if dir == TR_FROM_UP && t.u1 == from then
                dn(t.u1); up(t.d1); up(t.d0); dn(t.u0)
              else
                dn(t.u0); up(t.d0); up(t.d1); dn(t.u1)
        else if isValidTrap(t.u0) || isValidTrap(t.u1) then // no downward cusp
          if isValidTrap(t.d0) && isValidTrap(t.d1) then // only upward cusp
            if equalTo(t.hi, seg(t.lseg).v0) then
              if !(dir == TR_FROM_DN && t.d0 == from) then
                dn(t.u1); up(t.d1); dn(t.u0); up(t.d0)
              else
                up(t.d0); dn(t.u0); dn(t.u1); up(t.d1)
            else
              if dir == TR_FROM_DN && t.d1 == from then
                up(t.d1); dn(t.u1); dn(t.u0); up(t.d0)
              else
                dn(t.u0); up(t.d0); dn(t.u1); up(t.d1)
          else // no cusp
            if equalTo(t.hi, seg(t.lseg).v0) && equalTo(t.lo, seg(t.rseg).v0) then
              if dir == TR_FROM_UP then
                dn(t.u0); dn(t.u1); up(t.d1); up(t.d0)
              else
                up(t.d1); up(t.d0); dn(t.u0); dn(t.u1)
            else if equalTo(t.hi, seg(t.rseg).v1) && equalTo(t.lo, seg(t.lseg).v1) then
              if dir == TR_FROM_UP then
                dn(t.u0); dn(t.u1); up(t.d1); up(t.d0)
              else
                up(t.d1); up(t.d0); dn(t.u0); dn(t.u1)
            else // no split possible
              dn(t.u0); up(t.d0); dn(t.u1); up(t.d1)

        var k = calls.length - 1
        while k >= 0 do
          stack += calls(k)
          k -= 1
    end while

  /** `monotonate_trapezoids`: collect the rectangles of the decomposition. */
  private def monotonateTrapezoids(seg: Array[Segment], tr: Traps, flip: Boolean,
                                   decomp: ArrayBuffer[BoxF]): Unit =
    val visited = new Array[Boolean](tr.size)
    // locate a trapezoid which lies inside the polygon and which is triangular
    var j = 0
    while j < tr.size && !insidePolygon(tr(j), seg) do j += 1
    val trStart = j
    if trStart < tr.size then
      if isValidTrap(tr(trStart).u0) then
        traversePolygon(visited, decomp, seg, tr, trStart, tr(trStart).u0, flip, TR_FROM_UP)
      else if isValidTrap(tr(trStart).d0) then
        traversePolygon(visited, decomp, seg, tr, trStart, tr(trStart).d0, flip, TR_FROM_DN)

  /** `rectIntersect`: the intersection of two boxes, if it is not empty. */
  private def rectIntersect(r0: BoxF, r1: BoxF): Option[BoxF] =
    val d = BoxF(fmax(r0.llx, r1.llx), fmax(r0.lly, r1.lly), fmin(r0.urx, r1.urx), fmin(r0.ury, r1.ury))
    if d.llx >= d.urx || d.lly >= d.ury then None else Some(d)

  // C fmax/fmin: no NaN here, so plain comparisons do the same
  private def fmax(a: Double, b: Double): Double = if a > b then a else b
  private def fmin(a: Double, b: Double): Double = if a < b then a else b

  /** `partition`: the rectangles of the free space inside `bb`. */
  def partition(cells: Array[BoxF], bb: BoxF): Vector[BoxF] =
    val nsegs   = 4 * (cells.length + 1)
    val segs    = Array.fill(nsegs + 1)(Segment())
    val permute = new Array[Int](nsegs)

    genSegments(cells, bb, segs, false)
    val rnd = Rand48(173) // srand48(173)
    generateRandomOrdering(nsegs, permute, rnd)
    val horTraps  = Trapezoid.constructTrapezoids(nsegs, segs, permute)
    val horDecomp = ArrayBuffer.empty[BoxF]
    monotonateTrapezoids(segs, horTraps, false, horDecomp)

    genSegments(cells, bb, segs, true)
    generateRandomOrdering(nsegs, permute, rnd)
    val verTraps   = Trapezoid.constructTrapezoids(nsegs, segs, permute)
    val vertDecomp = ArrayBuffer.empty[BoxF]
    monotonateTrapezoids(segs, verTraps, true, vertDecomp)

    val rs = Vector.newBuilder[BoxF]
    for i <- vertDecomp.indices; j <- horDecomp.indices do
      rectIntersect(vertDecomp(i), horDecomp(j)).foreach(rs += _)
    rs.result()

end Partition
