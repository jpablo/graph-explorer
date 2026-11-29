package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.InputAttribute
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.components.attributes.views.VerticalAttributesView
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Rankdir
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttributeUpdates}
import org.jpablo.graphexplorer.viewer.settings.{Dim, Effect, Fix, Reason, SelectionEffect}
import org.jpablo.graphexplorer.viewer.widgets.InputType
import org.scalajs.dom

/** An attribute row with an effect (ADR 0005, "What the UI does").
  *
  *   - An inactive row stays in its place, disabled: `aria-disabled`, a `title`, and the reason in the row.
  *   - A value that is set but inactive shows an "inactive" mark and the reason. Only the fix `RemoveValue` gives a
  *     Remove button.
  *   - A row of a selection that applies to some elements only shows a note.
  *   - A structural reason hides the row.
  */
class RowEffectSpec extends FunSuite:

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[RowEffectSpec] $clue")

  private val reason = Reason("The Manual mode places the nodes.", Dim.Mode)

  private final class Mounted(val updates: Var[AttributeUpdates], val box: dom.html.Element, root: RootNode):
    def row: dom.Element =
      Option(box.querySelector("[data-gx-attr='rankdir']")).getOrElse(fail(s"no rankdir row: ${box.innerHTML.take(600)}"))
    def text: String                   = row.textContent
    def find(sel: String): Option[dom.Element] = Option(row.querySelector(sel))
    def hidden: Boolean = row.closest(".hidden") != null
    def unmount(): Unit = { root.unmount(); box.remove() }

  private def mount(effect: SelectionEffect, value: Option[String] = None): Mounted =
    val updates = Var(AttributeUpdates(value.fold(Map.empty)(v => Map(Rankdir.attrId -> AttrStatus.Single(AttrValue(v))))))
    val row: InputAttribute =
      RowBuilder
        .inputRow(
          attr = Rankdir -> InputType.select,
          inputVar = RowBuilder.simpleInputVar(Rankdir.attrId, updates),
          default = Signal.fromValue(Rankdir.default.toString),
          label = Some("Direction")
        )
        .copy(effect = Signal.fromValue(effect))
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val root = render(box, VerticalAttributesView(id = "row-effect-spec", rows = Seq(row)))
    Mounted(updates, box, root)

  private def inactive(fix: Fix) = SelectionEffect(Effect.Inactive(reason, fix), 1, 1)

  private def withRow(effect: SelectionEffect, value: Option[String] = None)(body: Mounted => Unit): Unit =
    val m = mount(effect, value)
    try body(m)
    finally m.unmount()

  test("an inactive row is disabled in its place, with the reason in the title and in the row"):
    withRow(inactive(Fix.Arrange)): m =>
      check(!m.hidden, "the inactive row is hidden")
      check(m.row.getAttribute("aria-disabled") == "true", s"no aria-disabled: ${m.row.outerHTML.take(400)}")
      check(m.row.classList.contains("gx-inactive"), "no gx-inactive class")
      check(Option(m.row.getAttribute("title")).exists(_.contains(reason.text)), s"the title has no reason: ${m.row.getAttribute("title")}")
      check(m.find(".gx-row-reason").exists(_.textContent.contains(reason.text)), s"the row shows no reason: ${m.text}")
      check(m.find(".attr-value").exists(_.hasAttribute("inert")), "the control is not inert")
      check(m.find(".gx-inactive-mark").isEmpty, "a row with no value has an inactive mark")

  test("a value that is set but inactive shows the inactive mark; RemoveValue gives a Remove button that removes it"):
    withRow(inactive(Fix.RemoveValue), value = Some("LR")): m =>
      check(m.find(".gx-inactive-mark").isDefined, s"no inactive mark: ${m.row.outerHTML.take(600)}")
      check(m.find(".gx-row-reason").exists(_.textContent.contains(reason.text)), s"the row shows no reason: ${m.text}")
      val remove = m.find("button.gx-remove-inactive")
      check(remove.isDefined, s"no Remove button: ${m.row.outerHTML.take(600)}")
      remove.get.asInstanceOf[dom.html.Button].click()
      check(!m.updates.now().statuses.get(Rankdir.attrId).exists(_ != AttrStatus.Missing), s"Remove left the value: ${m.updates.now()}")

  test("a value that the Manual mode suspends (Arrange) gets no button, and no reset marker"):
    withRow(inactive(Fix.Arrange), value = Some("LR")): m =>
      check(m.find(".gx-inactive-mark").isDefined, "no inactive mark")
      check(m.find("button.gx-remove-inactive").isEmpty, "a suspended value has a Remove button")
      check(m.find("button.attr-changed").isEmpty, "a suspended value has a reset marker")

  test("a change of the engine (ChangeEngine) gets no Remove button"):
    withRow(inactive(Fix.ChangeEngine(Nil)), value = Some("LR")): m =>
      check(m.find(".gx-inactive-mark").isDefined, "no inactive mark")
      check(m.find("button.gx-remove-inactive").isEmpty, "ChangeEngine has a Remove button")

  test("a row of a selection that applies to some elements stays enabled, with a note"):
    withRow(SelectionEffect(Effect.Applies, 2, 5)): m =>
      check(m.row.getAttribute("aria-disabled") != "true", "the row is disabled")
      check(m.find(".gx-row-note").exists(_.textContent.contains("No effect on 2 of 5")), s"no note: ${m.text}")

  test("a row that applies has no reason, no mark and no note"):
    withRow(SelectionEffect.applies, value = Some("LR")): m =>
      check(m.row.getAttribute("aria-disabled") != "true", "the row is disabled")
      check(m.find(".gx-row-reason").isEmpty && m.find(".gx-inactive-mark").isEmpty && m.find(".gx-row-note").isEmpty, m.text)
      check(m.find("button.attr-changed").isDefined, "a set value that applies has no reset marker")

  test("a structural reason hides the row"):
    withRow(inactive(Fix.Hide)): m =>
      check(m.hidden, "the row is not hidden")
