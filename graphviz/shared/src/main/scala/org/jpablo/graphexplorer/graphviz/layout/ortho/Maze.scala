package org.jpablo.graphexplorer.graphviz.layout.ortho

import scala.collection.mutable.ArrayBuffer

/** `cell` (maze.h): one rectangle of the free space, or the box of one graph
  * node. */
private[ortho] final class Cell(var bb: BoxF):
  var flags: Int  = 0
  var nedges: Int = 0
  /** Up to 6 edges (indices in sgraph.edges) between the sides. */
  val edges       = new Array[Int](6)
  var nsides: Int = 0
  /** For a free cell: 4 slots M_RIGHT, M_TOP, M_LEFT, M_BOTTOM (null if the
    * side is on the outer box). For a node cell: all the sides. */
  var sides: Array[SNode] = Array.empty

  def isNode: Boolean   = (flags & Maze.MZ_ISNODE) != 0
  def isVScan: Boolean  = (flags & Maze.MZ_VSCAN) != 0
  def isHScan: Boolean  = (flags & Maze.MZ_HSCAN) != 0
  def isSmallV: Boolean = (flags & Maze.MZ_SMALLV) != 0
  def isSmallH: Boolean = (flags & Maze.MZ_SMALLH) != 0

/** A `Dtoset` dictionary of cdt: an ordered set with a comparator. A sorted
  * array with a binary search gives the same `dtmatch`, `dtnext` and
  * `dtinsert` results while the comparator is consistent. */
private[ortho] final class OrderedSet[K, V](cmp: (K, K) => Int):
  val keys   = ArrayBuffer.empty[K]
  val values = ArrayBuffer.empty[V]

  /** The position of an element equal to `k`, or `-(insertion point) - 1`. */
  def search(k: K): Int =
    var lo = 0
    var hi = keys.length - 1
    var res = Int.MinValue
    while res == Int.MinValue && lo <= hi do
      val mid = (lo + hi) >>> 1
      val c   = cmp(k, keys(mid))
      if c == 0 then res = mid
      else if c < 0 then hi = mid - 1
      else lo = mid + 1
    if res == Int.MinValue then -lo - 1 else res

  /** `dtmatch`: the index of the element equal to `k`, or -1. */
  def matchIndex(k: K): Int =
    val i = search(k)
    if i >= 0 then i else -1

  /** `dtinsert`: the existing value if an equal key is there, else `v`. */
  def insert(k: K, v: V): V =
    val i = search(k)
    if i >= 0 then values(i)
    else
      val at = -i - 1
      keys.insert(at, k)
      values.insert(at, v)
      v

  def size: Int = keys.length

/** `lib/ortho/maze.c`: the maze of cells and its search graph. */
private[ortho] final class Maze(val cells: Array[Cell], val gcells: Array[Cell], val sg: SGraph):
  var hchans: OrderedSet[Double, Ortho.ChanItem] = null
  var vchans: OrderedSet[Double, Ortho.ChanItem] = null
  def ncells: Int = cells.length

