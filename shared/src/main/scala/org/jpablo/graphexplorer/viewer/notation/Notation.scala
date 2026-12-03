package org.jpablo.graphexplorer.viewer.notation

import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{FillColor, FillStyle, Label, Style}
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, VizViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.*

import scala.collection.immutable.VectorMap

/** The look of a kind or of a modifier: DOT attributes, as a person writes them in a source (ADR 0006).
  *
  * @param dot
  *   the attributes in DOT form, for example `style -> "rounded,filled"`.
  */
final case class Look(dot: VectorMap[String, String]):

  /** The attributes in the form of a graph: `style` becomes its parts (fill, corner, border, ...). Thus two looks
    * combine part by part, and a look that adds `dashed` keeps the `rounded` of an earlier look.
    */
  lazy val attributes: Attributes =
    VizViewerGraphElements.expandElementStyleAttributes(
      Attributes(dot.map((k, v) => AttributeId(k) -> AttrValue(v)).toMap)
    )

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
  */
final case class Kind(
    name:    String,
    meaning: String,
    look:    Look,
    attrs:   Seq[AttrSpec] = Seq.empty,
    parts:   Seq[PartSpec] = Seq.empty,
    ends:    Option[Ends] = None
):
  def attr(name: String): Option[AttrSpec] = attrs.find(_.name == name)
  def part(kind: String): Option[PartSpec] = parts.find(_.kind == kind)

/** An attribute value that changes the look of an element of any kind, for example `external="true"`. */
final case class Modifier(attribute: String, value: String, meaning: String, look: Look):
  def appliesTo(attrs: Attributes): Boolean =
    attrs.get(AttributeId(attribute)).exists(_.toString == value)

/** The kinds and the modifiers of one type of element (node, arrow, or group) in a notation. */
final case class ElementRules(kinds: Seq[Kind] = Seq.empty, modifiers: Seq[Modifier] = Seq.empty):

  def kind(name: String): Option[Kind] = kinds.find(_.name == name)

  /** The look of an element with `attrs`: the look of its kind, then the look of each modifier that applies, in the
    * order of the notation. A later look wins for each attribute, also for each part of `style`. Thus a trait that is
    * external is rounded, filled, and dashed. An unknown kind has no look.
    */
  def lookOf(attrs: Attributes): Attributes =
    val ofKind = attrs.get(Notation.KindAttribute).flatMap(v => kind(v.toString)).fold(Look.none)(_.look)
    modifiers.filter(_.appliesTo(attrs)).foldLeft(ofKind.attributes)(_ ++ _.look.attributes)

  /** The attributes that give an element its role in the notation: `kind` and the attribute of each modifier. */
  def roleAttributes: Set[AttributeId] =
    modifiers.map(m => AttributeId(m.attribute)).toSet + Notation.KindAttribute

/** A set of element kinds, each with one exact meaning and one look (ADR 0006).
  *
  * @param id
  *   the value of the graph attribute `notation`, for example `type-hierarchy`.
  * @param graphLook
  *   the graph attributes of the notation, for example `rankdir=BT`.
  * @param diagramAttrs
  *   the typed attributes of a diagram of the notation, for example its direction (H2).
  */
