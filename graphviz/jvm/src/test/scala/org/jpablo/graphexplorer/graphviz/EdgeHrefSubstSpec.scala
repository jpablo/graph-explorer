package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.AttrResolver
import org.jpablo.graphexplorer.graphviz.output.Svg

/** The escapes in the href of an arrow and of a node (strdup_and_subst_obj0 in lib/common/labels.c).
  *
  * In the href of an arrow, `\E` is the arrow name `tail[:port]->head[:port]` (`--` in a graph), `\T` is the tail,
  * `\H` is the head, `\L` is the label text, and `\G` is the root graph. In the href of a node, `\E` is empty and `\L`
  * is the label text. An escape that has no value for the object stays as it is (for example `\N` in an arrow, or `\L`
  * in an arrow with no label). Each expected line comes from viz-js 3.14.0 and native dot 14.1.5: both give the same
  * lines.
  */
class EdgeHrefSubstSpec extends FunSuite:

  private def svg(src: String): Vector[String] =
    Svg.svg(AttrResolver.resolve(DotParser.parse(src).toOption.get)).linesIterator.toVector

  private def assertLines(src: String, expected: String*)(using munit.Location): Unit =
    val out = svg(src)
    expected.foreach(l => assert(out.contains(l), s"no line\n  $l\nin\n${out.mkString("\n")}"))

  test("the href of an arrow with ports expands \\E, \\T, \\H, \\L and \\G"):
    assertLines(
      """digraph G { node [shape=record]; a [label="<p>x|<q>y"]; b; a:p -> b:n [URL="e/\E/\T/\H/\L/\G/\N/\\x", label="lab", labelURL="l/\E", headURL="h/\H", headlabel="hl", tooltip="t \E"]; a -> b [URL="\E"] }""",
      """<g id="a_edge1"><a xlink:href="e/a:p-&gt;b:n/a/b/lab/G/\N/\x" xlink:title="t E">""",
      """<g id="a_edge1&#45;label"><a xlink:href="l/a:p-&gt;b:n" xlink:title="lab">""",
      """<g id="a_edge1&#45;headlabel"><a xlink:href="h/b" xlink:title="hl">""",
      """<g id="a_edge2"><a xlink:href="a-&gt;b">"""
    )

  test("in an undirected graph \\E joins the ends with --, and \\L with no label stays"):
    assertLines(
      """graph U { a -- b [URL="\E|\T|\H|\L"] }""",
      """<g id="a_edge1"><a xlink:href="a--b|a|b|\L">"""
    )

  test("in the href of a node \\E is empty and \\L is the label text"):
    assertLines(
      """digraph G { a [URL="\E|\T|\H|\L|\N"] }""",
      """<g id="a_node1"><a xlink:href="|\T|\H|a|a" xlink:title="a">"""
    )
