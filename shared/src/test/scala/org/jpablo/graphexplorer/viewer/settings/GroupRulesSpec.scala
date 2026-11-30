package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import upickle.default.read

/** When a setting of the group toolbar has an effect (ADR 0005, "Groups").
  *
  * The facts come from the drawings of viz-js 3.14 (Graphviz 13) and of the dot port (`SettingsOracleSpec`,
  * `SettingsBrowserOracleSpec`):
  *
  *   - sfdp, twopi and circo draw no group box. The other engines and the Manual mode draw a box for a cluster only.
  *   - Patchwork draws the box of a cluster, but not its title.
  *   - The title settings (the alignment and the font) need a title.
  *   - Only the Hierarchical engine reads the rank, and only for a group that is not a cluster.
  *   - Mermaid draws each group as a box with its title (the id when it has no title), its fill, its border color and
  *     width, and its font.
  */
class GroupRulesSpec extends FunSuite:

  private def graph(dot: String): ViewerGraph =
    val json = ScalaGraphviz.structureJson(dot).fold(e => fail(s"setup: could not read $dot: $e"), identity)
    toViewerGraph(read[SimpleGraph](json))

  /** The context of the group of `dot` (the only group other than the root), as the app makes it. */
  private def group(dot: String, drawing: Drawing = port, language: Language = Language.Dot): Context =
    val g  = graph(dot)
    val id = g.groups.keys.find(_ != ViewerGraphElements.defaultRootId).getOrElse(fail(s"setup: no group in $dot"))
    Contexts.element(drawing, language, g, id).getOrElse(fail(s"setup: no context for $id"))

  private val port   = Drawing(Drawer.GraphvizPort, Mode.Auto)
  private val manual = Drawing(Drawer.GraphvizViz(Layout.neato), Mode.Manual)
  private def auto(engine: Layout) = Drawing(Drawer.ofEngine(engine), Mode.Auto)
  private val mermaid = Drawing(Drawer.Mermaid, Mode.Auto)

  private val cluster   = "digraph G { subgraph cluster_k { label=\"Group label\"; a; b } a -> b; b -> c }"
  private val untitled  = "digraph G { subgraph cluster_k { a; b } a -> b; b -> c }"
  private val plain     = "digraph G { subgraph k { a; b } a -> b; b -> c }"
  private val boxRows   = List(CornerStyle, FillColor, PenColor, BorderStyle, PenWidth, InvisibleStyle, URL)
  private val titleRows = List(ClusterLabelLoc, LabelJust, FontColor, FontName, FontSize)

  private def effect(attr: DotAttribute[?], c: Context): Effect = Settings.effect(Kind.Group, attr, List(c)).effect

  private def assertApplies(attr: DotAttribute[?], c: Context)(using munit.Location): Unit =
    assertEquals(effect(attr, c), Effect.Applies, s"${attr.attrId} in $c")

  private def assertInactive(attr: DotAttribute[?], c: Context, fix: Fix)(using munit.Location): Unit =
    effect(attr, c) match
      case Effect.Inactive(_, f) => assertEquals(f, fix, s"${attr.attrId} in $c")
      case Effect.Applies        => fail(s"${attr.attrId} applies in $c")

  private def assertNoEffect(attr: DotAttribute[?], c: Context)(using munit.Location): Unit =
    assert(!effect(attr, c).applies, s"${attr.attrId} applies in $c")

  test("each row of the group toolbar is in the registry"):
    val names = Settings.group.map(_.name).toSet
    List(
      "label", "cornerstyle", "fillcolor", "pencolor", "borderstyle", "penwidth", "labelloc", "labeljust", "fontcolor",
      "fontname", "fontsize", "invisiblestyle", "cluster", "rank", "URL"
    ).foreach(n => assert(names.contains(s"group $n"), s"no group setting $n"))

  test("sfdp, twopi and circo draw no group box: every group setting has no effect"):
    for
      engine <- List(Layout.sfdp, Layout.twopi, Layout.circo)
      s      <- Settings.group
    do
      s.rule.effect(group(cluster, auto(engine))) match
        case Effect.Inactive(_, Fix.ChangeEngine(to)) => assert(!to.contains(Drawer.ofEngine(engine)), s"${s.name}: $to")
        case other                                    => fail(s"${s.name} in $engine: $other")

  test("the other engines and the Manual mode draw the box and the title of a cluster"):
    for
      d    <- List(port, auto(Layout.neato), auto(Layout.fdp), auto(Layout.osage), manual)
      attr <- Label :: Cluster :: boxRows ++ titleRows
    do assertApplies(attr, group(cluster, d))

  test("patchwork draws the box of a cluster, but not its title"):
    val c = group(cluster, auto(Layout.patchwork))
    (Cluster :: boxRows).foreach(assertApplies(_, c))
    (Label :: titleRows).foreach(assertNoEffect(_, c))

  test("a group that is not a cluster draws no box"):
    val c = group(plain)
    (boxRows ++ titleRows).foreach(attr => assertInactive(attr, c, Fix.RemoveValue))
    assertApplies(Cluster, c)

  test("the title settings need a title"):
    val c = group(untitled)
    titleRows.foreach(attr => assertInactive(attr, c, Fix.RemoveValue))
    (Label :: boxRows).foreach(assertApplies(_, c))

  test("only the Hierarchical engine reads the rank, and only for a group that is not a cluster"):
    assertApplies(Rank, group(plain))
    assertInactive(Rank, group(cluster), Fix.RemoveValue)
    assertInactive(Rank, group(plain, auto(Layout.neato)), Fix.ChangeEngine(List(Drawer.GraphvizPort)))
    assertInactive(Rank, group(plain, manual), Fix.Arrange)

  test("Mermaid draws the title, the fill, the border color and width, and the font"):
    val c = group(cluster, mermaid)
    List(Label, FillColor, PenColor, PenWidth, FontColor, FontName, FontSize).foreach(assertApplies(_, c))
    List(CornerStyle, BorderStyle, ClusterLabelLoc, LabelJust, InvisibleStyle, Cluster, Rank, URL).foreach(assertNoEffect(_, c))

  test("Mermaid draws each group as a box, and shows the id of a group with no title"):
    List(FillColor, FontColor).foreach(attr => assertApplies(attr, group(plain, mermaid)))
    assertApplies(FontName, group(untitled, mermaid))

  test("the 3D view draws no group box"):
    assertInactive(FillColor, group(cluster, Drawing(Drawer.ThreeD, Mode.Auto)), Fix.Leave3D)
