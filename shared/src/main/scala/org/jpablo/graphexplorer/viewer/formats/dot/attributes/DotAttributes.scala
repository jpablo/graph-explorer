package org.jpablo.graphexplorer.viewer.formats.dot.attributes

import org.jpablo.graphexplorer.viewer.models.{AttributeId, Attributes}
import org.jpablo.graphexplorer.viewer.settings.Rule
import org.jpablo.graphexplorer.viewer.settings.Rule.*
import org.jpablo.graphexplorer.viewer.settings.{Drawer, Kind, Routing, ShapeFamily, graphvizBool, graphvizBoolOf}

import scala.util.Try

enum ArrowType derives CanEqual:
  case none,
    vee,
    normal,
    onormal,
    odot,
    box,
    crow,
    curve,
    diamond,
    dot,
    inv,
    tee,
    obox,
    odiamond,
    halfvee

object ArrowType:
  val synonyms =
    Map(
    )

object ArrowHead extends DotAttributeEnum[ArrowType]:
  override def appliesWhenOn(kind: Kind): Rule = if kind == Kind.Arrow then ElementFacts.head else appliesWhen
  val default                  = ArrowType.vee
  val label                    = "Head"
  def values: Array[ArrowType] = ArrowType.values

object ArrowSize extends DotAttributeSimple[Double]:
  override def appliesWhenOn(kind: Kind): Rule = if kind == Kind.Arrow then ElementFacts.drawnEnd else appliesWhen
  val label                    = "Arrow Size"
  val default                  = 1.0
  override val placeholderText = "Enter arrow size here"

object ArrowTail extends DotAttributeEnum[ArrowType]:
  override def appliesWhenOn(kind: Kind): Rule = if kind == Kind.Arrow then ElementFacts.tail else appliesWhen
  val default                  = ArrowType.none // default for dir=forward
  val label                    = "Tail"
  def values: Array[ArrowType] = ArrowType.values

object BgColor extends DotAttributeSimple[String]:
  val label                    = "Background color"
  val default                  = "#ffffff"
  override val placeholderText = "Enter background color here"

object Cluster extends DotAttributeEnum[Boolean]:
  override def appliesWhenOn(kind: Kind): Rule = if kind == Kind.Group then ElementFacts.boxEngines else appliesWhen
  def label: String          = "Cluster"
  def default: Boolean       = false
  def values: Array[Boolean] = Array(true, false)

object ClusterLabelLoc extends GroupLabelLocT:
  override def appliesWhenOn(kind: Kind): Rule = if kind == Kind.Group then ElementFacts.groupTitle else appliesWhen
  import GroupLabelLoc.*
  def default = t

enum ClusterStyle:
  case filled, striped, rounded

object ClusterStyle extends DotAttributeEnum[ClusterStyle]:
  override def attrId = Style.attrId
  val default         = filled // This seems incorrect as the default is empty
  val label           = "Cluster Style"

/** Border color
  */
object Color extends DotAttributeSimple[String]:
  override def appliesWhenOn(kind: Kind): Rule = kind match
    case Kind.Arrow => always
    case _          => appliesWhen
  // ADR 0005: a shape with no outline draws no border.
  override def appliesWhen: Rule = shapes("the border color", ShapeFamily.values.filter(_ != ShapeFamily.Plain).toSeq*)
  val label                    = "Border"
  val default                  = "#000000"
  override val placeholderText = "Enter color here"

/** Merge parallel (`concentrate`).
  *
  * The engines other than the Hierarchical one merge only the arrows that join the same two nodes
  * ([[org.jpablo.graphexplorer.viewer.settings.Structure.sameNodes]]): `equivEdge` and `makeStraightEdges` keep one
  * arrow of each group, and the orthogonal routing keeps one arrow for each pair of nodes. They do not move the nodes,
  * so a routing that draws no arrows gives no change.
  *
  * The Hierarchical engine also merges the arrows that share an end (`dot_concentrate` in `conc.c`), and two opposite
  * arrows (`class2.c`). A flat arrow with a port between two adjacent nodes gets a small layout of its own
  * (`make_flat_adj_edges`), and the merge changes that layout too. The merge also moves the nodes, so the routing does
  * not change the effect. The rule shows the row for each graph with these facts. Thus it also shows the row when the
  * two arrows that share an end are on adjacent ranks, and then the merge has no effect.
  *
  * These facts come from the drawings of generated graphs: about 30,000 with the dot port, and about 12,000 with viz-js
  * 3.14 (Graphviz 13). See `SettingsOracleSpec` and `SettingsBrowserOracleSpec`.
  */
object Concentrate extends DotAttributeSimple[Boolean]:
  private val what = "the merge of parallel arrows"

  /** The Hierarchical engine: arrows that share an end, two arrows between the same two nodes, or a port. */
  private val hierarchical: Rule =
    structure(
      s => s.sharedEnds || s.sameNodes || s.ports,
      "The Hierarchical engine merges only arrows that share an end, and this diagram has none."
    ) || engines(_ != Layout.dot, what)

  /** The other engines: two arrows between the same two nodes, with a routing that draws arrows. */
  private val others: Rule =
    (structure(_.sameNodes, "This engine merges only parallel arrows, and this diagram has none.") &&
      whenValueOption(Splines.attrId, v => Routing.of(v).drawsArrows, "This routing draws no arrows.")) ||
      engines(_ == Layout.dot, what)

  // The failure of `a || b` is the failure of `a`. Thus each disjunction puts its structure condition first, and its
  // engine condition is the exception. The engine of the diagram passes the engine condition of one disjunction only.
  override def appliesWhen: Rule = engines(_ != Layout.patchwork, what) && hierarchical && others

  val label   = "Concentrate"
  val default = false

object Constraint extends DotAttributeSimple[Boolean]:
  override def appliesWhen: Rule = engines(_ == Layout.dot, "the constraint")
  val label                 = "Constraint"
  val default               = true

/** How the drawing shows a crossing of two arrows. */
enum Crossings derives CanEqual:
  /** As Graphviz draws it: the two arrows are whole. */
  case none

  /** The lower arrow has a gap. */
  case gap

