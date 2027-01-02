package org.jpablo.graphexplorer.viewer.widgets

import org.jpablo.graphexplorer.Mods
import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabels, LabelSyntax, LabelText, TextUtils}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.{InputAttribute, RowOption}
import org.jpablo.graphexplorer.viewer.domUtils.autocomplete
import org.jpablo.graphexplorer.viewer.color.ColorFormat
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow
import org.jpablo.graphexplorer.viewer.graph.ValueSource
import org.jpablo.graphexplorer.viewer.models.AttrStatus.*
import org.jpablo.graphexplorer.viewer.models.AttributeId
import org.jpablo.graphexplorer.viewer.widgets
import org.jpablo.graphexplorer.viewer.widgets.Icons.*
import org.scalajs.dom
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.*

def Select(
    placeholderText: Option[String],
    options:         Seq[(String, String)],
    mods:            Mods*
) =
  select(
    cls := "select select-xs",
    placeholderText.map(option(_, disabled := true, selected := true)),
    options.map((name, id) => option(name, value := id)),
    mods
  )

/** Bare daisyUI select for call sites that build their own `option` children
  * ([[Select]] above is the (name, id)-pairs convenience). */
def SelectBox(mods: Mods*) =
  select(cls := "select", mods)

/** Bare daisyUI input for call sites that set the type and the size
  * themselves (the size and number fields of the label format toolbar). */
def InputField(mods: Mods*) =
  input(cls := "input", mods)

/** The select family's variant tokens — the one spelling, per WidgetPolicySpec.
  * Call sites compose these instead of writing `select-*` strings. */
object SelectVariant:
  val xs: Mods    = cls := "select-xs"
  val sm: Mods    = cls := "select-sm"
  val ghost: Mods = cls := "select-ghost"

/** The input family's variant tokens (see [[SelectVariant]]). */
object InputVariant:
  val xs: Mods    = cls := "input-xs"
  val sm: Mods    = cls := "input-sm"
  val ghost: Mods = cls := "input-ghost"

  /** The error look (a red border) while `on` is true. */
  def error(on: Signal[Boolean]): Mod[HtmlElement] = cls("input-error") <-- on

/** Bare daisyUI textarea for call sites that set the size themselves (the
  * notes box of the Diagram panel). */
def TextAreaField(mods: Mods*) =
  textArea(cls := "textarea", mods)

/** The textarea family's variant tokens (see [[SelectVariant]]). */
object TextAreaVariant:
  val xs: Mods = cls := "textarea-xs"

/** daisyUI's boxed input: a `label.input` that lays out icons/affixes around a
  * `grow` inner input (the library search). */
def InputBox(mods: Mods*) =
  label(cls := "input", mods)

/** daisyUI range slider (the 3D layout knobs). The caller wires bounds,
  * step and binding; layout classes compose via mods. */
def RangeSlider(mods: Mods*) =
  input(tpe := "range", cls := "range range-xs", mods)

/** daisyUI toggle bound to a Boolean Var (the preferences switches). */
def Toggle(flag: Var[Boolean], mods: Mods*): Input =
  Toggle(flag.signal, flag.set, mods)

/** The same switch for a value that the caller computes, for example from an `Option`. */
def Toggle(on: Signal[Boolean], set: Boolean => Unit, mods: Mods*): Input =
  input(
    tpe := "checkbox",
    cls := "toggle toggle-sm",
    checked <-- on,
    onChange.mapToChecked --> set,
    mods
  )

/** The label dialogs' multi-line input (the v5 default border applies). */
def DialogTextArea(mods: Mods*) =
  textArea(cls := "textarea w-full", mods)

/** Single-line dialog input (the rename dialog). */
def DialogInput(mods: Mods*) =
  input(tpe := "text", cls := "input w-full", mods)

/** Class-driven daisyUI swap: the two icons cross-fade with a rotate as `active`
  * flips — no checkbox nested inside the caller's button, which the input-driven
  * swap idiom would require. */
