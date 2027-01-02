package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.core.{EventStream, Signal, Transaction}
import com.raquo.airstream.state.Var
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.backends.mermaid.effectiveEdgeMarkers
import org.jpablo.graphexplorer.viewer.components.selection.{SelectableElement, SelectableElementStrategy}
import org.jpablo.graphexplorer.viewer.extensions.in
import org.jpablo.graphexplorer.gxcore.command.SourceCommand
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Rankdir
import org.jpablo.graphexplorer.viewer.graph.{MatchWidth, NodeStack, TableStack, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.Notation
import org.jpablo.graphexplorer.viewer.state.DiagramSelectionOps.{findClosestElementId, pressedElement}
import org.jpablo.graphexplorer.viewer.domUtils.{elementsFromPoint, querySelectorAllT}
import org.jpablo.graphexplorer.viewer.state.mouseActions.pointInsideBox
import org.jpablo.graphexplorer.viewer.utils.{ClientPoint, MouseActionRect}

import scala.annotation.targetName
import scala.scalajs.js

type Selection = ElementIds

trait DiagramSelectionOps:
  this: ViewerState =>

  private val selectionV: Var[Selection] = Var(ElementIds())

  /** The levels of the presses of `s` and `p` (see [[SelectionLevels]]). Only `selectRelated` writes levels. Any
    * other write of the selection clears them.
    */
  private val levelsV: Var[SelectionLevels] = Var(SelectionLevels.empty)

  val editingElementV = Var[Option[ElementId]](None)

  object selection:
    val signal = selectionV.signal.distinct

    val selectionChanges: EventStream[(toUnselect: ElementIds, toSelect: ElementIds)] =
      selection.signal
        .scanLeft(curr => (ElementIds(), curr)):
          case ((_, curr), next) => (curr, next)
        .map: (curr, next) =>
          (
            toUnselect = curr.filter(id => !next.contains(id)),
            toSelect = next.filter(id => !curr.contains(id))
          )
        .distinct
        .changes

    /** The level of each element of the selection that has one (see [[SelectionLevels]]). The levels show only while
      * the selection is the one that they belong to.
      */
    val levels: Signal[Map[ElementId, Int]] =
      selectionV.signal
        .combineWith(levelsV.signal)
        .map((sel, lv) => if lv.ownedBy(sel) then lv.elements else Map.empty[ElementId, Int])
        .distinct

    /** The levels of the selection `sel`: the levels of the last press, or level 0 for each element when a
      * different change of the selection came after the press.
      */
    private def levelsOf(sel: Selection, cells: CellSelection): SelectionLevels =
      val lv = levelsV.now()
      if lv.ownedBy(sel) then lv
      else SelectionLevels(sel, sel.ids.iterator.map(id => (id: ElementId) -> 0).toMap, cells.cells.map(_ -> 0).toMap)

    /** Write the selection and its levels in one transaction. */
    private def setWithLevels(sel: Selection, levels: Map[ElementId, Int], cellLevels: Map[SelectedCell, Int]): Unit =
      Var.set(
        selectionV -> sel,
        levelsV    -> SelectionLevels(sel, levels.filter((id, _) => sel.contains(id)), cellLevels)
      )

    /** Select the successors or the predecessors of the selection.
      *
      * The walk goes through the graph of the canvas (`visibleGraphNow()`), not through the full graph. Thus a
      * collapsed group is its box, as in the selection, and the walk goes on past the box.
      *
      * With no selected cell (or only cells with no port), the walk goes from the selected nodes, as before.
      *
      * With selected cells, the walk goes "cells all the way" (see `recordCells.walk`): from a cell, only the arrows
      * at its port count, and an arrow end at a port gives that cell, not its whole node. The selected whole nodes
      * are also seeds. The result is several cells (see [[CellSelection]]): the element selection gets the arrows and
      * the whole nodes, and it loses the nodes of the cells, because a node with a selected cell is not a selected
      * node.
      */
    private def selectRelated(outgoing: Boolean, transitive: Boolean): Unit =
      def selector(graph: ViewerGraph, nodes: Selection): ViewerGraph =
        (outgoing, transitive) match
          case (true, true)   => graph.allSuccessorsGraph(nodes.nodeIds)
          case (true, false)  => graph.directSuccessorsGraph(nodes.nodeIds)
          case (false, true)  => graph.allPredecessorsGraph(nodes.nodeIds)
          case (false, false) => graph.directPredecessorsGraph(nodes.nodeIds)

      // The walk goes through the graph of the canvas: the hide and the collapse apply. The selection holds the ids
      // of the canvas, so a collapsed group is its box, and an arrow to or from a member is the arrow of the box.
      // A cell of a member of a collapsed group has no node in this graph, so it has no port and no arrows.
      val visibleSubGraph: ViewerGraph = visibleGraphNow()
      val cells                        = cellSelectionV.now()
      val current                      = selection.now()
      val base                         = levelsOf(current, cells)
      val (withPort, portless) =
        cells.cells.partitionMap(c => recordCells.portIn(visibleSubGraph, c).map(WalkEnd.Cell(c, _)).toLeft(c.nodeId))
      if withPort.isEmpty then
        val relatedSubGraph: ViewerGraph = selector(visibleSubGraph, current)
        val newSel                       = current ++ relatedSubGraph.nodeIds ++ relatedSubGraph.arrowIds
        if newSel.size > current.size then
          // The levels of the nodes come from rounds of the direct step: a press is one round, and Shift+S is all
          // the rounds. `allSuccessorsGraph` has no depth.
          val start = current.nodeIds.iterator.map(n => n -> base.elements.getOrElse(n, 0)).toMap
          val nodes = SelectionLevels.nodeLevels(visibleSubGraph, start, outgoing, transitive)
          val added = (newSel -- current).ids.iterator.flatMap: id =>
            val level = id match
              case n: NodeId  => nodes.get(n)
              case a: ArrowId => SelectionLevels.arrowLevel(visibleSubGraph, a, nodes, outgoing)
              case _          => None
            level.map((id: ElementId) -> _)
          setWithLevels(newSel, added.toMap ++ base.elements, base.cells)
      else
        val hosts = cells.hosts
        // A cell with no port has no arrows of its own: its node is the subject.
        val wholeSeeds = ((current.nodeIds -- hosts) ++ portless).toVector.map(WalkEnd.Whole(_))
        def seedLevel(e: WalkEnd): Int =
          e match
            case WalkEnd.Whole(n) =>
              base.elements.get(n)
                .orElse(cells.cells.filter(_.nodeId == n).flatMap(base.cells.get).minOption)
                .getOrElse(0)
            case WalkEnd.Cell(c, _) => base.cells.getOrElse(c, 0)
        val reached  = recordCells.walk(visibleSubGraph, withPort ++ wholeSeeds, outgoing, transitive, seedLevel)
        val newCells = (cells.cells ++ reached.cells).distinct
        val newSel   = (current -- hosts) ++ reached.arrows ++ reached.nodes
        if reached.arrows.nonEmpty then
          // An element keeps the level that it got first: the levels of the selection win.
          val levels: Map[ElementId, Int] =
            reached.arrowLevels.map((a, l) => (a: ElementId) -> l) ++
              reached.levels.collect { case (WalkEnd.Whole(n), l) => (n: ElementId) -> l } ++
              base.elements
          val cellLevels =
            (reached.levels.collect { case (WalkEnd.Cell(c, _), l) => c -> l } ++ base.cells)
              .filter((c, _) => newCells.contains(c))
          // The cells first, with their new owner: the selection write prunes the cells
          // that the new selection does not own (RecordCellOps.pruneAgainstSelection).
          cellSelectionV.set(CellSelection(newCells, newSel))
          setWithLevels(newSel, levels, cellLevels)

    /** Edit the label of the one selected element. The node of a stack opens instead: its label is not a label of the
      * source, and an edit would give one name to all of its members.
      */
    def editSelectedLabel(): Unit =
      val current = now()
      if current.size == 1 then
        visibleGraphNow().stackAt(current.head) match
          case Some(stack) => toggleStackAt(stack.id): Unit
          case None        => editingElementV.set(Some(current.head))

    def clearEditing(): Unit =
      editingElementV.set(None)

    /** The ids of the CANVAS: a collapsed group is its box, a proxy NodeId.
      * The view reads these. A graph edit reads [[targets]].
      */
    def now(): Selection = selectionV.now()

    /** The selection as the ids of a graph edit (see `ViewerState.editTargets`):
      * a box is its group, and an id that the full graph does not have is gone.
      */
    def targets(): Selection = editTargets(now())

    /** The selected element that a new node connects to, or the selected group that it goes into. The node of a stack
      * is not one, because it stands for more than one node.
      */
    def anchorOfNewNode(): Option[ElementId] =
      val visible = visibleGraphNow()
      editTargets(now().filter(id => visible.stackAt(id).isEmpty)).ids.headOption

    def size(): Int = now().size

    def toggle(ss: ElementId*): Unit =
      clearLevels()
      selectionV.update(ss.foldLeft(_)(_.toggle(_)))

    /** Any write of the selection but `selectRelated` clears the levels. A write of the same selection keeps them. */
    def set(ss: Selection): Unit =
      if !levelsV.now().ownedBy(ss) then clearLevels()
      selectionV.set(ss)

    private def clearLevels(): Unit =
      if !levelsV.now().isEmpty then levelsV.set(SelectionLevels.empty)

    @targetName("setElementIds")
    def set1(ss: Set[? <: ElementId]): Unit =
      set(ElementIds(ss))

    def set2(ss: ElementId*): Unit =
      set1(ss.toSet)

    @targetName("addElementIds")
    def add(ss: Set[? <: ElementId]): Unit =
      add(ElementIds(ss))

    def add(ss: Selection): Unit =
      val current  = now()
      val newNodes = ss -- current
      if newNodes.nonEmpty then set(current ++ newNodes)

    def remove(ss: Selection): Unit =
      val current       = now()
      val nodesToRemove = ss intersect current
      if nodesToRemove.nonEmpty then set(current -- nodesToRemove)

    /** Keeps only the ids satisfying the predicate. Unlike remove(), the filter is applied when
      * the update TRANSACTION executes, so it composes correctly with selection writes queued in
      * the same propagation (used by the stale-selection pruner).
      */
    def keepOnly(p: ElementId => Boolean): Unit =
      selectionV.update(_.filter(p))

    def clear(): Unit =
      set(ElementIds())

    def contains(id: ElementId) =
      signal.map(ids => id in ids)

    def hide() =
      metadata.hiddenElements.update(_ ++ resolveCollapsed(selection.now()))

    /** Groups in the selection that can be folded/unfolded: a selected group, or
      * the proxy box standing for an already-collapsed one. */
    def collapsibleGroups(): Set[GroupId] =
      resolveCollapsed(now()).classify.groups

    /** The stacks that the selection `ids` names, as (closed, open). A selected node names the stack that it draws, the
      * stack that it is the base of, and the open stack that it is a member of.
      */
    private def stacksOf(ids: ElementIds): (Seq[NodeStack], Seq[NodeStack]) =
      val visible = visibleGraphNow()
      val nodes   = ids.nodeIds
      (
        visible.stacks.values.filter(s => nodes.contains(s.id) || nodes.contains(s.base)).toSeq,
        // The stacks that the canvas can still make are the open ones.
        Notation.stacksOf(visible).filter(s => nodes.contains(s.base) || s.members.exists(nodes.contains))
      )

    /** True when the selection names a stack: a stack can open or close. */
    def hasStack(ids: ElementIds): Boolean =
      val (closed, open) = stacksOf(ids)
      closed.nonEmpty || open.nonEmpty

    /** Fold the selected groups into single boxes, or unfold them if they are
      * already folded. A mixed selection folds — the visible outcome then
      * matches what the command says. The stacks of the selection open or close
      * in the same step, by the same rule.
      */
    def toggleCollapse(): Unit =
      val gs        = collapsibleGroups()
      val (_, open) = stacksOf(now())
      if gs.subsetOf(metadata.collapsedGroups.now()) && open.isEmpty then expand() else foldAll(gs, open)

    /** The one-directional versions of toggleCollapse, for when the selection
      * is mixed and "toggle" would guess: fold the selected groups (no-op for
      * ones already folded), or unfold them.
      */
    def collapse(): Unit =
      val (_, open) = stacksOf(now())
      foldAll(collapsibleGroups(), open)

    def expand(): Unit =
      val gs          = collapsibleGroups()
      val (closed, _) = stacksOf(now())
      Transaction: _ =>
        if gs.nonEmpty then metadata.collapsedGroups.update(_ -- gs)
        if closed.nonEmpty then openStacks(closed)

    /** The badge of a stack on the node `id`: open the closed stack that `id` draws, or close the open stack with the
      * base `id`. It changes only that stack. False when `id` has no such stack.
      */
    def toggleStackAt(id: NodeId): Boolean =
      val visible = visibleGraphNow()
      set2(id)
      visible.stackAt(id) match
        case Some(stack) =>
          openStacks(Seq(stack))
          true
        case None =>
          val open = Notation.stacksOf(visible).filter(_.base == id)
          if open.nonEmpty then closeStacks(open)
          open.nonEmpty

    private def foldAll(groups: Set[GroupId], open: Seq[NodeStack]): Unit =
      Transaction: _ =>
        if groups.nonEmpty then metadata.collapsedGroups.update(_ ++ groups)
        if open.nonEmpty then closeStacks(open)

    /** Draw each member of `stacks`. The node of the stack goes away, so the selection goes to the base. */
    private def openStacks(stacks: Seq[NodeStack]): Unit =
      metadata.openStacks.update(_ ++ stacks.map(_.base))
      replaceIds(stacks.map(s => (s.id: ElementId) -> (s.base: ElementId)).toMap)

    /** Draw each of `stacks` as one node. A selected member goes away, so the selection goes to the node of its stack. */
    private def closeStacks(stacks: Seq[NodeStack]): Unit =
      metadata.openStacks.update(_ -- stacks.map(_.base))
      replaceIds(stacks.flatMap(s => s.members.map(m => (m: ElementId) -> (s.id: ElementId))).toMap)

    private def replaceIds(next: Map[ElementId, ElementId]): Unit =
      val ids = now()
      if ids.ids.exists(next.contains) then set(ElementIds(ids.ids.map(id => next.getOrElse(id, id))))

    def selectGroupMembers() =
      val s          = now()
      val classified = s.classify

      // If we have clusters/groups in the selection, find their members
      if classified.groups.nonEmpty then
        val groupIds          = classified.groups
        val fullGraphSnapshot = fullGraphNow()

        // Get all node ids that are members of the selected groups
        val memberNodeIds = fullGraphSnapshot.getAllChildren(groupIds)

        // Keep the original groups/clusters in the selection and add all members
        set(s ++ memberNodeIds)

    def selectSuccessors()         = selectRelated(outgoing = true, transitive = true)
    def selectPredecessors()       = selectRelated(outgoing = false, transitive = true)
    def selectDirectSuccessors()   = selectRelated(outgoing = true, transitive = false)
    def selectDirectPredecessors() = selectRelated(outgoing = false, transitive = false)

    /** Select the nodes and the arrows on the paths between the selected nodes, in both directions. With fewer than two
      * selected nodes, nothing changes.
      *
      * The walk goes through the graph of the canvas (`visibleGraphNow()`), not through the full graph. Thus a
      * collapsed group is its box, as in the selection, and a path through a member of the group goes through the box.
      */
    def selectPathsBetween(): Unit =
      val nodes = selection.now().nodeIds
      if nodes.size >= 2 then
        // The walk goes through the graph of the canvas: the hide and the collapse apply. The selection holds the ids
        // of the canvas, so a collapsed group is its box, and an arrow to or from a member is the arrow of the box.
        val paths = visibleGraphNow().pathsBetweenGraph(nodes)
        set(selection.now() ++ paths.nodeIds ++ paths.arrowIds)

    def addToGroup() =
      val classified = targets().classify
      for groupNodeId <- classified.groups.headOption do
        phases.fullGraphV.update(_.moveToGroup(groupNodeId, classified.nodes.toSeq))

    def group() =
      createGroupMaybePrompt(now())

    // Through the vocabulary, not straight to the op (D7.1). What the menu
    // item does and what a socket client's `ungroup` does are now the same
    // code path, which is the only way they stay the same operation.
    def ungroup() =
      runSourceCommand(SourceCommand.Ungroup(targets().ids.toSet))

    def combineIntoRecord() =
      val nodeIds = targets().nodeIds
      if nodeIds.nonEmpty then
        // Selecting what the command created is a VIEW concern, so it stays
        // here rather than in the command — the same operation run headless by
        // `gx` has nothing to select.
        runSourceCommand(
          SourceCommand.CombineIntoRecord(nodeIds),
          onApplied = (before, after) =>
            selectNewNodes(before, after)
            // The combined nodes are gone. Their places must not go to a later node with the same id.
            pruneLayoutAfter(before, after)
        )

    /** Combine into Table: one node that keeps the style of each selected node (see `TableStack`).
      *
      * The cells follow the drawing. Nodes in a column become rows from the top, and nodes in a row become cells from
      * the left. With no drawing, the order of the source stays, and the rank direction gives the direction.
      */
    def combineIntoTable() =
      val nodeIds = targets().nodeIds
      if nodeIds.size >= 2 then
        val inSourceOrder = fullGraphNow().nodes.keys.filter(nodeIds.contains).toSeq
        val positions     = drawingNow().fold(Map.empty[String, (Double, Double)])(_.nodePositions.map((id, p) => id -> (p.x, p.y)))
        val leftToRight   = graphRankDirNow() == Rankdir.LR || graphRankDirNow() == Rankdir.RL
        val (cells, vertical) = TableStack.order(inSourceOrder, positions, leftToRight)
        runSourceCommand(
          SourceCommand.CombineIntoTable(cells, vertical),
          onApplied = (before, after) =>
            selectNewNodes(before, after)
            pruneLayoutAfter(before, after)
        )

    /** Split a record, or a table with a port on each cell, back into one node for each field or cell. */
    def split() =
      val nodeIds = targets().nodeIds
      if nodeIds.size == 1 then
        if fullGraphNow().isRecordNode(nodeIds.head) then splitRecord()
        else
          runSourceCommand(
            SourceCommand.SplitTable(nodeIds.head),
            onApplied = (before, after) =>
              selectNewNodes(before, after)
              pruneLayoutAfter(before, after)
          )

    /** Match width: each selected node gets the drawn width of the widest one, as its `width` (see `MatchWidth`).
      * Nothing happens before the first drawing.
      */
    def matchWidth() =
      val nodeIds = targets().nodeIds
      if nodeIds.size >= 2 then
        val widths = drawingNow().toList.flatMap(drawn => nodeIds.toList.flatMap(id => drawn.nodeSizes.get(id.value).map(_._1)))
        MatchWidth.inches(widths).foreach: width =>
          runSourceCommand(SourceCommand.SetAttribute(nodeIds.map(id => id: ElementId), "width", width))

    def splitRecord() =
      val nodeIds = targets().nodeIds
      if nodeIds.size == 1 then
        // The `isRecordNode` guard moved INTO the command, where a headless
        // caller can also be told no. Here it comes back as a message rather
        // than as a silent no-op.
        runSourceCommand(
          SourceCommand.SplitRecord(nodeIds.head),
          onApplied = (before, after) =>
            selectNewNodes(before, after)
            pruneLayoutAfter(before, after)
        )

    def transposeRecord() =
      val nodeIds = targets().nodeIds
      if nodeIds.size == 1 then
        runSourceCommand(SourceCommand.TransposeRecord(nodeIds.head))

    /** Select whatever the command brought into being.
      *
      * Shared by combine and split because both create nodes and both want the
      * result selected; keeping it in one place is what stops the two from
      * disagreeing about what "the new nodes" means.
      */
    private def selectNewNodes(before: ViewerGraph, after: ViewerGraph): Unit =
      val created = after.nodeIds -- before.nodeIds
      if created.nonEmpty then set1(created)

    def reverseArrowsStyle() =
      val mermaidMode = currentFormatNow() == DiagramFormat.Mermaid
      val applies     = phases.graphEditApplies
      phases.fullGraphV.update { graph =>
        // The edit reads the targets. The selection afterwards keeps the ids of the canvas.
        val classified = now().classify
        val arrowIds   = targets().classify.arrows
        // Mermaid has no tail-only link form: swapping the markers of an end-only
        // arrow would make the serializer render it endpoint-swapped, desyncing the
        // in-memory arrow id from the DOM (selection invisible, edge unclickable).
        // For those arrows the identity-coherent equivalent is reversing the
        // endpoints themselves; marker swaps stay marker swaps everywhere else.
        val (toReverse, toSwap) =
          if mermaidMode then
            arrowIds.partition { id =>
              graph.arrows.get(id).exists { a =>
                val markers = effectiveEdgeMarkers(a.attributes)
                markers.end && !markers.start
              }
            }
          else (Set.empty[ArrowId], arrowIds)
        val (newGraph, reversed) = graph.reverseArrowsStyle(ElementIds(toSwap)).reverseArrowsWithIds(ElementIds(toReverse))
        phases.withFollowUp(newGraph, applies):
          followNewArrows(graph, newGraph, classified.nodes ++ classified.groups ++ toSwap)
          rekeyLayoutAfter(graph, newGraph, reversed, reversedArrows = true)
      }

    def reverseArrows() =
      val applies = phases.graphEditApplies
      phases.fullGraphV.update { graph =>
        // The edit reads the targets. The selection afterwards keeps the ids of the canvas.
        val classified = now().classify
        val (newGraph, reversed) = graph.reverseArrowsWithIds(targets())
        phases.withFollowUp(newGraph, applies):
          followNewArrows(graph, newGraph, classified.nodes ++ classified.groups)
          // The bends of a reversed arrow go to its new key, in the reverse order (ADR 0004).
          rekeyLayoutAfter(graph, newGraph, reversed, reversedArrows = true)
      }

    /** Follow arrows whose ids changed with their endpoints: keeping the old ids would
      * leave the selection pointing at nothing (pruned on the next graph change).
      */
    private def followNewArrows(old: ViewerGraph, updated: ViewerGraph, keep: Set[ElementId]): Unit =
      val newArrowIds = updated.arrowIds -- old.arrowIds
      if newArrowIds.nonEmpty then
        set1(keep ++ newArrowIds)

    def selectAllVisibleNodes() =
      val visibleNodes = visibleGraphNow().nodeIds
      set1(visibleNodes)

    def selectAllVisibleArrows() =
      set1(visibleGraphNow().arrowIds)

    /** Every group, folded or not. `visibleGraphNow().groupIds` alone misses the
      * folded ones — collapsing REPLACES a group with a proxy node, so a folded
      * group is not a group in the visible graph at all, and this command used
      * to skip exactly the groups whose boxes are most visible.
      */
    def selectAllVisibleGroups() =
      val visible = visibleGraphNow()
      set1(visible.groupIds.filterNot(visible.isLayoutOnlyAlignment).map(g => g: ElementId) ++ visible.proxyIds)

    def selectAll() =
      val visibleGraph = visibleGraphNow()
      val nodes        = visibleGraph.nodeIds
      val edges        = visibleGraph.arrowIds
      val groups       = visibleGraph.groupIds
      set1(nodes ++ edges ++ groups)

    def deleteSelection() =
      // Deleting a collapsed box deletes the GROUP it stands for, not a
      // phantom node with the same id (see ViewerState.editTargets).
      val toRemove = targets()
      // The places of the deleted nodes and the bends of the deleted arrows go in the same change (ADR 0004).
      deleteElementsWithLayout(toRemove):
        // Nothing left to keep folded once the group itself is gone. A refused
        // delete keeps the group, so it also keeps the fold.
        metadata.collapsedGroups.update(_ -- toRemove.classify.groups)

    /** Duplicates the currently selected nodes, arrows, and groups. Creates new elements with the same attributes as the selected ones.
      * Nodes are placed in the corresponding duplicated group if their original group was also selected. Arrows are duplicated connecting
      * the corresponding (potentially new) nodes. The newly created elements become the selected elements after duplication.
      */
    def duplicateSelection() =
      val applies = phases.graphEditApplies
      phases.fullGraphV.update: graph =>
        // A box gives its group, so the copy is the copy of the expanded group.
        val currentSelection = targets()
        if currentSelection.isEmpty then
          graph
        else
          val (newGraph, newElements) = graph.duplicateSelection(currentSelection.classify)
          phases.withFollowUp(newGraph, applies):
            if newElements.nonEmpty then set1(newElements)

    /** Removes all attributes except 'label' from the selected elements.
      *
      * A box gives its group, so the reset is the reset of the expanded group.
      * The edit goes through the command vocabulary, as `ungroup` does. It
      * changes only values, so on a DOT source it gets a text patch (D2).
      */
    def resetAttributes(): Unit =
      val selection = targets()
      if selection.nonEmpty then
        runAttributeCommand(SourceCommand.ResetAttributes(selection.ids.toSet))

    /** Resets the layout-related attributes for the selected elements. Placeholder implementation.
      */
    def resetLayout(): Unit =
      // TODO: Implement layout reset logic
      // Could involve removing attributes like pos, width, height, bb?
      println("resetLayout called for selection: " + now())

    def updateSelectionStatus(elementId: ElementId)(shiftKey: Boolean) =
      if shiftKey then
        toggle(elementId)
      else
        set(ElementIds.from(elementId))
      // keyboard navigation starts from the element last clicked — but only a
      // click that leaves the element SELECTED may claim the cursor. A
      // shift-click deselect must not clobber the previous (still valid) one.
      if now().contains(elementId) then navCursorSet(elementId)

    def handleClickOnArrow(arrow: Arrow)(shiftKey: Boolean) =
      val nodeId = arrow.id
      if shiftKey then
        toggle(nodeId)
      else
        set(ElementIds.from(nodeId))
      if now().contains(nodeId) then navCursorSet(nodeId)

    /** `hitsAt` is a FUNCTION: it is a document-wide hit test that forces
      * layout, and only the click branch below calls it — this runs on every
      * mouse-move of a rubber-band drag.
      */
    def selectExtendSelectionOverlappingElements(
        rect:               MouseActionRect,
        selectableElements: Seq[SelectableElement],
        hitsAt:             ClientPoint => js.Array[dom.Element]
    ) =
      if rect.isEmpty then
        // Equivalent to an onClick event. The press used `pressedElement` too, so the press and the click give the
        // same element.
        val strategy = selectionStrategyNow()
        val hits     = hitsAt(rect.end)
        val pressed  = hits.headOption.map(pressedElement(_, rect.end, strategy, hitsAt))
        findClosestElementId(pressed.fold(hits)(_ +: hits), strategy) match
          case Some(end) => updateSelectionStatus(end)(rect.shift)
          case None      => clear()
      else
        val nodesInRect = selectableElements.filter(isNodeInRect(_, rect)).map(_.elementId).toSet
        if nodesInRect.nonEmpty then
          if rect.shift then
            add(nodesInRect)
          else
            set1(nodesInRect)
        else if !rect.shift then
          clear()

    /** Checks if a selectable element intersects with a selection rectangle
      *
      * @param elem
      *   The selectable element to check
      * @param rect
      *   The selection rectangle in client coordinates
      * @return
      *   true if the element's bounding box intersects with the selection rectangle
      *
      * The method:
      *   1. Gets the element's bounding box in client coordinates 2. Normalizes the selection rect coordinates to handle any direction of
      *      dragging 3. Uses a standard rectangle intersection test
      */
    def isNodeInRect(elem: SelectableElement, rect: MouseActionRect): Boolean =
      val bbox   = elem.ref.getBoundingClientRect()
      val x      = rect.start.x min rect.end.x
      val y      = rect.start.y min rect.end.y
      val width  = math.abs(rect.end.x - rect.start.x)
      val height = math.abs(rect.end.y - rect.start.y)
      !(bbox.right < x ||
        bbox.left > x + width ||
        bbox.bottom < y ||
        bbox.top > y + height)

  def printSelectionToConsole(): Unit =
    // Don't remove this line!! it IS the actual functionality
    pprint.log(selection.now())
    dom.console.log("Visible current selection to the console")

end DiagramSelectionOps

object DiagramSelectionOps:
  /** Finds the node ID at the given selection rectangle's end point.
    *
    * @param elements The elements to search in
    * @param strategy The selection strategy for extracting element IDs
    * @param selector CSS selector for selectable elements (defaults to strategy's allSelector)
    */
  def findClosestElementId(
      elements: js.Array[dom.Element],
      strategy: SelectableElementStrategy,
      selector: Option[String] = None
  ): Option[ElementId] =
    val effectiveSelector = selector.getOrElse(strategy.allSelector)
    elements
      .filter(_.namespaceURI == "http://www.w3.org/2000/svg")
      .flatMap(element => Option(element.closest(effectiveSelector)))
      .distinct
      .collect:
        case e: dom.Element => e
      .map(SelectableElement.fromDomElement(_, strategy))
      .collectFirst:
        case Some(elem) => elem.elementId

  /** A press on a halo that is this near to a node, in client px, is a press on the node. */
  val NearMissPx = 3.0

  /** The points at [[NearMissPx]] from the pointer that [[pressedElement]] examines. */
  private val nearMissOffsets: Seq[(Double, Double)] =
    (0 until 8).map(_ * math.Pi / 4).map(angle => (NearMissPx * math.cos(angle), NearMissPx * math.sin(angle)))

  /** The element that a press at the client point `at` is on.
    *
    * Invariant: a halo is a near miss, and not a hit. The halo of an arrow is 14 client px wide at each zoom (see
    * `SelectableElement.hitHaloStyle`). In a view of a whole big diagram, it covers a large part of a small node. Thus
    * a press on a halo goes to the first of these that exists:
    *
    *   1. the painted part of a node or of an arrow under the point. A painted arrow on top of a node gives the arrow.
    *   1. a node at [[NearMissPx]] from the point: the person missed a small node, and the arrow has the rest of its
    *      length.
    *   1. the halo.
    *
    * The fill of a group box does not win over a halo. Else a thin arrow in a group takes no click. An exit ghost of a
    * layout transition never wins.
    *
    * @param top    the top element at `at`: the target of the mouse event
    * @param hitsAt the elements at a client point, the top element first. Only a press on a halo calls it.
    * @return `top`, or an svg element in the node or in the arrow that wins
    */
  def pressedElement(
      top:      dom.Element,
      at:       ClientPoint,
      strategy: SelectableElementStrategy,
      hitsAt:   ClientPoint => js.Array[dom.Element]
  ): dom.Element =
    def isPainted(e: dom.Element) = !isHalo(e) && e.closest(s".${SelectableElement.exitGhostClass}") == null
    def paintedAt(p: ClientPoint): Option[dom.Element] =
      hitsAt(p).iterator
        .filter(isPainted)
        .flatMap: e =>
          // The label of a Mermaid node is HTML in the group of the node. The group stands for it.
          Option(e.closest(s"${strategy.nodeSelector}, ${strategy.edgeSelector}"))
            .map(owner => if e.namespaceURI == owner.namespaceURI then e else owner)
        .nextOption()
    def nearNode: Option[dom.Element] =
      nearMissOffsets.iterator
        .flatMap((dx, dy) => paintedAt(ClientPoint(at.x + dx, at.y + dy)))
        .find(_.closest(strategy.nodeSelector) != null)
    if isHalo(top) then paintedAt(at).orElse(nearNode).getOrElse(top) else top

  /** The element that the press or the click `ev` is on (see [[pressedElement]]). */
  def pressedTarget(ev: dom.MouseEvent, strategy: SelectableElementStrategy): dom.EventTarget =
    ev.target match
      case top: dom.Element =>
        pressedElement(top, ClientPoint(ev.clientX, ev.clientY), strategy, p => dom.document.elementsFromPoint(p.x, p.y))
      case other => other

  /** True for the invisible band around the path of an arrow. The rect over the label of a Mermaid arrow has the same
    * class, but it stands for the visible text: it is not a halo.
    */
  private def isHalo(e: dom.Element): Boolean =
    e.classList.contains(SelectableElement.hitAreaClass) && !e.classList.contains(SelectableElement.edgeLabelHitClass)

  /** The node where an arrow drag at the client point `point` ends.
    *
    * First it is the node of a painted element under the point (see [[findClosestElementId]]). A node with no fill
    * paints only its border and its text, so a point near its side is often on no painted element of the node. Then
    * it is the node whose client box holds the point. Only the nodes of the drawing under the point count.
    *
    * @param elements the elements at `point`, from `elementsFromPoint`
    */
  def findDropNodeId(
      elements: js.Array[dom.Element],
      point:    ClientPoint,
      strategy: SelectableElementStrategy
  ): Option[ElementId] =
    findClosestElementId(elements, strategy, Some(strategy.nodeSelector)).orElse:
      // The outer svg element of the drawing: an svg element in a node is not the drawing.
      elements
        .collectFirst { case svg: dom.svg.SVG if svg.ownerSVGElement == null => svg }
        .flatMap: drawing =>
          drawing
            .querySelectorAllT[dom.Element](strategy.nodeSelector)
            .filter(_.closest(s".${SelectableElement.exitGhostClass}") == null)
            .find(e => pointInsideBox((point.x, point.y), e.getBoundingClientRect()))
            .flatMap(SelectableElement.fromDomElement(_, strategy))
            .map(_.elementId)

end DiagramSelectionOps
