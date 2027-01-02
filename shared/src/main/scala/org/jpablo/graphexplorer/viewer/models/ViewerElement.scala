package org.jpablo.graphexplorer.viewer.models

import com.softwaremill.quicklens.*
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.MermaidStateTypeAttr
import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabels, RecordTree}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{
  Cluster,
  ClusterLabelLoc,
  HeadPort,
  Id,
  Label,
  LabelJust,
  SameHead,
  SameTail,
  Shape,
  TailClip,
  TailLp,
  TailPort,
  TailTarget,
  TailTooltip,
  TailURL
}
import org.jpablo.graphexplorer.viewer.models.Arrow.{sequenceSeparator, titleIdSeparator}
import org.jpablo.graphexplorer.viewer.models.ViewerElement.idAttributeKey
import upickle.default.*

import scala.annotation.tailrec

type ViewerKind = Option[String]

/** Internal representation of graphical elements in the viewer (nodes, arrows, groups).
  */
sealed trait ViewerElement:
  def id: ElementId

  def attributes: Attributes

  def label: AttrValue =
    attributes.values.getOrElse(Label.attrId, AttrValue.empty)

  def idAttr: AttrValue =
    attributes.values.getOrElse(idAttributeKey, AttrValue.empty)

object ViewerElement:
  val idAttributeKey = Id.attrId

// ------------------
//      Nodes
// ------------------

case class ViewerNode private (
    override val id: NodeId,
    attributes:      Attributes = Attributes.empty,
    kind:            ViewerKind = None
) extends ViewerElement derives ReadWriter:
  def modifyAttrs = this.modify(_.attributes)

  /** The label that the node shows: its own label, else the default label of the graph (`node [label=...]`).
    *
    * `defaults` are the `node [...]` attributes of the graph. An empty label counts as no label, because an earlier
    * version of the app gave an empty label to a new node with no text. Files with such nodes still exist. The result is
    * empty when neither has a label: then the node shows `\N`.
    */
  def shownLabel(defaults: Attributes): AttrValue =
    Some(label).filter(_.toString.nonEmpty)
      .orElse(defaults.get(Label.attrId).filter(_.toString.nonEmpty))
      .getOrElse(AttrValue.empty)

  /** The text of a plain label that the node shows ([[shownLabel]]). `\N` is the id of the node, as in Graphviz, and
    * a node with no label shows its id. Combine into Record and Combine into Table use this one rule.
    */
  def shownText(defaults: Attributes): String =
    val raw = shownLabel(defaults).toString
    if raw.isEmpty then id.value else raw.replace("\\N", id.value)

  /** True for the shapes `record` and `Mrecord`: the label is record syntax. */
  def isRecord: Boolean =
    attributes.get(Shape).map(_.toString).exists(shape => shape == "record" || shape == "Mrecord")

  /** The label that the canvas draws, in the stored form. The Edit Label dialog shows it.
    *
    * `defaults` are the `node [...]` attributes of the graph. The label is the own label, else the default label, else
    * the name of the node.
    *
    * The own label and the default label keep each escape, also `\N`: the dialog shows them as they are in the source, so
    * that an edit keeps them.
    *
    * A node with no label shows its name, and not `\N`. A plain label gets the raw name, because Graphviz reads the
    * escapes of the name. A record gets the name with the escapes of the record syntax.
    *
    * [[shownLabel]] and [[shownText]] are the rule of Combine, and they differ from this one:
    *   - Here, an empty label is a label: the canvas draws no text for it. For Combine, it counts as no label, because
    *     an earlier version of the app gave an empty label to a new node with no text.
    *   - Here, `\N` stays. For Combine, it becomes the name.
    *
    * A Mermaid state with a kind (start, end, fork, join, choice) shows no name. With no own label, its label is empty.
    * The shape `point` draws no text, but this function does not read the shape, and gives the label of the node.
    */
  def drawnLabel(defaults: Attributes): AttrValue =
    attributes.get(Label).getOrElse:
      if attributes.contains(MermaidStateTypeAttr) then AttrValue.empty
      else
        // The name is a string, also when it has a tag in it (`List<b>`).
        val name = if isRecord then RecordTree.storedText(id.value) else id.value
        defaults.get(Label).getOrElse(HtmlLabels.labelValue(name, html = false))

  /** The label of a record node, in record syntax. The operations on record cells read it.
    *
    * `defaults` are the `node [...]` attributes of the graph. The label is the own label, also when it is empty, else
    * the default label. A record with neither shows its name in one cell, so `|`, `<` and `{` of the name get escapes.
    *
    * An explicit `\N` stays, because the cell text shows it ([[RecordTree.displayText]]).
    * A missing label gives the name and not `\N`, because Mermaid does not know `\N`.
    */
  def recordLabel(defaults: Attributes): String =
    attributes.get(Label).orElse(defaults.get(Label)).fold(RecordTree.storedText(id.value))(_.toString)