def SwapIcon(active: Signal[Boolean], onIcon: String, offIcon: String) =
  span(
    cls := "swap swap-rotate",
    cls("swap-active") <-- active,
    span(cls := s"swap-on $onIcon"),
    span(cls := s"swap-off $offIcon")
  )

/** daisyUI `filter`: one radio chip per option, `None` = unfiltered; the
  * component's reset button restores All. Options are enumerated by the caller,
  * so a new value gets a chip without touching this widget. */
def FilterChips[A](
    groupName:  String,
    options:    Seq[A],
    labelOf:    A => String,
    selected:   Var[Option[A]],
    resetTitle: String = "All"
)(using CanEqual[A, A]) =
  form(
    cls := "filter flex-nowrap",
    input(
      cls   := "btn btn-sm btn-square",
      tpe   := "reset",
      value := "×",
      title := resetTitle,
      onClick --> (_ => selected.set(None))
    ),
    options.map: opt =>
      input(
        cls      := "btn btn-sm",
        tpe      := "radio",
        nameAttr := groupName,
        org.jpablo.graphexplorer.viewer.domUtils.ariaLabel := labelOf(opt),
        checked <-- selected.signal.map(_.contains(opt)),
        onChange.mapTo(Some(opt)) --> selected
      )
  )

/** A joined run of icon buttons acting as a radio group: exactly one is pressed
  * at a time, and pressing it again changes nothing. For mode switchers (the
  * library's cards/rows toggle) where the vocabulary is icons, not words —
  * unlike [[FilterChips]] there is no "none of these" state to reset to.
  */
def IconRadioGroup[A](
    options:  Seq[(A, String, String)], // (value, bootstrap icon, accessible label)
    selected: Var[A]
)(using CanEqual[A, A]) =
  div(
    cls := "join",
    options.map: (value, icon, label) =>
      button(
        typ   := "button",
        cls   := "join-item btn btn-sm btn-square",
        title := label,
        org.jpablo.graphexplorer.viewer.domUtils.ariaLabel := label,
        cls("btn-active") <-- selected.signal.map(_ == value),
        i(cls := icon),
        onClick --> (_ => selected.set(value))
      )
  )

def popupCardMenuButton(row: InputAttribute, rowOption: RowOption) =
  div(
    cls := "p-1",
    cls("gx-option-on bg-base-200") <-- row.isSelected(rowOption),
    rowOption.title.fold(title := rowOption.name)(t => title <-- t),
    dataAttr("gx-option") := rowOption.value.toString,
    rowOption.elem.fold(span(rowOption.name))(elem => elem()),
    onClick.mapTo(rowOption.value) --> row.inputVar
  )

/** The card of the options of a row. Put it in the `.dropdown` wrapper, after the trigger.
  *
  * Each selection makes the rows again, and one palette has hundreds of elements. Thus the card makes its options when it
  * opens for the first time, and keeps them. CSS opens the card while the focus is in the wrapper, so the arrival of the
  * focus is the open. The focus event makes the options at once, and the first frame of the card has them.
  *
  * @param open true when the wrapper has the class `dropdown-open`: the card then shows with no focus
  */
def PopupCard(
    row:       InputAttribute,
    options:   Seq[AttributeRow.RowOption],
    cardClass: Option[String] = None,
    open:      Boolean = false
): Modifier[HtmlElement] =
  val opened = Var(open)
  Seq(
    // The capture phase, because a focus event does not bubble.
    onFocus.useCapture.mapTo(true) --> opened,
    div(
      tabIndex := 0,
      cls      := "dropdown-content card card-xs popup-card",
      // extra style
      cardClass.map(cc => cls := cc),
      div(
        cls := "card-body p-0",
        ul(
          tabIndex := 0,
          cls      := "p-0 m-0 menu menu-horizontal [&:before]:hidden",
          children <-- opened.signal.distinct.map(isOpen => if isOpen then options.map(optionItem(row, _)) else Seq.empty)
        )
      )
    )
  )

