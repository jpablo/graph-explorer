package org.jpablo.graphexplorer.graphviz.layout.ortho

import org.jpablo.graphexplorer.graphviz.layout.MuslSort
import scala.collection.mutable.ArrayBuffer
import Maze.*

/** `lib/ortho/ortho.c`: the orthogonal edge router (`splines=ortho`).
  *
  * The input is the graph nodes in `agfstnode` order and the edges in the
  * `agfstnode`/`agfstout` order, in the layout frame of dot (before
  * `translate_drawing`). The output is the raw polyline of each edge, as
  * `attachOrthoEdges` gives it to `clip_and_install`. The caller clips it. */
object Ortho:

  /** A graph node: its centre and its `ND_xsize` and `ND_ysize`. */
  final case class Node(x: Double, y: Double, xsize: Double, ysize: Double)

  /** An edge: the indices of its tail and head in the node list, and the
    * port offsets `ED_tail_port(e).p` and `ED_head_port(e).p`. */
  final case class Edge(tail: Int, head: Int, tailPort: PointF, headPort: PointF)

  // bend (structures.h)
  private val B_NODE  = 0
  private val B_UP    = 1
  private val B_LEFT  = 2
  private val B_DOWN  = 3
  private val B_RIGHT = 4

  /** `segment` (structures.h): one straight piece of a route. */
  final class Seg:
    var isVert: Boolean    = false
    var commCoord: Double  = 0
    var p1: Double         = 0
    var p2: Double         = 0
    var l1: Int            = B_NODE
    var l2: Int            = B_NODE
    var indNo: Int         = 0
    var trackNo: Int       = 0
    var prev: Seg          = null
    var next: Seg          = null

  /** `channel` (structures.h). */
  final class Channel(val cp: Cell, var p1: Double, var p2: Double):
    val segList      = ArrayBuffer.empty[Seg]
    var G: RawGraph  = null

  /** `chanItem` (ortho.c): the channels with one common coordinate. */
  final class ChanItem(val v: Double):
    val chans = OrderedSet[(Double, Double), Channel](chancmpid)

  /** `chancmpid`: two intervals are equal if one contains the other. */
  private def chancmpid(key1: (Double, Double), key2: (Double, Double)): Int =
    if key1._1 > key2._1 then
      if key1._2 <= key2._2 then 0 else 1
    else if key1._1 < key2._1 then
      if key1._2 >= key2._2 then 0 else -1
    else 0

  private def dcmpid(k1: Double, k2: Double): Int =
    if k1 > k2 then 1 else if k1 < k2 then -1 else 0

  /** `cellOf`: the cell that two snodes share. */
  private def cellOf(p: SNode, q: SNode): Cell =
    val cp = p.cells(0)
    if (cp eq q.cells(0)) || (cp eq q.cells(1)) then cp else p.cells(1)

  private inline def MID(a: Double, b: Double): Double = (a + b) / 2.0

  private def midPt(cp: Cell): PointF =
    PointF(MID(cp.bb.llx, cp.bb.urx), MID(cp.bb.lly, cp.bb.ury))

  /** `sidePt`: the midpoint of the side of `cp` that `ptr` is on. */
  private def sidePt(ptr: SNode, cp: Cell): PointF =
    if cp eq ptr.cells(1) then
      if ptr.isVert then PointF(cp.bb.llx, MID(cp.bb.lly, cp.bb.ury))
      else PointF(MID(cp.bb.llx, cp.bb.urx), cp.bb.lly)
    else if ptr.isVert then PointF(cp.bb.urx, MID(cp.bb.lly, cp.bb.ury))
    else PointF(MID(cp.bb.llx, cp.bb.urx), cp.bb.ury)

  /** `setSeg`: p1 holds the smaller value. */
  private def setSeg(dir: Boolean, fix: Double, b1: Double, b2: Double, l1: Int, l2: Int): Seg =
    val sp = Seg()
    sp.isVert = dir
    sp.commCoord = fix
    if b1 < b2 then
      sp.p1 = b1; sp.p2 = b2; sp.l1 = l1; sp.l2 = l2
    else
      sp.p2 = b1; sp.p1 = b2; sp.l2 = l1; sp.l1 = l2
    sp

  /** `convertSPtoRoute`: the shortest path as a list of segments. */
  private def convertSPtoRoute(g: SGraph, fst: SNode, lst: SNode): Vector[Seg] =
    val segs = ArrayBuffer.empty[Seg]
    var ptr  = fst.nDad
    var prev = ptr
    var next = ptr.nDad
    var cp   = if ptr.cells(0).isNode then ptr.cells(1) else ptr.cells(0)
    var bp1  = sidePt(ptr, cp)
    var bp2  = PointF(0, 0)
    var prevbp = PointF(0.0, 0.0)
    var l1 = 0
    var l2 = 0
    var fix = 0.0
    var b1  = 0.0
    var b2  = 0.0
    while next.nDad ne null do
      val ncp = cellOf(prev, next)
      Maze.updateWts(g, ncp, ptr.nEdge)

      // add a segment if the path bends or at the end
      if ptr.isVert != next.isVert || (next.nDad eq lst) then
        if ptr.isVert != next.isVert then bp2 = midPt(ncp)
        else bp2 = sidePt(next, ncp)
        if ptr.isVert then // horizontal segment
          if ptr eq fst.nDad then l1 = B_NODE
          else if prevbp.y > bp1.y then l1 = B_UP
          else l1 = B_DOWN
          if ptr.isVert != next.isVert then
            if next.cells(0) eq ncp then l2 = B_UP else l2 = B_DOWN
          else l2 = B_NODE
          fix = cp.bb.lly
          b1 = cp.bb.llx
          b2 = ncp.bb.llx
        else // vertical segment
          if ptr eq fst.nDad then l1 = B_NODE
          else if prevbp.x > bp1.x then l1 = B_RIGHT
          else l1 = B_LEFT
          if ptr.isVert != next.isVert then
            if next.cells(0) eq ncp then l2 = B_RIGHT else l2 = B_LEFT
          else l2 = B_NODE
          fix = cp.bb.llx
          b1 = cp.bb.lly
          b2 = ncp.bb.lly
        segs += setSeg(!ptr.isVert, fix, b1, b2, l1, l2)
        cp = ncp
        prevbp = bp1
        bp1 = bp2
        if ptr.isVert != next.isVert && (next.nDad eq lst) then
          bp2 = sidePt(next, ncp)
          l2 = B_NODE
          if next.isVert then // horizontal segment
            if prevbp.y > bp1.y then l1 = B_UP else l1 = B_DOWN
            fix = cp.bb.lly
            b1 = cp.bb.llx
            b2 = ncp.bb.llx
          else
            if prevbp.x > bp1.x then l1 = B_RIGHT else l1 = B_LEFT
            fix = cp.bb.llx
            b1 = cp.bb.lly
            b2 = ncp.bb.lly
          segs += setSeg(!next.isVert, fix, b1, b2, l1, l2)
        ptr = next
      prev = next
      next = next.nDad

    var i = 0
    while i < segs.length do
      if i > 0 then segs(i).prev = segs(i - 1)
      if i < segs.length - 1 then segs(i).next = segs(i + 1)
      i += 1
    segs.toVector

  /** `addChan`. */
  private def addChan(chdict: OrderedSet[Double, ChanItem], cp: Channel, j: Double): Unit =
    val k = chdict.matchIndex(j)
    val subd = if k >= 0 then chdict.values(k) else chdict.insert(j, ChanItem(j))
    subd.chans.insert((cp.p1, cp.p2), cp)

  /** `extractHChans`: the horizontal channels. */
  private def extractHChans(mp: Maze): OrderedSet[Double, ChanItem] =
    val hchans = OrderedSet[Double, ChanItem](dcmpid)
    var i = 0
    while i < mp.ncells do
      var cp = mp.cells(i)
      if !cp.isHScan then
        // move left
        var np = cp.sides(M_LEFT)
        while (np ne null) && (np.cells(0) ne null) && !np.cells(0).isNode do
          cp = np.cells(0)
          np = cp.sides(M_LEFT)

        val first = cp
        val p1    = cp.bb.llx

        // move right
        cp.flags |= MZ_HSCAN
        np = cp.sides(M_RIGHT)
        while (np ne null) && (np.cells(1) ne null) && !np.cells(1).isNode do
          cp = np.cells(1)
          cp.flags |= MZ_HSCAN
          np = cp.sides(M_RIGHT)

        val chp = Channel(first, p1, cp.bb.urx)
        addChan(hchans, chp, first.bb.lly)
      i += 1
    hchans

  /** `extractVChans`: the vertical channels. */
  private def extractVChans(mp: Maze): OrderedSet[Double, ChanItem] =
    val vchans = OrderedSet[Double, ChanItem](dcmpid)
    var i = 0
    while i < mp.ncells do
      var cp = mp.cells(i)
      if !cp.isVScan then
        // move down
        var np = cp.sides(M_BOTTOM)
        while (np ne null) && (np.cells(0) ne null) && !np.cells(0).isNode do
          cp = np.cells(0)
          np = cp.sides(M_BOTTOM)

        val first = cp
        val p1    = cp.bb.lly

        // move up
        cp.flags |= MZ_VSCAN
        np = cp.sides(M_TOP)
        while (np ne null) && (np.cells(1) ne null) && !np.cells(1).isNode do
          cp = np.cells(1)
          cp.flags |= MZ_VSCAN
          np = cp.sides(M_TOP)

        val chp = Channel(first, p1, cp.bb.ury)
        addChan(vchans, chp, first.bb.llx)
      i += 1
    vchans

  private def insertChan(chan: Channel, seg: Seg): Unit =
    seg.indNo = chan.segList.length
    chan.segList += seg

  /** `chanSearch`: the channel that holds a segment. */
  private def chanSearch(chans: OrderedSet[Double, ChanItem], seg: Seg): Channel =
    val k = chans.matchIndex(seg.commCoord)
    if k < 0 then throw IllegalStateException("ortho: no channel item")
    val chani = chans.values(k)
    val c = chani.chans.matchIndex((seg.p1, seg.p2))
    if c < 0 then throw IllegalStateException("ortho: no channel")
    chani.chans.values(c)

  private def assignSegs(routes: Array[Vector[Seg]], mp: Maze): Unit =
    for rte <- routes; seg <- rte do
      val chan = if seg.isVert then chanSearch(mp.vchans, seg) else chanSearch(mp.hchans, seg)
      insertChan(chan, seg)

  /** `addLoop`: two temporary nodes for the two ends of a loop at `cp`. */
  private def addLoop(sg: SGraph, cp: Cell, dp: SNode, sp: SNode): Unit =
    var i = 0
    while i < cp.nsides do
      val onp = cp.sides(i)
      if !onp.isVert then
        val onTop = onp.cells(0) eq cp
        if onTop then sg.createSEdge(sp, onp, 0) // FIX weight
        else sg.createSEdge(dp, onp, 0) // FIX weight
      i += 1
    sg.nnodes += 2

  /** `addNodeEdges`: a temporary node for the cell `cp`. */
  private def addNodeEdges(sg: SGraph, cp: Cell, np: SNode): Unit =
    var i = 0
    while i < cp.nsides do
      sg.createSEdge(np, cp.sides(i), 0) // FIX weight
      i += 1
    sg.nnodes += 1
    np.cells(0) = cp // DEBUG is defined in ortho.c
    np.cells(1) = cp

  /** `assignTrackNo`. */
  private def assignTrackNo(chans: OrderedSet[Double, ChanItem]): Unit =
    for item <- chans.values; cp <- item.chans.values do
      if cp.segList.nonEmpty then
        cp.G.topSort()
        var k = 0
        while k < cp.segList.length do
          cp.segList(k).trackNo = cp.G.topsortOrder(k) + 1
          k += 1

  private def createGraphs(chans: OrderedSet[Double, ChanItem]): Unit =
    for item <- chans.values; cp <- item.chans.values do
      cp.G = RawGraph(cp.segList.length)

  private def eqEndSeg(S1l2: Int, S2l2: Int, T1: Int, T2: Int): Int =
    if (S1l2 == T2 && S2l2 != T2) || (S1l2 == B_NODE && S2l2 == T1) then 0
    else -1

  private def overlapSeg(S1: Seg, S2: Seg, T1: Int, T2: Int): Int =
    if S1.p2 < S2.p2 then
      if S1.l2 == T1 && S2.l1 == T2 then -1
      else if S1.l2 == T2 && S2.l1 == T1 then 1
      else 0
    else if S1.p2 > S2.p2 then
      if S2.l1 == T2 && S2.l2 == T2 then -1
      else if S2.l1 == T1 && S2.l2 == T1 then 1
      else 0
    else if S2.l1 == T2 then eqEndSeg(S1.l2, S2.l2, T1, T2)
    else -1 * eqEndSeg(S2.l2, S1.l2, T1, T2)

  private def ellSeg(S1l1: Int, S1l2: Int, T: Int): Int =
    if S1l1 == T then
      if S1l2 == T then -1 else 0
    else 1

  private def segCmp(S1: Seg, S2: Seg, T1: Int, T2: Int): Int =
    // no overlap
    if S1.p2 < S2.p1 || S1.p1 > S2.p2 then 0
    // left endpoint of S2 inside S1
    else if S1.p1 < S2.p1 && S2.p1 < S1.p2 then overlapSeg(S1, S2, T1, T2)
    // left endpoint of S1 inside S2
    else if S2.p1 < S1.p1 && S1.p1 < S2.p2 then -1 * overlapSeg(S2, S1, T1, T2)
    else if S1.p1 == S2.p1 then
      if S1.p2 == S2.p2 then
        if S1.l1 == S2.l1 && S1.l2 == S2.l2 then 0
        else if S2.l1 == S2.l2 then
          if S2.l1 == T1 then 1
          else if S2.l1 == T2 then -1
          else if S1.l1 != T1 && S1.l2 != T1 then 1
          else if S1.l1 != T2 && S1.l2 != T2 then -1
          else 0
        else if S2.l1 == T1 && S2.l2 == T2 then
          if S1.l1 != T1 && S1.l2 == T2 then 1
          else if S1.l1 == T1 && S1.l2 != T2 then -1
          else 0
        else if S2.l2 == T1 && S2.l1 == T2 then
          if S1.l2 != T1 && S1.l1 == T2 then 1
          else if S1.l2 == T1 && S1.l1 != T2 then -1
          else 0
        else if S2.l1 == B_NODE && S2.l2 == T1 then ellSeg(S1.l1, S1.l2, T1)
        else if S2.l1 == B_NODE && S2.l2 == T2 then -1 * ellSeg(S1.l1, S1.l2, T2)
        else if S2.l1 == T1 && S2.l2 == B_NODE then ellSeg(S1.l2, S1.l1, T1)
        // ((S2->l1==T2)&&(S2->l2==B_NODE))
        else -1 * ellSeg(S1.l2, S1.l1, T2)
      else if S1.p2 < S2.p2 then
        if S1.l2 == T1 then eqEndSeg(S2.l1, S1.l1, T1, T2)
        else -1 * eqEndSeg(S2.l1, S1.l1, T1, T2)
      // S1->p.p2>S2->p.p2
      else if S2.l2 == T2 then eqEndSeg(S1.l1, S2.l1, T1, T2)
      else -1 * eqEndSeg(S1.l1, S2.l1, T1, T2)
    else if S1.p2 == S2.p1 then
      if S1.l2 == S2.l1 then 0
      else if S1.l2 == T2 then 1
      else -1
    // S1->p.p1==S2->p.p2
    else if S1.l1 == S2.l2 then 0
    else if S1.l1 == T2 then 1
    else -1

  /** `seg_cmp`: -1 if S1 must be right of / below S2 to avoid a crossing,
    * 0 if a crossing cannot be avoided or there is none, 1 if S1 must be
    * left of / above S2, -2 if S1 and S2 are incomparable. */
  private def segCmp(S1: Seg, S2: Seg): Int =
    if S1.isVert != S2.isVert || S1.commCoord != S2.commCoord then
      System.err.println("Error: incomparable segments !! -- Aborting")
      -2
    else if S1.isVert then segCmp(S1, S2, B_RIGHT, B_LEFT)
    else segCmp(S1, S2, B_DOWN, B_UP)

  /** `add_edges_in_G`. Returns false on an error. */
  private def addEdgesInG(cp: Channel): Boolean =
    val segList = cp.segList
    val size    = segList.length
    val G       = cp.G
    var ok = true
    var x = 0
    while ok && x + 1 < size do
      var y = x + 1
      while ok && y < size do
        val cmp = segCmp(segList(x), segList(y))
        if cmp == -2 then ok = false
        else if cmp > 0 then G.insertEdge(x, y)
        else if cmp == -1 then G.insertEdge(y, x)
        y += 1
      x += 1
    ok

  private def addNpEdges(chans: OrderedSet[Double, ChanItem]): Boolean =
    chans.values.forall(item => item.chans.values.forall(cp => cp.segList.isEmpty || addEdgesInG(cp)))

  private def nextSeg(seg: Seg, dir: Int): Seg =
    assert(seg ne null)
    if dir == 0 then seg.prev else seg.next

  /** `propagate_prec`: carry the precedence along parallel segments. */
  private def propagatePrec(seg: Seg, prec: Int, hops: Int, dir: Int): Int =
    var ans     = prec
    var current = seg
    var x = 1
    while x <= hops do
      val next = nextSeg(current, dir)
      if !current.isVert then
        if next.commCoord == current.p1 then
          if current.l1 == B_UP then ans *= -1
        else if current.l2 == B_DOWN then ans *= -1
      else if next.commCoord == current.p1 then
        if current.l1 == B_RIGHT then ans *= -1
      else if current.l2 == B_LEFT then ans *= -1
      current = next
      x += 1
    ans

  private def isParallel(s1: Seg, s2: Seg): Boolean =
    assert(s1.commCoord == s2.commCoord)
    s1.p1 == s2.p1 && s1.p2 == s2.p2 && s1.l1 == s2.l1 && s1.l2 == s2.l2

  /** `decide_point`: the hops to a deciding point and its precedence, or
    * None on an error. */
  private def decidePoint(si0: Seg, sj0: Seg, dir1: Int, dir2: Int): Option[(Int, Int)] =
    var si = si0
    var sj = sj0
    var prec = 0
    var ans  = 0
    var np1: Seg = null
    var np2: Seg = null
    var go = true
    while go do
      np1 = nextSeg(si, dir1)
      if np1 eq null then go = false
      else
        np2 = nextSeg(sj, dir2)
        if np2 eq null then go = false
        else if isParallel(np1, np2) then
          ans += 1
          si = np1
          sj = np2
        else go = false
    if np1 eq null then prec = 0
    else if np2 eq null then assert(false) // FIXME in C
    else
      val temp = segCmp(np1, np2)
      if temp == -2 then return None
      prec = propagatePrec(np1, temp, ans + 1, 1 - dir1)
    Some((ans, prec))

  /** `set_parallel_edges`: the edges for a series of parallel segments of
    * two routes, from seg1 to seg2. */
  private def setParallelEdges(seg10: Seg, seg20: Seg, dir1: Int, dir2: Int, hops: Int, mp: Maze): Unit =
    var seg1 = seg10
    var seg2 = seg20
    var chan = if seg1.isVert then chanSearch(mp.vchans, seg1) else chanSearch(mp.hchans, seg1)
    chan.G.insertEdge(seg1.indNo, seg2.indNo)

    var x = 1
    while x <= hops do
      val prev1 = nextSeg(seg1, dir1)
      val prev2 = nextSeg(seg2, dir2)
      val nchan =
        if !seg1.isVert then
          val nchan = chanSearch(mp.vchans, prev1)
          val ex = chan.G.edgeExists(seg1.indNo, seg2.indNo)
          if prev1.commCoord == seg1.p1 then
            if seg1.l1 == B_UP then
              if ex then nchan.G.insertEdge(prev2.indNo, prev1.indNo)
              else nchan.G.insertEdge(prev1.indNo, prev2.indNo)
            else if ex then nchan.G.insertEdge(prev1.indNo, prev2.indNo)
            else nchan.G.insertEdge(prev2.indNo, prev1.indNo)
          else if seg1.l2 == B_UP then
            if ex then nchan.G.insertEdge(prev1.indNo, prev2.indNo)
            else nchan.G.insertEdge(prev2.indNo, prev1.indNo)
          else if ex then nchan.G.insertEdge(prev2.indNo, prev1.indNo)
          else nchan.G.insertEdge(prev1.indNo, prev2.indNo)
          nchan
        else
          val nchan = chanSearch(mp.hchans, prev1)
          val ex = chan.G.edgeExists(seg1.indNo, seg2.indNo)
          if prev1.commCoord == seg1.p1 then
            if seg1.l1 == B_LEFT then
              if ex then nchan.G.insertEdge(prev1.indNo, prev2.indNo)
              else nchan.G.insertEdge(prev2.indNo, prev1.indNo)
            else if ex then nchan.G.insertEdge(prev2.indNo, prev1.indNo)
            else nchan.G.insertEdge(prev1.indNo, prev2.indNo)
          else if seg1.l2 == B_LEFT then
            if ex then nchan.G.insertEdge(prev2.indNo, prev1.indNo)
            else nchan.G.insertEdge(prev1.indNo, prev2.indNo)
          else if ex then nchan.G.insertEdge(prev1.indNo, prev2.indNo)
          else nchan.G.insertEdge(prev2.indNo, prev1.indNo)
          nchan
      chan = nchan
      seg1 = prev1
      seg2 = prev2
      x += 1

  /** `removeEdge`: remove the edge between two segments after a conflict. */
  private def removeEdge(seg1: Seg, seg2: Seg, dir: Int, mp: Maze): Unit =
    var ptr1 = seg1
    var ptr2 = seg2
    while isParallel(ptr1, ptr2) do
      ptr1 = nextSeg(ptr1, 1)
      ptr2 = nextSeg(ptr2, dir)
    val chan = if ptr1.isVert then chanSearch(mp.vchans, ptr1) else chanSearch(mp.hchans, ptr1)
    chan.G.removeRedge(ptr1.indNo, ptr2.indNo)

  /** `addPEdges`. Returns false on an error. */
  private def addPEdges(cp: Channel, mp: Maze): Boolean =
    val G    = cp.G
    val segs = cp.segList
    var i = 0
    while i + 1 < segs.length do
      var j = i + 1
      while j < segs.length do
        if !G.edgeExists(i, j) && !G.edgeExists(j, i) then
          if isParallel(segs(i), segs(j)) then
            // get_directions
            val dir =
              if segs(i).prev eq null then
                if segs(j).prev eq null then 0 else 1
              else if segs(j).prev eq null then 1
              else if segs(i).prev.commCoord == segs(j).prev.commCoord then 0
              else 1

            val (hopsA, prec1) = decidePoint(segs(i), segs(j), 0, dir) match
              case Some(p) => p
              case None    => return false
            val (hopsB, prec2) = decidePoint(segs(i), segs(j), 1, 1 - dir) match
              case Some(p) => p
              case None    => return false

            if prec1 == -1 then
              setParallelEdges(segs(j), segs(i), dir, 0, hopsA, mp)
              setParallelEdges(segs(j), segs(i), 1 - dir, 1, hopsB, mp)
              if prec2 == 1 then removeEdge(segs(i), segs(j), 1 - dir, mp)
            else if prec1 == 0 then
              if prec2 == -1 then
                setParallelEdges(segs(j), segs(i), dir, 0, hopsA, mp)
                setParallelEdges(segs(j), segs(i), 1 - dir, 1, hopsB, mp)
              else if prec2 == 0 then
                setParallelEdges(segs(i), segs(j), 0, dir, hopsA, mp)
                setParallelEdges(segs(i), segs(j), 1, 1 - dir, hopsB, mp)
              else if prec2 == 1 then
                setParallelEdges(segs(i), segs(j), 0, dir, hopsA, mp)
                setParallelEdges(segs(i), segs(j), 1, 1 - dir, hopsB, mp)
            else if prec1 == 1 then
              setParallelEdges(segs(i), segs(j), 0, dir, hopsA, mp)
              setParallelEdges(segs(i), segs(j), 1, 1 - dir, hopsB, mp)
              if prec2 == -1 then removeEdge(segs(i), segs(j), 1 - dir, mp)
        j += 1
      i += 1
    true

  private def addPEdgesAll(chans: OrderedSet[Double, ChanItem], mp: Maze): Boolean =
    chans.values.forall(item => item.chans.values.forall(cp => addPEdges(cp, mp)))

  /** `assignTracks`. Returns false on an error. */
  private def assignTracks(mp: Maze): Boolean =
    // create the graphs for each channel
    createGraphs(mp.hchans)
    createGraphs(mp.vchans)

    // add edges between non-parallel segments
    if !addNpEdges(mp.hchans) then return false
    if !addNpEdges(mp.vchans) then return false

    // add edges between parallel segments + remove appropriate edges
    if !addPEdgesAll(mp.hchans, mp) then return false
    if !addPEdgesAll(mp.vchans, mp) then return false

    // assign the tracks after a top sort
    assignTrackNo(mp.hchans)
    assignTrackNo(mp.vchans)
    true

  private def vtrack(seg: Seg, m: Maze): Double =
    val chp   = chanSearch(m.vchans, seg)
    val f     = seg.trackNo.toDouble / (chp.segList.length.toDouble + 1)
    val left  = chp.cp.bb.llx
    val right = chp.cp.bb.urx
    left + f * (right - left)

  private def htrack(seg: Seg, m: Maze): Double =
    val chp = chanSearch(m.hchans, seg)
    val f   = 1.0 - seg.trackNo.toDouble / (chp.segList.length.toDouble + 1)
    val lo  = chp.cp.bb.lly
    val hi  = chp.cp.bb.ury
    cRound(lo + f * (hi - lo))

  /** C `round`: half away from zero. */
  private def cRound(v: Double): Double =
    if v < 0 then -cRound(-v)
    else
      val f = math.floor(v)
      if v - f >= 0.5 then f + 1 else f

  /** `attachOrthoEdges`, up to the `clip_and_install` call: the raw
    * polyline of one edge, or None if the route has no segment. */
  private def orthoPoints(mp: Maze, rte: Vector[Seg], p1: PointF, q1: PointF): Option[Vector[PointF]] =
    if rte.isEmpty then None
    else
      val npts = 1 + 3 * rte.length
      val ispline = new Array[PointF](npts)
      var seg = rte(0)
      var p =
        if seg.isVert then PointF(vtrack(seg, mp), p1.y)
        else PointF(p1.x, htrack(seg, mp))
      ispline(0) = p
      ispline(1) = p
      var ipt = 2

      var i = 1
      while i < rte.length do
        seg = rte(i)
        p = if seg.isVert then p.copy(x = vtrack(seg, mp)) else p.copy(y = htrack(seg, mp))
        ispline(ipt) = p
        ispline(ipt + 1) = p
        ispline(ipt + 2) = p
        ipt += 3
        i += 1

      p =
        if seg.isVert then PointF(vtrack(seg, mp), q1.y)
        else PointF(q1.x, htrack(seg, mp))
      ispline(ipt) = p
      ispline(ipt + 1) = p
      Some(ispline.toVector)

  /** `edgeLen`: `(int)DIST2(p, q)`. */
  private def edgeLen(nodes: Vector[Node], e: Edge): Int =
    val p  = nodes(e.tail)
    val q  = nodes(e.head)
    val dx = p.x - q.x
    val dy = p.y - q.y
    (dx * dx + dy * dy).toInt

  /** `orthoEdges` (with `useLbls` false: the C code always clears it). The
    * result has one entry per input edge, in the input order. An entry is
    * None if the edge gets no spline. If the C code stops early (a heap
    * overflow or incomparable segments), every entry is None. */
  def orthoEdges(nodes: Vector[Node], edges: Vector[Edge], concentrate: Boolean = false)
      : Vector[Option[Vector[PointF]]] =
    val none = Vector.fill(edges.length)(Option.empty[Vector[PointF]])
    if nodes.isEmpty then return none
    val mp = Maze.mkMaze(nodes)
    val sg = mp.sg

    // the edges to route: with Concentrate, only the first edge of each node
    // pair, in either direction (the PointSet of ortho.c)
    val seen = scala.collection.mutable.HashSet.empty[(Int, Int)]
    val routed = edges.indices.filter { i =>
      val e = edges(i)
      !concentrate || seen.add((math.min(e.tail, e.head), math.max(e.tail, e.head)))
    }.toArray
    // sorted by length (musl qsort, as the oracle)
    val nEdges = routed.length
    val d      = routed.map(i => edgeLen(nodes, edges(i)))
    val es     = Array.tabulate(nEdges)(identity)
    MuslSort.sort(es, (a, b) => if d(a) > d(b) then 1 else if d(a) < d(b) then -1 else 0)

    val routeList = Array.fill(nEdges)(Vector.empty[Seg])
    def edgeAt(k: Int): Edge = edges(routed(es(k)))

    val gstart = sg.nnodes
    val pq = PQ(sg.nnodes + 2)
    val sn = sg.nodes(gstart)
    val dn = sg.nodes(gstart + 1)
    var i = 0
    while i < nEdges do
      val e     = edgeAt(i)
      val start = mp.gcells(e.tail)
      val dest  = mp.gcells(e.head)
      if start eq dest then addLoop(sg, start, dn, sn)
      else
        addNodeEdges(sg, dest, dn)
        addNodeEdges(sg, start, sn)
      if sg.shortPath(pq, dn, sn) then return none

      routeList(i) = convertSPtoRoute(sg, sn, dn)
      sg.reset()
      i += 1

    mp.hchans = extractHChans(mp)
    mp.vchans = extractVChans(mp)
    assignSegs(routeList, mp)
    if !assignTracks(mp) then return none

    val out = Array.fill(edges.length)(Option.empty[Vector[PointF]])
    i = 0
    while i < nEdges do
      val e  = edgeAt(i)
      val t  = nodes(e.tail)
      val h  = nodes(e.head)
      val p1 = PointF(t.x + e.tailPort.x, t.y + e.tailPort.y)
      val q1 = PointF(h.x + e.headPort.x, h.y + e.headPort.y)
      out(routed(es(i))) = orthoPoints(mp, routeList(i), p1, q1)
      i += 1
    out.toVector

end Ortho
