package org.jpablo.graphexplorer.viewer.notation

import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{FillColor, FillStyle, Label, Layout, Style}
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, NodeStack, ViewerGraph, ViewerGraphElements, VizViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.state.HiddenElements

import scala.collection.immutable.VectorMap

/** The look of a kind or of a modifier: DOT attributes, as a person writes them in a source (ADR 0006).
  *
  * @param dot
  *   the attributes in DOT form, for example `style -> "rounded,filled"`.
  */
final case class Look(dot: VectorMap[String, String]):

  /** The attributes in the form of a graph: `style` becomes its parts (fill, corner, border, ...). Thus two looks
    * combine part by part, and a look that adds `dashed` keeps the `rounded` of an earlier look.
    *
    * A look with a fill color and no `filled` keeps the color, because an earlier look can give the fill
    * ([[ElementRules.lookOf]]).
    */
  lazy val attributes: Attributes =
    VizViewerGraphElements.expandKeepingFillColor(Attributes(dot.map((k, v) => AttributeId(k) -> AttrValue(v)).toMap))

object Look:
  val none: Look = Look(VectorMap.empty)

  def of(attrs: (String, String)*): Look = Look(VectorMap.from(attrs))

/** The value of a typed attribute of level S (H2, `docs/structure-editor/analysis.md` M.12). */
enum Value derives CanEqual:
  case Text(value: String)
  case Flag(value: Boolean)

  /** The value as the text of a level D attribute. */
  def text: String = this match
    case Text(v) => v
    case Flag(b) => b.toString

/** The type of a typed attribute (H2). */
enum AttrType derives CanEqual:
  /** Free text. */
  case Text

  /** True or false. */
  case Flag

  /** One value of a fixed list. */
  case OneOf(values: Seq[String])

  /** True when `v` is a value of this type. */
  def accepts(v: Value): Boolean = (this, v) match
    case (Text, Value.Text(_))      => true
    case (Flag, Value.Flag(_))      => true
    case (OneOf(vs), Value.Text(s)) => vs.contains(s)
    case _                          => false

  /** The value that the text `s` of a level D attribute gives, or None when `s` is not a value of this type. */
  def read(s: String): Option[Value] = this match
    case Text      => Some(Value.Text(s))
    case Flag      => s match
        case "true"  => Some(Value.Flag(true))
        case "false" => Some(Value.Flag(false))
        case _       => None
    case OneOf(vs) => Option.when(vs.contains(s))(Value.Text(s))

/** Where the label of a node shows an attribute, when "lower" makes the label from the parts. */
enum AttrShow derives CanEqual:
  /** The label does not show the attribute. */
  case Hidden

  /** A line above the name, in guillemets, for example `«Service»`. */
  case Above

  /** In place of the id. */
  case Name

  /** After the name, in angle brackets, for example `Box<T>`. */
  case AfterName

/** A typed attribute of a kind, of a part, or of a diagram (H2).
  *
  * @param dot
  *   the level D attribute that holds the value after "lower", for example `taillabel` for the multiplicity at the
  *   tail of a relation. "Lift" reads the value back from this attribute.
  * @param show
  *   where the label shows the value, for a kind with parts.
  */
final case class AttrSpec(name: String, tpe: AttrType, meaning: String, dot: String, show: AttrShow) derives CanEqual

object AttrSpec:
  def apply(name: String, tpe: AttrType, meaning: String): AttrSpec =
    AttrSpec(name, tpe, meaning, name.toLowerCase, AttrShow.Hidden)

/** The text and the font of one row of a label. A row shows one part, for example one member of a class. */
final case class Row(text: String, underline: Boolean = false, italic: Boolean = false) derives CanEqual

/** How a part shows as one row of a label, and how "lift" reads the row back.
  *
  * `parse(print(attrs)) == Some(attrs)` for each value of the attributes of the part.
  */
trait RowFormat:
  def print(attrs: VectorMap[String, Value]): Row
  def parse(row: Row): Option[VectorMap[String, Value]]

/** A type of part of a kind, for example a method of a class (H2). "Lower" turns each part into one row of the label
  * of its node.
  */
final case class PartSpec(kind: String, meaning: String, attrs: Seq[AttrSpec], row: RowFormat):
  def attr(name: String): Option[AttrSpec] = attrs.find(_.name == name)

/** The kinds of node that a relation kind can connect: the kinds at its tail and at its head. */
final case class Ends(tail: Set[String], head: Set[String]) derives CanEqual