/** One option of a menu of a row. An option with no effect on the selection hides (ADR 0005). */
private def optionItem(row: InputAttribute, option: RowOption) =
  li(cls("hidden") <-- option.shown.map(!_), popupCardMenuButton(row, option))

/** True when the context hides each option of `options` (ADR 0005). */
private def allHidden(options: Seq[RowOption]): Signal[Boolean] =
  if options.isEmpty then Signal.fromValue(false)
  else Signal.combineSeq(options.map(_.shown)).map(!_.exists(identity)).distinct

/** A menu with a horizontal layout, with the last item being a dropdown menu.
  */
def MenuWithExtraDropdown(row: InputAttribute, initial: Int, dir: MenuDirection, cardClass: Option[String] = None) =
  val initialOptions = row.options.take(initial)
  val extraOptions   = row.options.drop(initial)
  ul(
    tabIndex               := 0,
    cls                    := s"menu-with-extra-dropdown menu menu-horizontal bg-base-100 rounded-box p-0",
    cls("justify-between") := extraOptions.nonEmpty,
    for option <- initialOptions yield optionItem(row, option),
    li(
      cls := "justify-center",
      // The "more" button hides when the context hides each option behind it (ADR 0005).
      cls("hidden") <-- allHidden(extraOptions),
      // ----- dropdown -----
      div(
        cls := s"dropdown dropdown-bottom p-0 m-0",
        // TailwindCSS classes seem to have issues with dynamic strings, so we add the cases we need here.
        cls("dropdown-start") := dir == MenuDirection.start,
        cls("dropdown-end")   := dir == MenuDirection.end,
        if extraOptions.isEmpty then emptyMod
        else
          Seq(
            // "more" button
            div(tabIndex := 0, role := "button", cls := "btn btn-ghost btn-xs px-1", i().threeDotsVertical),
            PopupCard(row, extraOptions, cardClass)
          )
      )
    )
  )

def DropdownWithCurrentValue(row: InputAttribute, dir: MenuDirection, cardClass: Option[String] = None, open: Boolean = false) =
  div(
    cls := s"menu dropdown dropdown-bottom p-0 m-0",
    cls("dropdown-open") := open,
    // TailwindCSS classes seem to have issues with dynamic strings, so we add the cases we need here.
    cls("dropdown-start") := dir == MenuDirection.start,
    cls("dropdown-end")   := dir == MenuDirection.end,
    if row.options.isEmpty then emptyMod
    else
      Seq(
        // current value button
        div(
          tabIndex := 0,
          role     := "button",
          cls      := "btn btn-ghost btn-xs p-1 ml-1",
          row.triggerGlyph match
            // Identity trigger (the Docs/Canva idiom): a glyph naming WHAT the row
            // colors, over a bar showing the CURRENT color — legible without hover.
            // The menu keeps its plain swatch grid; only the trigger needs identity.
            case Some(glyph) =>
              div(
                cls := "gx-color-trigger",
                glyph(),
                div(
                  cls := "gx-color-bar",
                  cls("gx-color-bar-none") <-- row.combineDefaultString.map(v => v == "none" || v.isEmpty),
                  styleAttr <-- row.combineDefaultString.map { v =>
                    if v == "none" || v.isEmpty then ""
                    else
                      scala.util
                        .Try(s"background-color: ${ColorFormat.toHex(ColorFormat.fromString(v)).value}")
                        .getOrElse("")
                  }
                )
              )
            case None => child <-- row.selectedOption,
          TriggerName(row)
        ),
        PopupCard(row, row.options, cardClass, open)
      )
  )

/** The name of the current value in the trigger of a row, beside its picture.
  *
  * Only a theme whose fields are wide enough shows it (`islands`). The other themes hide it (`.gx-trigger-name` in
  * style.scss), and the trigger stays an icon.
  */
private def TriggerName(row: InputAttribute): Modifier.Base =
  child.maybe <-- row.selectedName.distinct.map(_.map(name => span(cls := "gx-trigger-name", title := name, name)))

