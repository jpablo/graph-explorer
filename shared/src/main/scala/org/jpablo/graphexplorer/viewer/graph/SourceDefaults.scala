package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabels
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.models.*
import upickle.default.*

import scala.annotation.tailrec
import scala.collection.immutable.VectorMap

/** The elements that get the values of a default statement: `node [...]` or `edge [...]`. */
enum DefaultTarget derives CanEqual, ReadWriter:
  case Node, Edge

/** The number of a default statement in its text. It is a type, because a `_gvid` of an element is also a number: a
  * `_gvid` in its place gives a wrong base value with no error.
  */
final case class StatementId(value: Int) derives CanEqual

object StatementId:
  given ReadWriter[StatementId] = readwriter[Int].bimap(_.value, StatementId(_))

/** The place of a default statement among the elements, by their `_gvid`. The print of the whole text uses it to write the
  * statement at the same place (see `ScopeDefaults`).
  *
  * The place never decides a value: the print compares each element with the statements that it wrote before that element.
  * Thus a place that names no element, for example after a removal, is not an error.
  *
  * @param group
  *   the next child group of the scope. None: no child group comes after the statement
  * @param node
  *   the next new node of the graph. None: no new node comes after the statement
  */
final case class StatementPlace(group: Option[Int], node: Option[Int]) derives CanEqual, ReadWriter

object StatementPlace:
  /** The place before each element: nothing of the scope comes before the statement. */
  val Top: StatementPlace = StatementPlace(group = Some(0), node = Some(0))

/** One `node [...]` or `edge [...]` statement of a DOT text.
  *
  * @param scope
  *   the group whose body has the statement, or None for the root graph
  * @param values
  *   the values of this statement only, in the form of the DOT text: `style` is one attribute, with no style parts. An
  *   empty value stays, because it stops the value of an earlier statement
  * @param place
  *   the place of the statement among the elements
  */
final case class DefaultStatement(
    scope:  Option[GroupId],
    target: DefaultTarget,
    values: Attributes,
    place:  StatementPlace = StatementPlace.Top
) derives CanEqual, ReadWriter

/** The statements that reach one element of a text.
  *
  * @param scopes
  *   the groups that hold the element in that text, from the outer group to the inner group
  * @param statements
  *   the statements that reach the element, from the outer scope to the inner scope. A later one wins
  */
final case class Reach(scopes: Vector[GroupId], statements: Vector[StatementId]) derives CanEqual, ReadWriter

/** The default statements of a DOT text, and the statements that reach each element (ADR 0007).
  *
  * The DOT reader makes this value, and the print of the whole text makes it again. The elements already have the values of
  * the statements, thus a renderer does not read it. An edit reads it to find the base of an element: the values that the
  * element has with no values of its own (see [[ViewerGraphElements.baseOf]]).
  *
  * It is not `defaultNodeAttributes` or `defaultArrowAttributes`. These hold the theme of the drawn text, and there an
  * absent value of an element means "use the default". Here, an absent value means "the element has no value".
  *
  * An edit does not change this value. `reaching` compares the scopes of an element with the scopes that the element has in
  * the text. When they are different, the edit made or moved the element, and the element gets the statements at the end of
  * its scope. Thus no edit can forget to update the reach.
  *
  * @param statements
  *   each statement, in text order
  * @param nodes
  *   the reach of each node of the text. With no statements in the text, it has no entries
  * @param arrows
  *   as `nodes`, for the arrows
  */
final case class SourceDefaults(
    statements: VectorMap[StatementId, DefaultStatement] = VectorMap.empty,
    nodes:      Map[NodeId, Reach] = Map.empty,
    arrows:     Map[ArrowId, Reach] = Map.empty
) derives CanEqual, ReadWriter:

  /** The statements that reach the element `id`, from the outer scope to the inner scope, while the groups `scopes` hold the
    * element. No statement reaches a group: a group gets its values from its parent.
    *
    *   - An element of the text that no edit moved has the statements of the text.
    *   - A new element, a moved element and an arrow with a new id have each statement of their scopes, as an element at the
    *     end of the scope.
    */
  def reaching(id: ElementId, scopes: Vector[GroupId]): Vector[StatementId] =
    def of(known: Option[Reach], target: DefaultTarget): Vector[StatementId] =
      known.filter(_.scopes == scopes).fold(atTheEndOf(scopes, target))(_.statements)
    id match
      case node: NodeId   => of(nodes.get(node), DefaultTarget.Node)
      case arrow: ArrowId => of(arrows.get(arrow), DefaultTarget.Edge)
      case _: GroupId     => Vector.empty

  /** The statements that reach an element at the end of the scope `scopes`. */
  private[graph] def atTheEndOf(scopes: Vector[GroupId], target: DefaultTarget): Vector[StatementId] =
    if statements.isEmpty then Vector.empty
    else
      (None +: scopes.map(Some(_))).flatMap: scope =>
        statements.collect { case (id, s) if s.scope == scope && s.target == target => id }

  /** The values that the statements `ids` give together, in the form of the DOT text. A later statement replaces the whole
    * `style` of an earlier one, as in Graphviz. An empty value stays.
    */
  def valuesOf(ids: Vector[StatementId]): Attributes =
    ids.flatMap(statements.get).foldLeft(Attributes.empty)((base, statement) => base ++ statement.values)

object SourceDefaults:
  val empty: SourceDefaults = SourceDefaults()

  /** True when an element with the value `value` for the attribute `key` has the same value as the default `default`. The
    * form of a label counts: a string and an HTML-like label with the same text are different.
    */
  private[graph] def isSameValue(key: AttributeId, default: AttrValue, value: AttrValue): Boolean =
    default.toString == value.toString && HtmlLabels.isHtmlFor(key.value, default) == HtmlLabels.isHtmlFor(key.value, value)

  /** The groups that hold a member of the group `parent`, from the outer group to `parent`. A cycle in the memberships
    * stops the walk.
    */
  def scopesOf(parent: Option[GroupId], memberships: Map[GroupMemberId, GroupId]): Vector[GroupId] =
    @tailrec
    def walk(current: Option[GroupId], found: Vector[GroupId]): Vector[GroupId] =
      current match
        case Some(g) if !found.contains(g) => walk(memberships.get(g), g +: found)
        case _                             => found
    walk(parent, Vector.empty)

  private given ReadWriter[VectorMap[StatementId, DefaultStatement]] =
    readwriter[Vector[(StatementId, DefaultStatement)]].bimap(_.toVector, VectorMap.from(_))
