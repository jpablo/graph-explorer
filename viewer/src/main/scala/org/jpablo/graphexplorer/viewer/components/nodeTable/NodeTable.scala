package org.jpablo.graphexplorer.viewer.components.nodeTable

import org.jpablo.graphexplorer.viewer.components.leftPanel.NodeFacts
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.scalajs.dom.KeyValue

import scala.scalajs.js

/** A column of the table of the nodes. */
enum NodeColumn(val title: String) derives CanEqual:
  case Name  extends NodeColumn("Name")
  case Shape extends NodeColumn("Shape")
  case Fill  extends NodeColumn("Fill")
  case Group extends NodeColumn("Group")
  case In    extends NodeColumn("In")
  case Out   extends NodeColumn("Out")

  /** All the arrows of a node. An undirected graph has this column in place of In and Out. */
  case Arrows extends NodeColumn("Arrows")

/** A column with a small set of values. A filter gives these values to choose from. */
type ChoiceColumn = NodeColumn.Shape.type | NodeColumn.Fill.type | NodeColumn.Group.type

/** A column with a number. */
type CountColumn = NodeColumn.In.type | NodeColumn.Out.type | NodeColumn.Arrows.type

enum TextTest(val title: String) derives CanEqual:
  case Contains extends TextTest("contains")
  case Lacks    extends TextTest("does not contain")
  case Equals   extends TextTest("is")

enum ChoiceTest(val title: String) derives CanEqual:
  case Is    extends ChoiceTest("is")
  case IsNot extends ChoiceTest("is not")

enum CountTest(val title: String) derives CanEqual:
  case AtLeast extends CountTest("at least")
  case AtMost  extends CountTest("at most")
  case Equals  extends CountTest("is")

/** A value of a [[ChoiceColumn]]. */
enum Pick derives CanEqual:

  /** The node has no value: no fill, or no group. */
  case Nothing

  /** The name of a shape or of a color, or the id of a group. */
  case Value(key: String)

/** One filter of the table. A filter with no text, no value or no number leaves no node out. */
enum NodeCondition derives CanEqual:
  case ByName(test: TextTest, text: String)
  case ByChoice(column: ChoiceColumn, test: ChoiceTest, pick: Option[Pick])
  case ByCount(column: CountColumn, test: CountTest, number: Option[Int])

  def title: String =
    this match
      case ByName(_, _)           => NodeColumn.Name.title
      case ByChoice(column, _, _) => column.title
      case ByCount(column, _, _)  => column.title

object NodeCondition:
  /** The filter that a column starts with. */
  def of(column: NodeColumn): NodeCondition =
    column match
      case NodeColumn.Name                                                  => ByName(TextTest.Contains, "")
      case c: (NodeColumn.Shape.type | NodeColumn.Fill.type | NodeColumn.Group.type) => ByChoice(c, ChoiceTest.Is, None)
      case c: (NodeColumn.In.type | NodeColumn.Out.type | NodeColumn.Arrows.type)    => ByCount(c, CountTest.AtLeast, None)

/** The order of the rows. With no sort, the rows have the order of the source. */
final case class NodeSort(column: NodeColumn, isDown: Boolean) derives CanEqual

