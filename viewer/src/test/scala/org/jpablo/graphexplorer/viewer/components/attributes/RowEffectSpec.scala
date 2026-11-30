package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.{InputAttribute, SectionHeader}
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.components.attributes.views.VerticalAttributesView
import org.jpablo.graphexplorer.viewer.components.attributes.views.toolbarViews.HorizontalAttributesView
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BgColor, Rankdir}
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttributeUpdates}
import org.jpablo.graphexplorer.viewer.settings.{Dim, Drawer, Effect, Fix, Reason, SelectionEffect}
import org.jpablo.graphexplorer.viewer.widgets.InputType
import org.scalajs.dom

/** An attribute row with an effect (ADR 0005, "What the UI does", with the decision of 2026-11-29).
  *
  *   - A row whose effect is not `Applies` hides, for each fix. The panel gives no way to show it.
  *   - A row hides also when the element has a value for it. The value stays in the source.
  *   - A row of a selection that applies to some elements only shows, with a note: "No effect on 2 of 5."
  *   - A section header hides when all its rows hide.
  *   - The side panel and the toolbar use the same rule.
  */
class RowEffectSpec extends FunSuite:

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[RowEffectSpec] $clue")

  private val reason = Reason("The Manual mode places the nodes.", Dim.Mode)

  private val allFixes = List(Fix.RemoveValue, Fix.Arrange, Fix.Leave3D, Fix.ChangeEngine(List(Drawer.GraphvizPort)), Fix.Hide)

  private final class Mounted(val updates: Var[AttributeUpdates], val box: dom.html.Element, root: RootNode):
    def rowOf(attr: String): Option[dom.Element] = Option(box.querySelector(s"[data-gx-attr='$attr']"))
    def row: dom.Element = rowOf("rankdir").getOrElse(throw AssertionError(s"no rankdir row: ${box.innerHTML.take(600)}"))
    /** True when the row is in the DOM and no ancestor has the hidden state. */
    def shown(attr: String): Boolean = rowOf(attr).exists(_.closest(".hidden") == null)
    def text: String                           = row.textContent
    def find(sel: String): Option[dom.Element] = Option(box.querySelector(sel))
    def unmount(): Unit = { root.unmount(); box.remove() }

  private def rankdirRow(updates: Var[AttributeUpdates], effect: SelectionEffect): InputAttribute =
    RowBuilder
      .inputRow(
        attr = Rankdir -> InputType.select,
        inputVar = RowBuilder.simpleInputVar(Rankdir.attrId, updates),
        default = Signal.fromValue(Rankdir.default.toString),
        label = Some("Direction")
      )
      .copy(effect = Signal.fromValue(effect))

  private def bgcolorRow(updates: Var[AttributeUpdates]): InputAttribute =
    RowBuilder.inputRow(
      attr = BgColor -> InputType.text,
      inputVar = RowBuilder.simpleInputVar(BgColor.attrId, updates),
      default = Signal.fromValue(BgColor.default.toString),
      label = Some("Background")
    )

  private def updatesWith(value: Option[String]) =
    Var(AttributeUpdates(value.fold(Map.empty)(v => Map(Rankdir.attrId -> AttrStatus.Single(AttrValue(v))))))

  private def mountView(updates: Var[AttributeUpdates], view: Element): Mounted =
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    Mounted(updates, box, render(box, view))

  private def withPanel(effect: SelectionEffect, value: Option[String] = None)(rows: (Var[AttributeUpdates], InputAttribute) => Seq[AttributeRow])(
      body: Mounted => Unit
  ): Unit =
    val updates = updatesWith(value)
    val m       = mountView(updates, VerticalAttributesView(id = "row-effect-spec", rows = rows(updates, rankdirRow(updates, effect))))
    try body(m)
    finally m.unmount()

  private def withToolbar(effect: SelectionEffect, value: Option[String] = None)(body: Mounted => Unit): Unit =
    val updates = updatesWith(value)
    val m       = mountView(updates, HorizontalAttributesView(Seq(rankdirRow(updates, effect), bgcolorRow(updates))))
    try body(m)
    finally m.unmount()

  private def inactive(fix: Fix) = SelectionEffect(Effect.Inactive(reason, fix), 1, 1)

  private def onlyRow(u: Var[AttributeUpdates], r: InputAttribute): Seq[AttributeRow] = Seq(r)

  private def noOldMarks(m: Mounted): Unit =
    check(m.find(".gx-inactive-mark").isEmpty, s"the view has an inactive mark: ${m.box.innerHTML.take(600)}")
    check(m.find("button.gx-remove-inactive").isEmpty, "the view has a Remove button")
    check(m.find(".gx-row-reason").isEmpty, "the view shows a reason")
    check(m.find("[aria-disabled='true']").isEmpty, "the view has a disabled row")
    check(m.find("[inert]").isEmpty, "the view has an inert control")

  test("the side panel hides a row with no effect, for each fix"):
    allFixes.foreach: fix =>
      withPanel(inactive(fix))(onlyRow): m =>
        check(!m.shown("rankdir"), s"the side panel shows a row with no effect (fix $fix)")
        noOldMarks(m)

  test("the side panel hides a row with no effect also when the element has a value; the value stays"):
    allFixes.foreach: fix =>
      withPanel(inactive(fix), value = Some("LR"))(onlyRow): m =>
        check(!m.shown("rankdir"), s"the side panel shows a set value with no effect (fix $fix)")
        noOldMarks(m)
        check(
          m.updates.now().statuses.get(Rankdir.attrId).contains(AttrStatus.Single(AttrValue("LR"))),
          s"the hidden row changed the value: ${m.updates.now()}"
        )

  test("the toolbar does not put a row with no effect in the DOM, with or without a value"):
    for
      fix   <- allFixes
      value <- List(None, Some("LR"))
    do
      withToolbar(inactive(fix), value): m =>
        check(m.rowOf("rankdir").isEmpty, s"the toolbar has a row with no effect (fix $fix, value $value)")
        check(m.shown("bgcolor"), "the toolbar does not show a row that applies")
        noOldMarks(m)

  test("a row of a selection that applies to some elements shows, with a note"):
    withPanel(SelectionEffect(Effect.Applies, 2, 5))(onlyRow): m =>
      check(m.shown("rankdir"), "the side panel hides a row that applies to some elements")
      check(m.row.getAttribute("aria-disabled") != "true", "the row is disabled")
      check(m.find(".gx-row-note").exists(_.textContent.contains("No effect on 2 of 5")), s"no note: ${m.text}")
    withToolbar(SelectionEffect(Effect.Applies, 2, 5)): m =>
      check(m.shown("rankdir"), "the toolbar hides a row that applies to some elements")
      val titles = m.row.querySelectorAll("[title]")
      val noted  = (0 until titles.length).exists(i => titles(i).getAttribute("title").contains("No effect on 2 of 5"))
      check(noted, s"the toolbar control has no note in its title: ${m.row.outerHTML.take(600)}")

  test("a row that applies shows, with no note, and a set value has a reset marker"):
    withPanel(SelectionEffect.applies, value = Some("LR"))(onlyRow): m =>
      check(m.shown("rankdir"), "the row that applies is hidden")
      check(m.find(".gx-row-note").isEmpty, m.text)
      check(m.find("button.attr-changed").isDefined, "a set value that applies has no reset marker")
      noOldMarks(m)

  test("a section header hides when all its rows hide, and shows when one row shows"):
    def heading(m: Mounted): dom.Element =
      m.find(".attributes-section").getOrElse(throw AssertionError(s"no section header: ${m.box.innerHTML.take(600)}"))
    withPanel(inactive(Fix.Arrange), value = Some("LR"))((_, r) => Seq(SectionHeader("Layout"), r)): m =>
      check(heading(m).classList.contains("hidden"), "the header of a section with only hidden rows shows")
    withPanel(inactive(Fix.Arrange))((u, r) => Seq(SectionHeader("Layout"), r, bgcolorRow(u))): m =>
      check(!heading(m).classList.contains("hidden"), "the header of a section with a row that applies is hidden")
      check(m.shown("bgcolor"), "the row that applies is hidden")
