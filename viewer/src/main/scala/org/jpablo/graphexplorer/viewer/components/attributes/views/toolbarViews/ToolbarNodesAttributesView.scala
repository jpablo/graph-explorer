package org.jpablo.graphexplorer.viewer.components.attributes.views.toolbarViews

import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.Command
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.{InputElement, SectionHeader}
import org.jpablo.graphexplorer.viewer.components.attributes.rows.{AttributeRow, RowBuilder}
import org.jpablo.graphexplorer.viewer.components.attributes.views.*
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, *}
import org.jpablo.graphexplorer.viewer.models.AttributeUpdates
import org.jpablo.graphexplorer.viewer.notation.LookValues
import org.jpablo.graphexplorer.viewer.settings.{Context, Drawer, Kind}
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.widgets.InputType.{checkbox, number, range}
import org.jpablo.graphexplorer.viewer.widgets.*

def ToolbarNodesAttributesView(
    state:           ViewerState,
    resetAttributes: Command[Nothing],
    updates:         Var[AttributeUpdates],
    contexts:        Signal[Seq[Context]],
    // The values of the notation of the diagram for the selection (ADR 0006).
    look:            Signal[LookValues] = Signal.fromValue(LookValues.none)
) =
  val multiSelection = state.selection.signal.map(_.size != 1)

  // Each row gets the effect of its setting on the selected nodes (ADR 0005): the shape family of each node, its
  // text, the engine and the mode. A row with no effect hides. A node with no label attribute still draws its name,
  // so it has text; only a label set to "" has none.
  val builder = RowBuilder(updates, contexts, Kind.Node, look)
  import builder.{row, rows}

  val labelRow = row(Label, InputType.multiText(), onReset = Some("")).copy(hidden = multiSelection)

  // The shape palette (ADR 0005): the options come from the rules of the registry. A DOT source that Graphviz draws
  // offers each Graphviz shape. A Mermaid flowchart that Mermaid draws shows the Mermaid Shape row in place of this
  // row. The other pairs of a source language and a drawer offer only the shapes that Mermaid draws exactly. A shape
  // that is set but not offered stays in the source, and the trigger shows it.
  // A DOT source that Mermaid draws shows each offered shape as the Mermaid figure, and the value stays the DOT shape.
  val drawnByMermaid = contexts.map(_.exists(_.drawer == Drawer.Mermaid)).distinct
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
  HorizontalAttributesView(
    rows = rows(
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
      InputElement(
        VerticalCardWithPreview(builder, id = "nodes-border-attributes", borderRows*),
        hidden = AttributeRow.allConcealed(borderRows)
      ),
      SectionHeader("Text"),
      row(NodeLabelLoc, InputType.dropdown).copy(options = nodeLabelVerticalAlignOptions),
      row(FontColor, InputType.currentValueWithSelector(MenuDirection.end)).copy(
        options = mediumRows11 ++ colorOptions,
        missingRowOption = Some(missingColorHandler),
        triggerGlyph = Some(() => span(cls := "gx-glyph-a", "A"))
      ),
      // The CARD hides with its rows (ADR 0005), as in the arrow bar.
      InputElement(
        VerticalCardWithPreview(builder, id = "nodes-font-attributes", fontRows*),
        hidden = AttributeRow.allConcealed(fontRows)
      ),
      // --- Advanced or extra attributes ---
      // "extra" named the mechanism rather than its contents, and was the only control in
      // the bar whose label told you nothing. An overflow glyph says the same thing in the
      // width of an icon.
      InputElement(
        VerticalCardWithButton(id = "extra-node-attributes", i(cls := "bi-three-dots", title := "More attributes"), extraRows),
        hidden = AttributeRow.allConcealed(extraRows)
      )
    ),
    // Reset-everything sits at the far end, not first. Leading the bar with a destructive
    // action put it where the eye lands and where a control belongs; the per-attribute
    // dots handle the common case of undoing one thing.
    resetAll = Some(resetAttributes)
  )