/** The look of each crossing of two arrows (`crossings`). It is an attribute of Graph Explorer: Graphviz ignores it, and
  * the app applies it to the drawing of Graphviz (see `FinishStep` of the viewer). With no value, or with a value that
  * is not in [[Crossings]], the drawing does not change.
  *
  * The rule does not model the crossings themselves: the row shows also for a diagram where no arrows cross.
  */
object Crossings extends DotAttributeEnum[Crossings]:
  override def appliesWhen: Rule =
    engines(_ != Layout.patchwork, "the look of the crossings") &&
      whenValueOption(Splines.attrId, v => Routing.of(v).drawsArrows, "This routing draws no arrows.")
  val default = none
  val label   = "Crossings"
  override val valuesWithLabel = Array(
    ("Plain", none),
    ("Gap in the lower arrow", gap)
  )

  /** The look of the crossings for the attributes `graph` of a diagram. */
  def of(graph: Attributes): Crossings = graph.get(attrId).flatMap(v => fromString(v.toString)).getOrElse(default)

  /** The rule of an option of the gaps: the crossings have gaps. */
  private[attributes] val withGap: Rule =
    appliesWhen && whenValueOption(attrId, v => v.flatMap(fromString).contains(gap), "The crossings have no gap.")

/** The clear space on each side of the upper arrow in a gap, in points (see [[Crossings]]). */
object GapWidth extends DotAttributeSimple[Double]:
  override def appliesWhen: Rule = Crossings.withGap
  val default                    = 3.0
  val label                      = "Gap width"
  val min                        = 1.0
  val max                        = 10.0

/** How much of the lower arrow shows in a gap (see [[Crossings]]): from 0 (nothing, an empty gap) to 1. */
object GapOpacity extends DotAttributeSimple[Double]:
  override def appliesWhen: Rule = Crossings.withGap
  val default                    = 0.0
  val label                      = "Gap opacity"

/** True when the border of a group has a gap where an arrow goes through it (see [[Crossings]]). */
object GapGroups extends DotAttributeSimple[Boolean]:
  override def appliesWhen: Rule = Crossings.withGap
  val default                    = false
  val label                      = "Gap at group borders"

/** The look of the gaps: the checked values of [[GapWidth]], [[GapOpacity]] and [[GapGroups]]. */
final case class GapLook(width: Double, opacity: Double, groups: Boolean) derives CanEqual

object GapLook:
  /** The look for the attributes `graph` of a diagram. A text that is not a number gives the default, and a number
    * outside the limits gives the nearest limit.
    */
  def of(graph: Attributes): GapLook =
    def number(attr: DotAttributeSimple[Double], min: Double, max: Double): Double =
      graph.get(attr.attrId).flatMap(_.toString.trim.toDoubleOption).filterNot(_.isNaN).fold(attr.default)(_.max(min).min(max))
    GapLook(
      width = number(GapWidth, GapWidth.min, GapWidth.max),
      opacity = number(GapOpacity, 0, 1),
      groups = graphvizBool(graph.get(GapGroups.attrId).map(_.toString))
    )

/** The arrows of a node that cross each other get new paths, like a fan (see `ArrowFans`). It is an attribute of Graph
  * Explorer: Graphviz ignores it, and the app applies it to the drawing of Graphviz.
  *
  * A fan needs ranks, so only the Hierarchical engine has it. Its curves are splines. The rule does not model the
  * crossings themselves: the row shows also for a diagram where no arrows of one node cross.
  */
object Fan extends DotAttributeSimple[Boolean]:
  /** True for a routing that draws the arrows as splines around the nodes. */
  private def drawsSplines(splines: Option[String]): Boolean =
    Routing.of(splines) match
      case Routing.Default | Routing.Spline | Routing.Compound                                    => true
      case Routing.NoArrows | Routing.Line | Routing.Curved | Routing.Polyline | Routing.Ortho => false

  override def appliesWhen: Rule =
    engines(_ == Layout.dot, "the fans of the arrows") &&
      whenValueOption(Splines.attrId, drawsSplines, "Only the Spline routing draws fans.") &&
      structure(_.sharedEnds, "No two arrows of this diagram share an end.")
  val default = false
  val label   = "Fan out"

  /** True when a diagram with the attributes `graph` asks for the fans, and when its engine and its routing have them.
    * A free layout has no fans: the caller knows the mode.
    */
  def of(graph: Attributes): Boolean =
    def text(attr: DotAttribute[?]) = graph.get(attr.attrId).map(_.toString)
    graphvizBool(text(Fan)) && drawsSplines(text(Splines)) &&
    text(Layout).flatMap(Layout.fromString).getOrElse(Layout.default) == Layout.dot

object Decorate extends DotAttributeSimple[Boolean]:
  override def appliesWhenOn(kind: Kind): Rule = if kind == Kind.Arrow then ElementFacts.arrowLabel else appliesWhen
  val label   = "Decorate"
  val default = false

object Dir extends DotAttributeEnum[DirType]:
  override def appliesWhenOn(kind: Kind): Rule = if kind == Kind.Arrow then ElementFacts.someEnd else appliesWhen
  val default                = DirType.forward
  val label                  = "Direction"
  val values: Array[DirType] = DirType.values
  override def valuesWithLabel = Array(
    ("Forward", DirType.forward),
    ("Back", DirType.back),
    ("Both", DirType.both),
    ("None", DirType.none)
  )

enum DirType:
  case forward, back, both, none

object Distortion:
  val default = 0.0

/** aka Border style
  */
object EdgeStyle extends DotAttributeEnum[EdgeStyle]:
  override def attrId = Style.attrId
  val default         = solid
  // "Style", matching BorderStyle on nodes. It is the same row, in the same card, under the
  // same Border heading; calling it "Border Style" for edges made one idea read as two.
  val label = "Style"
  // Ordered for the picker, which shows the first three inline and the rest behind an
  // overflow: the three anyone reaches for first, then the specialities. The old order led
  // with Invisible, so the most common choice (Solid) was the one hidden behind the menu.
  override def valuesWithLabel = Array(
    ("Solid", solid),
    ("Dashed", dashed),
    ("Dotted", dotted),
    ("Bold", bold),
    ("Tapered", tapered),
    ("Invisible", invis)
  )

