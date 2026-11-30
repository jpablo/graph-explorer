package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.*
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidShapes, MermaidStyleDeclarations}
import org.jpablo.graphexplorer.viewer.extensions.in
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.models.AttrStatus.{Multiple, Single}
import org.jpablo.graphexplorer.viewer.models.ViewerNode.nodeWithDefaults
import org.jpablo.graphexplorer.viewer.notation.Notation

import scala.collection.immutable.VectorMap

trait AttributesOps:
  this: ViewerGraph =>

  /** The graph with no root `size`, `dimen` or `layers` attribute. [[ViewerGraph.toVisibleGraph]] calls it before each
    * render. The source keeps each value: only the text for the render loses it.
    *
    *   - `size` goes. Graphviz scales the drawing down to fit `size` (in inches): the SVG gets a `scale` transform, and
    *     the layout on the canvas is wrong. The canvas fits and zooms the drawing itself.
    *   - `dimen` goes. With `dimen=3`, Graphviz writes each node `pos` with three numbers. The app reads only `x,y`
    *     (`getNodePos`), so it gets no node place: Freeze then moves each node. `dim=3` stays: it also makes a 3D
    *     layout, but each `pos` has two numbers.
    *   - `layers` goes. Graphviz then draws each node and arrow once for each of its layers, with a new id such as
    *     `y_node:b_y`. A later layer covers a node of an earlier layer, so that node is not visible on the canvas.
    *     Without `layers`, Graphviz ignores `layerselect`, `layersep`, `layerlistsep` and the `layer` of an element.
    *   - `dpi`, `landscape` (as `rotate`) and `notranslate` stay. They change only the transform and the frame of the
    *     SVG. The canvas sets its own transform on the main group, and Fit, a selection and Freeze work as before.
    *   - `overlap` stays. It chooses how `neato`, `fdp`, `sfdp` and `twopi` move overlapping nodes apart. With no
    *     value, `sfdp` draws the nodes of a large graph on top of each other. The `dot` engine ignores it. The manual
    *     mode sets `overlap=true` after this step (`FreeLayout.renderGraph`), because an overlap removal moves the
    *     pinned nodes (ADR 0004).
    */
  def withoutUnsupportedFeatures: ViewerGraph =
    this.modify(_.elements.graphAttributes).using(_ - Size.attrId - AttributeId("dimen") - AttributeId("layers"))

  /** Updates attributes for a set of nodes and arrows.
    *
    * This method updates the attributes of the specified nodes and arrows:
    *   1. Separates the input IDs into arrow IDs, node IDs and group IDs 2. Updates attributes for matching arrows 3. Updates attributes
    *      for matching nodes and groups
    *
    * Under a notation (ADR 0006), a style in the source replaces the whole style of the look. So when the update gives
    * the first style to an element, the element first gets the style parts of its look. Thus it keeps the parts of its
    * drawn style that the update does not change. A `style` attribute on an arrow replaces the whole style, so it does
    * not get these parts.
    *
    * @return
    *   Updated ViewerGraphData with the new attributes applied
    */
  def updateAttributes(ids: ElementIds, updates: AttributeUpdates): ViewerGraph =
    val classified = ids.classify
    // A new DOT shape replaces the kept Mermaid name of the shape (see MermaidShapes).
    val selectionAttrs = MermaidShapes.forWrite(updates)
    val notation       = Notation.of(this)
    // The Tail Port and Head Port rows have their own write (AttributesOps.writePortRows).
    val arrowAttrs = selectionAttrs - TailPort.attrId - HeadPort.attrId

    def updated(id: ElementId, attrs: Attributes): Attributes =
      val write: Attributes => Attributes = id match
        case _: ArrowId => arrowAttrs.applyTo
        case _          => a => AttributesOps.normalizeFill(selectionAttrs.applyTo(a))
      val result = write(attrs)
      notation match
        case Some(n) if !Notation.hasStyle(attrs) && AttributesOps.startsStyle(id, result) =>
          write(attrs ++ n.lookStyleOf(id, attrs))
        case _ => result

    val updatedArrows = arrows.view
      .filterKeys(classified.arrows)
      .map((id, a) => id -> AttributesOps.writePortRows(a.modify(_.attributes).using(updated(id, _)), selectionAttrs))
      .toMap

    val updatedClusters = groups.view
      .filterKeys(classified.groups)
      .map((id, g) => id -> g.modifyAttrs.using(updated(id, _)))
      .toMap

    val updatedNodes = classified.nodes.foldLeft(nodes): (nodes, id) =>
      nodes.updated(id, nodes.getOrElse(id, nodeWithDefaults(id)).modifyAttrs.using(updated(id, _)))

    modifyElements.using(
      _.copy(
        arrows = arrows ++ updatedArrows,
        nodes = updatedNodes,
        groups = groups ++ updatedClusters
      )
    )

  def getAttributesById(id: ElementId): Attributes =
    id match
      case id: ArrowId => arrows.get(id).fold(Attributes.empty)(_.attributes)
      case id: GroupId => groups.get(id).fold(Attributes.empty)(_.attributes)
      case id: NodeId  => nodes.get(id).fold(Attributes.empty)(_.attributes)

  /** Computes the attribute updates for a set of element IDs.
    *
    * This method aggregates the attributes from the provided element IDs, identifying conflicts where multiple elements have different
    * values for the same attribute. The resulting `AttributeUpdates` object can indicate whether an attribute has a single value or
    * multiple conflicting values.
    *
    * @param elementIds
    *   the set of element IDs for which to compute attribute updates
    * @return
    *   an `AttributeUpdates` instance encapsulating the aggregated attribute updates for the specified element IDs
    */
  def getAttributesUpdatesById(elementIds: ElementIds): AttributeUpdates =
    val mermaidStyleIndex = AttributesOps.MermaidStyleIndex.fromGraphAttributes(elements.graphAttributes)
    AttributeUpdates(
      elementIds.ids.foldLeft(Map.empty[AttributeId, AttrValueWithStatus]): (attrs, elementId) =>
        val baseAttrs = elementId match
          case id: ArrowId => arrows.get(id).fold(Attributes.empty)(AttributesOps.readPortRows)
          case _           => getAttributesById(elementId)
        val elemAttrs =
          AttributesOps.withMermaidEffectiveAttrs(elementId, baseAttrs, mermaidStyleIndex)
            .values
            .transform: (attrId, v) =>
              if (attrId in attrs) && !attrs(attrId).is(v) then Multiple else Single(v)

        attrs ++ elemAttrs
    )

  val defaultNodeTheme =
    Attributes.of(Sides -> 5, Shape -> Shape.box)

  val defaultEdgeTheme: Attributes =
    val dir = tpe match
      case GraphType.graph   => DirType.none
      case GraphType.digraph => DirType.both
    Attributes.of(
      Dir       -> dir,
      ArrowHead -> ArrowType.vee,
      ArrowTail -> ArrowType.none
    )

  def withDefaultTheme: ViewerGraph =
    this
      .modify(_.elements.defaultNodeAttributes).setTo(defaultNodeTheme)
      .modify(_.elements.defaultArrowAttributes).setTo(defaultEdgeTheme)

  /** Resets all attributes except 'label' from the specified elements. Under a notation (ADR 0006), each element also
    * keeps `kind` and the attributes of the modifiers, because they give the element its role, not its look.
    *
    * @return
    *   Updated ViewerGraph with attributes reset (keeping only 'label')
    */
  def resetAttributes(selection: ElementIds): ViewerGraph =

    val keepAttributes = Set(Label.attrId.value, Cluster.attrId.value)
    val notation       = Notation.of(this)

    selection.ids.foldLeft(this): (currentGraph, elementId) =>
      val currentAttrs = currentGraph.getAttributesById(elementId).toDotAttr
      if currentAttrs.isEmpty then
        // No attributes to remove
        currentGraph
      else
        val roleAttributes = notation.fold(Set.empty[String])(_.rulesFor(elementId).roleAttributes.map(_.value))
        // Get keys as Strings from toDotAttr, compare with Label.attrId.value
        val keysToRemove = currentAttrs.map(_.id).toSet -- keepAttributes -- roleAttributes
        if keysToRemove.isEmpty then
          // Only label attribute was present (or attrs were empty), nothing to remove
          currentGraph
        else
          // Convert keys back to AttributeId for the update
          val updateForThisElement = AttributeUpdates.remove(keysToRemove.map(AttributeId(_)))
          // updateAttributes returns a *new* graph, so use it in the next fold step
          val updated = currentGraph.updateAttributes(ElementIds.from(elementId), updateForThisElement)
          // A reset removes the port attributes, thus the arrow draws its structural ports again. The write of the
          // Tail Port and Head Port rows removes only the compass point, thus the reset does not use it here.
          elementId match
            case id: ArrowId =>
              updated.modify(_.elements.arrows).using: am =>
                am.get(id).fold(am)(a => am.updated(id, a.modifyAttrs.using(_ - TailPort.attrId - HeadPort.attrId)))
            case _ => updated

