package org.jpablo.graphexplorer.viewer.components.selection

import com.raquo.laminar.api.L.*
import com.raquo.laminar.codecs.StringAsIsCodec
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.viewer.components.svgCanvas.{MountMeasure, ScreenConstant, SelectionCasing}
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.jpablo.graphexplorer.viewer.models
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.utils.BBox
import scala.scalajs.js
import scala.scalajs.js.annotation.JSGlobal

@js.native
@JSGlobal("CSS")
private object CSSGlobal extends js.Object:
  def escape(value: String): String = js.native

/** Base trait for interactive graph elements in the SVG canvas.
  *
  * Provides selection functionality, element identification, and DOM manipulation for nodes, edges, and clusters in the graph
  * visualization.
  *
  * @param ref
  *   The underlying SVG group element
  * @param strategy
  *   The strategy for extracting element IDs from the SVG
  */
sealed trait SelectableElement(val ref: dom.svg.Element, val strategy: SelectableElementStrategy):
  def selectedClass: String

  protected lazy val refTitle: String =
    val title = ref.querySelector("title")
    if title != null then title.textContent else ""
  // example: <g id="edge:id"> ...
  protected val svgIdAttr = ref.id

  def elementId: ElementId
  def nodeId: Option[NodeId]          = elementId match { case n: NodeId => Some(n); case _ => None }
  def arrowId: Option[models.ArrowId] = elementId match { case a: models.ArrowId => Some(a); case _ => None }
  def groupId: Option[models.GroupId] = elementId match { case g: models.GroupId => Some(g); case _ => None }

  val selectionRectClass = SelectableElement.selectionRectClass

  /** The svg elements that get the class `selected` when this element is selected. `SelectionCasing` sizes the marks of
    * each one. */
  def marked: Seq[dom.Element] = Seq(ref)

  def unselect(): Unit =
    ref.classList.remove(selectedClass)
    ref
      .querySelectorAllT[dom.Element](s"rect.$selectionRectClass, rect.${SelectableElement.selectionCasingClass}")
      .foreach(_.remove())

  /** Select this element alone. For many elements, use [[SelectableElement.selectAll]]. */
  final def select(): Unit = SelectableElement.selectAll(Seq(this))

  /** True when [[writeSelected]] adds the selection rects, and thus needs the box of the element. */
  private[components] def needsBox: Boolean =
    ref.querySelector(s"rect.$selectionRectClass") == null

  /** Write the selection marks. This function gets the box of the element, and it must not read the layout (see
    * [[SelectableElement.selectAll]]).
    *
    * @param box the own box of the element, or None when the element gets no new selection rects
    */
  private[selection] def writeSelected(box: Option[dom.SVGRect]): Unit =
    ref.classList.add(selectedClass)
    box.foreach: bbox =>
      // TWO rects on one box: a translucent CASING for mass and a solid ring
      // down its middle for definition — the same pairing an edge gets, where
      // the band supplies the presence and the spline the crisp line. A ring
      // alone was 2-3px of hairline on a hairline-bordered node and simply got
      // lost in a busy drawing.
      val newRects = Seq(SelectedRect(bbox, SelectableElement.selectionCasingClass), SelectedRect(bbox, selectionRectClass))
      // Mermaid nodes render text inside foreignObject (within g.label).
      // Appending the rect after foreignObject hides the HTML text content.
      // Insert before the label group so text renders on top of the highlight.
      // insertBefore needs a direct child of ref. In a flowchart node, g.label
      // is a direct child. In a class diagram node, each g.label is inside a
      // child group (for example g.label-group). Thus the anchor is the direct
      // child of ref that holds the first g.label.
      val labelAnchor = Option(ref.querySelector("g.label")).flatMap: label =>
        Iterator.iterate[dom.Node](label)(_.parentNode).takeWhile(_ != null).find(_.parentNode eq ref)
      newRects.foreach: r =>
        labelAnchor match
          case Some(anchor) => ref.insertBefore(r.ref, anchor)
          case None         => ref.appendChild(r.ref)
      // Decorations paint ABOVE the selection wash: with no g.label anchor
      // (mermaid clusters name theirs cluster-label) the rect lands after the
      // decoration, and its translucent fill + border drew OVER the control —
      // which read as see-through. appendChild MOVES the existing nodes to the
      // end, listeners intact. (The count/fold badges have since moved to their
      // own overlay layer, above every edge; this stays for any decoration that
      // does ride an element.)
      ref
        .querySelectorAllT[dom.Element](s".${SelectableElement.decorationClass}")
        .foreach(d => ref.appendChild(d))

  private def SelectedRect(bbox: dom.SVGRect, cls: String) =
    svg.rect(
      svg.cls := cls,
      // Selection decorations must be invisible to hit-testing: the rect has a painted
      // fill, so without this it becomes an elementsFromPoint target over the whole
      // bbox (for clusters, the entire group area) and click resolution can steer back
      // to the decorated element instead of what the user aimed at (same rationale as
      // #dragging-arrow-group in style.scss).
      svg.pointerEvents := "none",
      svg.x             := bbox.x.toString,
      svg.y             := bbox.y.toString,
      svg.width         := bbox.width.toString,
      svg.height        := bbox.height.toString,
      // The measured box, kept: SelectionCasing sizes the ring from the
      // object's OWN stroke and pushes it just outside this box, both of which
      // change with the zoom. Re-measuring per frame would mean toggling the
      // decorations' display on every pan — this is four numbers instead.
      SelectableElement.baseBoxMods(bbox)
    )

