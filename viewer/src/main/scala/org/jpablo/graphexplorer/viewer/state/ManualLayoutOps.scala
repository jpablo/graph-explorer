package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.core.Signal
import com.raquo.airstream.state.Var
import org.jpablo.graphexplorer.gxcore.layout.{FreeLayout, FreePlacement}
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint}
import org.jpablo.graphexplorer.viewer.backends.Renderer
import org.jpablo.graphexplorer.viewer.backends.graphviz.SvgWithPositions
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{Arrow, ArrowId, ElementIds, GroupId, GroupMemberId, NodeId}
import org.jpablo.graphexplorer.viewer.utils.ClientPoint

import scala.scalajs.js

/** The manual layout of a diagram (ADR 0004).
  *
  * The manual mode is a stored fact of the layout (`DiagramLayout.isManual`).
  * Manual (Freeze) sets it, also on an empty diagram or before the first
  * drawing, and Arrange removes it. In the manual mode, a node with a stored
  * position stays there, and a node with no stored position gets an automatic
  * place around the pinned nodes. An automatic diagram draws as before.
  *
  * The layout is not in the source. A diagram with a file keeps it in a side
  * file next to the file, and a diagram of the browser library keeps it in its
  * entry (see `DiagramPersistence`). Each change of the layout is a step of the
  * undo history (`UndoOps`). The changes of one gesture are one step.
  *
  * The positions are in the frame of the layout: Graphviz points, node centers,
  * with the y axis up. A render can move the whole drawing in its SVG, because
  * Graphviz moves the box of the graph to the origin. Thus a place from a
  * drawing goes into the frame of the layout with the offset of a pinned node
  * ([[nodePlacesNow]]).
  *
  * The API for the next parts:
  *   - part 2 (a drag of a node): [[moveNodesBy]] or [[placeNodes]], for each
  *     move of the gesture. The history merges the moves of one gesture.
  *   - part 3 (a new node at a point): [[layoutPointAt]], [[newNodePlaceNow]] and [[setGraphWithPlaces]]. A drop,
  *     a paste, New node and a double-click on the empty canvas put the node and its place in one step.
  *   - part 4 (bend points): [[activeBends]] for the render, and [[setArrowBends]], [[removeBend]] and
  *     [[resetArrowRoutes]] for the canvas. The layout keeps the bends in `DiagramLayout.arrows`, by the key of
  *     `FreeLayout.arrowKeys`.
  */
