package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotToViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{CornerStyle, Label, Shape}
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.*
import upickle.default.read

/** The Mermaid writer (`viewerGraphToMermaidText`) must write text that the app reads back to the same graph.
  *
  * The writer runs when a person switches a diagram from DOT to Mermaid. It also runs when the app saves a Mermaid
  * diagram after an edit on the canvas. Each test reads a DOT diagram, as the switch does, and writes the graph as
  * Mermaid. Then the app's own reader (`MermaidFlowchartParser` and `toViewerGraph`) reads the text back.
  *
  * The writer can give a node a new id when Mermaid cannot use the old id. Thus most tests compare the names that the
  * canvas shows (the label, or the id when there is no label), not the ids. The app's parser is not Mermaid:
  * MermaidWriterRealMermaidSpec (viewer) does the same checks with the real Mermaid library.
  */
class MermaidWriterRoundTripSpec extends FunSuite:

  // ------------------------------------------------------------------ helpers

  private def fromDot(dot: String): ViewerGraph =
    ScalaGraphviz.structureJson(dot) match
      case Right(json) => dotToViewerGraph(read[SimpleGraph](json))
      case Left(err)   => fail(s"setup: the DOT reader rejects the fixture: $err\n$dot")

  /** A DOT string literal for `text`. A line break stays a real line break. */
  private def dotQuoted(text: String): String = "\"" + text.replace("\"", "\\\"") + "\""

  /** The text in Scala literal form, so a line break or a quote is visible in a failure message. */
  private def pprint(text: String): String =
    "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

  /** Write the graph as Mermaid, and read the text back with the app's parser. */
  private def roundTrip(g: ViewerGraph): (String, ViewerGraph) =
    val text = viewerGraphToMermaidText(g)
    MermaidFlowchartParser.parse(text) match
      case Right(mermaid) => (text, toViewerGraph(mermaid))
      case Left(err)      => fail(s"the app parser rejects the writer output: $err\n--- written ---\n$text")

  private def labelOf(attrs: Attributes): Option[String] =
    attrs.get(Label.attrId).map(_.toString).filter(_.nonEmpty)

  /** The name that the canvas shows for a node: its label, or its id when it has no label. */
  private def shownName(g: ViewerGraph, id: NodeId): String =
    g.nodes.get(id).flatMap(n => labelOf(n.attributes)).getOrElse(id.value)

  private def shownGroupName(g: ViewerGraph, id: GroupId): String =
    g.groups.get(id).flatMap(gr => labelOf(gr.attributes)).getOrElse(id.value)

  private def shownMemberName(g: ViewerGraph, member: GroupMemberId): String = member match
    case id: NodeId  => shownName(g, id)
    case id: GroupId => shownGroupName(g, id)

  /** The facts that a round trip must keep, in the names that the canvas shows. */
  final case class Shown(nodes: Vector[String], arrows: Vector[String], members: Vector[String]) derives CanEqual

  private def shown(g: ViewerGraph): Shown =
    val root = ViewerGraphElements.defaultRootId
    Shown(
      nodes = g.nodes.keys.map(shownName(g, _)).toVector.sorted,
      arrows = g.arrows.values.map(a => s"${shownName(g, a.source)} -> ${shownName(g, a.target)}").toVector.sorted,
      members = g.memberships.toVector
        .collect { case (member, parent) if parent != root => s"${shownMemberName(g, member)} in ${shownGroupName(g, parent)}" }
        .sorted
    )

  /** True when a 1:1 map from the node ids of `a` to the node ids of `b` changes the arrows of `a` into the arrows of
    * `b`.
    */
  private def sameUpToRenaming(a: ViewerGraph, b: ViewerGraph): Boolean =
    def arrows(g: ViewerGraph, rename: NodeId => NodeId): Vector[(String, String)] =
      g.arrows.values.toVector.map(x => (rename(x.source).value, rename(x.target).value)).sorted
    val aIds = a.nodes.keys.toVector
    val bIds = b.nodes.keys.toVector
    aIds.size == bIds.size && bIds.permutations.exists(perm => arrows(a, aIds.zip(perm).toMap) == arrows(b, identity))

  // ------------------------------------------------------------------ bug 1: a flowchart keyword as an id

  // Before the fix, the writer wrote a keyword id, for example `end`, with no change. The app's parser reads a line
  // `end` as the close of a subgraph. Real Mermaid rejects `end` and other keywords as a node id in each position (see
  // MermaidWriterRealMermaidSpec). The app's parser reads `start --> end` correctly, thus these tests use the
  // positions that break it. Now the writer gives such a node a new id, and it writes the old id as the label.

  test("bug 1: a node with the id `end` in a cluster keeps its cluster and its arrow"):
    val g          = fromDot("""digraph { subgraph cluster_flow { label="Flow"; start; end } start -> end }""")
    val (text, rt) = roundTrip(g)
    assertEquals(shown(rt), shown(g), s"--- written ---\n$text")

  test("bug 1: a node with the id `end` and no arrow stays in the graph"):
    val g          = fromDot("digraph { a -> b; end }")
    val (text, rt) = roundTrip(g)
    assertEquals(shown(rt), shown(g), s"--- written ---\n$text")

  test("bug 1: arrows from nodes with the ids `class` and `classDef` stay in the graph"):
    // The app's parser reads `class --> b` as a class assignment and `classDef --> c` as a class definition.
    val g          = fromDot("digraph { class -> b; classDef -> c }")
    val (text, rt) = roundTrip(g)
    assertEquals(shown(rt), shown(g), s"--- written ---\n$text")

  // ------------------------------------------------------------------ bug 2: the title has no YAML quotes

  // Before the fix, the writer wrote `title: <text>` with no YAML quotes. The app's parser is not a YAML parser: it
  // read `Plan: Q1` correctly, but it removed the quotes around `"Core"`, and it stopped at the line break. Real
  // Mermaid rejects or cuts more of these titles (see MermaidWriterRealMermaidSpec). Now the writer writes a
  // double-quoted YAML title when a plain title is not safe (`MermaidSourceScan.titleToYaml`), and the app's reader
  // reads it back (`MermaidSourceScan.titleFromYaml`).
  test("bug 2: the title keeps a colon, quotes, a hash sign, and a line break"):
    // A double-quoted YAML title keeps a line break as `\n`. The reader gives the title in the DOT form, where a line
    // break is also `\n`.
    val titles = Vector(
      "Plan: Q1"      -> "Plan: Q1",
      "\"Draft\" plan" -> "\"Draft\" plan",
      "Release #2"    -> "Release #2",
      "\"Core\""      -> "\"Core\"",
      "it's"          -> "it's",
      "Plan\nQ1"      -> "Plan\\nQ1"
    )
    val changed = titles.flatMap { (title, expected) =>
      val g = fromDot(s"digraph { label=${dotQuoted(title)}; a -> b }")
      assertEquals(labelOf(g.elements.graphAttributes), Some(title), "setup: the DOT reader changes the title")
      val (text, rt) = roundTrip(g)
      val obtained   = labelOf(rt.elements.graphAttributes)
      Option.when(!obtained.contains(expected))(s"title ${pprint(title)} came back as ${obtained.map(pprint)}\n--- written ---\n$text")
    }
    assert(changed.isEmpty, changed.mkString("\n"))

  // ------------------------------------------------------------------ bug 3: the cluster label has no escape

  // Before the fix, the writer wrote the cluster label inside `[...]` with no escape. The app's parser read most of
  // these labels correctly, but it removed the quotes around `"core"`. Real Mermaid rejects the others (see
  // MermaidWriterRealMermaidSpec). Now the writer escapes a cluster label as it escapes a node label.
  test("bug 3: a cluster label keeps brackets, quotes, parentheses, braces, and a pipe"):
    val labels = Vector("Stage [beta]", "the \"core\"", "\"core\"", "a (b)", "x {y}", "a | b")
    val changed = labels.flatMap { label =>
      val g = fromDot(s"digraph { subgraph cluster_s { label=${dotQuoted(label)}; a } a -> b }")
      assertEquals(shown(g).members, Vector(s"a in $label"), "setup: the DOT reader changes the cluster label")
      val (text, rt) = roundTrip(g)
      Option.when(shown(rt) != shown(g))(s"label ${pprint(label)} came back as ${shown(rt).members}\n--- written ---\n$text")
    }
    assert(changed.isEmpty, changed.mkString("\n"))

  // ------------------------------------------------------------------ bug 4: two ids become one id

  test("bug 4: the nodes `a b` and `a_b` stay two nodes"):
    // Before the fix, the writer replaced each unsafe character with `_`, and it did not look for a collision.
    val g          = fromDot("""digraph { "a b" -> c; a_b -> d }""")
    val (text, rt) = roundTrip(g)
    assertEquals(rt.nodes.size, g.nodes.size, s"the two ids merge into one node\n--- written ---\n$text")
    assert(sameUpToRenaming(g, rt), s"the arrows do not map 1:1\n--- written ---\n$text")

  // ------------------------------------------------------------------ other findings

  test("extra: a node with an unsafe id and an arrow keeps the name that the canvas shows"):
    // The writer gives `a b` a new id. Before the fix, it wrote the label `[a b]` only for a node on a line of its
    // own, and a node with an arrow and no label got no line of its own. Thus the canvas showed `a_b`, not `a b`.
    val g          = fromDot("""digraph { "a b" -> c }""")
    val (text, rt) = roundTrip(g)
    assertEquals(shown(rt), shown(g), s"--- written ---\n$text")

  test("extra (app parser): an arrow from a node with the id `Class` stays in the graph"):
    // Real Mermaid reads `Class --> b` as an arrow. Before the fix, the app's parser matched `class` with no regard
    // to case, and it read the line as a class assignment.
    val g          = fromDot("digraph { Class -> b; ClassDef -> c }")
    val (text, rt) = roundTrip(g)
    assertEquals(shown(rt), shown(g), s"--- written ---\n$text")

  test("extra: a node and a cluster with the same id stay apart"):
    // DOT keeps the ids of nodes and clusters apart, and the DOT reader takes `cluster_` off a cluster name. Thus the
    // node `g` and the cluster `cluster_g` both have the id `g`. Mermaid has one set of ids for nodes and subgraphs,
    // and before the fix the writer did not look for this collision.
    val g          = fromDot("""digraph { subgraph cluster_g { label="Group"; g } g -> b }""")
    val (text, rt) = roundTrip(g)
    assertEquals(shown(rt), shown(g), s"--- written ---\n$text")

  // ------------------------------------------------------------------ more than one class

  private def fromMermaid(body: String): ViewerGraph =
    val source = s"flowchart LR\n  classDef red fill:#f00\n  classDef big stroke-width:4px\n$body"
    toViewerGraph(MermaidFlowchartParser.parse(source).fold(e => fail(s"setup: $e\n$source"), identity))

  /** The classes of the node or the subgraph `id`, as the graph keeps them. */
  private def classesOf(g: ViewerGraph, id: String): Option[String] =
    g.nodes.get(NodeId(id)).map(_.attributes)
      .orElse(g.groups.get(GroupId(id)).map(_.attributes))
      .flatMap(_.get(MermaidAttrKeys.MermaidClassAttr))
      .map(_.toString)

  // Real Mermaid 11.12 refuses `A[x]:::red big`. It reads `class A red,big` as one class with the name `red,big`, and
  // that class has no style. Only a `class` line for each class gives the two classes (MermaidWriterRealMermaidSpec).
  // The app's parser accepts the three forms, thus this test also looks at the text.
  test("a node and a subgraph with two classes have a `class` line for each class"):
    val cases = Vector(
      ("a label", "A", "  A[x] --> B\n  class A red\n  class A big\n"),
      ("the id only", "A", "  A --> B\n  class A red\n  class A big\n"),
      ("round corners", "A", "  A(x) --> B\n  class A red\n  class A big\n"),
      ("shape data", "A", "  A@{ shape: doc, label: \"x\" }\n  A --> B\n  class A red\n  class A big\n"),
      ("an image", "A", "  A@{ img: \"a.png\", label: \"x\" }\n  A --> B\n  class A red\n  class A big\n"),
      ("a DOT shape", "A", "  A[x] --> B\n  class A gx-shape-record\n  class A red\n  class A big\n"),
      ("a node in a subgraph", "A", "  subgraph S [s]\n    A[x]\n  end\n  A --> B\n  class A red\n  class A big\n"),
      ("a subgraph", "S", "  subgraph S [s]\n    A[x]\n  end\n  A --> B\n  class S red\n  class S big\n")
    )
    val broken = cases.flatMap: (name, id, body) =>
      val g = fromMermaid(body)
      assertEquals(classesOf(g, id), Some("red big"), s"setup: $name")
      val (text, rt) = roundTrip(g)
      // Each line that gives a class to an element. The `classDef` lines are not such lines.
      val classLines =
        text.linesIterator.filter(l => (l.contains("red") || l.contains("big")) && !l.contains("classDef")).toVector
      val expected = Vector(s"  class $id red", s"  class $id big")
      Option.when(classLines != expected || classesOf(rt, id) != classesOf(g, id))(
        s"$name: the class lines are $classLines, and the classes came back as ${classesOf(rt, id)}\n--- written ---\n$text"
      )
    assert(broken.isEmpty, broken.mkString("\n"))

  // Before the fix, the writer wrote this form. Thus files have it.
  test("the app's parser reads the old form `A[x]:::red big`"):
    val g = fromMermaid("  A[x]:::red big\n  A --> B\n")
    assertEquals(classesOf(g, "A"), Some("red big"))

  test("an arrow to a subgraph stays an arrow to the subgraph"):
    // Mermaid lets an arrow end at a subgraph. The Mermaid reader then makes a node with no attributes that has the id
    // of the subgraph. The writer must keep that id for the subgraph and for the arrow. If the subgraph gets a new id,
    // the arrow ends at a new node `sg`, not at the subgraph.
    val source =
      """flowchart LR
        |  subgraph sg [Group]
        |    a
        |  end
        |  b --> sg
        |""".stripMargin
    val g          = toViewerGraph(MermaidFlowchartParser.parse(source).fold(e => fail(s"setup: $e"), identity))
    val (text, rt) = roundTrip(g)
    assert(text.contains("  subgraph sg [Group]\n"), s"the subgraph has a new id\n--- written ---\n$text")
    assert(text.contains("  b --> sg\n"), s"the arrow does not end at the subgraph\n--- written ---\n$text")
    assertEquals(rt.groups.keySet, g.groups.keySet, s"--- written ---\n$text")
    assertEquals(rt.nodes.keySet, g.nodes.keySet, s"--- written ---\n$text")
    assertEquals(shown(rt), shown(g), s"--- written ---\n$text")

  // ------------------------------------------------------------------ a label that starts as a bracket or a link

  // In the text `A[/x/]`, the `[/` opens a shape of its own, and `A(-x-)` is an ellipse. A `~~~` at the start of a label
  // is a link. Real Mermaid 11.12 refuses the other texts: `A[/etc/hosts]`, `A(-5)`, `A((-5))` and `A[~~~ a]`. It also
  // refuses `A[me@example.com]`, because it reads the text before the `@` as a link id. Thus the writer must quote these
  // labels. MermaidWriterRealMermaidSpec has the same labels.
  test("a label that starts with `/`, `-` or `~~~`, or has an `@`, keeps its text and the shape of its node"):
    val labels = Vector("/etc/hosts", "/x/", "-5", "-x-", "~~~ a", "me@example.com")
    val shapes = Vector("shape=box", "shape=box, style=rounded", "shape=circle")
    val changed =
      for
        label <- labels
        shape <- shapes
        dot = s"digraph { subgraph cluster_s { label=${dotQuoted(label)}; a [$shape, label=${dotQuoted(label)}] } a -> b [label=${dotQuoted(label)}] }"
        g          = fromDot(dot)
        (text, rt) = roundTrip(g)
        if facts(rt) != facts(g)
      yield s"$shape, label ${pprint(label)}:\n  obtained: ${facts(rt)}\n  expected: ${facts(g)}\n--- written ---\n$text"
    assert(changed.isEmpty, changed.mkString("\n"))

  /** The labels of the elements, and the shape and the corners of the node `a`. */
  private def facts(g: ViewerGraph): Vector[String] =
    val a = g.nodes(NodeId("a")).attributes
    Vector(
      s"node ${shownName(g, NodeId("a"))}",
      s"shape ${a.get(Shape.attrId)} ${a.get(CornerStyle.attrId)}",
      s"group ${g.groups.keys.filter(_ != ViewerGraphElements.defaultRootId).map(shownGroupName(g, _)).mkString}",
      s"arrow ${g.arrows.values.flatMap(x => labelOf(x.attributes)).mkString}"
    )
