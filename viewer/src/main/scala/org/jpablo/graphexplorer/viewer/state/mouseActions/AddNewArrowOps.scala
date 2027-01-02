package org.jpablo.graphexplorer.viewer.state.mouseActions

import org.jpablo.graphexplorer.viewer.components.selection.{NodeElement, SelectableElement}
import org.jpablo.graphexplorer.viewer.components.svgCanvas.{ArrowControlHover, ArrowFromSourceToPointer, MountMeasure, NewArrowControl}
import org.jpablo.graphexplorer.viewer.domUtils.{DomEvent, elementsFromPoint}
import org.jpablo.graphexplorer.viewer.models.{ArrowDirection, NodeId}
import org.jpablo.graphexplorer.viewer.state.DiagramSelectionOps.findDropNodeId
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.state.mouseActions.MouseAction.{AddNewArrowAction, Inactive}
import org.jpablo.graphexplorer.viewer.utils.{ClientPoint, MouseActionRect}
import org.scalajs.dom.DOMRect

import scala.scalajs.js

def pointInsideBox(
    pt:   (x: Double, y: Double),
    bbox: DOMRect
): Boolean =
  pt.x >= bbox.left &&
    pt.x <= bbox.right &&
    pt.y >= bbox.top &&
    pt.y <= bbox.bottom

