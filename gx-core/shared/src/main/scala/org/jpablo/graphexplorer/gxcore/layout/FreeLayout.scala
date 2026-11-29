package org.jpablo.graphexplorer.gxcore.layout

import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{Arrow, ArrowId, AttributeId, Attributes, NodeId}
import org.jpablo.graphexplorer.viewer.settings.FreeLayoutAttributes

/** The graph that Graphviz draws for a diagram in the manual mode (ADR 0004).
  *
  * The free layout pins each node with a stored position (`pos="x,y!"`), and
  * the engine places each other node around the pinned nodes. The pins go
  * only into the text for the render. The source never gets them.
  *
  * The engine is `neato`:
  *   - `neato` keeps each pinned node exactly at its place, also in a group.
  *     `fdp` lays out a group as one unit, and it moves the pinned nodes of a
  *     group and the pinned nodes around it.
  *   - `neato` draws each group (a DOT cluster) as a box around its nodes.
  *   - `inputscale=72` reads a position in points, as the layout stores it.
  *     With no `inputscale`, Graphviz reads the position in inches.
  *   - `splines=true` routes each arrow around the nodes.
  *   - `overlap=true` (the default) turns off the overlap removal. The overlap
  *     removal moves a pinned node.
  *
  * The render also drops the graph attributes that move the pinned nodes
  * ([[droppedGraphAttributes]]).
  */
