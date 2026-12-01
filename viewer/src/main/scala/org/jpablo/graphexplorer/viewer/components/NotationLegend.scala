package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.svgCanvas.DiagramColors
import org.jpablo.graphexplorer.viewer.domUtils.parseSVG
import org.jpablo.graphexplorer.viewer.notation.{Legend, LegendPart, LegendRow}

/** The legend of the notation of the diagram, at the bottom-right corner of the canvas (ADR 0006).
  *
  * The legend shows when the view shows an element of a kind or with a modifier of the notation. Each row has a
  * sample element with the look of the notation, the name, and the meaning. A click on the title closes the rows or
  * opens them again. The legend keeps this choice while the view changes, because the card stays while the diagram
  * has a legend.
  *
  * @param darkColors the setting that makes the colors of a diagram follow a dark theme. The samples follow it as
  *   the canvas does.
  */
def NotationLegend(legend: Signal[Option[Legend]], darkColors: Signal[Boolean]): Modifier[HtmlElement] =
  val open  = Var(true)
  val shown = legend.map(_.isDefined).distinct
  child.maybe <-- shown.map: isShown =>
    Option.when(isShown):
      val current = legend.map(_.getOrElse(Legend("", Seq.empty)))
      div(
        cls := "gx-notation-legend",
        role := "region",
        aria.label <-- current.map(l => s"Legend of the ${l.title} notation"),
        button(
          cls := "gx-legend-head",
          tpe := "button",
          aria.expanded <-- open.signal,
          title <-- open.signal.map(o => if o then "Close the legend" else "Open the legend"),
          onClick --> (_ => open.update(!_)),
          span(cls := "gx-legend-title", child.text <-- current.map(_.title)),
          i(cls <-- open.signal.map(o => if o then "bi bi-chevron-down" else "bi bi-chevron-up"))
        ),
        ul(
          cls := "gx-legend-rows",
          hidden <-- open.signal.map(!_),
          children <-- current.map(_.rows).split(r => (r.part, r.name))((_, row, _) => LegendRowView(row, darkColors))
        )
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
