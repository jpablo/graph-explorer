package org.jpablo.graphexplorer.viewer.components

import org.scalajs.dom

/** The pattern on the canvas surface behind a diagram (the setting `canvasPattern`).
  *
  * [[Theme]] is the default: the theme gives the pattern. A different value puts the attribute [[attr]] on the
  * document element. The rules of `style.scss` for that attribute replace the pattern of the theme. Each pattern
  * draws with the ink of the theme (`--gx-canvas-ink`), thus it shows in light and dark themes.
  *
  * The settings keep the name of the value (`toString`). An unknown name reads as [[Theme]] (see [[fromStored]]).
  */
enum CanvasPattern(val label: String, val cssName: String) derives CanEqual:
  /** The pattern of the theme. The document element gets no attribute. */
  case Theme extends CanvasPattern("Theme default", "theme")

  /** No pattern: the canvas color only. */
  case Plain extends CanvasPattern("Plain", "plain")

  /** A field of dots on a square lattice. */
  case Dots extends CanvasPattern("Dots", "dots")

  /** Thin lines on a square lattice. */
  case Grid extends CanvasPattern("Grid", "grid")

  /** Light minor lines, and a major line at each fifth cell. */
  case GraphPaper extends CanvasPattern("Graph paper", "graph-paper")

  /** A small plus mark at each point of a square lattice. */
  case Crosses extends CanvasPattern("Crosses", "crosses")

  /** Dots on a triangular lattice. */
  case Isometric extends CanvasPattern("Isometric", "isometric")

object CanvasPattern:

  /** The attribute on the document element. Its value is the [[CanvasPattern.cssName]] of the pattern. */
  val attr = "data-canvas-pattern"

  /** The attribute on each choice of the preferences dialog. Its value is the name of the pattern. */
  val choiceAttr = "data-canvas-pattern-choice"

  /** The attribute on a preview tile. Its value is the [[CanvasPattern.cssName]] of the pattern. The rules of
    * `style.scss` for [[attr]] also apply to this attribute.
    */
  val swatchAttr = "data-canvas-swatch"

  /** The pattern of a stored name. No name or an unknown name gives [[Theme]]. */
  def fromStored(stored: Option[String]): CanvasPattern =
    stored.flatMap(name => values.find(_.toString == name)).getOrElse(Theme)

  /** Puts the pattern on the element. [[Theme]] removes the attribute. */
  def applyTo(el: dom.Element, pattern: CanvasPattern): Unit =
    if pattern == Theme then el.removeAttribute(attr)
    else el.setAttribute(attr, pattern.cssName)
