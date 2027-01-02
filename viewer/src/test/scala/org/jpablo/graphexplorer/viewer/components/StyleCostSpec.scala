package org.jpablo.graphexplorer.viewer.components

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The `:has()` rules that make a click slow.
  *
  * Bug: a click on one element in the canvas paid for rules of daisyUI that the app does not need. With `:has()`, a
  * change of one element can change the style of an element above it or before it. Thus the browser looks for such
  * elements after a change. Most `:has()` rules cost nothing, because the browser skips a rule that does not read the
  * thing that changed. Three kinds did cost, with 600 nodes:
  *   - Chromium, `:root:has(...)`: 3 to 5 ms for the press of each click.
  *   - Chromium, `:has([class*=...])`: each change of each class is a change of the attribute `class`. One change of a
  *     class in the drawing was 15 ms, and 0.2 ms without the rule.
  *   - WebKit, `:has(:user-valid)` and `:has(:user-invalid)`: 5 to 10 ms for the press of each click.
  *
  * Without these rules, the picture after a click comes sooner: in Chromium after 41 ms in place of 63 ms with the table
  * of the nodes open, and after 30 ms in place of 40 ms with the table closed. In WebKit it is 86 ms in place of 97 ms,
  * and 58 ms in place of 63 ms.
  *
  * A time is not stable in a test, and the tests do not run in WebKit. Thus the test counts these rules. Found on
  * 2027-01-01.
  */
class StyleCostSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "StyleCostSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  /** One `:has(argument)` in a selector. The `anchor` is the text before it that names the same element. */
  private case class Has(anchor: String, argument: String)

  private val hasStart = """([^\s>~+,(]*):has\(""".r

  private def allHas(selector: String): Seq[Has] =
    hasStart
      .findAllMatchIn(selector)
      .toSeq
      .map: found =>
        val rest   = selector.drop(found.end)
        val depths = rest.scanLeft(1)((depth, c) => if c == '(' then depth + 1 else if c == ')' then depth - 1 else depth)
        Has(found.group(1), rest.take(depths.indexOf(0) - 1))

  private val costs: Seq[(String, Has => Boolean)] = Seq(
    "asks the page"                 -> (has => """^(:root|html|body)\b""".r.findFirstIn(has.anchor).isDefined),
    "reads the text of a class"     -> (_.argument.contains("[class")),
    "reads the validity of a field" -> (has => """:(user-)?(in)?valid\b""".r.findFirstIn(has.argument).isDefined)
  )

  private def costly(selectors: Seq[String]): Seq[String] =
    for
      selector     <- selectors
      (name, test) <- costs
      if allHas(selector).exists(test)
    yield s"$name: $selector"

  test("the check finds each kind of costly rule, and only these"):
    val slow = Seq(
      ":root:has(input.theme-controller[value=\"nord\"]:checked), [data-theme=\"nord\"]",
      ":where(:root:has(&:checked))",
      "& > :not(:has(~ [class*=\"dropdown-content\"])):focus",
      "&:user-valid, &:has(:user-valid)",
      "&:has(:not(.a):user-invalid)"
    )
    val fast = Seq(
      ":root:not([data-theme])",
      "&:has(.a) [class*=\"b\"]",
      "&:has(> input[disabled])",
      "&:user-invalid",
      "& > :not(:has(~ .dropdown-content)):focus"
    )
    check(costly(slow).size == slow.size, s"found only\n${costly(slow).mkString("\n")}")
    check(costly(fast).isEmpty, s"found\n${costly(fast).mkString("\n")}")

  test("no style makes a click pay for a :has() rule"):
    AppStyles.withTheme(Some("islands")):
      val all = AppStyles.selectors()
      check(all.exists(_.contains(":has(")), "precondition: the page has no :has() rule at all")
      val slow = costly(all)
      check(slow.isEmpty, s"${slow.size} rules (see vite-daisyui.js and the list `exclude` in style.css):\n${slow.mkString("\n")}")
      Future.unit

  // --- The look ---

  // The rule of daisyUI for this look was one of the costly rules.
  test("the open card of a dropdown shows no focus ring, and its button shows one"):
    AppStyles.withTheme(Some("islands")):
      val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
      box.innerHTML =
        """<div class="dropdown"><div tabindex="0" class="trigger">open</div><div tabindex="0" class="dropdown-content">card</div></div>"""
      dom.document.body.appendChild(box)
      def ring(selector: String): String =
        val element = box.querySelector(selector).asInstanceOf[dom.html.Element]
        element.focus()
        check(dom.document.activeElement eq element, s"precondition: $selector has no focus")
        dom.window.getComputedStyle(element).outlineStyle
      try
        // The button first: the card shows only while the focus is in the dropdown.
        val rings = (ring(".trigger"), ring(".dropdown-content"))
        check(rings == ("auto", "none"), s"the button and the card have the rings $rings")
        Future.unit
      finally box.remove()

end StyleCostSpec