enum EdgeStyle derives CanEqual:
  case dashed, dotted, solid, bold, invis, tapered

object FillColor extends DotAttributeSimple[String]:
  override def appliesWhenOn(kind: Kind): Rule = if kind == Kind.Group then ElementFacts.groupBox else appliesWhen
  val label                    = "Fill"
  val none                     = "none"
  val default                  = none        // default for nodes
  val filledDefault            = "lightgrey" // default for nodes with style="filled"
  override val placeholderText = "Enter fill color here"

object FixedSize extends DotAttributeSimple[Boolean]:
  override def appliesWhen: Rule =
    engines(_ != Layout.patchwork, "the fixed size") && shapes("the fixed size", ShapeFamily.values.filter(_ != ShapeFamily.Point).toSeq*)
  val default = false
  def label   = "Fixed size"

object FontColor extends DotAttributeSimple[String]:
  override def appliesWhenOn(kind: Kind): Rule = kind match
    case Kind.Arrow => ElementFacts.arrowText
    case Kind.Group => ElementFacts.groupTitle
    case _          => appliesWhen
  override def appliesWhen: Rule = shapes("the font color", ShapeFamily.values.filter(_ != ShapeFamily.Point).toSeq*) && hasText
  val label                    = "Font Color"
  val default                  = "#000000"
  override val placeholderText = "Enter font color here"

object FontName extends DotAttributeSimple[String]:
  override def appliesWhenOn(kind: Kind): Rule = kind match
    case Kind.Arrow => ElementFacts.arrowText
    case Kind.Group => ElementFacts.groupTitle
    case _          => appliesWhen
  override def appliesWhen: Rule = shapes("the font", ShapeFamily.values.filter(_ != ShapeFamily.Point).toSeq*) && hasText
  val label                    = "Font Family"
  val default                  = "Times New Roman"
  override val placeholderText = "Enter font name here"
  override val values: Array[String] =
    Array("Arial", "Courier New", "Georgia", "Lucida Console", "Times New Roman", "Verdana")

object FontSize extends DotAttributeSimple[Double]:
  override def appliesWhenOn(kind: Kind): Rule = kind match
    case Kind.Arrow => ElementFacts.arrowText
    case Kind.Group => ElementFacts.groupTitle
    case _          => appliesWhen
  override def appliesWhen: Rule = shapes("the font size", ShapeFamily.values.filter(_ != ShapeFamily.Point).toSeq*) && hasText
  val label                    = "Font Size"
  override val placeholderText = "Enter font size here"
  val default                  = 14.0

enum GraphType derives CanEqual:
  case graph, digraph

  def isDirected: Boolean =
    this == digraph

object GraphType extends DotAttributeEnum[GraphType]:
  val default = digraph
  val label   = "Graph Type"
  override val valuesWithLabel = Array(
    ("Undirected graph", graph),
    ("Directed graph", digraph)
  )

  def fromBoolean(isDirected: Boolean): GraphType =
    if isDirected then digraph else graph

  // The Arrowheads row of the Diagram panel: patchwork draws no arrows, so the type of the graph changes nothing.
  override def appliesWhen: Rule = enginesDraw(_ != Layout.patchwork, "arrows")

enum GroupLabelLoc:
  case t, b

trait GroupLabelLocT extends DotAttributeEnum[GroupLabelLoc]:
  import GroupLabelLoc.*
  override val attrId = AttributeId("labelloc")
  val label           = "Vertical alignment"
  def values          = Array(t, b)
  override val valuesWithLabel = Array(
    ("Top", t),
    ("Bottom", b)
  )

/** [[https://graphviz.org/docs/attrs/height]]
  *
  * In inches.
  */
object Height extends DotAttributeSimple[Double]:
  // `plain` forces the width and the height to zero.
  override def appliesWhen: Rule = engines(_ != Layout.patchwork, "the height") && exceptShapes("the height", Shape.plain)
  val default = 0.5
  val min     = 0.02
  def label   = "Height"

enum CompassPoint derives CanEqual:
  case n, ne, e, se, s, sw, w, nw, c

object CompassPoint:
  val valuesWithLabel = Array(
    ("North", n),
    ("North East", CompassPoint.ne),
    ("East", e),
    ("South East", se),
    ("South", s),
    ("South West", sw),
    ("West", w),
    ("North West", nw),
    ("Center", c)
  )

object HeadPort extends DotAttributeEnum[CompassPoint]:
  def label: String               = "Head Port"
  def default: CompassPoint       = CompassPoint.c
  def values: Array[CompassPoint] = CompassPoint.values
  override val valuesWithLabel    = CompassPoint.valuesWithLabel

object TailPort extends DotAttributeEnum[CompassPoint]:
  def label: String               = "Tail Port"
  def default: CompassPoint       = CompassPoint.c
  def values: Array[CompassPoint] = CompassPoint.values
  override val valuesWithLabel    = CompassPoint.valuesWithLabel

object Id extends DotAttributeSimple[String]:
  val label   = "Id"
  val default = ""

enum ImageScale:
  case `false`, `true`, width, height, both

object ImageScale extends DotAttributeEnum[ImageScale]:
  val default = `false`
  val label   = "Image Scale"

object Label extends DotAttributeSimple[String]:
  override def appliesWhenOn(kind: Kind): Rule = kind match
    case Kind.Arrow => always
    case Kind.Group => ElementFacts.groupLabel
    case _          => appliesWhen
  // A point draws no label.
  override def appliesWhen: Rule = shapes("the label", ShapeFamily.values.filter(_ != ShapeFamily.Point).toSeq*)
  val label                    = "Label"
  val default                  = ""
  override val placeholderText = "Enter label here"

object LabelJust extends DotAttributeEnum[LabelJust]:
  override def appliesWhenOn(kind: Kind): Rule = if kind == Kind.Group then ElementFacts.groupTitle else appliesWhen
  override def appliesWhen: Rule = whenValue(Label.attrId, _.nonEmpty, "There is no label to align.")
  val default = c
  val label   = "Horizontal alignment"
  override val valuesWithLabel = Array(
    ("Left", l),
    ("Center", c),
    ("Right", r)
  )

