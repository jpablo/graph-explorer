package org.jpablo.graphexplorer.graphviz.layout.ortho

import org.jpablo.graphexplorer.graphviz.layout.DfsFrame
import scala.collection.mutable.{ArrayBuffer, Stack}

/** `snode` (sgraph.h): a node of the search graph. It is one side of a cell
  * of the maze, or a dummy node for the centre of a graph node. */
private[ortho] final class SNode(var index: Int):
  var nVal: Int       = 0
  var nIdx: Int       = 0
  var nDad: SNode     = null
  var nEdge: Int      = -1 // index of the edge in sgraph.edges
  var nAdj: Int       = 0
  var saveNAdj: Int   = 0
  val cells           = new Array[Cell](2) // [0] left or bottom, [1] top or right
  val adjEdgeList     = ArrayBuffer.empty[Int]
  var isVert: Boolean = false

  /** `addEdgeToNode`: the C code writes at position n_adj. */
  def addEdge(idx: Int): Unit =
    if nAdj < adjEdgeList.length then adjEdgeList(nAdj) = idx else adjEdgeList += idx
    nAdj += 1

/** `sedge` (sgraph.h). */
private[ortho] final class SEdge:
  var weight: Double = 0
  var cnt: Int       = 0
  var v1: Int        = 0
  var v2: Int        = 0

/** `sgraph` (sgraph.c): the search graph, with the shortest path search. */
private[ortho] final class SGraph(capacity: Int):
  var nnodes: Int      = 0
  var nedges: Int      = 0
  var saveNnodes: Int  = 0
  var saveNedges: Int  = 0
  val nodes: Array[SNode] = Array.tabulate(capacity)(i => SNode(i))
  val edges            = ArrayBuffer.empty[SEdge]

  /** `gsave`. */
  def gsave(): Unit =
    saveNnodes = nnodes
    saveNedges = nedges
    var i = 0
    while i < nnodes do
      nodes(i).saveNAdj = nodes(i).nAdj
      i += 1

  /** `reset`. */
  def reset(): Unit =
    nnodes = saveNnodes
    nedges = saveNedges
    var i = 0
    while i < nnodes do
      nodes(i).nAdj = nodes(i).saveNAdj
      i += 1
    while i < nnodes + 2 do
      nodes(i).nAdj = 0
      i += 1

  /** `createSNode`. */
  def createSNode(): SNode =
    val np = nodes(nnodes)
    np.index = nnodes
    nnodes += 1
    np

  /** `createSEdge`. A slot that `reset` freed is used again. */
  def createSEdge(v1: SNode, v2: SNode, wt: Double): Int =
    val idx = nedges
    nedges += 1
    if idx == edges.length then edges += SEdge()
    val e = edges(idx)
    e.v1 = v1.index
    e.v2 = v2.index
    e.weight = wt
    e.cnt = 0
    v1.addEdge(idx)
    v2.addEdge(idx)
    idx

  private def adjacentNode(e: SEdge, n: SNode): SNode =
    if e.v1 == n.index then nodes(e.v2) else nodes(e.v1)

  /** `shortPath`: Dijkstra from `from` to `to` on the negated values. The
    * C code computes the new value in double and stores it in an int, so
    * the value truncates toward zero. Returns true on a heap overflow. */
  def shortPath(pq: PQ, from: SNode, to: SNode): Boolean =
    var x = 0
    while x < nnodes do
      nodes(x).nVal = SGraph.UNSEEN
      x += 1

    pq.init()
    if pq.insert(from) then return true
    from.nDad = null
    from.nVal = 0

    var n = pq.remove()
    var done = false
    while !done && (n ne null) do
      n.nVal *= -1
      if n eq to then done = true
      else
        var y = 0
        while y < n.nAdj do
          val ei   = n.adjEdgeList(y)
          val e    = edges(ei)
          val adjn = adjacentNode(e, n)
          if adjn.nVal < 0 then
            val d = (-(n.nVal + e.weight)).toInt
            if adjn.nVal == SGraph.UNSEEN then
              adjn.nVal = d
              if pq.insert(adjn) then return true
              adjn.nDad = n
              adjn.nEdge = ei
            else if adjn.nVal < d then
              pq.update(adjn, d)
              adjn.nDad = n
              adjn.nEdge = ei
          y += 1
        n = pq.remove()
    false

private[ortho] object SGraph:
  val UNSEEN: Int = Int.MinValue

