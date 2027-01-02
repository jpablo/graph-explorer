package org.jpablo.graphexplorer.viewer.components.svgCanvas

import org.jpablo.graphexplorer.gxcore.layout.BendPath.{NodeShape, Vec}
import org.jpablo.graphexplorer.gxcore.layout.OffsetOutline
import org.jpablo.graphexplorer.viewer.components.selection.{EdgeElement, NodeOutline, SelectableElement}
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds}
import org.jpablo.graphexplorer.viewer.state.SelectionLevels
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.scalajs.dom

import scala.scalajs.js

/** Selection decorations sized from the OBJECT they mark, not from a constant.
  *
  * A marker stated in screen px has no fixed relationship to a diagram drawn in
  * user units: the flat 2px ring and 3px edge stroke were thicker than a default
  * border at 1x and thinner from 2-3x up, so zooming in quietly turned emphasis
  * into de-emphasis — and a hand-set `penwidth` inverted it at any zoom. Width
  * here is recomputed whenever the canvas transform moves.
  *
  * An edge is marked with a CASING — a translucent band UNDER the spline —
  * rather than by restyling the spline, so a selected edge keeps its own colour
  * and penwidth and you can still see the attributes you are editing. The band
  * is the hit halo every edge already carries: an invisible, screen-constant,
  * perfectly aligned clone of the path, held transparent until it is wanted.
  *
  * A node or a group has a ring outside of its own border, for the same reason:
  * no mark covers the colors of the element. The ring follows the outline of
  * the element (see `NodeOutline`), and [[RingWidths]] gives its parts.
  */
