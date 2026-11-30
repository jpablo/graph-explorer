package org.jpablo.graphexplorer.viewer.notation

import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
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

/** The role of one element in a notation, with its exact meaning and its look.
  *
  * @param name
  *   the value of the `kind` attribute, for example `trait`.
  * @param meaning
  *   the exact meaning, for the legend.
  */
final case class Kind(name: String, meaning: String, look: Look)

/** An attribute value that changes the look of an element of any kind, for example `external="true"`. */
final case class Modifier(attribute: String, value: String, meaning: String, look: Look):
  def appliesTo(attrs: Attributes): Boolean =
    attrs.get(AttributeId(attribute)).exists(_.toString == value)

/** The kinds and the modifiers of one type of element (node, arrow, or group) in a notation. */
final case class ElementRules(kinds: Seq[Kind] = Seq.empty, modifiers: Seq[Modifier] = Seq.empty):

  def kind(name: String): Option[Kind] = kinds.find(_.name == name)

  /** The look of an element with `attrs`: the look of its kind, then the look of each modifier that applies, in the
    * order of the notation. A later look wins for each attribute. An unknown kind has no look.
    */
  def lookOf(attrs: Attributes): Attributes =
    val ofKind = attrs.get(Notation.KindAttribute).flatMap(v => kind(v.toString)).fold(Look.none)(_.look)
    modifiers.filter(_.appliesTo(attrs)).foldLeft(ofKind.attributes)(_ ++ _.look.attributes)

/** A set of element kinds, each with one exact meaning and one look (ADR 0006).
  *
  * @param id
  *   the value of the graph attribute `notation`, for example `type-hierarchy`.
  * @param graphLook
  *   the graph attributes of the notation, for example `rankdir=BT`.
  */
final case class Notation(
    id:        String,
    title:     String,
    graphLook: Look,
    nodes:     ElementRules,
    arrows:    ElementRules,
    groups:    ElementRules
):

  /** `graph` with the look of the notation. An attribute in the source wins over the look, also over each part of
    * `style`. A default of the source (`node [...]`) also wins, because the load gives it to each element.
    */
  def applyTo(graph: ViewerGraph): ViewerGraph =
    graph.modifyElements.using: e =>
      e.copy(
        nodes = e.nodes.transform((_, n) => n.modifyAttrs.using(a => nodes.lookOf(a) ++ a)),
        arrows = e.arrows.transform((_, a) => a.modifyAttrs.using(attrs => arrows.lookOf(attrs) ++ attrs)),
        groups = e.groups.transform((_, g) => g.modifyAttrs.using(a => groups.lookOf(a) ++ a)),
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
  lazy val all: Seq[Notation] = Seq(TypeHierarchy.notation)

  def byId(id: String): Option[Notation] = all.find(_.id == id)

  /** The notation that the source of `graph` names, if Graph Explorer knows it. */
  def of(graph: ViewerGraph): Option[Notation] =
    graph.elements.graphAttributes.get(NotationAttribute).flatMap(v => byId(v.toString))

  /** The graph to draw: `graph` with the look of its notation. A graph with no known notation does not change. */
  def drawn(graph: ViewerGraph): ViewerGraph =
    of(graph).fold(graph)(_.applyTo(graph))

  /** The look that the notation of `graph` gives to the elements `ids`, as the panels read the values of a selection.
    * An attribute that two elements give different values is `Multiple`. The look comes from the source attributes
    * of each element (its kind and its modifiers), and it does not hold the source values.
    */
  def lookValues(graph: ViewerGraph, ids: ElementIds): LookValues =
    of(graph).fold(LookValues.none): n =>
      val looks = ids.ids.toSeq.map:
        case id: NodeId  => n.nodes.lookOf(graph.getAttributesById(id))
        case id: ArrowId => n.arrows.lookOf(graph.getAttributesById(id))
        case id: GroupId => n.groups.lookOf(graph.getAttributesById(id))
      LookValues(n.title, combine(looks))

  /** The graph attributes that the notation of `graph` gives, for the Diagram panel. */
  def graphLookValues(graph: ViewerGraph): LookValues =
    of(graph).fold(LookValues.none)(n => LookValues(n.title, combine(Seq(n.graphLook.attributes))))

  private def combine(looks: Seq[Attributes]): AttributeUpdates =
    AttributeUpdates(
      looks.foldLeft(Map.empty[AttributeId, AttrValueWithStatus]): (acc, look) =>
        acc ++ look.values.map: (id, v) =>
          id -> (if acc.get(id).exists(s => !s.is(v)) then AttrStatus.Multiple else AttrStatus.Single(v))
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