final case class Notation(
    id:           String,
    title:        String,
    graphLook:    Look,
    nodes:        ElementRules,
    arrows:       ElementRules,
    groups:       ElementRules,
    diagramAttrs: Seq[AttrSpec] = Seq.empty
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
    graph.modifyElements.using: e =>
      val nodeDefaults  = StyleSubAttributes.fromExpandedAttributes(e.defaultNodeAttributes)
      val arrowDefaults = StyleSubAttributes.fromExpandedAttributes(e.defaultArrowAttributes)
      e.copy(
        nodes = e.nodes.transform((_, n) => n.modifyAttrs.using(a => Notation.merge(nodes.lookOf(a), a, nodeDefaults))),
        arrows = e.arrows.transform((_, a) => a.modifyAttrs.using(as => Notation.merge(arrows.lookOf(as), as, arrowDefaults))),
        groups = e.groups.transform((_, g) => g.modifyAttrs.using(a => Notation.merge(groups.lookOf(a), a, StyleSubAttributes.missing))),
        graphAttributes = graphLook.attributes ++ e.graphAttributes
      )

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
  def of(graph: ViewerGraph): Option[Notation] =
    graph.elements.graphAttributes.get(NotationAttribute).flatMap(v => byId(v.toString))

  /** The graph to draw: `graph` with the look of its notation. A graph with no known notation does not change. */
  def drawn(graph: ViewerGraph): ViewerGraph =
    of(graph).fold(graph)(_.applyTo(graph))

  /** True when `attrs` have a style: a part of `style`, or a `style` attribute. A load gives only the parts, but a
    * panel edit of an arrow writes `style`.
    */
  def hasStyle(attrs: Attributes): Boolean =
    attrs.values.keysIterator.exists(StyleSubAttributes.subAttributeIds) || attrs.contains(Style.attrId)

  /** The drawn attributes of one element: the source attributes `source` over the attributes `look` of the notation.
    *
    *   - An attribute in the source wins over the same attribute of the look.
    *   - A style in the source replaces the whole style of the look, as in Graphviz. Thus `style="dashed"` on a trait
    *     draws a dashed border, with no fill and no rounded corners.
    *   - An empty label in the source does not hide the label of the look. The reader gives `label=""` to each arrow
    *     when one arrow has a label.
    *   - An element with no fill has no fill color. Graphviz ignores the color, and the printer requires this. A fill
    *     that `color=none` or `fillcolor=none` turns off becomes `false`, so it stays off without the color.
    *   - An element with `radial`, `striped` or `wedged` in its `style` attribute has a fill, also with no fill part.
    *     Graphviz fills it with the fill color (see [[StyleSubAttributes.hasFillTokenWithoutPart]]).
    *
    * @param defaults
    *   the style parts of the graph defaults for this type of element. The printer adds them to the element.
    */
  private[notation] def merge(look: Attributes, source: Attributes, defaults: StyleSubAttributes): Attributes =
    val lookPart  = if hasStyle(source) then look -- StyleSubAttributes.subAttributeIds else look
    val emptyText = source.get(Label).exists(_.toString.isEmpty) && lookPart.contains(Label.attrId)
    val merged    = lookPart ++ withStyleParts(if emptyText then source - Label else source)
    val filled    = StyleSubAttributes.fromExpandedAttributes(merged).combine(defaults).fill.is(true) ||
      StyleSubAttributes.hasFillTokenWithoutPart(merged)
    if filled then merged
    else if merged.contains(FillStyle.attrId) then merged - FillColor + (FillStyle.attrId -> AttrValue(false.toString))
    else merged - FillColor

  /** `attrs` with a `style` attribute changed into its parts, as the load changes it. A style with no known part
    * stays, for example `tapered`, and the printer writes it. The tokens with no part of a style with parts also stay
    * in the `style` attribute, for example `tapered` of `tapered,dotted`.
    */
  private def withStyleParts(attrs: Attributes): Attributes =
    attrs.get(Style.attrId).fold(attrs): style =>
      val parts = StyleSubAttributes.fromStyleString(Some(style.toString))
      if parts == StyleSubAttributes.missing then attrs
      else StyleSubAttributes.expandStyle(attrs -- StyleSubAttributes.subAttributeIds, style.toString)

  /** The look that the notation of `graph` gives to the elements `ids`, as the panels read the values of a selection.
    * An attribute that two elements give different values is `Multiple`. An attribute that the look of one element
    * gives, and the look of an other element does not give, is also `Multiple`. The look comes from the source
    * attributes of each element (its kind and its modifiers), and it does not hold the source values. The look also
    * gives `style`, the style text of its parts, for a row that reads `style` (the Style row of an arrow).
    */
  def lookValues(graph: ViewerGraph, ids: ElementIds): LookValues =
    of(graph).fold(LookValues.none): n =>
      val looks = ids.ids.toSeq.map(id => withStyleText(n.rulesFor(id).lookOf(graph.getAttributesById(id))))
      LookValues(n.title, combine(looks))

  /** The graph attributes that the notation of `graph` gives, for the Diagram panel. */
  def graphLookValues(graph: ViewerGraph): LookValues =
    of(graph).fold(LookValues.none)(n => LookValues(n.title, combine(Seq(n.graphLook.attributes))))

  private def withStyleText(look: Attributes): Attributes =
    StyleSubAttributes.fromExpandedAttributes(look).toStyleStrings.fold(look)(s => look + (Style.attrId -> AttrValue(s)))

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