trait ManualLayoutOps:
  this: ViewerState =>

  /** The layout of this diagram. The store sets it when the view opens. */
  lazy val layout: Var[DiagramLayout] = Var(DiagramLayout.empty)

  /** The layout for the render: only the positions of the nodes of the full graph. A stored id that the graph does
    * not have stays in [[layout]], and the render ignores it.
    */
  lazy val activeLayout: Signal[DiagramLayout] =
    layout.signal
      .combineWithFn(fullGraph)((stored, graph) => stored.restrictedTo(graph.nodeIds.map(_.value)))
      .distinct

  /** True when the diagram is in the manual mode: the diagram is a free layout. */
  lazy val hasFreeLayout: Signal[Boolean] = activeLayout.map(_.isManual).distinct

  /** The layout that the renderer draws: [[activeLayout]], and a place for the box of each collapsed group (ADR 0004).
    *
    * The box of a collapsed group is a node of the drawing, but not of the full graph. A box with a member that has a
    * stored place sits at the center of the stored places of its members. Thus a drag of the box moves its members,
    * and the box follows them. A box with no such member keeps the place that the layout stores under the id of the
    * box: the first render computes it, as for a new node. Thus a render does not compute the place again, and it
    * draws the diagram one time.
    */
  lazy val drawnLayout: Signal[DiagramLayout] =
    activeLayout
      .combineWithFn(layout.signal, fullGraph, visibleGraph)((active, stored, full, visible) => ManualLayoutOps.withCollapsedBoxes(active, stored, full, visible))
      .distinct

  private lazy val drawingObs      = svgWithPositions.observe

  /** The drawing on the canvas now, with the place and the size of each drawn node. None before the first drawing. */
  private[state] def drawingNow(): Option[SvgWithPositions] =
    drawingObs.now()
  private lazy val activeLayoutObs = activeLayout.observe
  private lazy val drawnLayoutObs  = drawnLayout.observe

  /** True when the source is a kind of diagram with no graph, for example a Mermaid sequence diagram. Positions do
    * not apply to it.
    */
  private def renderOnlyNow: Boolean =
    loadStatus.now() match
      case DiagramLoadStatus.RenderOnly(_) => true
      case _                               => false

  // In this file, the node of a stack is a box too: it stands for its members, as the box of a collapsed group does.

  /** The place of each drawn node of the full graph and of each drawn box of a collapsed group, in the frame of the
    * layout.
    *
    * A node with a stored position gives that position, and a box gives its place of [[drawnLayout]]. Each other node
    * gives its center in the drawing, moved by the offset between the drawing and the layout. A pinned node in the
    * drawing gives that offset. With no pinned node, the frame of the drawing becomes the frame of the layout.
    */
  def nodePlacesNow(): Map[NodeId, LayoutPoint] =
    val drawn    = drawnCentersNow()
    val active   = drawnLayoutObs.now()
    val (dx, dy) = layoutOffsetNow()
    drawn.map: (id, p) =>
      id -> active.point(id.value).getOrElse(LayoutPoint(p.x + dx, p.y + dy).rounded)

  /** The places of [[nodePlacesNow]] that the layout can store: a box of a collapsed group with a stored member is not
    * one, because its place comes from its members.
    */
  private def storablePlacesNow(): Map[String, LayoutPoint] =
    nodePlacesNow().collect { case (id, p) if !isDerivedBoxNow(id) => id.value -> p }

  /** The center of each drawn node of the full graph and of each drawn box of a collapsed group, in the frame of the
    * drawing (points, the y axis up).
    */
  private[state] def drawnCentersNow(): Map[NodeId, LayoutPoint] =
    lastDrawnCenters((fullGraphNow(), visibleGraphNow(), drawingNow()))

  /** A click on an element asks for the centers several times, and they change only with their inputs. */
  private lazy val lastDrawnCenters =
    LastValue[(ViewerGraph, ViewerGraph, Option[SvgWithPositions]), Map[NodeId, LayoutPoint]]: (full, visible, drawing) =>
      val ids = full.nodeIds ++ visible.standInIds
      drawing.fold(Map.empty[NodeId, LayoutPoint]):
        _.nodePositions.collect { case (name, p) if ids.contains(NodeId(name)) => NodeId(name) -> LayoutPoint(p.x, p.y) }

  /** The group of the box `id` of a collapsed group on the canvas, or None when `id` is not such a box. */
  def collapsedGroupOf(id: NodeId): Option[GroupId] = visibleGraphNow().proxyOrigin(id)

  /** The nodes that the box `id` stands for: the nodes in a collapsed group, or the members of a stack. None when `id`
    * is not a box.
    */
  private def nodesOfBoxNow(id: NodeId): Option[Set[NodeId]] =
    visibleGraphNow().nodesBehind(fullGraphNow(), id)

  /** True when `id` is the box of a collapsed group, and a member of the group has a stored place. The box then sits at
    * the center of its members (see [[drawnLayout]]), and a move of the box is a move of its members.
    */
  private def isDerivedBoxNow(id: NodeId): Boolean =
    nodesOfBoxNow(id).exists: members =>
      val stored = layout.now()
      members.exists(m => stored.point(m.value).isDefined)

  /** The layout that the drawing of now was drawn with: its pins. A drawing of Graphviz holds it
    * (`SvgWithPositions.layout`). Right after a change of the layout, and before the new drawing, the layout of the
    * state is newer than the drawing. A drawing with no layout (Mermaid) uses the layout of the state.
    */
  private def drawingLayoutNow(): DiagramLayout =
    drawingObs.now().flatMap(_.layout).getOrElse(drawnLayoutObs.now())

  /** The offset from the frame of the drawing to the frame of the layout: a place of the layout is a place of the
    * drawing plus this offset. A pinned node in the drawing gives it, with the place that the drawing has for it
    * ([[drawingLayoutNow]]). Thus the offset is right also before the drawing of a move comes. With no pinned node,
    * the offset is zero.
    *
    * A Graphviz drawing has the place `(x, y)` at the point `(x, -y)` of its SVG.
    */
  def layoutOffsetNow(): (Double, Double) =
    val active = drawingLayoutNow()
    drawnCentersNow().iterator
      .flatMap((id, p) => active.point(id.value).map(stored => (stored.x - p.x, stored.y - p.y)))
      .nextOption()
      .getOrElse((0.0, 0.0))

  /** Freeze (Manual): set the manual mode, and store the current place of each drawn node, so that the diagram keeps
    * its look as a free layout.
    *
    * An empty diagram, or a diagram with no drawing yet, has no place to store. It still goes to the manual mode, and
    * `neato` then places each node with no position. The stored positions of the other nodes (a hidden node) stay. A
    * selected renderer that cannot pin a node (Mermaid) goes back to Auto in the same change, so that the free layout
    * shows. The change is one step of the undo history.
    */
  def freezeLayout(): Unit =
    if renderOnlyNow then infoBus.emit("Positions do not apply to this kind of diagram.")
    else
      val next = layout.now().placed(storablePlacesNow()).asManual
      val selectedOther = metadata.renderer.now().flatMap(languages.rendererById).exists(_.id != languages.freeLayoutRenderer.id)
      if selectedOther then Var.set(layout -> next, metadata.metadata -> metadata.now().copy(renderer = None))
      else if next != layout.now() then layout.set(next)

  /** Arrange: leave the manual mode, and remove each stored position and each bend point. The diagram goes back to
    * the automatic layout.
    */
  def arrangeLayout(): Unit =
    layout.update(_.arranged)

  // ------------------------------------------------------------ the places of the renderer (ADR 0004)

  /** The two nodes of the last message about nodes that touch, or None. The message shows once for each drawing
    * with nodes that touch, not on each render.
    */
  private var lastTouching = Option.empty[Seq[String]]

  /** The node and the group of the last message about a label band that covers a node on each side, or None. The
    * message shows once for each such node and group, not on each render.
    */
  private var lastBandCover = Option.empty[(String, String)]

  /** Watch the drawings of the free layout. The view calls this one time, after its drawing signal exists.
    *
    *   - A drawn node with no stored place has a place that the renderer computed (`SvgWithPositions.placed`). The
    *     layout stores it, in the step of the change that made the node ([[UndoOps.adoptComputedLayout]]). Thus the
    *     node stays where the person sees it, and one undo of that change removes the node and its place.
    *   - When nodes touch, Graphviz draws each arrow straight. A short message names two of the nodes.
    *   - When the label band of a group covers a node of a different group at the top and at the bottom of the box, a
    *     short message names the node and the group (see `ClusterLabelRoom`).
    */
  private[state] def watchFreeLayoutDrawings(): Unit =
    svgWithPositions.foreach: drawn =>
      val stored = layout.now()
      val places = drawn.fold(Map.empty[String, LayoutPoint])(_.placed).filter((id, _) => storesComputedPlace(id) && stored.point(id).isEmpty)
      // The places go into the layout after the transactions of this render, in a microtask: the history then knows
      // the change that drew the node, and the canvas has the view of the new drawing. Else the new render of the
      // places measures the screen matrix of the old view (`LayoutStabilityOps.beforeLayoutSwap`), and the drawing
      // jumps. The microtask runs before the browser paints, and the drawing of the places is the same picture.
      if places.nonEmpty then
        js.Promise.resolve[Unit](()).`then`[Unit](_ => adoptRenderedPlaces(places)): Unit
      val touching = drawn.flatMap(_.touching)
      if touching != lastTouching then
        lastTouching = touching
        touching.foreach: ids =>
          infoBus.emit(ManualLayoutOps.touchMessage(ids))
      val cover = drawn.flatMap(_.bandCover)
      if cover != lastBandCover then
        lastBandCover = cover
        cover.foreach((node, group) => infoBus.emit(ManualLayoutOps.bandCoverMessage(node, group)))

  /** True when the layout stores a place that the render computed for the drawn node `id`: a node of the full graph,
    * or the box of a collapsed group with no stored member. The layout stores the place of such a box under the id of
    * the box, and the next render pins the box there (see [[drawnLayout]]). Else each render computes the place again,
    * and it draws the diagram two times.
    */
  private def storesComputedPlace(id: String): Boolean =
    val node = NodeId(id)
    fullGraphNow().nodeIds.contains(node) || (nodesOfBoxNow(node).isDefined && !isDerivedBoxNow(node))

  /** The places that the render computed and the layout took, by node id (see [[watchFreeLayoutDrawings]]). A place
    * here is not a change of the person, so it does not make the file dirty (`Persistence.layoutDirty`).
    */
  lazy val computedPlaces: Var[Map[String, LayoutPoint]] = Var(Map.empty)

  /** The nodes whose place is the computed place now: the person did not move them. */
  def computedNow: Set[String] =
    computedPlaces.now().collect { case (id, place) if layout.now().point(id).contains(place) => id }.toSet

  /** Store the places `places` of the renderer for the nodes that still have no stored place.
    *
    * After a change of the text, the drawing shows the graph of the old text until the paced parse of the new text
    * comes. An undo of the edit that added a node gives such a drawing: the old graph with the node, and the layout
    * with no place for it. Thus the places go in only when the graph is the parse of the text. The parse draws the
    * diagram again, and that drawing gives the places.
    */
  private def adoptRenderedPlaces(places: Map[String, LayoutPoint]): Unit =
    val stored = layout.now()
    val fresh  = places.filter((id, _) => stored.point(id).isEmpty && storesComputedPlace(id))
    if fresh.nonEmpty && stored.isManual && phases.graphInSyncNow && history.adoptComputedLayout(stored.placed(fresh)) then
      computedPlaces.update(_ ++ fresh)

  // ------------------------------------------------------------ the nodes that touch (ADR 0004)

  /** The box of each drawn node, by its id, in the frame of the layout. A node with no size uses the default size. */
  private def drawnBoxesNow(): Map[String, FreePlacement.Box] =
    drawingObs.now().fold(Map.empty[String, FreePlacement.Box]): drawn =>
      val active   = drawnLayoutObs.now()
      val (dx, dy) = layoutOffsetNow()
      drawn.nodePositions.map: (id, p) =>
        val (w, h) = drawn.nodeSizes.getOrElse(id, ManualLayoutOps.DefaultNodeSize)
        id -> FreePlacement.Box.around(active.point(id).getOrElse(LayoutPoint(p.x + dx, p.y + dy)), w, h)

  /** The extra move on the grid that keeps the nodes `moving` (their boxes at their new places) away from each other
    * drawn node. Zero when no moved node touches a node that does not move.
    */
  private def touchFreeShift(moving: Map[String, FreePlacement.Box]): (Double, Double) =
    val still = drawnBoxesNow() -- moving.keySet
    FreePlacement.freeShift(moving.values.toSeq, still.values.toSeq, ManualLayoutOps.GridPt)

  /** Store the position of each node of `points`. Each other node keeps its position. */
  def placeNodes(points: Map[NodeId, LayoutPoint]): Unit =
    if points.nonEmpty then layout.update(_.placed(points.map((id, p) => id.value -> p)))

  /** Move each node of `ids` by `dx` and `dy` points (the y axis goes up). A node with no stored position gets its
    * current place first, so that it moves from where the person sees it. A new place has two decimals, as a place
    * from Graphviz has.
    */
  def moveNodesBy(ids: Set[NodeId], dx: Double, dy: Double): Unit =
    val stored = layout.now()
    val places = nodePlacesNow()
    // The box of a collapsed group with a stored member sits at the center of its members, so the move of its members
    // moves it. The layout stores no place for it.
    val kept     = ids.filterNot(isDerivedBoxNow)
    val unpinned = kept.filter(id => stored.point(id.value).isEmpty)
    val start    = places.filter((id, _) => unpinned.contains(id))
    // The bends of an arrow with both ends in the move go with the nodes: the arrow keeps its shape, as during the
    // drag. The bends of an arrow with one moved end stay where the person put them.
    val within = FreeLayout.arrowKeysWithin(fullGraphNow(), ids)
    val base   = stored.placed(start.map((id, p) => id.value -> p))
    // A move never stores a place where a moved node touches a node that does not move: neato then draws each arrow
    // straight. The moved nodes go together to the nearest free place on the grid, so the snap stays.
    val boxes = drawnBoxesNow()
    val moving = ids.toSeq.flatMap: id =>
      for
        b <- boxes.get(id.value)
        p <- base.point(id.value).orElse(places.get(id))
      yield id.value -> FreePlacement.Box.around(LayoutPoint(p.x + dx, p.y + dy), b.width, b.height)
    val (ex, ey) = touchFreeShift(moving.toMap)
    val moved    = base.movedBy(kept.map(_.value), dx + ex, dy + ey, within)
    layout.set(moved.placed(kept.flatMap(id => moved.point(id.value).map(p => id.value -> p.rounded)).toMap))

  // ------------------------------------------------------------ the drag of nodes (part 2)

  /** True while the canvas offers Freeze: a drag on a node of an automatic layout sets it. */
  lazy val freezeOffer: Var[Boolean] = Var(false)

  /** The person accepts the offer: Freeze, as the command does. */
  def acceptFreezeOffer(): Unit =
    freezeOffer.set(false)
    freezeLayout()

  /** True when the diagram is in the manual mode now. */
  def hasFreeLayoutNow: Boolean = activeLayoutObs.now().isManual

  private lazy val rendererObs = currentRenderer.observe

  /** The renderer that draws the diagram now. */
  private[state] def rendererNow: Renderer = rendererObs.now()

  /** The answer to a press and a move on a node or on the box of a group: the nodes to move, or no drag.
    *
    * A press on the box of a group acts as a press on a node of that group: it moves all the nodes of the group, also
    * the nodes of the nested groups. The center of one drawn node of the group snaps to the grid.
    */
  def startNodeDrag(pressed: GroupMemberId): Option[ManualLayoutOps.NodeDragPlan] =
    // A lock protects the source, not the layout (ADR 0004). So a locked diagram takes a drag.
    if renderOnlyNow then None
    else if !hasFreeLayoutNow then
      // "Freeze for dot": a drag does not convert the diagram in silence. The canvas offers Freeze.
      freezeOffer.set(true)
      None
    else if ignoresPositionsNow then
      infoBus.emit(ignoredPositionsMessage)
      None
    else
      val places = nodePlacesNow()
      val nodes  = nodesToDrag(pressed)
      val anchor = pressed match
        case id: NodeId  => Some(id).filter(places.contains)
        case id: GroupId => movedNodesNow(Set.empty, Set(id)).filter(places.contains).minByOption(_.value)
      anchor.flatMap(id => places.get(id).map(id -> _)).map: (id, from) =>
        // A change to the manual mode (Freeze) animates the drawing. The drag ends the animation first: else a frame
        // writes over the move of the drag, and the drag measures a frame of the animation.
        finishLayoutTransition()
        // Auto fits the view again after each layout, so the drawing moved under the pointer after each drop. The
        // person places the nodes on the screen, so the drag sets Auto to off, as a pan does. The anchor of the
        // next layout then keeps the dropped node where the person dropped it.
        if autoFit.now() then autoFit.set(false)
        ManualLayoutOps.NodeDragPlan(nodes, id, from, layoutOffsetNow(), groupsMovedWith(nodes, places.keySet))

  /** The canvas stopped a drag: a new drawing came during the drag, and the new drawing cannot show it (for example,
    * the pressed node is gone). Nothing moves.
    */
  def dragStopped(): Unit =
    infoBus.emit("The drawing changed during the drag. The drag stopped, and nothing moved.")

  /** The renderer of now does not use the positions: a selected renderer that cannot pin a node (Mermaid). */
  private def ignoresPositionsNow: Boolean = rendererObs.now().id != languages.freeLayoutRenderer.id

  /** The message of a drag or of a nudge with a renderer that does not use the positions. */
  private def ignoredPositionsMessage: String =
    s"${rendererObs.now().label} does not use the positions. Select Auto to move the nodes by hand."

  /** The nodes that a drag from `pressed` (a node, the box of a group, or the box of a collapsed group) moves. A press
    * on a selected element, or on an element in a selected group, moves the selection (see [[selectedNodesNow]]). A
    * press on another node moves only that node. A press on the box of another group, or on the box of a collapsed
    * group, moves that group (see [[movedNodesNow]]).
    */
  def nodesToDrag(pressed: GroupMemberId): Set[NodeId] =
    if inDragSelection(pressed) then selectedNodesNow()
    else
      pressed match
        case id: NodeId =>
          (collapsedGroupOf(id), visibleGraphNow().stackAt(id)) match
            case (Some(g), _)      => movedNodesNow(Set.empty, Set(g))
            case (None, Some(s))   => movedNodesNow(s.members, Set.empty)
            case (None, None)      => movedNodesNow(Set(id), Set.empty)
        case id: GroupId => movedNodesNow(Set.empty, Set(id))

  /** The nodes that a move of the nodes `nodes` and of the groups `groups` takes: a drag and a nudge move the same
    * nodes (ADR 0004).
    *
    *   - Each node of `nodes`, and each node of the full graph in a group of `groups`, also in its nested groups, when
    *     the node is drawn or has a stored place. Thus a hidden member and a member of a collapsed nested group move
    *     with their group, and the group keeps its shape when the person shows or expands them again.
    *   - Each drawn box of a collapsed group in `groups` or in a group of `groups`. The look of the drag moves the box.
    *   - Each drawn node of a stack whose members all move.
    */
  private def movedNodesNow(nodes: Set[NodeId], groups: Set[GroupId]): Set[NodeId] =
    val full    = fullGraphNow()
    val stored  = layout.now()
    val drawn   = drawnCentersNow().keySet
    val all     = nodes.filter(full.nodeIds.contains) ++ ManualLayoutOps.nodesWithin(full.nodeIds, full.membership, groups)
    val members = all.filter(id => drawn.contains(id) || stored.point(id.value).isDefined)
    // A walk up the groups, with a limit, as in `nodesWithin`.
    def inMoved(g: GroupId): Boolean =
      Iterator.iterate(Option(g))(_.flatMap(full.membership)).take(64).takeWhile(_.isDefined).flatten.exists(groups.contains)
    val boxes = visibleGraphNow().proxyOrigins.collect { case (box, g) if drawn.contains(box) && inMoved(g) => box }
    val stacks = visibleGraphNow().stacks.collect { case (box, s) if drawn.contains(box) && s.members.subsetOf(all) => box }
    members ++ boxes ++ stacks

  /** The groups whose box moves with a drag of `nodes`: each drawn group with a drawn node, where the drag moves all
    * the drawn nodes. `drawn` gives the drawn nodes. The groups and the nodes are those of the visible graph, so the box
    * of a collapsed group in a group counts as a node of that group.
    */
  private def groupsMovedWith(nodes: Set[NodeId], drawn: Set[NodeId]): Set[GroupId] =
    if nodes.isEmpty then Set.empty
    else
      val graph = visibleGraphNow()
      val shown = graph.nodeIds.filter(drawn.contains)
      graph.groupIds.filter: g =>
        val inside = ManualLayoutOps.nodesWithin(shown, graph.membership, Set(g))
        inside.nonEmpty && inside.subsetOf(nodes)

  /** True when `id` is a node of the full graph. A collapsed group box is not. */
  def isGraphNodeNow(id: NodeId): Boolean = fullGraphNow().nodeIds.contains(id)

  /** True when `id` is a node that a press on the canvas can drag: a node of the full graph, or the box of a collapsed
    * group. A collapsed group is a node of the drawing, and it drags as its group (ADR 0004).
    */
  def isPressableNodeNow(id: NodeId): Boolean = isGraphNodeNow(id) || visibleGraphNow().standInIds.contains(id)

  /** True when `id` is a group of the full graph. */
  def isGraphGroupNow(id: GroupId): Boolean = fullGraphNow().groupIds.contains(id)

  /** Each arrow of the visible graph: the arrows of the drawing, with their ends and their ports. */
  def drawnArrowsNow(): Iterable[Arrow] = visibleGraphNow().arrows.values

  /** True when the node or the group `id` is selected, or is in a selected group. A drag from it then moves the whole
    * selection.
    */
  def inDragSelection(id: GroupMemberId): Boolean =
    // The selection holds the ids of the canvas: the box of a collapsed group is its group.
    val selected = visibleGraphNow().resolveProxies(selection.now())
    val graph    = fullGraphNow()
    // A walk up the groups, with a limit, as in `nodesWithin`.
    def inSelected(start: GroupMemberId): Boolean =
      Iterator
        .iterate(Option[GroupMemberId](start))(_.flatMap(graph.membership))
        .take(64)
        .takeWhile(_.isDefined)
        .flatten
        .exists(selected.contains)
    id match
      case n: NodeId =>
        visibleGraphNow().stackAt(n) match
          case Some(stack) => stack.members.forall(inSelected)
          case None        => inSelected(collapsedGroupOf(n).getOrElse(n))
      case g => inSelected(g)

  /** True when a node is selected, or a group with a node. */
  def hasSelectedNodesNow: Boolean = selectedNodesNow().nonEmpty

  /** The nodes that a move of the selection takes (see [[movedNodesNow]]): the selected nodes, and the nodes of each
    * selected group. A selected box of a collapsed group is its group.
    */
  private def selectedNodesNow(): Set[NodeId] =
    val selected = visibleGraphNow().resolveProxies(selection.now())
    movedNodesNow(selected.nodeIds, selected.classify.groups)

  /** Move the selected nodes (and the nodes in the selected groups) by `dx` and `dy` steps of the grid. The y axis
    * goes up. Shift and an arrow key do this. A nudge moves the nodes that a drag of the selection moves. With a
    * renderer that does not use the positions, a nudge moves nothing and shows the message of a drag.
    */
  def nudgeSelection(dx: Int, dy: Int): Unit =
    if hasFreeLayoutNow && !renderOnlyNow then
      val ids = selectedNodesNow()
      if ids.nonEmpty && ignoresPositionsNow then infoBus.emit(ignoredPositionsMessage)
      else if ids.nonEmpty then
        // As for a drag: Auto would fit the view again after the new layout, and the drawing would move on the screen.
        if autoFit.now() then autoFit.set(false)
        moveNodesBy(ids, dx * ManualLayoutOps.GridPt, dy * ManualLayoutOps.GridPt)

  // ------------------------------------------------------------ a new node at a place (part 3)

  /** The geometry of the mounted canvas (see [[measurePlacesWith]]). */
  private var placeGeometry = Option.empty[ManualLayoutOps.PlaceGeometry]

  /** The canvas gives its geometry for the place of a new node.
    *
    * @return the function that removes the geometry. It does nothing when a different canvas set a newer geometry.
    */
  def measurePlacesWith(geometry: ManualLayoutOps.PlaceGeometry): () => Unit =
    placeGeometry = Some(geometry)
    () => if placeGeometry.exists(_ eq geometry) then placeGeometry = None

  /** The point of the layout under the client point `at`, on the grid. It is None when the diagram is not a free
    * layout, when a renderer that does not use the positions draws it, and when the canvas has no drawing.
    *
    * The canvas gives the point of the drawing (`getScreenCTM()` of the drawing group, the y axis up). The offset of
    * a pinned node takes it to the frame of the layout, as for a drag ([[layoutOffsetNow]]).
    *
    * A drawing with no node is a small sheet, and the svg stretches it to the size of the canvas. Its screen matrix
    * then has a very large scale, and one step of the grid is hundreds of px. Thus the point of an empty drawing
    * uses the natural scale ([[ManualLayoutOps.NaturalPxPerPoint]]) from the origin of the drawing group. The first
    * render of a node uses the same map (see `LayoutStabilityOps.keepFreeLayoutMap`).
    */
  def layoutPointAt(at: ClientPoint): Option[LayoutPoint] =
    if renderOnlyNow || !hasFreeLayoutNow || rendererObs.now().id != languages.freeLayoutRenderer.id then None
    else
      val drawn =
        if drawnCentersNow().nonEmpty then placeGeometry.flatMap(_.drawingPoint(at))
        else
          placeGeometry.flatMap(_.drawingOrigin()).map: o =>
            val n = ManualLayoutOps.NaturalPxPerPoint
            ((at.x - o.x) / n, -(at.y - o.y) / n)
      drawn.map: (x, y) =>
        val (dx, dy) = layoutOffsetNow()
        ManualLayoutOps.snapped(LayoutPoint(x + dx, y + dy))

  /** The place of a new node from a paste or from New node: the pointer when it is over the canvas, else the center
    * of the visible part of the canvas. It is None when the diagram is not a free layout (see [[layoutPointAt]]).
    */
  def newNodePlaceNow(): Option[LayoutPoint] =
    placeGeometry.flatMap(g => g.pointer().orElse(g.visibleCenter())).flatMap(layoutPointAt)

  /** The group of the full graph that a new node at the layout point `p` joins: the group whose drawn box is the
    * smallest box that holds the point, as for a press on the background of the box (ADR 0004). None outside each box,
    * and with no canvas. A double-click, New node, a paste and a drop use this one rule.
    */
  private[state] def groupAtLayoutPointNow(p: LayoutPoint): Option[GroupId] =
    val (dx, dy) = layoutOffsetNow()
    placeGeometry.flatMap(_.groupAt((p.x - dx, p.y - dy))).filter(isGraphGroupNow)

  /** A double-click on the empty canvas at the client point `at`: in a free layout, a new node at that point, as New
    * node adds it (with the label dialog when the setting asks for it). In an automatic diagram, nothing changes.
    */
  def newNodeAtClient(at: ClientPoint): Unit =
    layoutPointAt(at).foreach(p => createNodeMaybePrompt(at = Some(p)))

  /** Write the graph `next` with its new nodes, and the places of the new nodes, in one transaction. Thus the history
    * has the nodes and their places in one step, and the side file gets the places with the nodes. Then do
    * `followUp`, the follow-up of the caller (for example the selection of the new nodes).
    *
    * Auto goes off, as for a drag: else the next layout fits the view again, and the new node is not where the person
    * put it.
    *
    * A refused edit changes nothing: not the layout, not Auto, and the follow-up does not run. After a refusal for a
    * loss of content, "Apply and reformat" applies the graph, and then the places, Auto and `followUp` (see
    * `InternalPhases.withFollowUp`). The places then come from the layout of that time. The accept marks a gesture,
    * so the history merges the graph and the places into one step.
    */
  private[state] def setGraphWithPlaces(
      next:   ViewerGraph,
      places: Seq[(NodeId, LayoutPoint)],
      sizes:  Seq[(Double, Double)] = Seq.empty
  )(followUp: => Unit): Unit =
    // The layout with the places of the new nodes. Auto goes off.
    def placedLayout(): DiagramLayout =
      if autoFit.now() then autoFit.set(false)
      // A new node never goes where it touches a drawn node. The new nodes move as one block to the nearest free
      // place on the grid. The size of a new node is an estimate, because the render gives the size.
      val moving = places.zipWithIndex.map:
        case ((id, p), i) =>
          val (w, h) = sizes.lift(i).getOrElse(ManualLayoutOps.DefaultNodeSize)
          id.value -> FreePlacement.Box.around(p, w, h)
      val (ex, ey) = touchFreeShift(moving.toMap)
      layout.now().placed(places.map((id, p) => id.value -> LayoutPoint(p.x + ex, p.y + ey)).toMap)
    if phases.graphEditApplies then
      Var.set(phases.fullGraphV -> next, layout -> placedLayout())
      followUp
    else
      phases.fullGraphV.update: _ =>
        phases.withFollowUp(next, applies = false):
          layout.set(placedLayout())
          followUp

  /** Remove the selected or the hidden elements `ids` from the graph, with the places of the deleted nodes and the
    * bends of the deleted arrows, in one change (`FreeLayout.afterRemoval`). Thus one undo puts back the elements
    * and their layout. Then do `followUp`, the follow-up of the caller (for example the removal of a fold).
    *
    * A refused edit (a lock, or a loss of content of the source) changes nothing, also not the layout, and the
    * follow-up does not run. After a refusal for a loss of content, "Apply and reformat" applies the graph, and then
    * the change of the layout and `followUp` (see `InternalPhases.withFollowUp`).
    */
  private[state] def deleteElementsWithLayout(ids: ElementIds)(followUp: => Unit): Unit =
    val applies = phases.graphEditApplies
    val before  = phases.fullGraphV.now()
    val next    = before.removeElements(ids)
    if applies then
      Var.set(phases.fullGraphV -> next, layout -> FreeLayout.afterRemoval(layout.now(), before, next))
      followUp
    else
      phases.fullGraphV.update: _ =>
        phases.withFollowUp(next, applies = false):
          pruneLayoutAfter(before, next)
          followUp

  /** Remove the places and the bends of the nodes and the arrows that a canvas command removed: `before` to `after`
    * (see `FreeLayout.afterRemoval`). A combine of nodes into a record removes nodes, for example. The command calls
    * this from its `onApplied`, in the same gesture, so the history has one step.
    */
  private[state] def pruneLayoutAfter(before: ViewerGraph, after: ViewerGraph): Unit =
    val next = FreeLayout.afterRemoval(layout.now(), before, after)
    if next != layout.now() then layout.set(next)

  /** Give the bends of the arrows of a canvas edit from `before` to `after` their new keys (`FreeLayout.afterArrowChange`):
    * a move of an end of an arrow, or a reverse of an arrow. `renamed` gives the new id of each changed arrow, by its
    * old id. With `reversedArrows`, the bends of each changed arrow go in the reverse order.
    *
    * The edit calls this in the update of the graph, so the change of the layout goes in the next transaction of the
    * same gesture, and the history has one step. Else the bends stay under the old key, and a later arrow with that
    * key takes them.
    */
  private[state] def rekeyLayoutAfter(
      before:         ViewerGraph,
      after:          ViewerGraph,
      renamed:        Map[ArrowId, ArrowId],
      reversedArrows: Boolean
  ): Unit =
    val byNewId  = renamed.map((oldId, newId) => newId -> oldId)
    val reversed = if reversedArrows then byNewId.keySet else Set.empty[ArrowId]
    val next     = FreeLayout.afterArrowChange(layout.now(), before, after, byNewId, reversed)
    if next != layout.now() then layout.set(next)

  // ------------------------------------------------------------ bend points (part 4)

  /** The bend points of each arrow of the full graph that has bend points, by its id. The keys of the layout come from
    * the full graph, so a hidden arrow does not change the key of an other arrow. Only a free layout has bends.
    */
  lazy val activeBends: Signal[Map[ArrowId, Vector[LayoutPoint]]] =
    activeLayout.combineWithFn(fullGraph)((stored, graph) => FreeLayout.bendsByArrow(graph, stored)).distinct

  /** True when the canvas draws the free layout now: the diagram is in the manual mode, and the renderer can pin a
    * node.
    */
  def drawsFreeLayoutNow: Boolean =
    !renderOnlyNow && hasFreeLayoutNow && rendererObs.now().id == languages.freeLayoutRenderer.id

  /** The drawn arrow `id`: an arrow of the visible graph, with its two ends and its ports. */
  def drawnArrowOf(id: ArrowId): Option[Arrow] =
    visibleGraphNow().arrows.get(id)

  /** The key of the arrow `id` in the layout, from the full graph. */
  def arrowKeyNow(id: ArrowId): Option[String] = FreeLayout.arrowKeys(fullGraphNow()).get(id)

  /** The stored bend points of the arrow `id`, from its start to its end. */
  def bendsNow(id: ArrowId): Vector[LayoutPoint] = arrowKeyNow(id).fold(Vector.empty)(layout.now().bends)

  /** Store the bend points of the arrow `id`. No point gives the automatic route again. A point has two decimals. A
    * locked diagram takes the change, because a lock protects the source and not the layout.
    */
  def setArrowBends(id: ArrowId, points: Vector[LayoutPoint]): Unit =
    arrowKeyNow(id).foreach: key =>
      // With no pinned node in the drawing, the render has no offset from the drawing to the layout, and it cannot
      // draw a bend (see `BendRender.offset`). Thus the first bend pins the drawn nodes first, as Freeze does, in the
      // same change. The canvas gave the bend in the frame of the drawing (`layoutOffsetNow` is zero), and the pins
      // are in that frame too.
      val stored = layout.now()
      val base   = if points.nonEmpty && !hasPinnedDrawnNodeNow then stored.placed(storablePlacesNow()) else stored
      val next   = base.withBends(key, points.map(_.rounded))
      if next != stored then layout.set(next)

  /** True when a drawn node of the full graph has a stored position: the drawing then has an offset to the layout. */
  private def hasPinnedDrawnNodeNow: Boolean =
    val active = drawingLayoutNow()
    drawnCentersNow().keysIterator.exists(id => active.point(id.value).isDefined)

  /** The time of the last removal of a bend with a double-click, from `Date.now`. The double-click event comes after
    * the new render, on the new svg, and it must not add a node there.
    */
  private var bendRemovedAt = 0.0

  /** True for a short time after the removal of a bend with a double-click. */
  def removedBendRecently(now: Double): Boolean = now - bendRemovedAt < ManualLayoutOps.DoubleClickMs * 2

  /** Remove the bend `index` of the arrow `id`. The removal of the last bend gives the automatic route again. */
  def removeBend(id: ArrowId, index: Int, now: Double): Unit =
    val bends = bendsNow(id)
    if bends.indices.contains(index) then
      bendRemovedAt = now
      setArrowBends(id, bends.patch(index, Nil, 1))

  /** The bend point that a click on its handle selected. Delete or Backspace removes it, and Escape clears it. Use
    * [[selectedBendNow]]: this value can be stale.
    */
  lazy val selectedBend: Var[Option[ManualLayoutOps.SelectedBend]] = Var(None)

  /** Select the bend `index` of the arrow `id`. */
  def selectBend(id: ArrowId, index: Int): Unit =
    selectedBend.set(bendsNow(id).lift(index).map(ManualLayoutOps.SelectedBend(id, index, _)))

  /** The selected bend point, if it is still valid: the canvas draws the free layout, its arrow is the only selected
    * element, and the arrow still has that point at that index.
    */
  def selectedBendNow: Option[ManualLayoutOps.SelectedBend] =
    selectedBend.now().filter: s =>
      val selected = selection.now()
      drawsFreeLayoutNow && selected.size == 1 && selected.contains(s.arrow) && bendsNow(s.arrow).lift(s.index).contains(s.point)

  /** Clear the selected bend point. True when a valid point was selected: Escape then stops here. */
  def clearSelectedBend(): Boolean =
    val had = selectedBendNow.isDefined
    if selectedBend.now().isDefined then selectedBend.set(None)
    had

  /** Remove the selected bend point, in one change. True when a point was selected: Delete then stops here, and the
    * arrow stays.
    */
  def deleteSelectedBend(): Boolean =
    selectedBendNow match
      case Some(s) =>
        selectedBend.set(None)
        setArrowBends(s.arrow, bendsNow(s.arrow).patch(s.index, Nil, 1))
        true
      case None => false

  /** Remove all the bends of the arrows `ids`, in one change: Graphviz routes them again. */
  def resetArrowRoutes(ids: Set[ArrowId]): Unit =
    val keys = ids.flatMap(arrowKeyNow)
    val next = layout.now().withoutBends(keys)
    if next != layout.now() then layout.set(next)

  /** Reset arrow route: remove the bends of the selected arrows. */
  def resetSelectedArrowRoutes(): Unit = resetArrowRoutes(selection.now().classify.arrows)

  /** True when a selected arrow has bend points.
    *
    * Each change of the selection asks this. [[bendsNow]] computes the keys of all the arrows for one arrow, so a call
    * for each arrow of a selection of 600 arrows took 0.6 s. Thus the keys are computed one time, and only when the
    * layout has bends.
    */
  def hasBentArrowSelectedNow: Boolean =
    val stored = layout.now()
    stored.arrows.nonEmpty && {
      val keys = FreeLayout.arrowKeys(fullGraphNow())
      selection.now().classify.arrows.exists(id => keys.get(id).exists(stored.bends(_).nonEmpty))
    }

  /** The start of a drag of a bend. Auto goes off, as for a drag of a node. A locked diagram takes the drag. A running
    * layout transition ends first, as for a drag of a node.
    */
  def startBendDrag(): Boolean =
    if autoFit.now() then autoFit.set(false)
    finishLayoutTransition()
    true

