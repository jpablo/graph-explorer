package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.InputAttribute
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.components.attributes.views.VerticalAttributesView
import org.jpablo.graphexplorer.viewer.components.attributes.views.toolbarViews.HorizontalAttributesView
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{FillColor, PenWidth}
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttributeUpdates}
import org.jpablo.graphexplorer.viewer.notation.LookValues
import org.jpablo.graphexplorer.viewer.settings.Kind
import org.jpablo.graphexplorer.viewer.widgets.InputType
import org.scalajs.dom

/** A row of a diagram with a notation (ADR 0006).
  *
  *   - A row with no source value shows the value of the notation, with a hollow ring.
  *   - A row with a source value shows the source value, with the filled reset dot, and no ring.
  *   - A write of one row puts only that value into the source. A value of the notation never goes into the source.
  *   - A reset removes the source value, and the row shows the value of the notation again.
  */
class NotationRowSpec extends FunSuite:

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[NotationRowSpec] $clue")

  private val Blue = "#56B4E9"

  private val look = LookValues(
    "Type hierarchy",
    AttributeUpdates(
      Map(
        FillColor.attrId -> AttrStatus.Single(AttrValue(Blue)),
        PenWidth.attrId  -> AttrStatus.Single(AttrValue("3"))
      )
    )
  )

  private final class Mounted(val updates: Var[AttributeUpdates], val row: InputAttribute, val box: dom.html.Element, root: RootNode):
    def find(sel: String): Option[dom.Element] = Option(box.querySelector(sel))
    def ring: Option[dom.Element]              = find(".attr-from-notation")
    def dot: Option[dom.Element]               = find(".attr-changed")
    def shownValue: String                     = find("input:not([type=checkbox])").map(_.asInstanceOf[dom.html.Input].value).getOrElse("")
    def unmount(): Unit = { root.unmount(); box.remove() }

  /** Mounts the fill color row as a text input, in the toolbar or in the side panel. */
  private def withRow(source: Option[String], look: LookValues, toolbar: Boolean)(body: Mounted => Unit): Unit =
    val updates = Var(AttributeUpdates(source.fold(Map.empty)(v => Map(FillColor.attrId -> AttrStatus.Single(AttrValue(v))))))
    val builder = RowBuilder(updates, Signal.fromValue(Seq.empty), Kind.Node, Signal.fromValue(look))
    val row     = builder.row(FillColor, InputType.text)
    val view    = if toolbar then HorizontalAttributesView(Seq(row)) else VerticalAttributesView(id = "notation-row-spec", rows = Seq(row))
    val box     = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val m = Mounted(updates, row, box, render(box, view))
    try body(m)
    finally m.unmount()

  private val bothViews = List(true, false)

  test("a row with no source value shows the value of the notation, with a ring and no reset dot"):
    bothViews.foreach: toolbar =>
      withRow(source = None, look, toolbar): m =>
        check(m.shownValue == Blue, s"the row shows '${m.shownValue}', not the value of the notation (toolbar $toolbar)")
        check(m.ring.isDefined, s"no ring (toolbar $toolbar): ${m.box.innerHTML.take(500)}")
        check(m.ring.exists(_.getAttribute("title") == "From the Type hierarchy notation."), "the ring has no note")
        check(m.dot.isEmpty, s"a value of the notation has a reset dot (toolbar $toolbar)")

  test("a row with a source value shows it, with the reset dot and no ring"):
    bothViews.foreach: toolbar =>
      withRow(source = Some("red"), look, toolbar): m =>
        check(m.shownValue == "red", s"the row shows '${m.shownValue}', not the source value (toolbar $toolbar)")
        check(m.ring.isEmpty, s"a source value has a ring (toolbar $toolbar)")
        check(m.dot.isDefined, s"a source value has no reset dot (toolbar $toolbar)")

  test("a write puts only its own value into the source, and a reset gives the notation value back"):
    withRow(source = None, look, toolbar = true): m =>
      m.row.inputVar.set(AttrStatus.Single(AttrValue("red")))
      val written = m.updates.now().statuses.map((id, v) => id.value -> v.toString)
      check(written == Map("fillcolor" -> AttrStatus.Single(AttrValue("red")).toString), s"the write put more than its value into the source: $written")
      check(m.ring.isEmpty && m.dot.isDefined, "after the write, the row does not show a source value")
      m.dot.foreach(_.asInstanceOf[dom.html.Element].click())
      val afterReset = m.updates.now().statuses.get(FillColor.attrId)
      check(afterReset.forall { case AttrStatus.Missing => true; case _ => false }, s"the reset kept the value: $afterReset")
      check(m.shownValue == Blue && m.ring.isDefined, s"after the reset, the row shows '${m.shownValue}'")

  test("a diagram with no notation shows no ring and the default of the attribute"):
    withRow(source = None, LookValues.none, toolbar = true): m =>
      check(m.ring.isEmpty, "a row with no notation has a ring")
      check(m.shownValue == FillColor.default.toString, s"the row shows '${m.shownValue}'")

  test("a notation value that differs in the selection shows no ring"):
    val mixed = LookValues("Type hierarchy", AttributeUpdates(Map(FillColor.attrId -> AttrStatus.Multiple)))
    withRow(source = None, mixed, toolbar = true): m =>
      check(m.ring.isEmpty, "a Multiple notation value has a ring")

  test("a source value equal to the value of the notation shows the reset dot, and no ring"):
    bothViews.foreach: toolbar =>
      withRow(source = Some(Blue), look, toolbar): m =>
        check(m.dot.isDefined, s"a source value equal to the notation value has no reset dot (toolbar $toolbar)")
        check(m.ring.isEmpty, s"a source value has a ring (toolbar $toolbar)")

  test("a notation value that differs in the selection shows the Multiple mark in the panel"):
    val mixed = LookValues("Type hierarchy", AttributeUpdates(Map(FillColor.attrId -> AttrStatus.Multiple)))
    withRow(source = None, mixed, toolbar = false): m =>
      check(m.find(".bi-exclamation-triangle").isDefined, s"no Multiple mark: ${m.box.innerHTML.take(500)}")