/** The role of one element in a notation, with its exact meaning and its look.
  *
  * @param name
  *   the value of the `kind` attribute, for example `trait`.
  * @param meaning
  *   the exact meaning, for the legend.
  * @param attrs
  *   the typed attributes of an element of this kind (H2).
  * @param parts
  *   the types of part that an element of this kind can hold, in the order of the label.
  * @param ends
  *   for a relation kind: the kinds of node that it connects. None permits each kind.
  * @param inLabel
  *   for a group kind: `Some` when the drawing has no box for the group, because the label of each member shows it. The
  *   value is the sample of that text, for the legend. The `look` then applies only to the box of a collapsed group.
  */
final case class Kind(
    name:    String,
    meaning: String,
    look:    Look,
    attrs:   Seq[AttrSpec] = Seq.empty,
    parts:   Seq[PartSpec] = Seq.empty,
    ends:    Option[Ends] = None,
    inLabel: Option[Look] = None
):
  def attr(name: String): Option[AttrSpec] = attrs.find(_.name == name)
  def part(kind: String): Option[PartSpec] = parts.find(_.kind == kind)

/** An attribute value that changes the look of an element of any kind, for example `external="true"`.
  *
  * @param sample
  *   attributes that only the sample of the legend has, for a modifier that the drawing shows in the label.
  */
final case class Modifier(attribute: String, value: String, meaning: String, look: Look, sample: Look = Look.none):
  def appliesTo(attrs: Attributes): Boolean =
    attrs.get(AttributeId(attribute)).exists(_.toString == value)

/** A look with steps: an attribute with a number from 1 selects the step, for example the distance from the focus of a
  * call graph. A number after the last step selects the last step.
  *
  * The attribute does not come from the source. The notation derives it from the graph ([[GraphRules.derived]]).
  *
  * @param sample
  *   the look of the row of the legend, which shows all the steps.
  */
final case class Grade(attribute: String, meaning: String, first: Look, later: Seq[Look], sample: Look):
  private val steps = first +: later.toVector

  val attrId: AttributeId = AttributeId(attribute)

  /** The look of the step that `attrs` select, or no look when `attrs` have no number from 1. */
  def lookOf(attrs: Attributes): Look =
    attrs.get(attrId).flatMap(_.toString.toIntOption).filter(_ >= 1).fold(Look.none)(n => steps(n.min(steps.size) - 1))

/** The kinds, the grades and the modifiers of one type of element (node, arrow, or group) in a notation. */
final case class ElementRules(kinds: Seq[Kind] = Seq.empty, modifiers: Seq[Modifier] = Seq.empty, grades: Seq[Grade] = Seq.empty):

  def kind(name: String): Option[Kind] = kinds.find(_.name == name)

  /** The kind that `attrs` name, if the notation knows it. */
  def kindOf(attrs: Attributes): Option[Kind] = attrs.get(Notation.KindAttribute).flatMap(v => kind(v.toString))

  /** The look of an element with `attrs`: the look of its kind, then the look of each grade, then the look of each
    * modifier that applies, in the order of the notation. A later look wins for each attribute, also for each part of
    * `style`. Thus a trait that is external is rounded, filled, and dashed. An unknown kind has no look.
    *
    * An element that no look fills gets no fill color, because Graphviz ignores it. Thus an unresolved callee of a call
    * graph has no fill. This is not true for an arrow: Graphviz draws its ends with the `fillcolor` and with each style.
    * The rule assumes that no look of an arrow has a `fillcolor`. A notation with such a look needs a different rule here.
    */
  def lookOf(attrs: Attributes): Attributes =
    val ofKind  = kindOf(attrs).fold(Look.none)(_.look)
    val applied = grades.map(_.lookOf(attrs)) ++ modifiers.filter(_.appliesTo(attrs)).map(_.look)
    val all     = applied.foldLeft(ofKind.attributes)(_ ++ _.attributes)
    if StyleSubAttributes.fromExpandedAttributes(all).fill.is(true) then all else all - FillColor

  /** `attrs` with the derived attributes `derived`. The source cannot set the attribute of a grade. */
  def withDerived(attrs: Attributes, derived: Option[Attributes]): Attributes =
    if grades.isEmpty then attrs else (attrs -- grades.map(_.attrId).toSet) ++ derived.getOrElse(Attributes.empty)

  /** The attributes that give an element its role in the notation: `kind` and the attribute of each modifier. */
  def roleAttributes: Set[AttributeId] =
    modifiers.map(m => AttributeId(m.attribute)).toSet + Notation.KindAttribute

