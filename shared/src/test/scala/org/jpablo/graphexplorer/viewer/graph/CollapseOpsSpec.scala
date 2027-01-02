package org.jpablo.graphexplorer.viewer.graph

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.*
import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

/** Collapsing a group: one box, arrows re-pointed at it, nothing lost.
  *
  * The invariant behind every case here is that collapse is a VIEW: the graph
  * it runs on is never modified, so expanding is just "don't apply it".
  */
class CollapseOpsSpec extends ScalaCheckSuite:

  /** a → b → c, with b and c inside group `g`, plus an outside arrow c → d. */
  private def sample: ViewerGraph =
    val g = GroupId("g")
    ViewerGraph(
      ViewerGraphElements(
        nodes = scala.collection.immutable.VectorMap(
          NodeId("a") -> ViewerNode.nodeNoDefaults(NodeId("a")),
          NodeId("b") -> ViewerNode.nodeNoDefaults(NodeId("b")),
          NodeId("c") -> ViewerNode.nodeNoDefaults(NodeId("c")),
          NodeId("d") -> ViewerNode.nodeNoDefaults(NodeId("d"))
        ),
        arrows = Seq(
          Arrow(NodeId("a"), NodeId("b")),
          Arrow(NodeId("b"), NodeId("c")),
          Arrow(NodeId("c"), NodeId("d"))
        ).map(a => a.id -> a).toMap,
        groups = Map(g -> ViewerGroup.group(g, Attributes.of(Label -> "Backend"))),
        memberships = Map(NodeId("b") -> g, NodeId("c") -> g)
      )
    )

  private val g = GroupId("g")
  private val proxy = CollapseOps.proxyIdFor(g)

  test("the group and its members become one box"):
    val out = sample.collapseGroups(Set(g))
    assertEquals(out.groups.keySet, Set.empty[GroupId], "the cluster is gone")
    assert(!out.nodeIds.contains(NodeId("b")), "members are gone")
    assert(!out.nodeIds.contains(NodeId("c")))
    assert(out.nodeIds.contains(proxy), "the proxy stands in for them")
    assertEquals(out.nodeIds, Set(NodeId("a"), NodeId("d"), proxy))

  test("crossing arrows re-point at the box; internal ones disappear"):
    val out = sample.collapseGroups(Set(g))
    val ends = out.arrows.values.map(a => (a.source.value, a.target.value)).toSet
    assertEquals(ends, Set(("a", "g"), ("g", "d")), "a→box and box→d; b→c is internal")

  test("several members pointing at the same node merge into one arrow"):
    // b→d AND c→d: from outside the box they are the same edge.
    val withTwo = sample.modifyElements.using: e =>
      val extra = Arrow(NodeId("b"), NodeId("d"))
      e.copy(arrows = e.arrows + (extra.id -> extra))
    val out = withTwo.collapseGroups(Set(g))
    assertEquals(out.arrows.values.count(a => a.source == proxy && a.target == NodeId("d")), 1)

  /** A graph with the nodes of `arrows`, where the group `group` holds `members`. */
  private def graphOf(group: GroupId, members: Set[NodeId], arrows: Arrow*): ViewerGraph =
    ViewerGraph(
      ViewerGraphElements(
        nodes = scala.collection.immutable.VectorMap.from(
          (arrows.flatMap(_.endpoints) ++ members).distinct.map(id => id -> ViewerNode.nodeNoDefaults(id))
        ),
        arrows = arrows.map(a => a.id -> a).toMap,
        groups = Map(group -> ViewerGroup.group(group)),
        memberships = members.map(_ -> group).toMap
      )
    )

  private def arrow(source: String, target: String, seq: Int, label: String = ""): Arrow =
    Arrow(NodeId(source), NodeId(target), Attributes.of(Label -> label), seq = seq)

  test("parallel arrows that do not touch the group stay as they are"):
    val (first, second) = (arrow("b", "c", seq = 0, label = "1"), arrow("b", "c", seq = 1, label = "2"))
    val out             = graphOf(g, Set(NodeId("a")), first, second).collapseGroups(Set(g))
    assertEquals(out.arrows, Map(first.id -> first, second.id -> second))

  test("the arrows of a group merge also when a member has the id of the group"):
    // The box has the id of the member `g`, thus the collapse does not change the id of x→g.
    val graph = graphOf(g, Set(NodeId("g"), NodeId("b")), arrow("x", "g", seq = 0), arrow("x", "b", seq = 1))
    assertEquals(graph.collapseGroups(Set(g)).arrows.values.map(_.endpoints).toSeq, Seq(Seq(NodeId("x"), proxy)))

  test("the box wears the group's label, and folder marks it collapsed"):
    val out  = sample.collapseGroups(Set(g))
    val node = out.nodes(proxy)
    assertEquals(node.attributes.values(Label.attrId).toString, "Backend")
    assertEquals(node.attributes.values(Shape.attrId).toString, Shape.folder.toString)

  test("the box keeps the form of the group's label: a string or an HTML-like label"):
    for label <- List(AttrValue(AttrEq("Map<b> k", html = false)), AttrValue(AttrEq("hello", html = true))) do
      val graph = sample.modifyElements.using: e =>
        e.copy(groups = Map(g -> ViewerGroup.group(g, Attributes(Map(Label.attrId -> label)))))
      assertEquals(graph.collapseGroups(Set(g)).nodes(proxy).label, label)

  test("an unlabelled group falls back to its id, never an empty box"):
    val bare = sample.modifyElements.using(e => e.copy(groups = Map(g -> ViewerGroup.group(g))))
    val out  = bare.collapseGroups(Set(g))
    assertEquals(out.nodes(proxy).attributes.values(Label.attrId).toString, "g")

  test("the source graph is untouched — collapse is a view"):
    val before = sample
    val after  = before.collapseGroups(Set(g))
    assertEquals(before.nodeIds, Set(NodeId("a"), NodeId("b"), NodeId("c"), NodeId("d")))
    assertEquals(before.groups.keySet, Set(g))
    assert(after.nodeIds != before.nodeIds, "…and the view really did change")

  test("collapsing nothing changes nothing"):
    assertEquals(sample.collapseGroups(Set.empty).nodeIds, sample.nodeIds)
    // an id that no longer names a group is ignored, not crashed on
    assertEquals(sample.collapseGroups(Set(GroupId("ghost"))).nodeIds, sample.nodeIds)

  test("collapsedMemberCounts: every swallowed node counts, keyed by the proxy"):
    assertEquals(sample.collapsedMemberCounts(Set(g)), Map(proxy -> 2))
    assertEquals(sample.collapsedMemberCounts(Set(GroupId("ghost"))), Map.empty[NodeId, Int])

  test("collapsedMemberCounts: a nested collapsed group is swallowed by the outer box"):
    val h = GroupId("h")
    val nested = sample.modifyElements.using: e =>
      e.copy(
        groups = e.groups + (h -> ViewerGroup.group(h)),
        memberships = (e.memberships - NodeId("c")) + (NodeId("c") -> h) + (h -> g)
      )
    assertEquals(nested.collapsedMemberCounts(Set(g, h)), Map(proxy -> 2), "only the outermost box wears a badge")
    assertEquals(nested.collapsedMemberCounts(Set(h)), Map(CollapseOps.proxyIdFor(h) -> 1))

  test("collapsedMemberCounts: an empty group still gets an entry — the box exists"):
    val e = GroupId("empty")
    val withEmpty = sample.modifyElements.using(el => el.copy(groups = el.groups + (e -> ViewerGroup.group(e))))
    assertEquals(withEmpty.collapsedMemberCounts(Set(e)), Map(CollapseOps.proxyIdFor(e) -> 0))

  // ── proxyOrigins: the two spellings, carried by the graph ────────────────

  test("proxyOrigins names the boxes this graph drew — and only a collapsed view has any"):
    assertEquals(sample.proxyOrigins, Map.empty[NodeId, GroupId], "an uncollapsed graph draws no boxes")
    assertEquals(sample.collapseGroups(Set(g)).proxyOrigins, Map(proxy -> g))
    assertEquals(sample.collapseGroups(Set(GroupId("ghost"))).proxyOrigins, Map.empty[NodeId, GroupId])

  test("proxyOrigins skips a nested folded group — it draws no box of its own"):
    // The old reconstruct-from-a-Set helper answered from `collapsed` alone, so
    // it claimed a box for `h` that effectiveCollapsed never emitted.
    val h = GroupId("h")
    val nested = sample.modifyElements.using: e =>
      e.copy(
        groups = e.groups + (h -> ViewerGroup.group(h)),
        memberships = (e.memberships - NodeId("c")) + (NodeId("c") -> h) + (h -> g)
      )
    val out = nested.collapseGroups(Set(g, h))
    assertEquals(out.proxyOrigins, Map(proxy -> g), "only the outermost box exists")
    assertEquals(out.proxyOrigin(CollapseOps.proxyIdFor(h)), None)

  test("resolveProxies and renderedId are inverses over a folded group"):
    val out = sample.collapseGroups(Set(g))
    // canvas → model
    assertEquals(out.resolveProxies(ElementIds(Set(proxy))), ElementIds(Set(g: ElementId)))
    // model → canvas
    assertEquals(out.renderedId(g), proxy: ElementId)
    // and back again
    assertEquals(out.resolveProxies(ElementIds(Set(out.renderedId(g)))), ElementIds(Set(g: ElementId)))

  test("translation leaves everything that is not a box alone"):
    val out   = sample.collapseGroups(Set(g))
    val other = ElementIds(Set(NodeId("a"): ElementId, NodeId("d"), out.arrowIds.head))
    assertEquals(out.resolveProxies(other), other)
    assertEquals(out.renderedId(NodeId("a")), NodeId("a"): ElementId)
    // an uncollapsed graph is a no-op in both directions
    assertEquals(sample.resolveProxies(ElementIds(Set(proxy))), ElementIds(Set(proxy: ElementId)))
    assertEquals(sample.renderedId(g), g: ElementId)

  // ── collapsedView: the neighbor machinery's picture ──────────────────────

  test("collapse then hide an external neighbor — the box is expandable"):
    // g = {b, c}; hide d (outside). The box must advertise ONE concealed
    // successor — this is exactly the badge that used to be computed on the
    // full graph, where the proxy does not exist, and therefore never showed.
    val view = sample.collapsedView(Set(g), ElementIds.from(NodeId("d")))
    val counts = VisibilityRules.concealedCounts(view.graph, view.hidden)
    assertEquals(counts.get(proxy), Some((1, 0)))
    // and contraction FROM the box hides the crossing arrow's ORIGINAL id
    val (arrows, nodes) =
      VisibilityRules.contract(view.graph, ElementIds(), Set(proxy), VisibilityRules.Direction.Successors, recursive = false)
    assertEquals(nodes, Set(NodeId("d")))
    val cToD = sample.arrows.values.find(a => a.source == NodeId("c") && a.target == NodeId("d")).get
    assertEquals(view.originalArrows(arrows), Set(cToD.id))

  test("collapsedView: a rewritten arrow is hidden only when ALL its originals are"):
    // b→d and c→d both cross the border and merge into one box arrow.
    val extra = Arrow(NodeId("b"), NodeId("d"))
    val withTwo = sample.modifyElements.using(e => e.copy(arrows = e.arrows + (extra.id -> extra)))
    val cToD = withTwo.arrows.values.find(a => a.source == NodeId("c") && a.target == NodeId("d")).get
    val boxArrowId = withTwo
      .collapseGroups(Set(g))
      .arrows.values.find(a => a.source == proxy && a.target == NodeId("d")).get.id

    // one of the two hidden: the box arrow still stands (the other original shows)
    val half = withTwo.collapsedView(Set(g), ElementIds.from(extra.id))
    assert(!half.hidden.classify.arrows.contains(boxArrowId), "one visible original keeps the box arrow visible")
    // both hidden: the box arrow is concealed, and it stands for BOTH originals
    val full = withTwo.collapsedView(Set(g), ElementIds(Set[ElementId](extra.id, cToD.id)))
    assert(full.hidden.classify.arrows.contains(boxArrowId))
    assertEquals(full.originalArrows(Set(boxArrowId)), Set(extra.id, cToD.id))

  test("collapsedView: one hidden arrow of two parallel arrows outside the group hides only itself"):
    val (first, second) = (arrow("b", "c", seq = 0), arrow("b", "c", seq = 1))
    val view            = graphOf(g, Set(NodeId("a")), first, second).collapsedView(Set(g), ElementIds.from(first.id))
    assertEquals(view.graph.arrowIds -- view.hidden.classify.arrows, Set(second.id))
    for a <- Seq(first, second) do assertEquals(view.originalArrows(Set(a.id)), Set(a.id))

  test("collapsedView: an arrow outside the group with the ends of a box arrow is not one of its originals"):
    // The node `g` is not in the group `g`. Thus the box gets the id of a node that the group does not hold.
    val (outside, crossing) = (arrow("g", "c", seq = 0), arrow("a", "c", seq = 1))
    val view                = graphOf(g, Set(NodeId("a")), outside, crossing).collapsedView(Set(g), ElementIds.from(crossing.id))
    assertEquals(view.originalArrows(Set(outside.id)), Set(outside.id))
    val boxArrows = view.graph.arrowIds - outside.id
    assertEquals(view.originalArrows(boxArrows), Set(crossing.id))
    assertEquals(view.graph.arrowIds -- view.hidden.classify.arrows, Set(outside.id))

  test("collapsedView: a box arrow stands for the arrow of a member with the id of the group"):
    val (toMember, toH) = (arrow("x", "g", seq = 0), arrow("x", "h", seq = 1))
    val graph           = graphOf(g, Set(NodeId("g"), NodeId("h")), toMember, toH)
    assertEquals(graph.collapseGroups(Set(g)).arrowIds, Set(toMember.id), "precondition: the box arrow has the id of x→g")
    // The box arrow is hidden only when its two originals are hidden.
    for (hidden, isHidden) <- Seq(Set(toH.id) -> false, Set(toMember.id) -> false, Set(toH.id, toMember.id) -> true) do
      val view = graph.collapsedView(Set(g), ElementIds(hidden.toSet[ElementId]))
      assertEquals(view.originalArrows(view.graph.arrowIds), Set(toMember.id, toH.id))
      assertEquals(view.graph.arrowIds.subsetOf(view.hidden.classify.arrows), isHidden, hidden)

  /** Some arrows between the nodes of a small set, where `g` is also the id of the group. Two arrows can have the same
    * ends. The `seq` is unique in the graph, as in a DOT load, or for each pair of ends, as in a Mermaid load.
    */
  private def genGrouped: Gen[ViewerGraph] =
    val names = Vector("a", "b", "c", "g")
    for
      members <- Gen.someOf(names)
      ends    <- Gen.choose(0, 8).flatMap(Gen.listOfN(_, Gen.zip(Gen.oneOf(names), Gen.oneOf(names))))
      byPair  <- Gen.oneOf(true, false)
    yield
      val arrows = ends.zipWithIndex.map { case ((s, t), i) =>
        arrow(s, t, seq = if byPair then ends.take(i).count(_ == (s, t)) + 1 else i, label = i.toString)
      }
      graphOf(g, members.map(NodeId(_)).toSet, arrows*)

  property("a collapse merges the arrows of the box, and it changes no other arrow"):
    forAll(genGrouped, Gen.listOfN(8, Gen.oneOf(true, false))): (graph, flags) =>
      val hidden             = graph.arrowIds.zip(flags).collect { case (id, true) => id }.toSet
      val members            = graph.memberships.keySet.flatMap(_.asNodeId).toSet
      val (touching, others) = graph.arrows.values.toSet.partition(_.endpoints.exists(members.contains))
      // The arrows of the box, each group of them by its ends in the view
      def drawn(id: NodeId) = if members.contains(id) then proxy else id
      val expected = touching.filterNot(_.endpoints.forall(members.contains))
        .groupBy(a => (drawn(a.source), drawn(a.target))).view.mapValues(_.map(_.id)).toMap

      val view      = graph.collapsedView(Set(g), ElementIds(hidden.toSet[ElementId]))
      val boxArrows = view.graph.arrows.values.filterNot(others.contains).toVector
      assertEquals(others -- view.graph.arrows.values, Set.empty[Arrow], "a changed arrow")
      assertEquals(boxArrows.map(a => (a.source, a.target) -> view.originalArrows(Set(a.id))).toMap, expected)
      assertEquals(boxArrows.size, expected.size)
      for a <- others do assertEquals(view.originalArrows(Set(a.id)), Set(a.id))
      // An arrow of the view is hidden only when all its originals are hidden
      for id <- view.graph.arrowIds do
        assertEquals(view.hidden.classify.arrows.contains(id), view.originalArrows(Set(id)).subsetOf(hidden), id)
      true

  test("collapsedView: a group hidden as a GroupId re-spells as its proxy"):
    val view = sample.collapsedView(Set(g), ElementIds.from(g))
    assert(view.hidden.nodeIds.contains(proxy), "the box counts as hidden")

  test("an inner collapsed group is swallowed by the outer one"):
    val outer = GroupId("outer")
    val nested = sample.modifyElements.using: e =>
      e.copy(
        groups = e.groups + (outer -> ViewerGroup.group(outer, Attributes.of(Label -> "Outer"))),
        memberships = e.memberships + (g -> outer) + (NodeId("a") -> outer)
      )
    // both collapsed: only the OUTER box survives, and it holds everything
    assertEquals(nested.effectiveCollapsed(Set(outer, g)), Set(outer), "inner is redundant")
    val out = nested.collapseGroups(Set(outer, g))
    assertEquals(out.nodeIds, Set(NodeId("d"), CollapseOps.proxyIdFor(outer)))
    val ends = out.arrows.values.map(a => (a.source.value, a.target.value)).toSet
    assertEquals(ends, Set(("outer", "d")))

  test("effectiveCollapsed stops at a cycle in the memberships above a collapsed group"):
    // `g` is in `p`, and `p` and `q` hold each other. No group above `g` is collapsed.
    val (p, q) = (GroupId("p"), GroupId("q"))
    val cyclic = sample.modifyElements.using: e =>
      e.copy(
        groups = e.groups + (p -> ViewerGroup.group(p)) + (q -> ViewerGroup.group(q)),
        memberships = e.memberships + (g -> p) + (p -> q) + (q -> p)
      )
    assertEquals(cyclic.effectiveCollapsed(Set(g)), Set(g))
    // A group on the cycle is its own ancestor, thus it is not outermost
    assertEquals(cyclic.effectiveCollapsed(Set(p)), Set.empty[GroupId])

  test("a port on a rewritten end is dropped — the box has no such field"):
    val ported = sample.modifyElements.using: e =>
      val a = Arrow(NodeId("a"), NodeId("c"), targetPort = Some("f1"))
      e.copy(arrows = e.arrows + (a.id -> a))
    val out = ported.collapseGroups(Set(g))
    val toBox = out.arrows.values.filter(_.target == proxy)
    assert(toBox.nonEmpty)
    assert(toBox.forall(_.targetPort.isEmpty), "a field of a hidden member cannot be an endpoint")

  test("the box inherits its group's place in a parent group"):
    val outer = GroupId("outer")
    val nested = sample.modifyElements.using: e =>
      e.copy(
        groups = e.groups + (outer -> ViewerGroup.group(outer)),
        memberships = e.memberships + (g -> outer)
      )
    val out = nested.collapseGroups(Set(g))
    assertEquals(out.membership(proxy), Some(outer), "collapsing g must not move it out of outer")
    assert(out.groups.contains(outer), "the parent group survives")

  test("toVisibleGraph composes hiding and collapsing"):
    val hidden = ElementIds.from(NodeId("a"))
    val out    = sample.toVisibleGraph(hidden, Set(g))
    assert(!out.nodeIds.contains(NodeId("a")), "hidden stays hidden")
    assert(out.nodeIds.contains(proxy), "and the group still collapses")
    val ends = out.arrows.values.map(a => (a.source.value, a.target.value)).toSet
    assertEquals(ends, Set(("g", "d")), "a→b went with a; box→d remains")
