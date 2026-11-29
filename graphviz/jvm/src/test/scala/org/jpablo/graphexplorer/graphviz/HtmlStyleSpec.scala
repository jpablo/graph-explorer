package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.html.HtmlStyle

/** The `STYLE` attribute of an HTML-like `<TABLE>` or `<TD>` (htmllex.c
  * `stylefn`), and the rounded border and fill that it gives.
  *
  * Before, the port read `dashed` and `dotted` only, and drew a rounded table
  * as a square box. Graphviz draws the fill and the border of a rounded
  * element with `round_corners(ROUNDED)`, thus as a bezier `<path>`.
  */
class HtmlStyleSpec extends FunSuite:

  test("spaces and commas separate the tokens, and the case is not important"):
    assertEquals(HtmlStyle.parse("Rounded dashed"), HtmlStyle(rounded = true, dashed = true))
    assertEquals(HtmlStyle.parse("ROUNDED,,dotted"), HtmlStyle(rounded = true, dotted = true))
    assertEquals(HtmlStyle.parse("invis radial"), HtmlStyle(radial = true, invisible = true))

  test("SOLID clears only the dashed and dotted flags that come before it"):
    assertEquals(HtmlStyle.parse("dashed,dotted,solid,rounded"), HtmlStyle(rounded = true))
    assertEquals(HtmlStyle.parse("solid,dashed"), HtmlStyle(dashed = true))

  test("an unknown token has no effect"):
    assertEquals(HtmlStyle.parse("bold,rounded"), HtmlStyle(rounded = true))
    assertEquals(HtmlStyle(Map.empty[String, String]), HtmlStyle())

  /** The SVG of `src`. */
  private def svg(src: String): String =
    val r = Graphviz.renderFormats(src, Seq("svg"))
    assertEquals(r.status, "success", r.errors.toString)
    r.output("svg")

  test("a rounded table draws its fill and its border as paths, not as polygons"):
    val out = svg("""digraph { n [shape=plain, label=<<table style="rounded" bgcolor="red" border="1"><tr><td border="0">x</td></tr></table>>] }""")
    assert(out.contains("""<path fill="red" stroke="none" d="M"""), out)
    assert(out.contains("""<path fill="none" stroke="black" d="M"""), out)
    assert(!out.contains("""<polygon fill="red""""), out)

  test("a cell without COLOR takes the pencolor of its table"):
    val out = svg("""digraph { n [shape=plain, label=<<table color="blue" border="1" cellborder="1"><tr><td>x</td></tr></table>>] }""")
    assert(!out.contains("""stroke="black""""), out)
