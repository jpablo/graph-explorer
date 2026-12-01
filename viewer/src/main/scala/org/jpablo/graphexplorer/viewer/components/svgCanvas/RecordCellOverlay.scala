package org.jpablo.graphexplorer.viewer.components.svgCanvas

import org.jpablo.graphexplorer.viewer.components.selection.{SelectableElement, SelectableElementStrategy}
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.jpablo.graphexplorer.viewer.formats.svg.PreviewBox
import org.jpablo.graphexplorer.viewer.models.{CompassZone, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{DropSpot, RecordCellBox, SelectedCell}

import scala.scalajs.js

/** Draws the record CELL selection: a highlight rect (plus the cell's port
  * name) over the selected cell. Positioned from MODEL geometry — the engine
  * SVG has no per-field markup (its output is byte-exact vs Graphviz and must
  * stay so), so the cell box is reconstructed from the node group's own bbox
  * centre + the node-local boxes RecordCellOps recomputes with the engine's
  * record layout.
  */
object RecordCellOverlay:
  private[svgCanvas] val overlayId = "record-cell-overlay"
  private[svgCanvas] val dropId    = "record-cell-drop-overlay"
  private[svgCanvas] val compassId = "drop-compass-overlay"
  private val SvgNS     = "http://www.w3.org/2000/svg"

  /** The cell outline's width in CLIENT px, written inline rather than left to
    * the stylesheet's flat `stroke-width`.
    *
    * `vector-effect: non-scaling-stroke` keeps a width constant on screen, but
    * Chrome DIVIDES it by devicePixelRatio — so the sheet's 2px rendered as 1px
    * on a Retina display, which is the "almost imperceptible" outline this
    * replaces. ScreenConstant measures the browser's actual behaviour and
    * corrects for it, so this many px is what you get. See
    * ScreenConstant.strokeWidthFor.
    */
  private val SelectedStrokePx = 3.0
  private val DropStrokePx     = 2.5
  private val CompassStrokePx  = 5.0
  // The dot on the compass point: its radius, and the width of its light ring, in client px.
  private val CompassDotRadiusPx = 5.0
  private val CompassDotRingPx   = 1.5

  /** Draw the selected cells: an outline and a port label for each cell, and a veil on each node with selected
    * cells. One cell looks as before. No cell removes the overlay.
    */
  def refresh(
      mainGroup: dom.Element,
      strategy:  SelectableElementStrategy,
      cells:     Seq[SelectedCell],
      boxesFor:  NodeId => Vector[RecordCellBox]
  ): Unit =
    Option(mainGroup.querySelector(s"#$overlayId")).foreach(_.remove())
    // The nodes in the order of their first cell, and the cells of each node.
    val byNode = cells.distinct.groupBy(_.nodeId)
    val parts =
      for
        nodeId <- cells.map(_.nodeId).distinct
        elem   <- SelectableElement.query(mainGroup, ElementIds(Set(nodeId)), strategy).headOption
        boxes   = boxesFor(nodeId)
        drawn   = byNode(nodeId).flatMap(c => boxes.find(_.path == c.path))
        if drawn.nonEmpty
      yield
        val bbox = ownGeometryBBox(elem.ref)
        (bbox, bbox.x + bbox.width / 2, bbox.y + bbox.height / 2, drawn)
    if parts.nonEmpty then
      val g = dom.document.createElementNS(SvgNS, "g")
      g.setAttribute("id", overlayId)
      g.setAttribute("pointer-events", "none")

      parts.foreach: (nodeBBox, cx, cy, boxes) =>
        // A cell selection lives INSIDE a node, and the node still read as the
        // subject at a glance. Veil the record's own box with the selected cells
        // punched out, so the rows are the only parts left at full strength. Drawn,
        // not styled: the engine SVG has no per-field markup to dim individually
        // (same reason the cell box is reconstructed from model geometry above).
        // One even-odd path rather than bands around the cells — bands meet at
        // seams, and two translucent fills overlapping at a corner paint darker.
        val veil = dom.document.createElementNS(SvgNS, "path")
        veil.setAttribute("class", "record-cell-veil")
        veil.setAttribute("fill-rule", "evenodd")
        veil.setAttribute("d", ringPath(nodeBBox, boxes.map(b => (cx + b.llx, cy - b.ury, b.width, b.height))))
        g.appendChild(veil)

      parts.foreach: (_, cx, cy, boxes) =>
        boxes.foreach: box =>
          val rect = cellRect(box, cx, cy, "record-cell-selected")
          rect.asInstanceOf[js.Dynamic].style.strokeWidth = s"${ScreenConstant.strokeWidthFor(SelectedStrokePx)}px"
          g.appendChild(rect)

          box.port.foreach: p =>
            val label = dom.document.createElementNS(SvgNS, "text")
            label.setAttribute("class", "record-cell-port")
            label.setAttribute("x", (cx + box.llx + 2).toString)
            label.setAttribute("y", (cy - box.ury - 3).toString)
            label.textContent = s"<$p>"
            g.appendChild(label)

      insertBelowRaised(mainGroup, g)

  /** Overlays park BELOW anything SelectionZOrder has lifted, and below the
    * badge layer.
    *
    * The veil is a record-sized translucent slab. Appended last it covered a
    * SELECTED arrow crossing the record — the arrow the selection was pointing
    * at, dimmed by the marker for a different selection. The slot is computed
    * from the DOM at insertion time rather than fixed, so it does not matter
    * whether a raise or an overlay refresh runs last: both orders converge on
    * veil < raised arrows < badge layer.
    */
  private def insertBelowRaised(mainGroup: dom.Element, g: dom.Element): Unit =
    val anchor =
      Option(mainGroup.querySelector(s".${SelectionZOrder.raisedClass}"))
        .orElse(Option(mainGroup.querySelector("g.gx-badge-layer")))
    mainGroup.insertBefore(g, anchor.orNull)

  /** The attach target while an arrow drag hovers a record: a dashed outline
    * on the cell under the pointer. Pass None to clear. */
  def refreshDropHighlight(
      mainGroup: dom.Element,
      strategy:  SelectableElementStrategy,
      cellOpt:   Option[(NodeId, List[Int])],
      boxesFor:  NodeId => Vector[RecordCellBox]
  ): Unit =
    Option(mainGroup.querySelector(s"#$dropId")).foreach(_.remove())
    withCellGeometry(mainGroup, strategy, cellOpt, boxesFor): (box, cx, cy, _) =>
      val g = dom.document.createElementNS(SvgNS, "g")
      g.setAttribute("id", dropId)
      g.setAttribute("pointer-events", "none")
      val rect = cellRect(box, cx, cy, "record-cell-drop")
      // Same HiDPI correction as the selection outline — a drop target you
      // cannot see is worse than one you can.
      rect.asInstanceOf[js.Dynamic].style.strokeWidth = s"${ScreenConstant.strokeWidthFor(DropStrokePx)}px"
      g.appendChild(rect)
      insertBelowRaised(mainGroup, g)

  /** The side mark while an arrow drag is near a side or a corner of the drop target: a thick segment along the
    * side, or a bracket on the corner, and a dot on the compass point. The target is the cell of the spot, or the node when the spot has no cell. The
    * segment covers the part of the side that gives that side, and the bracket legs cover the bands of the corner
    * (see `CompassZone`). Pass None, or a spot with no compass point, to clear.
    */
  def refreshDropCompass(
      mainGroup: dom.Element,
      strategy:  SelectableElementStrategy,
      spotOpt:   Option[(NodeId, DropSpot)]
  ): Unit =
    Option(mainGroup.querySelector(s"#$compassId")).foreach(_.remove())
    for
      (nodeId, spot) <- spotOpt
      compass        <- spot.compass
      box            <- dropBox(mainGroup, strategy, nodeId, spot)
    do
      val (left, right, top, bottom) = (box.left, box.right, box.top, box.bottom)
      val (bx, by)                   = (CompassZone.band(right - left), CompassZone.band(bottom - top))
      val (midX, midY)             = ((left + right) / 2, (top + bottom) / 2)
      // The segment (or the bracket), and the compass point itself.
      val (d, (px, py)) = compass match
        case "n"  => (s"M${left + bx},$top H${right - bx}", (midX, top))
        case "s"  => (s"M${left + bx},$bottom H${right - bx}", (midX, bottom))
        case "e"  => (s"M$right,${top + by} V${bottom - by}", (right, midY))
        case "w"  => (s"M$left,${top + by} V${bottom - by}", (left, midY))
        case "ne" => (s"M${right - bx},$top H$right V${top + by}", (right, top))
        case "se" => (s"M${right - bx},$bottom H$right V${bottom - by}", (right, bottom))
        case "sw" => (s"M${left + bx},$bottom H$left V${bottom - by}", (left, bottom))
        case _    => (s"M${left + bx},$top H$left V${top + by}", (left, top)) // nw
      val g = dom.document.createElementNS(SvgNS, "g")
      g.setAttribute("id", compassId)
      g.setAttribute("pointer-events", "none")
      val mark = dom.document.createElementNS(SvgNS, "path")
      mark.setAttribute("class", "drop-compass")
      mark.setAttribute("data-compass", compass)
      mark.setAttribute("d", d)
      // Same HiDPI correction as the cell outlines.
      mark.asInstanceOf[js.Dynamic].style.strokeWidth = s"${ScreenConstant.strokeWidthFor(CompassStrokePx)}px"
      g.appendChild(mark)
      // A dot on the compass point: the point where Graphviz attaches the arrow end.
      val dot = dom.document.createElementNS(SvgNS, "circle")
      dot.setAttribute("class", "drop-compass-point")
      dot.setAttribute("cx", px.toString)
      dot.setAttribute("cy", py.toString)
      // The radius is in user units. The overlay comes again on each mouse move, thus the dot keeps its client size.
      val upp = ScreenConstant.userPerPx(mainGroup).getOrElse(1.0)
      dot.setAttribute("r", (CompassDotRadiusPx * upp).toString)
      dot.asInstanceOf[js.Dynamic].style.strokeWidth = s"${ScreenConstant.strokeWidthFor(CompassDotRingPx)}px"
      g.appendChild(dot)
      insertBelowRaised(mainGroup, g)

  /** The box of a drop spot in the svg frame of `mainGroup`: the cell of the spot, else the node.
    *
    * The box is first built in the frame of the node group. A Mermaid node group has a `translate`, so the box then
    * goes into the frame of `mainGroup`. A Graphviz node group has no transform, so this step changes nothing.
    */
  def dropBox(
      mainGroup: dom.Element,
      strategy:  SelectableElementStrategy,
      nodeId:    NodeId,
      spot:      DropSpot
  ): Option[PreviewBox] =
    SelectableElement.query(mainGroup, ElementIds(Set(nodeId)), strategy).headOption.map: elem =>
      val bbox     = ownGeometryBBox(elem.ref)
      val (cx, cy) = (bbox.x + bbox.width / 2, bbox.y + bbox.height / 2)
      // The box in the gv frame (centre origin, y up): the cell, else the node.
      val (llx, lly, urx, ury) =
        spot.cell.fold((-bbox.width / 2, -bbox.height / 2, bbox.width / 2, bbox.height / 2)): b =>
          (b.llx, b.lly, b.urx, b.ury)
      // The same box in the svg frame of the node: the svg frame negates y.
      val (left, top, right, bottom) = (cx + llx, cy - ury, cx + urx, cy - lly)
      // The four corners in the frame of mainGroup. The min and max keep the box axis-aligned.
      val corners =
        Seq((left, top), (right, top), (right, bottom), (left, bottom)).map: (x, y) =>
          CountBadges.toLayer(elem.ref, mainGroup, x, y)
      val (xs, ys) = (corners.map(_._1), corners.map(_._2))
      PreviewBox(left = xs.min, top = ys.min, right = xs.max, bottom = ys.max)

  /** The area between `outer` and the cell rects `(x, y, w, h)`, as ONE even-odd path. The cells of a node do not
    * overlap, thus each cell is a hole.
    */
  private def ringPath(outer: dom.SVGRect, holes: Seq[(Double, Double, Double, Double)]): String =
    (s"M${outer.x},${outer.y} h${outer.width} v${outer.height} h${-outer.width} Z" +:
      holes.map((x, y, w, h) => s"M$x,$y h$w v$h h${-w} Z")).mkString(" ")

  private def withCellGeometry(
      mainGroup: dom.Element,
      strategy:  SelectableElementStrategy,
      cellOpt:   Option[(NodeId, List[Int])],
      boxesFor:  NodeId => Vector[RecordCellBox]
  )(draw: (RecordCellBox, Double, Double, dom.SVGRect) => Unit): Unit =
    for
      (nodeId, path) <- cellOpt
      elem           <- SelectableElement.query(mainGroup, ElementIds(Set(nodeId)), strategy).headOption
      box            <- boxesFor(nodeId).find(_.path == path)
    do
      val bbox = ownGeometryBBox(elem.ref)
      draw(box, bbox.x + bbox.width / 2, bbox.y + bbox.height / 2, bbox)

  private def cellRect(box: RecordCellBox, cx: Double, cy: Double, cls: String): dom.Element =
    val rect = dom.document.createElementNS(SvgNS, "rect")
    rect.setAttribute("class", cls)
    // gv frame is y-up around the node centre; the svg frame negates y.
    rect.setAttribute("x", (cx + box.llx).toString)
    rect.setAttribute("y", (cy - box.ury).toString)
    rect.setAttribute("width", box.width.toString)
    rect.setAttribute("height", box.height.toString)
    rect

  /** The element's OWN geometry: any decoration riding the element is
    * display:none'd for the measurement (same trick as
    * SelectableElement.SelectedRect). */
  def ownGeometryBBox(ref: dom.Element): dom.SVGRect =
    val decorations = ref.querySelectorAllT[dom.Element](s".${SelectableElement.decorationClass}")
    decorations.foreach(_.setAttribute("display", "none"))
    val bbox = ref.asInstanceOf[js.Dynamic].getBBox().asInstanceOf[dom.SVGRect]
    decorations.foreach(_.removeAttribute("display"))
    bbox
