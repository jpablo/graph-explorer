package org.jpablo.graphexplorer.graphviz

import munit.FunSuite

/** A nested table in a cell that is taller than the table.
  *
  * Found on 2026-12-02 in a user diagram ("THE NUMBERS" of rag-search-tool-status.dot): an outer table has one row
  * with two cells, and each cell holds a nested table. The right table is taller, so the row is taller than the left
  * table. Graphviz 13.0.1 stretches the left table to the height of its cell, and it draws the table from the top of
  * the cell. The port stretched the table, but it drew it 189 pt too high, above the top of the outer table. All the
  * other parts of that drawing (the 49 edges, the other nodes) were byte-exact.
  *
  * Graphviz gives the same drawing for VALIGN="TOP", "MIDDLE" and "BOTTOM": a nested table fills its cell.
  *
  * The expected lines are the svg of the node from the oracle (@viz-js/viz 3.14.0, Graphviz 13.0.1), for this source.
  */
class NestedTableStretchSpec extends FunSuite:

  private def dot(valign: String) =
    s"""digraph G {
       |  n [shape=plaintext, margin=0, label=<
       |    <TABLE BORDER="0" CELLBORDER="0" CELLSPACING="12" CELLPADDING="0">
       |    <TR><TD VALIGN="$valign">
       |      <TABLE BORDER="0" CELLBORDER="1" CELLSPACING="0" CELLPADDING="5" BGCOLOR="white">
       |      <TR><TD>a</TD></TR>
       |      <TR><TD>b</TD></TR>
       |      </TABLE>
       |    </TD><TD VALIGN="$valign">
       |      <TABLE BORDER="0" CELLBORDER="1" CELLSPACING="0" CELLPADDING="5" BGCOLOR="white">
       |      <TR><TD>c</TD></TR>
       |      <TR><TD>d</TD></TR>
       |      <TR><TD>e</TD></TR>
       |      <TR><TD>f</TD></TR>
       |      </TABLE>
       |    </TD></TR>
       |    </TABLE>
       |  >];
       |}""".stripMargin

  /** Lines 11 to 28 of the oracle svg: the background, then the node with its two nested tables. */
  private val expected =
    """
      |<polygon fill="white" stroke="none" points="-4,4 -4,-143.2 78,-143.2 78,4 -4,4"/>
      |<!-- n -->
      |<g id="node1" class="node">
      |<title>n</title>
      |<polygon fill="white" stroke="none" points="12,-12 12,-127.2 31,-127.2 31,-12 12,-12"/>
      |<polygon fill="none" stroke="black" points="12,-69.6 12,-127.2 31,-127.2 31,-69.6 12,-69.6"/>
      |<text xml:space="preserve" text-anchor="start" x="18.39" y="-94.2" font-family="Times,serif" font-size="14.00">a</text>
      |<polygon fill="none" stroke="black" points="12,-12 12,-69.6 31,-69.6 31,-12 12,-12"/>
      |<text xml:space="preserve" text-anchor="start" x="18" y="-36.6" font-family="Times,serif" font-size="14.00">b</text>
      |<polygon fill="white" stroke="none" points="43,-12 43,-127.2 62,-127.2 62,-12 43,-12"/>
      |<polygon fill="none" stroke="black" points="43,-98.4 43,-127.2 62,-127.2 62,-98.4 43,-98.4"/>
      |<text xml:space="preserve" text-anchor="start" x="49.39" y="-108.6" font-family="Times,serif" font-size="14.00">c</text>
      |<polygon fill="none" stroke="black" points="43,-69.6 43,-98.4 62,-98.4 62,-69.6 43,-69.6"/>
      |<text xml:space="preserve" text-anchor="start" x="49" y="-79.8" font-family="Times,serif" font-size="14.00">d</text>
      |<polygon fill="none" stroke="black" points="43,-40.8 43,-69.6 62,-69.6 62,-40.8 43,-40.8"/>
      |<text xml:space="preserve" text-anchor="start" x="49.39" y="-51" font-family="Times,serif" font-size="14.00">e</text>
      |<polygon fill="none" stroke="black" points="43,-12 43,-40.8 62,-40.8 62,-12 43,-12"/>
      |<text xml:space="preserve" text-anchor="start" x="50.17" y="-22.2" font-family="Times,serif" font-size="14.00">f</text>""".stripMargin

  private def nodeLines(valign: String): String =
    val result = Graphviz.renderFormats(dot(valign), Seq("svg"))
    val svg    = result.output.getOrElse("svg", fail(s"no svg: $result"))
    svg.linesIterator.slice(10, 28).mkString("\n")

  Seq("TOP", "MIDDLE", "BOTTOM").foreach: valign =>
    test(s"VALIGN=$valign: the shorter nested table fills its cell from the top of the cell, as in Graphviz"):
      assertEquals(nodeLines(valign), expected.stripPrefix("\n"))
