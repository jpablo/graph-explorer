package org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.models.{AttributeId, Attributes, GroupId, NodeId}
import upickle.default.read

import scala.compiletime.constValueTuple
import scala.deriving.Mirror

/** The reader copies each typed field of a `SimpleGraph*` case class into the attributes of the viewer graph.
  *
  * A key with a typed field does not go into `extraAttrs`. Thus a typed field that the reader does not copy is lost
  * before the render, and the setting has no effect. The root reader copied only 18 of its 44 typed fields.
  *
  * The test reads the field names from the Mirror of each case class. Thus a new typed field fails this test until
  * the reader copies it, or until the list of exclusions below names it with a reason.
  */
class TypedFieldsKeptSpec extends FunSuite:

  private inline def fieldNames[T](using m: Mirror.ProductOf[T]): List[String] =
    constValueTuple[m.MirroredElemLabels].toList.map(_.toString)

  /** The value that the test gives to a field. */
  private def valueOf(field: String): String = s"v-$field"

  /** For each case class: the fields that are not attributes, and the fields that the reader does not copy on
    * purpose, with the reason.
    */
  private val rootExcluded: Map[String, String] = Map(
    "name"       -> "the id of the viewer graph",
    "directed"   -> "the graph type of the viewer graph",
    "objects"    -> "the nodes and the subgraphs",
    "edges"      -> "the arrows",
    "_defaults"  -> "the default statements; the reader puts them in `sourceDefaults` (SourceDefaultsSpec)",
    "_html"      -> "the form of the labels; the reader puts it in the value of each label",
    "extraAttrs" -> "the reader copies the keys of the map, not the field"
  )

  private val nodeExcluded: Map[String, String] = Map(
    "_gvid"      -> "a number; the reader copies it as `_gvid`",
    "name"       -> "the NodeId of the node",
    "_reach"     -> "the statements that reach the node; the reader puts them in `sourceDefaults` (SourceDefaultsSpec)",
    "_html"      -> "the form of the labels; the reader puts it in the value of each label",
    "extraAttrs" -> "the reader copies the keys of the map, not the field"
  )

  private val clusterExcluded: Map[String, String] = Map(
    "_gvid"      -> "a number; the reader copies it as `_gvid`",
    "nodes"      -> "the memberships of the nodes",
    "edges"      -> "the memberships of the arrows",
    "subgraphs"  -> "the memberships of the groups",
    "layout"     -> "a root attribute only; Graphviz ignores it on a subgraph",
    "rankdir"    -> "a root attribute only; Graphviz ignores it on a subgraph",
    "bb"         -> "a layout result; the free layout reads it from the layout JSON (ClusterLabelRoom)",
    "_html"      -> "the form of the labels; the reader puts it in the value of each label",
    "_own"       -> "the keys that the subgraph sets itself; the reader uses them to find the own values of the group",
    "extraAttrs" -> "the reader copies the keys of the map, not the field"
  )

  private val edgeExcluded: Map[String, String] = Map(
    "_gvid"      -> "a number; the reader copies it as `_gvid`",
    "tail"       -> "the source of the arrow",
    "_reach"     -> "the statements that reach the edge; the reader puts them in `sourceDefaults` (SourceDefaultsSpec)",
    "head"       -> "the target of the arrow",
    "tailport"   -> "the sourcePort of the arrow",
    "headport"   -> "the targetPort of the arrow",
    "xlp"        -> "a layout result; the free layout reads it from the layout JSON (BendRender)",
    "head_lp"    -> "a layout result; the free layout reads it from the layout JSON (BendRender)",
    "_html"      -> "the form of the labels; the reader puts it in the value of each label",
    "extraAttrs" -> "the reader copies the keys of the map, not the field"
  )

  /** A JSON object with a string value for each field that is not in `excluded`, and the `fixed` keys. */
  private def jsonWithEveryField(fields: List[String], excluded: Map[String, String], fixed: (String, ujson.Value)*) =
    val values = fields.filterNot(excluded.contains).map(f => f -> ujson.Str(valueOf(f)))
    ujson.Obj.from(values ++ fixed)

  private def text(attrs: Attributes, field: String): Option[String] =
    attrs.get(AttributeId(field)).map(_.toString.stripPrefix("\"").stripSuffix("\""))

  /** Each field that is not in `excluded` has an attribute with the value of the field in `json`. */
  private def assertEveryFieldKept(attrs: Attributes, json: ujson.Obj, fields: List[String], excluded: Map[String, String])(
      using munit.Location
  ): Unit =
    val lost = fields.filterNot(excluded.contains).filterNot(f => text(attrs, f) == json.value.get(f).map(_.str))
    assertEquals(lost, Nil, s"the reader did not copy these typed fields: ${lost.mkString(", ")}")

  private def assertExclusionsAreFields(fields: List[String], excluded: Map[String, String])(using munit.Location) =
    assertEquals(excluded.keySet -- fields, Set.empty[String], "an exclusion names no field of the case class")

  private val nodeJson =
    jsonWithEveryField(fieldNames[SimpleGraphNode], nodeExcluded, "_gvid" -> ujson.Num(0), "name" -> ujson.Str("a"))

  test("the reader of the root copies each typed field of SimpleGraph"):
    val fields = fieldNames[SimpleGraph]
    assertExclusionsAreFields(fields, rootExcluded)
    val json  = jsonWithEveryField(fields, rootExcluded, "name" -> ujson.Str("G"))
    val graph = read[SimpleGraph](json)
    assertEveryFieldKept(toViewerGraphElements(graph).graphAttributes, json, fields, rootExcluded)

  test("the reader of a node copies each typed field of SimpleGraphNode"):
    val fields = fieldNames[SimpleGraphNode]
    assertExclusionsAreFields(fields, nodeExcluded)
    val node     = read[SimpleGraphNode](nodeJson)
    val elements = toViewerGraphElements(SimpleGraph("G", objects = Some(List(SimpleGraphObject.Node(node)))))
    assertEveryFieldKept(elements.nodes(NodeId("a")).attributes, nodeJson, fields, nodeExcluded)

  test("the reader of a subgraph copies each typed field of SimpleGraphCluster"):
    val fields = fieldNames[SimpleGraphCluster]
    assertExclusionsAreFields(fields, clusterExcluded)
    val json = jsonWithEveryField(
      fields,
      clusterExcluded,
      "_gvid" -> ujson.Num(0),
      "nodes" -> ujson.Arr(),
      "name"  -> ujson.Str("cluster_x")
    )
    val cluster  = read[SimpleGraphCluster](json)
    val elements = toViewerGraphElements(SimpleGraph("G", objects = Some(List(SimpleGraphObject.Cluster(cluster)))))
    assertEquals(elements.groups.keySet.toSet, Set(GroupId("x")))
    assertEveryFieldKept(elements.groups(GroupId("x")).attributes, json, fields, clusterExcluded)

  test("the reader of an edge copies each typed field of SimpleGraphEdge"):
    val fields = fieldNames[SimpleGraphEdge]
    assertExclusionsAreFields(fields, edgeExcluded)
    val json = jsonWithEveryField(
      fields,
      edgeExcluded,
      "_gvid"    -> ujson.Num(0),
      "tail"     -> ujson.Num(0),
      "head"     -> ujson.Num(0),
      "tailport" -> ujson.Str("e"),
      "headport" -> ujson.Str("w")
    )
    val edge     = read[SimpleGraphEdge](json)
    val node     = read[SimpleGraphNode](ujson.Obj("_gvid" -> 0, "name" -> "a", "label" -> "\\N"))
    val graph    = SimpleGraph("G", objects = Some(List(SimpleGraphObject.Node(node))), edges = Some(List(edge)))
    val arrows   = toViewerGraphElements(graph).arrows.values.toList
    assertEquals(arrows.size, 1)
    val arrow = arrows.head
    assertEquals((arrow.sourcePort, arrow.targetPort), (Some("e"), Some("w")))
    assertEveryFieldKept(arrow.attributes, json, fields, edgeExcluded)

end TypedFieldsKeptSpec
