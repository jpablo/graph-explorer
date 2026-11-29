package org.jpablo.graphexplorer.graphviz.html

/** The `STYLE` attribute of an HTML-like `<TABLE>` or `<TD>`
  * (htmllex.c `stylefn`, gv 13.0.1). The tokens are separated by spaces or
  * commas, and the case of a token is not important. `SOLID` clears the
  * dashed and dotted flags that come before it. The parser ignores an
  * unknown token (Graphviz writes a warning). */
final case class HtmlStyle(
    rounded: Boolean = false,
    radial: Boolean = false,
    invisible: Boolean = false,
    dotted: Boolean = false,
    dashed: Boolean = false)

object HtmlStyle:

  /** Parse the `style` attribute of an element; no attribute gives no flags. */
  def apply(attrs: Map[String, String]): HtmlStyle =
    attrs.get("style").fold(HtmlStyle())(parse)

  /** stylefn: apply each token in turn, from left to right. */
  def parse(v: String): HtmlStyle =
    v.split("[ ,]").iterator.filter(_.nonEmpty).map(_.toUpperCase).foldLeft(HtmlStyle()) { (s, tk) =>
      tk match
        case "ROUNDED"               => s.copy(rounded = true)
        case "RADIAL"                => s.copy(radial = true)
        case "SOLID"                 => s.copy(dotted = false, dashed = false)
        case "INVISIBLE" | "INVIS"   => s.copy(invisible = true)
        case "DOTTED"                => s.copy(dotted = true)
        case "DASHED"                => s.copy(dashed = true)
        case _                       => s
    }
