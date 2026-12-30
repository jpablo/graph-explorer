package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.formats.dot.LabelSyntax
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttributeUpdates}
import org.jpablo.graphexplorer.viewer.utils.Waits
import org.jpablo.graphexplorer.viewer.widgets.{InputType, TextAreaWithValue}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global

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
