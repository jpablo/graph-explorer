package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.svgCanvas.DiagramColors
import org.jpablo.graphexplorer.viewer.domUtils.parseSVG
import org.jpablo.graphexplorer.viewer.notation.{Legend, LegendPart, LegendRow}
import org.jpablo.graphexplorer.viewer.widgets.*
import org.scalajs.dom

/** The legend of the notation of the diagram, at the bottom-right corner of the canvas (ADR 0006).
  *
  * The legend shows when the view shows an element of a kind or with a modifier of the notation. It has two parts:
  *
  *   - A button "Legend", on the line of the zoom bar. It opens and closes the card, and it does not move when the card
  *     opens.
  *   - The card, above the button. Each row has a sample element with the look of the notation, the name, and the
  *     meaning.
  *
  * While the drawing hides arrows because of the columns of a call graph, a label above the button tells how many. The
  * label shows with the card open or closed, because a person must not think that the drawing has each call. It is not
  * on the line of the button: with two open panels, the bars at the bottom of the canvas use all of that line.
  *
  * The button moves up one line when the zoom bar has no room for it (see [[LegendPlacement]]).
  *
  * @param open       true while the card shows. The caller owns the value, because the choice of the person outlives the
  *                   diagram (`ViewerSettings.legendOpen`).
  * @param darkColors the setting that makes the colors of a diagram follow a dark theme. The samples follow it as
  *   the canvas does.
  * @param hiddenArrows the number of arrows that the columns hide (`ViewerState.detourCount`).
  * @param spaceChanged runs when the card leaves a different space for the drawing (see [[LegendPlacement.follow]]).
  */
def NotationLegend(
    legend:       Signal[Option[Legend]],
    open:         Var[Boolean],
    darkColors:   Signal[Boolean],
    hiddenArrows: Signal[Int],
    spaceChanged: () => Unit
): Modifier[HtmlElement] =
  val shown = legend.map(_.isDefined).distinct
  child.maybe <-- shown.map: isShown =>
    Option.when(isShown):
      val current = legend.map(_.getOrElse(Legend("", Seq.empty)))
      val bar = div(
        cls := "gx-legend-bar",
        Button(
          cls := "gx-legend-toggle",
          tpe := "button",
          aria.expanded <-- open.signal,
          aria.controls := LegendCardId,
          title <-- open.signal.map(o => if o then "Close the legend" else "Open the legend"),
          onClick --> (_ => open.update(!_)),
          "Legend",
          i(cls <-- open.signal.map(o => if o then "bi bi-chevron-down" else "bi bi-chevron-up"))
        ).tiny.ghost
      )
      val card = div(
        cls    := LegendPlacement.cardClass,
        idAttr := LegendCardId,
        role   := "region",
        aria.label <-- current.map(l => s"Legend of the ${l.title} notation"),
        hidden <-- open.signal.map(!_),
        div(cls := "gx-legend-title", child.text <-- current.map(_.title)),
        ul(
          cls := "gx-legend-rows",
          children <-- current.map(_.rows).split(r => (r.part, r.name))((_, row, _) => LegendRowView(row, darkColors))
        )
      )
      div(
        cls := "gx-notation-legend",
        LegendPlacement.follow(bar.ref, card.ref, spaceChanged),
        card,
        child.maybe <-- hiddenArrows.map: n =>
          Option.when(n > 0):
            div(
              cls   := "gx-legend-hidden",
              title := "These calls are on no shortest way to or from the focus. Select a function to see its hidden calls.",
              s"$n ${if n == 1 then "arrow" else "arrows"} hidden"
            )
        ,
        bar
      )

private val LegendCardId = "gx-legend-card"

/** The place of the legend on the canvas: the line of its button, and the space that its card covers.
  *
  * The button is on the line of the zoom bar, or on the line above it.
  *
  * The zoom bar is at the left of the canvas, and the button is at the right. They have room on one line, but not on a
  * very narrow canvas. The widths of the two depend on the font of the theme. Thus the width of the canvas alone does
  * not tell if they have room, and a CSS container query cannot decide it.
  */