object SelectableElement:

  /** Class marking overlay CONTROLS drawn inside a diagram element (the count/fold
    * badges): they ride the element's transform but are not part of its geometry —
    * measurements of the element itself (the selection border) must exclude them.
    */
  val decorationClass = "gx-decoration"

  /** The solid ring drawn around a selected element (SelectionCasing sizes it). */
  val selectionRectClass = "selected-border"

  /** The translucent band the ring runs down the middle of — a node's version
    * of an edge's casing, and the reason a selected node reads at a glance. */
  val selectionCasingClass = "selection-casing"

  /** On a hit halo that is currently serving as an edge's casing. SelectionCasing
    * puts it there because only it knows where an edge's halo lives — inside the
    * group in graphviz, a sibling of the link in Mermaid, and tagged selected in
    * neither. The stylesheet paints what carries this and asks no questions. */
  val casingOnClass = "gx-casing-on"

  /** The selection rect's measured box, written at select time and read back by
    * SelectionCasing. Names live here, next to the rect that carries them. */
  val baseBoxAttr = (x = "data-bx", y = "data-by", w = "data-bw", h = "data-bh")

  private def boxAttr(name: String) = svg.svgAttr(name, StringAsIsCodec, None)

  def baseBoxMods(bbox: dom.SVGRect): Seq[Modifier[ReactiveSvgElement.Base]] =
    Seq(
      boxAttr(baseBoxAttr.x) := bbox.x.toString,
      boxAttr(baseBoxAttr.y) := bbox.y.toString,
      boxAttr(baseBoxAttr.w) := bbox.width.toString,
      boxAttr(baseBoxAttr.h) := bbox.height.toString
    )

  /** Class marking invisible pointer-target decorations (MermaidBackend.addEdgeHitAreas).
    * They exist ONLY to catch clicks near thin edges: click resolution may go through
    * them (fromDomElement), but they must never be surfaced as the CANONICAL element
    * for an id — geometry/visual consumers (selection highlight, the endpoint-drag
    * preview which clones the path, bbox readers) need the real rendered element.
    */
  val hitAreaClass = "edge-hit-area"

  /** The pale part of an arrow or of a group border in the gaps (`ArrowPath`, `GroupBorders`). It is a part of the look
    * of the element next to it. It is never the line of the arrow or the outline of the group.
    */
  val gapPartClass = "gx-gap-part"

  /** An edge's RENDERED spline, inside its group — the one every geometry
    * consumer wants (the endpoint-drag preview clones it, the layout tween
    * samples it, SelectionCasing measures it). Says so by CLASS: it used to be
    * "the group's first path", which held only while the halo was appended
    * last, and the halo now goes in FIRST so a selected edge's casing paints
    * under the spline instead of tinting it.
    */
  val splineSelector = s"path:not(.$hitAreaClass):not(.$gapPartClass)"

  /** The halo's intended width in CLIENT px — the figure SelectionCasing
    * restores on deselect, and the one style.scss's `.edge-hit-area`
    * counter-rules assume. */
  val hitHaloPx = 14.0

  /** The one definition of the invisible edge hit-halo's presentation:
    * non-scaling-stroke keeps the halo ~14 SCREEN px at any canvas zoom;
    * dasharray:none because with pointer-events:stroke a dashed clone would
    * only hit-test on the dashes. Both backends' halos share this string.
    *
    * A `def`, not a `val`: the width goes through the non-scaling-stroke
    * correction, which is measured from the live document and is not known at
    * class-init. Uncorrected, the halo was 7 client px on a HiDPI screen — half
    * the click target thin edges depend on, which is the bug the halo exists to
    * prevent.
    */
  def hitHaloStyle: String =
    s"fill:none;stroke:transparent;stroke-width:${ScreenConstant.strokeWidthFor(hitHaloPx)}px;" +
      "stroke-dasharray:none;stroke-linecap:round;pointer-events:stroke;vector-effect:non-scaling-stroke"

  /** Clone `path` as an invisible hit halo: id stripped (never a canonical element),
    * [[hitAreaClass]] applied, [[hitHaloStyle]] inlined. Backend-specific plumbing
    * (data-edge-id, marker stripping, class merging, insertion position) stays with
    * the caller.
    */
  def hitHaloClone(path: dom.Element): dom.Element =
    val hit = path.cloneNode(false).asInstanceOf[dom.Element]
    hit.removeAttribute("id")
    hit.setAttribute("class", hitAreaClass)
    hit.setAttribute("style", hitHaloStyle)
    hit

  /** Invisible rect covering an edge LABEL (MermaidBackend.addEdgeHitAreas): label text
    * lives in a foreignObject, whose XHTML content the selection machinery's namespace
    * filter drops — the rect gives label clicks an SVG-namespace target that resolves to
    * the edge via data-edge-id. Also carries [[hitAreaClass]], so findAll excludes it.
    */
  val edgeLabelHitClass = "edge-label-hit"

  /** Create a SelectableElement from a DOM element using the specified strategy. */
  def fromDomElement(e: dom.Element, strategy: SelectableElementStrategy): Option[SelectableElement] =
    if strategy.isNode(e) then
      e match
        case g: dom.svg.G => Some(NodeElement(g, strategy))
        case _            => None
    else if strategy.isEdge(e) then
      e match
        case se: dom.svg.Element => Some(EdgeElement(se, strategy))
        case _                   => None
    else if strategy.isCluster(e) then
      e match
        case g: dom.svg.G => Some(ClusterElement(g, strategy))
        case _            => None
    else None

  /** The CSS selector for the element whose `id` attribute is `domId`. For a
    * graph element, `domId` is `ElementId.toSvg`. An id can hold any
    * character, for example a quote or a backslash. Thus the selector escapes
    * the id: without the escape, a quote made `querySelectorAll` throw a
    * SyntaxError, and a backslash found a different id.
    */
  def idSelector(domId: String): String =
    s"""[id="${CSSGlobal.escape(domId)}"]"""

  // NOTE: no default-strategy overloads/defaults here on purpose — a call site that
  // omits the strategy would compile fine and silently extract nothing from Mermaid
  // SVGs, undoing the strategy injection. The compiler forces callers to pass one.

  /** Marks a layout-transition exit ghost (the wrap AND the adopted element).
    * Ghosts KEEP their original classes — Mermaid styles nodes/edges through
    * class-scoped CSS inside the svg, and stripping the class made every
    * ghosted rect/path render with SVG's default black fill — so exclusion
    * from selection/capture happens here, by marker, not by re-classing.
    */
  val exitGhostClass = "gx-exit-ghost"

  /** On the svg root while an element inside the svg has the class `selected`: the stylesheet fades the other elements
    * under this class (the focus mode). [[markHasSelected]] is its only writer.
    */
  val hasSelectedClass = "gx-has-selected"

  /** Put [[hasSelectedClass]] on `svg` if, and only if, an element inside it has the class `selected`.
    *
    * Call it after each change that can add the first selected element to the svg, or remove the last one. There are
    * two: a change of the selection (`SvgCanvas`), and the exit ghosts of a layout transition (`LayoutTransition`). A
    * ghost of a selected element keeps the class `selected`, so the fade stays until the ghost goes away. With no call
    * at that point, the drawing can stay faded with no selection.
    *
    * It does not read the layout.
    */
  def markHasSelected(svg: dom.Element): Unit =
    if svg.querySelector(".selected") != null then svg.classList.add(hasSelectedClass)
    else svg.classList.remove(hasSelectedClass)

  /** Find all selectable elements in a container using the specified strategy.
    * Hit-area clones are excluded: they duplicate their original's id, and being
    * inserted BEFORE it they would otherwise win headOption-style lookups.
    * Exit ghosts are excluded: they are scenery from the PREVIOUS layout, and
    * capturing or selecting one would resurrect a departed element.
    */
  def findAll(ref: dom.Element, strategy: SelectableElementStrategy): Seq[SelectableElement] =
    ref
      .querySelectorAllT[dom.Element](strategy.allSelector)
      .filterNot(_.classList.contains(hitAreaClass))
      .filterNot(_.closest(s".$exitGhostClass") != null)
      .flatMap(fromDomElement(_, strategy))

  /** Select `elements`: ALL the reads of the layout come first, and then all the writes.
    *
    * A read of a box after a change of the svg makes the browser compute the layout of the whole drawing. Before, each
    * element was measured and then marked, so N elements cost N layouts: 6 s for 300 nodes. Now the boxes of all the
    * elements cost one layout at most. [[SelectableElement.writeSelected]] gets its box as an argument, so that the
    * write phase needs no read.
    */
  def selectAll(elements: Seq[SelectableElement]): Unit =
    val boxes = ownBoxesOf(elements.toVector.filter(_.needsBox).map(_.ref))
    elements.foreach(e => e.writeSelected(boxes.get(e.ref)))

  /** The box of each element's OWN geometry, not its decorations: a decoration inside the
    * element (to ride its transform) inflates the measured box — a selected
    * group's border visibly included the fold badge circle back when the badge
    * lived here. display="none" removes them from getBBox for the duration of
    * the measurement; no frame is produced in between, so nothing flashes.
    *
    * The decorations of all the elements go away before the first read, and they come back after the last one.
    */
  private[components] def readOwnBoxes(refs: Seq[dom.Element]): Seq[(dom.Element, dom.SVGRect)] =
    val decorations = refs.flatMap(_.querySelectorAllT[dom.Element](s".$decorationClass"))
    decorations.foreach(_.setAttribute("display", "none"))
    try refs.map(r => r -> r.asInstanceOf[js.Dynamic].getBBox().asInstanceOf[dom.SVGRect])
    finally decorations.foreach(_.removeAttribute("display"))

  /** The own box of each element of `refs`. The canvas measured the selected elements before its first write for a mount
    * or for a change of the selection (see `MountMeasure`). This function reads only the boxes that the canvas did not
    * measure.
    */
  private def ownBoxesOf(refs: Vector[dom.Element]): Map[dom.Element, dom.SVGRect] =
    val known = refs.flatMap(r => MountMeasure.ownBoxOf(r).map(r -> _)).toMap
    known ++ readOwnBoxes(refs.filterNot(known.contains))

  /** The box of a selected element with its marks: the selection rects go around the element, so their box is the box of
    * all of it. None when the element has no selection rects. The box comes from the attributes of a rect, and thus this
    * function reads no layout.
    */
  private[components] def markedBoxOf(ref: dom.Element): Option[BBox] =
    Option(ref.querySelector(s"rect.$selectionRectClass")).flatMap: r =>
      def num(name: String) = Option(r.getAttribute(name)).flatMap(_.toDoubleOption)
      for x <- num("x"); y <- num("y"); w <- num("width"); h <- num("height") yield BBox(x, y, w, h)

  /** Query specific elements by ID using the specified strategy. */
  def query(ref: dom.Element, elems: ElementIds, strategy: SelectableElementStrategy): Seq[SelectableElement] =
    if elems.isEmpty then
      Seq.empty
    else
      strategy.idSelectorFor(elems) match
        case Some(selector) =>
          ref.querySelectorAllT[dom.Element](selector).flatMap(fromDomElement(_, strategy))
        case None =>
          findAll(ref, strategy).filter(elem => elems.contains(elem.elementId))

