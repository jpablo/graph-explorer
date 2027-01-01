package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.graph.{NodeStack, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*
import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

/** An edit that gives an arrow a new end, a new port or a new number does not remove a different arrow.
  *
  * The id of an arrow is its two ends, its two ports and its `seq`. A load of a DOT text gives each arrow a `seq` that is
  * unique in the graph. A new arrow, and each arrow of a Mermaid text, has a `seq` that is unique only for its two ends.
  * Thus the new id of an edited arrow can be the id of a different arrow. The map of the arrows holds only one arrow for
  * each id.
  *
  * The laws, for an edit from `before` to `after`:
  *   - `after` has each arrow of `before`, with its group, and the new arrows of the edit.
  *   - An arrow that the edit does not name keeps its id.
  *   - A moved arrow keeps its `seq` when the new id is free.
  *   - The load of the printed text has the same arrows.
  *
  * The `label` of an arrow is its name in these tests: no edit changes it, and a load keeps it.
  */
class EditKeepsArrowsSpec extends ScalaCheckSuite:
  import EditKeepsArrowsSpec.*

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(400)

  private def assertKeepsArrows(before: ViewerGraph, after: ViewerGraph, added: Vector[String] = Vector.empty)(using munit.Location): Unit =
    assertEquals(labels(after), (labels(before) ++ added).sorted, s"the ids: ${ids(before)} -> ${ids(after)}")
    assertEquals(labels(reloaded(after)), labels(after), DiagramText.render(after))

  // ------------------------------------------------- a move of an end

  test("a move of the tail to the ends of a new arrow keeps the two arrows"):
    val (g, _) = parse("digraph G { x -> y [label=1]; a -> c [label=2]; b }").addArrow(b, c)
    assertEquals(ids(g), Vector("a->c/1", "b->c/1", "x->y/0"), "precondition: the numbers of the arrows")
    val (moved, newId) = g.moveArrowEndpoint(ArrowId("a->c/1"), ArrowEndpointId.SourceId(b))
    assertKeepsArrows(g, moved)
    assertEquals(moved.arrows.get(newId).flatMap(labelOf), Some("2"), "the new id is the id of the moved arrow")
    assertEquals(moved.arrows.get(ArrowId("b->c/1")), g.arrows.get(ArrowId("b->c/1")), "the other arrow does not change")

  test("a move of the head to the ends of a new arrow keeps the two arrows"):
    val (g, _) = parse("digraph G { x -> y [label=1]; c -> a [label=2]; b }").addArrow(c, b)
    assertKeepsArrows(g, g.moveArrowEndpoint(ArrowId("c->a/1"), ArrowEndpointId.TargetId(b))._1)

  test("a move keeps the number of the arrow when the new id is free"):
    val g              = parse("digraph G { x -> y; a -> c; b -> c }")
    val (moved, newId) = g.moveArrowEndpoint(ArrowId("a->c/1"), ArrowEndpointId.SourceId(b))
    assertEquals(newId, ArrowId("b->c/1"))
    assertEquals(ids(moved), Vector("b->c/1", "b->c/2", "x->y/0"))

  test("a move to an id that is not free takes the next free number"):
    val start = parse("digraph G { x -> y; a -> c; b }")
    val g     = (1 to 3).foldLeft(start)((g, _) => g.addArrow(b, c)._1)
    val newId = g.moveArrowEndpoint(ArrowId("a->c/1"), ArrowEndpointId.SourceId(b))._2
    assertEquals(newId, ArrowId("b->c/4"))

  test("a move between arrows with numbers for each pair of nodes, as in a Mermaid diagram, keeps the two arrows"):
    val g = numberedByPair(parse("digraph G { a -> c [label=1]; b -> c [label=2] }"))
    assertEquals(ids(g), Vector("a->c/1", "b->c/1"), "precondition: the numbers of the arrows")
    assertKeepsArrows(g, g.moveArrowEndpoint(ArrowId("a->c/1"), ArrowEndpointId.SourceId(b))._1)

  test("a move of an end to the same place keeps the arrow"):
    val g              = parse("digraph G { a -> b [label=1] }")
    val (moved, newId) = g.moveArrowEndpoint(ArrowId("a->b/0"), ArrowEndpointId.TargetId(b))
    assertEquals(moved.arrows, g.arrows)
    assertEquals(newId, ArrowId("a->b/0"))

  // The toolbar writes the port in the attribute `headport`, and the structural port stays in the id. Thus the drawn end
  // is at `s`, and a move to `n` gives the id that the arrow has now.
  test("a move of an end back to its port in the text keeps the arrow"):
    val g     = parse("digraph G { a -> b:n [label=1] }")
    val id    = g.arrows.keys.head
    val south = g.updateAttributes(ElementIds.from(id), AttributeUpdates(Map(AttributeId("headport") -> AttrStatus.Single(AttrValue("s")))))
    val moved = south.moveArrowEndpoint(id, ArrowEndpointId.TargetId(b), Some("n"))._1
    assertKeepsArrows(south, moved)
    assertEquals(moved.arrows.values.map(_.drawnTargetPort).toVector, Vector(Some("n")))

  test("a moved arrow and the arrow with its new ends keep their groups"):
    val (g, added) = parse("digraph G { x -> y; subgraph cluster_g { a -> c [label=1] } b }").addArrow(b, c)
    assertEquals(added.id, ArrowId("b->c/1"), "precondition: the id of the new arrow")
    assertEquals(facts(g.moveArrowEndpoint(ArrowId("a->c/1"), ArrowEndpointId.SourceId(b))._1), facts(g))

  // ------------------------------------------------- a node id with the text of a port

  // The id of the arrow from the node `"r:p"` has the same text as the id of an arrow from the cell `p` of `r`.
  test("a new arrow from a cell keeps the arrow from a node with the same text in its id"):
    val g = parse("""digraph G { x -> y [label=1]; "r:p" -> c [label=2]; r [shape=record, label="<p> P|<q> Q"] }""")
    assertEquals(g.arrows.get(ArrowId("r:p->c/1")).map(_.source), Some(NodeId("r:p")), "precondition: the number of the arrow")
    assertKeepsArrows(g, g.addArrow(r, c, sourcePort = Some("p"))._1, added = Vector(""))

  // ------------------------------------------------- the edits of a record and of a table

  /** The arrows `r -> c` and `r:p -> c` with the same number. Each edit in `merges` gives them the same ends and ports. */
  private def twoPorts(): ViewerGraph =
    val (g, _) = parse("""digraph G { x -> y [label=1]; a -> c [label=2]; r [shape=record, label="<p> P|<q> Q"]; z }""").addArrow(r, c)
    val moved  = g.moveArrowEndpoint(ArrowId("a->c/1"), ArrowEndpointId.SourceId(r), Some("p"))._1
    assertEquals(ids(moved), Vector("r->c/1", "r:p->c/1", "x->y/0"), "precondition: the numbers of the arrows")
    moved

  for
    (edit, change) <- List[(String, ViewerGraph => ViewerGraph)](
      "a combine into a record" -> (_.combineIntoRecord(Set(r, NodeId("z")))),
      "a combine into a table"  -> (_.combineIntoTable(Vector(r, NodeId("z")), vertical = true)),
      "a split of a record"     -> (_.splitRecordNode(r)),
      "a removal of a port"     -> (_.renamePort(r, "p", None))
    )
  do
    test(s"$edit that gives two arrows the same ends and the same number keeps the two arrows"):
      val g     = twoPorts()
      val after = change(g)
      assertNotEquals(after, g, "precondition: the edit changes the graph")
      assertKeepsArrows(g, after)

  test("a split of a table that gives two arrows the same ends and the same number keeps the two arrows"):
    val table = twoPorts().combineIntoTable(Vector(NodeId("z"), a), vertical = true)
    val t     = (table.nodeIds -- Set("x", "y", "c", "r").map(NodeId(_))).head
    val g     = List(None, Some("z")).foldLeft(table): (g, port) =>
      val (next, added) = g.addArrow(r, c)
      next.moveArrowEndpoint(added.id, ArrowEndpointId.SourceId(t), port)._1
    assert(g.canSplitTable(t), "precondition: the node is a table")
    assertKeepsArrows(g, g.splitTableNode(t))

  test("a removal of a port keeps the id of the arrow that had no port"):
    val g     = twoPorts()
    val after = g.renamePort(r, "p", None)
    assertEquals(after.arrows.get(ArrowId("r->c/1")), g.arrows.get(ArrowId("r->c/1")))

  // ------------------------------------------------- each sequence of edits

  property("no sequence of edits removes an arrow"):
    forAll(genGraph, Gen.choose(1, 12).flatMap(Gen.listOfN(_, genEdit))): (start, edits) =>
      val _ = edits.foldLeft(start): (before, edit) =>
        val Step(after, named, added) = applied(edit, before)
        val clue                      = s"$edit: ${ids(before)} -> ${ids(after)}"
        assertEquals(labels(after), (labels(before) ++ added).sorted, clue)
        // A load puts an arrow of the root graph in the cluster that holds its two ends, as Graphviz does.
        if edit != Edit.Reload then assertEquals(facts(after), (facts(before) ++ added.map(_ -> None)).sortBy(_.toString), clue)
        assertEquals((before.arrows.keySet -- named -- after.arrows.keySet).toSet, Set.empty[ArrowId], s"a lost id, $clue")
        assertEquals(after.elements.arrowMemberships.keySet.toSet -- after.arrows.keySet, Set.empty[ArrowId], s"an old id, $clue")
        assertEquals(after.arrows.filterNot((id, arrow) => arrow.id == id), Map.empty[ArrowId, Arrow], clue)
        assertViews(after, clue)
        after
      true

  property("the load of the text after a sequence of edits has each arrow"):
    forAll(genGraph, Gen.choose(1, 12).flatMap(Gen.listOfN(_, genEdit))): (start, edits) =>
      val end = edits.foldLeft(start)((g, edit) => applied(edit, g).after)
      assertEquals(labels(reloaded(end)), labels(end), s"$edits\n${DiagramText.render(end)}")
      true

  property("a moved arrow keeps its number when the new id is free"):
    forAll(genGraph, Gen.listOfN(4, genEdit), genMove): (start, edits, move) =>
      val g = edits.foldLeft(start)((g, edit) => applied(edit, g).after)
      for
        arrow <- pick(sortedArrows(g), move.arrow)
        end   <- pick(g.nodeIds.toVector.sortBy(_.value), move.node)
      do
        val (moved, newId) = g.moveArrowEndpoint(arrow.id, endpoint(move, end), move.port)
        val wanted         = moved.arrows(newId).copy(seq = arrow.seq).id
        val isFree         = wanted == arrow.id || !g.arrows.contains(wanted)
        if isFree then assertEquals(newId, wanted, s"$move: ${ids(g)}")
        else assert(moved.arrows(newId).seq > arrow.seq, s"$move: ${ids(g)}")
      true

  // ------------------------------------------------- the views

  // The collapse gives the arrows `"r:p" -> c` and `r:p -> d` the same id text, and they are not the same arrow.
  test("the view of a collapsed group keeps two arrows that get the same id text"):
    val g = parse("""digraph G { x -> y; "r:p" -> c; r [shape=record, label="<p> P"]; subgraph cluster_k { c; d } }""")
      .addArrow(r, NodeId("d"), sourcePort = Some("p"))._1
    assertEquals(ids(g), Vector("r:p->c/1", "r:p->d/1", "x->y/0"), "precondition: the numbers of the arrows")
    val k = GroupId("k")
    assertEquals(endsOf(g.collapseGroups(Set(k))).map(_._1), Vector("r", "r:p", "x"))
    // A hidden arrow of the full graph hides only its own arrow of the view.
    val view = g.collapsedView(Set(k), hidden = ElementIds.from(ArrowId("r:p->c/1")))
    assertEquals(view.graph.arrows.removedAll(view.hidden.classify.arrows).values.map(_.source).toSet, Set(r, NodeId("x")))

  /** A view of a collapsed group and a view of a stack draw an arrow for each pair of ends that the view has. */
  private def assertViews(g: ViewerGraph, clue: String)(using munit.Location): Unit =
    for group <- g.groupIds do
      val inside = g.getAllChildren(Set(group)).collect { case n: NodeId => n }.toSet
      val view   = g.collapseGroups(Set(group))
      assertEquals(endsOf(view).distinct, viewEnds(g, inside, NodeId(group.value)), s"the group $group, $clue")
    val members = g.nodeIds.toVector.sortBy(_.value).take(2).toSet
    val stack   = NodeStack(NodeId("the stack"), base = c, members, arrows = Set.empty, Attributes.empty)
    assertEquals(endsOf(g.withStacks(Seq(stack))).distinct, viewEnds(g, members, stack.id), s"the stack, $clue")

object EditKeepsArrowsSpec:

  private val a = NodeId("a")
  private val b = NodeId("b")
  private val c = NodeId("c")
  private val r = NodeId("r")

  def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => throw AssertionError(s"$e\n$text"), identity)

  def reloaded(graph: ViewerGraph): ViewerGraph = parse(DiagramText.render(graph))

  def ids(graph: ViewerGraph): Vector[String] = graph.arrows.keys.map(_.value).toVector.sorted

  def labelOf(arrow: Arrow): Option[String] = arrow.attributes.get(AttributeId("label")).map(_.toString)

  /** The label of each arrow. An arrow with no label gives the empty text. */
  def labels(graph: ViewerGraph): Vector[String] = graph.arrows.values.map(labelOf(_).getOrElse("")).toVector.sorted

  /** The label and the group of each arrow. */
  def facts(graph: ViewerGraph): Vector[(String, Option[GroupId])] =
    graph.arrows.values
      .map(arrow => labelOf(arrow).getOrElse("") -> graph.elements.arrowMemberships.get(arrow.id))
      .toVector
      .sortBy(_.toString)

  def sortedArrows(graph: ViewerGraph): Vector[Arrow] = graph.arrows.values.toVector.sortBy(_.id.value)

  /** The graph with the arrow numbers of a Mermaid load: a count for each pair of nodes, from 1. */
  def numberedByPair(graph: ViewerGraph): ViewerGraph =
    val arrows = graph.arrows.values.toVector.sortBy(_.seq)
      .groupBy(arrow => (arrow.source, arrow.target))
      .values
      .flatMap(_.zipWithIndex.map((arrow, i) => arrow -> arrow.copy(seq = i + 1)))
      .toVector
    val newIds = arrows.map((old, next) => old.id -> next.id).toMap
    graph.copy(elements = graph.elements.copy(
      arrows = arrows.map((_, next) => next.id -> next).toMap,
      arrowMemberships = graph.elements.arrowMemberships.map((id, group) => newIds(id) -> group)
    ))

  // ------------------------------------------------- the ends in a view

  type Ends = (String, String, Option[String], Option[String])

  def endsOf(graph: ViewerGraph): Vector[Ends] =
    graph.arrows.values.map(x => (x.source.value, x.target.value, x.sourcePort, x.targetPort)).toVector.sortBy(_.toString)

  /** The ends that a view draws when the node `standIn` draws the nodes `inside`. */
  def viewEnds(graph: ViewerGraph, inside: Set[NodeId], standIn: NodeId): Vector[Ends] =
    graph.arrows.values.toVector
      .filterNot(x => inside(x.source) && inside(x.target))
      .map: x =>
        def node(id: NodeId)                         = (if inside(id) then standIn else id).value
        def port(id: NodeId, value: Option[String]) = if inside(id) then None else value
        (node(x.source), node(x.target), port(x.source, x.sourcePort), port(x.target, x.targetPort))
      .distinct
      .sortBy(_.toString)

  // ------------------------------------------------- the edits

  /** An edit. Each number picks an element of the graph, modulo the count of the elements. */
  enum Edit derives CanEqual:
    case Add(source: Int, target: Int, port: Option[String])
    case Copy(arrow: Int)
    case Reverse(arrows: List[Int])
    case Move(arrow: Int, isSource: Boolean, node: Int, port: Option[String])
    case CombineRecord(first: Int, second: Int)
    case CombineTable(first: Int, second: Int)
    case Split(node: Int)
    case RenamePort(node: Int, from: String, to: Option[String])
    case Reload

  /** The result of an edit: the graph, the arrows that the edit can change, and the labels of the new arrows. */
  final case class Step(after: ViewerGraph, named: Set[ArrowId], added: Vector[String] = Vector.empty)

  def pick[A](all: Vector[A], n: Int): Option[A] = Option.when(all.nonEmpty)(all(n % all.size))

  def endpoint(move: Edit.Move, node: NodeId): ArrowEndpointId =
    if move.isSource then ArrowEndpointId.SourceId(node) else ArrowEndpointId.TargetId(node)

  def applied(edit: Edit, g: ViewerGraph): Step =
    val arrows          = sortedArrows(g)
    val nodes           = g.nodeIds.toVector.sortBy(_.value)
    def node(n: Int)    = pick(nodes, n)
    def at(ids: NodeId*) = arrows.filter(_.endpoints.exists(ids.contains)).map(_.id).toSet
    val step: Option[Step] = edit match
      case Edit.Add(s, t, port) =>
        for source <- node(s); target <- node(t) yield Step(g.addArrow(source, target, port)._1, Set.empty, Vector(""))
      case Edit.Copy(n) =>
        pick(arrows, n).map(x => Step(g.duplicateSelection(IdsByKind(arrows = Set(x.id)))._1, Set.empty, Vector(labelOf(x).getOrElse(""))))
      case Edit.Reverse(ns) =>
        val ids = ns.flatMap(pick(arrows, _)).map(_.id).toSet
        Some(Step(g.reverseArrows(ElementIds(ids.toSet[ElementId])), ids))
      case move: Edit.Move =>
        for x <- pick(arrows, move.arrow); end <- node(move.node)
        yield Step(g.moveArrowEndpoint(x.id, endpoint(move, end), move.port)._1, Set(x.id))
      case Edit.CombineRecord(n, m) =>
        for one <- node(n); two <- node(m) yield Step(g.combineIntoRecord(Set(one, two)), at(one, two))
      case Edit.CombineTable(n, m) =>
        for one <- node(n); two <- node(m) yield Step(g.combineIntoTable(Vector(one, two), vertical = true), at(one, two))
      case Edit.Split(n) =>
        pick(nodes.filter(id => g.canSplitTable(id) || g.canSplitRecord(id)), n).map: id =>
          Step(if g.canSplitTable(id) then g.splitTableNode(id) else g.splitRecordNode(id), at(id))
      case Edit.RenamePort(n, from, to) =>
        node(n).map(id => Step(g.renamePort(id, from, to), at(id)))
      case Edit.Reload => Some(Step(reloaded(g), g.arrows.keySet.toSet))
    step.getOrElse(Step(g, Set.empty))

  private val genIndex = Gen.choose(0, 40)
  private val genPort  = Gen.oneOf(None, None, Some("p"), Some("q"), Some("f0"), Some("n"), Some("p:s"))

  val genMove: Gen[Edit.Move] =
    for arrow <- genIndex; isSource <- Gen.oneOf(true, false); node <- genIndex; port <- genPort
    yield Edit.Move(arrow, isSource, node, port)

  val genEdit: Gen[Edit] = Gen.frequency(
    3 -> (for s <- genIndex; t <- genIndex; port <- genPort yield Edit.Add(s, t, port)),
    2 -> genIndex.map(Edit.Copy(_)),
    2 -> Gen.choose(1, 3).flatMap(Gen.listOfN(_, genIndex)).map(Edit.Reverse(_)),
    6 -> genMove,
    1 -> (for n <- genIndex; m <- genIndex yield Edit.CombineRecord(n, m)),
    1 -> (for n <- genIndex; m <- genIndex yield Edit.CombineTable(n, m)),
    2 -> genIndex.map(Edit.Split(_)),
    2 -> (
      for n <- genIndex; from <- Gen.oneOf("p", "q", "f0"); to <- Gen.oneOf(None, Some("p"), Some("q"))
      yield Edit.RenamePort(n, from, to)
    ),
    1 -> Gen.const(Edit.Reload)
  )

  private val genNode = Gen.oneOf("a", "b", "c", "d", "r", "r:p", "r:q", "\"r:p\"")

  /** A graph with some arrows, a record, a cluster, and a node with the text `r:p` as its id. The arrows have the numbers
    * of a DOT load or of a Mermaid load. No edit gives the id of the cluster, `group`, to a new node.
    */
  val genGraph: Gen[ViewerGraph] =
    for
      count    <- Gen.choose(0, 7)
      pairs    <- Gen.listOfN(count, Gen.zip(genNode, genNode, Gen.oneOf(true, false)))
      directed <- Gen.frequency(4 -> true, 1 -> false)
      byPair   <- Gen.oneOf(true, false)
    yield
      val (kind, op) = if directed then ("digraph", "->") else ("graph", "--")
      val statements = pairs.zipWithIndex.map { case ((s, t, inside), i) => inside -> s"""$s $op $t [label="$i"]""" }
      val (in, out)  = statements.partition(_._1)
      val graph = parse(
        s"""$kind G { ${out.map(_._2).mkString("; ")}
           |  subgraph cluster_group { a; b; ${in.map(_._2).mkString("; ")} }
           |  c; d; "r:p"; r [shape=record, label="<p> P|<q> Q"]
           |}""".stripMargin
      )
      if byPair then numberedByPair(graph) else graph
