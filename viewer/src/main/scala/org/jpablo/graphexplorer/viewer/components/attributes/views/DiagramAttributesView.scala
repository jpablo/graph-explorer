package org.jpablo.graphexplorer.viewer.components.attributes.views

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.{SectionHeader, toRawText}
import org.jpablo.graphexplorer.viewer.components.labelEditor.DiagramLabelDrawing
import org.jpablo.graphexplorer.viewer.graph.ViewerGraphElements
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, *}
import org.jpablo.graphexplorer.viewer.settings.{EngineRow, Kind}
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.widgets.{IconButtonTitled, InputType, MenuDirection}
import org.jpablo.graphexplorer.viewer.widgets.InputType.{checkbox, multiText, range}

/** Attributes for the root graph.
  *
  * The root graph is itself a group (cluster) but it has some specific attributes.
  *
  * The panel follows the drawer, not the source language (ADR 0005): it has the rows of Graphviz and the rows of
  * Mermaid, for a DOT source and for a Mermaid flowchart. Each row hides when the rule of the registry says that it
  * has no effect.
  */
def DiagramAttributesView(state: ViewerState) =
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

  val titleText: Signal[String] =
    toRawText(RowBuilder.simpleInputVar(Label.attrId, state.diagramAttributesUpdates), "").signal

  val shownTitle = () =>
    button(
      typ        := "button",
      cls        := "gx-title-shown",
      title      := "Edit the title",
      aria.label := "The title; click to edit it",
      onClick --> (_ => state.editingTitleV.set(true)),
      child <-- titleText.map(_.trim.isEmpty).distinct.map: empty =>
        if empty then span(cls := "gx-title-empty", "Add a title")
        else DiagramLabelDrawing(state, titleText, ViewerGraphElements.defaultRootId)
    )

  val labelRow =
    row(Label, multiText(), onReset = Some(""), label = Some("Title"), placeholder = Some("Enter diagram title"))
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

  div(
    idAttr := "diagram-attributes-view",
    div(cls := "attributes-title flex-none", h2("Diagram")),
    // Grouped by what you are trying to change, not by the order Graphviz lists its
    // attributes in. The sections are the panel's structure: keep new attributes inside
    // the group they belong to rather than appending them to the end.
    VerticalAttributesView(
      id = "root-graph-attributes",
      // Labels are the words a person would use, not Graphviz's. The attribute keeps its
      // identity; only the presentation changes, and every row's tooltip still names the
      // DOT attribute for anyone who came here knowing it.
      rows = rows(
        SectionHeader("Title"),
        labelRow,
        // With no title, the two rows below hide (ADR 0005).
        row(RootGraphLabelLoc, InputType.menuWithExtra(4), label = Some("Position")).copy(options = clusterVerticalAlignmentOptions),
        row(LabelJust, InputType.menuWithExtra(4), label = Some("Align")).copy(options = horizontalAlignmentOptions),
        SectionHeader("Layout"),
        // "Manual" (ADR 0004), and the engines of Graphviz or "Automatic" (EngineRow).
        engineRow.copy(customCell = Some(() => EngineSelect.cell(state, engineRow))),
        row(Rankdir, InputType.menuWithExtra(4), label = Some("Direction")).copy(options = directionOptions),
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
        row(Concentrate, checkbox, label = Some("Merge parallel"))
      ) ++ MermaidDiagramRows.text(builder) ++ rows(
        SectionHeader("Canvas"),
        row(BgColor, InputType.menuWithExtra(lightRows8.length, MenuDirection.end), label = Some("Background"))
          .copy(options = lightRows8 ++ colorOptions),
        MermaidDiagramRows.background(builder)
      )
    ).amend(cls := "flex-grow"),
    DiagramAboutView(state)
  )
