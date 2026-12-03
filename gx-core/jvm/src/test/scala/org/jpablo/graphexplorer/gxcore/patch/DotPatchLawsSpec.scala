package org.jpablo.graphexplorer.gxcore.patch

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, RGraph, RSubgraph}
import org.jpablo.graphexplorer.gxcore.command.{DiagramText, SourceCommand, SourceCommands}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.{
  ArrowId,
  AttrStatus,
  AttributeId,
  AttributeUpdates,
  Attributes,
  ElementId,
  GroupId,
  NodeId
}
import org.scalacheck.{Gen, Prop}

import java.nio.file.{Files, Path, Paths}
import scala.collection.immutable.VectorMap
import scala.jdk.CollectionConverters.*

/** The laws of the design (B.2) for the patches of the planner, on the files of the Graphviz corpus.
  *
  *   - L1 (agreement): the parse of the patched text agrees with the model edit.
  *   - L2 (no change): an edit that changes no value gives the same bytes.
  *   - L3 (locality): the text outside the spans of the patch keeps the same bytes.
  *   - L4 (meaning): the effective values of each element that the edit does not name stay the same. The check reads
  *     the two texts with the resolver of the port (`AttrResolver`), not with the planner. Decision M.15: an edit of a
  *     graph value of a scope also gets to the subgraphs in the scope that inherit the value, as in Graphviz.
  *   - L5 (undo): the inverse patch gives back the same bytes.
  *
  * A fallback is not a failure: the caller then prints the whole text, as today. The sweep counts the patches and the
  * fallbacks, and prints the count by reason.
  */
