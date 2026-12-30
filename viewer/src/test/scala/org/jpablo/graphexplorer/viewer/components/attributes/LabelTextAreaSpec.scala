package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabels, LabelSyntax}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, URL, XLabel}
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttrValueWithStatus, AttributeUpdates}
import org.jpablo.graphexplorer.viewer.utils.Waits
import org.jpablo.graphexplorer.viewer.widgets.{InputType, InputWithValue, TextAreaWithValue}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The text box of a label ([[TextAreaWithValue]]) reads and writes the label with the current syntax.
  *
  * A row of a panel lives longer than one format of the diagram. After a change from DOT to Mermaid, a backslash is a
  * character of the text.
  */
class LabelTextAreaSpec extends FunSuite:

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  private def same(got: String, want: String, what: String): Unit =
    if got != want then throw AssertionError(s"[LabelTextAreaSpec] $what is '$got', not '$want'")

  test("the text box follows a change of the syntax"):
    val updates = Var(AttributeUpdates(Map(Label.attrId -> AttrStatus.Single(AttrValue("""a\\b\nc""")))))
    val syntax  = Var(LabelSyntax.Plain)
    val label   = RowBuilder.simpleInputVar(Label.attrId, updates)
    val row = RowBuilder.inputRow(
      attr = Label -> InputType.multiText(syntax.signal),
      inputVar = label,
      default = Signal.fromValue("")
    )
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val root = render(box, TextAreaWithValue(row, syntax.signal))
    val area = box.querySelector("textarea").asInstanceOf[dom.html.TextArea]
    def stored = label.now().getOrElse("").toString
    def typed(text: String) =
      area.value = text
      area.dispatchEvent(dom.Event("input", new dom.EventInit { bubbles = true }))
      // The text box waits for a pause of the person.
      Waits.after(400)

    same(area.value, "a\\\\b\nc", "the text of a Graphviz label")
    typed("""x\ly""")
      .flatMap: _ =>
        same(stored, """x\ly""", "the Graphviz label")
        label.set(AttrStatus.Single(AttrValue("""a\\b\nc""")))
        syntax.set(LabelSyntax.Mermaid)
        same(area.value, "a\\b\nc", "the text of a Mermaid label")
        typed("""x\ly""")
      .map(_ => same(stored, """x\\ly""", "the Mermaid label"))
      .transform(outcome => { root.unmount(); box.remove(); outcome })

  // ---- the form of the label: a string or an HTML-like label ---------------------------------

  /** Put the focus in the text box `area`, type each text of `typed`, and give the stored values. */
  private def storedAfter(area: dom.html.Element, setText: String => Unit, label: Var[AttrValueWithStatus])(
      typed: List[String]
  ): Future[List[AttrValueWithStatus]] =
    area.focus()
    typed.foldLeft(Future.successful(List.empty[AttrValueWithStatus])): (done, text) =>
      done.flatMap(before => storedAfterInput(area, setText, label)(text).map(before :+ _))

  /** Type `text` in the text box `area` and send no focus event, and give the stored value. */
  private def storedAfterInput(area: dom.html.Element, setText: String => Unit, label: Var[AttrValueWithStatus])(
      text: String
  ): Future[AttrValueWithStatus] =
    setText(text)
    area.dispatchEvent(dom.Event("input", new dom.EventInit { bubbles = true }))
    Waits.after(400).map(_ => label.now())

  /** The value with its form. `AttrValue.toString` gives only the text. */
  private def shownForm(status: AttrValueWithStatus): String =
    status.map(v => if HtmlLabels.isHtml(v) then s"<$v>" else s"\"$v\"").getOrElse(status.toString)

  private def string(text: String): AttrValueWithStatus = AttrStatus.Single(HtmlLabels.labelValue(text, html = false))
  private def html(text: String): AttrValueWithStatus   = AttrStatus.Single(AttrValue(AttrEq(text, html = true)))

  // The person removes the tag, and types it again. The form comes from the label at the start of the edit.
  // An empty label is a string: Graphviz reports a syntax error for `label=<>`.
  private val cases = List(
    ("a string with a tag stays a string", string("Map<b> k"), List("Map<b> kX", "Map<> k", "Map<b> k").map(t => t -> string(t))),
    (
      "an HTML-like label with no tag keeps the HTML form",
      html("hello"),
      List("hello X" -> html("hello X"), "" -> string(""), "hi" -> html("hi"))
    ),
    ("typed markup in a plain label makes an HTML-like label", string("x"), List("x <b>y</b>" -> html("x <b>y</b>"))),
    ("a label with no markup left becomes a string", html("<b>x</b>"), List("x" -> string("x")))
  )

  for (what, start, typed) <- cases do
    test(s"the text box of the title: $what"):
      val label = RowBuilder.simpleInputVar(Label.attrId, Var(AttributeUpdates(Map(Label.attrId -> start))))
      val row   = RowBuilder.inputRow(Label -> InputType.multiText(Signal.fromValue(LabelSyntax.Plain)), label, Signal.fromValue(""))
      inBody(TextAreaWithValue(row, Signal.fromValue(LabelSyntax.Plain))): box =>
        val area = box.querySelector("textarea").asInstanceOf[dom.html.TextArea]
        storedAfter(area, area.value = _, label)(typed.map(_._1)).map: stored =>
          same(stored.map(shownForm).toString, typed.map(t => shownForm(t._2)).toString, "the stored label")

    test(s"the text box of the external label: $what"):
      val label = RowBuilder.simpleInputVar(XLabel.attrId, Var(AttributeUpdates(Map(XLabel.attrId -> start))))
      val row   = RowBuilder.inputRow(XLabel -> InputType.text, label, Signal.fromValue(""))
      inBody(InputWithValue(row)): box =>
        val area = box.querySelector("input").asInstanceOf[dom.html.Input]
        storedAfter(area, area.value = _, label)(typed.map(_._1)).map: stored =>
          same(stored.map(shownForm).toString, typed.map(t => shownForm(t._2)).toString, "the stored label")

  // A text can come with no focus event. The stored label is then the start of the edit.
  test("the text box of the title keeps the form of the stored label when it got no focus event"):
    val label = RowBuilder.simpleInputVar(Label.attrId, Var(AttributeUpdates(Map(Label.attrId -> html("hello")))))
    val row   = RowBuilder.inputRow(Label -> InputType.multiText(Signal.fromValue(LabelSyntax.Plain)), label, Signal.fromValue(""))
    inBody(TextAreaWithValue(row, Signal.fromValue(LabelSyntax.Plain))): box =>
      val area = box.querySelector("textarea").asInstanceOf[dom.html.TextArea]
      storedAfterInput(area, area.value = _, label)("hello X").map: stored =>
        same(shownForm(stored), shownForm(html("hello X")), "the stored label")

  test("the text box of the external label keeps the form of the stored label when it got no focus event"):
    val label = RowBuilder.simpleInputVar(XLabel.attrId, Var(AttributeUpdates(Map(XLabel.attrId -> html("hello")))))
    val row   = RowBuilder.inputRow(XLabel -> InputType.text, label, Signal.fromValue(""))
    inBody(InputWithValue(row)): box =>
      val area = box.querySelector("input").asInstanceOf[dom.html.Input]
      storedAfterInput(area, area.value = _, label)("hello X").map: stored =>
        same(shownForm(stored), shownForm(html("hello X")), "the stored label")

  // Only a label has a form. The printers write each other attribute as a string.
  // The DOT printer writes a value that is not a label as a quoted string, also when it has tags.
  test("the text box of an attribute that is not a label stores a string"):
    val url = RowBuilder.simpleInputVar(URL.attrId, Var(AttributeUpdates(Map(URL.attrId -> AttrStatus.Single(AttrValue("Map<b> k"))))))
    val row = RowBuilder.inputRow(URL -> InputType.text, url, Signal.fromValue(""))
    inBody(InputWithValue(row)): box =>
      val area = box.querySelector("input").asInstanceOf[dom.html.Input]
      val typed = List("Map<b> kX", "x")
      storedAfter(area, area.value = _, url)(typed).map: stored =>
        val want = typed.map(text => AttrStatus.Single(AttrValue(text)))
        if stored != want then throw AssertionError(s"[LabelTextAreaSpec] the stored values are ${stored.map(_.map(_.value))}")

  private def inBody(element: HtmlElement)(body: dom.html.Element => Future[Unit]): Future[Unit] =
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val root = render(box, element)
    body(box).transform(outcome => { root.unmount(); box.remove(); outcome })
