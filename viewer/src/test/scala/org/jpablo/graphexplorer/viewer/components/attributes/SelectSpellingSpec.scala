package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.components.attributes.views.VerticalAttributesView
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{DotAttributeEnum, Overlap, Splines}
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttrValueWithStatus, AttributeUpdates}
import org.jpablo.graphexplorer.viewer.settings.Kind
import org.jpablo.graphexplorer.viewer.widgets.InputType
import org.scalajs.dom

import scala.scalajs.js

/** A select field shows a name for each spelling of its values that Graphviz accepts.
  *
  * Graphviz has more than one spelling for some values. For example, `splines=true` and `splines=yes` are
  * `splines=spline`. The field offers each value one time. Before, the field was empty for the other spellings.
  *
  *   - The field shows the name of the value, and the value of the source does not change.
  *   - A pick of a different name writes the value of that name.
  */
class SelectSpellingSpec extends FunSuite:

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[SelectSpellingSpec] $clue")

  private def single(value: String): AttrValueWithStatus = AttrStatus.Single(AttrValue(value))

  /** Mounts the select row of `attr` in the side panel, for a source with the value `value`. */
  private def withSelect(attr: DotAttributeEnum[?], value: String)(body: (dom.html.Select, () => AttrValueWithStatus) => Unit): Unit =
    val updates = Var(AttributeUpdates(Map(attr.attrId -> single(value))))
    val row     = RowBuilder(updates, Signal.fromValue(Seq.empty), Kind.Diagram).row(attr, InputType.select)
    val box     = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val root = render(box, VerticalAttributesView(id = "select-spelling-spec", rows = Seq(row)))
    try body(box.querySelector("select").asInstanceOf[dom.html.Select], () => row.inputVar.now())
    finally { root.unmount(); box.remove() }

  /** The name that the field shows. It is empty when the field shows nothing. */
  private def shown(select: dom.html.Select): String =
    if select.selectedIndex < 0 then "" else select.options(select.selectedIndex).textContent

  private val spellings: List[(DotAttributeEnum[?], String, String)] = List(
    (Splines, "true", "Spline"),
    (Splines, "false", "Line"),
    (Splines, "yes", "Spline"),
    (Splines, "no", "Line"),
    (Splines, "TRUE", "Spline"),
    (Splines, "1", "Spline"),
    (Splines, "0", "Line"),
    (Splines, "", "None"),
    (Splines, "Curved", "Curved"),
    (Splines, "ortho", "Orthogonal"),
    (Overlap, "yes", "Allow overlaps"),
    (Overlap, "TRUE", "Allow overlaps"),
    (Overlap, "1", "Allow overlaps"),
    (Overlap, "no", "Remove overlaps"),
    (Overlap, "0", "Remove overlaps"),
    (Overlap, "SCALE", "Scale up the layout"),
    (Overlap, "false", "Remove overlaps")
  )

  for (attr, value, name) <- spellings do
    test(s"""${attr.attrId}="$value" shows "$name", and the value does not change"""):
      withSelect(attr, value): (select, stored) =>
        check(shown(select) == name, s"""${attr.attrId}="$value" shows "${shown(select)}"""")
        check(stored() == single(value), s"""${attr.attrId}="$value" became ${stored()}""")

  test("a pick of a different name writes the value of that name"):
    withSelect(Splines, "true"): (select, stored) =>
      select.value = "polyline"
      select.dispatchEvent(new dom.Event("change", js.Dynamic.literal(bubbles = true).asInstanceOf[dom.EventInit]))
      check(stored() == single("polyline"), s"the pick wrote ${stored()}")
      check(shown(select) == "Polyline", s"after the pick, the field shows '${shown(select)}'")
