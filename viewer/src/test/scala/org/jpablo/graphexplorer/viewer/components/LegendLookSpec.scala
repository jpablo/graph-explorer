package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.notation.{Legend, TypeHierarchy}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, TimerHelpers}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The look of the legend with the styles of the app.
  *
  * The legend is a box with two parts: the button, and the card above it. The box is wider than the button. The islands
  * themes had rules for an older legend, which was one card. With those rules, an empty card showed beside the button,
  * and the button was always above the zoom bar. Found on 2026-12-30, after a merge.
  *
  * The rules, in each theme:
  *   - Only the button and the card have a surface. The box around them shows nothing.
  *   - The button is on the line of the zoom bar when the two have room, and it has the height of that bar.
  *   - Else the button is above the zoom bar, and they do not touch.
  *   - The bars of the canvas do not cover the button or the card, at each width of the canvas.
  */
class LegendLookSpec extends FunSuite with TestHelpers with TimerHelpers with LoggedChecks:

  def checkPrefix = "LegendLookSpec"

  private final case class Page(box: dom.html.Element):
    def part(selector: String): dom.Element = box.querySelector(selector)
    def legend: dom.Element                 = part(".gx-notation-legend")
    def button: dom.DOMRect                 = part(".gx-legend-bar").getBoundingClientRect()
    def card: dom.DOMRect                   = part(".gx-legend-card").getBoundingClientRect()
    def zoomBar: dom.DOMRect                = part("#zoom-toolbar").getBoundingClientRect()
    def canvas: dom.DOMRect                 = part("#canvas-container").getBoundingClientRect()
    def bars: Seq[(String, dom.DOMRect)] =
      Seq("#zoom-toolbar", "#create-toolbar", "#render-toolbar").map(id => id -> part(id).getBoundingClientRect())

  /** The page of a diagram, `width` px wide: the row of the panels with only the canvas, and the bars over it.
    * The bars have the widths of the app: 225 px for the zoom, 290 px for the actions, and 150 px for the renderer.
    */
  private def withPage(theme: String, width: Int)(body: Page => Unit): Future[Unit] =
    AppStyles.withTheme(Some(theme)):
      val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
      box.style.cssText = s"position: fixed; left: 0; top: 0; width: ${width}px; height: 700px"
      dom.document.body.appendChild(box)
      val root = render(
        box,
        div(
          idAttr := "top-level",
          styleAttr := "height: 700px",
          div(
            cls := "gx-panes flex flex-1 min-h-0 relative",
            div(
              cls := "gx-stage relative flex flex-1 min-w-0",
              div(
                cls := "gx-canvas-pane relative flex flex-1 min-w-0",
                div(idAttr := "canvas-container"),
                NotationLegend(Val(Some(Legend.full(TypeHierarchy.notation))), Var(true), Val(false), Val(0), () => ())
              ),
              div(
                cls := "gx-canvas-bars",
                div(
                  cls := "gx-canvas-bars-row",
                  div(cls := "gx-bar-start", bar("zoom-toolbar", 225)),
                  div(cls := "gx-bar-center", bar("create-toolbar", 290)),
                  div(cls := "gx-bar-end", bar("render-toolbar", 150))
                )
              )
            )
          )
        )
      )
      after(100)(body(Page(box))).transform: outcome =>
        root.unmount()
        box.remove()
        outcome

  private def bar(id: String, width: Int): Div =
    div(idAttr := id, cls := "floating-toolbar", styleAttr := s"width: ${width}px", button(cls := "btn btn-xs", "Fit"))

  private def overlap(a: dom.DOMRect, b: dom.DOMRect): Boolean =
    a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

  private def surface(element: dom.Element): (String, String) =
    val style = dom.window.getComputedStyle(element)
    (style.backgroundColor, style.boxShadow)

  private val nothing = ("rgba(0, 0, 0, 0)", "none")

  for theme <- Seq("islands", "islands-dark", "drafting") do
    test(s"$theme: only the button and the card of the legend have a surface, and it is the surface of the zoom bar"):
      withPage(theme, width = 1200): page =>
        same(surface(page.legend), nothing, s"$theme: the box around the button and the card")
        val zoomBar = surface(page.part("#zoom-toolbar"))
        check(zoomBar != nothing, "precondition: the zoom bar has no surface")
        same(surface(page.part(".gx-legend-bar")), zoomBar, s"$theme: the button")
        same(surface(page.part(".gx-legend-card")), zoomBar, s"$theme: the card")

    test(s"$theme: the button of the legend is on the line of the zoom bar"):
      withPage(theme, width = 1200): page =>
        same((page.button.top, page.button.bottom), (page.zoomBar.top, page.zoomBar.bottom), s"$theme: the top and the bottom")
        check(page.button.right < page.canvas.right, s"$theme: the button is outside of the canvas")
        check(page.card.bottom < page.button.top, s"$theme: the card touches the button")

    test(s"$theme: with no room on that line, the button of the legend is above the zoom bar"):
      withPage(theme, width = 310): page =>
        check(page.button.left < page.zoomBar.right, "precondition: the button has room beside the zoom bar")
        check(page.button.bottom < page.zoomBar.top, s"$theme: the button ends at ${page.button.bottom}, and the bar starts at ${page.zoomBar.top}")
        check(page.card.top > page.canvas.top, s"$theme: the card is higher than the canvas")

    for width <- Seq(1200, 800, 700, 500, 380) do
      test(s"$theme: on a canvas of $width px, no bar covers the legend"):
        withPage(theme, width): page =>
          for (id, bar) <- page.bars do
            check(!overlap(bar, page.button), s"$theme, $width px: $id covers the button of the legend")
            check(!overlap(bar, page.card), s"$theme, $width px: $id covers the card of the legend")
          check(page.card.top > page.canvas.top, s"$theme, $width px: the card is higher than the canvas")