enum LabelJust:
  case l, c, r

enum Layout derives CanEqual:
  case dot, neato, fdp, sfdp, twopi, circo, osage, patchwork

object Layout extends DotAttributeEnum[Layout]:
  val default = dot
  val label   = "Layout"
  override val valuesWithLabel = Array(
    ("Hierarchical", dot),
    ("Spring model", neato),
    ("Force-directed placement", fdp),
    ("Multilevel force-directed placement", sfdp),
    ("Radial", twopi),
    ("Circular", circo),
    ("Clustered", osage),
    ("Squarified treemap", patchwork)
  )

case class Margin(x: Double, y: Double)

object Margin extends DotAttributeSimple[Margin]:
  val label                    = "Margin"
  val default                  = Margin(0.11, 0.055)
  override val placeholderText = "Enter margin as x,y"

  override def fromString(s: String): Option[Margin] =
    s.split(",") match
      case Array(x, y) => Try(Margin(x.toDouble, y.toDouble)).toOption
      case _           => None

class NodeDimension private (val value: Double):
  require(value > 0, "Dimension must be positive")

object NodeDimension:
  def apply(value: Double): Option[NodeDimension] =
    Try(new NodeDimension(value)).toOption

enum NodeLabelLoc:
  case t, c, b

/** Vertical alignment of node labels
  */
object NodeLabelLoc extends DotAttributeEnum[NodeLabelLoc]:
  override def appliesWhen: Rule =
    shapes("the vertical alignment", ShapeFamily.values.filter(f => f != ShapeFamily.Point && f != ShapeFamily.Record).toSeq*) &&
      exceptShapes("the vertical alignment", Shape.plain) && hasText
  override val attrId = AttributeId("labelloc")
  def default         = c
  val label           = "Vertical alignment"
  override val valuesWithLabel = Array(
    ("Top", t),
    ("Center", c),
    ("Bottom", b)
  )

/** The node gap (`nodesep`).
  *
  * The Hierarchical engine places the nodes of a rank with the node gap. The other engines (and the Manual mode, which
  * is `neato`) do not move the nodes with it. They use it only for these parts (viz-js 3.14, Graphviz 13):
  *
  *   - A loop, with each routing that draws arrows, except `ortho`.
  *   - Parallel arrows (see [[org.jpablo.graphexplorer.viewer.settings.Structure]]), when the engine draws them apart:
  *     with no `splines` value, `line`, `false` or `curved`. With `spline`, `true` and `polyline`, Graphviz draws
  *     them on one path. osage keeps them apart with each routing except `ortho`. Merge parallel (`concentrate`)
  *     draws them as one arrow.
  *   - sfdp does not remove the overlaps of the nodes, if `overlap` has no value or is true. Then the spline router
  *     cannot go around the nodes, and sfdp draws each arrow as a straight line. Thus it uses the node gap for the
  *     loops and the parallel arrows with each routing.
  *
  * These are the usual results. A layout can change them: for example, when two nodes touch, Graphviz draws straight
  * lines in place of the splines, and `ortho` draws curves for some layouts.
  */
object NodeSep extends DotAttributeSimple[Double]:
  private val what = "the node gap"

  private def routing(p: Routing => Boolean, why: String): Rule =
    whenValueOption(Splines.attrId, v => p(Routing.of(v)), why)

  private val notOrtho = routing(_ != Routing.Ortho, "The orthogonal routing does not use the node gap.")

  /** The routings that draw parallel arrows apart in each engine. */
  private val apart = Set(Routing.Default, Routing.Line, Routing.Curved)

  /** sfdp, when it does not remove the overlaps of the nodes. */
  private val sfdpOverlaps: Rule =
    engines(_ == Layout.sfdp, "the node gap with this routing") &&
      whenValueOption(AttributeId("overlap"), v => v.isEmpty || graphvizBool(v), "sfdp removes the overlaps of the nodes.")

  private val loops: Rule =
    structure(
      _.loops,
      "This engine uses the node gap only for a loop or for parallel arrows that it draws apart, and this diagram has neither."
    ) && (notOrtho || sfdpOverlaps)

  private val parallelArrows: Rule =
    structure(_.parallelArrows, "This diagram has no parallel arrows.") &&
      whenValueOption(Concentrate.attrId, v => !graphvizBool(v), "Merge parallel draws the parallel arrows as one.") &&
      (routing(apart.contains, "This routing draws the parallel arrows on one path.") ||
        (engines(_ == Layout.osage, "the node gap for parallel arrows with this routing") && notOrtho) ||
        sfdpOverlaps)

  /** The use of the node gap in an engine that does not place the nodes with it. The first failure gives the reason:
    * the alternative `loops` comes first, and its reasons are true for each failure of the two alternatives.
    */
  private val arrowsOnly: Rule =
    structure(_.any, "This engine uses the node gap only for loops and parallel arrows, and this diagram has none.") &&
      routing(_.drawsArrows, "This routing draws no arrows.") &&
      (loops || parallelArrows)

  override def appliesWhen: Rule =
    engines(_ != Layout.patchwork, what) && (arrowsOnly || engines(_ == Layout.dot, what))

  val label                    = "Node Separation"
  val default                  = 0.25
  override val placeholderText = "Enter node separation here"

enum NodeStyle derives CanEqual:
  case dashed, dotted, solid, bold, invis, striped, wedged, diagonals, rounded

object NodeStyle extends DotAttributeEnum[NodeStyle]:
  override def attrId = Style.attrId
  val default         = solid
  val label           = "Node Style"
  // part of the DOT style attribute but explicitly excluded from the enum
  val filled = Style.filled
  override def valuesWithLabel = Array(
    ("Dashed", dashed),
    ("Dotted", dotted),
    ("Solid", solid),
    ("Bold", bold),
    ("Invisible", invis),
    ("Striped", striped),
    ("Wedged", wedged),
    ("Diagonals", diagonals),
    ("Rounded", rounded)
  )

object NoJustify extends DotAttributeSimple[Boolean]:
  val label   = "No Justify"
  val default = false

