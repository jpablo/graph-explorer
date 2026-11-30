package org.jpablo.graphexplorer.viewer.components.attributes.views.toolbarViews

import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.*
import com.raquo.laminar.api.features.unitArrows
import org.jpablo.graphexplorer.viewer.components.Command
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.{InputElement, SectionHeader}
import org.jpablo.graphexplorer.viewer.components.attributes.rows.{AttributeRow, RowBuilder}
import org.jpablo.graphexplorer.viewer.components.attributes.views.*
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.AttributeUpdates
import org.jpablo.graphexplorer.viewer.settings.{Context, Kind}
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.widgets.Icons.bigXIcon
import org.jpablo.graphexplorer.viewer.widgets.InputType.checkbox
import org.jpablo.graphexplorer.viewer.widgets.*

def ToolbarGroupAttributesView(
    state:           ViewerState,
    resetAttributes: Command[Nothing],
    updates:         Var[AttributeUpdates],
    contexts:        Signal[Seq[Context]]
) =
  // Each row gets the effect of its setting on the selected groups (ADR 0005): the engine, the mode, whether the group
  // is a cluster (only a cluster has a box), and its title. A row with no effect hides, and a card hides with its
  // rows. sfdp, twopi and circo draw no group box, so the bar then shows no rows.
  val builder = RowBuilder(updates, contexts, Kind.Group)
  import builder.{row, rows}

  // Three inline, like the node and arrow bars. Identical to `.length` while
  // BorderStyle has exactly three values, but it states the intent the other two
  // state, so a fourth style would not silently make this row a different shape.
  val borderRows = List(
    row(BorderStyle, InputType.menuWithExtra(3)).copy(options = borderStyleOptions),
    row(PenWidth, InputType.range(start = Some(0.0), end = Some(10.0), step = Some(0.1)))
  )

  // A menu rather than a native <select>; see ToolbarNodesAttributesView.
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
    // out of the card and closes it. See ToolbarNodesAttributesView.
    Rank -> InputType.dropdown,
    row(URL, InputType.text)
  )

  // Same clustering as the node and arrow bars: shape, paint, text, then the group's
  // own structural switches.
  HorizontalAttributesView(
    rows = rows(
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
      InputElement(
        VerticalCardWithPreview(builder, id = "group-border-attributes", borderRows*),
        hidden = AttributeRow.allConcealed(borderRows)
      ),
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
      InputElement(
        VerticalCardWithPreview(builder, id = "group-font-attributes", fontRows*),
        hidden = AttributeRow.allConcealed(fontRows)
      ),
      // --- Advanced or extra attributes ---
      InputElement(
        VerticalCardWithButton(id = "extra-group-attributes", i(cls := "bi-three-dots", title := "More attributes"), extraRows),
        hidden = AttributeRow.allConcealed(extraRows)
      ),
      SectionHeader("Reset"),
      InputElement(
        Button(
          title := "Reset all attributes",
          span().bigXIcon,
          onClick --> resetAttributes.execute()
        ).tiny.ghost
      )
    )
  )