trait AddNewArrowOps:
  this: ViewerState =>

  def handleAddNewArrowMouseUp(ev: dom.MouseEvent, action: AddNewArrowAction): Unit =
    val current = selection.now()
    val start   = action.originator

    // Check if the mouse release point (not the selection rectangle) is inside the source node's bounding box
    val isMouseInsideSourceNode = pointInsideBox(pt = (ev.clientX, ev.clientY), bbox = start.ref.getBoundingClientRect())
    // The control is near a side of the source node. A release near the press is not a drop on the source node (see
    // `ArrowControlPress`).
    val isNearPress = ArrowControlPress.isNearPress(action.rect, ClientPoint(ev.clientX, ev.clientY))
    // Single selection and mouse released on the source node: add a self-loop
    if current.size == 1 && isMouseInsideSourceNode && !isNearPress then
      start.nodeId.foreach: nodeId =>
        // A record self-loop can still be cell-to-cell: the drag started from
        // the selected cell, the drop point picks the other end's cell.
        val spot = recordCells.dropSpotAtClientPoint(nodeId, ev.clientX, ev.clientY)
        addArrow(nodeId, nodeId, action.sourceCellPath, spot.cellPath, toCompass = spot.compass)
    else if current.size == 2 then
      (current - start.elementId).head.asNodeId.foreach: end =>
        // Dropping on a record attaches to the CELL under the pointer (its
        // port, minted on commit when the cell has none). A drop near a side
        // of the cell, or of a node with no cells, also gives the compass
        // point of that side (see `CompassZone`).
        val spot = recordCells.dropSpotAtClientPoint(end, ev.clientX, ev.clientY)
        action.direction match
          case ArrowDirection.forward =>
            addArrow(start.nodeId.get, end, action.sourceCellPath, spot.cellPath, toCompass = spot.compass)
          case ArrowDirection.backward =>
            addArrow(end, start.nodeId.get, spot.cellPath, action.sourceCellPath, fromCompass = spot.compass)

  def onAddNewArrowAction(action: AddNewArrowAction) =
    selectWithClosestNode(
      start = action.originator,
      elementsFromRectEnd = dom.document.elementsFromPoint(action.rect.end.x, action.rect.end.y),
      rectEnd = action.rect.end
    )

  /** True when the pointer of `action`, over the node `n`, is near the press, and `n` is the source node of the new
    * arrow (see `ArrowControlPress`). The canvas then marks no drop target.
    */
  def isNearPressOnSourceNode(action: AddNewArrowAction, n: NodeId): Boolean =
    ArrowControlPress.isNearPress(action.rect, action.rect.end) && action.originator.nodeId.contains(n)

  def selectWithClosestNode(
      start:               SelectableElement,
      elementsFromRectEnd: js.Array[dom.Element],
      rectEnd:             ClientPoint
  ) =
    // Make sure only start or (start,end) nodes are selected when creating a new arrow
    // For now only allow a line selection into nodes
    val strategy = selectionStrategyNow()
    findDropNodeId(elementsFromRectEnd, rectEnd, strategy) match
      case Some(elementId) => selection.set1(Set(start.elementId, elementId))
      case None               => selection.set2(start.elementId)

  val dirs = ArrowDirection.values.toSeq

  def handleNewArrowControls(parent: dom.svg.G, selection: Option[SelectableElement], action: MouseAction): Unit =
    // The SAME badge model that CountBadges drew from: a control decides where
    // to stand by which edges carry a count, so the two must never disagree
    // about that. Lazy, and by name below: this runs on every mouse-move of
    // every drag, where no control is built and nothing reads the count.
    lazy val concealed = selection.flatMap(_.nodeId).fold((0, 0))(concealedCountNow)
    val controls =
      for
        elem <- selection.toSeq
        c    <- dirs.flatMap(buildNewArrowControl(parent, elem, action, _, concealed))
      yield c

    // Always clear previous controls to avoid duplicates lingering after selection changes
    parent.querySelectorAll(s"g.${ArrowControlHover.controlClass}").foreach(_.remove())
    controls.foreach(parent.appendChild)

  def buildNewArrowControl(
      parent:       dom.svg.G,
      selectedElem: SelectableElement,
      action:       MouseAction,
      direction:    ArrowDirection,
      /** The concealed-neighbor counts (successors, predecessors) of the
        * element — the badge model, consulted here only to learn which edges
        * are already taken. */
      concealed: => (Int, Int) = (0, 0)
  ): Option[dom.svg.G] =
    val showControl =
      action match
        case Inactive             => true
        case a: AddNewArrowAction => a.rect.isEmpty
        case _                    => false

    // A box is a collapsed group. An expanded group has no new-arrow control,
    // and an arrow cannot end on a group. Thus a box has no control either. The
    // node of a stack stands for more than one node, so it has no control.
    val isBox = selectedElem.nodeId.exists(visibleGraphNow().standInIds.contains)

    selectedElem match
      case elem: NodeElement if showControl && !isBox =>
        // The canvas measured the selected node before the writes of the mount or of the change of the selection (see
        // `MountMeasure`). A read here, after these writes, made the browser compute the layout of the drawing again.
        val measured  = MountMeasure.boxInGroup(elem.ref, parent)
        val parentCtm =
          if measured.isDefined then None
          else Option(parent.asInstanceOf[js.Dynamic].getScreenCTM().asInstanceOf[dom.SVGMatrix])
        // (successors, predecessors): the successor count badges the RIGHT
        // edge and the predecessor count the LEFT, whatever the rankdir —
        // those are the edges a control has to step around.
        val (succ, pred) = concealed
        val control =
          NewArrowControl(
            elem,
            graphRankDirNow,
            direction,
            clientSize,
            screenCtm = parentCtm,
            measured = measured,
            occupiedSides = (left = pred > 0, right = succ > 0)
          ).ref

        control.addEventListener(
          DomEvent.mousedown,
          (ev: dom.MouseEvent) => {
            ev.stopPropagation()
            val pos = ClientPoint(ev.clientX, ev.clientY)
            // Capture the selected CELL now: the drag's live selection updates
            // will prune it (two elements selected ≠ single record).
            val sourceCell = cellSelectionV.now().cells.find(_.nodeId == elem.elementId).map(_.path)
            mouseAction.start(AddNewArrowAction(MouseActionRect(pos, pos, shift = false), selectedElem, direction, sourceCell))
          }
        )

        control.addEventListener(
          DomEvent.mouseup,
          (ev: dom.MouseEvent) => {
            ev.stopPropagation()
            mouseAction.inactive()
            // The new node gets an automatic place next to its source, also in a free layout: the pointer is on the
            // control, at the side of the source node.
            createNodeMaybePrompt(direction = direction, at = None)
          }
        )

        Some(control)
      case _ => None

  def addArrowFromSourceToPointer(rootGroup: dom.svg.G, action: AddNewArrowAction): Unit =
    rootGroup.appendChild(ArrowFromSourceToPointer(action, rootGroup).ref)
