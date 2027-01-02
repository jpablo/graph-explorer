package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.Mods
import org.jpablo.graphexplorer.viewer.color.ColorFormat
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.{InputAttribute, RowOption}
import org.jpablo.graphexplorer.viewer.models.AttrValueWithStatus
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.MenuOption
import org.scalajs.dom
import org.scalajs.dom.KeyValue

/** The picker of a row: a button with the current value, and the list of the options.
  *
  * The options are in the page only while the list is open. Each selection makes the rows again, and one palette has
  * hundreds of elements.
  */
def RowPicker(row: InputAttribute, layout: MenuLayout): Div =
  OptionsMenu(
    row,
    row.options,
    layout,
    RowChoice(row, row.label, row.currentName),
    // A palette always has an option to offer. Without this rule, each selection observes each option of each palette.
    isEmpty = if layout == MenuLayout.Rows then noneShown(row.options) else Signal.fromValue(false)
  )(
    row.triggerGlyph match
      // Identity trigger (the Docs/Canva idiom): a glyph that names WHAT the row colors, over a bar with the CURRENT
      // color. Thus the trigger is clear with no tooltip.
      case Some(glyph) => ColorTrigger(row, glyph())
      case None        => child <-- row.selectedOption
    ,
    TriggerName(row)
  )

/** The first `initial` options of a row, side by side, and a picker with the others.
  *
  * The options are a radio group. The left and right keys move the focus, and Enter or Space selects the option. A group of
  * radio buttons of the browser selects at each move of the focus. Here, each selection changes the source, so a walk
  * through the options would make an undo step for each one.
  *
  * @param more the layout of the options behind the "more" button
  */
def OptionTrack(row: InputAttribute, initial: Int, more: MenuLayout): HtmlElement =
  val (first, extra) = row.options.splitAt(initial)
  // The option that has the focus.
  val focused = Var(Option.empty[Int])
  val shown   = Signal.combineSeq(first.map(_.shown)).map(_.toVector)
  val current = CurrentRow(row, first)
  // The one option that the Tab key finds: the one with the focus, or the current one, or the first one.
  val tabStop = focused.signal.combineWithFn(current, shown): (focused, current, shown) =>
    focused.orElse(current.filter(i => shown.lift(i).contains(true))).getOrElse(shown.indexOf(true))

  def item(option: RowOption, index: Int): HtmlElement =
    val isCurrent = current.map(_.contains(index)).distinct
    li(
      role := "none",
      // An option with no effect on the selection hides (ADR 0005).
      cls("hidden") <-- option.shown.map(!_),
      div(
        role := "radio",
        cls  := "p-1",
        cls("gx-option-on bg-base-200") <-- isCurrent,
        aria.checked <-- isCurrent.map(_.toString),
        title <-- option.fullName,
        aria.label <-- option.fullName,
        tabIndex <-- tabStop.map(stop => if stop == index then 0 else -1).distinct,
        dataAttr("gx-option") := option.value.toString,
        option.picture,
        onFocus.mapTo(Some(index)) --> focused,
        onBlur.mapTo(None) --> focused,
        onClick.mapTo(option.value) --> row.inputVar
      )
    )

  def handleKey(group: dom.Element)(e: dom.KeyboardEvent, shown: Vector[Boolean]): Unit =
    val places = shown.indices.filter(shown)
    val at     = focused.now().map(places.indexOf).filter(_ >= 0)
    if MenuOpening.isPlain(e) then
      e.key match
        case KeyValue.ArrowLeft | KeyValue.ArrowRight | KeyValue.Home | KeyValue.End if at.isDefined =>
          e.preventDefault()
          MenuKeys.move(e.key, at, places.size, columns = places.size.max(2)).foreach: next =>
            group.querySelectorAll("[role=radio]")(places(next)) match
              case option: dom.HTMLElement => MenuOpening.focus(option)
              case _                       => ()
        case KeyValue.Enter | " " =>
          at.foreach: at =>
            e.preventDefault()
            row.inputVar.set(first(places(at)).value)
        case _ => ()

  ul(
    role                   := "radiogroup",
    aria.label             := row.label,
    cls                    := "menu-with-extra-dropdown menu menu-horizontal bg-base-100 rounded-box p-0",
    cls("justify-between") := extra.nonEmpty,
    for (option, index) <- first.zipWithIndex yield item(option, index),
    Option.when(extra.nonEmpty)(MoreOptions(row, extra, more)),
    inContext(group => onKeyDown.compose(_.withCurrentValueOf(shown)) --> handleKey(group.ref).tupled)
  )

/** The last place of a track: a picker with the options that have no place of their own. When the current value is one of
  * them, the button shows it. Else no part of the track says what the value is.
  */