object ViewerNode:

  /** A node with only the given attributes. With no `label` in them, the node has no label, and the canvas shows the
    * default label or the id (see [[ViewerNode.drawnLabel]]). An empty label is a different value: the canvas then shows
    * no text.
    */
  def nodeNoDefaults(nodeId: NodeId, attributes: Attributes = Attributes.empty) =
    ViewerNode(nodeId, attributes)

  def nodeWithId(nodeIdOrString: NodeId | String, attrs: (String, String)*) =
    val nodeId =
      nodeIdOrString match
        case id: NodeId  => id
        case str: String => NodeId(str)
    nodeId -> nodeNoDefaults(nodeId, Attributes.of(attrs*))

// ------------------
//      Arrows
// ------------------

enum ArrowDirection derives CanEqual:
  case forward, backward

  def isForward = this == forward

enum ArrowEndpointId derives CanEqual:
  case SourceId(nodeId: NodeId)
  case TargetId(nodeId: NodeId)

case class Arrow(
    source:     NodeId,
    target:     NodeId,
    attributes: Attributes = Attributes.empty,
    sourcePort: Option[String] = None,
    targetPort: Option[String] = None,
    seq:        Int = 1
) extends ViewerElement derives ReadWriter:

  def modifyAttrs = this.modify(_.attributes)

  // Re-create the string used by graphviz in the `<title>` element of the SVG.
  override val id: ArrowId =
    val sp = sourcePort.map(":" + _).getOrElse("")
    val tp = targetPort.map(":" + _).getOrElse("")
    ArrowId(s"${source.value}$sp$titleIdSeparator${target.value}$tp$sequenceSeparator$seq")

  /** This arrow with the first `seq`, from its own `seq` up, that gives an id that is not in `taken`. The result is this
    * arrow when its id is free.
    *
    * The map of the arrows holds one arrow for each id. Thus an edit that gives an arrow a new id uses this method, else
    * the arrow can replace a different arrow. The check uses the id and not the ends, because two different pairs of ends
    * can give the same id. Example: an arrow from the node `"r:p"`, and an arrow from the cell `p` of the node `r`.
    */
  @tailrec
  final def withFreeId(taken: Set[ArrowId]): Arrow =
    if taken.contains(id) then copy(seq = seq + 1).withFreeId(taken) else this

  def toSvg: String = s"arrow:$id"

  def endpoints = Seq(source, target)

  // A port has two homes. The import fills in the structural `sourcePort`/`targetPort`, and `id`
  // uses it. The toolbar edits the `tailport`/`headport` attribute. Only the import makes the
  // structural port, thus the attribute is the newer of the two, and it wins. The DOT writer
  // writes this port, and Graphviz draws the end there.
  //
  // The attribute, when it is set, holds the whole drawn port: the cell and the compass point
  // (see `ArrowPort`). An empty attribute value means "no port". A toolbar edit changes only the
  // attribute, thus `id` does not change. Some commands change the node or the cell of an end: a
  // move of the end, a reverse, a combine, a split, a rename. Such a command sets the structural
  // port and removes the attribute.

  /** The port that the source end uses: the `tailport` attribute, or else [[sourcePort]]. */
  def drawnSourcePort: Option[String] = Arrow.drawnPort(attributes.values.get(TailPort.attrId), sourcePort)

  /** The port that the target end uses: the `headport` attribute, or else [[targetPort]]. */
  def drawnTargetPort: Option[String] = Arrow.drawnPort(attributes.values.get(HeadPort.attrId), targetPort)

  /** The cell and the compass point of [[drawnSourcePort]]. */
  def drawnSourceArrowPort: ArrowPort = ArrowPort.parse(drawnSourcePort)

  /** The cell and the compass point of [[drawnTargetPort]]. */
  def drawnTargetArrowPort: ArrowPort = ArrowPort.parse(drawnTargetPort)

  /** The arrow with `port` as the structural source port and with no `tailport` attribute. The `id` can change. */
  def withSourcePort(port: ArrowPort): Arrow =
    copy(sourcePort = port.render, attributes = attributes - TailPort.attrId)

  /** The arrow with `port` as the structural target port and with no `headport` attribute. The `id` can change. */
  def withTargetPort(port: ArrowPort): Arrow =
    copy(targetPort = port.render, attributes = attributes - HeadPort.attrId)

  /** The arrow that draws its source end at `port`, with the same `id`. When `port` is the structural port, the
    * arrow has no `tailport` attribute.
    */
  def withDrawnSourcePort(port: ArrowPort): Arrow =
    copy(attributes = Arrow.drawnPortAttr(attributes, TailPort.attrId, port, sourcePort))

  /** The arrow that draws its target end at `port`, with the same `id`. When `port` is the structural port, the
    * arrow has no `headport` attribute.
    */
  def withDrawnTargetPort(port: ArrowPort): Arrow =
    copy(attributes = Arrow.drawnPortAttr(attributes, HeadPort.attrId, port, targetPort))

  /** The endpoint that is not `n` (for a self-loop, `n` itself). */
  def otherEnd(n: NodeId): NodeId = if source == n then target else source