object Ordering extends DotAttributeEnum[Ordering]:
  val default = out
  val label   = "Ordering"

enum Ordering:
  case out, in

object Orientation extends DotAttributeSimple[Double]:
  override def appliesWhen: Rule =
    shapes("the orientation", ShapeFamily.Box, ShapeFamily.Polygon, ShapeFamily.Plain, ShapeFamily.Special) &&
      exceptShapes("the orientation", Shape.star, Shape.cylinder, Shape.Mcircle)
  val label                    = "Orientation"
  val default                  = 0.0
  override val placeholderText = "Enter orientation here"

/** The values of `overlap` that the row offers. Each one renders in each engine that reads `overlap`, and it gives its
  * own drawing (viz-js 3.14, Graphviz 13). The row does not offer these values:
  *   - `prism` and `prism0`: viz-js has no triangulation library. Graphviz writes a warning and draws as `false`.
  *   - `voronoi`: it draws as `false`.
  *   - `ipsep` (only neato with `mode=ipsep`) and `compress` (only with `size`): else they draw as `true`.
  */
enum Overlap derives CanEqual:
  case `true`, `false`, scale, scalexy, vpsc, ortho, orthoxy, orthoyx, portho, porthoxy, porthoyx

/** How the engine moves overlapping nodes apart (`overlap`).
  *
  * neato, fdp, sfdp, twopi and circo read it. The Hierarchical engine, osage and patchwork do not. The Manual mode sets
  * `overlap=true` itself (`FreeLayoutAttributes.replaced`), so the registry gives the row the fix Arrange there.
  *
  * A value changes the drawing only when nodes overlap, or when `sep` makes them overlap. The rule does not model this:
  * the row shows also for a small graph with no overlaps. (`scale`, `vpsc` and the `ortho` values can move the nodes
  * of such a graph too.)
  *
  * With no value, fdp removes the overlaps with a step of its own, and `true` keeps them. The other engines draw no
  * value as `true`.
  */
object Overlap extends DotAttributeEnum[Overlap]:
  override def appliesWhen: Rule =
    engines(e => e == Layout.neato || e == Layout.fdp || e == Layout.sfdp || e == Layout.twopi || e == Layout.circo, "the Overlap setting")
  val default = `true`
  val label   = "Overlap"

  /** Graphviz ignores the case of a name, and it also reads a boolean (`getAdjustMode` in `lib/neatogen/adjust.c`). For
    * example, `yes` is `true`, and `0` is `false`. A name that the row does not offer gives None, for example `prism`.
    */
  override def fromString(s: String): Option[Overlap] =
    values.find(_.toString.equalsIgnoreCase(s))
      .orElse(graphvizBoolOf(s).map(b => if b then `true` else `false`))

  /** The value that the drawer `d` draws when the diagram has no value. None for fdp: with no value, fdp removes the
    * overlaps with a step of its own, and no value of the row gives that drawing (viz-js 3.14, see
    * `SettingsBrowserOracleSpec`). The other engines draw no value as `true`.
    */
  def drawnDefault(d: Drawer): Option[Overlap] = d match
    case Drawer.GraphvizViz(Layout.fdp) => None
    case _                              => Some(`true`)

  /** The text of the row when the diagram has no value: what the drawer `d` does then. With no value, fdp removes the
    * overlaps with a step of its own.
    */
  def noValueLabel(d: Drawer): String = drawnDefault(d) match
    case Some(v) => s"Default (${valuesWithLabel.find(_._2 == v).fold(v.toString)(_._1.toLowerCase)})"
    case None    => "Default (fdp removes)"

  // Each label has 24 characters or less, so that the select of the Diagram panel shows it in full (`OverlapRuleSpec`).
  override val valuesWithLabel = Array(
    // The label does not say "default": with no value, fdp removes the overlaps (see `noValueLabel`).
    ("Allow overlaps", `true`),
    ("Remove overlaps", `false`),
    ("Scale up the layout", scale),
    ("Scale x and y separately", scalexy),
    ("Move nodes the least", vpsc),
    ("Keep the node order", ortho),
    ("Keep the order, x first", orthoxy),
    ("Keep the order, y first", orthoyx),
    ("Keep the order loosely", portho),
    ("Loose order, x first", porthoxy),
    ("Loose order, y first", porthoyx)
  )

object Pad extends DotAttributeSimple[Double]:
  val label   = "Padding"
  val default = 0.0555

object PenColor extends DotAttributeSimple[String]:
  override def appliesWhenOn(kind: Kind): Rule = if kind == Kind.Group then ElementFacts.groupBox else appliesWhen
  val label                    = "Border"
  val default                  = "#000000" // default for nodes
  override val placeholderText = "Enter border color here"

object PenWidth extends DotAttributeSimple[Double]:
  override def appliesWhenOn(kind: Kind): Rule = kind match
    case Kind.Arrow => always
    case Kind.Group => ElementFacts.groupBox
    case _          => appliesWhen
  override def appliesWhen: Rule = shapes("the border width", ShapeFamily.values.filter(_ != ShapeFamily.Plain).toSeq*)
  val label                    = "Width"
  val default                  = 1.0
  override val placeholderText = "Enter pen width here"

object Peripheries extends DotAttributeSimple[Int]:
  override def appliesWhen: Rule = shapes("the peripheries", ShapeFamily.values.filter(_ != ShapeFamily.Record).toSeq*)
  val label                    = "Peripheries"
  val default                  = 1
  override val placeholderText = "Enter peripheries here"

object Pin:
  val default = false

case class Point(x: Double, y: Double)

case class PointList(points: List[Point])

enum Rankdir derives CanEqual:
  case TB, LR, BT, RL

object Rankdir extends DotAttributeEnum[Rankdir]:
  override def appliesWhen: Rule = engines(_ == Layout.dot, "the direction")
  val default               = TB
  val label                 = "Diagram Direction"
  override val valuesWithLabel = Array(
    ("Top to Bottom", TB),
    ("Left to Right", LR),
    ("Bottom to Top", BT),
    ("Right to Left", RL)
  )

