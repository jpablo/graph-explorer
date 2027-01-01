package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabels, RecordTree}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, Shape, Rankdir}
import org.jpablo.graphexplorer.viewer.models.*
import scala.collection.immutable.VectorMap

trait CombineNodesOps:
  this: ViewerGraph =>

  /** Applies `transform` to each arrow, and gives the new map of the arrows and the new `elements.arrowMemberships`. Each
    * arrow keeps its place in the map and its group, also when its id changes (see `ViewerGraph.rekeyArrowMembership`).
    *
    * No arrow replaces a different arrow ([[CollapseOps.withFreeIds]]). An arrow with new ends can lose its `key` (see
    * `ViewerGraph.withFreeNames`).
    */
  private def remapArrows(transform: Arrow => Arrow): (Map[ArrowId, Arrow], Map[ArrowId, GroupId]) =
    val arrowRemap         = CollapseOps.withFreeIds(arrows.toVector.map((oldId, arrow) => oldId -> transform(arrow)))
    val remapped           = VectorMap.from(arrowRemap.map((_, a) => a.id -> a))
    val idRemap            = arrowRemap.map((oldId, a) => oldId -> a.id).toMap
    val rekeyedMemberships = elements.arrowMemberships.flatMap((oldId, g) => idRemap.get(oldId).map(_ -> g))
    (withFreeNames(remapped, idRemap), rekeyedMemberships)

  /** `arrow` with each end at a node of `cells` moved to `newNodeId`, at the cell of that node. The end keeps the
    * compass point of its drawn port (see `Arrow.drawnSourcePort`), and loses the port attribute.
    */
  private def toCells(arrow: Arrow, newNodeId: NodeId, cells: Map[NodeId, String]): Arrow =
    val withSource = cells.get(arrow.source).fold(arrow): cell =>
      arrow.copy(source = newNodeId).withSourcePort(ArrowPort(Some(cell), arrow.drawnSourceArrowPort.compass))
    cells.get(withSource.target).fold(withSource): cell =>
      withSource.copy(target = newNodeId).withTargetPort(ArrowPort(Some(cell), withSource.drawnTargetArrowPort.compass))

  /** `arrow` with each end at `nodeId` moved to the node of the cell of its drawn port (`nodeOf`, which gets `""` for
    * an end with no cell). The end keeps the compass point of its drawn port, and loses the port attribute.
    */
  private def fromCells(arrow: Arrow, nodeId: NodeId, nodeOf: String => NodeId): Arrow =
    def end(port: ArrowPort): (NodeId, ArrowPort) = (nodeOf(port.cell.getOrElse("")), ArrowPort(None, port.compass))
    val withSource =
      if arrow.source != nodeId then arrow
      else
        val (node, port) = end(arrow.drawnSourceArrowPort)
        arrow.copy(source = node).withSourcePort(port)
    if withSource.target != nodeId then withSource
    else
      val (node, port) = end(withSource.drawnTargetArrowPort)
      withSource.copy(target = node).withTargetPort(port)

  /** Checks if the given nodes can be combined into a record node.
    * Nodes can be combined if they all belong to the same group (or all have no group).
    */
  def canCombineNodes(nodeIds: Set[NodeId]): Boolean =
    if nodeIds.size < 2 then false
    else
      val groups = nodeIds.map(memberships.get)
      groups.size == 1  // All nodes have the same group (or all have None)

  /** Combines multiple nodes into a single record node, preserving all edges.
    *
    * @param nodeIds Set of node IDs to combine
    * @return Updated ViewerGraph with the nodes combined into a record node
    */
  def combineIntoRecord(nodeIds: Set[NodeId]): ViewerGraph =
    if !canCombineNodes(nodeIds) then
      this  // Return unchanged if nodes cannot be combined
    else
      val nodesToCombine = nodeIds.flatMap(getNode).toSeq
      if nodesToCombine.size != nodeIds.size then
        this  // Some nodes not found, return unchanged
      else
        val newNodeId = nextNodeId()

        // Get the graph's rankdir to determine optimal record orientation
        val rankdir = elements.graphAttributes.values
          .get(Rankdir.attrId)
          .flatMap(attr => Rankdir.values.find(_.toString == attr.toString))
          .getOrElse(Rankdir.TB)

        val recordLabel = createRecordLabel(nodesToCombine, rankdir)

        // Get the group membership of the original nodes (they all have the same)
        val groupMembership = memberships.get(nodesToCombine.head.id)

        // Create the new record node
        val newNode = this.newNode(
          newNodeId,
          groupMembership,
          Attributes.of(Shape -> Shape.record) + (Label.attrId -> HtmlLabels.labelValue(recordLabel, html = false))
        )

        // Create port mapping: original node ID -> port name
        val portMapping: Map[NodeId, String] = nodesToCombine.zipWithIndex.map { case (node, idx) =>
          node.id -> s"f$idx"
        }.toMap

        // Remap all edges; cluster ownership survives the id change (remapArrows).
        // An end of a combined node goes to the cell of the node, and keeps the
        // compass point of its drawn port.
        val (remappedArrows, updatedArrowMemberships) = remapArrows { arrow =>
          toCells(arrow, newNodeId, portMapping)
        }

        // Build the new graph
        val updatedNodes = (nodes -- nodeIds) + (newNodeId -> newNode)
        val updatedMemberships = (memberships -- nodeIds) ++ groupMembership.map(g => newNodeId -> g)

        copy(
          elements = elements.copy(
            nodes = updatedNodes,
            arrows = remappedArrows,
            memberships = updatedMemberships,
            arrowMemberships = updatedArrowMemberships
          )
        )

  /** Combines nodes into one table node that keeps the style of each node ([[TableStack]]).
    *
    * Each node becomes one cell, in the order of `nodeIds`. `vertical` puts each cell in a row of its own, else all
    * cells are in one row. Each arrow of a combined node ends at the port of its cell. The same rules as for a record
    * apply: at least two nodes, all in the same group.
    */
  def combineIntoTable(nodeIds: Seq[NodeId], vertical: Boolean): ViewerGraph =
    val ids = nodeIds.distinct
    if !canCombineNodes(ids.toSet) then this
    else
      val combined = ids.flatMap(getNode)
      if combined.size != ids.size then this
      else
        val newNodeId = nextNodeId()
        val ports     = TableStack.portNames(ids)
        val markup    = TableStack.markup(combined.map(node => ports(node.id) -> node), vertical, elements.defaultNodeAttributes)
        val newNode   = ViewerNode.nodeNoDefaults(newNodeId, TableStack.nodeAttributes(markup))
        val group     = memberships.get(ids.head)

        // An arrow of a combined node ends at the port of its cell; cluster ownership survives the id change.
        val (remappedArrows, updatedArrowMemberships) = remapArrows: arrow =>
          toCells(arrow, newNodeId, ports)

        copy(
          elements = elements.copy(
            nodes = (nodes -- ids) + (newNodeId -> newNode),
            arrows = remappedArrows,
            memberships = (memberships -- ids) ++ group.map(newNodeId -> _),
            arrowMemberships = updatedArrowMemberships
          )
        )

  /** True when the node is a table that a split can take apart: one column or one row, with a port on each cell. */
  def canSplitTable(nodeId: NodeId): Boolean =
    getNode(nodeId).flatMap(TableStack.cells).isDefined

  /** Splits a table node back into one node for each cell ([[TableStack.cells]]).
    *
    * A node gets the port of its cell as its id when that id is free, so a split after a combine gives the old ids
    * back. An arrow that ends at a port goes to the node of that cell, and an arrow with no known port goes to the
    * first node, as for a record.
    */
  def splitTableNode(nodeId: NodeId): ViewerGraph =
    (getNode(nodeId), getNode(nodeId).flatMap(TableStack.cells)) match
      case (Some(_), Some(cells)) if cells.nonEmpty =>
        val taken    = nodes.keySet - nodeId
        val freshIds = newNodeIds()
        val ids = cells.foldLeft(Vector.empty[NodeId]): (done, cell) =>
          val fromPort = cell.port.map(NodeId(_)).filter(id => !taken.contains(id) && !done.contains(id))
          done :+ fromPort.getOrElse(freshIds.find(id => !done.contains(id) && id != nodeId).get)
        val newNodes = ids.zip(cells).map((id, cell) => id -> ViewerNode.nodeNoDefaults(id, cell.attributes))
        val byPort   = cells.zip(ids).flatMap((cell, id) => cell.port.map(_ -> id)).toMap
        val first    = ids.head
        val group    = memberships.get(nodeId)

        val (remappedArrows, updatedArrowMemberships) = remapArrows: arrow =>
          fromCells(arrow, nodeId, cell => byPort.get(cell).getOrElse(first))

        copy(
          elements = elements.copy(
            nodes = (nodes - nodeId) ++ newNodes,
            arrows = remappedArrows,
            memberships = (memberships - nodeId) ++ group.map(g => ids.map(_ -> g)).getOrElse(Nil),
            arrowMemberships = updatedArrowMemberships
          )
        )
      case _ => this

  /** Creates a record label string from a sequence of nodes.
    * For space optimization, uses opposite orientation from graph:
    * - TB/BT graphs: wraps in {} for vertical stacking (saves horizontal space)
    * - LR/RL graphs: no wrapping for horizontal stacking (saves vertical space)
    *
    * Each field has the text that its node shows ([[ViewerNode.shownText]]): a node with no label gives its id, and
    * `\N` is the id of that node. A record field cannot hold an HTML label, so the field gets the markup as text.
    */
  private def createRecordLabel(nodes: Seq[ViewerNode], rankdir: Rankdir): String =
    val defaults = elements.defaultNodeAttributes
    val fields: Vector[RecordTree] = nodes.zipWithIndex.map { case (node, idx) =>
      val text = node.shownLabel(defaults).value match
        case eq: AttrEq if eq.html => eq.value
        case _                     => node.shownText(defaults)
      RecordTree.Leaf(Some(s"f$idx"), RecordTree.storedText(text))
    }.toVector

    // For TB/BT graphs, wrap in {} to force vertical stacking
    // For LR/RL graphs, keep horizontal (default behavior)
    val root = rankdir match
      case Rankdir.TB | Rankdir.BT => RecordTree.Group(None, Vector(RecordTree.Group(None, fields)))
      case Rankdir.LR | Rankdir.RL => RecordTree.Group(None, fields)
    RecordTree.serialize(root)

  /** Checks if a node is a record node (has shape=record or shape=Mrecord). */
  def isRecordNode(nodeId: NodeId): Boolean =
    getNode(nodeId).exists(_.isRecord)

  /** Checks if the given node can be split (is a record node). */
  def canSplitRecord(nodeId: NodeId): Boolean = isRecordNode(nodeId)

  /** Splits a record node back into individual nodes, preserving all edges.
    *
    * @param nodeId ID of the record node to split
    * @return Updated ViewerGraph with the record split into individual nodes
    */
  def splitRecordNode(nodeId: NodeId): ViewerGraph =
    if !canSplitRecord(nodeId) then
      this  // Return unchanged if not a record node
    else
      getNode(nodeId) match
        case None => this  // Node not found
        case Some(recordNode) =>
          val recordLabel = recordNode.label.toString
          // Every leaf becomes a node, positionally, nested groups flattened in
          // field order. Empty fields are KEPT: dropping one would misalign the
          // positional f<index> fallback below and re-home edges wrongly.
          val recordLeaves = RecordTree.leaves(RecordTree.parse(recordLabel))

          if recordLeaves.forall(_.text.isEmpty) then
            this  // Nothing meaningful to split into, return unchanged
          else
            // Get the group membership of the record node
            val groupMembership = memberships.get(nodeId)

            // Create new nodes for each field. The ids do not depend on an earlier
            // command on this graph (newNodeIds).
            val freshIds = newNodeIds()
            val newNodes = recordLeaves.map { leaf =>
              val newId = freshIds.next()
              val text  = HtmlLabels.labelValue(RecordTree.unescapeSpecials(leaf.text), html = false)
              newId -> newNode(newId, groupMembership, Attributes(Map(Label.attrId -> text)))
            }

            // Reverse port mapping: the label's REAL port names win; positional
            // f<index> names fill the gaps so hand-edited ports still resolve.
            val portToNodeMap: Map[String, NodeId] =
              val positional = newNodes.zipWithIndex.map { case ((newId, _), idx) => s"f$idx" -> newId }
              val real       = recordLeaves.zip(newNodes).flatMap { case (leaf, (newId, _)) => leaf.port.map(_ -> newId) }
              (positional ++ real).toMap

            // Fallback for edges that touch the record without a resolvable port
            // (a port-less edge, or a port name not present because the label was
            // hand-authored). The record node is deleted below, so anything pointing
            // at it must be re-homed to a real field node — the first one — instead
            // of the now-nonexistent record id.
            val firstNewNodeId = newNodes.head._1

            // Remap all edges; cluster ownership survives the id change (remapArrows).
            // An end goes to the node of the cell of its drawn port, and keeps the
            // compass point of that port.
            val (remappedArrows, updatedArrowMemberships) = remapArrows { arrow =>
              fromCells(arrow, nodeId, cell => portToNodeMap.getOrElse(cell, firstNewNodeId))
            }

            // Build the new graph
            val updatedNodes = (nodes - nodeId) ++ newNodes.map { case (id, node) => id -> node }
            val updatedMemberships = (memberships - nodeId) ++
              groupMembership.map(g => newNodes.map { case (id, _) => id -> g }).getOrElse(Map.empty)

            copy(
              elements = elements.copy(
                nodes = updatedNodes,
                arrows = remappedArrows,
                memberships = updatedMemberships,
                arrowMemberships = updatedArrowMemberships
              )
            )

  /** Replaces the label of a record node — the single write path for cell-level
    * (structured) record edits, which parse/serialize through [[RecordTree]].
    * Record syntax is a string, also with a port that has the name of a tag (`<b>`).
    */
  def withRecordLabel(nodeId: NodeId, newLabel: String): ViewerGraph =
    getNode(nodeId) match
      case Some(node) if isRecordNode(nodeId) =>
        val label       = HtmlLabels.labelValue(newLabel, html = false)
        val updatedNode = ViewerNode.nodeNoDefaults(node.id, node.attributes + (Label.attrId -> label))
        copy(elements = elements.copy(nodes = nodes.updated(nodeId, updatedNode)))
      case _ => this

  /** Re-points every edge endpoint that names `oldPort` on `nodeId` at
    * `newPort` (or drops the port when `newPort` is None).
    *
    * A port name lives in the LABEL but is referenced by edges, so renaming it
    * without this leaves `node:port` endpoints pointing at a cell that no
    * longer exists — the edge silently re-anchors to the whole node. Arrow ids
    * embed their ports, so this goes through `remapArrows`, which carries
    * cluster ownership across the id change.
    */
  def renamePort(nodeId: NodeId, oldPort: String, newPort: Option[String]): ViewerGraph =
    if oldPort.isEmpty then this
    else
      // The rename works on the drawn port (see `Arrow.drawnSourcePort`): it changes
      // the cell, keeps the compass point, and removes the port attribute.
      def renamed(port: ArrowPort): Option[ArrowPort] =
        Option.when(port.cell.contains(oldPort))(port.copy(cell = newPort))
      val (remapped, memberships) = remapArrows: arrow =>
        val withSource =
          if arrow.source == nodeId then renamed(arrow.drawnSourceArrowPort).fold(arrow)(arrow.withSourcePort)
          else arrow
        if withSource.target == nodeId then renamed(withSource.drawnTargetArrowPort).fold(withSource)(withSource.withTargetPort)
        else withSource
      copy(elements = elements.copy(arrows = remapped, arrowMemberships = memberships))

  /** Replaces a node's HTML-like label (stored with the html flag, serialized
    * in DOT's `<...>` form) — the write path for html-table cell edits, which
    * parse/print through [[org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabelOps]].
    */
  def withHtmlLabel(nodeId: NodeId, newLabel: String): ViewerGraph =
    getNode(nodeId) match
      case Some(node) =>
        val value       = AttrValue(org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrEq(newLabel, html = true))
        val updatedNode = ViewerNode.nodeNoDefaults(node.id, node.attributes + (Label.attrId -> value))
        copy(elements = elements.copy(nodes = nodes.updated(nodeId, updatedNode)))
      case None => this

  /** Transposes a record node between horizontal and vertical orientations.
    * Toggles between wrapped (vertical) and unwrapped (horizontal) formats.
    *
    * @param nodeId ID of the record node to transpose
    * @return Updated ViewerGraph with the record transposed
    */
  def transposeRecord(nodeId: NodeId): ViewerGraph =
    if !isRecordNode(nodeId) then
      this  // Return unchanged if not a record node
    else
      getNode(nodeId) match
        case None => this  // Node not found
        case Some(recordNode) =>
          val currentLabel = recordNode.recordLabel(elements.defaultNodeAttributes)

          // Toggle the outer {} through the parsed tree — string slicing would
          // corrupt labels like "{a}|{b}" whose braces don't span the whole label.
          // A single ported group child is wrapped rather than unwrapped: dropping
          // the group would lose its port.
          val root = RecordTree.parse(currentLabel)
          val newRoot = root.children match
            case Vector(RecordTree.Group(None, inner)) => RecordTree.Group(None, inner)
            case cs => RecordTree.Group(None, Vector(RecordTree.Group(None, cs)))
          withRecordLabel(nodeId, RecordTree.serialize(newRoot))