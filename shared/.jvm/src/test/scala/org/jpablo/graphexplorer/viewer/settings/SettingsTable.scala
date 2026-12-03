package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Cluster, GraphType, Label, Layout, Shape}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.AttributeId

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/** The representative contexts of the settings, and the table of their effects (ADR 0005, "Verification").
  *
  * Law 3 keeps the table small: each drawer, and for the nodes one shape of each family and each shape that a rule
  * names.
  */
object SettingsTable:
  private val label = Label.attrId

  /** A short name of a drawer for the table. */
  def drawerName(d: Drawer): String = d match
    case Drawer.GraphvizPort        => "dot"
    case Drawer.GraphvizViz(engine) => engine.toString
    case Drawer.Mermaid             => "mermaid"
    case Drawer.ThreeD              => "3d"
    case Drawer.PlantUML            => "plantuml"

  def describe(c: Context): String =
    val mode  = if c.mode == Mode.Manual then "manual" else "auto"
    val lang  = c.language match
      case Language.Dot              => "dot"
      case Language.MermaidFlowchart => "flowchart"
      case Language.RenderOnly       => "render-only"
    val shape = c.shape.fold("")(s => s" shape=$s")
    val text  = if c.values.get(label).exists(_.nonEmpty) then " text" else " no-text"
    val st    = c.structure
    val parts = List(
      "loop"        -> st.loops,
      "parallel"    -> st.parallelArrows,
      "node-pairs"  -> st.nodePairs,
      "shared-ends" -> st.sharedEnds,
      "ports"       -> st.ports
    ).collect { case (n, true) => n }
    val struct = if parts.isEmpty then "" else parts.mkString(" ", "+", "")
    val values = shownValues.toList.sortBy(_.value).flatMap(id => c.values.get(id).map(v => s" $id=$v")).mkString
    s"${drawerName(c.drawer)} $mode $lang$struct$shape$text$values"

  /** The values that the table shows: the values that a rule of the registry reads, except the text. */
  private lazy val shownValues: Set[AttributeId] = Settings.all.flatMap(_.rule.valueIds).toSet - label

  private val manual = Drawing(Drawer.GraphvizViz(FreeLayoutAttributes.engine), Mode.Manual)

  /** The contexts of the Diagram panel: each drawer, the Manual mode, a diagram with no title and a render-only one.
    */
  val diagramContexts: List[Context] =
    def ctx(d: Drawing, title: String = "Title", language: Language = Language.Dot) =
      Context(Kind.Diagram, language, d.mode, d.drawer, values = Map(label -> title))
    Drawer.all.map(d => ctx(Drawing(d, Mode.Auto))) ++ List(
      ctx(manual),
      ctx(Drawing(Drawer.GraphvizPort, Mode.Auto), title = ""),
      ctx(Drawing(Drawer.Mermaid, Mode.Auto), language = Language.MermaidFlowchart),
      ctx(manual, language = Language.MermaidFlowchart),
      // A Mermaid flowchart with the Graphviz renderer, and in the 3D view.
      ctx(Drawing(Drawer.GraphvizPort, Mode.Auto), language = Language.MermaidFlowchart),
      ctx(Drawing(Drawer.ThreeD, Mode.Auto), language = Language.MermaidFlowchart),
      ctx(Drawing(Drawer.Mermaid, Mode.Auto), language = Language.RenderOnly)
    ) ++ structureContexts

  private lazy val loop     = Structure(loops = true, parallelArrows = false)
  private lazy val parallel = Structure(loops = false, parallelArrows = true)
  private lazy val both     = Structure(loops = true, parallelArrows = true)
  private lazy val pairs    = Structure(loops = true, parallelArrows = false, nodePairs = true)
  private lazy val shared   = Structure(loops = false, parallelArrows = false, sharedEnds = true)
  private lazy val ports    = Structure(loops = false, parallelArrows = false, ports = true)

  /** A Diagram context with the structure `s` and the graph attributes `attrs`, with the effective values of the
    * Manual mode (as `Contexts.diagram` gives them).
    */
  def structureContext(d: Drawing, s: Structure, attrs: (String, String)*): Context =
    val source = (("label" -> "Title") +: attrs).map((k, v) => AttributeId(k) -> v).toMap
    Context(Kind.Diagram, Language.Dot, d.mode, d.drawer, s, values = Contexts.diagramValues(d.mode, source))

  /** The contexts of the rules that read the structure (the node gap, Merge parallel): a loop, parallel arrows, two
    * loops on one node, arrows that share an end and a port, with the routings and the values that change the effect,
    * and each group of drawers that the rules name.
    */
  lazy val structureContexts: List[Context] =
    val auto  = (e: Layout) => Drawing(Drawer.ofEngine(e), Mode.Auto)
    val neato = auto(Layout.neato)
    List(
      structureContext(auto(Layout.dot), both),
      structureContext(neato, loop),
      structureContext(neato, parallel),
      structureContext(neato, both),
      structureContext(neato, loop, "splines" -> "spline"),
      structureContext(neato, loop, "splines" -> "ortho"),
      structureContext(neato, loop, "splines" -> "none"),
      structureContext(neato, parallel, "splines" -> "spline"),
      structureContext(neato, parallel, "splines" -> "polyline"),
      structureContext(neato, parallel, "splines" -> "curved"),
      structureContext(neato, parallel, "splines" -> "ortho"),
      structureContext(neato, parallel, "concentrate" -> "true"),
      structureContext(neato, both, "splines" -> "spline"),
      structureContext(auto(Layout.circo), parallel, "splines" -> "spline"),
      structureContext(auto(Layout.osage), parallel, "splines" -> "spline"),
      structureContext(auto(Layout.osage), parallel, "splines" -> "ortho"),
      structureContext(auto(Layout.sfdp), parallel, "splines" -> "spline"),
      structureContext(auto(Layout.sfdp), loop, "splines" -> "ortho"),
      structureContext(auto(Layout.sfdp), parallel, "splines" -> "spline", "overlap" -> "false"),
      structureContext(auto(Layout.patchwork), both),
      structureContext(manual, loop),
      // The Manual mode routes with splines=true for each routing of the source.
      structureContext(manual, parallel, "splines" -> "line"),
      // Merge parallel: the Hierarchical engine also merges arrows that share an end, and it reads a port.
      structureContext(auto(Layout.dot), shared),
      structureContext(auto(Layout.dot), shared, "splines" -> "none"),
      structureContext(auto(Layout.dot), pairs),
      structureContext(auto(Layout.dot), ports),
      structureContext(neato, pairs),
      structureContext(neato, shared),
      structureContext(neato, ports),
      structureContext(neato, parallel, "splines" -> "none"),
      structureContext(manual, shared)
    )

  /** The shapes of the node table: one shape of each family, and each shape that a rule of the registry names. */
  val nodeShapes: List[Shape] =
    val named = Settings.node.flatMap(_.rule.mentioned(Dimension.OfShape)).flatten.toSet
    val reps  = ShapeFamily.values.toList.map(_.representative)
    (reps ++ Shape.values.toList.filter(named.contains)).distinct

  def nodeContext(
      shape:    Shape,
      drawing:  Drawing = Drawing(Drawer.GraphvizPort, Mode.Auto),
      text:     String = "Node label",
      language: Language = Language.Dot
  ) =
    Context(Kind.Node, language, drawing.mode, drawing.drawer, shape = Some(shape), values = Map(label -> text))

  /** The contexts of the node toolbar: each shape with the dot port, some shapes with the other drawers, and a node
    * with no text.
    */
  val nodeContexts: List[Context] =
    val auto = (d: Drawer) => Drawing(d, Mode.Auto)
    nodeShapes.map(nodeContext(_)) ++ List(
      nodeContext(Shape.box, auto(Drawer.GraphvizViz(Layout.neato))),
      nodeContext(Shape.ellipse, auto(Drawer.GraphvizViz(Layout.neato))),
      nodeContext(Shape.box, auto(Drawer.GraphvizViz(Layout.patchwork))),
      nodeContext(Shape.box, manual),
      nodeContext(Shape.box, auto(Drawer.Mermaid)),
      // Mermaid draws the rounded corners only on a box. The browser oracle draws these shapes with real Mermaid.
      nodeContext(Shape.ellipse, auto(Drawer.Mermaid)),
      nodeContext(Shape.diamond, auto(Drawer.Mermaid)),
      nodeContext(Shape.box, auto(Drawer.ThreeD)),
      nodeContext(Shape.box, text = ""),
      // A Mermaid flowchart: Mermaid draws it, or Graphviz (the Manual mode, or the Graphviz renderer).
      nodeContext(Shape.box, auto(Drawer.Mermaid), language = Language.MermaidFlowchart),
      nodeContext(Shape.box, manual, language = Language.MermaidFlowchart),
      nodeContext(Shape.box, language = Language.MermaidFlowchart)
    )

  /** The contexts of the options of the Shape rows: the drawers that the rules name (Graphviz, patchwork, Mermaid and
    * the 3D view), the Manual mode, and each source language.
    */
  val shapeOptionContexts: List[Context] =
    val auto     = (d: Drawer) => Drawing(d, Mode.Auto)
    val ofShapes = (d: Drawing, l: Language) => nodeContext(Shape.box, d, language = l)
    List(
      ofShapes(auto(Drawer.GraphvizPort), Language.Dot),
      ofShapes(auto(Drawer.GraphvizViz(Layout.neato)), Language.Dot),
      ofShapes(auto(Drawer.GraphvizViz(Layout.patchwork)), Language.Dot),
      ofShapes(manual, Language.Dot),
      ofShapes(auto(Drawer.Mermaid), Language.Dot),
      ofShapes(auto(Drawer.ThreeD), Language.Dot),
      ofShapes(auto(Drawer.Mermaid), Language.MermaidFlowchart),
      ofShapes(manual, Language.MermaidFlowchart),
      ofShapes(auto(Drawer.GraphvizPort), Language.MermaidFlowchart)
    )

  private val auto = (d: Drawer) => Drawing(d, Mode.Auto)
  private val port = auto(Drawer.GraphvizPort)

  /** The theme of the app for the arrows of a directed graph: `dir=both`, `arrowhead=vee`, `arrowtail=none`. */
  private lazy val arrowTheme: Map[AttributeId, String] =
    ViewerGraph(tpe = GraphType.digraph).defaultEdgeTheme.values.map((k, v) => k -> v.toString)

  /** The context of an arrow with the text `text` and the attributes `attrs`, after the theme of the app. */
  def arrowContext(d: Drawing, text: String = "Arrow label", language: Language = Language.Dot, attrs: Seq[(String, String)] = Nil): Context =
    val values = arrowTheme ++ Map(label -> text).filter(_._2.nonEmpty) ++ attrs.map((k, v) => AttributeId(k) -> v)
    Context(Kind.Arrow, language, d.mode, d.drawer, values = values)

  /** The contexts of the arrow toolbar: each drawer, the Manual mode, an arrow with no text and one with an external
    * label only (Mermaid does not draw it), each direction, an arrow with no head, and a Mermaid flowchart.
    */
  val arrowContexts: List[Context] =
    Drawer.all.map(d => arrowContext(auto(d))) ++ List(
      arrowContext(manual),
      arrowContext(port, text = ""),
      arrowContext(port, text = "", attrs = List("xlabel" -> "X")),
      arrowContext(auto(Drawer.Mermaid), text = "", attrs = List("xlabel" -> "X")),
      arrowContext(port, attrs = List("dir" -> "forward")),
      arrowContext(port, attrs = List("dir" -> "back")),
      // An undirected graph: the theme of the app gives dir=none.
      arrowContext(port, attrs = List("dir" -> "none")),
      arrowContext(port, attrs = List("arrowhead" -> "none")),
      arrowContext(auto(Drawer.Mermaid), language = Language.MermaidFlowchart),
      arrowContext(manual, language = Language.MermaidFlowchart)
    )

  /** The contexts of an option of a row: each drawer and the Manual mode. Only the drawer changes the effect of an
    * option from the effect of its row (Mermaid draws some ends and strokes only).
    */
  val optionContexts: List[Context] = Drawer.all.map(d => arrowContext(auto(d))) :+ arrowContext(manual)

  /** The context of a group with the title `title`. */
  def groupContext(d: Drawing, title: String = "Group label", cluster: Boolean = true, language: Language = Language.Dot): Context =
    val values = Map(label -> title, Cluster.attrId -> cluster.toString)
    Context(Kind.Group, language, d.mode, d.drawer, values = values)

  /** The contexts of the group toolbar: each drawer, the Manual mode, a group with no title, a group that is not a
    * cluster, and a Mermaid flowchart.
    */
  val groupContexts: List[Context] =
    Drawer.all.map(d => groupContext(auto(d))) ++ List(
      groupContext(manual),
      groupContext(port, title = ""),
      groupContext(port, cluster = false),
      groupContext(auto(Drawer.GraphvizViz(Layout.neato)), cluster = false),
      groupContext(auto(Drawer.GraphvizViz(Layout.patchwork)), title = ""),
      groupContext(auto(Drawer.Mermaid), title = ""),
      groupContext(auto(Drawer.Mermaid), cluster = false),
      groupContext(auto(Drawer.Mermaid), language = Language.MermaidFlowchart),
      groupContext(manual, language = Language.MermaidFlowchart)
    )

  def describe(e: Effect): String = e match
    case Effect.Applies                => "applies"
    case Effect.Inactive(reason, fix)  =>
      val f = fix match
        case Fix.ChangeEngine(to) => s"ChangeEngine(${to.map(drawerName).mkString(",")})"
        case other                => other.toString
      s"inactive [$f] $reason"

  /** The whole table, one line for each setting and context. */
  def render(): String =
    val rows =
      for
        (settings, contexts) <- List(
                                  Settings.diagram -> diagramContexts,
                                  Settings.node    -> nodeContexts,
                                  Settings.shapes  -> shapeOptionContexts,
                                  Settings.arrow   -> arrowContexts,
                                  Settings.group   -> groupContexts
                                )
        s                    <- settings
        c                    <- if s.kind == Kind.Arrow && s.option.isDefined then optionContexts else contexts
      yield f"${s.name}%-28s | ${describe(c)}%-40s | ${describe(s.rule.effect(c))}"
    (header ++ rows).mkString("", "\n", "\n")

  private val header = List(
    "# The effect of each setting in the representative contexts (ADR 0005).",
    "# SettingsGoldenSpec compares this file with the registry. To accept a change of a rule, run",
    "#   sbt --client \"sharedJVM/testOnly org.jpablo.graphexplorer.viewer.settings.SettingsGoldenSpec\"",
    "# and copy the file that the failure names over this file. Then review the diff.",
    "# Columns: setting | drawer mode language shape text | effect [fix] reason"
  )

  /** The root of the repository: the first parent of the working directory with a `shared/.jvm` directory. */
  lazy val repoRoot: File =
    Iterator
      .iterate(File(sys.props("user.dir")).getCanonicalFile)(_.getParentFile)
      .takeWhile(_ != null)
      .find(d => File(d, "shared/.jvm").isDirectory)
      .getOrElse(sys.error(s"no shared/.jvm above ${sys.props("user.dir")}"))

  val goldenPath = "shared/.jvm/src/test/resources/settings/effects.golden.txt"
  val actualPath = "shared/.jvm/target/settings-effects.actual.txt"

  def read(path: String): Option[String] =
    val f = File(repoRoot, path)
    Option.when(f.isFile)(String(Files.readAllBytes(f.toPath), StandardCharsets.UTF_8))

  def write(path: String, text: String): Unit =
    val f = File(repoRoot, path)
    f.getParentFile.mkdirs()
    Files.write(f.toPath, text.getBytes(StandardCharsets.UTF_8))
