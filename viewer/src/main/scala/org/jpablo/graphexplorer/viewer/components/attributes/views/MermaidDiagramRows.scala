package org.jpablo.graphexplorer.viewer.components.attributes.views

import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidBackground, MermaidFontFamily, MermaidFontSize, MermaidTheme}
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.SectionHeader
import org.jpablo.graphexplorer.viewer.components.attributes.rows.{AttributeRow, RowBuilder}
import org.jpablo.graphexplorer.viewer.widgets.{InputType, MenuLayout}
import org.jpablo.graphexplorer.viewer.widgets.InputType.range

/** The rows of the Diagram panel that only Mermaid reads: the theme, the font, the font size and the background.
  *
  * The values are in the init directive of a flowchart (`%%{init: {...}}%%`, see `MermaidInitDirective`), and a DOT
  * source keeps them as graph attributes. The Diagram panel builds these rows for each source, and each row hides when
  * Mermaid does not draw the diagram (ADR 0005, "The Diagram panel follows the drawer").
  */
object MermaidDiagramRows:

  /** The section "Text": the theme, the font and the font size. */
  def text(builder: RowBuilder): Seq[AttributeRow] =
    import builder.row
    Seq(
      SectionHeader("Text"),
      row(MermaidTheme, InputType.select, label = Some("Theme")),
      row(MermaidFontFamily, InputType.picker(), label = Some("Font")),
      row(MermaidFontSize, range(start = Some(8), end = Some(40), step = Some(1)), label = Some("Font size"), unit = Some("px"))
    )

  /** The background of Mermaid. Mermaid reads the background as a color, so the palette has no "none". */
  def background(builder: RowBuilder): AttributeRow =
    builder
      .row(MermaidBackground, InputType.menuWithExtra(backgroundRows.length, MenuLayout.Colors(suggested = 0)), label = Some("Background"))
      .copy(options = backgroundRows ++ colorOptions)

  private val backgroundRows = lightRows8.filterNot(_.name == "none")
