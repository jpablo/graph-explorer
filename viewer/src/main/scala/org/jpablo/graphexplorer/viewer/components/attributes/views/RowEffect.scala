package org.jpablo.graphexplorer.viewer.components.attributes.views

import com.raquo.laminar.api.L.*
import com.raquo.laminar.codecs.BooleanAsAttrPresenceCodec
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.{InputAttribute, isInactive, isSet}
import org.jpablo.graphexplorer.viewer.models.AttrStatus.Missing
import org.jpablo.graphexplorer.viewer.settings.{Effect, Fix, SelectionEffect}

/** How a row shows the effect of its setting (ADR 0005, "What the UI does").
  *
  * The pattern is the one of the tabs of the label editor (`LabelEditorParts.tabs`):
  *   - An inactive row stays in its place. It is greyed out and `aria-disabled`, its `title` has the reason, and the
  *     row shows the reason. The control is `inert`: it takes no click and no focus.
  *   - A value that is set but inactive also shows an "inactive" mark. Only the fix `RemoveValue` gives a Remove
  *     button. A value that the Manual mode or the 3D view suspends, or that another engine reads, keeps its place in
  *     the source with no button.
  *   - A row that applies to some elements of a selection only shows a note: "No effect on 2 of 5."
  *   - A structural reason hides the row (`AttributeRow.concealed`).
  */
object RowEffect:

  private val inertAttr = htmlAttr("inert", BooleanAsAttrPresenceCodec)

  /** The text of the `title` of a row: the reason of an inactive row, or the note of a selection. */
  def titleText(row: InputAttribute, e: SelectionEffect): String =
    e.effect.why.map(r => s"${row.label}: ${r.text}").orElse(e.note.map(n => s"${row.label}. $n")).getOrElse(row.label)

  /** The modifiers of the element that holds a row: its attribute, and its disabled state. */
  def rowMods(row: InputAttribute): Seq[Modifier[HtmlElement]] = Seq(
    dataAttr("gx-attr") := row.attrId.value,
    cls("gx-inactive") <-- row.isInactive,
    aria.disabled <-- row.isInactive,
    title <-- row.effect.map(e => if e.effect.applies && e.note.isEmpty then "" else titleText(row, e))
  )

  /** The control of an inactive row takes no click and no focus. */
  def inert(row: InputAttribute): Modifier[HtmlElement] = inertAttr <-- row.isInactive

  /** The button that removes a value with no effect. */
  def removeButton(row: InputAttribute): Button =
    button(
      typ        := "button",
      cls        := "gx-remove-inactive",
      title      := s"Remove ${row.label}: it has no effect here",
      aria.label := s"Remove ${row.label}",
      "Remove",
      onClick.stopPropagation --> (_ => row.inputVar.set(Missing))
    )

  /** The line under a row: the inactive mark, the reason and the Remove button, or the note of a selection. */
  def line(row: InputAttribute): Modifier[HtmlElement] =
    child.maybe <-- row.effect.combineWithFn(row.isSet): (e, set) =>
      e.effect match
        case Effect.Inactive(reason, fix) if fix != Fix.Hide =>
          Some(
            div(
              cls := "gx-row-effect",
              if set then span(cls := "gx-inactive-mark", "inactive") else emptyNode,
              span(cls := "gx-row-reason", reason.text),
              if set && fix == Fix.RemoveValue then removeButton(row) else emptyNode
            )
          )
        case Effect.Applies => e.note.map(n => div(cls := "gx-row-effect", span(cls := "gx-row-note", n)))
        case _              => None

  /** The mark of a toolbar control with a value that is set but inactive. The reason is in the `title`. */
  def mark(row: InputAttribute): Modifier[HtmlElement] =
    child.maybe <-- row.isInactive.combineWithFn(row.isSet): (inactive, set) =>
      Option.when(inactive && set)(span(cls := "gx-inactive-mark gx-inactive-dot", aria.label := "inactive", "!"))
