package org.jpablo.graphexplorer.viewer.components.attributes.views.toolbarViews

import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.Command
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.{InputElement, SectionHeader}
import org.jpablo.graphexplorer.viewer.components.attributes.rows.{AttributeRow, RowBuilder}
import org.jpablo.graphexplorer.viewer.components.attributes.views.*
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.{ArrowId, AttributeUpdates}
import org.jpablo.graphexplorer.viewer.notation.LookValues
import org.jpablo.graphexplorer.viewer.settings.{Context, Drawer, Kind}
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.state.mouseActions.ArrowEndpoint
import org.jpablo.graphexplorer.viewer.widgets.InputType.{checkbox, range}
import org.jpablo.graphexplorer.viewer.widgets.*

def ToolbarArrowsAttributesView(
    state:           ViewerState,
    arrowIds:        Set[ArrowId],
    resetAttributes: Command[Nothing],
    updates:         Var[AttributeUpdates],
    contexts:        Signal[Seq[Context]],
    // The values of the notation of the diagram for the selection (ADR 0006).
    look:            Signal[LookValues] = Signal.fromValue(LookValues.none)
) =
  // Each row gets the effect of its setting on the selected arrows (ADR 0005): the engine, the mode, the text and the
  // ends of each arrow. A row with no effect hides, and a card hides with its rows. Patchwork draws no arrows, so the
  // bar then shows no rows.
  val builder = RowBuilder(updates, contexts, Kind.Arrow, look)
  import builder.{row, rows}

  // When Mermaid draws the diagram, the Style, Tail and Head options show what Mermaid draws (ADR 0005).
  val drawnByMermaid = contexts.map(_.exists(_.drawer == Drawer.Mermaid)).distinct

  // Three inline, the rest behind the overflow — the same shape as the node bar's
  // Style row. Showing all six inline pushed the row over the palette threshold, so
  // the identical attribute stacked full-width for an edge and sat on one line for a
  // node. See EdgeStyle.valuesWithLabel for which three come first.
  val borderRows = List(
    row(EdgeStyle, InputType.menuWithExtra(3)).copy(options = builder.offered(EdgeStyle, arrowStyleOptionsDrawnBy(drawnByMermaid))),
    row(PenWidth, range(start = Some(0.0), end = Some(10.0), step = Some(0.1)))
  )

  // A menu rather than a native <select>; see ToolbarNodesAttributesView.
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
  // select's picker takes focus out of it. See ToolbarNodesAttributesView.
  val endRows = Seq(
    arrowEndCellRow(state, arrowIds, ArrowEndpoint.source, builder.effectOf(TailPort)),
    row(TailPort, InputType.dropdown, label = Some("Tail side")),
    arrowEndCellRow(state, arrowIds, ArrowEndpoint.target, builder.effectOf(HeadPort)),
    row(HeadPort, InputType.dropdown, label = Some("Head side"))
  )

  // Same clustering as the node bar: paint, then the ends, then text.
  HorizontalAttributesView(
    rows = rows(
      SectionHeader("Paint"),
      row(Color, InputType.currentValueWithSelector())
        .copy(
          options = mediumRows11 ++ colorOptions,
          missingRowOption = Some(missingColorHandler),
          // The edge's stroke: a line glyph, where nodes use the outlined square.
          triggerGlyph = Some(() => i(cls := "bi bi-dash-lg"))
        ),
      InputElement(
        VerticalCardWithPreview(builder, id = "arrow-border-attributes", borderRows*),
        hidden = AttributeRow.allConcealed(borderRows)
      ),
      SectionHeader("Ends"),
      // Which ends are arrows at all, before which arrowheads they use.
      row(Dir, InputType.dropdown).copy(options = edgeDirOptions),
      // The options of the Style, Tail and Head rows have rules of their own (ADR 0005): Mermaid draws one end for each
      // mark of a link (`MermaidLinks`), and one stroke for each of its strokes.
      row(ArrowTail, InputType.currentValueWithSelector(cardClass = Some("narrow-card")))
        .copy(options = builder.offered(ArrowTail, arrowTypeOptionsDrawnBy(drawnByMermaid, atStart = true))),
      row(ArrowHead, InputType.currentValueWithSelector(cardClass = Some("narrow-card")))
        .copy(options = builder.offered(ArrowHead, arrowTypeOptionsDrawnBy(drawnByMermaid, atStart = false))),
      InputElement(
        VerticalCardWithButton(id = "arrow-port-attributes", i(cls := "bi-bounding-box-circles", title := "Arrow ends"), endRows),
        hidden = AttributeRow.allConcealed(endRows)
      ),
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
      InputElement(
        VerticalCardWithPreview(builder, id = "arrow-font-attributes", fontRows*),
        hidden = AttributeRow.allConcealed(fontRows)
      ),
      // --- Advanced or extra attributes ---
      InputElement(
        VerticalCardWithButton(id = "extra-arrow-attributes", i(cls := "bi-three-dots", title := "More attributes"), extraRows),
        hidden = AttributeRow.allConcealed(extraRows)
      )
    ),
    resetAll = Some(resetAttributes)
  )
