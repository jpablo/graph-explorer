package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{DiagramParts, SvgElementOps}
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.EditorNotice
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The styles that follow the selection: the fade of the elements that are not selected, and the place of the two
  * notices below the selection strip.
  *
  * Bug: these styles asked the page with `:has()`, for example `svg.graphviz:has(.selected)`. For each class that
  * changes inside such an element, WebKit looks for the answer again. "Select all" changes the class of each element of
  * the drawing and of each row of the Elements view. In the desktop app (WebKit), "Select all" of 600 nodes and 600
  * arrows took more than 2 s. Chromium does not have this cost, so a measure in the browser of the tests does not show
  * it. Thus a test reads the rules. Found on 2027-01-01.
  */
class SelectionStylesSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "SelectionStylesSpec"
  def canvasDiagramId = "selection-styles"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val a = NodeId("a")

  /** The pane of the canvas as the app shows it, with the selection strip, and with the styles of the app. */
  private def withStyledPane(body: TestCanvas => Future[Unit]): Future[Unit] =
    AppStyles.withTheme(Some("islands")):
      withCanvasWhen(
        "digraph { a -> b; b -> c }",
        "the canvas shows the node a",
        page = (state, commands) => DiagramParts(state, Router(), commands).canvas
      )(_.nodeGroup(a).isDefined): canvas =>
        // The rules of the canvas in style.scss are inside the rules of the page of a diagram.
        canvas.box.id = "top-level"
        Waits.after(50).flatMap(_ => body(canvas))

  // --- The cost ---

  /** The selectors of all the rules of the page, also from the rules inside a layer. */
  private def selectors(rules: js.Dynamic): Seq[String] =
    (0 until rules.length.asInstanceOf[Int]).map(n => rules.item(n)).flatMap: rule =>
      val own    = if js.isUndefined(rule.selectorText) then Nil else Seq(rule.selectorText.toString)
      val nested = if js.isUndefined(rule.cssRules) then Nil else selectors(rule.cssRules)
      own ++ nested

  /** `:has()` on the page of a diagram or on its drawing. */
  private val asksPageOrDrawing = """(#top-level|svg\.graphviz)(\.[\w-]+)*:has\(""".r

  test("no style asks the page or the drawing with :has()"):
    AppStyles.withTheme(Some("islands")):
      val sheets = dom.document.styleSheets.asInstanceOf[js.Dynamic]
      val all    = (0 until sheets.length.asInstanceOf[Int]).flatMap(n => selectors(sheets.item(n).cssRules))
      check(all.exists(_.contains("svg.graphviz")), "precondition: the page has no rule for the drawing")
      val slow = all.filter(asksPageOrDrawing.findFirstIn(_).isDefined)
      check(slow.isEmpty, s"${slow.size} rules make each change of a class slow in WebKit:\n${slow.mkString("\n")}")
      Future.unit

  // --- The look ---

  /** The drawing. The strip comes before the canvas, and its icons are svg elements too. */
  private def drawing(canvas: TestCanvas): dom.Element = canvas.box.querySelector("#canvas-container svg.graphviz")

  /** The opacity of each node and each arrow now. */
  private def opacitiesNow(canvas: TestCanvas): Map[String, String] =
    drawing(canvas)
      .querySelectorAll("g.node, g.edge")
      .toSeq
      .map(e => e.querySelector("title").textContent -> dom.window.getComputedStyle(e).opacity)
      .toMap

  /** The opacity of each node and each arrow, when the ease of 150 ms is complete. */
  private def opacities(canvas: TestCanvas): Future[Map[String, String]] =
    Waits.after(300).map(_ => opacitiesNow(canvas))

  private val full  = Map("a" -> "1", "b" -> "1", "c" -> "1", "a->b" -> "1", "b->c" -> "1")
  private val faded = Map("a" -> "1", "b" -> "0.5", "c" -> "0.5", "a->b" -> "0.5", "b->c" -> "0.5")

  test("a selection fades the other elements, and the end of the selection removes the fade"):
    withStyledPane: canvas =>
      for
        before <- opacities(canvas)
        _ = canvas.state.selection.set(ElementIds(Set(a)))
        during <- opacities(canvas)
        _ = canvas.state.selection.set(ElementIds(Set.empty))
        end <- opacities(canvas)
      yield
        check(before == full, s"no selection: $before")
        check(during == faded, s"the node a is selected: $during")
        check(end == full, s"the end of the selection: $end")

  test("a new drawing keeps the fade of the selection"):
    withStyledPane: canvas =>
      canvas.state.selection.set(ElementIds(Set(a)))
      for
        _ <- opacities(canvas)
        first = drawing(canvas)
        _     = canvas.state.sourceText.set("digraph { a -> b; b -> c; rankdir=LR }")
        _     <- Waits.settle(drawing(canvas) != null && !(drawing(canvas) eq first) && canvas.nodeGroup(a).isDefined)
        // The change of the layout has an animation, which owns the opacity until it ends.
        _     <- Waits.after(800)
        after <- opacities(canvas)
      yield
        check(!(drawing(canvas) eq first), "precondition: the canvas shows the first drawing")
        check(after == faded, s"the node a is selected in the new drawing: $after")

  test("a selected element that the drawing does not show fades nothing"):
    withStyledPane: canvas =>
      canvas.state.selection.set(ElementIds(Set(NodeId("not-here"))))
      opacities(canvas).map(now => check(now == full, s"no selected element is in the drawing: $now"))

  // --- The fade during a layout transition ---

  // Bug: the class of the fade was a copy of `:has(.selected)` that only a change of the selection wrote. Hide removes
  // the selected node from the drawing, and the layout transition keeps its old element in the new svg as an exit
  // ghost, with the class `selected`. The ghost goes away at the end, and nothing wrote the class again. Thus a clear
  // of the selection during the transition left the full drawing faded, with no selection. Found on 2027-01-01.

  private def ghosts(canvas: TestCanvas): Int =
    drawing(canvas).querySelectorAll(s".${SelectableElement.exitGhostClass}.selected").length

  /** The elements that stay in the drawing when the node a is hidden. */
  private def staying(all: Map[String, String]): Map[String, String] = all.removedAll(Seq("a", "a->b"))

  /** Select the node a, and hide it. Then do `during` while the old element of the node a is in the new svg, and wait
    * for the end of the transition.
    */
  private def hideSelected[A](canvas: TestCanvas)(during: => A): Future[A] =
    canvas.state.selection.set(ElementIds(Set(a)))
    for
      _ <- opacities(canvas)
      first = drawing(canvas)
      _     = canvas.state.selection.hide()
      _ <- Waits.settle(!(drawing(canvas) eq first) && ghosts(canvas) > 0)
      _      = check(ghosts(canvas) > 0, "precondition: the new svg has no selected exit ghost")
      result = during
      _      = check(ghosts(canvas) > 0, "precondition: the transition ended too soon")
      _ <- Waits.settle(ghosts(canvas) == 0)
      _ = check(ghosts(canvas) == 0, "precondition: the transition did not end")
    yield result

  test("Hide of the selected node, and then a clear of the selection: the fade ends with the transition"):
    withStyledPane: canvas =>
      for
        (hidden, cleared) <- hideSelected(canvas):
          val hidden = opacitiesNow(canvas)
          canvas.state.selection.clear()
          (hidden, opacitiesNow(canvas))
        end <- opacities(canvas)
      yield
        val found = Seq(staying(hidden), staying(cleared), end)
        check(
          found == Seq(staying(faded), staying(faded), staying(full)),
          s"after Hide: ${found(0)}\nafter the clear: ${found(1)}\nafter the transition: ${found(2)}"
        )

  test("Hide of the selected node: nothing is faded after the transition"):
    withStyledPane: canvas =>
      for
        _   <- hideSelected(canvas)(())
        end <- opacities(canvas)
      yield check(end == staying(full), s"after the transition: $end")

  // --- The copy of the selection ---

  // Bug: "Copy selection as SVG" wrote the class and removed the style of the svg of the canvas. Thus the copy removed
  // the class of the fade, and also the `max-width` that the canvas sets. Found on 2027-01-01.
  test("a copy of the selection as SVG does not change the drawing"):
    withStyledPane: canvas =>
      canvas.state.selection.set(ElementIds(Set(a)))
      def attributes = Seq("class", "style").map(name => name -> drawing(canvas).getAttribute(name))
      def text =
        SvgElementOps(drawing(canvas).asInstanceOf[dom.svg.SVG])
          .toSVGTextWithIds(ElementIds(Set(a)), canvas.state.selectionStrategyNow())
      for
        before <- opacities(canvas)
        first = attributes
        _     = canvas.state.copySelectionAsSVG()
        copy  = text
        last  = attributes
        after <- opacities(canvas)
      yield
        check(before == faded, s"precondition: the node a is selected: $before")
        check((last, after) == (first, faded), s"the attributes are\n$last\nand before the copy\n$first\nThe opacities are $after")
        check(copy.contains("<title>a</title>") && !copy.contains("<title>b</title>"), s"the text is not the node a: $copy")
        // The text comes from the elements. The class and the style of the svg do not change it.
        drawing(canvas).setAttribute("class", "graphviz")
        drawing(canvas).removeAttribute("style")
        check(text == copy, s"the text with a different class and style of the svg is\n$text\nand not\n$copy")

  // --- The place of the notices ---

  /** The distance of the notice `id` from the top of the canvas, when the move of 120 ms is complete. */
  private def topOf(canvas: TestCanvas, id: String): Future[String] =
    Waits.after(300).map: _ =>
      val notice = canvas.box.querySelector(s"#$id")
      check(notice != null, s"precondition: the canvas does not show #$id")
      dom.window.getComputedStyle(notice).top

  private def movesBelowTheStrip(canvas: TestCanvas, id: String): Future[Unit] =
    val strip = canvas.box.querySelector("#selection-toolbar")
    for
      alone <- topOf(canvas, id)
      _ = check(strip.classList.contains("hidden"), "precondition: the strip shows with no selection")
      _ = canvas.state.selection.set(ElementIds(Set(a)))
      below <- topOf(canvas, id)
      _ = check(!strip.classList.contains("hidden"), "precondition: the strip does not show for a selection")
      _ = canvas.state.selection.set(ElementIds(Set.empty))
      end <- topOf(canvas, id)
    yield check((alone, below, end) == ("8px", "56px", "8px"), s"#$id: the top is $alone, then $below, then $end")

  test("the View-only chip moves below the strip while the strip shows"):
    withStyledPane: canvas =>
      canvas.state.editorNotice.set(Some(EditorNotice(EditorNotice.Level.Info, "This diagram is view-only.")))
      movesBelowTheStrip(canvas, "view-only-chip")

  test("the offer of Freeze moves below the strip while the strip shows"):
    withStyledPane: canvas =>
      canvas.state.freezeOffer.set(true)
      movesBelowTheStrip(canvas, "gx-freeze-offer")

end SelectionStylesSpec