object AttributesOps:
  // Normalization helper available to both the trait and this companion
  private[graph] def normalizeFill(attrs: Attributes): Attributes =
    val fc = attrs.get(FillColor)
    fc match
      // fillcolor="none" means "no fill": drop the color as well as marking the fill
      // style false. Leaving fillcolor="none" behind would be a fillcolor-without-filled
      // combo, which the DOT export invariant (ViewerGraphElements.combineAttributes)
      // forbids and asserts on — so exporting a node whose fill was cleared would crash.
      case Some(v) if v.toString == FillColor.none => (attrs - FillColor) + (FillStyle.attrId -> AttrValue(false.toString))
      case Some(_)                                 => attrs + (FillStyle.attrId -> AttrValue(true.toString))
      case None                                    => attrs

  /** The write of the Tail Port and Head Port rows (`tailport`, `headport`) of the toolbar on `arrow`.
    *
    * A row value is a compass point. The write keeps the cell of the drawn port and puts the new compass point on it:
    * `n` on an end at the cell `f1` gives `f1:n`. A value with a cell (`f2:s`) replaces the whole port. The removal of
    * the value removes only the compass point and keeps the cell. The write changes only the attribute, thus the
    * arrow keeps its `id` (see `Arrow.withDrawnSourcePort`). A `Multiple` status changes nothing.
    */
  private[graph] def writePortRows(arrow: Arrow, updates: AttributeUpdates): Arrow =
    def newPort(status: AttrValueWithStatus, drawn: ArrowPort): Option[ArrowPort] =
      status match
        case Single(v) =>
          val written = ArrowPort.parse(v.toString)
          Some(if written.cell.isDefined then written else drawn.copy(compass = written.compass))
        case AttrStatus.Missing => Some(drawn.copy(compass = None))
        case Multiple           => None
    val tail = updates.statuses.get(TailPort.attrId).flatMap(newPort(_, arrow.drawnSourceArrowPort))
    val withTail = tail.fold(arrow)(arrow.withDrawnSourcePort)
    val head = updates.statuses.get(HeadPort.attrId).flatMap(newPort(_, withTail.drawnTargetArrowPort))
    head.fold(withTail)(withTail.withDrawnTargetPort)

  /** The attributes of `arrow` as the toolbar rows read them. The Tail Port and Head Port rows show the compass point
    * of the drawn port, and no value when the drawn port has no compass point.
    */
  private[graph] def readPortRows(arrow: Arrow): Attributes =
    def withCompass(attrs: Attributes, key: AttributeId, port: ArrowPort): Attributes =
      port.compass.fold(attrs - key)(c => attrs + (key -> AttrValue(c)))
    withCompass(withCompass(arrow.attributes, TailPort.attrId, arrow.drawnSourceArrowPort), HeadPort.attrId, arrow.drawnTargetArrowPort)

  /** True when the attributes `result` of the element `id` have a style. A `style` attribute on an arrow does not
    * count: the Style row of an arrow writes it, and it replaces the whole style.
    */
  private def startsStyle(id: ElementId, result: Attributes): Boolean =
    id match
      case _: ArrowId => result.values.keysIterator.exists(StyleSubAttributes.subAttributeIds)
      case _          => Notation.hasStyle(result)

  /** Lens for accessing and updating the main graph attributes */
  def diagramAttributesUpdates: Lens[ViewerGraph, AttributeUpdates] =
    Lens(
      get = graph => graph.elements.graphAttributes.toUpdates,
      update = (graph, updates) => graph.modify(_.elements.graphAttributes).using(updates.applyTo)
    )

  /** Bundle functions for updating attributes of specific elements */
  def elementAttributesUpdates(elementIds: ElementIds): Lens[ViewerGraph, AttributeUpdates] =
    Lens(
      get = graph => graph.getAttributesUpdatesById(elementIds),
      update = (graph, updates) => graph.updateAttributes(elementIds, updates)
    )

  private[graph] case class MermaidStyleIndex(
      classDefs:     Map[String, VectorMap[String, String]],
      classDefTexts: Map[String, VectorMap[String, String]],
      defaultEdgeStyles: VectorMap[String, String]
  )

  private object MermaidStyleIndex:
    val empty: MermaidStyleIndex = MermaidStyleIndex(Map.empty, Map.empty, VectorMap.empty)

    def fromGraphAttributes(graphAttrs: Attributes): MermaidStyleIndex =
      val classDefs = graphAttrs.values.collect { case (attrId, attrValue) if attrId.value.startsWith(MermaidClassDefPrefix) =>
        val className = attrId.value.stripPrefix(MermaidClassDefPrefix)
        className -> MermaidStyleDeclarations.parse(attrValue.toString)
      }

      val classDefTexts = graphAttrs.values.collect { case (attrId, attrValue) if attrId.value.startsWith(MermaidClassDefTextPrefix) =>
        val className = attrId.value.stripPrefix(MermaidClassDefTextPrefix)
        className -> MermaidStyleDeclarations.parse(attrValue.toString)
      }

      val defaultEdgeStyles = graphAttrs
        .get(MermaidDefaultLinkStyleAttr)
        .map(v => MermaidStyleDeclarations.parse(v.toString))
        .getOrElse(VectorMap.empty)

      MermaidStyleIndex(
        classDefs = classDefs,
        classDefTexts = classDefTexts,
        defaultEdgeStyles = defaultEdgeStyles
      )

  private[graph] def withMermaidEffectiveAttrs(
      elementId:         ElementId,
      attrs:             Attributes,
      mermaidStyleIndex: MermaidStyleIndex
  ): Attributes =
    elementId match
      case _: NodeId  => withMermaidEffectiveMemberAttrs(attrs, mermaidStyleIndex, strokeAttr = Color.attrId)
      case _: ArrowId => withMermaidEffectiveEdgeAttrs(attrs, mermaidStyleIndex)
      case _: GroupId => withMermaidEffectiveMemberAttrs(attrs, mermaidStyleIndex, strokeAttr = PenColor.attrId)

  /** Derive DOT attributes from the resolved Mermaid class/inline css for a node or
    * group. The only difference between the two kinds is which DOT attribute the css
    * `stroke` maps to (nodes: Color, groups: PenColor).
    */
  private def withMermaidEffectiveMemberAttrs(
      memberAttrs:       Attributes,
      mermaidStyleIndex: MermaidStyleIndex,
      strokeAttr:        AttributeId
  ): Attributes =
    val (effectiveStyles, effectiveTextStyles) = resolveMermaidClassAndInlineStyles(memberAttrs, mermaidStyleIndex)

    if effectiveStyles.isEmpty && effectiveTextStyles.isEmpty then memberAttrs
    else
      val derived = scala.collection.mutable.ListBuffer.empty[(AttributeId, AttrValue)]
      effectiveStyles.get("fill").foreach(v => derived += FillColor.attrId -> AttrValue(v))
      effectiveStyles.get("stroke").foreach(v => derived += strokeAttr -> AttrValue(v))
      effectiveStyles.get("stroke-width").flatMap(parseCssNumber).foreach(v => derived += PenWidth.attrId -> AttrValue(v))
      effectiveStyles.get("font-family").foreach(v => derived += FontName.attrId -> AttrValue(v))
      effectiveStyles.get("font-size").flatMap(parseCssNumber).foreach(v => derived += FontSize.attrId -> AttrValue(v))
      effectiveStyles
        .get("color")
        .orElse(effectiveTextStyles.get("fill"))
        .foreach(v => derived += FontColor.attrId -> AttrValue(v))

      val derivedMissingOnly = derived.filterNot((attrId, _) => memberAttrs.values.contains(attrId)).toMap
      memberAttrs ++ derivedMissingOnly

  private def withMermaidEffectiveEdgeAttrs(
      edgeAttrs:         Attributes,
      mermaidStyleIndex: MermaidStyleIndex
  ): Attributes =
    val perEdgeStyle = edgeAttrs
      .get(MermaidEdgeStyleAttr)
      .map(v => MermaidStyleDeclarations.parse(v.toString))
      .getOrElse(VectorMap.empty)

    val effectiveStyles =
      mermaidStyleIndex.defaultEdgeStyles ++ perEdgeStyle

    if effectiveStyles.isEmpty then edgeAttrs
    else
      val derived = scala.collection.mutable.ListBuffer.empty[(AttributeId, AttrValue)]
      effectiveStyles.get("stroke").foreach(v => derived += Color.attrId -> AttrValue(v))
      effectiveStyles.get("stroke-width").flatMap(parseCssNumber).foreach(v => derived += PenWidth.attrId -> AttrValue(v))
      effectiveStyles.get("color").foreach(v => derived += FontColor.attrId -> AttrValue(v))
      effectiveStyles.get("font-family").foreach(v => derived += FontName.attrId -> AttrValue(v))
      effectiveStyles.get("font-size").flatMap(parseCssNumber).foreach(v => derived += FontSize.attrId -> AttrValue(v))

      val derivedMissingOnly = derived.filterNot((attrId, _) => edgeAttrs.values.contains(attrId)).toMap
      edgeAttrs ++ derivedMissingOnly

  private def resolveMermaidClassAndInlineStyles(
      attrs:             Attributes,
      mermaidStyleIndex: MermaidStyleIndex
  ): (VectorMap[String, String], VectorMap[String, String]) =
    // One tokenizer for the mermaid_class format, shared with the exporter
    // (previously this split on "\\s+" while the exporter split on "[,\\s]+").
    val classNames =
      attrs
        .get(MermaidClassAttr)
        .toList
        .flatMap(v => parseMermaidClassNames(v.toString))

    val defaultStyles      = mermaidStyleIndex.classDefs.getOrElse("default", VectorMap.empty)
    val defaultTextStyles  = mermaidStyleIndex.classDefTexts.getOrElse("default", VectorMap.empty)
    val classStyleLayers   = classNames.map(name => mermaidStyleIndex.classDefs.getOrElse(name, VectorMap.empty))
    val classTextLayers    = classNames.map(name => mermaidStyleIndex.classDefTexts.getOrElse(name, VectorMap.empty))
    val inlineStyleLayer   = MermaidStyleDeclarations.parse(attrs.get(Style.attrId).fold("")(_.toString))

    val effectiveStyles =
      (defaultStyles +: classStyleLayers :+ inlineStyleLayer)
        .foldLeft(VectorMap.empty[String, String])(_ ++ _)

    val effectiveTextStyles =
      (defaultTextStyles +: classTextLayers)
        .foldLeft(VectorMap.empty[String, String])(_ ++ _)

    (effectiveStyles, effectiveTextStyles)

  private val CssNumberWithOptionalUnit = raw"""([+-]?\d*\.?\d+)(?:[a-zA-Z%]+)?""".r

  private def parseCssNumber(rawValue: String): Option[String] =
    rawValue.trim match
      case CssNumberWithOptionalUnit(number) => Some(number)
      case _                                 => None
