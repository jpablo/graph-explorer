package org.jpablo.graphexplorer.viewer.components.attributes.views

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.{Card, CardTrigger, InputAttribute, InputElement, SectionHeader}
import org.jpablo.graphexplorer.viewer.components.attributes.rows.{AttributeRow, RowBuilder}
import org.jpablo.graphexplorer.viewer.components.attributes.views.toolbarViews.{arrowEndCellRow, xlabelRow}
import org.jpablo.graphexplorer.viewer.components.labelEditor.{DiagramLabelDrawing, NewLabelIds}
import org.jpablo.graphexplorer.viewer.formats.dot.LabelSyntax
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, *}
import org.jpablo.graphexplorer.viewer.graph.DefaultTarget
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementIds}
import org.jpablo.graphexplorer.viewer.settings.{Drawer, EngineRow, Kind}
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.state.mouseActions.ArrowEndpoint
import org.jpablo.graphexplorer.viewer.widgets.InputType.{checkbox, multiText, number, range}
import org.jpablo.graphexplorer.viewer.widgets.*

/** The attribute rows of each kind of focus: the diagram, a group, a node and an arrow (ADR 0005).
  *
  * There is one list for each kind, and each surface that shows the rows reads it. The selection toolbar lays the list
  * out in a row, with cards ([[AttributeRow.Card]]). The Diagram panel and the inspector lay it out in a column. A row
  * whose setting has no effect hides, on each surface.
  *
  * The lists name the settings of the registry (`Settings.diagram`, `node`, `arrow` and `group`). A test checks that
  * the two agree. A later step can give the rows of a kind from the schema of a notation.
  */