end SelectableElement

case class NodeElement(ref0: dom.svg.G, strat: SelectableElementStrategy)
    extends SelectableElement(ref0, strat):
  val selectedClass = "selected"
  lazy val elementId: NodeId = strat.extractNodeId(ref)

case class EdgeElement(ref0: dom.svg.Element, strat: SelectableElementStrategy)
    extends SelectableElement(ref0, strat):
  val selectedClass = "selected"

  lazy val elementId: ArrowId = strat.extractArrowId(ref)

  /** An edge has no selection rects: its halo is its casing (see `SelectionCasing`). */
  override private[components] def needsBox: Boolean = false

  override private[selection] def writeSelected(box: Option[dom.SVGRect]): Unit =
    ref.classList.add(selectedClass)
    // A Mermaid arrowhead is a marker: point the link to the selected marker (of its level, if it has one).
    EdgeElement.syncMarker(ref)
    toggleEdgeLabelSelection(add = true)

  override def unselect(): Unit =
    ref.classList.remove(selectedClass)
    // Point the link to its original marker again.
    EdgeElement.syncMarker(ref)
    toggleEdgeLabelSelection(add = false)

  /** Mirror the edge's selected class onto its LABEL group.
    *
    * Mermaid renders edge labels in a separate `g.edgeLabel`, correlated to the edge
    * only by mermaid's `data-id` stamp on the inner `g.label` — the label carries no
    * `.selected` of its own, so state-driven css (the focus-mode dimming) would fade
    * the label of a selected edge. DOT needs none of this: its labels live inside the
    * selected `g.edge` group, so the lookup finds nothing and this is a no-op.
    */
  private def toggleEdgeLabelSelection(add: Boolean): Unit =
    labelGroup.foreach: group =>
      if add then group.classList.add(selectedClass) else group.classList.remove(selectedClass)

  /** The LABEL group of a Mermaid edge, if it has one. */
  private def labelGroup: Option[dom.Element] =
    val domId = ref.id
    for
      svgRoot <- Option(ref.asInstanceOf[js.Dynamic].ownerSVGElement.asInstanceOf[dom.Element]).filter(_ => domId.nonEmpty)
      inner   <- Option(svgRoot.querySelector(s"""g.label[data-id="${CSSGlobal.escape(domId)}"]"""))
      group   <- Option(inner.closest(".edgeLabel"))
    yield group

  override def marked: Seq[dom.Element] = ref +: labelGroup.toSeq

