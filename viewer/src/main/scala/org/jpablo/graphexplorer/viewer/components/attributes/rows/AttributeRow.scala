package org.jpablo.graphexplorer.viewer.components.attributes.rows

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveElement
import com.raquo.laminar.nodes.ReactiveElement.Base
import org.jpablo.graphexplorer.viewer.formats.dot.{LabelSyntax, LabelText}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.graph.{RowSources, ValueSource}
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttrValueWithStatus, AttributeId}
import org.jpablo.graphexplorer.viewer.notation.LookValues
import org.jpablo.graphexplorer.viewer.settings.SelectionEffect
import org.jpablo.graphexplorer.viewer.widgets.InputType

sealed trait AttributeRow:
  def hidden: Signal[Boolean]

  /** True when the view hides the row: the view hides it, or the setting has no effect on the selection (ADR 0005). */
  def concealed: Signal[Boolean] = hidden

/** Where the value of a row comes from, when the selection does not have the value itself.
  *
  * @param name      the short name of the source: "Diagram", the label of a group, or the name of the notation
  * @param note      the sentence for a tooltip
  * @param statement the default statement that gives the value. A click on the name opens it. None: the value comes from
  *                  something else, or from more than one statement
  */
final case class RowOrigin(name: String, note: String, statement: Option[ValueSource.Statement]) derives CanEqual