object KindRows:

  /** The rows of the focus of the kind `kind` on the elements `ids` (ids of the model). The rows of a selection of
    * several elements write to each of them. A table cell has no rows here yet.
    */
  def of(state: ViewerState, kind: Kind, ids: ElementIds): Seq[AttributeRow] =
    def builder =
      RowBuilder(state.elementAttributesUpdates(ids), state.elementContexts(ids), kind, state.notationLook(ids), state.rowSources(ids))
    kind match
      case Kind.Diagram => diagram(state)
      case Kind.Node    => node(state, builder)
      case Kind.Arrow   => arrow(state, builder, ids.ids.collect { case id: ArrowId => id }.toSet)
      case Kind.Group   => group(builder)
      case Kind.Cell    => Seq.empty

  /** The rows of a default statement of the kind `target`: the rows of a node or of an arrow, without the rows that one
    * element needs. These are the external label, the URL, and the places where an arrow attaches.
    */
  def defaults(state: ViewerState, builder: RowBuilder, target: DefaultTarget): Seq[AttributeRow] =
    val ofOneElement = Set(XLabel.attrId, URL.attrId)
    def shared(rows: Seq[AttributeRow]): Seq[AttributeRow] =
      rows.collect:
        case card: Card if card.id != arrowEndsCard                       => card.copy(rows = shared(card.rows))
        case row: InputAttribute if !ofOneElement.contains(row.attrId)    => row
        case row: (SectionHeader | InputElement)                          => row
    shared(target match
      case DefaultTarget.Node => node(state, builder)
      case DefaultTarget.Edge => arrow(state, builder, Set.empty)
    )

  /** The id of the card with the places where an arrow attaches. */
  private val arrowEndsCard = "arrow-port-attributes"

  /** The rows of the nodes of `builder`. The label is not a row: the person edits a label where it lives (a double
    * click, or Edit label).
    */
  def node(state: ViewerState, builder: RowBuilder): Seq[AttributeRow] =
    import builder.{row, rows}

    // Each row gets the effect of its setting on the selected nodes (ADR 0005): the shape family of each node, its
    // text, the engine and the mode. A row with no effect hides. A node with no label attribute still draws its name,
    // so it has text; only a label set to "" has none.

    // The shape palette (ADR 0005): the options come from the rules of the registry. A DOT source that Graphviz draws
    // offers each Graphviz shape. A Mermaid flowchart that Mermaid draws shows the Mermaid Shape row in place of this
    // row. The other pairs of a source language and a drawer offer only the shapes that Mermaid draws exactly. A shape
    // that is set but not offered stays in the source, and the trigger shows it.
    // A DOT source that Mermaid draws shows each offered shape as the Mermaid figure, and the value stays the DOT shape.
    val drawnByMermaid = builder.drawnBy(Drawer.Mermaid)
    val shapeRow = row(Shape, InputType.currentValueWithSelector(cardClass = Some("narrow-card")))
      .copy(options = builder.offered(Shape, shapesOptionsDrawnBy(drawnByMermaid)))

    val mermaidShapeRow =
      builder.mermaidShapeRow(InputType.currentValueWithSelector(cardClass = Some("narrow-card")), mermaidShapesOptions)

    val sidesRow = row(Sides, number(start = Some(3), end = Some(10), step = Some(1)))

    val borderRows = List(
      row(BorderStyle, InputType.menuWithExtra(3)).copy(options = borderStyleOptions),
      row(PenWidth, range(start = Some(0.1), end = Some(4), step = Some(0.25)))
    )

    val fontRows = List(
      // A menu, not a native <select>. A select opens a picker the browser owns, and
      // that picker takes focus out of this card -- which daisyUI keeps open only while
      // focus is inside it, so reaching for a font shut the card you were reaching from.
      row(FontName, InputType.dropdown),
      row(FontSize, range(start = Some(1), end = Some(100), step = Some(1)))
    )

    val extraRows = rows(
      InvisibleStyle -> checkbox,
      xlabelRow(state, row(XLabel, InputType.text)),
      sidesRow,
      Regular     -> checkbox,
      Orientation -> range(start = Some(0), end = Some(360), step = Some(1)),
      Peripheries -> number(start = Some(1), end = Some(10), step = Some(1)),
      FixedSize   -> checkbox,
      Width       -> range(start = Some(Width.min), end = Some(5), step = Some(.1)),
      Height      -> range(start = Some(Height.min), end = Some(5), step = Some(.1)),
      row(URL, InputType.text)
    )

    // Clustered by what the controls DO — geometry, then paint, then text — so the bar has
    // three landmarks instead of eight equally-weighted blocks. The separators come from the
    // section breaks; nothing else draws a rule.
    rows(
      SectionHeader("Shape"),
      shapeRow,
      mermaidShapeRow,
      // The Corner options have rules of their own: an ellipse draws the diagonals, but not the rounded corners.
      row(CornerStyle, InputType.dropdown).copy(options = builder.offered(CornerStyle, cornerStyleOptions)),
      SectionHeader("Paint"),
      row(FillColor, InputType.currentValueWithSelector())
        .copy(
          options = lightRows11 ++ colorOptions,
          missingRowOption = Some(missingColorHandler),
          triggerGlyph = Some(() => i(cls := "bi bi-paint-bucket"))
        ),
      row(Color, InputType.currentValueWithSelector()).copy(
        options = mediumRows11 ++ colorOptions,
        missingRowOption = Some(missingColorHandler),
        triggerGlyph = Some(() => i(cls := "bi bi-square"))
      ),
      Card("nodes-border-attributes", CardTrigger.Preview, borderRows),
      SectionHeader("Text"),
      row(NodeLabelLoc, InputType.dropdown).copy(options = nodeLabelVerticalAlignOptions),
      row(FontColor, InputType.currentValueWithSelector(MenuDirection.end)).copy(
        options = mediumRows11 ++ colorOptions,
        missingRowOption = Some(missingColorHandler),
        triggerGlyph = Some(() => span(cls := "gx-glyph-a", "A"))
      ),
      // The CARD hides with its rows (ADR 0005), as in the arrow bar.
      Card("nodes-font-attributes", CardTrigger.Preview, fontRows),
      // --- Advanced or extra attributes ---
      // "extra" named the mechanism rather than its contents, and was the only control in
      // the bar whose label told you nothing. An overflow glyph says the same thing in the
      // width of an icon.
      moreCard("extra-node-attributes", extraRows)
    )

  /** The rows of the arrows `arrowIds` of `builder`. */
  def arrow(state: ViewerState, builder: RowBuilder, arrowIds: Set[ArrowId]): Seq[AttributeRow] =
    import builder.{row, rows}

    // Each row gets the effect of its setting on the selected arrows (ADR 0005): the engine, the mode, the text and the
    // ends of each arrow. A row with no effect hides, and a card hides with its rows. Patchwork draws no arrows, so the
    // bar then shows no rows.
    // When Mermaid draws the diagram, the Style, Tail and Head options show what Mermaid draws (ADR 0005).
    val drawnByMermaid = builder.drawnBy(Drawer.Mermaid)

    // Three inline, the rest behind the overflow — the same shape as the node bar's
    // Style row. Showing all six inline pushed the row over the palette threshold, so
    // the identical attribute stacked full-width for an edge and sat on one line for a
    // node. See EdgeStyle.valuesWithLabel for which three come first.
    val borderRows = List(
      row(EdgeStyle, InputType.menuWithExtra(3)).copy(options = builder.offered(EdgeStyle, arrowStyleOptionsDrawnBy(drawnByMermaid))),
      row(PenWidth, range(start = Some(0.0), end = Some(10.0), step = Some(0.1)))
    )

    // A menu rather than a native <select>; see the node rows.
    val fontRows = List(
      row(FontName, InputType.dropdown),
      row(FontSize, range(start = Some(1), end = Some(100), step = Some(1)))
    )

    val extraRows = rows(
      Decorate -> checkbox,
      // Both moved out of the bar. A checkbox has to keep its words (a bare tick box
      // states nothing), so "Constraint" was carrying a label across the one surface
      // where width is scarcest, and a raw number spinner beside it said as little as
      // "Sides" would have on the node bar — which is why the node bar keeps its
      // checkboxes and numbers in here too.
      Constraint -> checkbox,
      // The other half of how an edge argues with the layout: Constraint decides
      // whether it gets a say in ranking at all, Weight how loudly. Whole numbers
      // because `dot` requires an integer here.
      Weight    -> InputType.number(start = Some(0), end = Some(100), step = Some(1)),
      ArrowSize -> InputType.number(start = Some(0), end = Some(5), step = Some(0.1)),
      xlabelRow(state, row(XLabel, InputType.text)),
      row(URL, InputType.text)
    )

    // Where each end attaches: the cell of a record or of an HTML table, and the side (the compass point). A cell row
    // has the effect of the side row of its end (ADR 0005). Menus, not native selects: these live in a card, and a
    // select's picker takes focus out of it.
    val endRows = Seq(
      arrowEndCellRow(state, arrowIds, ArrowEndpoint.source, builder.effectOf(TailPort)),
      row(TailPort, InputType.dropdown, label = Some("Tail side")),
      arrowEndCellRow(state, arrowIds, ArrowEndpoint.target, builder.effectOf(HeadPort)),
      row(HeadPort, InputType.dropdown, label = Some("Head side"))
    )

    // Same clustering as the node bar: paint, then the ends, then text.
    rows(
      SectionHeader("Paint"),
      row(Color, InputType.currentValueWithSelector())
        .copy(
          options = mediumRows11 ++ colorOptions,
          missingRowOption = Some(missingColorHandler),
          // The edge's stroke: a line glyph, where nodes use the outlined square.
          triggerGlyph = Some(() => i(cls := "bi bi-dash-lg"))
        ),
      Card("arrow-border-attributes", CardTrigger.Preview, borderRows),
      SectionHeader("Ends"),
      // Which ends are arrows at all, before which arrowheads they use.
      row(Dir, InputType.dropdown).copy(options = edgeDirOptions),
      // The options of the Style, Tail and Head rows have rules of their own (ADR 0005): Mermaid draws one end for each
      // mark of a link (`MermaidLinks`), and one stroke for each of its strokes.
      row(ArrowTail, InputType.currentValueWithSelector(cardClass = Some("narrow-card")))
        .copy(options = builder.offered(ArrowTail, arrowTypeOptionsDrawnBy(drawnByMermaid, atStart = true))),
      row(ArrowHead, InputType.currentValueWithSelector(cardClass = Some("narrow-card")))
        .copy(options = builder.offered(ArrowHead, arrowTypeOptionsDrawnBy(drawnByMermaid, atStart = false))),
      Card(arrowEndsCard, CardTrigger.Button(() => i(cls := "bi-bounding-box-circles", title := "Arrow ends")), endRows),
      // ---------- label stuff ------------
      // The Label row is not in the bar: labels are edited where they live (double-click, Edit label). The font rows
      // apply when the arrow has text (ADR 0005).
      SectionHeader("Text"),
      row(FontColor, InputType.currentValueWithSelector(MenuDirection.end)).copy(
        options = mediumRows11 ++ colorOptions,
        missingRowOption = Some(missingColorHandler),
        triggerGlyph = Some(() => span(cls := "gx-glyph-a", "A"))
      ),
      // The CARD hides with its contents. Hiding only the rows left an edge with no label
      // showing a font trigger that opened onto an empty card — it read as a control that
      // had broken rather than one that did not apply.
      Card("arrow-font-attributes", CardTrigger.Preview, fontRows),
      // --- Advanced or extra attributes ---
      moreCard("extra-arrow-attributes", extraRows)
    )

  /** The rows of the groups of `builder`. */
  def group(builder: RowBuilder): Seq[AttributeRow] =
    import builder.{row, rows}

    // Each row gets the effect of its setting on the selected groups (ADR 0005): the engine, the mode, whether the group
    // is a cluster (only a cluster has a box), and its title. A row with no effect hides, and a card hides with its
    // rows. sfdp, twopi and circo draw no group box, so the bar then shows no rows.

    // Three inline, like the node and arrow bars. Identical to `.length` while
    // BorderStyle has exactly three values, but it states the intent the other two
    // state, so a fourth style would not silently make this row a different shape.
    val borderRows = List(
      row(BorderStyle, InputType.menuWithExtra(3)).copy(options = borderStyleOptions),
      row(PenWidth, InputType.range(start = Some(0.0), end = Some(10.0), step = Some(0.1)))
    )

    // A menu rather than a native <select>; see the node rows.
    val fontRows = List(
      row(FontName, InputType.dropdown),
      row(FontSize, InputType.range(start = Some(1), end = Some(100), step = Some(1)))
    )

    // These three used to sit in the bar under a "Group" heading, and all three carry
    // words: two checkboxes, which cannot say anything without a label, and a select
    // reading "None". That is three captions across the surface where width is scarcest,
    // where the node and arrow bars carry none — their checkboxes, numbers and selects
    // all live behind the overflow glyph. This is the last bar that had no overflow.
    val extraRows = rows(
      InvisibleStyle -> checkbox,
      row(Cluster, checkbox),
      // A menu, not a native <select>: inside a card a select's picker takes focus
      // out of the card and closes it.
      Rank -> InputType.dropdown,
      row(URL, InputType.text)
    )

    // Same clustering as the node and arrow bars: shape, paint, text, then the group's
    // own structural switches.
    rows(
      SectionHeader("Shape"),
      row(CornerStyle, InputType.dropdown).copy(options = graphCornerStyleOptions),
      SectionHeader("Paint"),
      row(FillColor, InputType.currentValueWithSelector())
        .copy(
          options = lightRows11 ++ colorOptions,
          missingRowOption = Some(missingColorHandler),
          triggerGlyph = Some(() => i(cls := "bi bi-paint-bucket"))
        ),
      row(PenColor, InputType.currentValueWithSelector())
        .copy(
          options = mediumRows11 ++ colorOptions,
          missingRowOption = Some(missingColorHandler),
          triggerGlyph = Some(() => i(cls := "bi bi-square"))
        ),
      Card("group-border-attributes", CardTrigger.Preview, borderRows),
      // ---------- label stuff ------------
      // The title rows apply when the group box has a title (ADR 0005).
      SectionHeader("Text"),
      row(ClusterLabelLoc, InputType.dropdown).copy(options = clusterVerticalAlignmentOptions),
      row(LabelJust, InputType.dropdown).copy(options = horizontalAlignmentOptions),
      row(FontColor, InputType.currentValueWithSelector(MenuDirection.end)).copy(
        options = mediumRows11 ++ colorOptions,
        missingRowOption = Some(missingColorHandler),
        triggerGlyph = Some(() => span(cls := "gx-glyph-a", "A"))
      ),
      Card("group-font-attributes", CardTrigger.Preview, fontRows),
      // --- Advanced or extra attributes ---
      moreCard("extra-group-attributes", extraRows)
    )

  /** The rows of the root graph.
    *
    * The rows follow the drawer, not the source language (ADR 0005): the rows of Graphviz and the rows of Mermaid, for
    * a DOT source and for a Mermaid flowchart. Each row hides when the rule of the registry says that it has no effect.
    */
  def diagram(state: ViewerState): Seq[AttributeRow] =
    val builder = RowBuilder(state.diagramAttributesUpdates, state.diagramContexts, Kind.Diagram, state.diagramNotationLook)
    import builder.{row, rows}

    val directedVar = buildDirectedVar(state.graphType)

    val graphTypeRow =
      RowBuilder.inputRow(
        attr = GraphType -> checkbox,
        inputVar = directedVar,
        default = Signal.fromValue(true.toString),
        label = Some("Directed")
      ).copy(effect = builder.effectOf(GraphType))

    // The panel is too narrow for the label editor. The row shows the title as the canvas
    // draws it, and a click on it (or on the pencil) opens the title in the Edit Title dialog.
    val editTitle = () =>
      IconButtonTitled("bi-pencil", "Edit the title", cls := "gx-row-action")(state.editingTitleV.set(true))

    // The stored label of the diagram, with its form.
    val titleLabel: Signal[AttrValue] =
      RowBuilder.simpleInputVar(Label.attrId, state.diagramAttributesUpdates).signal.map(_.getOrElse(AttrValue.empty))

    val shownTitle = () =>
      button(
        typ        := "button",
        cls        := "gx-title-shown",
        title      := "Edit the title",
        aria.label := "The title; click to edit it",
        onClick --> (_ => state.editingTitleV.set(true)),
        child <-- titleLabel.map(_.toString.trim.isEmpty).distinct.map: empty =>
          if empty then span(cls := "gx-title-empty", "Add a title")
          // A group that is not in the graph gets the font of the graph (`LabelPreview.elementFont`).
          else DiagramLabelDrawing(state, titleLabel, state.drawnFullGraph.map(NewLabelIds.group))
      )

    val titleInput = multiText(state.currentFormat.map(LabelSyntax.title))
    val labelRow =
      row(Label, titleInput, onReset = Some(""), label = Some("Title"), placeholder = Some("Enter diagram title"))
        .copy(labelAction = Some(editTitle), customCell = Some(shownTitle))

    // "Layout" inside a section called LAYOUT says nothing; this row picks the engine.
    // The row also holds Manual, the control of the mode, so it hides only for a diagram with no graph (EngineRow).
    val engineRow = row(Layout, InputType.select, label = Some("Engine")).copy(effect = state.diagramContexts.map(EngineRow.effect))
    // The default of the Overlap row is not the same in each engine (ADR 0005). A value that gives the drawing of no
    // value is not a change: thus `true` is a change in fdp only.
    val drawer = state.diagramContexts.map(_.headOption.map(_.drawer)).distinct
    val overlapRow =
      row(Overlap, InputType.select, label = Some("Overlap")).copy(
        default = drawer.map(_.flatMap(Overlap.drawnDefault).fold("")(_.toString)),
        noValue = Some(drawer.map(_.fold("")(Overlap.noValueLabel)))
      )

    // Grouped by what you are trying to change, not by the order Graphviz lists its
    // attributes in. The sections are the panel's structure: keep new attributes inside
    // the group they belong to rather than appending them to the end.
    // Labels are the words a person would use, not Graphviz's. The attribute keeps its
    // identity; only the presentation changes, and every row's tooltip still names the
    // DOT attribute for anyone who came here knowing it.
    rows(
      SectionHeader("Title"),
      labelRow,
      // With no title, the two rows below hide (ADR 0005).
      row(RootGraphLabelLoc, InputType.menuWithExtra(4), label = Some("Position")).copy(options = clusterVerticalAlignmentOptions),
      row(LabelJust, InputType.menuWithExtra(4), label = Some("Align")).copy(options = horizontalAlignmentOptions),
      SectionHeader("Layout"),
      // "Manual" (ADR 0004), and the engines of Graphviz or "Automatic" (EngineRow).
      engineRow.copy(customCell = Some(() => EngineSelect.cell(state, engineRow))),
      row(Rankdir, InputType.menuWithExtra(4), label = Some("Direction")).copy(options = directionOptions),
      ColumnsRow(state),
      // Graphviz measures the two gaps and the margin in inches.
      row(RankSep, range(start = Some(0.02), end = Some(2.0), step = Some(0.05)), label = Some("Rank gap"), unit = Some("in")),
      row(NodeSep, range(start = Some(0.02), end = Some(2.0), step = Some(0.05)), label = Some("Node gap"), unit = Some("in")),
      // How neato, fdp, sfdp, twopi and circo move overlapping nodes apart (ADR 0005).
      // With no value, the row says what the engine does then: fdp removes the overlaps with a step of its own.
      overlapRow,
      row(Pad, range(start = Some(0.0), end = Some(1.0), step = Some(0.05)), label = Some("Margin"), unit = Some("in")),
      SectionHeader("Arrows"),
      // "Directed" describes the graph; the toggle draws arrowheads. Naming it after the
      // graph theory made you flip it twice to find out what it did.
      graphTypeRow.copy(label = "Arrowheads"),
      row(Splines, InputType.select, label = Some("Routing")),
      row(Concentrate, checkbox, label = Some("Merge parallel")),
      row(Fan, checkbox, label = Some("Fan out")),
      row(Crossings, InputType.select),
      // The options of the gaps show only when the crossings have gaps (ADR 0005).
      row(GapWidth, range(start = Some(GapWidth.min), end = Some(GapWidth.max), step = Some(0.5)), label = Some("Gap width"), unit = Some("pt")),
      row(GapOpacity, range(start = Some(0.0), end = Some(1.0), step = Some(0.05)), label = Some("Gap opacity")),
      row(GapGroups, checkbox, label = Some("Gap at groups"))
    ) ++ MermaidDiagramRows.text(builder) ++ rows(
      SectionHeader("Canvas"),
      row(BgColor, InputType.menuWithExtra(lightRows8.length, MenuDirection.end), label = Some("Background"))
        .copy(options = lightRows8 ++ colorOptions),
      MermaidDiagramRows.background(builder)
    )

  /** The card "More attributes": an overflow glyph in the toolbar, and the section "More" in a column. */
  private def moreCard(id: String, rows: Seq[AttributeRow]): Card =
    Card(id, CardTrigger.Button(() => i(cls := "bi-three-dots", title := "More attributes")), rows, title = Some("More"))