object RankSep extends DotAttributeSimple[Double]:
  override def appliesWhen: Rule = engines(e => e == Layout.dot || e == Layout.twopi, "the rank gap")
  val label                    = "Rank Separation"
  val default                  = 0.5
  override val placeholderText = "Enter rank separation here"

enum RankType derives CanEqual:
  case none, same, min, source, max, sink

object Rank extends DotAttributeEnum[RankType]:
  override def appliesWhenOn(kind: Kind): Rule = if kind == Kind.Group then ElementFacts.groupRank else appliesWhen
  def label: String           = "Rank"
  def default: RankType       = RankType.none
  def values: Array[RankType] = RankType.values

  override def valuesWithLabel: Array[(String, RankType)] =
    Array(
      ("None", RankType.none),
      ("Same", RankType.same),
      ("Minimum", RankType.min),
      ("Source", RankType.source),
      ("Maximum", RankType.max),
      ("Sink", RankType.sink)
    )

object Regular extends DotAttributeSimple[Boolean]:
  // A circle, a square and the M shapes Msquare and Mcircle are always regular. Patchwork sizes each node by its area.
  override def appliesWhen: Rule =
    engines(_ != Layout.patchwork, "the Regular setting") &&
    shapes("the Regular setting", ShapeFamily.Box, ShapeFamily.Polygon, ShapeFamily.Ellipse, ShapeFamily.Plain, ShapeFamily.Special) &&
      exceptShapes("the Regular setting", Shape.square, Shape.Msquare, Shape.Mcircle)
  val default = false
  val label   = "Regular"

object RootGraphLabelLoc extends GroupLabelLocT:
  override def appliesWhen: Rule = whenValue(Label.attrId, _.nonEmpty, "There is no title to place.")
  import GroupLabelLoc.*
  def default = b

enum Shape derives CanEqual:
  // Basic common shapes
  case box
  case rectangle
  case rect
  case square
  case circle
  case ellipse
  case oval
  case point
  case none

  // Polygons
  case polygon
  case pentagon
  case hexagon
  case septagon
  case octagon

  case triangle
  case diamond
  case star

  // Inverted shapes
  case invtriangle
  case invtrapezium
  case invhouse

  // Quadrilaterals
  case trapezium
  case parallelogram
  case house

  // Multi/compound shapes
  case doublecircle
  case doubleoctagon
  case tripleoctagon

  // Modified shapes (M-prefixed)
  case Mdiamond
  case Msquare
  case Mcircle
  case Mrecord

  // Text and records
  case plaintext
  case plain
  case record
  case underline

  // 3D and container shapes
  case box3d
  case cylinder
  case note
  case tab
  case folder

  // Arrows
  case rarrow
  case larrow

  // Component/system shapes
  case component
  case egg
  case signature
  case assembly

  // Biological/genetic elements
  case promoter
  case lpromoter
  case rpromoter
  case cds
  case terminator
  case utr
  case insulator
  case ribosite
  case rnastab
  case proteasesite
  case proteinstab

  // Molecular biology sites
  case primersite
  case restrictionsite
  case fivepoverhang
  case threepoverhang
  case noverhang

object Shape extends DotAttributeEnum[Shape]:
  // Patchwork draws each node as a box.
  override def appliesWhen: Rule = engines(_ != Layout.patchwork, "the shape")
  val default = box
  val label   = "Shape"

  val basicShapes      = List(box, ellipse, circle, diamond)
  val polygonShapes    = List(polygon, pentagon, hexagon, septagon, octagon)
  val invShapes        = List(invtriangle, invtrapezium, invhouse)
  val mShapes          = List(Mdiamond, Msquare, Mcircle, Mrecord)
  val recordShapes     = List(Mrecord, tab, note, tab, folder, box3d)
  val invRecordShapes  = List(invhouse, invtriangle, invtrapezium)
  val invRecordMShapes = List(invhouse, invtriangle, invtrapezium)
  val otherShapes = List(
    component,
    promoter,
    cds,
    terminator,
    utr,
    primersite,
    restrictionsite,
    fivepoverhang,
    threepoverhang,
    noverhang,
    assembly,
    signature,
    insulator,
    ribosite,
    rnastab,
    proteasesite,
    proteinstab,
    rarrow,
    larrow,
    lpromoter,
    rpromoter
  )
  val allShapes =
    basicShapes ++ polygonShapes ++ invShapes ++ mShapes ++ recordShapes ++ invRecordShapes ++ invRecordMShapes ++ otherShapes

  /** The shapes of the Shape row (ADR 0005): each shape except the synonyms. The registry of the settings
    * (`settings.Settings.shapes`) has one option for each, and its rules say which ones a drawer and a source language
    * offer.
    */
  def palette: List[Shape] = values.toList.filterNot(synonyms.contains)

  /** The shapes that the Shape row does not offer: a spelling of another shape, or a polygon with a fixed number of
    * sides (the Sides row gives them). `hexagon` and `doublecircle` are in the row, because Mermaid draws them exactly
    * (`MermaidShapes`).
    */
  val synonyms = Map(
    rectangle     -> box,
    rect          -> box,
    none          -> plaintext,
    oval          -> ellipse,
    pentagon      -> polygon,
    septagon      -> polygon,
    octagon       -> polygon,
    doubleoctagon -> polygon,
    tripleoctagon -> polygon
  )

object Sides extends DotAttributeSimple[Int]:
  override def appliesWhen: Rule = onlyShapes("the sides", Shape.polygon)
  val default = 5
  val label   = "Sides"
  // only show when Shape.polygon is selected

object Size extends DotAttributeSimple[Double]:
  val label   = "Size"
  val default = 0.0

object Skew:
  val default = 0.0

/** The routings that the row offers. `splines` has more than one spelling for some of them (see [[Splines.fromString]]). */
enum Splines:
  case line, spline, polyline, ortho, curved, none

