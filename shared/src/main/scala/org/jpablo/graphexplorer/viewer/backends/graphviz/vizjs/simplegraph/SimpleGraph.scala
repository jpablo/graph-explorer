package org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph

import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.SimpleGraphObject.Node
import org.jpablo.graphexplorer.viewer.graph.DefaultTarget
import upickle.default.*

/** Captures JSON keys that are not part of a case class's schema, so custom
  * attributes (e.g. `mermaid_*`) survive a DOT re-parse instead of being
  * silently dropped by the fixed-field decode. The known-key set is derived
  * from the case class itself (Mirror), so schema and capture cannot drift.
  */
private object ExtraAttrs:
  // json0-only layout keys with no schema field: never user data, never captured
  private val layoutOnlyKeys = Set("bb", "xlp")

  inline def fieldNames[T](using m: scala.deriving.Mirror.ProductOf[T]): Set[String] =
    scala.compiletime.constValueTuple[m.MirroredElemLabels].toList.map(_.toString).toSet

  /** Unknown string-valued keys of `js` (non-strings are structural: arrays, _gvid, ...). */
  def capture(js: ujson.Value, knownKeys: Set[String]): Map[String, String] =
    js.obj.iterator.collect {
      case (k, ujson.Str(v)) if !knownKeys(k) && !layoutOnlyKeys(k) => k -> v
    }.toMap

  /** Inverse of capture: fold extras back into the JSON object as plain keys. */
  def merge(js: ujson.Value, extras: Map[String, String]): ujson.Value =
    js.obj.remove("extraAttrs")
    extras.foreach((k, v) => js.obj(k) = ujson.Str(v))
    js

  /** The whole extras protocol as one ReadWriter: write = base encode + fold extras back
    * as plain keys; read = base decode + capture unknown keys. One definition shared by
    * the four SimpleGraph* companions, so the capture/merge rules cannot drift apart.
    */
  inline def readWriterWithExtras[T](
      get: T => Map[String, String],
      set: (T, Map[String, String]) => T
  )(using scala.deriving.Mirror.ProductOf[T], scala.reflect.ClassTag[T]): ReadWriter[T] =
    val knownKeys           = fieldNames[T]
    val base: ReadWriter[T] = macroRW
    readwriter[ujson.Value].bimap(
      t => merge(writeJs(t)(using base), get(t)),
      js => set(read[T](js)(using base), capture(js, knownKeys))
    )

/** Represents a single node (or vertex) in the graph.
  */
case class SimpleGraphNode(
    _gvid:  Int,
    name:   String,
    label:  String,
    pos:    Option[String] = None,
    height: Option[String] = None,
    width:  Option[String] = None,
    shape:  Option[String] = None,
    // Optional styling and attribute properties
    fontname:  Option[String] = None,
    fontsize:  Option[String] = None,
    fontcolor: Option[String] = None,
    color:     Option[String] = None,
    fillcolor: Option[String] = None,
    style:     Option[String] = None,
    penwidth:  Option[String] = None,
    // Optional geometric or record-specific properties
    rects:       Option[String] = None,
    sides:       Option[String] = None,
    peripheries: Option[String] = None,
    fixedsize:   Option[String] = None, // 'true' | 'false' | 'shape'
    regular:     Option[String] = None, // 'true' | 'false'
    orientation: Option[String] = None,
    // Optional application-specific properties
    URL:  Option[String] = None,
    area: Option[String] = None,
    // Additional missing attributes
    `class`:     Option[String] = None,
    colorscheme: Option[String] = None,
    target:      Option[String] = None,
    tooltip:     Option[String] = None,
    vertices:    Option[String] = None,
    image:       Option[String] = None,
    imagepath:   Option[String] = None,
    imagepos:    Option[String] = None,
    margin:      Option[String] = None,
    nojustify:   Option[String] = None, // 'true' | 'false'
    /** The keys with an HTML-like value (see [[LabelForms]]). None: the JSON does not give the forms. */
    _html: Option[Set[String]] = None,
    /** The default statements that reach the node: their positions in `_defaults` of the root. None: no statement reaches
      * it, or the JSON does not give the statements.
      */
    _reach: Option[Vector[Int]] = None,
    // Any attribute not named above (custom mermaid_* metadata, ...)
    extraAttrs: Map[String, String] = Map.empty
):

  /** Returns the unique identifier for this node, which is a string representation of its _gvid.
    */
  def id: String = s"node:$name"

object SimpleGraphNode:
  given ReadWriter[SimpleGraphNode] =
    ExtraAttrs.readWriterWithExtras(_.extraAttrs, (n, e) => n.copy(extraAttrs = e))

