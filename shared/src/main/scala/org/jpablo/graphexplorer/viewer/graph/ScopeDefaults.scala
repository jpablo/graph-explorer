package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{FillColor, Label, Style}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraphElements.writtenValues
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.Notation

import scala.collection.mutable

/** The default statements of the source during one print of the whole text (ADR 0007, step 4).
  *
  * The printer tells this object each scope that it opens and closes, and each element that it writes next. The object
  * tells the printer which statements to write before that element. It also keeps the statements in force, as Graphviz
  * does (the rules G1 to G4 of the ADR). Thus [[ownNodeValues]] and [[ownArrowValues]] compare an element with the
  * defaults that the new text gives to it, and not with the defaults that the element had before. This makes the values
  * of the new text correct for each order of the elements and for each place of a statement.
  *
  * The place of a statement decides only how good the text is. A statement goes to its old place, with one exception. The
  * text has the nodes of a scope before its arrows, and a person can write them in a different order. Thus an `edge`
  * statement that does not reach each arrow of its scope waits for the first element that it reaches.
  *
  * This object has mutable state. One print owns it.
  *
  * @param elements
  *   the elements of the print, with the style parts in one `style`
  * @param write
  *   writes one statement, with its values, at the end of the text
  */
private[graph] final class ScopeDefaults(
    elements:  ViewerGraphElements,
    ownArrows: Option[GroupId] => List[Arrow],
    write:     (DefaultTarget, List[(String, AttrValue)]) => Unit
):
  import ScopeDefaults.*

  private val source = elements.sourceDefaults

  /** One open scope.
    *
    * @param pending
    *   the statements of the scope that the text does not have yet, in text order
    * @param nodes
    *   the `node` statements in force: those of the outer scopes when this scope opened, then those of this scope
    * @param edges
    *   as `nodes`, for the `edge` statements
    */
  private final class Open(
      val outer:   Option[Open],
      var pending: Vector[StatementId],
      var nodes:   Vector[StatementId],
      var edges:   Vector[StatementId],
      /** The `edge` statements that do not reach each arrow of this scope. */
      val waiting: Set[StatementId]
  )

  // The statements in force at the first mention of each node. A later mention changes nothing (G2).
  private val nodeReach  = mutable.Map[NodeId, Vector[StatementId]]()
  private val arrowReach = mutable.Map[ArrowId, Vector[StatementId]]()
  private val written    = mutable.Set[StatementId]()

  // The old reach of each element: the statements that must come before it, when that is possible.
  private val reachOf  = mutable.Map[ElementId, Vector[StatementId]]()
  private def reach(id: ElementId): Vector[StatementId] = reachOf.getOrElseUpdate(id, elements.reaching(id))

  private var current = opened(None, None)

  private val valuesFor = mutable.Map[Vector[StatementId], Attributes]()
  private def values(ids: Vector[StatementId]): Attributes = valuesFor.getOrElseUpdate(ids, writtenValues(source.valuesOf(ids)))

  private def opened(scope: Option[GroupId], outer: Option[Open]): Open =
    Open(outer, statementsOf(scope), outer.fold(Vector.empty)(_.nodes), outer.fold(Vector.empty)(_.edges), waitingIn(scope))

  private def statementsOf(scope: Option[GroupId]): Vector[StatementId] =
    source.statements.iterator.collect { case (id, s) if s.scope == scope => id }.toVector
  private def edgesOf(scope: Option[GroupId]): Vector[StatementId] = statementsOf(scope).filter(isEdge)
  private def waitingIn(scope: Option[GroupId]): Set[StatementId] =
    val edges = edgesOf(scope)
    if edges.isEmpty then Set.empty else edges.filterNot(e => ownArrows(scope).forall(a => reach(a.id).contains(e))).toSet

  private def isEdge(id: StatementId): Boolean = source.statements(id).target == DefaultTarget.Edge
  private def place(id: StatementId): StatementPlace = source.statements(id).place

  // ------------------------------------------------- the order of the elements

  /** The place of a node in the text. It is the `_gvid` of the node, or the place of the last statement that reaches the
    * node, if that is later. For a node that no edit moved, it is always the `_gvid`: a statement reaches only the nodes
    * after it. A moved node thus comes after the statements of its new scope, and these statements do not move.
    */
  def orderOf(node: NodeId, gvid: Double): Double =
    reach(node).foldLeft(gvid)((order, id) => order.max(place(id).node.fold(Double.MaxValue)(_.toDouble)))

  /** True when an edit put the node in its group and a `node` statement of a group reaches it. Then the first mention of
    * the node must be in the group, else the group gives no value to the node.
    *
    * A node that no edit moved keeps its place in the order of the nodes, because the order is an input of the layout. When
    * the order needs a name of the node before the group, the statement of the node has each value that is different.
    */
  def needsMentionInGroup(node: NodeId): Boolean =
    !source.nodes.get(node).exists(_.scopes == elements.scopesOf(node)) &&
      reach(node).exists(id => source.statements(id).scope.isDefined)

  /** The arrows of the scope `scope` in the order of the text. An `edge` statement that waits goes between two arrows: the
    * arrows that it reaches come after it. Then no arrow needs a value that stops it. A statement that a child group needs
    * comes before that group, thus it changes no order here.
    */
  def inOrder(scope: Option[GroupId], arrows: List[Arrow]): List[Arrow] =
    val edges = edgesOf(scope)
    val late  = edges.drop(edges.lastIndexWhere(reachedInside) + 1).filter(waitingIn(scope)).toSet
    if late.isEmpty then arrows.sortBy(_.seq) else arrows.sortBy(a => (reach(a.id).count(late), a.seq))

  // ------------------------------------------------- the events of the print

  /** The printer opened the group `id`. */
  def open(id: GroupId): Unit = current = opened(Some(id), Some(current))

  /** The printer closes the group. The statements that reach no element come last. */
  def close(): Unit =
    finish()
    current.outer.foreach(outer => current = outer)

  /** The text of the current scope ends. */
  def finish(): Unit = writeUpTo(_ => true)

  /** The next element is the group `id`, with the `_gvid` `order` (or `Double.MaxValue` for a new group). A new group comes
    * after its siblings, thus the statements that reach its elements come before it.
    */
  def beforeGroup(id: GroupId, order: Double): Unit =
    val isNew = order == Double.MaxValue
    writeUpTo: statement =>
      val inPlace = place(statement).group.exists(_ <= order)
      def reachesGroup = reachInGroup(id).contains(statement)
      if current.waiting(statement) then (inPlace || isNew) && reachesGroup
      else inPlace || (isNew && reachesGroup)

  /** The next text is the statement of the node `id`, or only its name. `order` comes from [[orderOf]].
    *
    * When the text already names the node, a new `node` statement does not reach it. Then only a statement at the top of
    * the scope comes before the node.
    */
  def beforeNode(id: NodeId, order: Double): Unit =
    val isFirstMention = !nodeReach.contains(id)
    writeUpTo: statement =>
      val at      = place(statement)
      val inPlace = at == StatementPlace.Top || (isFirstMention && at.node.exists(_ <= order))
      if isEdge(statement) then inPlace && !current.waiting(statement)
      else inPlace || (isFirstMention && reach(id).contains(statement))
    mention(id)

  /** The next text is a name of the node `id` that is not its statement: a reference of a rank subgraph. */
  def beforeReference(id: NodeId): Unit = beforeMentions(List(id))

  /** The next text is the arrow `arrow`. */
  def beforeArrow(arrow: Arrow): Unit =
    beforeMentions(List(arrow.source, arrow.target))
    writeUpTo(statement => reach(arrow.id).contains(statement))
    arrowReach(arrow.id) = current.edges

  private def beforeMentions(ids: List[NodeId]): Unit =
    val first = ids.filterNot(nodeReach.contains)
    if first.nonEmpty then writeUpTo(statement => !isEdge(statement) && first.exists(reach(_).contains(statement)))
    first.foreach(mention)

  private def mention(id: NodeId): Unit =
    if !nodeReach.contains(id) then nodeReach(id) = current.nodes

  /** Writes each `node` statement up to the last one that `isDue` accepts, and the same for the `edge` statements. Thus the
    * statements of one kind keep their order.
    */
  private def writeUpTo(isDue: StatementId => Boolean): Unit =
    if current.pending.nonEmpty then
      val (edges, nodes) = current.pending.partition(isEdge)
      def due(ids: Vector[StatementId]) = ids.take(ids.lastIndexWhere(isDue) + 1)
      val now = (due(nodes) ++ due(edges)).toSet
      current.pending.filter(now).foreach: id =>
        val statement = source.statements(id)
        if statement.values.values.nonEmpty then
          write(statement.target, statement.values.values.iterator.map((k, v) => k.value -> v).toList)
          written += id
          statement.target match
            case DefaultTarget.Node => current.nodes :+= id
            case DefaultTarget.Edge => current.edges :+= id
      current.pending = current.pending.filterNot(now)

  // The `edge` statements that reach an arrow of an inner scope.
  private lazy val reachedInside: Set[StatementId] =
    elements.arrows.keysIterator.flatMap(id => reach(id).filterNot(s => source.statements(s).scope == elements.scopesOf(id).lastOption)).toSet

  // The statements that reach the nodes and the arrows of a group, at each level.
  private lazy val reachInGroups: Map[GroupId, Set[StatementId]] =
    if source.statements.isEmpty then Map.empty
    else
      val all = elements.nodes.keysIterator ++ elements.arrows.keysIterator
      all.flatMap(id => elements.scopesOf(id).map(_ -> reach(id))).toVector.groupMapReduce(_._1)(_._2.toSet)(_ ++ _)
  private def reachInGroup(id: GroupId): Set[StatementId] = reachInGroups.getOrElse(id, Set.empty)

  // ------------------------------------------------- the values of an element

  /** The values that the statement of the node `id` needs: the values of `attrs` that are different from the defaults at the
    * first mention of the node, and then a value that stops each default that the node does not have.
    */
  def ownNodeValues(id: NodeId, attrs: List[(String, AttrValue)]): List[(String, AttrValue)] =
    val defaults = values(nodeReach.getOrElse(id, Vector.empty))
    if defaults.values.isEmpty then attrs
    else
      val isPlain  = !attrs.exists((k, _) => k == Notation.KindAttribute.value)
      val isFilled = attrs.exists((k, v) => k == Style.attrId.value && StyleSubAttributes.styleFillsNode(v.toString))
      // The load removes the fill color from a node with no fill and no `kind`. Thus nothing must stop this default.
      def isUnused(key: String, value: AttrValue) =
        key == FillColor.attrId.value && value.toString.isEmpty && isPlain && !isFilled
      difference(attrs, defaults, isNode = true).filterNot(isUnused)

  /** As [[ownNodeValues]], for an arrow. The ports are in `attrs`, as `tailport` and `headport`. */
  def ownArrowValues(id: ArrowId, attrs: List[(String, AttrValue)]): List[(String, AttrValue)] =
    difference(attrs, values(arrowReach.getOrElse(id, Vector.empty)), isNode = false)

  /** The statements of the new text, and the reach of each element in it. The numbers of the statements and their places
    * stay, because the elements keep their `_gvid`.
    */
  def result: SourceDefaults =
    if written.isEmpty then SourceDefaults.empty
    else
      def known[A <: ElementId](reached: mutable.Map[A, Vector[StatementId]]): Map[A, Reach] =
        reached.iterator.map((id, statements) => id -> Reach(elements.scopesOf(id), statements)).toMap
      SourceDefaults(source.statements.filter((id, _) => written(id)), known(nodeReach), known(arrowReach))