object Splines extends DotAttributeEnum[Splines]:
  override def appliesWhen: Rule = engines(_ != Layout.patchwork, "the routing")
  val default = spline
  val label   = "Curve style"
  override val valuesWithLabel = Array(
    ("Spline", spline),
    ("Line", line),
    ("Polyline", polyline),
    ("Orthogonal", ortho),
    ("Curved", curved),
    ("None", none)
  )

  /** The value with the routing of `s` ([[Routing.of]]). For example, `true` and `yes` are `spline`, and `false` and `no`
    * are `line`. The row does not offer `compound`, so it gives None.
    */
  override def fromString(s: String): Option[Splines] =
    val routing = Routing.of(Some(s))
    values.find(v => Routing.of(Some(v.toString)) == routing)

enum Style:
  case filled, dashed, dotted, solid, bold, invis, diagonals, rounded, striped, wedged, tapered

object Style extends DotAttributeEnum[Style]:
  val default = solid
  val label   = "Style"

object URL extends DotAttributeSimple[String]:
  override def appliesWhenOn(kind: Kind): Rule = if kind == Kind.Group then ElementFacts.groupBox else appliesWhen
  override val attrId          = AttributeId("URL")
  val label                    = "URL"
  val default                  = ""
  override val placeholderText = "Enter URL here"

object Weight extends DotAttributeSimple[Double]:
  // twopi reads only `weight=0`: the arrow then does not count for the radial tree.
  override def appliesWhen: Rule =
    engines(e => e == Layout.dot || e == Layout.fdp || e == Layout.twopi, "the weight")
  val label                    = "Weight"
  val default                  = 1.0
  override val placeholderText = "Enter weight here"

object Width extends DotAttributeSimple[Double]:
  override def appliesWhen: Rule = engines(_ != Layout.patchwork, "the width") && exceptShapes("the width", Shape.plain)
  val default = 0.75
  val min     = 0.01
  def label   = "Width"

object XLabel extends DotAttributeSimple[String]:
  val label                    = "External label"
  val default                  = ""
  override val placeholderText = "Enter label here"

object Xlp extends DotAttributeSimple[Double]:
  val label                    = "External pos"
  val default                  = 1
  override val placeholderText = "External label position"

object ZCoord:
  val default = 0.0

// Position and Layout Attributes

object Pos extends DotAttributeSimple[String]:
  val label   = "Position"
  val default = ""
  override val placeholderText = "Enter position (x,y)"

object Lp extends DotAttributeSimple[String]:
  val label   = "Label Position"
  val default = ""
  override val placeholderText = "Enter label position (x,y)"

object LHeight extends DotAttributeSimple[Double]:
  val label   = "Label Height"
  val default = 0.0

object LWidth extends DotAttributeSimple[Double]:
  val label   = "Label Width"
  val default = 0.0

// Visual and Styling Attributes

object Class extends DotAttributeSimple[String]:
  val label                    = "CSS Class"
  val default                  = ""
  override val placeholderText = "Enter CSS class name"

object ColorScheme extends DotAttributeSimple[String]:
  val label                    = "Color Scheme"
  val default                  = ""
  override val placeholderText = "Enter color scheme"

object Target extends DotAttributeSimple[String]:
  val label                    = "URL Target"
  val default                  = ""
  override val placeholderText = "Enter target window name"

object Tooltip extends DotAttributeSimple[String]:
  val label                    = "Tooltip"
  val default                  = ""
  override val placeholderText = "Enter tooltip text"

// Image Attributes

object Image extends DotAttributeSimple[String]:
  val label                    = "Image"
  val default                  = ""
  override val placeholderText = "Enter image file path"

object ImagePath extends DotAttributeSimple[String]:
  val label                    = "Image Path"
  val default                  = ""
  override val placeholderText = "Enter image search path"

object ImagePos extends DotAttributeSimple[String]:
  val label   = "Image Position"
  val default = "mc"
  override val placeholderText = "Enter image position (e.g., mc, tl, br)"

// Geometry Attributes

object Rects extends DotAttributeSimple[String]:
  val label   = "Rectangles"
  val default = ""
  override val placeholderText = "Record field rectangles (write only)"

object Area extends DotAttributeSimple[Double]:
  val label   = "Area"
  val default = 1.0

object Vertices extends DotAttributeSimple[String]:
  val label   = "Vertices"
  val default = ""
  override val placeholderText = "Polygon vertex coordinates"

// Text and Label Attributes

object LabelDistance extends DotAttributeSimple[Double]:
  val label   = "Label Distance"
  val default = 1.0

object LabelFloat extends DotAttributeSimple[Boolean]:
  val label   = "Label Float"
  val default = false

object LabelFontColor extends DotAttributeSimple[String]:
  val label                    = "Label Font Color"
  val default                  = "#000000"
  override val placeholderText = "Enter label font color"

object LabelFontName extends DotAttributeSimple[String]:
  val label                    = "Label Font Name"
  val default                  = "Times-Roman"
  override val placeholderText = "Enter label font name"

// Layout Algorithm Attributes

object Normalize extends DotAttributeSimple[Boolean]:
  val label   = "Normalize"
  val default = false

object Start extends DotAttributeSimple[String]:
  val label                    = "Start"
  val default                  = ""
  override val placeholderText = "Random seed for layout"

object Ratio extends DotAttributeSimple[String]:
  val label                    = "Aspect Ratio"
  val default                  = ""
  override val placeholderText = "Enter aspect ratio or 'fill', 'compress', 'auto'"

// Edge-specific Attributes

object Len extends DotAttributeSimple[Double]:
  val label   = "Length"
  val default = 1.0

object ForceLabels extends DotAttributeSimple[Boolean]:
  val label   = "Force Labels"
  val default = true

object Layer extends DotAttributeSimple[String]:
  val label                    = "Layer"
  val default                  = ""
  override val placeholderText = "Enter layer name or range"

object SameHead extends DotAttributeSimple[String]:
  val label                    = "Same Head"
  val default                  = ""
  override val placeholderText = "Group arrows with same head"

object SameTail extends DotAttributeSimple[String]:
  val label                    = "Same Tail"
  val default                  = ""
  override val placeholderText = "Group arrows with same tail"

object TailClip extends DotAttributeSimple[Boolean]:
  val label   = "Tail Clip"
  val default = true

object TailTarget extends DotAttributeSimple[String]:
  val label                    = "Tail Target"
  val default                  = ""
  override val placeholderText = "Target for tail URL"

