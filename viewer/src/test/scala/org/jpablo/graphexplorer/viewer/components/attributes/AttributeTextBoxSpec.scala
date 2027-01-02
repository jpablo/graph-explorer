package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{div, render, Signal}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{AttributesToolbar, Commands, RouterCommands}
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{URL, XLabel}
import org.jpablo.graphexplorer.viewer.models.{ArrowId, AttrStatus, AttributeId, ElementId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{Menus, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The one-line text boxes of the "More attributes" card: the XLabel row and the URL row.
  *
  * Found on 2026-12-30: a box wrote its text as it was. The DOT printer escapes only the quote, so a `\` at the end of
  * the text escaped the closing quote of the DOT string, and a typed `\"` closed the string too early. The source then
  * did not parse. A real line break of the source also went away with an edit, because a one-line box cannot show it.
  *
  * A box writes at each key. Thus these tests type key by key, and each key goes to the text that the box shows then.
  */
class AttributeTextBoxSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "AttributeTextBoxSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** A row with a one-line text box.
    *
    * @param source  the DOT source for a value of the attribute, with the quotes of the value
    * @param card    the card of the row
    * @param element the element of the attribute
    * @param canvas  selects the lines that Graphviz draws for the value, or None when it draws no text for it
    */
  enum Row(
      val source:  String => String,
      val card:    String,
      val attrId:  AttributeId,
      val element: ViewerState => ElementId,
      val canvas:  Option[String]
  ) derives CanEqual:
    case NodeXLabel extends Row(
          v => s"""digraph Gr { nd [label="", xlabel=$v] }""",
          "extra-node-attributes",
          XLabel.attrId,
          _ => NodeId("nd"),
          Some("g.node text")
        )
    case ArrowXLabel extends Row(
          v => s"""digraph Gr { t1 -> h1 [xlabel=$v] }""",
          "extra-arrow-attributes",
          XLabel.attrId,
          _.fullGraphNow().arrows.keys.head,
          Some("g.edge text")
        )
    case NodeUrl extends Row(
          v => s"""digraph Gr { nd [URL=$v] }""",
          "extra-node-attributes",
          URL.attrId,
          _ => NodeId("nd"),
          None
        )

  private def valueIn(state: ViewerState, row: Row): Option[String] =
    val graph = state.fullGraphNow()
    val attrs = row.element(state) match
      case n: NodeId  => graph.nodes.get(n).map(_.attributes)
      case a: ArrowId => graph.arrows.get(a).map(_.attributes)
      case _          => None
    attrs.flatMap(_.get(row.attrId)).map(_.toString)

  final class Box(val state: ViewerState, row: Row, val input: dom.html.Input):
    def text: String           = input.value
    def stored: Option[String] = valueIn(state, row)
    def source: String         = state.sourceText.now()

    /** Set the attribute from another place, for example an undo or the dialog. */
    def setFromOutside(value: String): Unit =
      val updates = state.elementAttributesUpdates(ElementIds(Set(row.element(state))))
      RowBuilder.simpleInputVar(row.attrId, updates).set(AttrStatus.Single(AttrValue(value)))

    /** Type `keys` at the end of the box. After each key, the box shows the text before the key and the key. */
    def typeKeys(keys: String): Future[Unit] =
      keys.foldLeft(Future.unit): (before, key) =>
        before.flatMap: _ =>
          val want = text + key
          input.value = want
          input.dispatchEvent(new dom.Event("input", js.Dynamic.literal(bubbles = true).asInstanceOf[dom.EventInit]))
          // The box writes at most one time in 50 ms.
          Waits.after(70).map(_ => check(text == want, s"after the key '$key', the box shows '$text', not '$want'"))

  private def withState[A](source: String)(body: ViewerState => Future[A]): Future[A] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram("attribute-text-box-spec"), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 2000)
          .flatMap: _ =>
            check(state.fullGraphNow().nodeIds.nonEmpty, s"the diagram does not load:\n$source")
            body(state)
      .transform(outcome => { owner.killSubscriptions(); outcome })

  /** Load `source`, select the element of `row`, and give the text box with the text `shown` to `body`. */
  private def withBox(row: Row, value: String, shown: String)(body: Box => Future[Unit]): Future[Unit] =
    val page = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(page)
    withState(row.source(value)): state =>
      val commands = Commands(state, RouterCommands(Router()))
      val root     = render(page, div(AttributesToolbar(Signal.fromValue("x"), commands, state)))
      // The card has two text boxes: the XLabel row has its own cell, and the other one is the URL row.
      def boxes =
        Menus.openCard(page, "More attributes")
        page.querySelectorAll(s"#${row.card} input").toSeq.collect:
          case i: dom.html.Input if i.`type` == "text" && (i.closest(".gx-xlabel-cell") == null) == (row == Row.NodeUrl) => i
      state.selection.set(ElementIds(Set(row.element(state))))
      Waits
        .settle(boxes.exists(_.value == shown), timeoutMs = 2000)
        .flatMap: _ =>
          val found = boxes.find(_.value == shown)
          check(boxes.size == 1, s"precondition: the row $row has ${boxes.size} text boxes")
          check(found.isDefined, s"the text box does not show '$shown': ${boxes.map(_.value)}")
          found.get.focus()
          body(Box(state, row, found.get))
        .transform(outcome => { root.unmount(); outcome })
    .transform(outcome => { page.remove(); outcome })

  /** The source of `box` has the value `stored`, also after a second load, and Graphviz draws `drawn` for it. */
  private def keeps(row: Row, box: Box, stored: String, drawn: Option[String]): Future[Unit] =
    val source = box.source
    check(box.stored.contains(stored), s"the value is ${box.stored}, not '$stored':\n$source")
    for
      css  <- row.canvas
      want <- drawn
    do
      val svg   = box.state.graphviz.textToSvgOnly(DotText(source)).toOption
      val lines = svg.map(_.querySelectorAll(css).toSeq.map(_.textContent.trim))
      check(lines.contains(want.split("\n").toSeq), s"Graphviz draws $lines, not '$want', for:\n$source")
    withState(source): again =>
      check(valueIn(again, row).contains(stored), s"after a second load, the value is ${valueIn(again, row)}, not '$stored':\n$source")
      Future.unit

  for
    row <- Row.values
    (what, keys, stored, drawn) <- List(
      ("a backslash at the end", """C:\""", """C:\\""", """C:\"""),
      ("two backslashes at the end", """C:\\""", """C:\\""", """C:\"""),
      ("a quote", """a "b"""", """a "b"""", """a "b""""),
      ("an escaped quote", """a \"b\"""", """a "b"""", """a "b""""),
      ("the escapes \\l and \\n", """a\lb\nc""", """a\lb\nc""", "a\nb\nc")
    )
  do
    test(s"$row: a person can type $what"):
      withBox(row, "\"\"", ""): box =>
        box.typeKeys(keys).flatMap(_ => keeps(row, box, stored, Some(drawn)))

  for row <- Row.values if row.canvas.isDefined do
    test(s"$row: a person can type markup with a backslash, and the markup stays as it is"):
      withBox(row, "\"\"", ""): box =>
        box.typeKeys("""<b>C:\</b>""").flatMap(_ => keeps(row, box, """<b>C:\</b>""", None))

  // `label=<Map<b> k>` has an error, and Graphviz then draws no such text.
  for row <- Row.values if row.canvas.isDefined do
    test(s"$row: a string with a tag stays a string, also with a typed backslash"):
      withBox(row, "\"Map<b> k\"", "Map<b> k"): box =>
        box.typeKeys("""\lC:\""").flatMap(_ => keeps(row, box, """Map<b> k\lC:\\""", Some("Map<b> k\nC:\\")))

  for row <- Row.values do
    test(s"$row: the box shows each escape as it is in the source, and an edit keeps it"):
      val text = """first\nsecond\lC:\\t \x"""
      withBox(row, s"\"$text\"", text): box =>
        val before = box.source
        box.input.blur()
        Waits
          .after(70)
          .flatMap: _ =>
            check(box.source == before, s"the source changed with no edit:\n${box.source}")
            box.typeKeys("!")
          .flatMap(_ => keeps(row, box, text + "!", None))

    test(s"$row: a real line break of the source shows as `\\n`, and an edit keeps it"):
      withBox(row, "\"first\nsecond\"", """first\nsecond"""): box =>
        box.typeKeys("!").flatMap(_ => keeps(row, box, """first\nsecond!""", Some("first\nsecond!")))

    test(s"$row: the box shows the stored value when the focus leaves it"):
      withBox(row, "\"\"", ""): box =>
        box
          .typeKeys("""C:\""")
          .flatMap: _ =>
            box.input.blur()
            Waits.settle(box.text == """C:\\""", timeoutMs = 500)
          .map(_ => check(box.text == """C:\\""", s"after the blur, the box shows '${box.text}'"))

    test(s"$row: the box follows a change from another place while it has the focus"):
      withBox(row, "\"\"", ""): box =>
        box
          .typeKeys("""C:\""")
          .flatMap: _ =>
            box.setFromOutside("""other\lline""")
            Waits.settle(box.text == """other\lline""", timeoutMs = 500)
          .map(_ => check(box.text == """other\lline""", s"after the change, the box shows '${box.text}'"))

  // The DOT printer writes the form `<...>` only for a label key. It writes a URL as a quoted string, also when the
  // URL looks like markup.
  test("NodeUrl: a text that looks like markup has the rule of each other text"):
    withBox(Row.NodeUrl, "\"\"", ""): box =>
      box.typeKeys("""<b>\""").flatMap(_ => keeps(Row.NodeUrl, box, """<b>\\""", None))

end AttributeTextBoxSpec