object SelectionCasing:

  /** The parts of the mark of a node or a group, in screen px. From the border of the element outward: a clear gap,
    * the solid ring, and the translucent casing.
    */
  private[svgCanvas] final case class RingWidths(gapPx: Double, ringPx: Double, casingPx: Double):
    /** The distance from the border to the outer side of the mark. */
    def reachPx: Double = gapPx + ringPx + casingPx

  private[svgCanvas] object RingWidths:
    /** An element with a shorter side of this length, or longer, has the full widths. */
    private val FullSidePx = 40.0

    /** The smallest part of the full widths, for a very small element. */
    private val MinPart = 0.5

    private val GapPx     = 2.5
    private val RingPx    = 2.0
    private val CasingPx  = 3.0
    private val MinRingPx = 1.5
    private val MaxRingPx = 3.0

    /** The part of a thick border that the ring has at least, so that a zoom in does not make the ring the thin line. */
    private val RingOfOwn = 0.75

    /** The widths for an element with a border of `ownPx` and a shorter side of `sidePx`, both on the screen.
      *
      * In a view of a whole big diagram, a node is 10 to 20 px high. A mark with the full widths then has the size of
      * the node, and it covers the space between the nodes. Thus the widths decrease with the element.
      */
    def of(ownPx: Double, sidePx: Double): RingWidths =
      val part = math.max(MinPart, math.min(1.0, sidePx / FullSidePx))
      RingWidths(
        gapPx = GapPx * part,
        ringPx = math.min(MaxRingPx, math.max(ownPx * RingOfOwn, math.max(MinRingPx, RingPx * part))),
        casingPx = CasingPx * part
      )

    /** The reach of the widest mark: the controls of a node stand outside of it. */
    val maxReachPx: Double = GapPx + MaxRingPx + CasingPx

  /** The floor of the casing of an EDGE: below this a marker stops reading as one, however thin its subject is. The
    * floor is what a dense overview sees — zoomed out, an edge shrinks toward nothing while the casing holds its
    * screen width, so a floor set for the hit halo's convenience (14px, chosen to make hairlines clickable) drew a band
    * an order of magnitude wider than the edge inside it and turned a large selection into a wash of blue.
    *
    * Consequence to know about: the casing IS the halo, so this is also the click target of a SELECTED edge. Acquiring
    * a thin edge, which is what the halo exists for, is unaffected; the halo is only narrowed once the edge is already
    * selected, and [[clear]] restores it.
    */
  private val MinCasingPx = 5.0

  /** Restored to a deselected edge — the width hit-testing wants. Shared with
    * the halo's own definition so the two can never drift. */
  private val HitHaloPx = SelectableElement.hitHaloPx

  /** How far the casing outgrows its edge: it has to be seen AROUND the spline, from both sides. */
  private val CasingDeltaPx = 4.5

  /** The casing's overhang as a MULTIPLE of the spline it wraps, with
    * [[CasingDeltaPx]] as its floor.
    *
    * A flat delta is the same mistake this object exists to avoid, one level
    * up: `ownPx` is screen px and grows with the zoom, so a flat `own + 5` pinned the
    * visible band at 2.5px per side at EVERY zoom and every penwidth. Around a
    * hairline that is emphatic; around the same edge at 4x — where its own
    * stroke is drawing 8px of solid colour — it is a fringe, and the selection
    * reads as "that line got thicker" rather than as a casing. Stated as a
    * ratio, the band keeps its PROPORTION to the spline, which is the thing the
    * eye actually judges.
    *
    * Chosen so the flat delta still wins below ~2.8px of own stroke: only the
    * heavy/zoomed-in case gets the ratio.
    */
  private val CasingRatio = 1.6

  /** Read by the stylesheet for anything the width reaches by inheritance —
    * today the solid arrowhead's halo, a descendant of the selected `g.edge`.
    *
    * The head's halo is NOT the casing's width. A band around a spline shows
    * its full width; a stroke around a filled shape shows only the outer half
    * (paint-order hides the rest under the fill), so the same number would put
    * a 10px bulge on the head beside a 3px band on the shaft. `halo` is stated
    * as twice the shaft's overhang, which makes the two extend equally.
    */
  private val casingVar     = "--gx-casing-w"
  private val haloVar       = "--gx-casing-halo"
  private val ringVar       = "--gx-ring-w"
  private val nodeCasingVar = "--gx-node-casing-w"

  /** Marks the scale the decorations were last sized at, so a pan can be
    * recognised as the no-op it is. */
  private val scaleAttr = "data-casing-scale"

  /** Re-derive every selected element's decorations. Cheap per element, and
    * bounded by the SELECTION rather than by the graph — but a computed-style
    * read per element per frame is not free with hundreds selected, and these
    * widths follow the ZOOM only. A pan leaves the scale alone and is skipped;
    * a selection change passes `force`, since then it is the SET that moved.
    */
  // NOTE: `root` must be the group the canvas transform is ON (mainGroup), not
  // the svg element — the zoom lives in that transform, so an svg-rooted
  // reading of the scale never changes and the skip below would swallow every
  // zoom.
  //
  // `scale` gives the screen scale with no layout read during a pan or a zoom
  // (see ScreenConstant.CanvasScale). A forced refit also forgets the stroke
  // widths that [[ownStrokePx]] keeps, so that a new selection reads them again.
  def refit(root: dom.Element, scale: ScreenConstant.CanvasScale, force: Boolean = false): Unit =
    if force then strokes = new ElementWeakMap[(Double, Boolean)]()
    // With no selected element there is nothing to size. Then the scale is not read: on a new svg that read made the
    // browser compute the layout of the new drawing one time more.
    if root.querySelector(".selected") != null then
      scale.userPerPx(root).foreach: upp =>
        // The correction belongs in the key as much as the zoom does: dragging
        // the window to a monitor with a different devicePixelRatio changes what
        // a given stroke-width renders as while the zoom stays put, and a
        // zoom-only key would hold the stale widths until the next pan.
        val key = s"$upp/${ScreenConstant.nonScalingStrokeFactor}"
        if force || root.getAttribute(scaleAttr) != key then
          // ALL the reads come before all the writes. A read of the scale or of a stroke after a write makes the
          // browser compute the layout of the whole drawing. Before, each element was measured and then sized, so a
          // selection of N elements cost N layouts.
          val subjects = root.querySelectorAllT[dom.Element](".selected").toVector.flatMap(measure(_, scale))
          root.setAttribute(scaleAttr, key)
          subjects.foreach(size)

  /** What [[size]] needs from the layout for the selected element `el`: the user units per client px in its frame, and
    * the screen width of its own border.
    */
  private case class Subject(el: dom.Element, upp: Double, ownPx: Double)

  /** The read phase of [[refit]] for one element. None when the element has no usable scale. */
  private def measure(el: dom.Element, scale: ScreenConstant.CanvasScale): Option[Subject] =
    scale.userPerPx(el).map(upp => Subject(el, upp, ownStrokePx(el, upp)))

  /** The write phase of [[refit]] for one element. It must not read the layout. */
  private def size(subject: Subject): Unit =
    import subject.*
    val overhang = math.max(CasingDeltaPx, ownPx * CasingRatio)
    val casingPx = math.max(MinCasingPx, ownPx + overhang)
    // Every var below is consumed by the stylesheet as a stroke-width on an
    // element carrying `vector-effect: non-scaling-stroke`, so each is written
    // through the browser correction — see ScreenConstant.strokeWidthFor. The
    // px figures themselves stay UNCORRECTED, because the rect geometry below
    // is real client-space offset and must match what actually renders.
    setStyle(el, casingVar, px(casingPx))
    setStyle(el, haloVar, px(casingPx - ownPx))
    // Marked and sized on the halo ITSELF. In Mermaid it is a SIBLING of its
    // link and is never tagged selected, so neither an inherited property nor
    // a `.selected` CSS rule reaches it — this resolves the halo once, in the
    // one place that knows both backends' shapes, and the stylesheet just
    // paints whatever carries the mark.
    casingsOf(el).foreach: c =>
      setStyle(c, "stroke-width", px(casingPx))
      c.classList.add(SelectableElement.casingOnClass)

    // The marks of a node or a group. An edge has none.
    for
      box <- SelectableElement.ownBoxFromMarks(el)
      outline = NodeOutline.of(el).getOrElse(NodeShape.box(Vec(box.x + box.width / 2, box.y + box.height / 2), box.width, box.height))
    do
      val drawn  = OffsetOutline.boxOf(outline)
      val widths = RingWidths.of(ownPx, math.min(drawn.width, drawn.height) / upp)
      // The outline is the center line of the border of the element, so the border covers half of its width outside.
      val ringStart = ownPx / 2 + widths.gapPx
      // The casing starts below the middle of the ring: with no overlap, a light line shows between the two.
      val casingStart = ringStart + widths.ringPx / 2
      val casingWidth = widths.ringPx / 2 + widths.casingPx
      setStyle(el, ringVar, px(widths.ringPx))
      setStyle(el, nodeCasingVar, px(casingWidth))
      curve(el, SelectableElement.selectionRingClass, outline, (ringStart + widths.ringPx / 2) * upp)
      curve(el, SelectableElement.selectionCasingClass, outline, (casingStart + casingWidth / 2) * upp)

  /** Give the mark `cls` of `el` its center line: the curve at the distance `d` (user units) outside of `outline`. */
  private def curve(el: dom.Element, cls: String, outline: NodeShape, d: Double): Unit =
    el.querySelectorAllT[dom.Element](s".$cls").foreach(_.setAttribute("d", OffsetOutline.path(outline, d)))

  /** Give a deselected element its halo back at the hit-testing width. The
    * casing leaves it either narrower (a thin edge, at the floor) or wider (a
    * heavy one), and neither should outlive the selection: one makes the edge
    * hard to pick up again, the other leaves an oversized invisible target
    * lying over its neighbours. */
  def clear(el: dom.Element): Unit =
    casingsOf(el).foreach: c =>
      setStyle(c, "stroke-width", px(HitHaloPx))
      c.classList.remove(SelectableElement.casingOnClass)

  /** The attribute that gives the casing of an element the color of its level (see `SelectionLevels`). The
    * stylesheet sets `--gx-select-casing` for each value, so every casing rule follows.
    */
  val levelAttr = "data-gx-level"

  /** Mark the svg element of each element in `levels` with its level, and remove the marks of the other elements.
    * The halo of an edge is marked too: in Mermaid it is a SIBLING of the link, and it inherits nothing from it.
    *
    * @param query the svg elements of some ids (see `ElementIndex.find`)
    */
  def markLevels(root: dom.Element, levels: Map[ElementId, Int], query: ElementIds => Seq[SelectableElement]): Unit =
    // The marker clones carry the mark too, but only for the CSS: they keep it.
    val unmarked = root.querySelectorAllT[dom.Element](s"[$levelAttr]:not(marker)")
    unmarked.foreach(_.removeAttribute(levelAttr))
    val marked = levels.groupMap((_, level) => SelectionLevels.mark(level))(_._1).toSeq.flatMap: (mark, ids) =>
      query(ElementIds(ids.toSet)).map: e =>
        e.ref.setAttribute(levelAttr, mark.toString)
        e match
          case _: EdgeElement => casingsOf(e.ref).foreach(_.setAttribute(levelAttr, mark.toString))
          case _              => ()
        e.ref
    // A Mermaid arrowhead is a marker, which does not inherit the mark: point each link whose mark changed to the
    // marker of its level (see `EdgeElement.syncMarker`).
    (unmarked ++ marked).foreach(EdgeElement.syncMarker)

  /** A client-px length, written for an element that carries
    * `vector-effect: non-scaling-stroke`. */
  private def px(clientPx: Double): String = s"${ScreenConstant.strokeWidthFor(clientPx)}px"

  /** What the marker is standing for. A Mermaid halo carries the selected class
    * in its own right and is a SIBLING of the link it clones (inserted directly
    * before it), so it must be sized from that link, not from its own 14px.
    */
  private def subjectOf(el: dom.Element): dom.Element =
    if el.classList.contains(SelectableElement.hitAreaClass) then Option(el.nextElementSibling).getOrElse(el)
    else el

  /** The halo(s) standing in for `el`, in either backend's shape: a graphviz
    * edge CONTAINS its halo; a Mermaid link is a bare path whose halo is the
    * sibling inserted directly before it. (Mermaid tags only the link as
    * selected, never the halo — a CSS rule keyed on the halo being `.selected`
    * matched nothing there, which is how Mermaid edges ended up with no casing
    * at all once the old recolour was removed.)
    */
  private def casingsOf(el: dom.Element): Seq[dom.Element] =
    if el.classList.contains(SelectableElement.hitAreaClass) then Seq(el)
    else
      val inside = el.querySelectorAllT[dom.Element](s"path.${SelectableElement.hitAreaClass}")
      // A node, a group and a graphviz edge are each a `g`, and the sibling before a `g` is never its halo.
      if inside.nonEmpty || el.isInstanceOf[dom.svg.G] then inside
      else Option(el.previousElementSibling).filter(_.classList.contains(SelectableElement.hitAreaClass)).toSeq

  /** The screen width of the object's OWN outline — the shape the user drew,
    * never one of our decorations. Falls back to a hairline, which the floors
    * above absorb.
    */
  /** The shape whose stroke [[size]] reads for the selected element `el`, if any. */
  private[svgCanvas] def strokeShapeOf(selected: dom.Element): Option[dom.Element] =
    val el = subjectOf(selected)
    // The marks of the selection are excluded. They get their stroke width
    // from the width that this object computes. A node whose own shape this
    // selector did not match (a Mermaid circle is a `circle`) measured its
    // casing instead. Then each forced refit made the casing 2.6 times
    // wider than the last: 7, 18, 47, 123 px.
    val shapeSelector =
      s":is(${SelectableElement.splineSelector}, polygon, ellipse, circle, rect, line, polyline)" +
        s":not(${SelectableElement.markSelector})"
    // The selected element may BE the shape (a Mermaid link is a bare path) or
    // contain it (a graphviz `g.edge`/`g.node`).
    if el.matches(shapeSelector) then Some(el) else Option(el.querySelector(shapeSelector))

  private def ownStrokePx(el: dom.Element, upp: Double): Double =
    strokeShapeOf(el).fold(1.0): s =>
      val (w, nonScaling) = specifiedStroke(s)
      // Computed stroke-width reads in USER units (with a px suffix) — unless
      // the shape opted out of the canvas scale, where it is already screen px.
      // A shape that opted out is subject to the browser's non-scaling-stroke
      // bug too, so what it RENDERS is not what it specifies: measure the
      // marker against the stroke actually on screen, not the requested one.
      if nonScaling then ScreenConstant.renderedStrokePx(w)
      else w / upp

  /** The computed stroke width of each shape, and true when the shape has
    * `vector-effect: non-scaling-stroke`. The zoom does not change these
    * values. A `getComputedStyle` read after a write of the canvas transform
    * forces a layout, so a zoom reads the values from here. */
  private var strokes = new ElementWeakMap[(Double, Boolean)]()

  private def specifiedStroke(shape: dom.Element): (Double, Boolean) =
    strokes.get(shape).toOption.getOrElse:
      // The canvas reads the stroke of each selected shape before its first write for a mount or for a change of the
      // selection (see `MountMeasure`).
      val value = MountMeasure.strokeOf(shape).getOrElse(readStroke(shape))
      strokes.set(shape, value)
      value

  /** The computed stroke width of `shape`, and true when it has `vector-effect: non-scaling-stroke`. */
  private[svgCanvas] def readStroke(shape: dom.Element): (Double, Boolean) =
    val cs = dom.window.getComputedStyle(shape)
    val w  = cs.strokeWidth.replace("px", "").toDoubleOption.getOrElse(1.0)
    (w, cs.getPropertyValue("vector-effect") == "non-scaling-stroke")

  /** SVGElement carries `style` at runtime; scala-js-dom does not type it. */
  private def setStyle(el: dom.Element, prop: String, value: String): Unit =
    el.asInstanceOf[js.Dynamic].style.setProperty(prop, value)