object TailTooltip extends DotAttributeSimple[String]:
  val label                    = "Tail Tooltip"
  val default                  = ""
  override val placeholderText = "Tooltip for arrow tail"

object TailURL extends DotAttributeSimple[String]:
  override val attrId          = AttributeId("tailURL")
  val label                    = "Tail URL"
  val default                  = ""
  override val placeholderText = "URL for arrow tail"

// Debug Attributes

object ShowBoxes extends DotAttributeSimple[Int]:
  val label   = "Show Boxes"
  val default = 0

object TailLp extends DotAttributeSimple[String]:
  override val attrId          = AttributeId("tail_lp")
  val label                    = "Tail Label Position"
  val default                  = ""
  override val placeholderText = "Tail label position (x,y)"

// dot_json structural keys
//
// Graphviz's json output carries these next to the real attributes: `_gvid` is an
// object's declaration index, `name` its id, and `head`/`tail` the `_gvid` of an
// edge's endpoints. DOT accepts none of them as input — they are engine output —
// but the SimpleGraph converter keeps them as attributes (declaration order and
// endpoint resolution both read them), so they need ids like everything else.

object GvId extends DotAttributeSimple[Int]:
  override val attrId = AttributeId("_gvid")
  val label           = "Graphviz Id"
  val default         = 0

object Name extends DotAttributeSimple[String]:
  val label   = "Name"
  val default = ""

object Head extends DotAttributeSimple[Int]:
  val label   = "Head Node Id"
  val default = 0

object Tail extends DotAttributeSimple[Int]:
  val label   = "Tail Node Id"
  val default = 0

/** The element has text: its label is not empty (ADR 0005). A node with no label shows its name. A record draws its
  * field with the font also with no text (Graphviz writes a space in it).
  */
private val hasText: Rule =
  whenValue(Label.attrId, _.nonEmpty, "There is no text.") || shapes("the font", ShapeFamily.Record)

/** The facts of Graphviz for the arrows and the groups (ADR 0005, "Arrows" and "Groups").
  *
  * They come from the drawings of viz-js 3.14 (Graphviz 13) and of the dot port. See `SettingsOracleSpec` and
  * `SettingsBrowserOracleSpec`. Patchwork draws no arrows: the registry adds this fact to each arrow setting
  * (`Settings.kindFacts`).
  */
private[attributes] object ElementFacts:

  private def nonEmpty(id: AttributeId, why: String): Rule = whenValue(id, _.trim.nonEmpty, why)

  /** An arrow has text: a label, an external label, or a label at one end. The font draws all of them. The Mermaid
    * printer writes only the label of an arrow, so Mermaid draws no other text.
    */
  val arrowText: Rule =
    val otherText =
      nonEmpty(XLabel.attrId, "") || nonEmpty(AttributeId("headlabel"), "") || nonEmpty(AttributeId("taillabel"), "")
    nonEmpty(Label.attrId, "The arrow has no text.") || (otherText && drawers(_ != Drawer.Mermaid, ""))

  /** Decorate joins the label (or the external label) to the arrow with a line. */
  val arrowLabel: Rule = nonEmpty(Label.attrId, "The arrow has no label.") || nonEmpty(XLabel.attrId, "")

  /** The direction of an arrow is one of `ds`. With no value, Graphviz draws a directed arrow `forward`. The app draws
    * a directed arrow with `dir=both`, and an undirected one with `dir=none` (`AttributesOps.defaultEdgeTheme`).
    */
  private def dirIn(ds: Set[String], why: String): Rule =
    whenValueOption(Dir.attrId, v => ds.contains(v.fold("forward")(_.trim)), why)

  private def notNone(id: AttributeId, why: String): Rule =
    whenValueOption(id, v => !v.exists(_.trim == "none"), why)

  /** The direction draws the head of the arrow. */
  val head: Rule = dirIn(Set("forward", "both"), "The direction of the arrow draws no head.")

  /** The direction draws the tail of the arrow. */
  val tail: Rule = dirIn(Set("back", "both"), "The direction of the arrow draws no tail.")

  /** An end of the arrow draws an arrowhead: the direction draws the end, and its arrow type is not `none`. */
  val drawnEnd: Rule =
    val why = "The arrow draws no arrowhead."
    (dirIn(Set("forward", "both"), why) && notNone(ArrowHead.attrId, why)) ||
      (dirIn(Set("back", "both"), why) && notNone(ArrowTail.attrId, why))

  /** The direction changes the drawing only when an end has an arrow type that is not `none`. */
  val someEnd: Rule =
    notNone(ArrowHead.attrId, "The arrow has no arrowheads.") || notNone(ArrowTail.attrId, "")

  /** The engines that draw a group box: each engine except sfdp, twopi and circo. */
  val boxEngines: Rule =
    enginesDraw(e => e != Layout.sfdp && e != Layout.twopi && e != Layout.circo, "group boxes")

  private def isCluster(v: String): Boolean = graphvizBool(Some(v))

  /** A group box: a cluster, in an engine that draws group boxes. The Mermaid printer writes each group as a subgraph,
    * and Mermaid draws a box for each one.
    */
  val groupBox: Rule =
    boxEngines &&
      (whenValue(Cluster.attrId, isCluster, "The group is not a cluster, so it has no box.") || drawers(_ == Drawer.Mermaid, ""))

  /** The title of a group box. Patchwork draws the box with no title. Mermaid shows the id of a group with no title.
    */
  val groupTitle: Rule =
    groupBox && enginesDraw(_ != Layout.patchwork, "group titles") &&
      (nonEmpty(Label.attrId, "The group has no title.") || drawers(_ == Drawer.Mermaid, ""))

  /** The label of a group: a group box, in an engine that draws titles. */
  val groupLabel: Rule = groupBox && enginesDraw(_ != Layout.patchwork, "group titles")

  /** The rank of a group: only the Hierarchical engine reads it, and it ignores the rank of a cluster. */
  val groupRank: Rule =
    engines(_ == Layout.dot, "the rank") &&
      whenValue(Cluster.attrId, v => !isCluster(v), "The Hierarchical engine ignores the rank of a cluster.")