object RowOrigin:
  /** The origin of the value `value` of the row `row`. None when an element of the selection has the value itself, and when
    * nothing gives a value: the drawer then uses its own default.
    */
  def of(row: AttributeId, value: AttrValueWithStatus, look: LookValues, sources: RowSources): Option[RowOrigin] =
    val found = sources.of(row)
    val fromStatement = sources.notes.get(row).map: note =>
      val statements = found.collect { case s: ValueSource.Statement => s }
      RowOrigin(note.place, note.text, Option.when(statements.size == 1)(statements.head))
    def fromClass = Option.when(found == Set(ValueSource.MermaidClass))(
      RowOrigin("a class", "From a class of the source, or from linkStyle default.", None)
    )
    def fromNotation = RowBuilder.notationNote(row, value, look).map(RowOrigin(look.notation, _, None))
    fromStatement.orElse(fromClass).orElse(fromNotation)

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
      // The effect of the setting on the selection (ADR 0005). A row whose effect is not `Applies` hides, also when
      // the element has a value for it. The value stays in the source.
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
      customCell: Option[() => ReactiveElement.Base] = None,
      // The text of a select row when the element has no value: what the drawer does then (ADR 0005). The select
      // offers it as its first option, and a pick of it removes the value. Example: the Overlap row of fdp.
      noValue: Option[Signal[String]] = None,
      // The value of the option that a select row shows for a source value. Graphviz has more than one spelling for some
      // values: `splines=true` shows the option `spline`. The row does not change the source. A value with no option
      // stays as it is.
      optionOf: String => String = identity,
      // The note of a value that the selection does not have itself. There are two cases:
      //   - A value of the notation of the diagram (ADR 0006), for example "From the Type hierarchy notation." The source
      //     has no value for the selection, and the row shows the value of the notation as its `default`.
      //   - A value of a default statement of the DOT text (ADR 0007), for example "From the node defaults of the diagram."
      sourceNote: Signal[Option[String]] = Signal.fromValue(None),
      // Where the value comes from when the selection does not have it itself. The inspector shows it under the name of the
      // row, in place of the ring of `sourceNote`.
      origin: Signal[Option[RowOrigin]] = Signal.fromValue(None),
      // The value that the notation of the diagram gives to the selection (ADR 0006): `Single`, `Multiple` when the
      // elements of the selection get different values, or `Missing` when the notation gives no value.
      notationValue: Signal[AttrValueWithStatus] = Signal.fromValue(AttrStatus.Missing),
      // False when a reset of the row changes nothing: the value of the selection comes only from a Mermaid class, from
      // `linkStyle default`, or from a default statement of the DOT text. The row then shows the value with no reset button.
      resettable: Signal[Boolean] = Signal.fromValue(true),
      // True when the selection has an own value in place of the value of a default statement (`RowSources`).
      replacesStatement: Signal[Boolean] = Signal.fromValue(false)
  ) extends AttributeRow:
    override def concealed: Signal[Boolean] =
      hidden.combineWithFn(effect)((h, e) => h || !e.effect.applies).distinct

  case class InputElement(element: ReactiveElement.Base, hidden: Signal[Boolean] = Signal.fromValue(false)) extends AttributeRow

  /** Rows that the toolbar puts in a card behind one trigger, for example the border rows or "More attributes".
    *
    * The card is a part of the list of rows, not of the toolbar. Thus one list serves two layouts: the toolbar shows a
    * trigger that opens the card, and a column of rows (the inspector) shows the rows of the card in their place, under
    * `title` when it is defined. The card hides with its rows (ADR 0005).
    *
    * @param id   the id of the rows of the card in the toolbar
    * @param name the name of the card in the toolbar
    */
  case class Card(id: String, name: String, trigger: CardTrigger, rows: Seq[AttributeRow], title: Option[String] = None)
      extends AttributeRow:
    def hidden: Signal[Boolean] = allConcealed(rows)

  /** What opens a card in the toolbar. */
  enum CardTrigger derives CanEqual:
    /** The current values of the rows of the card, for example "solid 1". */
    case Preview

    /** A button with this face, for example the overflow glyph. */
    case Button(face: () => Modifier.Base)

  /** The rows of `rows`, with the rows of each card in the place of the card. A card with a title gets a section
    * header. A column of rows shows this list.
    */
  def inline(rows: Seq[AttributeRow]): Seq[AttributeRow] =
    rows.flatMap:
      case card: Card => card.title.map(SectionHeader(_)).toSeq ++ inline(card.rows)
      case row        => Seq(row)

  /** True when the view hides each row of `rows`. A card of rows hides with them (ADR 0005): a trigger that opens an
    * empty card reads as a broken control.
    */
  def allConcealed(rows: Seq[AttributeRow]): Signal[Boolean] =
    if rows.isEmpty then Signal.fromValue(true)
    else Signal.combineSeq(rows.map(_.concealed)).map(_.forall(identity)).distinct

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

  /** The text of a label dialog for the label `inputVar`, with the form of the label. A write stores the label of the
    * text.
    *
    * The text of an HTML-like label passes VERBATIM in both directions: DOT's `<...>`
    * form keeps real newlines, so running the `\n` escaping over a multi-line
    * `<table>` label corrupted it. The text of a Mermaid label always converts, as the Mermaid reader and printer do.
    *
    * @param syntax the syntax of the label in the current format of the diagram (see [[LabelSyntax.of]] and
    *               [[LabelSyntax.notRecord]]). The result keeps it, so a view that lives longer than one format uses
    *               [[LabelSyntax]] with a signal of the format.
    */
  def toRawText(inputVar: Var[AttrValueWithStatus], default: String, syntax: LabelSyntax): Var[LabelText] = inputVar
    .bimap(
      // DOT -> UI
      getThis = label => syntax.toText(label.getOrElse(AttrValue(default)))
    )(
      // UI -> DOT
      getParent = text => AttrStatus.Single(syntax.toLabel(text))
    )

  /** The text of a field when the elements of the selection have different values. */
  val mixedName = "Mixed"

  extension (row: InputAttribute)

    def combineDefault = _combineDefault(row)

    /** True when the row shows the reset dot.
      *
      * With no notation, a source value counts as a change when it differs from the default. Under a notation (ADR
      * 0006), the default is the value of the notation, and a source value equal to it still replaces the look. Thus,
      * when the notation gives a value, each source value counts as a change.
      *
      * A value that comes only from a Mermaid class or from a default statement is not a change of the selection, and the
      * row cannot reset it (see `resettable`). An own value in place of the value of a default statement is a change, also
      * when it is equal to the default of Graphviz, or when it is empty (see `replacesStatement`).
      */
    def isChanged: Signal[Boolean] =
      row.inputVar.signal.combineWithFn(row.default, row.notationValue, row.resettable, row.replacesStatement):
        (attr, d, notation, resettable, replacesStatement) =>
        attr match
          case _ if !resettable                                       => false
          case _ if replacesStatement                                 => true
          case AttrStatus.Single(_) if notation != AttrStatus.Missing => true
          case _                                                      => attr.exists(_.toString != d)

    /** True when nothing gives the row a value, or when the value is the default of the drawer. */
    def isDefault: Signal[Boolean] =
      row.isChanged.combineWithFn(row.hasMultipleValues, row.origin)((changed, multiple, origin) => !changed && !multiple && origin.isEmpty)
        .distinct

    /** True when the selection has different values: in the source, or in the notation where the source has none. */
    def hasMultipleValues: Signal[Boolean] =
      row.inputVar.signal.combineWithFn(row.notationValue): (attr, notation) =>
        attr == AttrStatus.Multiple || (attr == AttrStatus.Missing && notation == AttrStatus.Multiple)

    /** True when the row has the value of `rowOption`. Different values select no option. */
    def isSelected(rowOption: RowOption): Signal[Boolean] =
      row.combineDefaultString.combineWithFn(row.hasMultipleValues)((value, multiple) => !multiple && rowOption.hasValue(value))

    def combineDefaultString: Signal[String] =
      row.combineDefault.map((v, d) => v.getOrElse(d).toString)

    def combineDefaultBoolean: Signal[Boolean] =
      row.combineDefaultString.map(_ == true.toString)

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

    /** The name of the current value for a screen reader, also when the trigger of the row shows only a picture. */
    def currentName: Signal[String] =
      row.combineDefaultString.combineWithFn(row.hasMultipleValues): (value, multiple) =>
        if multiple then mixedName else row.options.find(_.hasValue(value)).fold(value)(_.name)

    /** The name of the current value, when the trigger of the row shows a picture for it (a preview or a color).
      *
      * The value is `None` when [[selectedOption]] already shows text, so a trigger never shows the name two times. A
      * color with no option in the palette gives its raw value, for example "#dbe9f6". Different values give
      * [[mixedName]], because the picture of the default is then the value of no element.
      */
    def selectedName: Signal[Option[String]] =
      row.combineDefaultString.combineWithFn(row.hasMultipleValues): (value, multiple) =>
        if multiple then Some(mixedName)
        else row.options.find(_.value.toString == value) match
          case Some(option) => Option.when(option.elem.isDefined || row.triggerGlyph.isDefined)(option.name)
          case None         => Option.when(row.missingRowOption.isDefined || row.triggerGlyph.isDefined)(value).filter(_.nonEmpty)

  /** One option of a choice row.
    *
    * @param shown false when the option has no effect on the selection (ADR 0005): the menu hides it. The trigger of
    *              the row still shows a current value that is a hidden option.
    * @param title the tooltip of the option when it changes with the context, for example the name of the figure that
    *              Mermaid draws for a Graphviz shape. Else the tooltip is `name`.
    */
  case class RowOption(
      name:  String,
      value: AttrValueWithStatus,
      elem:  Option[() => ReactiveElement.Base] = None,
      shown: Signal[Boolean] = Signal.fromValue(true),
      title: Option[Signal[String]] = None
  ):
    def hasValue(s: String) =
      value.exists(_.toString == s)

    /** The tooltip, and the name for a screen reader. */
    def fullName: Signal[String] = title.getOrElse(Signal.fromValue(name))

    /** The picture of the option, or its name when it has none. */
    def picture: ReactiveElement.Base = elem.fold(span(cls := "gx-option-word", name))(_())
