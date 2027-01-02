package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.Graphviz
import org.jpablo.graphexplorer.graphviz.model.EdgeList
import org.jpablo.graphexplorer.graphviz.dotlang.{AttrTarget, Cst, CstParser}
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabels
import org.jpablo.graphexplorer.viewer.graph.{InsertItem, NodeInsertion, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*
import scala.util.{Random, Try}

/** The print of the whole text keeps the `node [...]` and `edge [...]` statements (ADR 0007, step 4). Each element gets
  * only the values that are different from the defaults at its place.
  */
class DefaultPrintSpec extends ScalaCheckSuite:

  import DefaultPrintSpec.*

  override val munitTimeout = scala.concurrent.duration.Duration(300, "s")

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(300)

  private def parse(text: String): ViewerGraph = DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)
  private def print(text: String): String      = DiagramText.render(parse(text))

  private def lines(text: String): Vector[String] = text.linesIterator.map(_.trim).filter(_.nonEmpty).toVector

  /** The text on one line, with no needless blank and without the `cluster` attribute that each cluster gets. */
  private def flat(text: String): String =
    lines(text).mkString(" ").replaceAll("\\[ ", "[").replaceAll(" \\]", "]").replace("""graph [cluster="true"]; """, "")

  private def arrow(g: ViewerGraph, source: String, target: String): ArrowId =
    g.arrows.values.find(a => a.source == NodeId(source) && a.target == NodeId(target)).get.id

  private def ids(names: String*): ElementIds = ElementIds(names.map(NodeId(_)).toSet[ElementId])

  /** The print keeps the values of each element, and a second print gives the same text. */
  private def checkPrint(g: ViewerGraph, clue: => String = ""): String =
    val text = checkValues(g, clue)
    assertNoDiff(print(text), text, clue)
    text

  /** As [[checkPrint]], after an edit. There the second print can be different for two reasons that are not about the
    * default statements: a new group gets `label=""`, and the load puts an arrow into the cluster that holds its two ends.
    * Thus the text is stable from the second print.
    */
  private def checkEdited(g: ViewerGraph, clue: => String = ""): String =
    val text   = checkValues(g, clue)
    val second = checkValues(parse(text), clue)
    assertNoDiff(print(second), second, s"$clue\n$text")
    text

  private def checkValues(g: ViewerGraph, clue: => String): String =
    val text = DiagramText.render(g)
    assertEquals(look(parse(text)), look(g), s"$clue\n$text")
    text

  // ------------------------------------------------- the print of a text with no edit

  test("each statement stays at its place, and an element has only its own values"):
    val text =
      """digraph "G" {
        |    node [
        |        color="red",
        |        shape="box"
        |    ];
        |    edge [color="gray"];
        |    subgraph "cluster_x" {
        |        node [color="green"];
        |        "c";
        |        "d" [
        |            color="red"
        |        ];
        |    }
        |    "a";
        |    "b" [
        |        color="blue"
        |    ];
        |    node [penwidth="2"];
        |    "e";
        |    "a" -> "b";
        |    "b" -> "e" [
        |        color="black"
        |    ];
        |}""".stripMargin
    // The file has the group and the nodes in the order of the print, thus the print changes nothing.
    assertEquals(flat(checkPrint(parse(text))), flat(text))

  test("an element before a statement does not get its values"):
    assertEquals(
      flat(checkPrint(parse("digraph { a; node [color=red]; b; subgraph cluster_x { c }; edge [color=blue]; a -> b }"))),
      """digraph "%1" { "a"; node [color="red"]; "b"; subgraph "cluster_x" { "c"; } edge [color="blue"]; "a" -> "b"; }"""
    )

  test("an empty value stops a default"):
    val g    = parse("""digraph { node [color=red, label=X, style="filled,dashed", fillcolor=blue]; a [color="", label="\N", style=""]; b }""")
    val text = flat(checkPrint(g))
    assert(text.contains("""node [color="red", fillcolor="blue", label="X", style="filled,dashed"];"""), text)
    assert(text.contains(""""b";"""), text)
    val a = text.replaceAll(""".*"a" \[([^\]]*)\].*""", "$1").split(", ?").toSet
    assertEquals(a, Set("""color=""""", """label="\N"""", """style="""""))

  test("a port of a statement is a default of the arrow"):
    val g    = parse("digraph { edge [tailport=n]; a -> b; b -> c [tailport=e]; c:s -> d; d -> a [tailport=\"\"] }")
    val text = flat(checkPrint(g))
    assert(text.contains("""edge [tailport="n"]; "a"; "b"; "c"; "d"; "a" -> "b"; "b":"e" -> "c"; "c":"s" -> "d"; "d" -> "a" [tailport=""]; }"""), text)

  test("the form of a label counts: a string and an HTML-like label with one text are different"):
    val g    = parse("digraph { node [label=<x>]; a; b [label=\"x\"] }")
    val text = flat(checkPrint(g))
    assert(text.contains("""node [label=<x>]; "a"; "b" [label="x"]; }"""), text)
    assertEquals(parse(text).nodes.values.map(n => HtmlLabels.isHtml(n.attributes.get(AttributeId("label")).get)).toVector, Vector(true, false))

  test("a statement that reaches no element stays"):
    assertEquals(
      flat(checkPrint(parse("digraph { a; subgraph cluster_x { b; node [color=red] }; edge [color=blue] }"))),
      """digraph "%1" { "a"; subgraph "cluster_x" { "b"; node [color="red"]; } edge [color="blue"]; }"""
    )

  test("the drawn text has no statement of the source"):
    val g     = parse("digraph { node [color=red]; edge [color=blue]; a -> b }")
    val drawn = ViewerGraph.viewerGraphToText(g.toVisibleGraph(), omitInternal = false)
    val source = ViewerGraph.viewerGraphToText(g, omitInternal = false)
    Vector(drawn, source).foreach: text =>
      assert(!lines(text).contains("""node [color="red"];"""), text)
      assert(!lines(text).contains("""edge [color="blue"];"""), text)
      assertEquals("color=\"red\"".r.findAllIn(text).size, 2, text)

  test("an edge statement between two arrows goes before the first arrow that it reaches"):
    assertEquals(
      flat(checkPrint(parse("digraph { a -> b; edge [color=red]; c -> d; subgraph cluster_x { e } }"))),
      """digraph "%1" { "a"; "b"; "c"; "d"; subgraph "cluster_x" { "e"; } "a" -> "b"; edge [color="red"]; "c" -> "d"; }"""
    )
    // The arrows of the model are in the order of their tails: `a -> b` is first.
    assertEquals(
      flat(checkPrint(parse("digraph { a; b; c; b -> c; edge [color=red]; a -> b }"))),
      """digraph "%1" { "a"; "b"; "c"; "b" -> "c"; edge [color="red"]; "a" -> "b"; }"""
    )

  test("an arrow with several statements has one place, its key and only its own values"):
    val text = flat(checkPrint(parse(
      """digraph { edge [color=red, key=z]; a -> b [key=x]; edge [color=blue]; a -> b [key=x, style=dashed]; a -> b [key=y] }"""
    )))
    assertEquals(
      text,
      """digraph "%1" { edge [color="red"]; "a"; "b"; "a" -> "b" [key="x", style="dashed"]; edge [color="blue"]; "a" -> "b" [key="y"]; }"""
    )

  // ------------------------------------------------- the structure edits

  test("a new group keeps the statements and adds no value"):
    val g    = parse(base)
    val text = flat(checkEdited(g.moveToNewGroup(ids("a", "b"))))
    assert(text.contains("""node [color="red"]; edge [style="dashed"];"""), text)
    assert(text.contains("""node [color="green", shape="box"]; edge [color="gray"];"""), text)
    assert(text.contains(""""a"; "b" [color="blue"];"""), text)

  test("a new node and a new arrow get the values of the statements of their scope"):
    val g     = parse(base)
    val added = g.addNodeWithId(NodeId("n"), Some(GroupId("x")))
    assertEquals(value(added, NodeId("n"), "color"), Some("green"))
    assertEquals(value(added, NodeId("n"), "shape"), Some("box"))
    val (linked, link) = added.addArrow(NodeId("a"), NodeId("n"))
    assertEquals(value(linked, link.id, "borderstyle"), Some("dashed"))
    assertEquals(value(linked, link.id, "color"), None, "the arrow is in the root graph")
    val text = flat(checkEdited(linked))
    assert(text.contains(""""a" -> "n";"""), text)
    assert(text.contains(""""n";"""), text)

  // A new node with no label has no label of its own. Thus it shows its id, or the label of the statement of its scope.
  test("a new node with no label gets the label of the statement of its scope"):
    val g    = parse("digraph { a; node [label=X]; b }")
    val n    = g.addNodeWithId(NodeId("n"))
    val text = flat(checkEdited(n))
    assertEquals(value(n, NodeId("n"), "label"), Some("X"))
    assert(text.contains(""""n";"""), text)

  test("a copy of a node with no label shows its id, and a copy of a node with an empty label shows no text"):
    def copyOf(source: String, id: String): String =
      flat(checkEdited(parse(source).duplicateSelection(IdsByKind(nodes = Set(NodeId(id))))._1))
    assert(copyOf("digraph { a }", "a").contains(""""a"; "b"; }"""), copyOf("digraph { a }", "a"))
    assert(copyOf("""digraph { a [label=""] }""", "a").contains(""""b" [label=""];"""), copyOf("""digraph { a [label=""] }""", "a"))
    val inScope = copyOf("digraph { a; node [label=X]; b }", "a")
    assert(inScope.contains(""""c" [label="\N"];"""), inScope)

  test("the statements that reach the nodes of a new group come before the group"):
    val g    = parse("digraph { a; node [color=red]; b; c }")
    val text = flat(checkEdited(g.moveToNewGroup(ids("b"))))
    assert(text.contains(""""a"; node [color="red"]; subgraph"""), text)
    assert(text.contains(""""b"; } "c"; }"""), text)

  test("a new arrow gets the ports of the edge statement, and the ports of the edit win"):
    val g          = parse("digraph { edge [tailport=n, headport=s]; a -> b }")
    val (one, _)   = g.addArrow(NodeId("b"), NodeId("a"))
    val (two, _)   = one.addArrow(NodeId("b"), NodeId("b"), sourcePort = Some("e"))
    val text       = flat(checkEdited(two))
    assert(text.contains(""""b" -> "a";"""), text)
    assert(text.contains(""""b":"e" -> "b";"""), text)

  test("a record that an edit makes or splits has the values of its scope, as a new node"):
    val g        = parse("digraph { node [color=red]; a [color=blue]; b; c; a -> c }")
    val combined = g.combineIntoRecord(Set(NodeId("a"), NodeId("b")))
    val record   = combined.nodes.keys.find(combined.isRecordNode).get
    assertEquals(value(combined, record, "color"), Some("red"))
    checkEdited(combined): Unit
    val split = combined.splitRecordNode(record)
    assertEquals(split.nodes.size, 3)
    assertEquals(split.nodes.keys.map(value(split, _, "color")).toSet, Set[Option[String]](Some("red")))
    checkEdited(split): Unit

  test("a node that a paste makes has the values of its scope"):
    val g          = parse(base)
    val (after, n) = NodeInsertion.insert(g, InsertItem.Text("hello"), Some(GroupId("x")))
    assertEquals(value(after, n, "color"), Some("green"))
    checkEdited(after): Unit

  test("the values that an edit gives to a new node win over the statements"):
    val g = parse("""digraph { node [color=red, style="filled,rounded", fillcolor=blue]; a }""")
    val n = g.addNodeWithId(NodeId("n"), attributes = Attributes.of("color" -> "black", "style" -> "dashed"))
    val text = flat(checkEdited(n))
    assert(text.contains(""""n" [color="black", style="dashed"];"""), text)
    assertEquals(value(n, NodeId("n"), "fillcolor"), None)

  test("a move to a group keeps the look of the node, and a reset then gives the values of the group"):
    val g     = parse(base)
    val moved = g.moveToGroup(GroupId("x"), Seq(NodeId("a")))
    val text  = flat(checkEdited(moved))
    assert(text.contains(""""a" [color="red", shape=""];"""), text)
    assert(text.contains("""{ node [color="green", shape="box"]; edge [color="gray"];"""), text)
    val reset = flat(checkEdited(moved.resetAttributes(ids("a"))))
    assert(reset.contains(""""a";"""), reset)

  test("a node that goes out of a group does not move a statement of the root graph"):
    val g    = parse("digraph { subgraph cluster_x { a; b }; node [color=red]; subgraph cluster_y { c }; d }")
    val text = flat(checkEdited(g.ungroupSelection(ids("a"))))
    assertEquals(
      text,
      """digraph "%1" { subgraph "cluster_x" { "b"; } node [color="red"]; "a" [color=""]; subgraph "cluster_y" { "c"; } "d"; }"""
    )

  test("the removal of a group removes its statements, and its nodes keep their look"):
    val g    = parse(base)
    val text = flat(checkEdited(g.ungroupSelection(ids("c", "d"))))
    assert(!text.contains("""node [color="green""""), text)
    assert(text.contains(""""c" [shape="box", color="green"];"""), text)
    assert(text.contains(""""d" [shape="box"];"""), text)

  test("a copy has the look of the original"):
    val g = parse("digraph { node [color=red]; edge [color=gray]; a [color=\"\"]; b [shape=box]; a -> b [color=\"\", tailport=n] }")
    val (copied, newIds) = g.duplicateSelection(IdsByKind(nodes = Set(NodeId("a"), NodeId("b"))))
    val text = flat(checkEdited(copied))
    val newNodes  = newIds.collect { case n: NodeId => n }
    val newArrows = newIds.collect { case x: ArrowId => x }
    assertEquals(newNodes.map(value(copied, _, "color")), Set(None, Some("red")), text)
    assertEquals(newArrows.map(value(copied, _, "color")), Set[Option[String]](None), text)

  test("a reversed arrow keeps its look"):
    val g    = parse(base)
    val text = flat(checkEdited(g.reverseArrows(ElementIds(Set[ElementId](arrow(g, "c", "d"))))))
    assert(text.contains(""""d" -> "c";"""), text)

  // An `edge` statement gives the port to the tail. After the reverse, the port is at the head, and the tail has no port.
  test("a reversed arrow keeps the port that an edge statement gives to its node"):
    val g     = parse("digraph { edge [tailport=n]; a -> b; c -> d }")
    val after = g.reverseArrows(ElementIds(Set[ElementId](arrow(g, "a", "b"))))
    val text  = checkEdited(after)
    val again = parse(text)
    assertEquals(
      again.arrows.values.map(x => (x.source.value, x.drawnSourcePort, x.target.value, x.drawnTargetPort)).toSet,
      Set[(String, Option[String], String, Option[String])](("b", None, "a", Some("n")), ("c", Some("n"), "d", None)),
      text
    )

  // An `edge` statement gives the values to the two arrows. The reversed arrow has them at the other end, thus its text must
  // also stop the defaults.
  test("a reversed arrow keeps the values that an edge statement gives to one of its ends"):
    val g     = parse("digraph { edge [taillabel=1, headclip=false]; a -> b; c -> d }")
    val after = g.reverseArrows(ElementIds(Set[ElementId](arrow(g, "a", "b"))))
    val text  = checkEdited(after)
    val again = parse(text)
    def ends(source: String, target: String) =
      List("taillabel", "headlabel", "tailclip", "headclip").flatMap(key => value(again, arrow(again, source, target), key).map(key -> _))
    assertEquals(ends("b", "a"), List("headlabel" -> "1", "tailclip" -> "false"), text)
    assertEquals(ends("c", "d"), List("taillabel" -> "1", "headclip" -> "false"), text)

  test("the text of a reversed arrow has each label at its node, and the border of the group at the node in the group"):
    val g    = parse("digraph { compound=true; subgraph cluster_k { a }; b -> a [taillabel=\"1\", headlabel=<<b>*</b>>, lhead=cluster_k] }")
    val text = flat(checkEdited(g.reverseArrows(ElementIds(Set[ElementId](arrow(g, "b", "a"))))))
    val line = text.drop(text.indexOf("\"a\" -> \"b\""))
    assert(line.contains("""headlabel="1""""), text)
    assert(line.contains("taillabel=<<b>*</b>>"), text)
    assert(line.contains("""ltail="cluster_k""""), text)
    assert(!text.contains("lhead"), text)

  // ------------------------------------------------- generated texts and edits

  property("a print keeps the values of each element, and a second print gives the same text (I4 and I5)"):
    forAllNoShrink(DefaultResetSpec.genText): source =>
      checkPrint(parse(source.text), source.text): Unit

  property("a print after structure edits keeps the values of each element (I4 and I5)"):
    forAllNoShrink(DefaultResetSpec.genText, Gen.long): (source, seed) =>
      val (names, g) = edited(parse(source.text), Random(seed), count = 1 + (seed & 3).toInt)
      checkEdited(g, s"${names.mkString(", ")}\n${source.text}"): Unit

  property("after a print, the graph has the base values that the load of the new text gives"):
    forAllNoShrink(DefaultResetSpec.genText, Gen.long): (source, seed) =>
      val (names, g)     = edited(parse(source.text), Random(seed), count = (seed & 3).toInt)
      val (text, after)  = ViewerGraph.reprinted(g)
      assertEquals(text, DiagramText.render(g))
      assertEquals(bases(after), bases(parse(text)), s"${names.mkString(", ")}\n${source.text}\n$text")
      assertEquals(look(after), look(g))

  property("a print keeps each statement that has a value, in the order of the text"):
    forAllNoShrink(DefaultResetSpec.genText): source =>
      val text = source.text
      assertEquals(statements(print(text)).sorted, statements(text).sorted, text)

  // ------------------------------------------------- the corpus

  test("the corpus: the values stay, the statements stay, and a second print gives the same text"):
    val r = Random(7)
    val problems = corpusFiles.flatMap: (name, text) =>
      val g = parse(text)
      if g.elements.sourceDefaults.statements.isEmpty then Vector.empty
      else
        val printed = DiagramText.render(g)
        def check(what: String, ok: Boolean) = Option.when(!ok)(s"$name: $what").toVector
        val (names, h) = edited(g, r, count = 1 + r.nextInt(3))
        val afterEdit  = DiagramText.render(h)
        check("the values are different", look(parse(printed)) == look(g)) ++
          check("the second print is different", print(printed) == printed) ++
          check("a statement is not there", statements(printed).sorted == statements(text).sorted) ++
          check(s"the values are different after $names", look(parse(afterEdit)) == look(h)) ++
          check(s"the third print is different after $names", print(print(afterEdit)) == print(afterEdit))
    assertEquals(problems, Vector.empty)

  // The print with no statements is the print before step 4 of the ADR. The order of the arrows can be different in the two
  // texts, thus the numbers of the edges do not count.
  test("the corpus: the picture of a print with the statements is the picture of a print with all the values"):
    def picture(text: String): Vector[String] =
      val drawn = Graphviz.renderFormats(text, Seq("svg")).output.getOrElse("svg", fail(s"no picture of\n$text"))
      drawn.replaceAll("id=\"edge[0-9]+\"", "").linesIterator.toVector.sorted
    val different = corpusFiles.filter(_._2.length < 2500).flatMap: (name, text) =>
      val g = parse(text)
      if g.elements.sourceDefaults.statements.isEmpty then None
      else
        val allValues = ViewerGraph.viewerGraphToText(g.withoutSourceDefaults, omitInternal = true)
        Option.when(picture(DiagramText.render(g)) != picture(allValues))(name)
    assertEquals(different, Vector.empty)
end DefaultPrintSpec

private object DefaultPrintSpec:

  val base: String =
    """digraph {
      |  node [color=red]; edge [style=dashed]
      |  a; b [color=blue]
      |  subgraph cluster_x { node [color=green, shape=box]; edge [color=gray]; c; d [color=red]; c -> d }
      |  a -> b
      |}""".stripMargin

  def value(g: ViewerGraph, id: ElementId, key: String): Option[String] =
    g.getAttributesById(id).get(AttributeId(key)).map(_.toString).filter(_.nonEmpty)

  /** The values that a drawing uses, for each element: `style` as one text, and the drawn ports. An empty value is the same
    * as no value, but an empty label of a node is a label. `solid` is the same as no style, except with a `kind`. The print
    * changes the blanks between the tags of an HTML-like label, thus they do not count.
    */
  def look(graph: ViewerGraph): Map[String, Map[String, String]] =
    val e = graph.elements.combineStyleAttributes
    def values(attrs: Attributes, isNode: Boolean) =
      attrs.values.iterator.map((k, v) => k.value -> (if HtmlLabels.isHtmlFor(k.value, v) then s"<${v.toString.replaceAll("\\s+", " ").replaceAll("> <", "><").trim}>" else v.toString))
        .filterNot((k, v) => k.startsWith("_") || k == "name" || k.endsWith("port") || (v.isEmpty && !(isNode && k == "label")))
        .filterNot((k, v) => k == "style" && v == "solid" && !attrs.contains(AttributeId("kind")))
        .filterNot((k, v) => isNode && k == "label" && v == "\\N")
        .toMap
    def ports(x: Arrow) =
      Map("tailport" -> x.drawnSourcePort, "headport" -> x.drawnTargetPort).collect { case (k, Some(p)) if p.nonEmpty => k -> p }
    // Two arrows with the same ends have no stable name, thus the multiset of their looks is the value.
    val arrows = e.arrows.values.toVector.groupBy(x => s"${x.source}->${x.target}").map: (name, xs) =>
      name -> xs.map(x => (values(x.attributes, isNode = false) ++ ports(x)).toVector.sorted.toString).sorted.zipWithIndex
        .map((v, i) => i.toString -> v).toMap
    e.nodes.map((id, n) => id.toSvg -> values(n.attributes, isNode = true)).toMap ++ arrows

  /** The base of each element. Two arrows with the same ends have no stable name, thus their bases are one value. */
  def bases(graph: ViewerGraph): Map[String, Vector[String]] =
    def base(id: ElementId) = graph.elements.baseOf(id).values.toVector.map((k, v) => s"${k.value}=$v").sorted.mkString(" ")
    graph.nodes.keys.map(id => id.toSvg -> Vector(base(id))).toMap ++
      graph.arrows.values.toVector.groupBy(x => s"${x.source}->${x.target}").map((name, xs) => name -> xs.map(x => base(x.id)).sorted)

  /** The values of each default statement of `text`, with no statement that has no value. */
  def statements(text: String): Vector[String] =
    def of(stmts: Vector[Cst.Stmt]): Vector[String] = stmts.flatMap:
      case Cst.Stmt.Attr(target @ (AttrTarget.Node | AttrTarget.Edge), lists, _, _) =>
        val all = lists.flatMap(_.attrs).map(a => a.key.id.value -> a.value.id.value).toMap
        // A `key` is the name of one arrow. In an `edge` statement it has no effect (see `EdgeList`).
        val values = if target == AttrTarget.Edge then all - EdgeList.NameKey else all
        Option.when(values.nonEmpty)(s"$target ${values.toVector.sorted.mkString(" ")}").toVector
      case Cst.Stmt.Sub(sg, _, _, _) => of(sg.body.stmts)
      case Cst.Stmt.Edge(ends, _, _, _) =>
        ends.flatMap { case Cst.End.Sub(sg, _) => of(sg.body.stmts); case _ => Vector.empty }
      case _ => Vector.empty
    CstParser.parse(text).fold(e => throw AssertionError(e), g => of(g.body.stmts))

  /** `count` random structure edits and resets of `graph`, and their names. */
  def edited(graph: ViewerGraph, r: Random, count: Int): (Vector[String], ViewerGraph) =
    def edit(g: ViewerGraph): (String, ViewerGraph) =
      val ns = g.nodes.keys.toVector
      val gs = g.groups.keys.toVector.sortBy(_.value)
      val as = g.arrows.keys.toVector.sortBy(_.toSvg)
      def pick[A](v: Vector[A]) = v(r.nextInt(v.size))
      def some(n: Int)          = Vector.fill(1 + r.nextInt(n))(pick(ns)).distinct
      def nodeIds(n: Int)       = ElementIds(some(n).toSet[ElementId])
      r.nextInt(15) match
        case 0                 => "new group" -> g.moveToNewGroup(nodeIds(3))
        case 1 if gs.nonEmpty  => "move" -> g.moveToGroup(pick(gs), some(3))
        case 2 if gs.nonEmpty  => "ungroup" -> g.ungroupSelection(ElementIds(Set[ElementId](pick(gs))))
        case 3                 => "take out" -> g.ungroupSelection(nodeIds(2))
        case 4                 => "remove" -> g.removeElements(nodeIds(2))
        case 5                 => "copy" -> g.duplicateSelection(IdsByKind(nodes = some(3).toSet))._1
        case 6                 => "new node" -> g.addNodeWithId(NodeId(s"zz${g.nodes.size}"), if gs.isEmpty then None else Some(pick(gs)))
        case 7                 => "new arrow" -> g.addArrow(pick(ns), pick(ns))._1
        case 8 if as.nonEmpty  => "reverse" -> g.reverseArrows(ElementIds(Set[ElementId](pick(as))))
        case 9 if gs.nonEmpty  => "group in a new group" -> g.moveToNewGroup(ElementIds(Set[ElementId](pick(gs))))
        case 10 if ns.size > 2 => "record" -> g.combineIntoRecord(some(2).toSet)
        case 11 if ns.size > 2 => "table" -> g.combineIntoTable(some(2), vertical = r.nextBoolean())
        case 12 if ns.exists(g.canSplitRecord) => "split record" -> g.splitRecordNode(pick(ns.filter(g.canSplitRecord)))
        case 13                => "insert" -> NodeInsertion.insert(g, InsertItem.Text("text"), Option.when(gs.nonEmpty)(pick(gs)))._1
        case _                 => "reset" -> g.resetAttributes(ElementIds((some(3) ++ (if as.isEmpty then Nil else List(pick(as)))).toSet[ElementId]))
    (1 to count).foldLeft((Vector.empty[String], graph)): (acc, _) =>
      val (names, g) = acc
      if g.nodes.isEmpty then acc
      else
        val (name, next) = edit(g)
        (names :+ name, next)

  private val root: Path =
    val here = Paths.get("").toAbsolutePath
    if Files.isDirectory(here.resolve("graphviz/corpus")) then here else here.getParent.getParent

  /** The name and the text of each DOT file of the corpus and of the examples that the reader accepts. */
  def corpusFiles: Vector[(String, String)] =
    Vector("graphviz/corpus", "viewer/src/main/resources/examples", "viewer/src/test/resources/examples").flatMap: dir =>
      Files.walk(root.resolve(dir)).iterator.asScala.toVector
        .filter(_.toString.endsWith(".dot"))
        .sortBy(_.toString)
        .map(f => root.relativize(f).toString -> Files.readString(f))
        .filter((_, text) => Try(DiagramFormat.detect(text)).toOption.contains(DiagramFormat.DOT) && DiagramText.parse(text).isRight)
end DefaultPrintSpec
