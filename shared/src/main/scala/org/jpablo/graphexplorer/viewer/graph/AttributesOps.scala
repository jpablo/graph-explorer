package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.graphviz.html.{HtmlCell, HtmlTable}
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.*
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidCssRows, MermaidShapes, MermaidStyleDeclarations}
import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabelOps, HtmlLabels, LabelSummary}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.models.AttrStatus.{Multiple, Single}
import org.jpablo.graphexplorer.viewer.models.ViewerNode.nodeNoDefaults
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
    * A new `style` attribute replaces the whole style of the element, as in Graphviz. The Style row of an arrow writes
    * it. The update removes the old style parts of the element, because the printer writes the parts in place of the
    * `style` attribute. The update also does not apply the style parts that it carries over: a panel write carries
    * over all the values of the selection. The decision is for each element (see [[AttributesOps.styleWrite]]).
    * The element gets the new style as the load gives it (see [[AttributesOps.withLoadedStyle]] and
    * [[AttributesOps.withLoadedGroupStyle]]). A Mermaid node or group keeps its corner part when the new style has no
    * corner, because the round corners of a Mermaid node are its shape (see [[isFromMermaid]]).
    *
    * The removal of the `style` attribute also removes the whole style: the attribute and the parts. Then the element has
    * no style of its own, thus the look of its `kind` or the style of its parent group applies again. A Mermaid node or
    * group keeps its parts (see [[AttributesOps.styleWrite]]). A node with no `kind` also loses a `fillcolor` that nothing
    * uses (see [[AttributesOps.withoutUnusedFillColor]]).
    *
    * A group and a node with a `kind` can have a `fillcolor` that the drawing does not use. A write of an other attribute
    * does not fill the element then. A new `fillcolor` fills it, and it adds the fill part only when the drawing does not
    * fill the element without that part (see [[AttributesOps.normalizeGroupFill]]).
    *
    * Under a notation (ADR 0006), a style in the source replaces the whole style of the look. So when the update gives
    * the first style to an element, the element first gets the style parts of its look. Thus it keeps the parts of its
    * drawn style that the update does not change. A new `style` attribute replaces the whole style, and a removal of the
    * `style` removes it, so the element does not get these parts.
    *
    * A new role of an element (its `kind` or a modifier) gives it a new look. The source holds the role and not the
    * look, so a new role alone adds no style, also when the old look filled the element. When the update also starts a
    * style, the style parts come from the new look. An update that gives the new role and the style parts gives the whole
    * style, as a copy of an element does, so the element gets no other part from the look.
    *
    * A row of a Mermaid element can show a value of the CSS of the text (see [[MermaidCssRows]]). A panel write carries
    * over these values too. A value that the CSS already gives is not a change, thus the element does not get it (see
    * [[AttributesOps.withoutCarriedCss]]). A new value of such a row, or its removal, takes the place of the declaration
    * in the style line of the element (see [[AttributesOps.withoutCssOf]]). The write does not change a class or the
    * default link style, because other elements can use them.
    *
    * The removal of a value gives the value of the `node [...]` or `edge [...]` statements of the DOT text, when they have
    * one (ADR 0007, and [[AttributesOps.withBase]]). An element with no such value loses the attribute. Three cases need
    * care:
    *   - The removal of the `style` gives the whole style of the statements. The removal of one part gives that part. An
    *     element that loses its last part gets `solid` when the statements have a style. Thus it does not get that style.
    *   - A `fillcolor` of the statements does not fill a node. When the update fills the node, the node uses this color.
    *     The removal of the `fillcolor` also gives the fill of the statements, because `fillcolor=none` removes the two.
    *   - The removal of a port gives the port of the statements (see [[AttributesOps.writePortRows]]).
    *
    * @return
    *   Updated ViewerGraphData with the new attributes applied
    */
  def updateAttributes(ids: ElementIds, updates: AttributeUpdates): ViewerGraph =
    import AttributesOps.StyleWrite
    val classified = ids.classify
    // A new DOT shape replaces the kept Mermaid name of the shape (see MermaidShapes).
    val selectionAttrs = MermaidShapes.forWrite(updates)
    val notation       = Notation.of(this)
    // The Tail Port and Head Port rows have their own write (AttributesOps.writePortRows).
    val arrowAttrs        = selectionAttrs - TailPort.attrId - HeadPort.attrId
    val mermaidStyleIndex = AttributesOps.MermaidStyleIndex.fromGraphAttributes(elements.graphAttributes)

    def updated(id: ElementId, current: Attributes): Attributes =
      val base = elements.baseOf(id)
      // The load removes the fill color of the statements from a node with no fill. The update can fill the node, thus
      // the node has the color during the update.
      val joinedFillColor = base.get(FillColor).filter(_ => AttributesOps.hasNoFill(id, current))
      val attrs           = joinedFillColor.fold(current)(color => current + (FillColor.attrId -> color))
      val forKind = id match
        case _: ArrowId => arrowAttrs
        case _          => selectionAttrs
      val ownValues   = ownRowValues(id)
      val forElement  = AttributesOps.withoutCarriedCss(id, forKind, ownValues, mermaidStyleIndex)
      val fromMermaid = isFromMermaid(id, attrs)
      val styleWrite  = AttributesOps.styleWrite(id, forElement, attrs, fromMermaid)
      val newStyle    = styleWrite == StyleWrite.Replace
      val losesParts  = newStyle || styleWrite == StyleWrite.Remove
      val newRole  = notation.exists(n => AttributesOps.changesValue(forElement, attrs, n.rulesFor(id).roleAttributes))
      // The new style, the removal of the style, or the new look decides the fill. A fill color that the update carries
      // over does not.
      val newFill  = losesParts || newRole
      val elementUpdates = styleWrite match
        // The carried `style` of an arrow is the whole text. The raw attribute keeps only the tokens with no part.
        case StyleWrite.NoChange => forElement - Style.attrId
        case StyleWrite.AsGiven  => forElement
        // The parts that the update carries over are old parts, thus the update does not write them.
        case StyleWrite.Replace | StyleWrite.Remove =>
          AttributeUpdates(forElement.statuses -- StyleSubAttributes.subAttributeIds)
      // A fill color of the statements is not a value that the update writes.
      val written = AttributesOps.writtenFillColor(elementUpdates, attrs, newFill)
      val removesFillColor = forElement.statuses.get(FillColor.attrId).contains(AttrStatus.Missing)
      val hasBaseFillColor = joinedFillColor.isDefined || (removesFillColor && base.contains(FillColor.attrId))
      val withBase =
        AttributesOps.withBase(elementUpdates, base, wholeStyle = styleWrite == StyleWrite.Remove, colorHasFill = id.isNodeId)
      def withNeededFill(member: GroupMemberId, result: Attributes): Attributes =
        val keepsFill = !newFill && elements.ownFillColor(member).isDefined
        AttributesOps.normalizeGroupFill(result, written, keepsFill, elements.isFilledWith(member, result))
      val write: Attributes => Attributes = id match
        case _: ArrowId =>
          a =>
            val applied = withBase.applyTo(a)
            if newStyle then AttributesOps.withLoadedStyle(applied) else applied
        case n: NodeId =>
          a =>
            val applied = withBase.applyTo(a)
            val result  = if newStyle then AttributesOps.withLoadedStyle(applied) else applied
            // With no `kind` in `result`, a `kind` in `attrs` is a kind that the update removes.
            val losesKind = attrs.contains(Notation.KindAttribute)
            if result.contains(Notation.KindAttribute) then withNeededFill(n, result)
            else if (newFill || losesKind || hasBaseFillColor) && written.isEmpty then AttributesOps.withoutUnusedFillColor(result, elements.defaultNodeAttributes)
            else AttributesOps.normalizeFill(result)
        case g: GroupId =>
          a =>
            val applied = withBase.applyTo(a)
            withNeededFill(g, if newStyle then AttributesOps.withLoadedGroupStyle(applied) else applied)
      val afterWrite =
        if losesParts then
          val parts = StyleSubAttributes.subAttributeIds
          write(attrs -- (if fromMermaid then parts - CornerStyle.attrId else parts))
        else
          val result     = write(attrs)
          val wholeStyle = newRole && Notation.hasStyle(elementUpdates.applyTo(Attributes.empty))
          notation match
            case Some(n) if !wholeStyle && !Notation.hasStyle(attrs) && Notation.hasStyle(result) =>
              write(attrs ++ n.lookStyleOf(id, result))
            case _ => result
      val ownStyle = AttributesOps.withStyleOverBase(attrs, afterWrite, base)
      // The update of a panel carries over the old CSS text, thus the declarations go away after the write.
      AttributesOps.withoutCssOf(id, forElement, ownValues, ownStyle)

    val updatedArrows = arrows.view
      .filterKeys(classified.arrows)
      .map: (id, a) =>
        id -> AttributesOps.writePortRows(a.modify(_.attributes).using(updated(id, _)), selectionAttrs, elements.baseOf(id))
      .toMap

    val updatedClusters = groups.view
      .filterKeys(classified.groups)
      .map((id, g) => id -> g.modifyAttrs.using(updated(id, _)))
      .toMap

    val updatedNodes = classified.nodes.foldLeft(nodes): (nodes, id) =>
      nodes.updated(id, nodes.getOrElse(id, nodeNoDefaults(id)).modifyAttrs.using(updated(id, _)))

    modifyElements.using(
      _.copy(
        arrows = arrows ++ updatedArrows,
        nodes = updatedNodes,
        groups = groups ++ updatedClusters
      )
    )

  /** True when the element `elementId` of this graph, with the attributes `attrs`, is a node or a group of a Mermaid text.
    * The corner part of such a node is its shape, for example `a(x)`, and not its style. One of these signs is
    * sufficient:
    *
    *   - The `style` holds CSS declarations.
    *   - The graph comes from a Mermaid text (see [[isMermaidGraph]]).
    */
  private def isFromMermaid(elementId: ElementId, attrs: Attributes): Boolean =
    !elementId.isArrowId && (attrs.get(Style).exists(AttributesOps.isCss) || isMermaidGraph)

  /** True when this graph comes from a Mermaid text. No attribute tells the format of the text. Thus the sign is the id
    * that the Mermaid reader gives to the graph, with no `_gvid` on a node or a group. The load of a DOT text gives a
    * `_gvid` to each element, also when the graph has the name `mermaid`.
    */
  private[graph] lazy val isMermaidGraph: Boolean =
    id == MermaidGraphId &&
      !(nodes.valuesIterator ++ groups.valuesIterator).exists(_.attributes.contains(GvId.attrId))

  def getAttributesById(id: ElementId): Attributes =
    id match
      case id: ArrowId => arrows.get(id).fold(Attributes.empty)(_.attributes)
      case id: GroupId => groups.get(id).fold(Attributes.empty)(_.attributes)
      case id: NodeId  => nodes.get(id).fold(Attributes.empty)(_.attributes)

  /** The values of the elements `elementIds`, as the panels read them (see [[AttributesOps.elementAttributesUpdates]]).
    *
    * Each key that an element has gets one status:
    *   - `Single` when each element has the key with the same value.
    *   - `Multiple` when two elements have different values, or when some elements do not have the key.
    *
    * A panel write gives all these values back to `updateAttributes`. A `Single` value goes to each element, and a
    * `Multiple` value keeps the value of each element. Thus a value that only some elements have does not go to the
    * other elements. The values of each element come from [[rowValues]], thus they include the values of the CSS of a
    * Mermaid text. `updateAttributes` does not write a carried value of the CSS to the element.
    */
  def getAttributesUpdatesById(elementIds: ElementIds): AttributeUpdates =
    val selected = rowValues(elementIds)
    AttributeUpdates(
      selected
        .flatMap(_.values.keys)
        .distinct
        .map: attrId =>
          val status: AttrValueWithStatus = selected.map(_.get(attrId)).distinct match
            case Seq(Some(v)) => Single(v)
            case _            => Multiple
          attrId -> status
        .toMap
    )

  /** The values that the rows of each element of `elementIds` read. A row shows the own value of the element
    * ([[ownRowValues]]). With no own value, it shows the value that the CSS of a Mermaid text gives (see
    * [[MermaidCssRows]]). The CSS is the style line of the element, its classes, `classDef default` and `linkStyle
    * default`.
    */
  def rowValues(elementIds: ElementIds): Seq[Attributes] =
    val mermaidStyleIndex = AttributesOps.MermaidStyleIndex.fromGraphAttributes(elements.graphAttributes)
    elementIds.ids.toSeq.map: elementId =>
      AttributesOps.withMermaidEffectiveAttrs(elementId, ownRowValues(elementId), mermaidStyleIndex)

  /** The source of the value of each row of the elements `elementIds` (ADR 0007). It is one definition for the DOT and the
    * Mermaid texts. The rows are those of [[rowValues]], and the rows where an own empty value stops a default statement.
    *
    * An element has an own value only where it is different from the values of the default statements. Thus an own value
    * that is equal to them counts as a value of the statement.
    */
  def rowSources(elementIds: ElementIds): RowSources =
    val mermaidStyleIndex = AttributesOps.MermaidStyleIndex.fromGraphAttributes(elements.graphAttributes)
    val sources =
      elementIds.ids.toVector.flatMap(rowSourcesOf(_, mermaidStyleIndex)).groupMap(_._1)(_._2).view.mapValues(_.toSet).toMap
    withNotes(sources)

  /** The sources `sources` of the rows, with the notes for a person. The groups of this graph give the names. */
  def withNotes(sources: Map[AttributeId, Set[ValueSource]]): RowSources =
    RowSources(sources, sources.flatMap((row, found) => sourceNote(found).map(row -> _)))

  /** The index of the default statement that gives the element `id` its value of the row `key`, in the statements of the same
    * kind and the same scope. The order is the order of the text.
    */
  def defaultIndexOf(id: ElementId, key: AttributeId): Option[Int] =
    elements.statementOf(id, key).map: found =>
      val ofScope = elements.sourceDefaults.statements.valuesIterator.filter(s => s.scope == found.scope && s.target == found.target)
      ofScope.indexWhere(_ eq found)

  /** The number of elements that the `index`-th `target` statement of `scope` reaches. */
  def countReached(scope: Option[GroupId], target: DefaultTarget, index: Int): Int =
    val ids = elements.sourceDefaults.statements.iterator.collect { case (id, s) if s.scope == scope && s.target == target => id }
    ids.drop(index).nextOption().fold(0): statement =>
      target match
        case DefaultTarget.Node => elements.nodes.keysIterator.count(elements.reaching(_).contains(statement))
        case DefaultTarget.Edge => elements.arrows.keysIterator.count(elements.reaching(_).contains(statement))

  private def rowSourcesOf(id: ElementId, mermaidStyleIndex: AttributesOps.MermaidStyleIndex): Vector[(AttributeId, ValueSource)] =
    val own         = ownRowValues(id)
    val fromElement = AttributesOps.withMermaidEffectiveAttrs(id, own, AttributesOps.MermaidStyleIndex.empty)
    val fromClass   = AttributesOps.withMermaidEffectiveAttrs(id, own, mermaidStyleIndex).values.keySet -- fromElement.values.keySet
    val base        = baseRowValues(id)
    val ofValues = fromElement.values.toVector.map: (key, value) =>
      key -> (base.get(key) match
        case Some(default) if SourceDefaults.isSameValue(key, default, value) =>
          elements.statementOf(id, key).fold(ValueSource.Own(overStatement = false))(s => ValueSource.Statement(s.target, s.scope))
        case default => ValueSource.Own(overStatement = default.isDefined))
    // The Fill row also gives the fill part of the statements (see `withBase`).
    val fillRow = Option.when(id.isNodeId && base.contains(FillStyle.attrId))(FillColor.attrId)
    val stopped = (base.values.keySet ++ fillRow).toVector.filter(key => !fromElement.contains(key) && resetChanges(id, key))
    ofValues ++ stopped.map(_ -> ValueSource.Own(overStatement = true)) ++ fromClass.map(_ -> ValueSource.MermaidClass)

  /** True when a reset of the row `key` changes the element `id`, which has no value for the row now. The statements can
    * give a fill color to a node with no fill. The node does not use it, thus the reset changes nothing.
    */
  private def resetChanges(id: ElementId, key: AttributeId): Boolean =
    val attrs = getAttributesById(id)
    val after = AttributesOps.afterReset(id, attrs, elements.baseOf(id), key)
    val used  = if AttributesOps.isUnusedFillColor(id, after) then after - FillColor.attrId else after
    key.value == Style.attrId.value || (used.values.keySet ++ attrs.values.keySet).exists(k => used.get(k) != attrs.get(k))

  /** The values of the default statements for the element `id`, in the form of [[ownRowValues]]. */
  private def baseRowValues(id: ElementId): Attributes =
    val base = elements.baseOf(id)
    id match
      case arrowId: ArrowId if base.values.nonEmpty =>
        arrows.get(arrowId).fold(base)(a => AttributesOps.arrowRows(a.copy(attributes = base, sourcePort = None, targetPort = None)))
      case _ => base

  /** The note of a row with the sources `found`. None when a source is not a default statement: the row then has a reset
    * button, or the value comes from a Mermaid class.
    */
  private def sourceNote(found: Set[ValueSource]): Option[SourceNote] =
    val statements = found.collect { case s: ValueSource.Statement => s }
    def elementsOf(target: DefaultTarget) = target match
      case DefaultTarget.Node => "node"
      case DefaultTarget.Edge => "arrow"
    def scopeNames(scope: Option[GroupId]) = scope match
      case None => ("Diagram", "the diagram")
      case Some(id) =>
        val label = groups.get(id).map(g => LabelSummary.short(g.label)).filter(_.nonEmpty).getOrElse(id.value)
        (label, s"the group $label")
    Option.when(statements.size == found.size)(statements.toList).collect:
      case List(one) =>
        val (name, inText) = scopeNames(one.scope)
        SourceNote(name, s"From the ${elementsOf(one.target)} defaults of $inText.")
      case first :: _ => SourceNote("different defaults", s"From different ${elementsOf(first.target)} defaults.")

  /** The attributes of the element `id` whose value comes from a default statement, with that statement. `written` are the
    * attributes of the element in the form of the DOT text (see [[ViewerGraphElements.combineStyleAttributes]]).
    */
  def inheritedOf(id: ElementId, written: Attributes): Map[AttributeId, DefaultStatement] =
    val base = elements.writtenBaseOf(id)
    written.values.iterator
      .filter((key, value) => base.get(key).exists(SourceDefaults.isSameValue(key, _, value)))
      .flatMap((key, _) => elements.statementOf(id, key).map(key -> _))
      .toMap

  /** The values of the element `id` that its rows read, with no value of a Mermaid class or style (see
    * [[rowValues]]). The values of an arrow include the compass points of its drawn ports (see
    * [[AttributesOps.readPortRows]]). The `style` of an arrow is the whole style text, because the Style row reads it (see
    * [[StyleSubAttributes.styleText]]). The values of a group, or of a node with a `kind`, have no `fillcolor` when the
    * drawing does not use it (see [[ViewerGraphElements.ownFillColor]]). A write of these values changes nothing.
    */
  def ownRowValues(id: ElementId): Attributes =
    id match
      case arrowId: ArrowId =>
        arrows.get(arrowId).fold(Attributes.empty)(AttributesOps.arrowRows)
      case member: GroupMemberId =>
        val attrs = getAttributesById(id)
        if elements.ownFillColor(member).isDefined then attrs else attrs - FillColor

  /** The attributes of the cell at `path` of the HTML-like table label of `node`, as the cell rows read them.
    *
    * The map has all the attributes of the cell, also an attribute with no row (`sides`, `href`). Thus a write of
    * the map keeps them. `None` when the label of `node` has no cell at `path`.
    */
  def cellAttributesUpdates(node: NodeId, path: HtmlLabelOps.Path): Option[AttributeUpdates] =
    cellIn(node, path).map: (_, cell) =>
      AttributeUpdates(cell.attrs.map((k, v) => AttributeId(k) -> Single(AttrValue(v))))

  /** The graph after a write of `updates` to the cell at `path` of the HTML-like table label of `node`.
    *
    *   - An empty value removes the attribute.
    *   - A new color on a cell with a border width of 0 also gives the border width 1. The engine draws no border
    *     with a width of 0, and a person who sets a color wants to see the border. Graphviz does the same.
    *   - A new port name moves the arrows of the old port to the new port. Else they attach to the whole node.
    *
    * `None` when the label of `node` has no cell at `path`.
    */
  def updateCellAttributes(node: NodeId, path: HtmlLabelOps.Path, updates: AttributeUpdates): Option[ViewerGraph] =
    cellIn(node, path).map: (tbl, cell) =>
      val old = cell.attrs
      val applied = updates
        .applyTo(Attributes(old.map((k, v) => AttributeId(k) -> AttrValue(v))))
        .values
        .map((k, v) => k.value -> v.toString)
        .filter((_, v) => v.nonEmpty)
      val newAttrs =
        if applied.get("color").exists(c => !old.get("color").contains(c)) &&
          HtmlLabelOps.effectiveCellBorder(tbl, applied) == 0
        then applied + ("border" -> "1")
        else applied
      val newTbl = newAttrs.keySet
        .union(old.keySet)
        .foldLeft(tbl): (acc, key) =>
          HtmlLabelOps.setCellAttr(acc, path, key, newAttrs.get(key))
      val withLabel = withHtmlLabel(node, HtmlLabelOps.printTable(newTbl))
      (old.get("port"), newAttrs.get("port")) match
        case (Some(before), after) if !after.contains(before) => withLabel.renamePort(node, before, after)
        case _                                                => withLabel

  /** The table of the HTML-like label of `node`, and its cell at `path`. */
  private def cellIn(node: NodeId, path: HtmlLabelOps.Path): Option[(HtmlTable, HtmlCell)] =
    for
      n    <- getNode(node)
      tbl  <- HtmlLabelOps.parseTable(n.label.toString)
      cell <- HtmlLabelOps.cellAt(tbl, path)
    yield (tbl, cell)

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
    * Each value goes back to the value of the `node [...]` or `edge [...]` statements of the DOT text (see
    * [[updateAttributes]]). An arrow keeps its structural ports. An element also keeps its `_gvid` and its name: they are
    * not values of the text, and the `_gvid` gives the place of the element in the text. The `key` of an arrow is its name
    * too (see [[HtmlLabels.arrowName]]): without it, Graphviz can read two arrows as one.
    *
    * @return
    *   Updated ViewerGraph with attributes reset (keeping only 'label')
    */
  def resetAttributes(selection: ElementIds): ViewerGraph =

    val keepAttributes = Set(Label.attrId.value, Cluster.attrId.value, GvId.attrId.value, Name.attrId.value)
    val notation       = Notation.of(this)

    selection.ids.foldLeft(this): (currentGraph, elementId) =>
      val currentAttrs = currentGraph.getAttributesById(elementId).toDotAttr
      // The element can have no value for a key of the statements, for example with `color=""`. With a style in the
      // statements, the whole style goes back, and not each part.
      val base     = currentGraph.elements.baseOf(elementId) - TailPort.attrId - HeadPort.attrId
      val baseKeys = base.values.keySet.map(_.value) ++ Option.when(Notation.hasStyle(base))(Style.attrId.value)
      if currentAttrs.isEmpty && baseKeys.isEmpty then
        // No attributes to remove
        currentGraph
      else
        val roleAttributes = notation.fold(Set.empty[String])(_.rulesFor(elementId).roleAttributes.map(_.value))
        val arrowName      = Option.when(elementId.isArrowId)(HtmlLabels.arrowName)
        // Get keys as Strings from toDotAttr, compare with Label.attrId.value
        val keysToRemove = currentAttrs.map(_.id).toSet ++ baseKeys -- keepAttributes -- roleAttributes -- arrowName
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

  /** `updates` with the value of `base` in place of each removal (ADR 0007). `base` holds the values that the default
    * statements of the DOT text give to the element (see [[ViewerGraphElements.baseOf]]). A removal of a value that `base`
    * does not have stays a removal.
    *
    * @param wholeStyle
    *   true when the update removes the whole style. The element then gets each style part of `base`.
    * @param colorHasFill
    *   true when a removal of the `fillcolor` also gives the fill part of `base`. This is so for a node: `fillcolor=none`
    *   removes the color and the fill, thus the removal gives back the two. An arrow uses its `fillcolor` with no fill
    *   part.
    */
  private def withBase(updates: AttributeUpdates, base: Attributes, wholeStyle: Boolean, colorHasFill: Boolean): AttributeUpdates =
    if base.values.isEmpty then updates
    else
      val restored = updates.statuses.map: (key, status) =>
        key -> (if status == AttrStatus.Missing then base.get(key).fold(status)(Single(_)) else status)
      val parts =
        if wholeStyle then base.values.filter((key, _) => StyleSubAttributes.subAttributeIds(key)).map((key, value) => key -> Single(value))
        else Map.empty
      val fill =
        if colorHasFill && updates.statuses.get(FillColor.attrId).contains(AttrStatus.Missing) && !updates.statuses.contains(FillStyle.attrId) then
          base.values.filter((key, _) => key.value == FillStyle.attrId.value).map((key, value) => key -> Single(value))
        else Map.empty
      AttributeUpdates(restored ++ parts ++ fill)

  /** `after`, the values of an element after a write, with a solid border when the write removed the last style part of
    * `before` and `base` has a style. With no style in the text, the element gets the style of the statements.
    */
  private def withStyleOverBase(before: Attributes, after: Attributes, base: Attributes): Attributes =
    if Notation.hasStyle(before) && !Notation.hasStyle(after) && Notation.hasStyle(base) then
      after + (BorderStyle.attrId -> AttrValue(BorderStyle.default.toString))
    else after

  /** The values `source` of the element `id` after a reset of the row `key`, as [[updateAttributes]] writes them. The
    * rows of a panel use this to show the look that the element has after the reset (`Notation.lookValues`).
    */
  private[viewer] def afterReset(id: ElementId, source: Attributes, base: Attributes, key: AttributeId): Attributes =
    val removal = withBase(AttributeUpdates.remove(Set(key)), base, wholeStyle = false, colorHasFill = id.isNodeId)
    withStyleOverBase(source, removal.applyTo(source), base)

  /** True when `id` is a node with no `kind` and no fill. The load removes the `fillcolor` of such a node, also a color of
    * the statements, because the node does not use it (see [[StyleSubAttributes.removeIncorrectCombos]]).
    */
  private def hasNoFill(id: ElementId, attrs: Attributes): Boolean =
    !attrs.contains(FillColor.attrId) && isUnusedFillColor(id, attrs)

  /** True when `id` is a node with no `kind` and no fill: Graphviz then ignores its fill color. */
  private def isUnusedFillColor(id: ElementId, attrs: Attributes): Boolean =
    id.isNodeId && !attrs.contains(Notation.KindAttribute) && !StyleSubAttributes.fillsNode(attrs)

  /** `attrs` of a node with no `kind`, with the fill part that agrees with `fillcolor`. A panel write carries over all the
    * values of the selection (see [[elementAttributesUpdates]]). Thus each write of such a node with a `fillcolor` comes
    * here with it. A new style, the removal of the style, a new role, or the removal of the `kind` comes here only when
    * the write gives a `fillcolor` too (see [[withoutUnusedFillColor]]). For a group, or for a node with a `kind`, see
    * [[normalizeGroupFill]].
    *
    *   - `fillcolor="none"` removes the color and sets the fill part to false.
    *   - An other `fillcolor` sets the fill part to true.
    *   - An element with `radial`, `striped` or `wedged` in its `style` attribute does not change (see
    *     [[StyleSubAttributes.hasFillTokenWithoutPart]]). Graphviz fills it with the `fillcolor` and with no `filled`
    *     token, so the style text stays as the user wrote it. `fillcolor="none"` also stays: with it, Graphviz draws no
    *     fill. With no `fillcolor`, Graphviz fills the element with a default color.
    */
  private[graph] def normalizeFill(attrs: Attributes): Attributes =
    val fc = attrs.get(FillColor)
    if StyleSubAttributes.hasFillTokenWithoutPart(attrs) then attrs
    else fc match
      // fillcolor="none" means "no fill": drop the color as well as marking the fill
      // style false. Leaving fillcolor="none" behind would be a fillcolor-without-filled
      // combo, which the DOT export invariant (ViewerGraphElements.combineNodeAttributes)
      // forbids and asserts on — so exporting a node whose fill was cleared would crash.
      case Some(v) if v.toString == FillColor.none => (attrs - FillColor) + (FillStyle.attrId -> AttrValue(false.toString))
      case Some(_)                                 => attrs + (FillStyle.attrId -> AttrValue(true.toString))
      case None                                    => attrs

  /** The `fillcolor` that `updates` write to a node or a group with the attributes `before`, or None. A value that is
    * equal to the old one is not a write in two cases. It is `none`, or the update decides the fill (`newFill`): it gives
    * a new style, removes the style, or gives a new role. The panel only carried it over then (see
    * [[elementAttributesUpdates]]). In the other cases, an equal value is a choice of the person: the panel does not show
    * a `fillcolor` that the drawing does not use, thus it does not carry it over (see
    * [[ViewerGraphElements.ownFillColor]]).
    */
  private def writtenFillColor(updates: AttributeUpdates, before: Attributes, newFill: Boolean): Option[AttrValue] =
    updates.statuses.get(FillColor.attrId).collect:
      case Single(v) if !(before.get(FillColor).contains(v) && (newFill || v.toString == FillColor.none)) => v

  /** `attrs` of a group, or of a node with a `kind`, with the fill part that a write needs. A `fillcolor` alone does not
    * fill such an element (see [[ViewerGraphElements.isFilledWith]]). Thus a write of an other attribute does not fill an
    * element that does not use its color.
    *
    *   - `written` is `none`: the color goes away, and the fill part becomes false, as for a node with no `kind` (see
    *     [[normalizeFill]]).
    *   - The element has a color, and `written` or `keepsFill` asks for a fill: the element gets the fill part, but only
    *     when `isFilled` is false. Thus a new color does not replace the style of the look or an inherited style.
    *
    * @param attrs
    *   the attributes after the write
    * @param written
    *   the `fillcolor` that the write gives (see [[writtenFillColor]])
    * @param keepsFill
    *   true when the drawing used the `fillcolor` of the element before the write. It is false when the write gives a new
    *   style, removes the style, or gives a new role
    * @param isFilled
    *   true when the drawing fills the element with the attributes `attrs` (see [[ViewerGraphElements.isFilledWith]])
    */
  private def normalizeGroupFill(
      attrs:     Attributes,
      written:   Option[AttrValue],
      keepsFill: Boolean,
      isFilled:  Boolean
  ): Attributes =
    def isNone(color: AttrValue): Boolean = color.toString == FillColor.none
    if written.exists(isNone) && !StyleSubAttributes.hasFillTokenWithoutPart(attrs) then
      (attrs - FillColor) + (FillStyle.attrId -> AttrValue(false.toString))
    else if !isFilled && attrs.get(FillColor).exists(!isNone(_)) && (written.isDefined || keepsFill) then
      attrs + (FillStyle.attrId -> AttrValue(true.toString))
    else attrs

  /** The write of the Tail Port and Head Port rows (`tailport`, `headport`) of the toolbar on `arrow`.
    *
    * A row value is a compass point. The write keeps the cell of the drawn port and puts the new compass point on it:
    * `n` on an end at the cell `f1` gives `f1:n`. A value with a cell (`f2:s`) replaces the whole port. The removal of
    * the value removes only the compass point and keeps the cell. The write changes only the attribute, thus the
    * arrow keeps its `id` (see `Arrow.withDrawnSourcePort`). A `Multiple` status changes nothing.
    *
    * When `base`, the values of the `edge [...]` statements, has the port, the removal gives this port. An arrow end at a
    * cell keeps its cell, and it gets the compass point.
    */
  private[graph] def writePortRows(arrow: Arrow, updates: AttributeUpdates, base: Attributes): Arrow =
    def newPort(key: AttributeId, drawn: ArrowPort): Option[ArrowPort] = updates.statuses.get(key).flatMap: status =>
      status match
        case Single(v) =>
          val written = ArrowPort.parse(v.toString)
          Some(if written.cell.isDefined then written else drawn.copy(compass = written.compass))
        case AttrStatus.Missing =>
          val ofBase = base.get(key).fold(ArrowPort.none)(v => ArrowPort.parse(v.toString))
          Some(if drawn.cell.isDefined then drawn.copy(compass = ofBase.compass) else ofBase)
        case Multiple => None
    val tail = newPort(TailPort.attrId, arrow.drawnSourceArrowPort)
    val withTail = tail.fold(arrow)(arrow.withDrawnSourcePort)
    val head = newPort(HeadPort.attrId, withTail.drawnTargetArrowPort)
    head.fold(withTail)(withTail.withDrawnTargetPort)

  /** The attributes of `arrow` as the toolbar rows read them. The Tail Port and Head Port rows show the compass point
    * of the drawn port, and no value when the drawn port has no compass point.
    */
  private[graph] def readPortRows(arrow: Arrow): Attributes =
    def withCompass(attrs: Attributes, key: AttributeId, port: ArrowPort): Attributes =
      port.compass.fold(attrs - key)(c => attrs + (key -> AttrValue(c)))
    withCompass(withCompass(arrow.attributes, TailPort.attrId, arrow.drawnSourceArrowPort), HeadPort.attrId, arrow.drawnTargetArrowPort)

  /** The values of `arrow` that its rows read: the compass points of its drawn ports (see [[readPortRows]]) and the whole
    * style text (see [[StyleSubAttributes.styleText]]).
    */
  private[graph] def arrowRows(arrow: Arrow): Attributes =
    val attrs = readPortRows(arrow)
    StyleSubAttributes.styleText(attrs).fold(attrs)(text => attrs + (Style.attrId -> AttrValue(text)))

  /** What a write does to the `style` attribute of an element (see [[styleWrite]]). */
  private enum StyleWrite derives CanEqual:
    /** The update gives no `style`, or only a value that it carries over. The style stays. */
    case NoChange

    /** The `style` attribute gets the value of the update, or it goes away with a removal. The parts stay. */
    case AsGiven

    /** A new DOT style replaces the whole style: the `style` attribute and the parts. A Mermaid node or group keeps its
      * corner part, but a corner in the new style wins.
      */
    case Replace

    /** The `style` attribute and the parts go away. */
    case Remove

  /** What `updates` do to the `style` attribute of the element `id` with the attributes `attrs`.
    *
    * The printer writes the parts in place of the `style` attribute. Thus an old part hides a new style in a save, and
    * the canvas and the saved text do not agree. So a new style replaces the parts too. The corner part of a Mermaid
    * element is the only exception.
    *
    *   - A panel write carries over all the values of the selection (see [[elementAttributesUpdates]]). A carried value is
    *     not a change (see [[carriesStyle]]). A `Multiple` value keeps the value of each element, and it is not a change
    *     either.
    *   - A change of a part (for example the Fill row of a node) keeps the other parts, thus it wins over a `style` in the
    *     same update.
    *   - A Mermaid `style` holds CSS declarations (`fill:#f9f`), not a DOT style. It does not replace the parts, because
    *     a Mermaid node keeps its rounded shape in the corner part.
    *   - The removal of the `style` removes the whole style, thus also the parts. The removal of the `style` of a Mermaid
    *     node or group removes only the CSS declarations, for the same reason as above. When such an element has no `style`
    *     attribute, the removal changes nothing.
    *
    * @param fromMermaid
    *   true for a node or a group of a Mermaid text (see [[AttributesOps.isFromMermaid]])
    */
  private def styleWrite(id: ElementId, updates: AttributeUpdates, attrs: Attributes, fromMermaid: Boolean): StyleWrite =
    val changesPart = StyleSubAttributes.subAttributeIds.exists: partId =>
      updates.statuses.get(partId).exists:
        case Single(v) => !attrs.get(partId).contains(v)
        case _         => false
    updates.statuses.get(Style.attrId) match
      case None | Some(Multiple) => StyleWrite.NoChange
      case Some(AttrStatus.Missing) =>
        if changesPart || fromMermaid then StyleWrite.AsGiven else StyleWrite.Remove
      case Some(Single(style)) =>
        if carriesStyle(id, style, updates, attrs) then StyleWrite.NoChange
        else if changesPart || isCss(style) then StyleWrite.AsGiven
        else StyleWrite.Replace

  /** True when the `style` attribute `style` holds CSS declarations (`fill:#f9f`), as in a Mermaid text, and not a DOT
    * style.
    */
  private def isCss(style: AttrValue): Boolean = style.toString.contains(":")

  /** True when the `style` of `updates` is the value that the panel read for the element `id`, thus not a new style.
    *
    *   - For an arrow, it is the whole style text (see [[ownRowValues]]).
    *   - For a node or a group, it is the `style` attribute. That attribute holds only the tokens with no part, for example
    *     `radial` of `radial,dashed`. A panel write carries over the parts too. An update that does not give the parts of
    *     the element is a direct write, for example `gx set a style=radial`. It gives the whole style.
    */
  private def carriesStyle(id: ElementId, style: AttrValue, updates: AttributeUpdates, attrs: Attributes): Boolean =
    id match
      case _: ArrowId => StyleSubAttributes.styleText(attrs).contains(style.toString)
      case _: GroupMemberId =>
        val parts = attrs.values.keySet.filter(StyleSubAttributes.subAttributeIds)
        attrs.get(Style).contains(style) && parts.forall(updates.statuses.contains)

  /** True when `updates` change the value of one of `attrIds` in `attrs`, or remove it. A panel write carries over all
    * the values of the selection (see [[elementAttributesUpdates]]), so an equal value is not a change.
    */
  private def changesValue(updates: AttributeUpdates, attrs: Attributes, attrIds: Set[AttributeId]): Boolean =
    val after = updates.applyTo(attrs)
    attrIds.exists(id => after.get(id) != attrs.get(id))

  /** `attrs` with the raw `style` attribute changed as the load changes it: the parts, and the tokens with no part (see
    * [[StyleSubAttributes.expandStyle]]). Thus the element has only one form of a style after a write. A later write of a
    * part, or of a `fillcolor`, then keeps each token. The Style row of an arrow reads the same value before and after
    * the next load.
    *
    * An empty `style` is a reset. When the element has no other part, it gives the default border, `solid`, because the
    * structure JSON has no empty `style`. With no part, the element gets a style again: from its look, from a `node [...]`
    * or an `edge [...]` statement, or from the parent of a group. A Mermaid node with round corners has a part, so it gets
    * no `solid`. For a group, use [[withLoadedGroupStyle]].
    */
  private def withLoadedStyle(attrs: Attributes): Attributes =
    val loaded = attrs.get(Style).fold(attrs)(style => StyleSubAttributes.expandStyle(attrs, style.toString))
    if Notation.hasStyle(loaded) then loaded else loaded + (BorderStyle.attrId -> AttrValue(BorderStyle.default.toString))

  /** As [[withLoadedStyle]], for a group, but a raw `style=solid` stays. It tells `DotPatches` that the edit wrote the
    * value, so the patch writes a `solid` that changes nothing. A later write loses no value, because `solid` is the
    * default.
    */
  private def withLoadedGroupStyle(attrs: Attributes): Attributes =
    if attrs.get(Style).exists(_.toString == BorderStyle.default.toString) then attrs else withLoadedStyle(attrs)

  /** The values of a new element: the values `base` of the default statements of its scope, and its own values `own` over
    * them (ADR 0007, decision 4). Plain Graphviz gives the same values to a new statement at the end of the scope. Thus an
    * own style replaces the whole style of the statements, and a node with no fill has no fill color.
    */
  private[graph] def newValues(base: Attributes, own: Attributes, isNode: Boolean): Attributes =
    if base.values.isEmpty then own
    else
      val kept   = if Notation.hasStyle(own) then base -- StyleSubAttributes.subAttributeIds - Style.attrId else base
      val joined = kept ++ own
      val loaded = joined.get(Style).fold(joined)(style => StyleSubAttributes.expandStyle(joined, style.toString))
      if isNode && !loaded.contains(Notation.KindAttribute) then
        StyleSubAttributes.removeIncorrectCombos(loaded, StyleSubAttributes.fromExpandedScope(loaded))
      else loaded

  /** `attrs` of a node with no fill color when the node has no fill. A new style or the removal of the style can remove the
    * `filled` part. A removal of the `kind` can remove the look that fills. A node with a `kind` can also have an
    * unused color before the write. Graphviz then ignores the color, the load removes it (see
    * [[StyleSubAttributes.removeIncorrectCombos]]), and the printer requires this. With a style that fills,
    * `fillcolor=none` stays, because Graphviz then draws no fill. An arrow keeps its `fillcolor` with each style.
    *
    * A node with no style gets the style of `defaults`, the default attributes of the nodes in the model. When that style
    * fills, the node uses its color, thus the color stays. The rule for that fill is the rule of the printer (see
    * [[ViewerGraphElements.combineStyleAttributes]]), because the printer accepts no other fill color.
    */
  private def withoutUnusedFillColor(attrs: Attributes, defaults: Attributes): Attributes =
    val defaultsFill =
      StyleSubAttributes.fromExpandedAttributes(defaults).fill.is(true) || StyleSubAttributes.hasFillTokenWithoutPart(defaults)
    if !Notation.hasStyle(attrs) && defaultsFill then attrs
    else StyleSubAttributes.removeIncorrectCombos(attrs, StyleSubAttributes.fromExpandedScope(attrs))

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

  /** `attrs`, and the values of the CSS for the rows with no value in `attrs` (see [[mermaidCssValues]]). */
  private[graph] def withMermaidEffectiveAttrs(
      elementId:         ElementId,
      attrs:             Attributes,
      mermaidStyleIndex: MermaidStyleIndex
  ): Attributes =
    attrs ++ mermaidCssValues(elementId, attrs, mermaidStyleIndex)

  /** The values that the CSS of a Mermaid text gives to the rows of the element `elementId`, for each row with no value in
    * `attrs`. The table [[MermaidCssRows]] gives the row of each declaration. When no declaration gives a font color, the
    * `fill` of the text styles of a class gives it.
    */
  private def mermaidCssValues(
      elementId:         ElementId,
      attrs:             Attributes,
      mermaidStyleIndex: MermaidStyleIndex
  ): Map[AttributeId, AttrValue] =
    val (styles, textStyles) = elementId match
      case _: ArrowId       => (mermaidStyleIndex.defaultEdgeStyles ++ cssOf(attrs, MermaidEdgeStyleAttr), VectorMap.empty[String, String])
      case _: GroupMemberId => resolveMermaidClassAndInlineStyles(attrs, mermaidStyleIndex)
    val fromText = textStyles.get("fill").map(color => FontColor.attrId -> AttrValue(color)).toMap
    (fromText ++ MermaidCssRows.values(MermaidCssRows.of(elementId), styles)) -- attrs.values.keySet

  /** The CSS declarations of the attribute `key` of `attrs`. */
  private def cssOf(attrs: Attributes, key: AttributeId): VectorMap[String, String] =
    MermaidStyleDeclarations.parse(attrs.get(key).fold("")(_.toString))

  /** `updates` for the element `id`, with no value that the CSS of a Mermaid text already gives to a row. A panel write
    * carries over all the values that the rows read (see [[elementAttributesUpdates]]). Such a value is not a change, and
    * the element must not get it as its own value.
    *
    * An update that gives other classes to the element is not a panel write, for example the write of a copy. The classes
    * then give other values, thus the update stays as it is.
    *
    * @param ownValues
    *   the own values of the rows (see [[ownRowValues]])
    */
  private def withoutCarriedCss(
      id:                ElementId,
      updates:           AttributeUpdates,
      ownValues:         Attributes,
      mermaidStyleIndex: MermaidStyleIndex
  ): AttributeUpdates =
    if changesValue(updates, ownValues, Set(MermaidClassAttr)) then updates
    else
      val fromCss = mermaidCssValues(id, ownValues, mermaidStyleIndex)
      AttributeUpdates(updates.statuses.filterNot((key, status) => fromCss.get(key).exists(value => status == Single(value))))

  /** `attrs`, the attributes of the element `id` after the write of `updates`, with no CSS declaration of a row that
    * `updates` change. A row changes with its removal, or with a value that is not its own value (`ownValues`). Thus a new
    * value takes the place of the declaration, and a removal shows the value of the class again.
    *
    * The dash row of a link reads the attribute `style`. A direct write can also give CSS to this attribute
    * (`stroke:#f00,stroke-dasharray:3 3`). Such a text is not a value of the dash row, thus it is not a change of that row,
    * and each declaration of the text stays. This rule is only for `style`. In an other attribute, a `:` can be a part of
    * the value, for example in the color list `fillcolor="red:blue"`.
    *
    * The declarations are in the style line of the element: the `style` attribute with CSS, and `mermaid_edgeStyle`. The
    * other declarations stay. An attribute with none of these declarations keeps its text. An attribute with no other
    * declaration goes away.
    */
  private def withoutCssOf(id: ElementId, updates: AttributeUpdates, ownValues: Attributes, attrs: Attributes): Attributes =
    def isCssText(row: MermaidCssRows.CssRow, value: AttrValue): Boolean =
      row.attribute.value == Style.attrId.value && isCss(value)
    val changed = MermaidCssRows.of(id).filter: row =>
      updates.statuses.get(row.attribute).exists:
        case Single(v)          => !ownValues.get(row.attribute).contains(v) && !isCssText(row, v)
        case AttrStatus.Missing => true
        case Multiple           => false
    val properties = changed.map(_.property)
    Vector(Style.attrId, MermaidEdgeStyleAttr).foldLeft(attrs): (acc, key) =>
      val css  = cssOf(acc, key)
      val kept = css -- properties
      if kept.size == css.size then acc
      else if kept.isEmpty then acc - key
      else acc + (key -> AttrValue(MermaidStyleDeclarations.print(kept)))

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
    val inlineStyleLayer   = cssOf(attrs, Style.attrId)

    val effectiveStyles =
      (defaultStyles +: classStyleLayers :+ inlineStyleLayer)
        .foldLeft(VectorMap.empty[String, String])(_ ++ _)

    val effectiveTextStyles =
      (defaultTextStyles +: classTextLayers)
        .foldLeft(VectorMap.empty[String, String])(_ ++ _)

    (effectiveStyles, effectiveTextStyles)
