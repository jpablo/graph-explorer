package org.jpablo.graphexplorer.viewer.components.attributes.rows

import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidShape, MermaidShapes}
import org.jpablo.graphexplorer.viewer.components.attributes.*
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.*
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder.{inputRow, simpleInputVar}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{DotAttribute, DotAttributeEnum, DotAttributeSimple}
import org.jpablo.graphexplorer.viewer.graph.RowSources
import org.jpablo.graphexplorer.viewer.models.AttrStatus.*
import org.jpablo.graphexplorer.viewer.models.{AttributeId, AttributeUpdates, AttrValueWithStatus}
import org.jpablo.graphexplorer.viewer.notation.LookValues
import org.jpablo.graphexplorer.viewer.settings.{Context, Drawer, Kind, SelectionEffect, Settings}
import org.jpablo.graphexplorer.viewer.widgets.InputType

/** Builds the rows of a panel for the elements of one kind.
  *
  * @param contexts one context for each selected element (ADR 0005). Each row gets the effect of its setting on them.
  * @param kind     the kind of the elements
  * @param look     the values that the notation of the diagram gives to the selection (ADR 0006). A row with no source
  *   value shows the value of the notation, with a note. The row writes only to the source.
  * @param sources  the source of the value of each row (ADR 0007). A row whose value comes only from a Mermaid class or
  *   from a default statement of the DOT text has no reset button, because a row cannot remove such a value. A value of a
  *   default statement has a note.
  */
class RowBuilder(
    updates:   Var[AttributeUpdates],
    contexts:  Signal[Seq[Context]],
    kind:      Kind,
    look:      Signal[LookValues] = Signal.fromValue(LookValues.none),
    sources:   Signal[RowSources] = Signal.fromValue(RowSources.none)
):
  private type BuildRowsInput = DotAttribute[?]
    | AttributeRow
    | (DotAttribute[?], InputType)

  given CanEqual[BuildRowsInput, BuildRowsInput] = CanEqual.derived

  def rows(dotAttributes: BuildRowsInput*): Seq[AttributeRow] =
    dotAttributes.map:
      case row: AttributeRow => row

      case dotAttr: (DotAttribute[?] | (DotAttribute[?], InputType)) =>
        val (attr, inputType) =
          dotAttr match
            case attr: DotAttributeEnum[?]              => (attr, InputType.select)
            case attr: DotAttributeSimple[?]            => (attr, InputType.text)
            case (attr: DotAttribute[?], it: InputType) => (attr, it)
        row(attr, inputType)

  /** True when `drawer` draws at least one element of the selection. */
  def drawnBy(drawer: Drawer): Signal[Boolean] =
    contexts.map(_.exists(_.drawer == drawer)).distinct

  /** The effect of the attribute on the selection: the rule of the registry (`Settings`), in each context. */
  def effectOf(attr: DotAttribute[?]): Signal[SelectionEffect] =
    contexts.map(cs => Settings.effect(kind, attr, cs)).distinct

  /** The options `options` of the row `attr`, each with its effect on the selection: an option shows when its rule in
    * the registry (`Settings.ruleOf`) applies to at least one selected element (law 4).
    */
  def offered(attr: DotAttribute[?], options: Seq[RowOption]): Seq[RowOption] =
    options.map: o =>
      val rule = Settings.ruleOf(kind, attr, o.value.toOption.map(_.toString))
      o.copy(shown = contexts.map(cs => SelectionEffect.of(cs.map(rule.effect)).effect.applies).distinct)

  /** The Shape row of a Mermaid flowchart (`MermaidShape`). The row reads and writes the DOT form of a figure and its
    * kept Mermaid name ([[MermaidShapes.rowValue]], [[MermaidShapes.rowWrite]]), not one attribute.
    */
  def mermaidShapeRow(inputType: InputType, options: Seq[RowOption]): AttributeRow.InputAttribute =
    row(MermaidShape, inputType).copy(
      inputVar = updates.zoomLazy(MermaidShapes.rowValue)(MermaidShapes.rowWrite),
      options = offered(MermaidShape, options)
    )

  def row(
      attr:        DotAttribute[?],
      inputType:   InputType,
      onReset:     Option[String] = None,
      label:       Option[String] = None,
      placeholder: Option[String] = None,
      hidden:      Option[Signal[Boolean]] = None,
      unit:        Option[String] = None
  ): AttributeRow.InputAttribute =
    val inputVar = simpleInputVar(attr.attrId, updates, onReset)
    // The default is only for display, and no write uses it. Thus a value of the notation never goes into the source.
    val fromLook = look.map(_.single(attr.attrId)).distinct
    inputRow(
      attr = attr -> inputType,
      inputVar = inputVar,
      default = fromLook.map(_.getOrElse(attr.default.toString)),
      label = label,
      placeholder = placeholder,
      hidden = hidden,
      unit = unit
    ).copy(
      effect = effectOf(attr),
      sourceNote = RowBuilder.notationNote(inputVar.signal, attr.attrId, look)
        .combineWithFn(sources)((fromNotation, s) => s.notes.get(attr.attrId).orElse(fromNotation))
        .distinct,
      notationValue = look.map(_.values.statuses.getOrElse(attr.attrId, Missing)).distinct,
      resettable = sources.map(_.isResettable(attr.attrId)).distinct,
      replacesStatement = sources.map(_.replacesStatement(attr.attrId)).distinct
    )

object RowBuilder:

  /** The note of a row that shows a value of the notation: the source has no value for the selection, and the
    * notation gives one value to the whole selection.
    */
  def notationNote(
      source: Signal[AttrValueWithStatus],
      attrId: AttributeId,
      look:   Signal[LookValues]
  ): Signal[Option[String]] =
    source
      .combineWithFn(look): (value, l) =>
        val sourceHasNone = value match
          case Missing => true
          case _       => false
        Option.when(sourceHasNone && l.single(attrId).isDefined)(s"From the ${l.notation} notation.")
      .distinct

  def simpleInputVar(
      attrId:  AttributeId,
      updates: Var[AttributeUpdates],
      onReset: Option[String] = None
  ): Var[AttrValueWithStatus] =
    updates.zoomLazy(_.statuses.getOrElse(attrId, Missing)): (attrs, value) =>
      val written = attrs + (attrId -> (
        value match
          case Missing => onReset.fold(value)(v => Single(AttrValue(v)))
          case _       => value
      ))
      // A new shape replaces the kept Mermaid name of the shape.
      MermaidShapes.afterRowWrite(written, attrId)

  def inputRow(
      attr:        (DotAttribute[?], InputType),
      inputVar:    Var[AttrValueWithStatus],
      default:     Signal[String],
      label:       Option[String] = None,
      placeholder: Option[String] = None,
      hidden:      Option[Signal[Boolean]] = None,
      unit:        Option[String] = None
  ): InputAttribute =
    attr match
      case (attr: DotAttribute[?], it: InputType) =>
        InputAttribute(
          attrId = attr.attrId,
          unit = unit,
          label = label.getOrElse(attr.label),
          placeholder = placeholder.getOrElse(attr.placeholderText),
          inputType = it,
          inputVar = inputVar,
          options = attr.valuesWithLabel.map((l, v) => RowOption(l, Single(AttrValue(v.toString)), None)).toSeq,
          default = default,
          hidden = hidden.getOrElse(Signal.fromValue(false))
        )