/** The decisions of the table of the nodes: its columns, its rows, and what a key does. The functions are pure. */
object NodeTable:

  /** The columns for these nodes. A diagram with no group has no column for it. */
  def columns(nodes: Vector[NodeFacts], isDirected: Boolean): Vector[NodeColumn] =
    import NodeColumn.*
    Vector(Name, Shape, Fill)
      ++ Option.when(nodes.exists(_.groups.nonEmpty))(Group)
      ++ (if isDirected then Vector(In, Out) else Vector(Arrows))

  /** The values of a node in a column with choices. A node in a group is also in the groups around that group. */
  private def picks(node: NodeFacts, column: ChoiceColumn): Vector[Pick] =
    val keys = column match
      case NodeColumn.Shape => Vector(node.shape)
      case NodeColumn.Fill  => node.fill.toVector
      case NodeColumn.Group => node.groups.map(_.id.value)
    if keys.isEmpty then Vector(Pick.Nothing) else keys.map(Pick.Value(_))

  def count(node: NodeFacts, column: CountColumn): Int =
    column match
      case NodeColumn.In     => node.in
      case NodeColumn.Out    => node.out
      case NodeColumn.Arrows => node.arrows

  /** The path of the group of a node, for example "outer › inner". Empty for a node in no group. */
  def groupText(node: NodeFacts): String = pathText(node.groups.map(_.label))

  private def pathText(labels: Vector[String]): String = labels.mkString(" › ")

  def isCount(column: NodeColumn): Boolean = column == NodeColumn.In || column == NodeColumn.Out || column == NodeColumn.Arrows

  /** The values that a filter of the column can have, with their texts. The values have the order of the nodes, and
    * "no value" is last.
    *
    * @param kept the value that the filter has now. It stays a choice when no node has it any more, for example after the
    *             person changed the color of all the nodes that the filter found.
    */
  def choices(nodes: Vector[NodeFacts], column: ChoiceColumn, kept: Option[Pick]): Vector[(Pick, String)] =
    def texts(node: NodeFacts): Vector[(Pick, String)] =
      column match
        // A group and the groups around it, each one with its path.
        case NodeColumn.Group =>
          node.groups.indices.toVector.map(i => Pick.Value(node.groups(i).id.value) -> pathText(node.groups.take(i + 1).map(_.label)))
        case NodeColumn.Shape | NodeColumn.Fill =>
          picks(node, column).collect { case pick @ Pick.Value(key) => pick -> key }
    val values = nodes.flatMap(texts).distinctBy(_._1)
    val nothing = column match
      case NodeColumn.Shape => None
      case NodeColumn.Fill  => Some("no fill")
      case NodeColumn.Group => Some("no group")
    val lost = kept.collect { case pick @ Pick.Value(key) if !values.exists(_._1 == pick) => pick -> key }
    values ++ lost ++
      nothing.filter(_ => kept.contains(Pick.Nothing) || nodes.exists(picks(_, column).contains(Pick.Nothing))).map(Pick.Nothing -> _)

  def matches(node: NodeFacts, condition: NodeCondition): Boolean =
    condition match
      case NodeCondition.ByName(test, text) =>
        val words = text.trim.toLowerCase
        // The id is the name of the node in the source, and the full text also has the parts that the row leaves out.
        val names = Vector(node.label, node.id.value, node.text).map(_.toLowerCase)
        words.isEmpty || (test match
          case TextTest.Contains => names.exists(_.contains(words))
          case TextTest.Lacks    => !names.exists(_.contains(words))
          case TextTest.Equals   => names.contains(words)
        )
      case NodeCondition.ByChoice(column, test, pick) =>
        pick.forall: pick =>
          picks(node, column).contains(pick) == (test == ChoiceTest.Is)
      case NodeCondition.ByCount(column, test, number) =>
        number.forall: number =>
          val n = count(node, column)
          test match
            case CountTest.AtLeast => n >= number
            case CountTest.AtMost  => n <= number
            case CountTest.Equals  => n == number

  /** The nodes that match all the conditions, in the order of the sort. Equal nodes keep their order. A node with no value
    * is last in the two directions.
    */
  def rows(nodes: Vector[NodeFacts], conditions: Seq[NodeCondition], sort: Option[NodeSort]): Vector[NodeFacts] =
    val found = nodes.filter(node => conditions.forall(matches(node, _)))
    sort.fold(found): sort =>
      def by[A](key: NodeFacts => A)(using order: Ordering[A]): Vector[NodeFacts] => Vector[NodeFacts] =
        _.sortBy(key)(using if sort.isDown then order.reverse else order)
      def byText(text: NodeFacts => String): Vector[NodeFacts] =
        val (blank, full) = found.partition(text(_).isEmpty)
        by(text)(using nameOrder)(full) ++ blank
      sort.column match
        case NodeColumn.Name                                                        => byText(_.label)
        case NodeColumn.Shape                                                       => byText(_.shape)
        case NodeColumn.Fill                                                        => byText(_.fill.getOrElse(""))
        case NodeColumn.Group                                                       => byText(groupText)
        case c: (NodeColumn.In.type | NodeColumn.Out.type | NodeColumn.Arrows.type) => by(count(_, c))(found)

  /** A person reads `a2` before `a10`, and the size of the letters has no meaning. */
  private val nameOrder: Ordering[String] =
    val collator = js.Dynamic.newInstance(js.Dynamic.global.Intl.Collator)(
      js.undefined.asInstanceOf[js.Any],
      js.Dynamic.literal(numeric = true, sensitivity = "base")
    )
    (a, b) => collator.compare(a, b).asInstanceOf[Int]

  /** The sort after a click on the title of `column`: up, then down, and then the order of the source again. */
  def nextSort(sort: Option[NodeSort], column: NodeColumn): Option[NodeSort] =
    sort.filter(_.column == column) match
      case None                     => Some(NodeSort(column, isDown = false))
      case Some(s) if !s.isDown     => Some(s.copy(isDown = true))
      case Some(_)                  => None

  /** The row that `key` (a `KeyboardEvent.key`) goes to from the row `cursor`. None when the key does not move. */
  def step(key: String, rows: Vector[NodeId], cursor: Option[NodeId]): Option[NodeId] =
    val now = cursor.fold(-1)(rows.indexOf)
    val next = key match
      case KeyValue.ArrowDown => Some(now + 1)
      case KeyValue.ArrowUp   => Some(if now < 0 then 0 else now - 1)
      case KeyValue.Home      => Some(0)
      case KeyValue.End       => Some(rows.size - 1)
      case _                  => None
    next.filter(_ != now).flatMap(rows.lift)

  /** The rows from `anchor` to `to`, with the two. With no anchor in the rows, only the row `to`. */
  def range(rows: Vector[NodeId], anchor: Option[NodeId], to: NodeId): Vector[NodeId] =
    val end   = rows.indexOf(to)
    val start = anchor.fold(-1)(rows.indexOf)
    if end < 0 then Vector.empty
    else if start < 0 then Vector(to)
    else rows.slice(start.min(end), start.max(end) + 1)