def DropdownForRow(row: InputAttribute) =
  Dropdown(
    // Names the TRIGGER. The row's caption beside it is a sibling div rather than a
    // `<label>` (see AttributesViewRow), and the element this returns is a role-less
    // wrapper, so a name left out there reaches nothing — the button announces as
    // "button", with the attribute it edits nowhere in its name.
    title = aria.label := row.label,
    // The menu offers only the options with an effect on the selection (ADR 0005).
    options = Signal
      .combineSeq(row.options.map(o => o.shown.map(o -> _)))
      .map(_.collect { case (o, true) => o })
      .distinct
      .map(_.map(o =>
        MenuOption(
          elem = o.elem.getOrElse(() => span(o.name))(),
          value = o.value,
          description = Some(o.name),
          shortcut = None
        )
      )),
    onPick = _ --> (attrValue => row.inputVar.set(attrValue)),
    icon = Seq[Modifier.Base](child <-- row.selectedOption, TriggerName(row)),
    optionKey = Some(_.toString),
    place = MenuPlace.belowCenter
  )

/** A button with a card of controls. The card is open while the focus is in it, so a person can work in it. A list of
  * commands is a [[Dropdown]].
  */
def DropdownHeader(
    title: Modifier.Base,
    icon:  Modifier.Base = i(cls := "bi bi-chevron-down"),
    join:  Boolean = false,
    body:  HtmlElement
) =
  div(
    cls := "dropdown",
    div(
      tabIndex         := 0,
      role             := "button",
      cls              := "btn whitespace-nowrap btn-ghost p-1 ml-1",
      cls("join-item") := join,
      title,
      icon
    ).tiny,
    // The panel has to be focusable, or it closes the moment you touch anything in it that
    // is not itself focusable -- a row label, a card's padding, the gap between controls.
    // daisyUI opens on `:focus-within`, so "open" means focus is somewhere in this subtree;
    // a click on an inert child hands focus to <body> and the panel disappears mid-gesture.
    // PopupCard already did this; DropdownHeader was the one that did not.
    body.amend(cls := "dropdown-content", tabIndex := 0)
  )

def SelectWithValue(
    row:  InputAttribute,
    mods: Mods*
) =
  // TODO: use the SelectionAttrValue.Missing state (perhaps with a placeholder)
  // With `noValue`, the first option stands for no value: it shows what the drawer does then, and a pick of it
  // removes the value (ADR 0005).
  val noValueKey = ""
  select(
    cls := "select select-xs",
    cls := s"cls-${row.attrId}",
    row.noValue.map(text => option(value := noValueKey, child.text <-- text)),
    row.options.map(o => option(o.name, value := o.value.toString)),
    controlled(
      value <-- row.combineDefault.map: (v, d) =>
        if row.noValue.isDefined && v == Missing then noValueKey else row.optionOf(v.getOrElse(d).toString),
      onChange.mapToValue.map(v => if row.noValue.isDefined && v == noValueKey then Missing else Single(AttrValue(v))) -->
        row.inputVar
    ),
    mods
  )

/** The label of a text box at the start of an edit (see [[LabelSyntax.typed]]). An edit starts when the text box gets the
  * focus. The label stays after the focus leaves, because the last text can come to the label after a pause.
  *
  * @param stored the stored label. It is also the start of an edit in a text box that got no focus event.
  */
private final class EditStart(stored: Signal[LabelText]):
  private val atFocus = Var(Option.empty[LabelText])

  /** Put it on the text box. */
  val onStart: Modifier[HtmlElement] = onFocus(_.sample(stored).map(Some(_))) --> atFocus

  val label: Signal[LabelText] = atFocus.signal.combineWithFn(stored)((start, now) => start.getOrElse(now))