/** The rules of a notation that read the whole graph, and not one element alone (ADR 0006). They change only the drawn
  * graph. The source never holds their result.
  */
trait GraphRules:

  /** The attributes that an element gets from its place in the graph, for the [[Grade]]s. `graph` is the full graph, so
    * a hide does not change them.
    */
  def derived(graph: ViewerGraph): Map[ElementId, Attributes] = Map.empty

  /** The sets of nodes of `graph` that can draw as one node. Two stacks have no common node. */
  def stacks(graph: ViewerGraph): Seq[NodeStack] = Seq.empty

  /** The last step of a drawing: the labels and the ends of the arrows of `view`. It keeps each id.
    *
    * @param full
    *   the full graph, with its looks
    * @param view
    *   the graph that the canvas shows, with its looks
    * @param freeLayout
    *   true when a person placed the nodes (ADR 0004)
    */
  def arrange(full: ViewerGraph, view: ViewerGraph, freeLayout: Boolean): ViewerGraph = view

  /** The columns of `view` ([[Columns]]), or None when the notation has no columns or the view has no focus.
    *
    * @param full
    *   the full graph
    * @param view
    *   the graph that the canvas shows ([[Notation.view]])
    */
  def columns(full: ViewerGraph, view: ViewerGraph): Option[Columns] = None

object GraphRules:
  /** A notation whose looks read one element alone. */
  val none: GraphRules = new GraphRules {}

/** A set of element kinds, each with one exact meaning and one look (ADR 0006).
  *
  * @param id
  *   the value of the graph attribute `notation`, for example `type-hierarchy`.
  * @param graphLook
  *   the graph attributes of the notation, for example `rankdir=BT`.
  * @param diagramAttrs
  *   the typed attributes of a diagram of the notation, for example its direction (H2).
  * @param graphRules
  *   the rules that read the whole graph.
  */
final case class Notation(
    id:           String,
    title:        String,
    graphLook:    Look,
    nodes:        ElementRules,
    arrows:       ElementRules,
    groups:       ElementRules,
    diagramAttrs: Seq[AttrSpec] = Seq.empty,
    graphRules:   GraphRules = GraphRules.none
):

  /** The rules for the type of element of `id`. */
  def rulesFor(id: ElementId): ElementRules =
    id match
      case _: NodeId  => nodes
      case _: ArrowId => arrows
      case _: GroupId => groups

  /** The parts of `style` that the look gives to the element `id` with the source attributes `attrs`. */
  def lookStyleOf(id: ElementId, attrs: Attributes): Attributes =
    rulesFor(id).lookOf(attrs).filterKeys(StyleSubAttributes.subAttributeIds)

  /** `graph` with the look of the notation. An attribute in the source wins over the same attribute of the look, and
    * a style in the source replaces the whole style of the look (see [[Notation.merge]]). A default of the source
    * (`node [...]`) also wins, because the load gives it to each element.
    */
  def applyTo(graph: ViewerGraph): ViewerGraph =
    val derived = graphRules.derived(graph)
    graph.modifyElements.using: e =>
      val nodeDefaults = StyleSubAttributes.fromExpandedAttributes(e.defaultNodeAttributes)
      e.copy(
        nodes = e.nodes.transform((id, n) => n.modifyAttrs.using(drawnOf(id, _, derived, nodeDefaults))),
        arrows = e.arrows.transform((id, r) => r.modifyAttrs.using(drawnOf(id, _, derived, nodeDefaults))),
        groups = e.groups.transform((id, g) => g.modifyAttrs.using(drawnOf(id, _, derived, nodeDefaults))),
        graphAttributes = graphLook.attributes ++ e.graphAttributes
      )

  /** The drawn attributes of the element `id` with the source attributes `source`: the source over the look of the
    * element. This is the only definition of what the canvas draws for one element. [[applyTo]] and the panels
    * ([[Notation.lookValues]]) use it.
    *
    * @param derived
    *   the result of [[GraphRules.derived]] for the full graph
    * @param nodeDefaults
    *   the style parts of the graph defaults for the nodes (see [[Notation.merge]])
    */
  private[notation] def drawnOf(
      id:           ElementId,
      source:       Attributes,
      derived:      Map[ElementId, Attributes],
      nodeDefaults: StyleSubAttributes
  ): Attributes =
    val look = lookOf(id, source, derived)
    id match
      case _: NodeId  => Notation.merge(look, source, nodeDefaults)
      case _: ArrowId => Notation.sourceOverLook(look, source)
      case _: GroupId => Notation.mergeGroup(look, source)

  /** The look of the element `id` with the source attributes `source`. `derived` comes from
    * [[GraphRules.derived]] of the full graph.
    */
  private[notation] def lookOf(id: ElementId, source: Attributes, derived: Map[ElementId, Attributes]): Attributes =
    val rules = rulesFor(id)
    rules.lookOf(rules.withDerived(source, derived.get(id)))

  /** `graph` with no group that the labels show ([[Kind.inLabel]]). A member goes to the nearest group that stays. */
  private[notation] def withoutLabelGroups(graph: ViewerGraph): ViewerGraph =
    val inLabels = graph.groups.collect { case (id, g) if groups.kindOf(g.attributes).exists(_.inLabel.isDefined) => id }.toSet
    if inLabels.isEmpty then graph else graph.removeElements(ElementIds(inLabels))

