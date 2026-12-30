package org.jpablo.graphexplorer.viewer.components.attributes.views.toolbarViews

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.Command
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.*
import org.jpablo.graphexplorer.viewer.components.attributes.views.{CardView, RowEffect}
import org.jpablo.graphexplorer.viewer.widgets.*
import org.jpablo.graphexplorer.viewer.widgets.Icons.bigXIcon
import org.jpablo.graphexplorer.viewer.widgets.InputType.number

/** A toolbar of rows.
  *
  * @param resetAll the command that resets each attribute of the selection. The bar ends with its button, in a
  *                 section of its own. The button hides when each row of the bar hides (ADR 0005): then the person
  *                 sees no value that the button can reset.
  */
def HorizontalAttributesView(rows: Seq[AttributeRow], resetAll: Option[Command[Nothing]] = None) =
  val resetRows = resetAll.toSeq.flatMap: cmd =>
    Seq(
      SectionHeader("Reset"),
      InputElement(
        Button(title := "Reset all attributes", span().bigXIcon, onClick --> (_ => cmd.execute())).tiny.ghost,
        hidden = AttributeRow.allConcealed(rows.filter(!isSeparator(_)))
      )
    )
  div(
    cls := "horizontal-attributes-view",
    buildFieldSets(rows ++ resetRows)
  )

private def isSeparator(row: AttributeRow): Boolean = row match
  case _: SectionHeader => true
  case _                => false

/** True when the bar shows the separator at the index `i` of `rows` (ADR 0005). A separator separates two clusters, so
  * it shows only when a row before it shows and a row of its own section shows. Thus a cluster whose rows all hide
  * leaves no separator, and the bar never starts or ends with a separator.
  */
private def separatorShown(rows: Seq[AttributeRow], i: Int): Signal[Boolean] =
  val before  = rows.take(i).filterNot(isSeparator)
  val section = rows.drop(i + 1).takeWhile(!isSeparator(_))
  def anyShown(rs: Seq[AttributeRow]) =
    if rs.isEmpty then Signal.fromValue(false) else Signal.combineSeq(rs.map(_.concealed)).map(_.exists(!_))
  anyShown(before).combineWithFn(anyShown(section))(_ && _).distinct

private def buildFieldSets(rows: Seq[AttributeRow]) =
  for (row, i) <- rows.zipWithIndex
  yield row match
    case ia: InputAttribute =>
      child(fieldSet(cls := "fieldset", RowEffect.rowMods(ia), AttributesViewRow(ia))) <-- row.concealed.map(!_)
    case ie: InputElement => child(fieldSet(cls := "fieldset", ie.element)) <-- row.concealed.map(!_)
    case card: Card       => child(fieldSet(cls := "fieldset", CardView(card))) <-- row.concealed.map(!_)
    // A section break IS the cluster boundary here: one rule between groups of
    // related controls, instead of the rule after every single one that made six
    // controls read as six equal blocks.
    case sh: SectionHeader =>
      child(div(cls := "attr-cluster-sep", role := "separator", title := sh.title)) <--
        separatorShown(rows, i).combineWithFn(sh.concealed)(_ && !_)

/** One attribute, as a toolbar control.
  *
  * The value IS the label here. Every control in this bar already shows its own state — a
  * swatch for a colour, a preview for a shape, "Times New Roman 14" for a font — so the
  * caption beside it was a second, wordier copy of what the control already said, and it
  * cost the width: "Vertical alignment" ran about eight times the width of the icon it
  * captioned, in the one place where horizontal space is scarcest. Names move to tooltips,
  * where they cost nothing.
  *
  * A checkbox is the exception and keeps its words: an unlabelled tick box states nothing.
  */
private def AttributesViewRow(row: InputAttribute) =
  row.inputType match
    case InputType.checkbox =>
      Seq(
        label(
          cls := "fieldset-label fieldset-input",
          title <-- row.effect.map(RowEffect.titleText(row, _)),
          span(row.label),
          buildInputCell(row)
        )
      )

    case _ =>
      Seq(
        div(
          cls := "attr-control",
          // A control with no effect hides (ADR 0005). The title has the note of a selection.
          title <-- row.effect.map(RowEffect.titleText(row, _)),
          buildInputCell(row),
          changedMarker(row),
          NotationMarker(row)
        )
      )

/** Marks an attribute that differs from its default, and undoes it.
  *
  * "Which of these have I actually set?" is the question a properties bar exists to
  * answer, and this one could not: every control looked identical whether it carried a
  * value or a default. The side panel has always known — it bolds those labels — so the
  * fact was computed and thrown away here.
  *
  * The marker itself is [[ResetMarker]], shared with the panel and card rows: one symbol
  * for "reset this attribute", in all three places.
  */
private def changedMarker(row: InputAttribute) =
  child.maybe <-- row.isChanged.map(changed => Option.when(changed)(ResetMarker(row)))

private def buildInputCell(row: InputAttribute) =
  row.inputType match
    case InputType.menuWithExtra(initial, dir, cardClass)         => MenuWithExtraDropdown(row, initial, dir, cardClass)
    case InputType.currentValueWithSelector(dir, cardClass, open) => DropdownWithCurrentValue(row, dir, cardClass, open)
    case InputType.dropdown                                       => DropdownForRow(row)
    case InputType.select                                         => SelectWithValue(row).amend(cls := "ml-1")
    case InputType.checkbox                                       => Checked(row)
    case InputType.multiText(syntax, setFocus)                    => TextAreaWithValue(row, syntax, setFocus = setFocus)
    case _: number => InputWithValue(row).amend(cls := "horizontal-attribute-input no-outline")
    case _         => InputWithValue(row)
