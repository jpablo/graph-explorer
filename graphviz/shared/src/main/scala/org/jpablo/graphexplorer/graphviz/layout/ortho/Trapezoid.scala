package org.jpablo.graphexplorer.graphviz.layout.ortho

import scala.collection.mutable.ArrayBuffer
import Trap.*

/** `lib/ortho/trapezoid.c`: Seidel's randomized trapezoid decomposition.
  *
  * A 1:1 transcription. The C `size_t` indices are `Int` here, and the C
  * `SIZE_MAX` sentinel is [[Trap.SizeMax]]. The order of the operations and
  * all C_EPS tests are as in C. */
private[ortho] object Trapezoid:

  private val T_X    = 1
  private val T_Y    = 2
  private val T_SINK = 3

  private val FIRSTPT = 1
  private val LASTPT  = 2

  private val S_LEFT  = 1
  private val S_RIGHT = 2

  private def cross(v0: PointF, v1: PointF, v2: PointF): Double =
    (v1.x - v0.x) * (v2.y - v0.y) - (v1.y - v0.y) * (v2.x - v0.x)

  /** `qnode_t`. A new node is all zero, as `(qnode_t){0}` in C. */
  private final class QNode:
    var nodetype: Int = 0
    var segnum: Int   = 0
    var yval: PointF  = PointF(0, 0)
    var trnum: Int    = 0
    var parent: Int   = 0
    var left: Int     = 0
    var right: Int    = 0

  private final class QNodes:
    val buf = ArrayBuffer.empty[QNode]
    def apply(i: Int): QNode = buf(i)
    def newNode(): Int =
      buf += QNode()
      buf.length - 1

  /** `max_`: the higher of the two points. */
  private def max_(v0: PointF, v1: PointF): PointF =
    if v0.y > v1.y + C_EPS then v0
    else if fpEqual(v0.y, v1.y) then
      if v0.x > v1.x + C_EPS then v0 else v1
    else v1

  /** `min_`: the lower of the two points. */
  private def min_(v0: PointF, v1: PointF): PointF =
    if v0.y < v1.y - C_EPS then v0
    else if fpEqual(v0.y, v1.y) then
      if v0.x < v1.x then v0 else v1
    else v1

  private def greaterThanEqualTo(v0: PointF, v1: PointF): Boolean =
    greaterThan(v0, v1) || equalTo(v0, v1)

  private def lessThan(v0: PointF, v1: PointF): Boolean =
    !greaterThanEqualTo(v0, v1)

  /** `init_query_structure`: the first segment, 4 trapezoids and 7 nodes. */
  private def initQueryStructure(segnum: Int, seg: Array[Segment], tr: Traps, qs: QNodes): Int =
    val s = seg(segnum)

    val i1 = qs.newNode()
    qs(i1).nodetype = T_Y
    qs(i1).yval = max_(s.v0, s.v1)
    val root = i1

    val i2 = qs.newNode()
    qs(i1).right = i2
    qs(i2).nodetype = T_SINK
    qs(i2).parent = i1

    val i3 = qs.newNode()
    qs(i1).left = i3
    qs(i3).nodetype = T_Y
    qs(i3).yval = min_(s.v0, s.v1)
    qs(i3).parent = i1

    val i4 = qs.newNode()
    qs(i3).left = i4
    qs(i4).nodetype = T_SINK
    qs(i4).parent = i3

    val i5 = qs.newNode()
    qs(i3).right = i5
    qs(i5).nodetype = T_X
    qs(i5).segnum = segnum
    qs(i5).parent = i3

    val i6 = qs.newNode()
    qs(i5).left = i6
    qs(i6).nodetype = T_SINK
    qs(i6).parent = i5

    val i7 = qs.newNode()
    qs(i5).right = i7
    qs(i7).nodetype = T_SINK
    qs(i7).parent = i5

    val t1 = tr.newTrap() // middle left
    val t2 = tr.newTrap() // middle right
    val t3 = tr.newTrap() // bottom-most
    val t4 = tr.newTrap() // topmost

    tr(t1).hi = qs(i1).yval
    tr(t2).hi = qs(i1).yval
    tr(t4).lo = qs(i1).yval
    tr(t1).lo = qs(i3).yval
    tr(t2).lo = qs(i3).yval
    tr(t3).hi = qs(i3).yval
    tr(t4).hi = PointF(Double.MaxValue, Double.MaxValue)
    tr(t3).lo = PointF(-Double.MaxValue, -Double.MaxValue)
    tr(t1).rseg = segnum
    tr(t2).lseg = segnum
    tr(t1).u0 = t4
    tr(t2).u0 = t4
    tr(t1).d0 = t3
    tr(t2).d0 = t3
    tr(t4).d0 = t1
    tr(t3).u0 = t1
    tr(t4).d1 = t2
    tr(t3).u1 = t2

    tr(t1).sink = i6
    tr(t2).sink = i7
    tr(t3).sink = i4
    tr(t4).sink = i2

    tr(t1).isValid = true
    tr(t2).isValid = true
    tr(t3).isValid = true
    tr(t4).isValid = true

    qs(i2).trnum = t4
    qs(i4).trnum = t3
    qs(i6).trnum = t1
    qs(i7).trnum = t2

    s.isInserted = true
    root

  /** `is_left_of`: is the vertex `v` left of segment `segnum`? */
  private[ortho] def isLeftOf(segnum: Int, seg: Array[Segment], v: PointF): Boolean =
    val s = seg(segnum)
    val area =
      if greaterThan(s.v1, s.v0) then // segment going upwards
        if fpEqual(s.v1.y, v.y) then (if v.x < s.v1.x then 1.0 else -1.0)
        else if fpEqual(s.v0.y, v.y) then (if v.x < s.v0.x then 1.0 else -1.0)
        else cross(s.v0, s.v1, v)
      else // v0 > v1
        if fpEqual(s.v1.y, v.y) then (if v.x < s.v1.x then 1.0 else -1.0)
        else if fpEqual(s.v0.y, v.y) then (if v.x < s.v0.x then 1.0 else -1.0)
        else cross(s.v1, s.v0, v)
    area > 0.0

  /** `inserted`: is the given endpoint of the segment already inserted? */
  private def inserted(segnum: Int, seg: Array[Segment], whichpt: Int): Boolean =
    if whichpt == FIRSTPT then seg(seg(segnum).prev).isInserted
    else seg(seg(segnum).next).isInserted

  /** `locate_endpoint`: the trapezoid that holds the point `v`. The C tail
    * recursion is a loop here. */
  private def locateEndpoint(v: PointF, vo: PointF, r0: Int, seg: Array[Segment], qs: QNodes): Int =
    var r = r0
    var result = -2
    while result == -2 do
      val rptr = qs(r)
      rptr.nodetype match
        case T_SINK => result = rptr.trnum
        case T_Y =>
          if greaterThan(v, rptr.yval) then r = rptr.right // above
          else if equalTo(v, rptr.yval) then // the point is already inserted
            if greaterThan(vo, rptr.yval) then r = rptr.right // above
            else r = rptr.left // below
          else r = rptr.left // below
        case T_X =>
          if equalTo(v, seg(rptr.segnum).v0) || equalTo(v, seg(rptr.segnum).v1) then
            if fpEqual(v.y, vo.y) then // horizontal segment
              if vo.x < v.x then r = rptr.left // left
              else r = rptr.right // right
            else if isLeftOf(rptr.segnum, seg, vo) then r = rptr.left // left
            else r = rptr.right // right
          else if isLeftOf(rptr.segnum, seg, v) then r = rptr.left // left
          else r = rptr.right // right
        case _ => throw IllegalStateException("locate_endpoint: bad node type")
    result

  /** `merge_trapezoids`: merge the trapezoids that flank the new segment and
    * that its insertion divided. */
  private def mergeTrapezoids(segnum: Int, tfirst: Int, tlast: Int, side: Int, tr: Traps, qs: QNodes): Unit =
    // First merge polys on the LHS
    var t = tfirst
    while isValidTrap(t) && greaterThanEqualTo(tr(t).lo, tr(tlast).lo) do
      var tnext = 0
      val cond =
        if side == S_LEFT then
          { tnext = tr(t).d0; isValidTrap(tnext) && tr(tnext).rseg == segnum } ||
          { tnext = tr(t).d1; isValidTrap(tnext) && tr(tnext).rseg == segnum }
        else
          { tnext = tr(t).d0; isValidTrap(tnext) && tr(tnext).lseg == segnum } ||
          { tnext = tr(t).d1; isValidTrap(tnext) && tr(tnext).lseg == segnum }

      if cond then
        if tr(t).lseg == tr(tnext).lseg && tr(t).rseg == tr(tnext).rseg then // good neighbors
          // merge them: use the upper node as the new node, i.e. t
          val ptnext = qs(tr(tnext).sink).parent

          if qs(ptnext).left == tr(tnext).sink then qs(ptnext).left = tr(t).sink
          else qs(ptnext).right = tr(t).sink // redirect parent

          // change the upper neighbours of the lower trapezoids
          tr(t).d0 = tr(tnext).d0
          if isValidTrap(tr(t).d0) then
            if tr(tr(t).d0).u0 == tnext then tr(tr(t).d0).u0 = t
            else if tr(tr(t).d0).u1 == tnext then tr(tr(t).d0).u1 = t

          tr(t).d1 = tr(tnext).d1
          if isValidTrap(tr(t).d1) then
            if tr(tr(t).d1).u0 == tnext then tr(tr(t).d1).u0 = t
            else if tr(tr(t).d1).u1 == tnext then tr(tr(t).d1).u1 = t

          tr(t).lo = tr(tnext).lo
          tr(tnext).isValid = false // invalidate the lower trapezium
        else // not good neighbours
          t = tnext
      else // do not satisfy the outer if
        t = tnext
    end while

  /** `update_trapezoid`. */
  private def updateTrapezoid(s: Segment, seg: Array[Segment], tr: Traps, t: Int, tn: Int): Unit =
    if isValidTrap(tr(t).u0) && isValidTrap(tr(t).u1) then
      // continuation of a chain from above
      if isValidTrap(tr(t).usave) then // three upper neighbours
        if tr(t).uside == S_LEFT then
          tr(tn).u0 = tr(t).u1
          tr(t).u1 = SizeMax
          tr(tn).u1 = tr(t).usave

          tr(tr(t).u0).d0 = t
          tr(tr(tn).u0).d0 = tn
          tr(tr(tn).u1).d0 = tn
        else // intersects in the right
          tr(tn).u1 = SizeMax
          tr(tn).u0 = tr(t).u1
          tr(t).u1 = tr(t).u0
          tr(t).u0 = tr(t).usave

          tr(tr(t).u0).d0 = t
          tr(tr(t).u1).d0 = t
          tr(tr(tn).u0).d0 = tn

        tr(t).usave = 0
        tr(tn).usave = 0
      else // no usave: the simple case
        tr(tn).u0 = tr(t).u1
        tr(t).u1 = SizeMax
        tr(tn).u1 = SizeMax
        tr(tr(tn).u0).d0 = tn
    else
      // fresh segment or upward cusp
      val tmpU = tr(t).u0
      val td0  = tr(tmpU).d0
      if isValidTrap(td0) && isValidTrap(tr(tmpU).d1) then
        // upward cusp
        if tr(td0).rseg > 0 && !isLeftOf(tr(td0).rseg, seg, s.v1) then
          tr(t).u0 = SizeMax
          tr(t).u1 = SizeMax
          tr(tn).u1 = SizeMax
          tr(tr(tn).u0).d1 = tn
        else // cusp going leftwards
          tr(tn).u0 = SizeMax
          tr(tn).u1 = SizeMax
          tr(t).u1 = SizeMax
          tr(tr(t).u0).d0 = t
      else // fresh segment
        tr(tr(t).u0).d0 = t
        tr(tr(t).u0).d1 = tn

  /** The struct copy `s = seg[segnum]` of `add_segment`. */
  private def copySeg(o: Segment): Segment =
    val s = Segment()
    s.v0 = o.v0; s.v1 = o.v1; s.isInserted = o.isInserted
    s.root0 = o.root0; s.root1 = o.root1; s.next = o.next; s.prev = o.prev
    s

  /** The endpoint insertion of `add_segment` (the same code for v0 and v1):
    * split the trapezoid `tu` that holds `v` at `v`. Returns (tu, tl). */
  private def splitAt(v: PointF, vo: PointF, root: Int, segnum: Int,
                      seg: Array[Segment], tr: Traps, qs: QNodes): (Int, Int) =
    val tu = locateEndpoint(v, vo, root, seg, qs)
    val tl = tr.newTrap() // tl is the new lower trapezoid
    tr(tl).copyFrom(tr(tu))
    tr(tu).lo = v
    tr(tl).hi = v
    tr(tu).d0 = tl
    tr(tu).d1 = 0
    tr(tl).u0 = tu
    tr(tl).u1 = 0

    var tmpD = tr(tl).d0
    if isValidTrap(tmpD) && tr(tmpD).u0 == tu then tr(tmpD).u0 = tl
    tmpD = tr(tl).d0
    if isValidTrap(tmpD) && tr(tmpD).u1 == tu then tr(tmpD).u1 = tl

    tmpD = tr(tl).d1
    if isValidTrap(tmpD) && tr(tmpD).u0 == tu then tr(tmpD).u0 = tl
    tmpD = tr(tl).d1
    if isValidTrap(tmpD) && tr(tmpD).u1 == tu then tr(tmpD).u1 = tl

    // update the query structure and obtain the sinks for the two trapezoids
    val i1 = qs.newNode() // upper trapezoid sink
    val i2 = qs.newNode() // lower trapezoid sink
    val sk = tr(tu).sink

    qs(sk).nodetype = T_Y
    qs(sk).yval = v
    qs(sk).segnum = segnum
    qs(sk).left = i2
    qs(sk).right = i1

    qs(i1).nodetype = T_SINK
    qs(i1).trnum = tu
    qs(i1).parent = sk

    qs(i2).nodetype = T_SINK
    qs(i2).trnum = tl
    qs(i2).parent = sk

    tr(tu).sink = i1
    tr(tl).sink = i2
    (tu, tl)

  /** `add_segment`: thread a segment into the trapezoidation. */
  private def addSegment(segnum: Int, seg: Array[Segment], tr: Traps, qs: QNodes): Unit =
    var tfirst  = 0
    var tlast   = 0
    var tfirstr = 0
    var tlastr  = 0
    var tribot  = false

    val s = copySeg(seg(segnum))
    val isSwapped =
      if greaterThan(s.v1, s.v0) then // get higher vertex in v0
        val tv = s.v0; s.v0 = s.v1; s.v1 = tv
        val tr0 = s.root0; s.root0 = s.root1; s.root1 = tr0
        true
      else false

    if !inserted(segnum, seg, if isSwapped then LASTPT else FIRSTPT) then
      // insert v0 in the tree
      tfirst = splitAt(s.v0, s.v1, s.root0, segnum, seg, tr, qs)._2
    else // v0 already present: get the topmost intersecting trapezoid
      tfirst = locateEndpoint(s.v0, s.v1, s.root0, seg, qs)

    if !inserted(segnum, seg, if isSwapped then FIRSTPT else LASTPT) then
      // insert v1 in the tree
      tlast = splitAt(s.v1, s.v0, s.root1, segnum, seg, tr, qs)._1
    else // v1 already present: get the lowermost intersecting trapezoid
      tlast = locateEndpoint(s.v1, s.v0, s.root1, seg, qs)
      tribot = true

    // Thread the segment into the query tree creating a new X-node. First,
    // split all the trapezoids which are intersected by s into two.
    var t = tfirst // topmost trapezoid
    var stop = false
    while !stop && isValidTrap(t) && greaterThanEqualTo(tr(t).lo, tr(tlast).lo) do
      // traverse from top to bottom
      val sk = tr(t).sink
      val i1 = qs.newNode() // left trapezoid sink
      val i2 = qs.newNode() // right trapezoid sink

      qs(sk).nodetype = T_X
      qs(sk).segnum = segnum
      qs(sk).left = i1
      qs(sk).right = i2

      qs(i1).nodetype = T_SINK // left trapezoid (use existing one)
      qs(i1).trnum = t
      qs(i1).parent = sk

      qs(i2).nodetype = T_SINK // right trapezoid (allocate new)
      val tn = tr.newTrap()
      qs(i2).trnum = tn
      tr(tn).isValid = true
      qs(i2).parent = sk

      if t == tfirst then tfirstr = tn
      if equalTo(tr(t).lo, tr(tlast).lo) then tlastr = tn

      tr(tn).copyFrom(tr(t))
      tr(t).sink = i1
      tr(tn).sink = i2
      val tSav  = t
      val tnSav = tn

      if !isValidTrap(tr(t).d0) && !isValidTrap(tr(t).d1) then // case cannot arise
        System.err.println("add_segment: error")
        stop = true
      else if isValidTrap(tr(t).d0) && !isValidTrap(tr(t).d1) then
        // only one trapezoid below: partition t into two and make the two
        // resulting trapezoids t and tn the upper neighbours of the sole
        // lower trapezoid
        updateTrapezoid(s, seg, tr, t, tn)

        if fpEqual(tr(t).lo.y, tr(tlast).lo.y) && fpEqual(tr(t).lo.x, tr(tlast).lo.x) && tribot then
          // bottom forms a triangle
          val tmptriseg = if isSwapped then seg(segnum).prev else seg(segnum).next
          if tmptriseg > 0 && isLeftOf(tmptriseg, seg, s.v0) then
            // L-R downward cusp
            tr(tr(t).d0).u0 = t
            tr(tn).d0 = SizeMax
            tr(tn).d1 = SizeMax
          else
            // R-L downward cusp
            tr(tr(tn).d0).u1 = tn
            tr(t).d0 = SizeMax
            tr(t).d1 = SizeMax
        else
          val td = tr(t).d0
          if isValidTrap(tr(td).u0) && isValidTrap(tr(td).u1) then
            if tr(td).u0 == t then // passes through LHS
              tr(td).usave = tr(td).u1
              tr(td).uside = S_LEFT
            else
              tr(td).usave = tr(td).u0
              tr(td).uside = S_RIGHT
          tr(td).u0 = t
          tr(td).u1 = tn

        t = tr(t).d0
      else if !isValidTrap(tr(t).d0) && isValidTrap(tr(t).d1) then
        // only one trapezoid below
        updateTrapezoid(s, seg, tr, t, tn)

        if fpEqual(tr(t).lo.y, tr(tlast).lo.y) && fpEqual(tr(t).lo.x, tr(tlast).lo.x) && tribot then
          // bottom forms a triangle
          val tmptriseg = if isSwapped then seg(segnum).prev else seg(segnum).next
          if tmptriseg > 0 && isLeftOf(tmptriseg, seg, s.v0) then
            // L-R downward cusp
            tr(tr(t).d1).u0 = t
            tr(tn).d0 = SizeMax
            tr(tn).d1 = SizeMax
          else
            // R-L downward cusp
            tr(tr(tn).d1).u1 = tn
            tr(t).d0 = SizeMax
            tr(t).d1 = SizeMax
        else
          val td = tr(t).d1
          if isValidTrap(tr(td).u0) && isValidTrap(tr(td).u1) then
            if tr(td).u0 == t then // passes through LHS
              tr(td).usave = tr(td).u1
              tr(td).uside = S_LEFT
            else
              tr(td).usave = tr(td).u0
              tr(td).uside = S_RIGHT
          tr(td).u0 = t
          tr(td).u1 = tn

        t = tr(t).d1
      else
        // two trapezoids below: find out which one this segment intersects
        // and proceed down that one
        var iD0 = false
        if fpEqual(tr(t).lo.y, s.v0.y) then
          if tr(t).lo.x > s.v0.x then iD0 = true
        else
          val y0 = tr(t).lo.y
          val yt = (y0 - s.v0.y) / (s.v1.y - s.v0.y)
          val tmppt = PointF(s.v0.x + yt * (s.v1.x - s.v0.x), y0)
          if lessThan(tmppt, tr(t).lo) then iD0 = true

        // check continuity from the top so that the lower-neighbour values
        // are properly filled for the upper trapezoid
        updateTrapezoid(s, seg, tr, t, tn)

        val tnext =
          if fpEqual(tr(t).lo.y, tr(tlast).lo.y) && fpEqual(tr(t).lo.x, tr(tlast).lo.x) && tribot then
            // this case arises only at the lowest trapezoid, i.e. tlast, if
            // the lower endpoint of the segment is already inserted
            tr(tr(t).d0).u0 = t
            tr(tr(t).d0).u1 = SizeMax
            tr(tr(t).d1).u0 = tn
            tr(tr(t).d1).u1 = SizeMax

            tr(tn).d0 = tr(t).d1
            tr(t).d1 = SizeMax
            tr(tn).d1 = SizeMax

            tr(t).d1
          else if iD0 then
            // intersecting d0
            tr(tr(t).d0).u0 = t
            tr(tr(t).d0).u1 = tn
            tr(tr(t).d1).u0 = tn
            tr(tr(t).d1).u1 = SizeMax

            // determine the bottom neighbours of the newly partitioned trapezoid
            tr(t).d1 = SizeMax

            tr(t).d0
          else
            // intersecting d1
            tr(tr(t).d0).u0 = t
            tr(tr(t).d0).u1 = SizeMax
            tr(tr(t).d1).u0 = t
            tr(tr(t).d1).u1 = tn

            // determine the bottom neighbours of the newly partitioned trapezoid
            tr(tn).d0 = tr(t).d1
            tr(tn).d1 = SizeMax

            tr(t).d1

        t = tnext

      if !stop then
        tr(tSav).rseg = segnum
        tr(tnSav).lseg = segnum
    end while

    // Now combine those trapezoids which share common segments.
    mergeTrapezoids(segnum, tfirst, tlast, S_LEFT, tr, qs)
    mergeTrapezoids(segnum, tfirstr, tlastr, S_RIGHT, tr, qs)

    seg(segnum).isInserted = true

  /** `find_new_roots`: update the stored roots of the segment endpoints. */
  private def findNewRoots(segnum: Int, seg: Array[Segment], tr: Traps, qs: QNodes): Unit =
    val s = seg(segnum)
    if !s.isInserted then
      s.root0 = locateEndpoint(s.v0, s.v1, s.root0, seg, qs)
      s.root0 = tr(s.root0).sink

      s.root1 = locateEndpoint(s.v1, s.v0, s.root1, seg, qs)
      s.root1 = tr(s.root1).sink

  /** C `log2`, exact at powers of two: the exponent gives the integer part,
    * and the mantissa in [1, 2) gives the fraction. */
  private[ortho] def log2(v: Double): Double =
    if v <= 0 || v.isNaN || v.isInfinite then math.log(v) / math.log(2.0)
    else
      val e = java.lang.Math.getExponent(v)
      if e < java.lang.Double.MIN_EXPONENT then math.log(v) / math.log(2.0)
      else
        val m = v / java.lang.Math.scalb(1.0, e)
        if m == 1.0 then e.toDouble else e + math.log(m) / math.log(2.0)

  /** `math_logstar_n`: log* n. */
  private def mathLogstarN(n: Int): Int =
    var i = 0
    var v = n.toDouble
    while v >= 1 do
      v = log2(v)
      i += 1
    i - 1

  /** `math_N`. */
  private def mathN(n: Int, h: Int): Int =
    var v = n.toDouble
    var i = 0
    while i < h do
      v = log2(v)
      i += 1
    math.ceil(1.0 * n / v).toInt

  /** `construct_trapezoids`: the main routine of the trapezoidation. */
  def constructTrapezoids(nseg: Int, seg: Array[Segment], permute: Array[Int]): Traps =
    var segi = 0

    // the first node is a sentinel
    val qs = QNodes()
    qs.newNode()

    // the first trapezoid is a sentinel
    val tr = Traps()
    tr.newTrap()

    // add the first segment and initialise the query structure and the
    // trapezoid list
    val root = initQueryStructure(permute(segi), seg, tr, qs)
    segi += 1

    var i = 1
    while i <= nseg do
      seg(i).root0 = root
      seg(i).root1 = root
      i += 1

    val logstar = mathLogstarN(nseg)
    var h = 1
    while h <= logstar do
      i = mathN(nseg, h - 1) + 1
      while i <= mathN(nseg, h) do
        addSegment(permute(segi), seg, tr, qs)
        segi += 1
        i += 1

      // find a new root for each of the segment endpoints
      i = 1
      while i <= nseg do
        findNewRoots(i, seg, tr, qs)
        i += 1
      h += 1

    i = mathN(nseg, logstar) + 1
    while i <= nseg do
      addSegment(permute(segi), seg, tr, qs)
      segi += 1
      i += 1

    tr

end Trapezoid