private[ortho] object Maze:
  val M_RIGHT  = 0
  val M_TOP    = 1
  val M_LEFT   = 2
  val M_BOTTOM = 3

  val MZ_ISNODE = 1
  val MZ_VSCAN  = 2
  val MZ_HSCAN  = 4
  val MZ_SMALLV = 8
  val MZ_SMALLH = 16

  private val MARGIN = 36

  private val delta = 1   // weight of length
  private val mu    = 500 // weight of bends

  private val BIG = 16384

  private inline def CHANSZ(w: Double): Double = (w - 3) / 2
  private inline def IS_SMALL(v: Double): Boolean = CHANSZ(v) < 2

  /** `vcmpid`: compare points by X and then by Y. */
  private def vcmpid(k1: PointF, k2: PointF): Int =
    val dx = Trap.dfpCmp(k1.x, k2.x)
    if dx != 0 then dx else Trap.dfpCmp(k1.y, k2.y)

  /** `hcmpid`: compare points by Y and then by X. */
  private def hcmpid(k1: PointF, k2: PointF): Int =
    val dy = Trap.dfpCmp(k1.y, k2.y)
    if dy != 0 then dy else Trap.dfpCmp(k1.x, k2.x)

  private def isBend(g: SGraph, e: SEdge): Boolean = g.nodes(e.v1).isVert != g.nodes(e.v2).isVert
  private def isHorz(g: SGraph, e: SEdge): Boolean = g.nodes(e.v1).isVert

  /** `updateWt`: a step function. When a bound is reached, the weight
    * becomes huge. */
  private def updateWt(ep: SEdge, sz: Double): Unit =
    ep.cnt += 1
    if ep.cnt > sz then
      ep.cnt = 0
      ep.weight += BIG

  /** `updateWts`: adjust the weights of the edges of a cell after a route
    * goes through it. */
  def updateWts(g: SGraph, cp: Cell, epIdx: Int): Unit =
    val ep    = g.edges(epIdx)
    val bend  = isBend(g, ep)
    val hsz   = CHANSZ(cp.bb.ury - cp.bb.lly)
    val vsz   = CHANSZ(cp.bb.urx - cp.bb.llx)
    val minsz = math.min(hsz, vsz)

    // bend edges are added first
    var i = 0
    var stop = false
    while !stop && i < cp.nedges do
      val e = g.edges(cp.edges(i))
      if !isBend(g, e) then stop = true
      else
        updateWt(e, minsz)
        i += 1

    while i < cp.nedges do
      val e = g.edges(cp.edges(i))
      if bend || cp.edges(i) == epIdx then updateWt(e, if isHorz(g, e) then hsz else vsz)
      i += 1

  /** `markSmall`: `cp` is a graph node. If it is small, mark its adjacent
    * cells as usable. */
  private def markSmall(cp: Cell): Unit =
    if IS_SMALL(cp.bb.ury - cp.bb.lly) then
      var i = 0
      while i < cp.nsides do
        var onp = cp.sides(i)
        if onp.isVert then
          if onp.cells(0) eq cp then // onp on the right of cp
            var ocp = onp.cells(1)
            ocp.flags |= MZ_SMALLV
            onp = ocp.sides(M_RIGHT)
            while (onp ne null) && !onp.cells(1).isNode do
              ocp = onp.cells(1)
              ocp.flags |= MZ_SMALLV
              onp = ocp.sides(M_RIGHT)
          else // onp on the left of cp
            var ocp = onp.cells(0)
            ocp.flags |= MZ_SMALLV
            onp = ocp.sides(M_LEFT)
            while (onp ne null) && !onp.cells(0).isNode do
              ocp = onp.cells(0)
              ocp.flags |= MZ_SMALLV
              onp = ocp.sides(M_LEFT)
        i += 1

    if IS_SMALL(cp.bb.urx - cp.bb.llx) then
      var i = 0
      while i < cp.nsides do
        var onp = cp.sides(i)
        if !onp.isVert then
          if onp.cells(0) eq cp then // onp on the top of cp
            var ocp = onp.cells(1)
            ocp.flags |= MZ_SMALLH
            onp = ocp.sides(M_TOP)
            while (onp ne null) && !onp.cells(1).isNode do
              ocp = onp.cells(1)
              ocp.flags |= MZ_SMALLH
              onp = ocp.sides(M_TOP)
          else // onp on the bottom of cp
            var ocp = onp.cells(0)
            ocp.flags |= MZ_SMALLH
            onp = ocp.sides(M_BOTTOM)
            while (onp ne null) && !onp.cells(0).isNode do
              ocp = onp.cells(0)
              ocp.flags |= MZ_SMALLH
              onp = ocp.sides(M_BOTTOM)
        i += 1

  /** `createSEdges`: the edges between the sides of a free cell. */
  private def createSEdges(cp: Cell, g: SGraph): Unit =
    val bb  = cp.bb
    var hwt = delta * (bb.urx - bb.llx)
    var vwt = delta * (bb.ury - bb.lly)
    var wt  = (hwt + vwt) / 2.0 + mu

    // small channels get a high cost to guide routes to more spacious ones
    if IS_SMALL(bb.ury - bb.lly) && !cp.isSmallV then
      hwt = BIG
      wt = BIG
    if IS_SMALL(bb.urx - bb.llx) && !cp.isSmallH then
      vwt = BIG
      wt = BIG

    val s = cp.sides
    def add(a: SNode, b: SNode, w: Double): Unit =
      cp.edges(cp.nedges) = g.createSEdge(a, b, w)
      cp.nedges += 1
    if (s(M_LEFT) ne null) && (s(M_TOP) ne null) then add(s(M_LEFT), s(M_TOP), wt)
    if (s(M_TOP) ne null) && (s(M_RIGHT) ne null) then add(s(M_TOP), s(M_RIGHT), wt)
    if (s(M_LEFT) ne null) && (s(M_BOTTOM) ne null) then add(s(M_LEFT), s(M_BOTTOM), wt)
    if (s(M_BOTTOM) ne null) && (s(M_RIGHT) ne null) then add(s(M_BOTTOM), s(M_RIGHT), wt)
    if (s(M_TOP) ne null) && (s(M_BOTTOM) ne null) then add(s(M_TOP), s(M_BOTTOM), vwt)
    if (s(M_LEFT) ne null) && (s(M_RIGHT) ne null) then add(s(M_LEFT), s(M_RIGHT), hwt)

  /** `findSVert`: find the snode at a point, or create it. */
  private def findSVert(g: SGraph, cdt: OrderedSet[PointF, SNode], p: PointF, isVert: Boolean): SNode =
    val i = cdt.matchIndex(p)
    if i >= 0 then cdt.values(i)
    else
      val np = g.createSNode()
      np.isVert = isVert
      cdt.insert(p, np)
      np

  /** `mkMazeGraph`: create and fill the search graph of the maze. */
  private def mkMazeGraph(cells: Array[Cell], gcells: Array[Cell], bb: BoxF): SGraph =
    val ncells = cells.length
    val bound  = 4 * ncells
    val g      = SGraph(bound + 2)
    val vdict  = OrderedSet[PointF, SNode](vcmpid)
    val hdict  = OrderedSet[PointF, SNode](hcmpid)

    // For each cell, create if necessary and attach a node in the search
    // graph for each internal face.
    var i = 0
    while i < ncells do
      val cp = cells(i)
      cp.nsides = 4
      cp.sides = new Array[SNode](4)
      if cp.bb.urx < bb.urx then
        val np = findSVert(g, vdict, PointF(cp.bb.urx, cp.bb.lly), true)
        np.cells(0) = cp
        cp.sides(M_RIGHT) = np
      if cp.bb.ury < bb.ury then
        val np = findSVert(g, hdict, PointF(cp.bb.llx, cp.bb.ury), false)
        np.cells(0) = cp
        cp.sides(M_TOP) = np
      if cp.bb.llx > bb.llx then
        val np = findSVert(g, vdict, cp.bb.ll, true)
        np.cells(1) = cp
        cp.sides(M_LEFT) = np
      if cp.bb.lly > bb.lly then
        val np = findSVert(g, hdict, cp.bb.ll, false)
        np.cells(1) = cp
        cp.sides(M_BOTTOM) = np
      i += 1

    // For each gcell (a graph node), connect it to its search nodes.
    var maxdeg = 0
    for cp <- gcells do
      val cpSides = ArrayBuffer.empty[SNode]
      // dtmatch, then dtnext while the test holds
      def walk(dict: OrderedSet[PointF, SNode], pt: PointF, test: PointF => Boolean, side: Int): Unit =
        var k = dict.matchIndex(pt)
        if k >= 0 then
          while k < dict.size && test(dict.keys(k)) do
            cpSides += dict.values(k)
            dict.values(k).cells(side) = cp
            k += 1
      val ll = cp.bb.ll
      walk(hdict, ll, _.x < cp.bb.urx, 1)
      walk(vdict, ll, _.y < cp.bb.ury, 1)
      walk(hdict, PointF(ll.x, cp.bb.ury), _.x < cp.bb.urx, 0)
      walk(vdict, PointF(cp.bb.urx, cp.bb.lly), _.y < cp.bb.ury, 0)
      cp.nsides = cpSides.length
      cp.sides = cpSides.toArray
      if cp.nsides > maxdeg then maxdeg = cp.nsides

    // Mark cells that are small because of a small node, not because of the
    // close alignment of two rectangles.
    gcells.foreach(markSmall)

    // set the index of the two dummy nodes for real nodes
    g.nodes(g.nnodes).index = g.nnodes
    g.nodes(g.nnodes + 1).index = g.nnodes + 1

    // create the edges (initSEdges sizes the C arrays only)
    i = 0
    while i < ncells do
      createSEdges(cells(i), g)
      i += 1

    // chkSgraph
    i = 0
    while i < g.nnodes do
      val np = g.nodes(i)
      if (np.cells(0) eq null) || (np.cells(1) eq null) then
        throw IllegalStateException(s"ortho: search graph node $i has no cell")
      i += 1

    // save the core graph state
    g.gsave()
    g

  /** `mkMaze`: the maze of a set of node boxes. Each node gives its centre
    * and its `ND_xsize`/`ND_ysize`. */
  def mkMaze(nodes: Vector[Ortho.Node]): Maze =
    var bbLLx = Double.MaxValue
    var bbLLy = Double.MaxValue
    var bbURx = -Double.MaxValue
    var bbURy = -Double.MaxValue
    val gcells = nodes.map { n =>
      val w2 = math.max(1, n.xsize / 2.0)
      val h2 = math.max(1, n.ysize / 2.0)
      val bb = BoxF(n.x - w2, n.y - h2, n.x + w2, n.y + h2)
      bbLLx = math.min(bbLLx, bb.llx)
      bbLLy = math.min(bbLLy, bb.lly)
      bbURx = math.max(bbURx, bb.urx)
      bbURy = math.max(bbURy, bb.ury)
      val cp = Cell(bb)
      cp.flags |= MZ_ISNODE
      cp
    }.toArray

    val BB = BoxF(bbLLx - MARGIN, bbLLy - MARGIN, bbURx + MARGIN, bbURy + MARGIN)
    val rects = Partition.partition(gcells.map(_.bb), BB)

    val cells = rects.map(r => Cell(r)).toArray
    val sg    = mkMazeGraph(cells, gcells, BB)
    Maze(cells, gcells, sg)

end Maze