def InputWithValue(
    row:      InputAttribute,
    setFocus: Boolean = false
) =
  val extra =
    row.inputType match
      case InputType.number(start, end, step) =>
        Seq(
          cls      := s"input input-xs text-right",
          minAttr  := start.map(_.toString).getOrElse(""),
          maxAttr  := end.map(_.toString).getOrElse(""),
          stepAttr := step.map(_.toString).getOrElse("")
        )
      case InputType.range(start, end, step) =>
        Seq(
          cls      := "range range-xs input-ghost",
          minAttr  := start.map(_.toString).getOrElse(""),
          maxAttr  := end.map(_.toString).getOrElse(""),
          stepAttr := step.map(_.toString).getOrElse("")
        )
      case _ => Seq(cls := s"input input-xs input-ghost hover")

  val colorType = row.combineDefaultString.map(ColorFormat.fromString)

  // While we get a better color selector, approximate by removing the alpha channel
  // A number field is empty when the selection has different values, and its placeholder says it. A track always has a
  // position, and that is the default.
  val isMixed = row.inputType match
    case _: InputType.number => row.hasMultipleValues.distinct
    case _                   => Signal.fromValue(false)
  val valueSignal = row.inputType match
    case InputType.color     => colorType.map(c => ColorFormat.toHexNoAlpha(c).value)
    case _: InputType.number => row.combineDefaultString.combineWithFn(isMixed)((value, mixed) => if mixed then "" else value)
    case _                   => row.combineDefaultString

  // While we get a better color selector, use a text input for named colors
  val inputType = row.inputType match
    case _: InputType.number => "number"
    case _: InputType.range  => "range"
    case _                   => row.inputType.toString

  val binding: Modifier[Input] = row.inputType match
    case InputType.text => oneLineText(row)
    case _ =>
      Seq(
        value <-- valueSignal,
        onInput.mapToValue.map(v => Single(AttrValue(v)))(_.throttle(50)) --> row.inputVar
      )

  input(
    // A signal writes the type after the input is in the page. WebKit then computes the style of the page each time.
    tpe := inputType,
    placeholder <-- isMixed.map(mixed => if mixed then AttributeRow.mixedName else row.placeholder),
    binding,
    if setFocus then onMountFocus else emptyMod,
    extra
  )

/** Connects a one-line text box to the value of `row`. The box shows each escape as it is in the source, and a line
  * break as `\n`. The text of an HTML-like label stays as it is. The rule is the same for each format of the diagram.
  *
  * A label and the name of an arrow keep their form (see [[LabelSyntax.typed]]). Each other value, for example a URL,
  * is a string, also when it has tags, because the DOT printer writes it as a quoted string.
  *
  * The box writes at each key. For the typed text `a\`, the stored value is `a\\`. The box then keeps the typed text,
  * because that text already gives the stored value. Thus the person can continue with `a\l`. The box shows each other
  * new value, also while it has the focus. When the focus leaves the box, the box shows the stored value.
  */
private def oneLineText(row: InputAttribute): Modifier[Input] =
  val isLabel = HtmlLabels.acceptsHtml(row.attrId.value)

  def toText(value: AttrValue): LabelText =
    val html = isLabel && HtmlLabels.isHtml(value)
    LabelText(if html then value.toString else TextUtils.oneLineEscapes(value.toString), html)

  def toStored(label: LabelText): AttrValue =
    val stored = if label.html then label.text else TextUtils.storeEscapes(label.text, keepsControls = true)
    if isLabel then HtmlLabels.labelValue(stored, label.html) else AttrValue(stored)

  def typed(text: String, start: LabelText): LabelText =
    if isLabel then LabelSyntax.Plain.typed(text, start) else LabelText(text, html = false)

  val shown     = row.combineDefault.map((label, default) => toText(label.getOrElse(AttrValue(default))))
  val editStart = EditStart(shown)
  inContext: box =>
    Seq(
      value <-- shown.map: label =>
        if toStored(label.copy(text = box.ref.value)) == toStored(label) then box.ref.value else label.text,
      value <-- box.events(onBlur).sample(shown).map(_.text),
      editStart.onStart,
      onInput.mapToValue(_.throttle(50).withCurrentValueOf(editStart.label)) --> { (text, start) =>
        row.inputVar.set(Single(toStored(typed(text, start))))
      }
    )

