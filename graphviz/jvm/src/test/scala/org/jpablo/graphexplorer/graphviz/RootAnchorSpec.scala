package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.AttrResolver
import org.jpablo.graphexplorer.graphviz.output.Svg

/** The anchor of the root graph and the `id` of the root graph in the SVG
  * output (emit_page, getObjId, initMapData in lib/common/emit.c). The
  * corpus cases 410 and 411 check the anchor byte by byte. These cases add
  * the root `id` and the `\G`/`\N` substitution in an href. Each expected
  * line comes from viz-js 13.0.1.
  */
class RootAnchorSpec extends FunSuite:

  private def svg(src: String): Vector[String] =
    Svg.svg(AttrResolver.resolve(DotParser.parse(src).toOption.get)).linesIterator.toVector

  private def assertLines(src: String, expected: String*)(using munit.Location): Unit =
    val out = svg(src)
    expected.foreach(l => assert(out.contains(l), s"no line\n  $l\nin\n${out.mkString("\n")}"))

  test("the root id replaces graph0 and prefixes the default ids"):
    assertLines(
      """digraph G { id="r\G"; subgraph cluster_a { id=""; URL="u"; b } c [URL="x", id="mine"]; d [tooltip="t"]; c -> d [URL="e"]; b -> c }""",
      """<g id="rG" class="graph" transform="scale(1 1) rotate(0) translate(4 200)">""",
      """<g id="rG_clust1" class="cluster">""",
      """<g id="a_rG_clust1"><a xlink:href="u">""",
      """<g id="rG_node1" class="node">""",
      """<g id="mine" class="node">""",
      """<g id="a_mine"><a xlink:href="x" xlink:title="c">""",
      """<g id="rG_node3" class="node">""",
      """<g id="a_rG_node3"><a xlink:title="t">""",
      """<g id="rG_edge1" class="edge">""",
      """<g id="a_rG_edge1"><a xlink:href="e">""",
      """<g id="rG_edge2" class="edge">""")

  test("the root anchor takes the root id, and a cluster inherits the root tooltip"):
    assertLines(
      """digraph G { id="top"; tooltip="T"; subgraph cluster_a { id="cl"; style=filled; fillcolor="red:blue"; b } }""",
      """<g id="top" class="graph" transform="scale(1 1) rotate(0) translate(4 72)">""",
      """<g id="a_top"><a xlink:title="T">""",
      """<g id="a_cl"><a xlink:title="T">""",
      """<linearGradient id="cl_l_0" gradientUnits="userSpaceOnUse" x1="8" y1="-34" x2="78" y2="-34" >""",
      """<g id="top_node1" class="node">""")

  test("an href gets the graph name and the node name, and a double backslash becomes one"):
    assertLines("""digraph G { URL="https://x\G"; a }""",
      """<g id="a_graph0"><a xlink:href="https://xG">""")
    assertLines("""digraph G { subgraph cluster_a { URL="u\G"; b } c [URL="n\N\\x"] }""",
      """<g id="a_clust1"><a xlink:href="ucluster_a">""",
      """<g id="a_node2"><a xlink:href="nc\x" xlink:title="c">""")

  test("an empty href falls back to URL"):
    assertLines("""digraph G { c [href="", URL="x"] }""",
      """<g id="a_node1"><a xlink:href="x" xlink:title="c">""")

  test("an HTML graph label is the default tooltip as raw text, and the label is in the anchor"):
    val out = svg("""digraph G { href="h"; URL="u"; label=<<b>x</b>>; a }""")
    val open = out.indexOf("""<g id="a_graph0"><a xlink:href="h" xlink:title="&lt;b&gt;x&lt;/b&gt;">""")
    assert(open > 0, out.mkString("\n"))
    assert(out(open + 1).startsWith("<polygon fill=\"white\""), out(open + 1))
    assert(out(open + 2).startsWith("<text "), out(open + 2))
    assertEquals(out.slice(open + 3, open + 5), Vector("</a>", "</g>"))

  test("no anchor without href, URL or tooltip (target alone is not enough)"):
    val out = svg("""digraph G { target="_top"; label="x"; a }""")
    assert(!out.exists(_.contains("a_graph0")), out.mkString("\n"))