object FreeLayout:

  /** The engine of the free layout. */
  val Engine: String = FreeLayoutAttributes.engine.toString

  /** The graph attributes of the free layout. They replace the same attributes of the source. The list is in shared
    * code ([[FreeLayoutAttributes]]), because the rules of the Manual mode in the UI read it too (ADR 0005).
    */
  val graphAttributes: Vector[(String, String)] = FreeLayoutAttributes.replaced

  /** The graph attributes of the source that a free layout drops, only in the text for the render (ADR 0004).
    *
    * They move the pinned nodes, or they turn the drawing, and then a place on the screen is not the place of the
    * layout. We checked this with `neato` (Graphviz 14), with pins at (0,0), (200,100) and (100,300):
    *   - `ratio` with a number, `fill` or `expand` scales the places. `auto` and `compress` do not move them, but they
    *     have no use with pins, so the render drops each value.
    *   - `normalize` turns the layout, and `scale` scales it.
    *   - `mode=hier` ignores the pins.
    *   - `dimen` (and `dim`) above 2 give a `pos` with three numbers.
    *   - `rotate=90`, `landscape` and `orientation=landscape` turn the SVG. Then the screen matrix of the drawing has
    *     no scale on its x axis, and a drag divides by it.
    */
  val droppedGraphAttributes: Set[String] = FreeLayoutAttributes.dropped

  /** The graph for the render.
    *
    * The same graph when the layout is not manual (`DiagramLayout.isManual`).
    * Thus an automatic diagram renders exactly as before. A manual layout
    * always uses `neato`, also with no position: an empty diagram in the
    * manual mode, and a node with no position, get an automatic place from
    * `neato`. The caller gives the layout restricted to the nodes of the full
    * graph (`DiagramLayout.restrictedTo`). A stored id that this graph does
    * not have adds no node.
    */
  def renderGraph(graph: ViewerGraph, layout: DiagramLayout): ViewerGraph =
    if !layout.isManual then graph
    else
      val elements = graph.elements
      val nodes = elements.nodes.map: (id, node) =>
        layout.point(id.value) match
          case None    => id -> node
          case Some(p) => id -> node.modifyAttrs.using(_ ++ Attributes.of("pos" -> posValue(p)))
      val engine = graphAttributes.map((k, v) => AttributeId(k) -> AttrValue(v)).toMap
      val kept   = elements.graphAttributes.filterNot((k, _) => droppedGraphAttributes.contains(k.value))
      graph.copy(elements = elements.copy(nodes = nodes, graphAttributes = kept ++ engine))

  /** The `pos` value of a pinned node: `x,y!`, in points, with no exponent. A value beyond the range of a layout
    * (`DiagramLayout.MaxCoordinate`) stops at the edge of the range, so the number has no more than eight digits
    * before the point.
    */
  def posValue(point: LayoutPoint): String =
    val p = point.clamped
    s"${number(p.x)},${number(p.y)}!"

  /** A number with no exponent and no `.0`: `12345678.5`, `0.01`, `27`. */
  private[gxcore] def number(v: Double): String =
    val plain = BigDecimal(v).bigDecimal.stripTrailingZeros.toPlainString
    if plain == "-0" then "0" else plain

  /** The key of each arrow for its bend points (part 4 of the feature).
    *
    * The key is `<source>[:<port>]-><target>[:<port>]#<n>`. `n` counts the
    * arrows with the same ends and ports, from 1, in the order of the source.
    * The key does not use `Arrow.seq`. In DOT, `seq` counts each arrow of the
    * file, so a new arrow before this arrow changes it.
    *
    * An id gets a `\` before each `\`, `:`, `->` and `#` in it, and a port gets one before each `\`, `->` and `#`
    * (see [[keyPart]]). Thus the quoted id `"a:b"` and the node `a` with the port `b` have different keys. The key of
    * an id with none of these characters does not change, so an older side file keeps its bends.
    */
  def arrowKeys(graph: ViewerGraph): Map[ArrowId, String] =
    def ends(a: Arrow): String =
      val sp = a.sourcePort.fold("")(p => ":" + keyPart(p, port = true))
      val tp = a.targetPort.fold("")(p => ":" + keyPart(p, port = true))
      s"${keyPart(a.source.value, port = false)}$sp${Arrow.titleIdSeparator}${keyPart(a.target.value, port = false)}$tp"
    graph.arrows.values.toVector
      .groupBy(ends)
      .flatMap: (prefix, same) =>
        same.sortBy(_.seq).zipWithIndex.map((arrow, i) => arrow.id -> s"$prefix#${i + 1}")

  /** The layout after a canvas edit from `before` to `after` that deletes nodes or arrows (ADR 0004).
    *
    *   - Each node of `before` that `after` does not have loses its place. Else a new node with the same id (the
    *     next free letter id) goes to the old place.
    *   - Each arrow of `before` that `after` does not have loses its bends. Else a new arrow with the same ends
    *     takes the old bends.
    *   - Each arrow that stays gets its bends under its new key. The key counts the arrows with the same ends, so
    *     the delete of the first of two parallel arrows changes the key of the second from `#2` to `#1`.
    *   - A key or an id that `before` does not have stays: the layout keeps them (see `DiagramLayout`).
    *
    * The mode does not change: a manual layout with no position left stays manual. An edit of the source does not
    * use this. A person can cut a line of the source and paste it again, and the node then keeps its place.
    */
  def afterRemoval(layout: DiagramLayout, before: ViewerGraph, after: ViewerGraph): DiagramLayout =
    val goneNodes = (before.nodeIds -- after.nodeIds).map(_.value)
    val oldKeys   = arrowKeys(before)
    val newKeys   = arrowKeys(after)
    val known     = oldKeys.values.toSet
    val rekeyed =
      for
        (id, newKey) <- newKeys
        oldKey       <- oldKeys.get(id)
        entry        <- layout.arrows.get(oldKey)
      yield newKey -> entry
    val next = layout.copy(
      nodes = layout.nodes -- goneNodes,
      arrows = layout.arrows.filterNot((key, _) => known.contains(key)) ++ rekeyed
    )
    if next == layout then layout else next.copy(manual = layout.isManual)

  /** An id or a port in the key of an arrow, with a `\` before each character that marks a part of the key. A port
    * keeps its `:`, because a compass point (`p:n`) is a part of the port, and the first `:` with no `\` ends the
    * id. Thus each key names one arrow.
    */
  private def keyPart(text: String, port: Boolean): String =
    if !text.exists(c => c == '\\' || c == ':' || c == '#' || c == '>') then text
    else
      val out = StringBuilder()
      text.indices.foreach: i =>
        val c = text(i)
        val marked =
          c == '\\' || c == '#' || (!port && c == ':') || (c == '-' && i + 1 < text.length && text(i + 1) == '>')
        if marked then out += '\\'
        out += c
      out.result()

  /** The layout after a canvas edit from `before` to `after` that changes the ids of arrows and deletes nothing: a
    * move of an end of an arrow to a different node, or a reverse of an arrow (ADR 0004). The edit is one step of the
    * history with this layout.
    *
    *   - `renamed` gives the old id of each arrow with a new id, by its new id. The arrow keeps its bends under its
    *     new key. A moved end keeps the bends, as a move of one end of an arrow does: the person put them, and
    *     Straighten removes them.
    *   - The bends of each arrow of `reversed` (by its new id) go in the reverse order, so the route stays the same.
    *   - Each other arrow gets its bends under its new key: the number `#n` of a parallel arrow can change.
    *   - The old key of a renamed arrow loses its bends. Else a later arrow with that key takes them.
    *   - A key that `before` does not have stays: the layout keeps it (see `DiagramLayout`).
    */
  def afterArrowChange(
      layout:   DiagramLayout,
      before:   ViewerGraph,
      after:    ViewerGraph,
      renamed:  Map[ArrowId, ArrowId],
      reversed: Set[ArrowId] = Set.empty
  ): DiagramLayout =
    if layout.arrows.isEmpty then layout
    else
      val oldKeys = arrowKeys(before)
      val newKeys = arrowKeys(after)
      val known   = oldKeys.values.toSet
      val rekeyed =
        for
          (id, newKey) <- newKeys
          oldKey       <- oldKeys.get(renamed.getOrElse(id, id))
          entry        <- layout.arrows.get(oldKey)
        yield newKey -> (if reversed.contains(id) then entry.copy(points = entry.points.reverse) else entry)
      val next = layout.copy(arrows = layout.arrows.filterNot((key, _) => known.contains(key)) ++ rekeyed)
      if next == layout then layout else next.copy(manual = layout.isManual)

  /** The bend points of each arrow of `graph` that has bend points, by its id (part 4 of the feature).
    *
    * The bends apply only in a free layout (the manual mode). An automatic diagram draws with its own engine, and that
    * engine routes each arrow. A key that the graph does not have gives nothing, and the layout keeps it.
    */
  def bendsByArrow(graph: ViewerGraph, layout: DiagramLayout): Map[ArrowId, Vector[LayoutPoint]] =
    if !layout.isManual || layout.arrows.isEmpty then Map.empty
    else
      arrowKeys(graph).flatMap: (id, key) =>
        val points = layout.bends(key)
        Option.when(points.nonEmpty)(id -> points)

  /** The keys of the arrows of `graph` with both ends in `nodes`. A move of these nodes moves the bends of these
    * arrows by the same amount.
    */
  def arrowKeysWithin(graph: ViewerGraph, nodes: Set[NodeId]): Set[String] =
    if nodes.isEmpty then Set.empty
    else
      val keys = arrowKeys(graph)
      graph.arrows.values.iterator
        .filter(a => nodes.contains(a.source) && nodes.contains(a.target))
        .flatMap(a => keys.get(a.id))
        .toSet