/** The text of the label of `row`, in more than one line. Each read and each write uses the current `syntax`, and the label
  * keeps its form (see [[LabelSyntax.typed]]).
  */
def TextAreaWithValue(
    row:      InputAttribute,
    syntax:   Signal[LabelSyntax],
    default:  String = "",
    setFocus: Boolean = false
) =
  val shown = row.inputVar.signal.combineWithFn(syntax)((label, current) => current.toText(label.getOrElse(AttrValue(default))))
  val editStart = EditStart(shown)
  textArea(
    cls         := "textarea textarea-xs min-h-[2rem] h-auto w-full p-1",
    placeholder := row.placeholder,
    value <-- shown.map(_.text),
    editStart.onStart,
    onInput.mapToValue(_.debounce(300).withCurrentValueOf(syntax, editStart.label)) --> { (text, current, start) =>
      row.inputVar.set(Single(current.toLabel(current.typed(text, start))))
    },
    if setFocus then onMountFocus else emptyMod
  )

def Checked(row: InputAttribute) =
  input(
    cls         := "toggle toggle-xs",
    tpe         := InputType.checkbox.toString,
    placeholder := row.placeholder,
    controlled(
      checked <-- row.combineDefaultBoolean,
      onInput.mapToChecked.map(b => Single(AttrValue(b.toString))) --> row.inputVar
    )
  )

/** The switch of a panel row for a value that is not an attribute of the source. It has the look of [[Checked]]. */
def RowSwitch(on: Var[Boolean], name: String): Input =
  input(
    typ        := "checkbox",
    cls        := "toggle toggle-xs",
    aria.label := name,
    controlled(checked <-- on, onClick.mapToChecked --> on)
  )

/** "This attribute is set, and this puts it back." The ONE marker for undoing a single
  * attribute, wherever an attribute is edited: a bare control in the toolbar, a row in a
  * popup card, a row in the side panel.
  *
  * There used to be two — this dot on toolbar controls and a small `×` in every panel and
  * card row — which left `×` meaning both "reset this one" and, at the end of the bar and
  * three sizes larger, "reset ALL of them". One symbol for a one-attribute undo and a
  * wipe-everything is the wrong thing to be ambiguous about, so the dot took the singular
  * job and `×` keeps only the plural one.
  *
  * A dot rather than a glyph because it does two things at once: it REPORTS that the
  * attribute differs from its default (the row's bold label says the same thing, but a
  * bare toolbar control has no label to bolden), and it undoes it. Sizing follows from
  * that: 8px of ink, because a status light that shouts is a status light you stop
  * reading — but a 16px target around it, because 8px is not a thing anyone can hit.
  */
def ResetMarker(row: InputAttribute): Button =
  button(
    cls        := "attr-changed",
    typ        := "button",
    title      := s"Reset ${row.label}",
    aria.label := s"Reset ${row.label}",
    // stopPropagation: in the toolbar this sits INSIDE the control it resets, and a click
    // that reached the control behind it would open the dropdown it belongs to.
    onClick.stopPropagation --> { (ev: dom.MouseEvent) =>
      // The marker exists only while the row is changed, so resetting deletes the very
      // element the click just focused and focus lands on <body>. Inside a dropdown that
      // shuts the card mid-edit: daisyUI keeps a panel open on `:focus-within`, so undoing
      // one attribute took the panel with it.
      //
      // The panel is focusable for exactly this reason (see DropdownHeader) — but it has to
      // be focused BEFORE the write, not after. A closed panel is `display: none`, and a
      // display:none element cannot take focus; wait until the marker is gone and the panel
      // is already closed, and there is nothing left to focus. Move first, then write.
      // Outside a dropdown `closest` finds nothing and this is a no-op.
      Option(ev.currentTarget.asInstanceOf[dom.Element].closest(".dropdown-content"))
        .foreach(_.asInstanceOf[dom.HTMLElement].focus())
      row.inputVar.set(Missing)
    }
  )

