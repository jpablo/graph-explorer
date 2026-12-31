package org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph

import munit.{FunSuite, Location}
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{AttributeId, Attributes, GroupId, NodeId}
import upickle.default.{read, write}

/** The form of each label (`"..."` or `<...>`) in a [[SimpleGraph]]: the read of `_html`, and the merge of the forms and
  * of the own keys of a subgraph into the `dot_json` of an engine that does not give them ([[LabelForms.withFormsOf]]).
  *
  * `dot_json` of our own engine has the format of viz-js, so it is the input with no forms here.
  */
class LabelFormsSpec extends FunSuite:

  private def structure(dot: String)(using Location): SimpleGraph =
    read[SimpleGraph](ScalaGraphviz.structureJson(dot).fold(e => fail(s"setup: could not read $dot: $e"), identity))

  private def withNoForms(dot: String)(using Location): SimpleGraph =
    read[SimpleGraph](ScalaGraphviz.renderFormats(dot, Seq("dot_json")).output.getOrElse("dot_json", fail(s"setup: no JSON for $dot")))

  private def value(attrs: Attributes, key: String): Option[AttrValue] = attrs.get(AttributeId(key))

  private def html(text: String)   = Some(AttrValue(AttrEq(text, html = true)))
  private def string(text: String) = Some(AttrValue(AttrEq(text, html = false)))
  // The content check reads this value as markup, but the source can have a string.
  private def notKnown(text: String) = Some(AttrValue(text))

  // Each element has a string with a tag name and an HTML-like label with no tag. The content check is wrong for both.
  private val source =
    """digraph G {
      |  label=<title>
      |  subgraph cluster_c { label="Set<b> c"; a [label="Map<b> k", xlabel=<hello>]; b [label=<\N>] }
      |  a -> b [label=<one>, headlabel="<i> h"]
      |  a -> b [label="<b> two"]
      |}""".stripMargin

  /** The labels of [[source]] by owner and key. */
  private def labels(graph: ViewerGraph): Vector[Option[AttrValue]] =
    val arrows = graph.arrows.values.toVector.sortBy(_.seq).map(_.attributes)
    Vector(
      value(graph.elements.graphAttributes, "label"),
      value(graph.groups(GroupId("c")).attributes, "label"),
      value(graph.nodes(NodeId("a")).attributes, "label"),
      value(graph.nodes(NodeId("a")).attributes, "xlabel"),
      value(graph.nodes(NodeId("b")).attributes, "label"),
      value(arrows(0), "label"),
      value(arrows(0), "headlabel"),
      value(arrows(1), "label")
    )

  private val knownLabels = Vector(
    html("title"),
    string("Set<b> c"),
    string("Map<b> k"),
    html("hello"),
    html("\\N"),
    html("one"),
    string("<i> h"),
    string("<b> two")
  )

  // ------------------------------------------------------------ the read

  test("the structure JSON gives the form of each label"):
    assertEquals(labels(toViewerGraph(structure(source))), knownLabels)

  test("a JSON with no forms gives bare texts, and a `\\N` is the default label"):
    assertEquals(
      labels(toViewerGraph(withNoForms(source))),
      Vector(
        notKnown("title"),
        notKnown("Set<b> c"),
        notKnown("Map<b> k"),
        notKnown("hello"),
        None,
        notKnown("one"),
        notKnown("<i> h"),
        notKnown("<b> two")
      )
    )

  test("a graph keeps its forms through a write and a read, also when it has no HTML-like value"):
    for dot <- List(source, """digraph G { a [label="Map<b> k"] }""") do
      val graph = structure(dot)
      assertEquals(read[SimpleGraph](write(graph)), graph)

  test("`label=<\\N>` stays, and it is not a string: on a node, a cluster and an arrow"):
    val graph = toViewerGraph(structure("""digraph G { subgraph cluster_c { label=<\N>; a [label=<\N>] } a -> b [label=<\N>] }"""))
    assertEquals(value(graph.nodes(NodeId("a")).attributes, "label"), html("\\N"))
    assertEquals(value(graph.nodes(NodeId("b")).attributes, "label"), None)
    assertEquals(value(graph.groups(GroupId("c")).attributes, "label"), html("\\N"))
    assertEquals(graph.arrows.values.map(a => value(a.attributes, "label")).toList, List(html("\\N")))
    val text = ViewerGraph.viewerGraphToText(graph, omitInternal = true)
    assertEquals("""label=<\\N>""".r.findAllIn(text).size, 3, text)

  // ------------------------------------------------------------ the merge

  private def ownKeys(graph: SimpleGraph): Map[String, Option[Set[String]]] =
    graph.objects.getOrElse(Nil).collect { case SimpleGraphObject.Cluster(c) => c.name -> c._own }.toMap

  test("the merge gives each subgraph its own keys, and not to a subgraph with a different name"):
    val text   = "digraph G { color=red; subgraph cluster_a { color=red; style=\"\"; x } subgraph cluster_b { y } }"
    val noKeys = Map("cluster_a" -> None, "cluster_b" -> None)
    assertEquals(ownKeys(withNoForms(text)), noKeys)
    val merged = LabelForms.withFormsOf(withNoForms(text), structure(text))
    assertEquals(ownKeys(merged), Map("cluster_a" -> Some(Set("color", "style")), "cluster_b" -> Some(Set.empty[String])))
    assertEquals(merged, structure(text))
    val renamed = LabelForms.withFormsOf(withNoForms(text), structure(text.replace("cluster_a", "cluster_c")))
    assertEquals(ownKeys(renamed), Map("cluster_a" -> None, "cluster_b" -> Some(Set.empty[String])))

  // The `dot_json` of Graphviz has no `key`, the name of an arrow. Without the merge, a print of the whole text loses it.
  test("the merge gives each arrow its key, and not to an arrow with a different end"):
    def keys(graph: SimpleGraph) =
      toViewerGraph(graph).arrows.values.toVector.sortBy(_.seq).map(a => value(a.attributes, "key"))
    val text  = "digraph G { a -> b [key=x]; a -> b; b -> c [key=y] }"
    val noKey = structure("digraph G { a -> b; a -> b; b -> c }")
    assertEquals(keys(noKey), Vector(None, None, None))
    assertEquals(keys(LabelForms.withFormsOf(noKey, structure(text))), Vector(notKnown("x"), None, notKnown("y")))
    val changed = structure(text.replace("b -> c", "b -> d"))
    assertEquals(keys(LabelForms.withFormsOf(noKey, changed)), Vector(notKnown("x"), None, None))

  test("the merge gives each element the form from the structure of the same text"):
    val merged = LabelForms.withFormsOf(withNoForms(source), structure(source))
    assertEquals(labels(toViewerGraph(merged)), knownLabels)
    assertEquals(merged, structure(source))

  test("a node or a cluster with a different name gets no form, and the other elements get theirs"):
    val renamed = source.replace("a [label", "other; a [label").replace("cluster_c", "cluster_d")
    val merged  = LabelForms.withFormsOf(withNoForms(source), structure(renamed))
    val graph   = toViewerGraph(merged)
    // `other` takes the `_gvid` of `a`, and `a` takes the one of `b`.
    assertEquals(value(graph.nodes(NodeId("a")).attributes, "label"), notKnown("Map<b> k"))
    assertEquals(value(graph.nodes(NodeId("a")).attributes, "xlabel"), notKnown("hello"))
    assertEquals(value(graph.nodes(NodeId("b")).attributes, "label"), None)
    assertEquals(value(graph.groups(GroupId("c")).attributes, "label"), notKnown("Set<b> c"))
    assertEquals(value(graph.elements.graphAttributes, "label"), html("title"))

  test("an arrow with a different end gets no form, and the other arrows get theirs"):
    val changed = source.replace("a -> b [label=\"<b> two\"", "a -> x [label=\"<b> two\"")
    val merged  = LabelForms.withFormsOf(withNoForms(source), structure(changed))
    val arrows  = toViewerGraph(merged).arrows.values.toVector.sortBy(_.seq).map(_.attributes)
    assertEquals(value(arrows(0), "label"), html("one"))
    assertEquals(value(arrows(0), "headlabel"), string("<i> h"))
    assertEquals(value(arrows(1), "label"), notKnown("<b> two"))

  test("an element that the structure does not have gets no form"):
    val merged = LabelForms.withFormsOf(withNoForms(source), structure("digraph G { x }"))
    val graph  = toViewerGraph(merged)
    assertEquals(value(graph.nodes(NodeId("a")).attributes, "label"), notKnown("Map<b> k"))
    val arrows = graph.arrows.values.toVector.sortBy(_.seq).map(a => value(a.attributes, "label"))
    assertEquals(arrows, Vector(notKnown("one"), notKnown("<b> two")))
