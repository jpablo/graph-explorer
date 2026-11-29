package org.jpablo.graphexplorer.gxcore.layout

import org.jpablo.graphexplorer.gxcore.model.LayoutPoint

/** The places of the free layout that the app computes (ADR 0004).
  *
  *   - A node with no stored place gets a place near its neighbours, outside each group box that does not hold it,
  *     and inside the box of its own group ([[placeNew]]).
  *   - A drop or a drag never puts a node where it touches a node that does not move ([[freeShift]]).
  *   - Two nodes that touch make `neato` draw each arrow straight ([[touchingPair]]).
  *
  * All the boxes are in the frame of the layout: points, with the y axis up.
  */
object FreePlacement:

  /** A box with its sides parallel to the axes. */
  final case class Box(x0: Double, y0: Double, x1: Double, y1: Double) derives CanEqual:
    def width: Double  = x1 - x0
    def height: Double = y1 - y0
    def center: LayoutPoint = LayoutPoint((x0 + x1) / 2, (y0 + y1) / 2)

    def grow(d: Double): Box     = Box(x0 - d, y0 - d, x1 + d, y1 + d)
    def union(other: Box): Box   = Box(x0 min other.x0, y0 min other.y0, x1 max other.x1, y1 max other.y1)
    def moved(dx: Double, dy: Double): Box = Box(x0 + dx, y0 + dy, x1 + dx, y1 + dy)

    /** True when the two boxes have a common part with an area. Two boxes that only share a side do not. */
    def intersects(other: Box): Boolean = x0 < other.x1 && other.x0 < x1 && y0 < other.y1 && other.y0 < y1

    /** True when `other` is inside this box. */
    def holds(other: Box): Boolean = x0 <= other.x0 && other.x1 <= x1 && y0 <= other.y0 && other.y1 <= y1

  object Box:
    /** The box with the center `c`, the width `w` and the height `h`. */
    def around(c: LayoutPoint, w: Double, h: Double): Box = Box(c.x - w / 2, c.y - h / 2, c.x + w / 2, c.y + h / 2)

  /** The margin of `neato` around each node for the routes of the arrows: 0.8 of the default `sep` (4 points). When
    * two nodes with this margin overlap, `neato` writes "some nodes with margin (3.20,3.20) touch - falling back to
    * straight line edges", and it draws each arrow of the drawing as a straight line.
    */
  val TouchMargin = 3.2

  /** The margin of a place that the app computes: a little more than the margin of `neato`. */
  private val Clearance = TouchMargin + 0.4

  /** The margin of a group box around its nodes and around the box of each child group, as in `ClusterLabelRoom`. */
  val GroupMargin = 8.0

  /** True when the nodes `a` and `b` touch for `neato`. */
  def touch(a: Box, b: Box): Boolean =
    val (ga, gb) = (a.grow(TouchMargin), b.grow(TouchMargin))
    ga.x0 <= gb.x1 && gb.x0 <= ga.x1 && ga.y0 <= gb.y1 && gb.y0 <= ga.y1

  private def tooNear(a: Box, b: Box): Boolean = a.grow(Clearance).intersects(b.grow(Clearance))

  /** Two nodes that touch, by their ids, the pair with the smallest gap first. None when no nodes touch. */
  def touchingPair(nodes: Map[String, Box]): Option[(String, String)] =
    val list = nodes.toVector.sortBy(_._1)
    def gap(a: Box, b: Box): Double = ((a.x0 - b.x1) max (b.x0 - a.x1)) max ((a.y0 - b.y1) max (b.y0 - a.y1))
    val pairs =
      for
        i <- list.indices.iterator
        j <- (i + 1 until list.size).iterator
        if touch(list(i)._2, list(j)._2)
      yield (gap(list(i)._2, list(j)._2), list(i)._1, list(j)._1)
    pairs.minByOption(_._1).map((_, a, b) => (a, b))

  /** The grid offsets `(i, j)` up to `radius` steps, the nearest first. Equal distances keep a fixed order. */
  private def offsets(radius: Int): Vector[(Int, Int)] =
    (for
      i <- -radius to radius
      j <- -radius to radius
    yield (i, j)).toVector.sortBy((i, j) => (i * i + j * j, math.abs(j), j, i))

  private lazy val searchOffsets: Vector[(Int, Int)] = offsets(SearchRadius)

  /** The number of grid steps that a search goes in each direction. */
  val SearchRadius = 40

  /** The smallest move on the grid, as `(dx, dy)`, that keeps each box of `moving` away from each box of `still`:
    * no moving box touches a still box. `(0, 0)` when no box touches, or when the search finds no free place.
    * The boxes of `moving` move as one block.
    */
  def freeShift(moving: Seq[Box], still: Seq[Box], grid: Double): (Double, Double) =
    if moving.isEmpty || still.isEmpty then (0.0, 0.0)
    else
      val reach = moving.reduce(_.union(_))
      def free(dx: Double, dy: Double): Boolean =
        val block = reach.moved(dx, dy).grow(2 * Clearance)
        val near  = still.filter(_.intersects(block))
        near.isEmpty || moving.forall(m => near.forall(s => !tooNear(m.moved(dx, dy), s)))
      searchOffsets.iterator
        .map((i, j) => (i * grid, j * grid))
        .find(free.tupled)
        .getOrElse((0.0, 0.0))

  /** The label of a group: its width and height in points, and its side. A top label has its band at the top. */
  final case class Label(w: Double, h: Double, top: Boolean) derives CanEqual

  /** The groups of a drawing.
    *
    * @param groupOf the innermost group of each node, by node id. A node in no group is not here.
    * @param parent  the parent group of each group, by group id. A top group is not here.
    * @param labels  the label of each group that has one, by group id
    */
  final case class Groups(groupOf: Map[String, String], parent: Map[String, String], labels: Map[String, Label]):

    /** The groups that hold the node `id`, from the innermost group out. */
    def ancestorsOf(id: String): Vector[String] =
      groupOf.get(id).fold(Vector.empty)(g => g +: Iterator.iterate(parent.get(g))(_.flatMap(parent.get)).take(64).flatten.toVector)

    /** The groups that hold the group `g`, also `g`. */
    def chainOf(g: String): Vector[String] = g +: Iterator.iterate(parent.get(g))(_.flatMap(parent.get)).take(64).flatten.toVector

    lazy val all: Set[String] = groupOf.values.toSet ++ parent.keySet ++ parent.values ++ labels.keySet

    lazy val children: Map[String, Vector[String]] = parent.toVector.groupMap(_._2)(_._1).view.mapValues(_.sorted).toMap

  object Groups:
    val empty: Groups = Groups(Map.empty, Map.empty, Map.empty)

  /** The box of each group with a node: the box that the canvas draws (see `ClusterLabelRoom`). It has a margin of
    * [[GroupMargin]] around its nodes and around the box of each child group, and a band for its label.
    *
    * @return the full box, and the box with no label band, by group id
    */
  def groupBoxes(nodes: Map[String, Box], groups: Groups): Map[String, (Box, Box)] =
    val tight = scala.collection.mutable.Map.empty[String, Box]
    nodes.foreach: (id, box) =>
      groups.ancestorsOf(id).foreach(g => tight(g) = tight.get(g).fold(box)(_.union(box)))
    boxesFrom(tight.toMap, groups)

  private def boxesFrom(tight: Map[String, Box], groups: Groups): Map[String, (Box, Box)] =
    val out = scala.collection.mutable.Map.empty[String, (Box, Box)]
    def boxOf(g: String, depth: Int): Option[(Box, Box)] =
      out.get(g).orElse:
        if depth > 64 then None
        else
          tight.get(g).map: t =>
            val content = groups.children.getOrElse(g, Vector.empty).flatMap(c => boxOf(c, depth + 1)).foldLeft(t.grow(GroupMargin)): (b, child) =>
              b.union(child._1.grow(GroupMargin))
            val full = groups.labels.get(g).fold(content)(l => withLabel(content, l))
            out(g) = (full, content)
            (full, content)
    tight.keys.foreach(boxOf(_, 0))
    out.toMap

  /** The box `content` with a band for the label `l`, and at least as wide as the label with two margins. */
  private def withLabel(content: Box, l: Label): Box =
    val band  = l.h + GroupMargin
    val tall  = if l.top then content.copy(y1 = content.y1 + band) else content.copy(y0 = content.y0 - band)
    val extra = (l.w + 2 * GroupMargin - tall.width) max 0.0
    tall.copy(x0 = tall.x0 - extra / 2, x1 = tall.x1 + extra / 2)

  /** A node with no stored place: its id, its size in points, and the place where the search starts (for example
    * the place of `neato`).
    */
  final case class Pending(id: String, start: LayoutPoint, w: Double, h: Double)

  /** A place for each node of `pending`, on the grid of `grid` points (ADR 0004).
    *
    * The nodes get their places in their order. Each place is the nearest free place on the grid to the start:
    *   - The node does not touch a node of `placed` or a node that got its place before it.
    *   - The node is outside the box of each group that does not hold it.
    *   - The node is inside the box of its innermost group (with no label band), when that group has a box.
    *   - With the node, the box of each group that holds it covers no new node and no new box of a different group.
    *
    * When no place on the grid in [[SearchRadius]] steps meets all the rules, the search drops the rule of the own
    * group box, and then the rules of the boxes. With no free place, the node goes to its start on the grid.
    *
    * @param placed the nodes with a place, by id
    */
  def placeNew(placed: Map[String, Box], groups: Groups, pending: Seq[Pending], grid: Double): Map[String, LayoutPoint] =
    pending
      .foldLeft((placed, Vector.empty[(String, LayoutPoint)])): (acc, p) =>
        val (nodes, out) = acc
        val at           = placeOne(nodes, groups, p, grid)
        (nodes + (p.id -> Box.around(at, p.w, p.h)), out :+ (p.id -> at))
      ._2
      .toMap

  private def placeOne(nodes: Map[String, Box], groups: Groups, p: Pending, grid: Double): LayoutPoint =
    val own       = groups.ancestorsOf(p.id)
    val ownSet    = own.toSet
    val tight     = scala.collection.mutable.Map.empty[String, Box]
    nodes.foreach: (id, box) =>
      groups.ancestorsOf(id).foreach(g => tight(g) = tight.get(g).fold(box)(_.union(box)))
    val before    = boxesFrom(tight.toMap, groups)
    val foreign   = before.collect { case (g, (box, _)) if !ownSet.contains(g) => g -> box }
    val inner     = own.headOption.flatMap(before.get).map(_._2)
    // The nodes and the groups that a box of an own group must not cover. A node that a box covers before the new
    // node comes stays allowed: the rule is only for the new node.
    def members(g: String): Set[String] = nodes.keySet.filter(id => groups.ancestorsOf(id).contains(g))
    val outside   = own.map(g => g -> nodes.filter((id, _) => !members(g).contains(id))).toMap
    def related(g: String, h: String): Boolean = groups.chainOf(h).contains(g) || groups.chainOf(g).contains(h)

    def nodesFree(r: Box): Boolean        = nodes.valuesIterator.forall(m => !tooNear(r, m))
    def outsideForeign(r: Box): Boolean   = foreign.valuesIterator.forall(b => !r.grow(1).intersects(b))
    def insideOwn(r: Box): Boolean        = inner.forall(_.holds(r))
    def ownBoxesClean(r: Box): Boolean =
      own.isEmpty || {
        val next  = tight.toMap ++ own.map(g => g -> tight.get(g).fold(r)(_.union(r)))
        val after = boxesFrom(next, groups)
        own.forall: g =>
          after.get(g).forall: (box, _) =>
            val old = before.get(g).map(_._1)
            def isNew(other: Box) = box.intersects(other) && !old.exists(_.intersects(other))
            outside(g).valuesIterator.forall(m => !isNew(m)) &&
              before.forall((h, hb) => related(g, h) || !isNew(hb._1))
      }

    val start = LayoutPoint(math.round(p.start.x / grid) * grid, math.round(p.start.y / grid) * grid)
    def candidates = searchOffsets.iterator.map((i, j) => LayoutPoint(start.x + i * grid, start.y + j * grid))
    def first(ok: Box => Boolean): Option[LayoutPoint] = candidates.find(c => ok(Box.around(c, p.w, p.h)))
    first(r => nodesFree(r) && outsideForeign(r) && insideOwn(r) && ownBoxesClean(r))
      .orElse(first(r => nodesFree(r) && outsideForeign(r) && ownBoxesClean(r)))
      .orElse(first(nodesFree))
      .getOrElse(start)

end FreePlacement