end EdgeElement

object EdgeElement:

  private val levelAttr = SelectionCasing.levelAttr

  /** The suffix of a marker clone: `-selected`, or `-selected-L<level>` for a level. */
  private val cloneSuffix = "-selected(-L[0-9]+)?$".r

  /** The color of a selected arrowhead. The stylesheet gives a level marker the color of its level. */
  private val selectedColor = "#2c70ff"

  /** Point the `marker-end` of a Mermaid link to the arrowhead of its state, and make the clone if it is missing.
    *
    * Mermaid draws an arrowhead as an svg marker. A marker does not inherit styles from the path that uses it, so each
    * state has a marker of its own, next to the original:
    *   - an unselected link uses the original marker `<id>`;
    *   - a selected link uses `<id>-selected`;
    *   - a selected link with the level mark N uses `<id>-selected-LN`, which carries `data-gx-level="N"`.
    *
    * The state comes from the DOM only (the `selected` class and the level mark on the link). Thus the result does not
    * change with the order of the selection and level updates, and a second call does nothing. A graphviz edge, a halo,
    * or a link with no `marker-end` is not changed.
    */
  def syncMarker(el: dom.Element): Unit =
    el match
      case path: dom.svg.Path if !path.classList.contains(SelectableElement.hitAreaClass) =>
        Option(path.getAttribute("marker-end")).filter(_.nonEmpty).foreach: url =>
          val markerId = url.stripPrefix("url(#").stripSuffix(")")
          val baseId   = cloneSuffix.replaceFirstIn(markerId, "")
          val level    = Option(path.getAttribute(levelAttr)).filter(_.nonEmpty)
          val targetId =
            if !path.classList.contains("selected") then baseId
            else level.fold(s"$baseId-selected")(l => s"$baseId-selected-L$l")
          if targetId != markerId then
            val svgRoot = path.ownerSVGElement
            if targetId == baseId then path.setAttribute("marker-end", s"url(#$baseId)")
            else if svgRoot != null && ensureClone(svgRoot, baseId, targetId, level) then
              path.setAttribute("marker-end", s"url(#$targetId)")
      case _ => ()

  /** Make the clone `cloneId` of the marker `baseId` if it is missing. Mermaid can put a marker in a `<g>` and not in
    * `<defs>`, so the clone goes into the parent of the original.
    *
    * @return true when the clone exists
    */
  private def ensureClone(svgRoot: dom.Element, baseId: String, cloneId: String, level: Option[String]): Boolean =
    svgRoot.querySelector(SelectableElement.idSelector(cloneId)) != null || {
      val original = svgRoot.querySelector(SelectableElement.idSelector(baseId))
      if original == null || original.parentNode == null then false
      else
        val clone = original.cloneNode(true).asInstanceOf[dom.Element]
        clone.setAttribute("id", cloneId)
        clone.removeAttribute(levelAttr)
        level.foreach(clone.setAttribute(levelAttr, _))
        clone.querySelectorAllT[dom.Element]("path").foreach: p =>
          p.setAttribute("fill", selectedColor)
          p.setAttribute("stroke", selectedColor)
        original.parentNode.appendChild(clone)
        true
    }

end EdgeElement

case class ClusterElement(ref0: dom.svg.G, strat: SelectableElementStrategy)
    extends SelectableElement(ref0, strat):
  val selectedClass = "selected"
  lazy val elementId: GroupId = strat.extractGroupId(ref)

def getUnionBBox(bboxes: Seq[dom.SVGRect]): BBox =
  // Initialize with extreme values in opposite directions
  var minX = Double.PositiveInfinity
  var minY = Double.PositiveInfinity
  var maxX = Double.NegativeInfinity
  var maxY = Double.NegativeInfinity

  for bbox <- bboxes do
    minX = Math.min(minX, bbox.x)
    minY = Math.min(minY, bbox.y)
    maxX = Math.max(maxX, bbox.x + bbox.width)
    maxY = Math.max(maxY, bbox.y + bbox.height)

  BBox(
    x = minX,
    y = minY,
    width = maxX - minX,
    height = maxY - minY
  )