/** Represents a logical grouping of nodes and edges, often rendered as a bounding box.
  */
case class SimpleGraphCluster(
    _gvid: Int,
    name:  String,
//    bb:        String,
    nodes:     Option[List[Int]] = None,
    label:     Option[String] = None,
    edges:     Option[List[Int]] = None,
    subgraphs: Option[List[Int]] = None,
    // Optional styling and layout properties
    fontname:  Option[String] = None,
    fontsize:  Option[String] = None,
    fontcolor: Option[String] = None,
    color:     Option[String] = None,
    pencolor:  Option[String] = None,
    penwidth:  Option[String] = None,
    bgcolor:   Option[String] = None,
    fillcolor: Option[String] = None,
    style:     Option[String] = None,
    labeljust: Option[String] = None, // 'c' | 'l' | 'r'
    labelloc:  Option[String] = None, // 't' | 'b' | 'c'
    lheight:   Option[String] = None,
    lp:        Option[String] = None,
    lwidth:    Option[String] = None,
    layout:    Option[String] = None,
    normalize: Option[String] = None, // string | number
    start:     Option[String] = None, // string | number
    overlap:   Option[String] = None,
    cluster:   Option[String] = None, // 'true'
    rankdir:   Option[String] = None,
    rank:      Option[String] = None, // Added rank attribute for clusters
    splines:   Option[String] = None,
    // Additional missing attributes
    target:      Option[String] = None,
    tooltip:     Option[String] = None,
    URL:         Option[String] = None,
    `class`:     Option[String] = None,
    colorscheme: Option[String] = None,
    /** The box of the drawn cluster: `x0,y0,x1,y1` in points, with the y axis up. An empty cluster has none. A free
      * layout reads it (see `ClusterLabelRoom`).
      */
    bb: Option[String] = None,
    /** The keys with an HTML-like value (see [[LabelForms]]). None: the JSON does not give the forms. */
    _html: Option[Set[String]] = None,
    /** The keys that the subgraph sets itself, also with an empty value or with the value of its parent. None: the JSON
      * does not give them (`dot_json` and `json0`).
      */
    _own: Option[Set[String]] = None,
    // Any attribute not named above (custom mermaid_* metadata, ...)
    extraAttrs: Map[String, String] = Map.empty
)

object SimpleGraphCluster:
  given ReadWriter[SimpleGraphCluster] =
    ExtraAttrs.readWriterWithExtras(_.extraAttrs, (c, e) => c.copy(extraAttrs = e))

/** Represents a connection (or edge) between two nodes in the graph.
  */
case class SimpleGraphEdge(
    _gvid: Int,
    tail:  Int,
    head:  Int,
    pos:   Option[String] = None,
    // Optional styling and attribute properties
    id:       Option[String] = None,
    label:    Option[String] = None,
    fontname: Option[String] = None,
    fontsize: Option[String] = None,
    color:    Option[String] = None,
    penwidth: Option[String] = None,
    style:    Option[String] = None,
    // Optional layout and positioning properties
    lp:          Option[String] = None,
    len:         Option[String] = None,
    constraint:  Option[String] = None, // 'true' | 'false'
    forcelabels: Option[String] = None, // 'true' | 'false'
    // Arrow and port related properties
    headport:  Option[String] = None,
    tailport:  Option[String] = None,
    arrowhead: Option[String] = None,
    arrowtail: Option[String] = None,
    arrowsize: Option[String] = None,
    dir:       Option[String] = None, // 'both' | 'forward' | 'back' | 'none'
    // Additional missing attributes
    `class`:        Option[String] = None,
    colorscheme:    Option[String] = None,
    layer:          Option[String] = None,
    nojustify:      Option[String] = None, // 'true' | 'false'
    samehead:       Option[String] = None,
    sametail:       Option[String] = None,
    showboxes:      Option[String] = None, // 'true' | 'false'
    tail_lp:        Option[String] = None,
    tailclip:       Option[String] = None, // 'true' | 'false'
    target:         Option[String] = None,
    tooltip:        Option[String] = None,
    labeldistance:  Option[String] = None,
    labelfloat:     Option[String] = None, // 'true' | 'false'
    labelfontcolor: Option[String] = None,
    labelfontname:  Option[String] = None,
    tailtarget:     Option[String] = None,
    tailtooltip:    Option[String] = None,
    tailURL:        Option[String] = None,
    /** The center of the external label and of the head label, as `x,y` with the y axis up. A free layout reads them
      * for an arrow with bend points (see `BendRender`).
      */
    xlp:            Option[String] = None,
    head_lp:        Option[String] = None,
    /** The keys with an HTML-like value (see [[LabelForms]]). None: the JSON does not give the forms. */
    _html: Option[Set[String]] = None,
    /** The default statements that reach the edge, as for a node. */
    _reach: Option[Vector[Int]] = None,
    // Any attribute not named above (custom mermaid_* metadata, ...)
    extraAttrs: Map[String, String] = Map.empty
)

