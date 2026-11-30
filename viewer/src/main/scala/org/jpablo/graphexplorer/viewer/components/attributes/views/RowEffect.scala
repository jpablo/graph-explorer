package org.jpablo.graphexplorer.viewer.components.attributes.views

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.InputAttribute
import org.jpablo.graphexplorer.viewer.settings.SelectionEffect

/** How a row shows the effect of its setting (ADR 0005, "What the UI does", with the decision of 2026-11-29).
  *
  *   - A row whose effect is not `Applies` hides (`AttributeRow.concealed`), also when the element has a value for
  *     it. The value stays in the source. The panel gives no way to show the row.
  *   - A row that applies to some elements of a selection only shows a note: "No effect on 2 of 5."
  */
object RowEffect:

  /** The text of the `title` of a row: the name of the row, and the note of a selection. */
  def titleText(row: InputAttribute, e: SelectionEffect): String =
    e.note.fold(row.label)(n => s"${row.label}. $n")

  /** The modifiers of the element that holds a row: its attribute, and the note of a selection in the `title`. */
  def rowMods(row: InputAttribute): Seq[Modifier[HtmlElement]] = Seq(
    dataAttr("gx-attr") := row.attrId.value,
    title <-- row.effect.map(e => if e.note.isEmpty then "" else titleText(row, e))
  )

  /** The line under a row: the note of a selection. */
  def line(row: InputAttribute): Modifier[HtmlElement] =
    child.maybe <-- row.effect.map(_.note.map(n => div(cls := "gx-row-effect", span(cls := "gx-row-note", n))))