end ScopeDefaults

private object ScopeDefaults:

  private def difference(attrs: List[(String, AttrValue)], defaults: Attributes, isNode: Boolean): List[(String, AttrValue)] =
    if defaults.values.isEmpty then attrs
    else
      val byKey = attrs.toMap
      def isSame(key: String, value: AttrValue): Boolean =
        defaults.get(AttributeId(key)).exists(SourceDefaults.isSameValue(AttributeId(key), _, value))
      // An empty value of an element is the same as no value, but an empty label of a node is a label.
      def isValue(key: String, value: AttrValue): Boolean = value.toString.nonEmpty || (isNode && key == Label.attrId.value)
      val stops = defaults.values.iterator.map((k, v) => k.value -> v).toList.collect:
        case (key, default) if isValue(key, default) && !byKey.get(key).exists(isValue(key, _)) => key -> stopOf(key, isNode)
      val stopped = stops.map(_._1).toSet
      attrs.filterNot((k, v) => stopped(k) || isSame(k, v)) ++ stops

  /** The value that stops a default of the attribute `key` (G6). An empty label of a node is a label, thus the default
    * label of Graphviz stops a label. An empty `style` gives no style after a load. Thus an element with a `kind` keeps the
    * style of its look, which `solid` replaces.
    */
  private def stopOf(key: String, isNode: Boolean): AttrValue =
    if isNode && key == Label.attrId.value then AttrValue("\\N") else AttrValue("")
end ScopeDefaults