object SimpleGraphEdge:
  given ReadWriter[SimpleGraphEdge] =
    ExtraAttrs.readWriterWithExtras(_.extraAttrs, (ed, e) => ed.copy(extraAttrs = e))

/** A discriminated union type for any object that can appear in the 'objects' array. This represents either a SimpleGraphNode or
  * SimpleGraphCluster.
  */
enum SimpleGraphObject:
  case Node(node: SimpleGraphNode)
  case Cluster(cluster: SimpleGraphCluster)

object SimpleGraphObject:

  /** Reads one object with no help from the root. Only the keys tell a
    * subgraph from a node here: a subgraph has `nodes` or `cluster`. An empty
    * subgraph has neither key, so this reader gives a node for it. Thus the
    * reader of [[SimpleGraph]] uses this reader only when the root has no
    * `_subgraph_cnt` (see [[SimpleGraph.readObjects]]).
    */
  given ReadWriter[SimpleGraphObject] =
    readwriter[ujson.Value].bimap[SimpleGraphObject](
      {
        case Node(node)       => writeJs(node)
        case Cluster(cluster) => writeJs(cluster)
      },
      { jsValue =>
        if jsValue.obj.contains("nodes") || jsValue.obj.contains("cluster") then
          Cluster(read[SimpleGraphCluster](jsValue))
        else
          Node(read[SimpleGraphNode](jsValue))
      }
    )

  private[simplegraph] def isSubgraph(obj: SimpleGraphObject): Boolean = obj match
    case Cluster(_) => true
    case Node(_)    => false

/** One `node [...]` or `edge [...]` statement of the text, in the array `_defaults` of the structure JSON
  * (`Output.dotJsonStructure`).
  *
  * @param scope  the `_gvid` of the subgraph whose body has the statement. None: the root graph.
  * @param values the values of the statement, also the empty ones.
  * @param _html  the keys with an HTML-like value.
  * @param beforeGroup the `_gvid` of the next child subgraph of the scope. None: no child subgraph comes after it.
  * @param beforeNode  the `_gvid` of the next new node. None: no new node comes after it. The two are 0 when nothing of the
  *                    scope comes before the statement.
  */
case class SimpleGraphDefault(
    target:      DefaultTarget,
    values:      Map[String, String],
    scope:       Option[Int] = None,
    _html:       Set[String] = Set.empty,
    beforeGroup: Option[Int] = None,
    beforeNode:  Option[Int] = None
) derives ReadWriter

/** The root object of the graph data structure, encompassing all elements of the graph.
  *
  * This is the structure created by Viz.js when using the "json0" output format.
  *
  * viz.renderFormats(dotText, js.Array("json0"))
  *
  * In this representation, each element has the values of the default statements (`node [...]` and `edge [...]`). Only the
  * structure JSON of our engine also has the statements (see `_defaults`).
  */
case class SimpleGraph(
    name:     String,
    directed: Boolean = true,
//    strict:        Boolean = false,
//    bb:            String = "",
//    _subgraph_cnt: Int = 0.0,
    objects: Option[List[SimpleGraphObject]] = None,
    edges:   Option[List[SimpleGraphEdge]] = None,
    // Optional root graph properties
    fontname:  Option[String] = None,
    fontsize:  Option[String] = None,
    label:     Option[String] = None,
    labelloc:  Option[String] = None, // 't' | 'b' | 'c'
    lp:        Option[String] = None,
    lheight:   Option[String] = None,
    lwidth:    Option[String] = None,
    rankdir:   Option[String] = None,
    layout:    Option[String] = None,
    bgcolor:   Option[String] = None,
    nodesep:   Option[String] = None,
    pad:       Option[String] = None,
    ranksep:   Option[String] = None,
    ratio:     Option[String] = None,
    splines:   Option[String] = None,
    overlap:   Option[String] = None,
    normalize: Option[String] = None, // string | number
    start:     Option[String] = None, // string | number
    // Additional missing attributes
    beautify:           Option[String] = None, // 'true' | 'false'
    Damping:            Option[String] = None,
    defaultdist:        Option[String] = None,
    dim:                Option[String] = None,
    dimen:              Option[String] = None,
    diredgeconstraints: Option[String] = None, // 'true' | 'false' | 'hier'
    dpi:                Option[String] = None,
    epsilon:            Option[String] = None,
    esep:               Option[String] = None,
    fontnames:          Option[String] = None,
    fontpath:           Option[String] = None,
    K:                  Option[String] = None,
    label_scheme:       Option[String] = None, // 'true' | 'false'
    labeljust:          Option[String] = None, // 'c' | 'l' | 'r'
    landscape:          Option[String] = None, // 'true' | 'false'
    layerlistsep:       Option[String] = None,
    layers:             Option[String] = None,
    layerselect:        Option[String] = None,
    layersep:           Option[String] = None,
    nojustify:          Option[String] = None, // 'true' | 'false'
    notranslate:        Option[String] = None, // 'true' | 'false'
    target:             Option[String] = None,
    TBbalance:          Option[String] = None,
    tooltip:            Option[String] = None,
    truecolor:          Option[String] = None, // 'true' | 'false'
    URL:                Option[String] = None,
    /** The keys with an HTML-like value (see [[LabelForms]]). None: the JSON does not give the forms. */
    _html: Option[Set[String]] = None,
    /** The default statements of the text, in text order. None: the JSON does not give them (`dot_json` and `json0`). */
    _defaults: Option[Vector[SimpleGraphDefault]] = None,
    // Any attribute not named above (custom mermaid_* metadata, ...)
    extraAttrs: Map[String, String] = Map.empty
):
  def nodes: List[SimpleGraphNode] =
    objects match
      case Some(objs) => objs.collect { case Node(n) => n }
      case None       => Nil

