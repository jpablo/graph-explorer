package org.jpablo.graphexplorer.viewer.components.attributes.rows

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveElement
import com.raquo.laminar.nodes.ReactiveElement.Base
import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabels, TextUtils}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttrValueWithStatus, AttributeId}
import org.jpablo.graphexplorer.viewer.settings.SelectionEffect
import org.jpablo.graphexplorer.viewer.widgets.InputType

sealed trait AttributeRow:
  def hidden: Signal[Boolean]

  /** True when the view hides the row: the view hides it, or its effect has a structural reason (ADR 0005). */
  def concealed: Signal[Boolean] = hidden

object AttributeRow:
  case class InputAttribute(
      attrId:           AttributeId,
      label:            String,
      placeholder:      String,
      inputType:        InputType,
      inputVar:         Var[AttrValueWithStatus],
      options:          Seq[AttributeRow.RowOption] = Seq.empty,
      default:          Signal[String],
      hidden:           Signal[Boolean],
      // The effect of the setting on the selection (ADR 0005). An inactive row stays in its place, disabled, with
      // the reason. A structural reason hides the row.
      effect:           Signal[SelectionEffect] = Signal.fromValue(SelectionEffect.applies),
      singleRow:        Boolean = false,
      missingRowOption: Option[String => ReactiveElement.Base] = None,
      // Shown after a numeric value. Graphviz measures pad/ranksep/nodesep in inches,
      // which the panel never said — a bare "0.5" gives no way to guess what one unit
      // of separation is.
      unit: Option[String] = None,
      // Identity glyph for the dropdown TRIGGER (the Docs/Canva idiom): a symbol naming
      // WHAT the row affects, drawn over a bar showing the current color. Without it,
      // three color rows in a toolbar are three anonymous circles — you had to hover to
      // learn which one paints the fill, the border, or the text.
      triggerGlyph: Option[() => ReactiveElement.Base] = None,
      // A control next to the name of the row, for example the button that opens a dialog
      // with a larger editor. Only the rows of the side panel show it.
      labelAction: Option[() => ReactiveElement.Base] = None,
      // A view that the side panel shows in place of the input of a text row. The Title row
      // shows the drawing of the title with it. The XLabel row (`xlabelRow`) shows a text box or
      // the drawing of an external label with markup.
      customCell: Option[() => ReactiveElement.Base] = None
  ) extends AttributeRow:
    override def concealed: Signal[Boolean] =
      hidden.combineWithFn(effect)((h, e) => h || e.effect.structural).distinct

  case class InputElement(element: ReactiveElement.Base, hidden: Signal[Boolean] = Signal.fromValue(false)) extends AttributeRow

  /** A named break in a list of rows: everything after it belongs to this section, until the
    * next one. Purely presentational — it carries no attribute — but it lives in the row list
    * because that is where the grouping decision belongs: beside the attributes it groups,
    * readable as one block, rather than in the view that happens to draw it.
    *
    * Its own `hidden` is derived, not given: a section disappears when every row it owns is
    * hidden, so a group whose attributes are all inapplicable leaves no dangling heading.
    */
  case class SectionHeader(title: String, hidden: Signal[Boolean] = Signal.fromValue(false)) extends AttributeRow

  def _combineDefault(row: InputAttribute): Signal[(AttrValueWithStatus, String)] =
    row.inputVar.signal.combineWith(row.default)

  def isHtml(s: String) = HtmlLabels.isHtml(s)

  /** Converts a Var[AttrValueWithStatus] to a String, escaping HTML entities.
    *
    * Html markup passes through VERBATIM in both directions: DOT's `<...>`
    * form keeps real newlines, so running the `\n` escaping over a multi-line
    * `<table>` label corrupted it (the old newline-blind regex never detected
    * it as html in the first place).
    */
  def toRawText(inputVar: Var[AttrValueWithStatus], default: String) = inputVar
    .bimap(
      // DOT -> UI
      getThis = dotText =>
        val raw = dotText.getOrElse(default).toString
        if isHtml(raw) then raw else TextUtils.unescape(raw)
    )(
      // UI -> DOT
      getParent = uiText => AttrStatus.Single(labelValue(uiText))
    )

  /** The label of a dialog text (UI -> DOT). HTML-like markup stays as it is,
    * with its real line breaks. Plain text gets the escapes of a DOT string.
    * Each label dialog uses this rule.
    */
  def labelValue(uiText: String): AttrValue =
    AttrValue(if isHtml(uiText) then AttrEq(uiText, true) else TextUtils.escape(uiText))

  extension (row: InputAttribute)

    def combineDefault = _combineDefault(row)

    def isChanged: Signal[Boolean] =
      row.combineDefault.map { (attr, d) => attr.exists(_.toString != d) }

    def isSelected(rowOption: RowOption): Signal[Boolean] =
      row.combineDefault.map((sv, d) => rowOption.hasValue(sv.getOrElse(d).toString))

    def combineDefaultString: Signal[String] =
      row.combineDefault.map((v, d) => v.getOrElse(d).toString)

    def combineDefaultBoolean: Signal[Boolean] =
      row.combineDefaultString.map(_ == true.toString)

    /** True when the setting has no effect on the selection (ADR 0005). The row is then disabled in its place. */
    def isInactive: Signal[Boolean] =
      row.effect.map(e => !e.effect.applies && !e.effect.structural).distinct

    /** True when the element has a value of its own for the attribute. */
    def isSet: Signal[Boolean] =
      row.inputVar.signal.map(_ != AttrStatus.Missing).distinct

    /*
     * This method is used to determine if the current value of the attribute is
     * one of the options in the list. If it is, it returns the corresponding
     * element. If not, it returns a span with the current value.
     *
     * A matching option with no preview shows its NAME, never its raw DOT value. The
     * menu offers "South East"; a trigger reading back "se" makes the reader translate
     * between the two vocabularies, and the raw value is the one they did not choose.
     * Only a value matching NO option falls back to printing itself.
     */
    def selectedOption: Signal[ReactiveElement.Base] =
      row.combineDefaultString.map: attrValueStr =>
        row.options
          .find(_.value.toString == attrValueStr)
          .map(option => option.elem.fold(span(option.name))(_()))
          .orElse(row.missingRowOption.map(_(attrValueStr)))
          .getOrElse(span(attrValueStr))

  case class RowOption(
      name:  String,
      value: AttrValueWithStatus,
      elem:  Option[() => ReactiveElement.Base] = None
  ):
    def hasValue(s: String) =
      value.exists(_.toString == s)