object LegendPlacement:
  val raisedClass = "gx-legend-raised"

  /** The class of the card. A fit keeps the drawing clear of the card (see `CanvasFit.legendCardOver`). */
  val cardClass = "gx-legend-card"

  /** The smallest space between the zoom bar and the button, in px. It is the distance of each one from the edge. */
  val Gap = 8.0

  /** True when the button must be on the line above the zoom bar.
    *
    * @param buttonLeft   the left edge of the button, in client px.
    * @param zoomBarRight the right edge of the zoom bar, in client px. None: the page has no zoom bar.
    */
  def raised(buttonLeft: Double, zoomBarRight: Option[Double]): Boolean =
    zoomBarRight.exists(buttonLeft < _ + Gap)

  /** Keeps [[raisedClass]] on the legend while the button `bar` has no room on the line of the zoom bar. Runs
    * `spaceChanged` when `card` leaves a different space for the drawing.
    *
    * The observer sees each change of the size of the canvas area (a panel, the window), of the zoom bar, and of the
    * card. It also fires one time when it starts. The class changes only the vertical position and the largest height
    * of the card, and [[raised]] reads only horizontal edges. Thus the change of the class does not change the decision.
    *
    * `spaceChanged` runs when the card is open, or when it closes. A closed card covers nothing, so a change of the
    * canvas under it does not run the function. The browser calls the observer before it paints, so no frame shows the
    * old view with the new card.
    */
  def follow(bar: dom.Element, card: dom.Element, spaceChanged: () => Unit): Modifier[HtmlElement] =
    def zoomBar: Option[dom.Element] = Option(dom.document.getElementById("zoom-toolbar"))
    onMountUnmountCallbackWithState(
      mount = ctx =>
        val legend  = ctx.thisNode.ref
        var wasOpen = false
        val observer = dom.ResizeObserver: (_, _) =>
          val isRaised = raised(bar.getBoundingClientRect().left, zoomBar.map(_.getBoundingClientRect().right))
          if isRaised then legend.classList.add(raisedClass) else legend.classList.remove(raisedClass)
          val isOpen = card.getBoundingClientRect().height > 0
          if isOpen || wasOpen then spaceChanged()
          wasOpen = isOpen
        (Option(legend.parentElement) ++ zoomBar ++ Some(card)).foreach(observer.observe(_))
        observer
      ,
      unmount = (_, observer) => observer.foreach(_.disconnect())
    )

private def LegendRowView(row: LegendRow, darkColors: Signal[Boolean]): HtmlElement =
  li(
    cls := "gx-legend-row",
    dataAttr("part") := (row.part match
      case LegendPart.Node  => "node"
      case LegendPart.Group => "group"
      case LegendPart.Arrow => "arrow"),
    LegendSample(row, darkColors),
    div(
      cls := "gx-legend-text",
      span(cls := "gx-legend-name", row.name),
      span(cls := "gx-legend-meaning", row.meaning)
    )
  )

/** The sample element of a row. A sample that Graphviz cannot draw leaves an empty box, and the row keeps its text.
  *
  * Graphviz gives the size in points. The sample draws one pixel for each point, so all the samples have one scale,
  * and a line has the same width in each row.
  */
private def LegendSample(row: LegendRow, darkColors: Signal[Boolean]): HtmlElement =
  span(
    cls := "gx-legend-sample",
    aria.hidden := true,
    row.sampleSvg.toOption.map: text =>
      val svg = parseSVG(text)
      for name <- Seq("width", "height") do
        Option(svg.ref.getAttribute(name)).flatMap(_.stripSuffix("pt").toDoubleOption).foreach: points =>
          svg.ref.setAttribute(name, s"${points}px")
      svg.amend(DiagramColors.follow(svg.ref, darkColors))
  )