object Notation:

  /** The graph attribute that names the notation of a diagram. */
  val NotationAttribute: AttributeId = AttributeId("notation")

  /** The element attribute that names the kind of an element. */
  val KindAttribute: AttributeId = AttributeId("kind")

  /** Lazy, because each notation object calls `Notation(...)`, and thus starts this object. A strict value read
    * `TypeHierarchy.notation` while `TypeHierarchy` was not ready, and it held `null` when code used `TypeHierarchy`
    * before `Notation`.
    */
  lazy val all: Seq[Notation] = Seq(TypeHierarchy.notation, CallGraph.notation, ClassDiagram.notation)

  def byId(id: String): Option[Notation] = all.find(_.id == id)

  /** The notation that the source of `graph` names, if Graph Explorer knows it. */
  def of(graph: ViewerGraph): Option[Notation] = of(graph.elements)

  /** As the other `of`, for the elements of a graph. */
  def of(elements: ViewerGraphElements): Option[Notation] =
    elements.graphAttributes.get(NotationAttribute).flatMap(v => byId(v.toString))

  /** The full graph with the look of its notation. A graph with no known notation does not change. The graph that a
    * renderer draws is [[drawnView]].
    */
  def drawn(graph: ViewerGraph): ViewerGraph =
    of(graph).fold(graph)(_.applyTo(graph))

  /** The nodes of `graph` that the notation can draw as one node ([[GraphRules.stacks]]). */
  def stacksOf(graph: ViewerGraph): Seq[NodeStack] =
    of(graph).fold(Seq.empty)(_.graphRules.stacks(graph))

  /** The graph that the canvas shows, with the source values: no hidden element, one node for each collapsed group and
    * for each closed stack, and no group that the labels show. A selection, a command and the legend read it.
    *
    * @param openStacks
    *   the bases of the stacks that a person opened ([[NodeStack.base]])
    */
  def view(full: ViewerGraph, hidden: HiddenElements, collapsed: Set[GroupId], openStacks: Set[NodeId]): ViewerGraph =
    val visible = full.toVisibleGraph(hidden, collapsed, openStacks)
    of(full).fold(visible)(_.withoutLabelGroups(visible))

  /** The graph that a renderer draws: [[view]] with the looks of the notation.
    *
    * The looks apply first, to the full graph. Thus the box of a collapsed group gets the drawn attributes of its group,
    * and the side of a member of a call graph does not change with a hide.
    *
    * @param drawnFull
    *   the full graph with its looks ([[drawn]])
    * @param columns
    *   true to put each node in the column of its distance from the focus, and to hide the detours ([[columnsOf]]). Only
    *   the `dot` engine makes columns, so a free layout and a graph with a different `layout` draw each arrow.
    */
  def drawnView(
      drawnFull:  ViewerGraph,
      hidden:     HiddenElements,
      collapsed:  Set[GroupId],
      openStacks: Set[NodeId],
      freeLayout: Boolean,
      columns:    Boolean
  ): ViewerGraph =
    val shown    = view(drawnFull, hidden, collapsed, openStacks)
    val arranged = of(drawnFull).fold(shown)(_.graphRules.arrange(drawnFull, shown, freeLayout))
    val byDot    = !freeLayout && shown.elements.graphAttributes.getAs(Layout) == Layout.dot
    Option.when(columns && byDot)(columnsOf(drawnFull, shown)).flatten.fold(arranged)(_.applyTo(arranged))

  /** The columns of the view `view` of the graph `full` ([[Columns]]). None when the notation of the graph has no columns,
    * or when the view has no focus. The looks do not change them, so the legend and the canvas can ask with the source
    * values.
    */
  def columnsOf(full: ViewerGraph, view: ViewerGraph): Option[Columns] =
    of(full).flatMap(_.graphRules.columns(full, view))

  /** True when `attrs` have a style: a part of `style`, or a `style` attribute. The `style` attribute holds the tokens
    * with no part, for example `tapered`.
    */
  def hasStyle(attrs: Attributes): Boolean =
    attrs.values.keysIterator.exists(StyleSubAttributes.subAttributeIds) || attrs.contains(Style.attrId)

  /** The drawn attributes of a node: the source attributes `source` over the attributes `look` of the notation. For a
    * group, see [[mergeGroup]]. For an arrow, see [[sourceOverLook]].
    *
    *   - An attribute in the source wins over the same attribute of the look.
    *   - A style in the source replaces the whole style of the look, as in Graphviz. Thus `style="dashed"` on a trait
    *     draws a dashed border, with no fill and no rounded corners.
    *   - An empty label in the source does not hide the label of the look. The reader gives `label=""` to each arrow
    *     when one arrow has a label.
    *   - A node with no fill has no fill color. Graphviz ignores the color, and the printer requires this. A fill
    *     that `color=none` or `fillcolor=none` turns off becomes `false`, so it stays off without the color.
    *     A `color=none` turns off the fill of the look, but not a fill with a `fillcolor` of the source.
    *   - A node with `radial`, `striped` or `wedged` in its `style` attribute has a fill, also with no fill part.
    *     Graphviz fills it with the fill color (see [[StyleSubAttributes.hasFillTokenWithoutPart]]).
    *
    * @param defaults
    *   the style parts of the graph defaults for the nodes. The printer adds them to the node.
    */
  private[notation] def merge(look: Attributes, source: Attributes, defaults: StyleSubAttributes): Attributes =
    val merged = sourceOverLook(look, source)
    if fills(look, source, defaults) then merged
    else if merged.contains(FillStyle.attrId) then merged - FillColor + (FillStyle.attrId -> AttrValue(false.toString))
    else merged - FillColor

  /** True when [[merge]] of the same arguments gives a node with a fill. To know if the drawing fills a node,
    * use [[ViewerGraphElements.isFilledWith]].
    */
  private[viewer] def fills(look: Attributes, source: Attributes, defaults: StyleSubAttributes): Boolean =
    val merged = sourceOverLook(look, source)
    val colors = if source.contains(FillColor.attrId) then merged else merged - FillColor
    StyleSubAttributes.fromExpandedAttributes(colors).combine(defaults).fill.is(true) ||
      StyleSubAttributes.hasFillTokenWithoutPart(merged)

  /** As [[merge]], for a group. The `fillcolor` of the source stays, also when the group has no fill of its own: the fill
    * can come from the parent, or the color can fill only a nested group (see [[ViewerGraphElements.isFilled]]). A
    * `fillcolor` that only the look gives goes away with the fill.
    */
  private[notation] def mergeGroup(look: Attributes, source: Attributes): Attributes =
    val merged = sourceOverLook(look, source)
    val filled = ViewerGraphElements.ownFill(merged).contains(true)
    if filled || source.contains(FillColor.attrId) then merged else merged - FillColor

  /** The first three rules of [[merge]]: `source` over `look`. These are all the rules for an arrow. An arrow keeps the
    * `fillcolor` of the source with each style, because Graphviz draws its ends with it.
    */
  private def sourceOverLook(look: Attributes, source: Attributes): Attributes =
    val lookPart  = if hasStyle(source) then look -- StyleSubAttributes.subAttributeIds else look
    val emptyText = source.get(Label).exists(_.toString.isEmpty) && lookPart.contains(Label.attrId)
    lookPart ++ withStyleParts(if emptyText then source - Label else source)

  /** `attrs` with a `style` attribute changed into its parts, as the load changes it. A style with no known part
    * stays, for example `tapered`, and the printer writes it. The tokens with no part of a style with parts also stay
    * in the `style` attribute, for example `tapered` of `tapered,dotted`.
    */
  private def withStyleParts(attrs: Attributes): Attributes =
    attrs.get(Style.attrId).fold(attrs): style =>
      val parts = StyleSubAttributes.fromStyleString(Some(style.toString))
      if parts == StyleSubAttributes.missing then attrs
      else StyleSubAttributes.expandStyle(attrs -- StyleSubAttributes.subAttributeIds, style.toString)

  /** The values that the notation of `graph` gives to the elements `ids`, as the panels read the values of a selection.
    * An attribute that two elements give different values is `Multiple`. An attribute that the notation gives to one
    * element, and does not give to an other element, is also `Multiple`. The values come from the source attributes of
    * each element and from its place in the full graph `graph`. They do not hold the source values. See
    * [[drawnLookOf]] for the values of one element.
    */
  def lookValues(graph: ViewerGraph, ids: ElementIds): LookValues =
    of(graph).fold(LookValues.none): n =>
      val derived      = n.graphRules.derived(graph)
      val nodeDefaults = StyleSubAttributes.fromExpandedAttributes(graph.elements.defaultNodeAttributes)
      val looks = ids.ids.toSeq.map: id =>
        drawnLookOf(n, id, graph.getAttributesById(id), graph.ownRowValues(id), graph.elements.baseOf(id), derived, nodeDefaults)
      LookValues(n.title, combine(looks))

  /** The graph attributes that the notation of `graph` gives, for the Diagram panel. */
  def graphLookValues(graph: ViewerGraph): LookValues =
    of(graph).fold(LookValues.none)(n => LookValues(n.title, combine(Seq(n.graphLook.attributes))))

  /** The attributes of the look of the element `id` that the canvas draws, for the rows of the panels. The parameters are
    * those of [[Notation.drawnOf]].
    *
    * The look gives an attribute here only when the drawing has the same value while the source has no value for it.
    * Thus a style in the source removes the style parts of the look, and a node with no fill gets no fill color:
    *   - With no source value, the result is the drawn value. `rows` are the source values that the rows show
    *     ([[AttributesOps.ownRowValues]]). They have no `fillcolor` that the drawing does not use.
    *   - With a source value, the result is the value that the canvas draws after a reset of the row. A reset gives the
    *     value of `base`, the values of the default statements of the DOT text (ADR 0007). Such a value is a source value,
    *     thus it wins over the look.
    *
    * The result also has `style`, the style text of the whole look, for the Style row of an arrow. A reset of that row
    * removes each part of the style from the source, thus the arrow gets the whole style of the look again. When `base`
    * has a style, the arrow gets that style, and the result has no `style`.
    */
  private def drawnLookOf(
      notation:     Notation,
      id:           ElementId,
      source:       Attributes,
      rows:         Attributes,
      base:         Attributes,
      derived:      Map[ElementId, Attributes],
      nodeDefaults: StyleSubAttributes
  ): Attributes =
    val look  = notation.lookOf(id, source, derived)
    val drawn = notation.drawnOf(id, source, derived, nodeDefaults)
    // Most elements have no source value for an attribute of the look. Then `drawn` is the answer for each attribute.
    def drawnWithout(key: AttributeId): Attributes =
      if rows.contains(key) then
        notation.drawnOf(id, AttributesOps.afterReset(id, source, base, key), derived, nodeDefaults)
      else drawn
    val values = look.filter((key, value) => drawnWithout(key).contains(key, value))
    if hasStyle(base) then values
    else StyleSubAttributes.fromExpandedAttributes(look).toStyleStrings.fold(values)(s => values + (Style.attrId -> AttrValue(s)))

  /** The value of each attribute of `looks`: `Single` when each look gives the attribute the same value, else
    * `Multiple`.
    */
  private def combine(looks: Seq[Attributes]): AttributeUpdates =
    val ids = looks.flatMap(_.values.keys).distinct
    AttributeUpdates(
      ids
        .map: id =>
          val status: AttrValueWithStatus = looks.map(_.get(id)).distinct match
            case Seq(Some(v)) => AttrStatus.Single(v)
            case _            => AttrStatus.Multiple
          id -> status
        .toMap
    )

/** The values that a notation gives to a selection, for the panels.
  *
  * @param notation the title of the notation, for the note of a row.
  */
final case class LookValues(notation: String, values: AttributeUpdates):

  /** The value of `attrId` when the notation gives one value to the whole selection. */
  def single(attrId: AttributeId): Option[String] =
    values.statuses.get(attrId).collect { case AttrStatus.Single(v) => v.toString }

object LookValues:
  val none: LookValues = LookValues("", AttributeUpdates())
