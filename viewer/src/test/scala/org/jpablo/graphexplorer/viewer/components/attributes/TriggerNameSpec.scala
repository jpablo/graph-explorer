package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.{InputAttribute, RowOption}
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.components.attributes.views.VerticalAttributesView
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.FillColor
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttributeUpdates}
import org.jpablo.graphexplorer.viewer.notation.LookValues
import org.jpablo.graphexplorer.viewer.settings.Kind
import org.jpablo.graphexplorer.viewer.widgets.InputType
import org.scalajs.dom

/** The trigger of a row gives the name of its value beside its picture (`.gx-trigger-name`, the theme `islands`).
  *
  *   - A value with a picture has its name beside the picture.
  *   - A value that the trigger already shows as text has no name, so the text does not show two times.
  *   - A color that is not in the palette has its raw value as its name.
  *   - The name follows the value.
  */
class TriggerNameSpec extends FunSuite:

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[TriggerNameSpec] $clue")

  private def single(value: String) = AttrStatus.Single(AttrValue(value))

  private val withPicture = Seq(
    RowOption("Rose", single("#ff0000"), elem = Some(() => i(cls := "swatch"))),
    RowOption("Sky", single("#00aaff"), elem = Some(() => i(cls := "swatch")))
  )

  private val textOnly = Seq(RowOption("Rose", single("#ff0000")), RowOption("Sky", single("#00aaff")))

  private def baseRow(updates: Var[AttributeUpdates], input: InputType): InputAttribute =
    RowBuilder(updates, Signal.fromValue(Seq.empty), Kind.Node, Signal.fromValue(LookValues.none)).row(FillColor, input)

  /** Mounts the row in the side panel. `body` gets the row and a function that reads the names in the trigger. */
  private def withRow(value: String, input: InputType)(change: InputAttribute => InputAttribute)(
      body: (InputAttribute, () => List[String]) => Unit
  ): Unit =
    val row  = change(baseRow(Var(AttributeUpdates(Map(FillColor.attrId -> single(value)))), input))
    val box  = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val root = render(box, VerticalAttributesView(id = "trigger-name-spec", rows = Seq(row)))
    def names(): List[String] =
      val found = box.querySelectorAll(".gx-trigger-name")
      (0 until found.length).map(found(_).textContent).toList
    try body(row, names)
    finally { root.unmount(); box.remove() }

  // The two kinds of trigger: the picker with a card, and the menu.
  private val triggers = List(InputType.currentValueWithSelector(), InputType.dropdown)

  for input <- triggers do

    test(s"$input: a value with a picture has its name, and the name follows the value"):
      withRow("#ff0000", input)(_.copy(options = withPicture)): (row, names) =>
        check(names() == List("Rose"), s"the trigger has the names ${names()}")
        row.inputVar.set(single("#00aaff"))
        check(names() == List("Sky"), s"after a change of the value, the trigger has the names ${names()}")

    test(s"$input: a value that the trigger shows as text has no second name"):
      withRow("#ff0000", input)(_.copy(options = textOnly)): (_, names) =>
        check(names().isEmpty, s"the trigger shows the text two times: ${names()}")

    test(s"$input: a color that is not in the palette has its raw value as its name"):
      withRow("#123456", input)(_.copy(options = withPicture, missingRowOption = Some(_ => i(cls := "swatch")))): (_, names) =>
        check(names() == List("#123456"), s"the trigger has the names ${names()}")