/** `fPQ.c`: the max-heap of the shortest path search. `pq(0)` is a guard
  * node with the value 0. */
private[ortho] final class PQ(sz: Int):
  private val guard = SNode(-1)
  private val pq    = new Array[SNode](sz + 1)
  pq(0) = guard
  private val pqSize = sz
  private var pqCnt  = 0

  def init(): Unit = pqCnt = 0

  private def upheap(k0: Int): Unit =
    var k    = k0
    val x    = pq(k)
    val v    = x.nVal
    var next = k / 2
    var n    = pq(next)
    while n.nVal < v do
      pq(k) = n
      n.nIdx = k
      k = next
      next /= 2
      n = pq(next)
    pq(k) = x
    x.nIdx = k

  /** `PQ_insert`. Returns true on a heap overflow. */
  def insert(np: SNode): Boolean =
    if pqCnt == pqSize then
      System.err.println("Error: Heap overflow")
      true
    else
      pqCnt += 1
      pq(pqCnt) = np
      upheap(pqCnt)
      false

  private def downheap(k0: Int): Unit =
    var k   = k0
    val x   = pq(k)
    val v   = x.nVal
    val lim = pqCnt / 2
    var stop = false
    while !stop && k <= lim do
      var j = k + k
      var n = pq(j)
      if j < pqCnt then
        if n.nVal < pq(j + 1).nVal then
          j += 1
          n = pq(j)
      if v >= n.nVal then stop = true
      else
        pq(k) = n
        n.nIdx = k
        k = j
    pq(k) = x
    x.nIdx = k

  /** `PQremove`: null when the heap is empty. */
  def remove(): SNode =
    if pqCnt != 0 then
      val n = pq(1)
      pq(1) = pq(pqCnt)
      pqCnt -= 1
      if pqCnt != 0 then downheap(1)
      n
    else null

  /** `PQupdate`. */
  def update(n: SNode, d: Int): Unit =
    n.nVal = d
    upheap(n.nIdx)

/** `rawgraph.c`: the constraint graph of the segments in one channel. */
private[ortho] final class RawGraph(val nvs: Int):
  private val UNSCANNED = 0
  private val SCANNING  = 1
  private val SCANNED   = 2

  val color        = new Array[Int](nvs)
  val topsortOrder = new Array[Int](nvs)
  val adjList: Array[ArrayBuffer[Int]] = Array.fill(nvs)(ArrayBuffer.empty[Int])

  /** `insert_edge`: an edge FROM v1 TO v2, if it is not there. */
  def insertEdge(v1: Int, v2: Int): Unit =
    if !edgeExists(v1, v2) then adjList(v1) += v2

  /** `remove_redge`: remove the edge in both directions. */
  def removeRedge(v1: Int, v2: Int): Unit =
    val i = adjList(v1).indexOf(v2)
    if i >= 0 then adjList(v1).remove(i)
    val j = adjList(v2).indexOf(v1)
    if j >= 0 then adjList(v2).remove(j)

  /** `edge_exists`: is there an edge FROM v1 TO v2? */
  def edgeExists(v1: Int, v2: Int): Boolean = adjList(v1).contains(v2)

  /** `DFS_visit`. It is a loop, because a channel can have a path with one
    * segment for each edge of the graph. */
  private def dfsVisit(v: Int, time0: Int, sp: ArrayBuffer[Int]): Int =
    var time = time0
    val path = Stack.empty[DfsFrame[Int, Int]]
    def enter(n: Int): Unit =
      color(n) = SCANNING
      time += 1
      path.push(DfsFrame(n, adjList(n)))
    enter(v)
    while path.nonEmpty do
      val f = path.top
      if f.i < f.items.length then
        val id = f.items(f.i)
        f.i += 1
        if color(id) == UNSCANNED then enter(id)
      else
        color(f.node) = SCANNED
        sp += f.node
        time += 1
        path.pop()
    time

  /** `top_sort`. */
  def topSort(): Unit =
    if nvs == 0 then ()
    else if nvs == 1 then topsortOrder(0) = 0
    else
      var time = 0
      val sp   = ArrayBuffer.empty[Int]
      var i = 0
      while i < nvs do
        if color(i) == UNSCANNED then time = dfsVisit(i, time, sp)
        i += 1
      var count = 0
      while sp.nonEmpty do
        val v = sp.remove(sp.length - 1)
        topsortOrder(v) = count
        count += 1
