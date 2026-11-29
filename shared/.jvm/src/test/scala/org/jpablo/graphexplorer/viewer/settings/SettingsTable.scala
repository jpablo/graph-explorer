package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, Layout, Shape}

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

  def describe(c: Context): String =
    val mode  = if c.mode == Mode.Manual then "manual" else "auto"
    val lang  = c.language match
      case Language.Dot               => "dot"
      case Language.MermaidFlowchart  => "flowchart"
      case Language.MermaidRenderOnly => "render-only"
    val shape = c.shape.fold("")(s => s" shape=$s")
    val text  = if c.values.get(label).exists(_.nonEmpty) then " text" else " no-text"
    s"${drawerName(c.drawer)} $mode $lang$shape$text"

  private val manual = Drawing(Drawer.GraphvizViz(FreeLayoutAttributes.engine), Mode.Manual)

  /** The contexts of the Diagram panel: each drawer, the Manual mode, a diagram with no title and a render-only one.
    */
  val diagramContexts: List[Context] =
    def ctx(d: Drawing, title: String = "Title", language: Language = Language.Dot) =
      Context(Kind.Diagram, language, d.mode, d.drawer, None, Map(label -> title))
    Drawer.all.map(d => ctx(Drawing(d, Mode.Auto))) ++ List(
      ctx(manual),
      ctx(Drawing(Drawer.GraphvizPort, Mode.Auto), title = ""),
      ctx(Drawing(Drawer.Mermaid, Mode.Auto), language = Language.MermaidFlowchart),
      ctx(manual, language = Language.MermaidFlowchart),
      ctx(Drawing(Drawer.Mermaid, Mode.Auto), language = Language.MermaidRenderOnly)
    )

  /** The shapes of the node table: one shape of each family, and each shape that a rule of the registry names. */
  val nodeShapes: List[Shape] =
    val named = Settings.node.flatMap(_.rule.mentioned(Dimension.OfShape)).flatten.toSet
    val reps  = ShapeFamily.values.toList.map(_.representative)
    (reps ++ Shape.values.toList.filter(named.contains)).distinct

  def nodeContext(shape: Shape, drawing: Drawing = Drawing(Drawer.GraphvizPort, Mode.Auto), text: String = "Node label") =
    Context(Kind.Node, Language.Dot, drawing.mode, drawing.drawer, Some(shape), Map(label -> text))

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
      nodeContext(Shape.box, auto(Drawer.ThreeD)),
      nodeContext(Shape.box, text = "")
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
        (settings, contexts) <- List(Settings.diagram -> diagramContexts, Settings.node -> nodeContexts)
        s                    <- settings
        c                    <- contexts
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