object SimpleGraph:
  val minimal = SimpleGraph("G")

  private val SubgraphCountKey = "_subgraph_cnt"
  private val ObjectsKey       = "objects"

  /** The fields of the root. `objects` uses the reader of [[SimpleGraphObject]]. */
  private val fieldsReadWriter: ReadWriter[SimpleGraph] =
    ExtraAttrs.readWriterWithExtras(_.extraAttrs, (g, e) => g.copy(extraAttrs = e))

  /** Graphviz writes each subgraph in `objects` before the nodes, and the root
    * key `_subgraph_cnt` gives the number of subgraphs. Graphviz writes `nodes`
    * only for a subgraph that has nodes. Thus only the position tells an empty
    * subgraph from a node.
    *
    * The first `subgraphCount` objects are subgraphs, and the other objects
    * are nodes. The keys of an object do not change this. Thus an empty
    * subgraph is a subgraph, and a node with a `nodes` attribute is a node.
    */
  private[simplegraph] def readObjects(objects: ujson.Value, subgraphCount: Int): Option[List[SimpleGraphObject]] =
    Option.unless(objects.isNull):
      objects.arr.iterator.zipWithIndex.map { (obj, index) =>
        if index < subgraphCount then SimpleGraphObject.Cluster(read[SimpleGraphCluster](obj))
        else SimpleGraphObject.Node(read[SimpleGraphNode](obj))
      }.toList

  /** The reader uses the position of each object when the root has
    * `_subgraph_cnt` (see [[readObjects]]). When the root has no
    * `_subgraph_cnt`, the reader of [[SimpleGraphObject]] uses the keys of each
    * object.
    *
    * The writer puts the subgraphs before the nodes and writes
    * `_subgraph_cnt`, as Graphviz does. Thus a read of the written JSON gives
    * the same subgraphs, also an empty subgraph.
    *
    * A root with `_html` says that the JSON gives the form of each value. Then
    * an element with no `_html` has no HTML-like value
    * (`Output.dotJsonStructure`).
    */
  given ReadWriter[SimpleGraph] =
    readwriter[ujson.Value].bimap[SimpleGraph](
      { graph =>
        val (subgraphs, nodes) = graph.objects.getOrElse(Nil).partition(SimpleGraphObject.isSubgraph)
        val ordered            = graph.copy(objects = graph.objects.map(_ => subgraphs ++ nodes))
        val js                 = writeJs(ordered)(using fieldsReadWriter)
        js.obj(SubgraphCountKey) = ujson.Num(subgraphs.size.toDouble)
        js
      },
      { js =>
        val graph = js.obj.get(SubgraphCountKey).flatMap(_.numOpt) match
          case None => read[SimpleGraph](js)(using fieldsReadWriter)
          case Some(subgraphCount) =>
            // A copy of the root with no `objects`: the input stays unchanged.
            val fields = ujson.Obj.from(js.obj.iterator.filterNot((key, _) => key == ObjectsKey))
            read[SimpleGraph](fields)(using fieldsReadWriter)
              .copy(objects = js.obj.get(ObjectsKey).flatMap(readObjects(_, subgraphCount.toInt)))
        if graph._html.isDefined then LabelForms.absentIsString(graph) else graph
      }
    )