private def MoreOptions(row: InputAttribute, extra: Seq[RowOption], layout: MenuLayout): HtmlElement =
  val current = CurrentRow(row, extra).map(_.map(extra))
  val name    = s"${row.label}, more"
  li(
    role := "none",
    cls  := "justify-center",
    // The button hides when the context hides each option behind it (ADR 0005).
    cls("hidden") <-- noneShown(extra),
    OptionsMenu(
      row,
      extra,
      layout,
      RowChoice(row, name, current.map(_.fold("")(_.name))),
      isEmpty = Signal.fromValue(false)
    )(
      title <-- current.map(_.fold("More options")(_.name)),
      child <-- current.map(_.fold(i(cls := "bi bi-three-dots-vertical"))(option => span(option.picture)))
    ).amend(cls := "gx-track-more p-0 m-0", cls("gx-option-on") <-- current.map(_.isDefined))
  )

/** A button with the list of `options`. A pick writes the value of the row. */
private def OptionsMenu(
    row:     InputAttribute,
    options: Seq[RowOption],
    layout:  MenuLayout,
    choice:  MenuChoice[AttrValueWithStatus],
    isEmpty: Signal[Boolean]
)(face: Mods*): Div =
  MenuButton[AttrValueWithStatus](
    offered(options, layout),
    onPick = _ --> (value => row.inputVar.set(value)),
    menuCls = "",
    optionKey = Some(_.toString),
    place = MenuPlace.belowFit,
    layout = layout,
    closeOnPick = true,
    onOpen = () => (),
    choice = Some(choice),
    isEmpty = Some(isEmpty)
  )(
    cls := "btn btn-ghost btn-xs whitespace-nowrap p-1 ml-1",
    face
  )

/** The lines of a list: only the options with an effect on the selection (ADR 0005). */
private def offered(options: Seq[RowOption], layout: MenuLayout): Signal[Seq[MenuEntry[AttrValueWithStatus]]] =
  Signal
    .combineSeq(options.map(o => o.shown.combineWithFn(o.fullName)((shown, name) => Option.when(shown)(o -> name))))
    .map(_.flatten)
    .distinct
    .map(_.map: (option, name) =>
      MenuOption(
        elem = if layout == MenuLayout.Rows then pictureAndName(option) else option.picture,
        value = option.value,
        description = Some(name)
      ))

private def pictureAndName(option: RowOption): Modifier.Base =
  Seq[Modifier.Base](
    option.elem.map(picture => span(cls := "gx-menu-picture", picture())),
    span(cls := "gx-menu-text", option.name)
  )

/** The choice of a picker of the row `row`. */
private def RowChoice(row: InputAttribute, name: String, valueName: Signal[String]): MenuChoice[AttrValueWithStatus] =
  MenuChoice(
    name = name,
    valueName = valueName,
    isCurrent = row.combineDefaultString.combineWithFn(row.hasMultipleValues): (value, multiple) =>
      (option: AttrValueWithStatus) => !multiple && option.exists(_.toString == value),
    code = value => Option.when(row.triggerGlyph.isDefined)(value.toOption.fold("")(_.toString)).filter(_.startsWith("#"))
  )

/** The index of the option of `options` that is the value of `row`. Different values give no option. */
private def CurrentRow(row: InputAttribute, options: Seq[RowOption]): Signal[Option[Int]] =
  row.combineDefaultString
    .combineWithFn(row.hasMultipleValues): (value, multiple) =>
      Option.unless(multiple)(options.indexWhere(_.hasValue(value))).filter(_ >= 0)
    .distinct

/** True when the context hides each option of `options` (ADR 0005). */
private def noneShown(options: Seq[RowOption]): Signal[Boolean] =
  Signal.combineSeq(options.map(_.shown)).map(!_.exists(identity)).distinct

/** The glyph of a color row over a bar with its current color. */
private def ColorTrigger(row: InputAttribute, glyph: Modifier.Base): HtmlElement =
  div(
    cls := "gx-color-trigger",
    glyph,
    div(
      cls := "gx-color-bar",
      cls("gx-color-bar-none") <-- row.combineDefaultString.map(v => v == "none" || v.isEmpty),
      styleAttr <-- row.combineDefaultString.map: v =>
        if v == "none" || v.isEmpty then ""
        else
          scala.util
            .Try(s"background-color: ${ColorFormat.toHex(ColorFormat.fromString(v)).value}")
            .getOrElse("")
    )
  )

/** The name of the current value in the trigger of a row, beside its picture.
  *
  * Only a theme whose fields are wide enough shows it (`islands`). The other themes hide it (`.gx-trigger-name` in
  * style.scss), and the trigger stays an icon.
  */
private def TriggerName(row: InputAttribute): Modifier.Base =
  child.maybe <-- row.selectedName.distinct.map(_.map(name => span(cls := "gx-trigger-name", title := name, name)))