end ManualLayoutOps

object ManualLayoutOps:

  /** The size of the default node of Graphviz, in points: the size of a node with no size in the drawing. */
  val DefaultNodeSize: (Double, Double) = (54.0, 36.0)

  /** The message when nodes touch, and Graphviz draws each arrow as a straight line. `ids` names two nodes, or none. */
  def touchMessage(ids: Seq[String]): String =
    ids match
      case Seq(a, b) => s"The nodes $a and $b touch, so Graphviz draws each arrow as a straight line. Move one of them."
      case _         => "Some nodes touch, so Graphviz draws each arrow as a straight line. Move the nodes apart."

  /** The message when the label band of the group `group` covers the node `node` on each side of the box. */
  def bandCoverMessage(node: String, group: String): String =
    s"The label of the group \"$group\" covers the node $node at the top and at the bottom of the box. Move the node or the group."

  /** The longest time between the two clicks of a double-click on a bend handle, in milliseconds. */
  val DoubleClickMs = 500.0

  /** A bend point that a click selected: the arrow, the index of the bend, and its place when the click selected it.
    * With the place, the canvas finds a later change of the layout that puts a different point at the index.
    */
  final case class SelectedBend(arrow: ArrowId, index: Int, point: LayoutPoint)

  /** The spacing of the snap grid, in layout points (1/8 inch). The default node of Graphviz is 54 by 36 points, so a
    * default node with its center on the grid also has its sides on the grid.
    */
  val GridPt = 9.0

  /** A drag of nodes that the state accepts.
    *
    * @param nodes   the nodes that move
    * @param pressed the node whose center snaps to the grid: the node under the pointer at the start, or a node of the
    *                pressed group
    * @param from    the place of `pressed` in the frame of the layout at the start
    * @param offset  the offset from the frame of the drawing to the frame of the layout ([[ManualLayoutOps.layoutOffsetNow]])
    * @param groups  the groups whose box moves with the nodes: the drag moves all the drawn nodes of each of them
    */
  final case class NodeDragPlan(
      nodes:   Set[NodeId],
      pressed: NodeId,
      from:    LayoutPoint,
      offset:  (Double, Double),
      groups:  Set[GroupId] = Set.empty
  )

  /** The move of a drag, in layout points, for a raw move `(dx, dy)` of the node at `from`. With `snap`, the move puts
    * the center of that node on the grid of `grid` points. The other nodes of the drag get the same move.
    */
  def dragDelta(from: LayoutPoint, dx: Double, dy: Double, snap: Boolean, grid: Double = GridPt): (Double, Double) =
    if !snap then (dx, dy)
    else
      def onGrid(v: Double) = math.round(v / grid) * grid
      (onGrid(from.x + dx) - from.x, onGrid(from.y + dy) - from.y)

  /** The natural scale of a Graphviz drawing on the screen: 96 CSS px for 72 points. The drawing group has one user
    * unit for one point.
    */
  val NaturalPxPerPoint: Double = 96.0 / 72.0

  /** `p` with its two values on the grid of `grid` points. */
  def snapped(p: LayoutPoint, grid: Double = GridPt): LayoutPoint =
    LayoutPoint(math.round(p.x / grid) * grid, math.round(p.y / grid) * grid)

  /** The places of new nodes with the sizes `sizes` (width and height in points), for a drop of several items at the
    * point `first`.
    *
    * The first center is `first` on the grid. Each next node goes below the node before it, in one column, so that a
    * list of files reads from the top down. The gap between two boxes is at least one grid step, and each center is on
    * the grid. The sizes are estimates, because the size of a node is known only after the render. A column needs only
    * the heights, and the height of a node is easier to estimate than its width.
    */
  def columnPlaces(first: LayoutPoint, sizes: Seq[(Double, Double)], grid: Double = GridPt): List[LayoutPoint] =
    if sizes.isEmpty then Nil
    else
      val heights = sizes.map(_._2).toList
      heights
        .zip(heights.tail)
        .scanLeft(snapped(first, grid)):
          case (above, (h0, h1)) =>
            // The small tolerance keeps an exact multiple of the grid at that multiple.
            val step = math.ceil((h0 / 2 + grid + h1 / 2) / grid - 1e-9) * grid
            LayoutPoint(above.x, above.y - step)
        .toList

  /** The geometry of the canvas for the place of a new node. The canvas gives it (see `CanvasContainer`), because the
    * state has no DOM.
    *
    * @param drawingPoint  the point of the drawing under a client point: points, with the y axis up
    * @param drawingOrigin the client point of the point (0, 0) of the drawing
    * @param pointer       the last client point of the pointer over the canvas, or None when the pointer is not over it
    * @param visibleCenter the client point at the center of the visible part of the canvas
    * @param groupAt       the group whose drawn box is the smallest box that holds a point of the drawing (points, with
    *                      the y axis up), or None outside each box
    */
  final case class PlaceGeometry(
      drawingPoint:  ClientPoint => Option[(Double, Double)],
      drawingOrigin: () => Option[ClientPoint],
      pointer:       () => Option[ClientPoint],
      visibleCenter: () => Option[ClientPoint],
      groupAt:       ((Double, Double)) => Option[GroupId] = _ => None
  )

  /** The layout `active` with a place for the box of each collapsed group and of each stack of `visible` (see
    * [[ManualLayoutOps.drawnLayout]]). The view and the thumbnail use this function, so that the two draw the same
    * picture.
    *
    *   - A box with a member of `full` that has a stored place in `stored` gets the center of the box around these
    *     places.
    *   - Else the box gets the place that `stored` keeps under the id of the box, if any.
    *
    * An automatic layout does not change.
    */
  def withCollapsedBoxes(active: DiagramLayout, stored: DiagramLayout, full: ViewerGraph, visible: ViewerGraph): DiagramLayout =
    if !active.isManual || visible.standInIds.isEmpty then active
    else
      val boxes = visible.standInIds.toSeq.flatMap: box =>
        val points = visible.nodesBehind(full, box).toSeq.flatten.flatMap(m => stored.point(m.value))
        val place =
          if points.isEmpty then stored.point(box.value)
          else
            val (xs, ys) = (points.map(_.x), points.map(_.y))
            Some(LayoutPoint((xs.min + xs.max) / 2, (ys.min + ys.max) / 2).rounded)
        place.map(box.value -> _)
      if boxes.isEmpty then active else active.placed(boxes.toMap)

  /** Each node of `nodes` that is in one of `groups`, directly or in a group inside it. `parent` gives the group
    * that holds a node or a group.
    */
  def nodesWithin(nodes: Set[NodeId], parent: GroupMemberId => Option[GroupId], groups: Set[GroupId]): Set[NodeId] =
    if groups.isEmpty then Set.empty
    else
      // A walk up the groups, with a limit: a bad membership map must not loop.
      def inside(id: NodeId): Boolean =
        Iterator.iterate(parent(id))(_.flatMap(parent)).take(64).takeWhile(_.isDefined).flatten.exists(groups.contains)
      nodes.filter(inside)