/** Marks a row that shows a value which the selection does not have itself: a hollow ring, where a set value has a filled
  * dot. The value comes from the notation of the diagram (ADR 0006) or from a default statement of the DOT text (ADR
  * 0007), and the tooltip says which. The ring is not a button, because the selection has nothing to reset. A value that a
  * person sets wins, and the filled dot then resets it to this value.
  */
def SourceMarker(row: InputAttribute): Modifier[HtmlElement] =
  child.maybe <-- row.sourceNote.map(_.map(note => span(cls := "attr-inherited", title := note, aria.label := note)))

/** Opens the default statement that gives the value of a row. */
type OpenDefault = (AttributeId, ValueSource.Statement) => Unit

/** The source of the value of a row, as a line of text under the name of the row, for example "from Front". A click opens
  * the default statement. A row with an own value, or with the default of the drawer, has no such line.
  */
private def RowOriginLine(row: InputAttribute, open: OpenDefault): Modifier[HtmlElement] =
  child.maybe <-- row.origin.map(_.map: origin =>
    val text = s"from ${origin.name}"
    origin.statement match
      case Some(statement) =>
        button(
          typ   := "button",
          cls   := "gx-row-origin",
          title := s"${origin.note} Click to see and change it.",
          text,
          onClick --> (_ => open(row.attrId, statement))
        )
      case None => span(cls := "gx-row-origin", title := origin.note, text)
  )

/** The name of a row, with its marks.
  *
  * @param openDefault
  *   when it is defined, the row says where its value comes from in words ([[RowOriginLine]]). Else a ring says it
  *   ([[SourceMarker]]), for a card with little space.
  */
def InputLabelWithResetButton(row: InputAttribute, openDefault: Option[OpenDefault] = None): Div =
  // A notation can also give different values to the selection, where the source has none (ADR 0006).
  // In the inspector, the field itself says it when it can, so the row does not say it two times.
  val multipleValues =
    if openDefault.isDefined && row.inputType.saysMixed then Signal.fromValue(false) else row.hasMultipleValues
  val resettable = row.isChanged
  val inherited  = if openDefault.isDefined then Signal.fromValue(false) else row.sourceNote.map(_.isDefined)
  div(
    cls := "flex items-center justify-start text-nowrap",
    // The label column is fixed width, so a long name truncates — hover has to give it
    // back. It also names the DOT attribute behind the row: the panel deliberately uses
    // plainer words than Graphviz does, and someone who came here knowing `concentrate`
    // still needs a way to find it.
    div(title := s"${row.label} — ${row.attrId}", cls("font-bold") <-- row.isChanged, row.label),
    div(
      cls("w-6 flex items-center justify-center") <--
        multipleValues.combineWithFn(resettable, inherited)(_ || _ || _),
      child(span(title := s"Multiple values", i(cls := "bi bi-exclamation-triangle text-warning"))) <-- multipleValues,
      child(ResetMarker(row)) <-- resettable,
      Option.when(openDefault.isEmpty)(SourceMarker(row))
    ),
    openDefault.map(RowOriginLine(row, _))
  )

def Search(mods: Mods*): Input =
  input(
    tpe := InputType.search.toString,
    cls := "input  input-xs input-primary",
    mods
  )

def LabeledCheckbox(
    id:         String,
    labelStr:   String,
    isChecked:  Var[Boolean],
    isDisabled: Signal[Boolean] = Signal.fromValue(false),
    toggle:     Boolean = true
) =
  // daisyUI 5: a `label.label` wraps the text and the control directly — the
  // `form-control` wrapper div and the `label-text` class died with v4 (both
  // were dead CSS here since the v5 upgrade).
  label(
    forId := id,
    cls   := "label cursor-pointer",
    span(cls := "pr-1", labelStr),
    input(
      idAttr       := id,
      autocomplete := "off",
      tpe          := InputType.checkbox.toString,
      disabled <-- isDisabled,
      cls := (if toggle then "toggle toggle-xs" else "checkbox checkbox-xs"),
      controlled(checked <-- isChecked, onClick.mapToChecked --> isChecked)
    )
  )