end Arrow

object Arrow:

  given SequenceGenerator = new DefaultSequenceGenerator()

  private def drawnPort(attr: Option[AttrValue], structural: Option[String]): Option[String] =
    attr match
      case Some(v) => Some(v.toString).filter(_.nonEmpty)
      case None    => structural

  private def drawnPortAttr(attrs: Attributes, key: AttributeId, port: ArrowPort, structural: Option[String]): Attributes =
    if port.render == structural then attrs - key
    else attrs + (key -> AttrValue(port.render.getOrElse("")))

  /** The attributes about the node at one end of an arrow: the key for the tail, and the key for the head.
    *
    * The shapes (`arrowhead`, `arrowtail`, `dir`, `tailmarker`) are not here, because they are about the direction. The
    * ports are not here, because the id of an arrow contains them (see [[Arrow.withSourcePort]]).
    */
  private val endKeys: List[(AttributeId, AttributeId)] = List(
    AttributeId("taillabel") -> AttributeId("headlabel"),
    AttributeId("ltail")     -> AttributeId("lhead"),
    TailClip.attrId          -> AttributeId("headclip"),
    SameTail.attrId          -> SameHead.attrId,
    TailURL.attrId           -> AttributeId("headURL"),
    AttributeId("tailhref")  -> AttributeId("headhref"),
    TailTarget.attrId        -> AttributeId("headtarget"),
    TailTooltip.attrId       -> AttributeId("headtooltip"),
    TailLp.attrId            -> AttributeId("head_lp")
  )

  // Each key is in one pair only. Thus two different keys stay different, and the exchange loses no value.
  private val otherEndKey: Map[AttributeId, AttributeId] = (endKeys ++ endKeys.map(_.swap)).toMap

  /** `attributes` with each value of one end at the other end. Example: `taillabel=1` becomes `headlabel=1`.
    *
    * The order, the values, and all other keys stay the same. A second exchange gives `attributes` back.
    */
  def exchangeEnds(attributes: Attributes): Attributes =
    Attributes(attributes.values.map((key, value) => otherEndKey.getOrElse(key, key) -> value))

  val titleIdSeparator  = "->"
  val sequenceSeparator = "/"

  def nextArrow(
      t:          (String, String),
      attrs:      Attributes = Attributes.empty,
      sourcePort: Option[String] = None,
      targetPort: Option[String] = None
  )(using seq: SequenceGenerator): Arrow =
    arrow(t, attrs, sourcePort, targetPort, seq.nextSequence())

  def arrow(
      t:          (String, String),
      attrs:      Attributes = Attributes.empty,
      sourcePort: Option[String] = None,
      targetPort: Option[String] = None,
      seq:        Int
  ): Arrow =
    new Arrow(NodeId(t._1), NodeId(t._2), attrs, sourcePort, targetPort, seq)

  def arrow(s: NodeId, t: NodeId) =
    val a = Arrow(s, t)
    a.id -> a

  val arrowId = raw"arrow:(.+)".r

  def fromSvg(idAttr: String): Option[ArrowId] =
    idAttr match
      case arrowId(id) => Some(ArrowId(id))
      case _           => None

end Arrow

// -----------------
//     groups
// -----------------

case class ViewerGroup private (
    override val id: GroupId,
    attributes:      Attributes = Attributes.empty
) extends ViewerElement derives CanEqual, ReadWriter:
  def modifyAttrs = this.modify(_.attributes)

object ViewerGroup:

  /** The values that the app gives to a new group. A label is not one of them, because these two are different:
    *   - No `label`: no person gave a title. Mermaid shows the id. Graphviz shows the label of the parent or of the
    *     diagram, and never the id.
    *   - An empty label: the title is empty, and the canvas shows no title.
    *
    * Code that needs an empty label gives it.
    */
  val defaultGroupAttributes: Attributes =
    Attributes.of(
      ClusterLabelLoc -> ClusterLabelLoc.default,
      LabelJust       -> LabelJust.default,
      Cluster         -> true
    )

  def group(
      groupId:    GroupId,
      attributes: Attributes = Attributes.empty
  ) =
    // The label goes before the default values, because the DOT text has the attributes in this order.
    val label = Attributes(Map.from(attributes.get(Label).map(Label.attrId -> _)))
    ViewerGroup(groupId, label ++ defaultGroupAttributes ++ attributes)

  /** A group with only the given attributes. The DOT reader uses it: a subgraph keeps only its own values, and the
    * values that it does not set come from its parent.
    */
  def groupNoDefaults(groupId: GroupId, attributes: Attributes = Attributes.empty) =
    ViewerGroup(groupId, attributes)

  def empty(groupId: GroupId) = ViewerGroup(groupId)

  def groupWithId(groupId: GroupId) =
    groupId -> group(groupId)

end ViewerGroup
