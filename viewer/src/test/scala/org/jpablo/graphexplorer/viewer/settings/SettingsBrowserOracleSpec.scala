package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.graphviz.Graphviz
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, Layout, Shape}
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.{Attributes, NodeId, ViewerNode}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers

import scala.collection.immutable.VectorMap
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration.*

/** The oracle of the rules for viz-js and the Manual mode (ADR 0005, "Verification").
  *
  * The same test as `SettingsOracleSpec` (shared, JVM) for the drawers that the JVM does not have: each viz-js engine
  * and the Manual mode (`neato` with pinned nodes, as `FreeLayout` draws). For each setting and context, the test
  * draws the element with the base attributes of the probe, and with each probe value. The drawings differ if and only
  * if the rule says `Applies`.
  *
  * Law 3 keeps the matrix small. The node rules name the drawer only for patchwork, Mermaid and the 3D view, and the
  * JVM test covers each shape family with the dot port. Thus the nodes need one engine inside (`neato`) and one outside
  * (`patchwork`), with a few shapes.
  *
  * Mermaid is not in this test (later batch).
  */
class SettingsBrowserOracleSpec extends FunSuite with TestHelpers:
  override val munitTimeout = 180.seconds

  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[SettingsBrowserOracleSpec] $clue")

  private val label = Label.attrId

  private def normalize(svg: String): String =
    svg.replaceAll("(?s)<!--.*?-->", "").replaceAll("""\sid="[^"]*"""", "").trim

  private def render(graphviz: Graphviz, dot: String): Option[String] =
    graphviz.textToSvgOnly(DotText(dot)).toOption.map(svg => normalize(svg.outerHTML))

  /** The mismatch of `s` in `c`, or None. `text` gives the DOT text for the extra attributes. */
  private def mismatch(graphviz: Graphviz, s: Setting, c: Context, where: String, text: Seq[(String, String)] => String): Option[String] =
    val base    = render(graphviz, text(Nil))
    val probes  = s.probe.values.map(v => render(graphviz, text(v)))
    val differs = probes.exists(p => p.isDefined && p != base)
    val applies = s.rule.effect(c).applies
    Option.when(applies != differs):
      val what = if applies then "the rule says Applies, and no probe changes the drawing"
                 else "the rule says Inactive, and a probe changes the drawing"
      s"${s.name} in $where: $what${if base.isEmpty || probes.exists(_.isEmpty) then " (a render failed)" else ""}"

  private def diagramContext(d: Drawing): Context =
    Context(Kind.Diagram, Language.Dot, d.mode, d.drawer, None, Map(label -> "Title"))

  private def diagramMismatches(graphviz: Graphviz, d: Drawing, text: Seq[(String, String)] => String, where: String): List[String] =
    Settings.diagram
      .filter(_.probe.values.nonEmpty)
      .flatMap(s => mismatch(graphviz, s, diagramContext(d), where, extra => text(s.probe.base ++ extra)))

  /** True when two drawings of the same text are the same. sfdp gives a new drawing for each render in one viz-js
    * instance (defect 4 of the ADR), and then the oracle cannot compare.
    */
  private def stable(graphviz: Graphviz, dot: String): Boolean = render(graphviz, dot) == render(graphviz, dot)

  private val vizEngines = Layout.values.toList.filter(_ != Layout.dot)

  vizEngines.foreach: engine =>
    test(s"the Diagram rules agree with the drawings of viz-js $engine"):
      withGraphviz: graphviz =>
        val text = (attrs: Seq[(String, String)]) => Probe.diagramText(("layout" -> engine.toString) +: attrs)
        if !stable(graphviz, text(Nil)) then
          println(s"[SettingsBrowserOracleSpec] $engine gives a new drawing for each render: the oracle skips it")
        else
          val ms = diagramMismatches(graphviz, Drawing(Drawer.GraphvizViz(engine), Mode.Auto), text, engine.toString)
          check(ms.isEmpty, ms.mkString("\n", "\n", ""))

  test("the Diagram rules agree with the drawings of the Manual mode"):
    withGraphviz: graphviz =>
      val manual = Drawing(Drawer.GraphvizViz(FreeLayoutAttributes.engine), Mode.Manual)
      val ms     = diagramMismatches(graphviz, manual, Probe.manualText, "the Manual mode")
      check(ms.isEmpty, ms.mkString("\n", "\n", ""))

  /** The context of a node with the shape `shape`, from a graph, as the app makes it. */
  private def nodeContext(d: Drawing, shape: Shape): Context =
    val n     = NodeId("n")
    val graph = ViewerGraph(
      ViewerGraphElements(nodes = VectorMap(n -> ViewerNode.nodeNoDefaults(n, Attributes.of("shape" -> shape.toString, "label" -> "Node label"))))
    )
    Contexts.element(d, Language.Dot, graph, n).get

  private val nodeCases: List[(Layout, Shape)] =
    List(Layout.neato -> Shape.box, Layout.neato -> Shape.ellipse) ++
      List(Shape.box, Shape.ellipse, Shape.polygon, Shape.plaintext).map(Layout.patchwork -> _)

  nodeCases.foreach: (engine, shape) =>
    test(s"the node rules agree with the drawings of viz-js $engine, for a $shape"):
      withGraphviz: graphviz =>
        val d = Drawing(Drawer.GraphvizViz(engine), Mode.Auto)
        val ms =
          Settings.node
            .filter(_.probe.values.nonEmpty)
            .flatMap: s =>
              mismatch(
                graphviz,
                s,
                nodeContext(d, shape),
                s"$engine, $shape",
                extra => Probe.nodeText(shape.toString, "Node label", s.probe.base ++ extra, graph = List("layout" -> engine.toString))
              )
        check(ms.isEmpty, ms.mkString("\n", "\n", ""))