class DotPatchLawsSpec extends ScalaCheckSuite:

  override val munitTimeout = scala.concurrent.duration.Duration(600, "s")

  override def scalaCheckTestParameters =
    super.scalaCheckTestParameters.withMinSuccessfulTests(400).withWorkers(1)

  private val corpus: Path =
    val here = Paths.get("").toAbsolutePath.resolve("graphviz/corpus")
    if Files.isDirectory(here) then here
    else Paths.get("").toAbsolutePath.getParent.getParent.resolve("graphviz/corpus")

  /** Each corpus file that the gx parse reads, with its text and its model. */
  private lazy val files: Vector[(String, String, ViewerGraph)] =
    Files.list(corpus).iterator().asScala.toVector
      .filter(_.getFileName.toString.endsWith(".dot"))
      .sortBy(_.getFileName.toString)
      .flatMap: p =>
        val text = Files.readString(p)
        DiagramText.parse(text).toOption.map(g => (p.getFileName.toString, text, g))

  // ------------------------------------------------------------- edits

  /** The thing that an edit names: one element, or the diagram (`gx set --diagram`). */
  private enum On derives CanEqual:
    case Element(id: ElementId)
    case Diagram

    def show: String = this match
      case Element(id) => id.toSvg
      case Diagram     => "diagram"

    def kind: String = this match
      case Element(_: NodeId)  => "node"
      case Element(_: ArrowId) => "arrow"
      case Element(_: GroupId) => "group"
      case Diagram             => "diagram"

  /** One edit of the sweep. `value` is None for a remove. */
  private final case class Edit(on: On, key: String, value: Option[String], label: String):
    /** The edited model: `SourceCommands` for an element, the lens of `gx set --diagram` for the diagram. */
    def run(graph: ViewerGraph): Option[ViewerGraph] = on match
      case On.Element(id) =>
        val command = value.fold(SourceCommand.RemoveAttribute(Set(id), key))(SourceCommand.SetAttribute(Set(id), key, _))
        scala.util.Try(SourceCommands.run(graph, command).toOption.flatMap(_.updatedGraph)).toOption.flatten
      case On.Diagram =>
        val status = value.fold(AttrStatus.Missing)(v => AttrStatus.Single(AttrValue(v)))
        val updates = AttributeUpdates(VectorMap(AttributeId(key) -> status))
        scala.util.Try(AttributesOps.diagramAttributesUpdates.update(graph, updates)).toOption

    /** The plan of the edit, as `gx set` makes it. */
    def plan(text: String, graph: ViewerGraph): Either[Fallback, Planned] = on match
      case On.Element(id) =>
        val command = value.fold(SourceCommand.RemoveAttribute(Set(id), key))(SourceCommand.SetAttribute(Set(id), key, _))
        DotPatches.planCommands(text, graph, Seq(command), DiagramText.parse)
      case On.Diagram =>
        run(graph).fold(Left(Fallback.ModelError("the lens gave no graph")))(DotPatches.plan(text, graph, _, DiagramText.parse))

  private def attributesOf(graph: ViewerGraph, on: On): Option[Attributes] = on match
    case On.Element(id) => scala.util.Try(graph.getAttributesById(id)).toOption
    case On.Diagram     => Some(graph.elements.graphAttributes)

  private def ownKeys(graph: ViewerGraph, on: On): Vector[String] =
    attributesOf(graph, on).toVector.flatMap(_.values.keys.map(_.value))
      .filterNot(k => k.startsWith("_") || k == "name" || k == "cluster")
      .filterNot(_.endsWith("style")) // the sub-attributes of style: `fillstyle` and the others
      .sorted

  private def editsOf(graph: ViewerGraph, on: On): Vector[Edit] =
    val set = (k: String, v: String) => Edit(on, k, Some(v), s"set $k")
    val sets = on match
      case On.Element(_: NodeId)  => Vector(set("color", "red"), set("label", "patched label"), set("style", "dashed"), set("fillcolor", "yellow"))
      case On.Element(_: ArrowId) => Vector(set("color", "red"), set("label", "patched label"), set("style", "dashed"))
      case On.Element(_)          => Vector(set("color", "red"), set("label", "patched label"), set("style", "filled"))
      case On.Diagram             => Vector(set("rankdir", "TB"), set("label", "patched label"), set("bgcolor", "yellow"))
    val keys    = ownKeys(graph, on)
    val removes = keys.take(2).map(k => Edit(on, k, None, "remove"))
    val same = keys.headOption.toVector.flatMap: k =>
      attributesOf(graph, on).flatMap(_.values.collectFirst { case (a, v) if a.value == k => v.toString })
        .map(v => Edit(on, k, Some(v), "set the same value"))
    sets ++ removes ++ same

  /** Some elements of each kind: the first two and the last one. */
  private def sample[A](xs: Vector[A]): Vector[A] = (xs.take(2) ++ xs.takeRight(1)).distinct

  private def targetsOf(graph: ViewerGraph): Vector[On] =
    (sample(graph.nodes.keys.toVector) ++
      sample(graph.arrows.values.toVector.sortBy(_.seq).map(_.id)) ++
      sample(graph.elements.groups.keys.toVector.sortBy(_.value))).map(On.Element(_)) :+ On.Diagram

  // -------------------------------------------------------------- laws

  private def parse(text: String): ViewerGraph = DiagramText.parse(text).fold(e => fail(e), identity)

  private def resolve(text: String): RGraph =
    AttrResolver.resolve(DotParser.parse(text).fold(e => fail(e), identity))

  /** The index of each edge in `RGraph.edges`, by `_gvid` (`Output.doc`). */
  private def edgeOfGvid(g: RGraph): Map[Int, Int] =
    val nodeIdx = g.nodes.iterator.map(_.id).zipWithIndex.toMap
    val byTail  = g.edges.zipWithIndex.groupBy(_._1.tail)
    g.nodes.iterator
      .flatMap(n => byTail.getOrElse(n.id, Vector.empty).sortBy((e, ix) => (nodeIdx.getOrElse(e.head, Int.MaxValue), ix)).map(_._2))
      .zipWithIndex.map((ix, gvid) => gvid -> ix).toMap

  private def preorder(g: RGraph): Vector[RSubgraph] =
    def walk(s: RSubgraph): Vector[RSubgraph] = s +: s.children.flatMap(walk)
    g.subgraphs.flatMap(walk)

  /** The values of one element as the DOT writer has them: `style` in one string, no `_` key, no empty `label`. */
  private def valuesOf(graph: ViewerGraph, on: On): Option[Map[String, String]] =
    val e = graph.elements.combineStyleAttributes
    val attrs = on match
      case On.Element(n: NodeId)  => e.nodes.get(n).map(_.attributes)
      case On.Element(a: ArrowId) => e.arrows.get(a).map(_.attributes)
      case On.Element(g: GroupId) => e.groups.get(g).map(_.attributes)
      case On.Diagram             => Some(e.graphAttributes)
    attrs.map(_.values.iterator.map((k, v) => k.value -> v.toString)
      .filterNot((k, v) => k.startsWith("_") || (k == "label" && v.isEmpty)).toMap)

  /** Graphviz reads these values only on the root graph. A subgraph gets them, but they change nothing there, and
    * the model gives a group none of them (`ToViewerGraph`).
    */
  private val rootOnly = Set("rankdir", "layout")

  /** The values that a subgraph has when it gets no value (Graphviz: `labelloc` of a cluster is `t`). Thus a subgraph
    * that loses an inherited `labelloc=t` keeps the same effective value.
    */
  private val subgraphDefaults = Map("labelloc" -> "t", "labeljust" -> "c")

  private def effective(attrs: Map[String, String]): Map[String, String] = subgraphDefaults ++ attrs -- rootOnly

  /** The violations of L1 to L5 for one planned edit. Empty when the patch keeps each law. */
  private def violations(text: String, before: ViewerGraph, edit: Edit, planned: Planned): Vector[String] =
    val out    = planned.text
    val patch  = planned.patch
    val again  = edit.plan(text, before).map(_.text)
    val errors = Vector.newBuilder[String]

    // L1: the planner compares the patched text with the model. Here the oracle is the path of today: the parse of
    // the whole text that the DOT writer prints for the edited model. The two parses must give the named element the
    // same values.
    val edited  = edit.run(before)
    val reprint = edited.flatMap(m => scala.util.Try(DiagramText.render(m)).toOption).flatMap(t => DiagramText.parse(t).toOption)
    // The check reads only the named key (and `style` with `fillcolor`, because the model keeps them together): the
    // reprint of today changes other values, for example the spaces of an HTML label.
    val key  = edit.key
    val keys = if key == "style" || key == "fillcolor" then Set("style", "fillcolor") else Set(key)
    // The oracle is not good for all elements, and then the check stops:
    //   - the reprint of the model before the edit already changes the values of the element (a known loss of the
    //     writer of today: the order of a root value and a subgraph, or the bytes of a Latin-1 text);
    //   - the arrow has a parallel arrow: the reprint can give the two arrows other numbers (`_gvid`).
    val reprintBefore = scala.util.Try(DiagramText.render(before)).toOption.flatMap(t => DiagramText.parse(t).toOption)
    val keepsElement  = reprintBefore.exists(r => valuesOf(r, edit.on) == valuesOf(before, edit.on))
    val parallel = edit.on match
      case On.Element(a: ArrowId) =>
        before.arrows.get(a).exists(x => before.arrows.values.count(y => y.source == x.source && y.target == x.target) > 1)
      case _ => false
    reprint.filter(_ => keepsElement && !parallel).flatMap(valuesOf(_, edit.on)).foreach: oracle =>
      val want = oracle.filter((k, _) => keys(k))
      val got  = valuesOf(parse(out), edit.on).map(_.filter((k, _) => keys(k)))
      if !got.contains(want) then errors += s"L1: the patched text gives $got, the reprinted text gives $want"

    // L2
    if edited.exists(m => DotPatches.diff(before, m).exists(_.isEmpty)) && out != text then
      errors += "L2: an edit with no change changed the text"

    // L3
    val gaps = (Vector(0) ++ patch.edits.map(_.span.end)).zip(patch.edits.map(_.span.start) :+ text.length)
    val newGaps = (Vector(0) ++ patch.newSpans.map(_.end)).zip(patch.newSpans.map(_.start) :+ out.length)
    gaps.zip(newGaps).foreach: (g, n) =>
      if text.substring(g._1, g._2) != out.substring(n._1, n._2) then errors += s"L3: the text at ${g._1}..${g._2} changed"

    // L4
    val (rb, ra) = (resolve(text), resolve(out))
    val targetNode = edit.on match { case On.Element(n: NodeId) => Some(n.value); case _ => None }
    val targetEdge = edit.on match
      case On.Element(a: ArrowId) => before.arrows.get(a).flatMap(x => edgeOfGvid(rb).get(x.seq))
      case _                      => None
    val targetSub = edit.on match
      case On.Element(g: GroupId) =>
        before.elements.groups.get(g).flatMap(_.attributes.values.collectFirst { case (k, v) if k.value == "_gvid" => v.toString.toInt })
      case _ => None
    if rb.nodes.map(_.id) != ra.nodes.map(_.id) then errors += "L4: the nodes changed"
    rb.nodes.zip(ra.nodes).foreach: (x, y) =>
      if !targetNode.contains(x.id) && x != y then errors += s"L4: the node ${x.id} changed: ${x.attrs} / ${y.attrs}"
    if rb.edges.map(e => (e.tail, e.head, e.tailPort, e.headPort)) != ra.edges.map(e => (e.tail, e.head, e.tailPort, e.headPort)) then
      errors += "L4: the edges changed"
    else
      rb.edges.zip(ra.edges).zipWithIndex.foreach:
        case ((x, y), ix) => if !targetEdge.contains(ix) && x != y then errors += s"L4: the edge $ix changed: ${x.attrs} / ${y.attrs}"
    // The subgraphs. M.15 (question 3): an edit of a graph value of a scope (the root or a group) also gets to the
    // subgraphs in the scope that inherit the value, as in Graphviz. Thus a subgraph in the edited scope can take the
    // new value of the scope for the edited key. Each other value of each subgraph stays the same.
    val (sb, sa) = (preorder(rb), preorder(ra))
    if sb.map(s => (s.id, s.nodeIds, s.edgeIdxs)) != sa.map(s => (s.id, s.nodeIds, s.edgeIdxs)) then
      errors += "L4: the subgraphs changed"
    else
      def size(s: RSubgraph): Int = 1 + s.children.map(size).sum
      // The preorder indexes of the subgraphs in the edited scope, and the values of the scope after the edit.
      val scope: Option[(Range, Map[String, String])] = edit.on match
        case On.Diagram             => Some((sa.indices, effective(ra.rootAttrs.toMap)))
        case On.Element(_: GroupId) => targetSub.map(ix => (ix + 1 until ix + size(sb(ix)), effective(sa(ix).attrs)))
        case _                      => None
      sb.zip(sa).zipWithIndex.foreach:
        case ((x, y), ix) =>
          val (xa, ya) = (effective(x.attrs), effective(y.attrs))
          val from     = scope.filter(_._1.contains(ix)).map(_._2)
          def kept(k: String): Boolean = xa.get(k) == ya.get(k) || (keys(k) && from.exists(_.get(k) == ya.get(k)))
          val label = (x.label == y.label && x.labelHtml == y.labelHtml) || (keys("label") && from.exists(_.getOrElse("label", "") == y.label))
          if !targetSub.contains(ix) && (!(xa.keySet ++ ya.keySet).forall(kept) || !label) then
            errors += s"L4: the subgraph ${x.id} changed: ${x.attrs} / ${y.attrs}"
    if edit.on != On.Diagram && rb.rootAttrs != ra.rootAttrs then errors += "L4: the root graph changed"

    // L5
    if patch.inverse(text)(out) != text then errors += "L5: the inverse patch does not give the text back"

    if again != Right(out) then errors += "the planner is not a function of its input"
    errors.result()

  // -------------------------------------------------------------- tests

  test("the corpus is where it is expected to be"):
    assert(files.size > 300, s"only ${files.size} corpus files at $corpus")

  test("sweep: each planned patch keeps L1 to L5; the count of patches and fallbacks"):
    val counts     = scala.collection.mutable.Map.empty[String, Int].withDefaultValue(0)
    val byKind     = scala.collection.mutable.Map.empty[(String, String), Int].withDefaultValue(0)
    val examples   = scala.collection.mutable.Map.empty[String, String]
    val broken     = Vector.newBuilder[String]
    var total      = 0
    for (name, text, graph) <- files; on <- targetsOf(graph); edit <- editsOf(graph, on) do
      total += 1
      edit.plan(text, graph) match
        case Right(planned) =>
          val outcome = if planned.patch.isEmpty then "patch (no change)" else "patch"
          counts(outcome) += 1
          byKind((on.kind, outcome)) += 1
          violations(text, graph, edit, planned).foreach(v => broken += s"$name ${edit.label} ${on.show}: $v")
        case Left(f) =>
          counts(s"fallback: ${f.code}") += 1
          byKind((on.kind, s"fallback: ${f.code}")) += 1
          examples.getOrElseUpdate(f.code, s"$name ${edit.label} ${on.show}: ${f.message.take(200)}")
    def pct(n: Int) = f"${100.0 * n / total}%.1f%%"
    println(s"[patch] $total edits on ${files.size} corpus files")
    counts.toVector.sortBy(-_._2).foreach((k, n) => println(s"[patch]   $k: $n (${pct(n)})"))
    byKind.toVector.sortBy((k, n) => (k._1, -n)).foreach((k, n) => println(s"[patch]   ${k._1} / ${k._2}: $n"))
    examples.toVector.sortBy(_._1).foreach((k, e) => println(s"[patch]   example of $k: $e"))
    val bad = broken.result()
    bad.groupBy(_.split(": ").drop(1).headOption.getOrElse("?").take(2)).toVector.sortBy(_._1).foreach: (law, vs) =>
      println(s"[patch]   violations of $law: ${vs.size}")
      vs.take(6).foreach(v => println(s"[patch]     ${v.take(400)}"))
    assertEquals(bad.take(20), Vector.empty[String], s"${bad.size} violations")

  // -------------------------------------------------- random properties

  private lazy val values = Gen.oneOf("red", "#00ff00", "patched label", "a \"quoted\" value", "x1", "12", "")
  private lazy val keys =
    Gen.oneOf("color", "label", "xlabel", "penwidth", "style", "fillcolor", "tooltip", "fontname", "rankdir", "bgcolor")

  private lazy val edits: Gen[(String, String, ViewerGraph, Edit)] =
    for
      (name, text, graph) <- Gen.oneOf(files)
      on                  <- Gen.oneOf(targetsOf(graph))
      known                = ownKeys(graph, on)
      key                 <- if known.isEmpty then keys else Gen.frequency(3 -> keys, 1 -> Gen.oneOf(known))
      value               <- values
      remove              <- Gen.frequency(4 -> false, 1 -> true)
    yield
      val edit =
        if remove || value.isEmpty then Edit(on, key, None, s"remove $key")
        else Edit(on, key, Some(value), s"set $key=$value")
      (name, text, graph, edit)

  // No shrink: a shorter text does not agree with the model of the file, and a shrink of a corpus text takes a long time.
  property("a random attribute edit on a corpus file: the patch keeps L1 to L5, or the planner falls back"):
    Prop.forAllNoShrink(edits): (name, text, graph, edit) =>
      edit.plan(text, graph) match
        case Left(_) => Prop.passed
        case Right(planned) =>
          val bad = violations(text, graph, edit, planned)
          Prop(bad.isEmpty) :| s"$name ${edit.label} ${edit.on.show}: ${bad.mkString("; ")}"

  property("a random edit and its inverse: the inverse patch gives back the same bytes (L5)"):
    Prop.forAllNoShrink(edits): (_, text, graph, edit) =>
      edit.plan(text, graph) match
        case Left(_)        => Prop.passed
        case Right(planned) => Prop(planned.patch.inverse(text)(planned.text) == text)
