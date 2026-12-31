package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.models.*
import upickle.default.*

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

/** One `node [...]` or `edge [...]` statement of a DOT text.
  *
  * @param scope
  *   the group whose body has the statement, or None for the root graph
  * @param values
  *   the values of this statement only, in the form of the DOT text: `style` is one attribute, with no style parts. An
  *   empty value stays, because it stops the value of an earlier statement
  */
final case class DefaultStatement(scope: Option[GroupId], target: DefaultTarget, values: Attributes) derives CanEqual, ReadWriter

/** The default statements of a DOT text, and the statements that reach each element (ADR 0007).
  *
  * The DOT reader makes this value. The elements already have the values of the statements, thus a renderer does not read
  * it. An edit reads it to find the base of an element: the values that the element has with no values of its own (see
  * [[ViewerGraphElements.baseOf]]).
  *
  * It is not `defaultNodeAttributes` or `defaultArrowAttributes`. These hold the theme of the drawn text, and there an
  * absent value of an element means "use the default". Here, an absent value means "the element has no value".
  *
  * @param statements
  *   each statement, in text order
  * @param nodes
  *   the statements that reach each node, from the outer scope to the inner scope. A later one wins. A node that no
  *   statement reaches has no entry
  * @param arrows
  *   as `nodes`, for the arrows
  */
final case class SourceDefaults(
    statements: VectorMap[StatementId, DefaultStatement] = VectorMap.empty,
    nodes:      Map[NodeId, Vector[StatementId]] = Map.empty,
    arrows:     Map[ArrowId, Vector[StatementId]] = Map.empty
) derives CanEqual, ReadWriter:

  /** The statements that reach the element `id`. No statement reaches a group: a group gets its values from its parent. */
  def reaching(id: ElementId): Vector[DefaultStatement] =
    val ids = id match
      case node: NodeId   => nodes.getOrElse(node, Vector.empty)
      case arrow: ArrowId => arrows.getOrElse(arrow, Vector.empty)
      case _: GroupId     => Vector.empty
    ids.flatMap(statements.get)

  /** The values that the statements give to the element `id`, in the form of the DOT text. A later statement replaces the
    * whole `style` of an earlier one, as in Graphviz. An empty value stays.
    */
  def valuesFor(id: ElementId): Attributes =
    reaching(id).foldLeft(Attributes.empty)((base, statement) => base ++ statement.values)

object SourceDefaults:
  val empty: SourceDefaults = SourceDefaults()

  private given ReadWriter[VectorMap[StatementId, DefaultStatement]] =
    readwriter[Vector[(StatementId, DefaultStatement)]].bimap(_.toVector, VectorMap.from(_))
