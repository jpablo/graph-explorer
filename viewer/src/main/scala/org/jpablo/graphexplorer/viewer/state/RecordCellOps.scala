package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.core.Signal
import com.raquo.airstream.state.Var
import org.jpablo.graphexplorer.graphviz.html.{HtmlTable, HtmlTableLayout}
import org.jpablo.graphexplorer.graphviz.layout.{NodeSize, RecordLabel}
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.components.toSvgPoint
import org.jpablo.graphexplorer.viewer.utils.{ClientPoint, SvgPoint}
import org.jpablo.graphexplorer.viewer.components.svgCanvas.RecordCellOverlay
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabelOps, HtmlLabels, RecordTree}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{FontSize, Height, Width}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.*

/** One selected CELL of a record or html-table node — a selection level below
  * the element selection. See [[CellSelection]] for when it exists.
  */
final case class SelectedCell(nodeId: NodeId, path: RecordTree.Path) derives CanEqual

/** The selected cells, and the element selection that they go with.
  *
  * The cells exist only while the element selection is equal to `owner`. A click on a cell gives one cell, and its
  * node is the owner: the node is the single selected element, as before. "Select successors" (and the other three
  * related commands) from a cell can give several cells. Then the owner holds the arrows and the whole nodes that the
  * command reached, and NOT the nodes of the cells: a node with a selected cell is not a selected node.
  *
  * The first cell is the primary cell. The cell features (the cell strip, Enter, Escape, the port name, the keyboard
  * navigation) act on the primary cell.
  */
final case class CellSelection(cells: Vector[SelectedCell], owner: ElementIds):
  def isEmpty: Boolean                = cells.isEmpty
  def nonEmpty: Boolean               = cells.nonEmpty
  def primary: Option[SelectedCell]   = cells.headOption
  def hosts: Set[NodeId]              = cells.iterator.map(_.nodeId).toSet

  /** True when the element selection `sel` is the owner of the cells. */
  def ownedBy(sel: ElementIds): Boolean =
    sel.size == owner.size && sel.ids.forall(owner.contains)

object CellSelection:
  val empty: CellSelection = CellSelection(Vector.empty, ElementIds())

  /** One cell, owned by its node alone: the state after a click on the cell. */
  def single(cell: SelectedCell): CellSelection = CellSelection(Vector(cell), ElementIds.from(cell.nodeId))

/** One end of a walk over arrows: a whole node, or a cell with a port. */
enum WalkEnd derives CanEqual:
  case Whole(node: NodeId)
  case Cell(cell: SelectedCell, port: String)

/** What a walk over cells and nodes reached: the arrows, the whole nodes, and the cells.
  *
  * @param levels      the level of each end that the walk saw, the seeds included (see [[SelectionLevels]])
  * @param arrowLevels the level of each arrow of `arrows`: the level of the end that the walk went from
  */
final case class CellWalk(
    arrows:      Set[ArrowId],
    nodes:       Set[NodeId],
    cells:       Vector[SelectedCell],
    levels:      Map[WalkEnd, Int] = Map.empty,
    arrowLevels: Map[ArrowId, Int] = Map.empty
)

/** Node-local box of one cell (gv frame: centre origin, y-up, points). */
final case class RecordCellBox(
    path: RecordTree.Path,
    port: Option[String],
    llx:  Double,
    lly:  Double,
    urx:  Double,
    ury:  Double
) derives CanEqual:
  def width: Double  = urx - llx
  def height: Double = ury - lly

  def contains(x: Double, y: Double): Boolean =
    x >= llx && x <= urx && y >= lly && y <= ury

  def distanceTo(x: Double, y: Double): Double =
    val dx = math.max(0.0, math.max(llx - x, x - urx))
    val dy = math.max(0.0, math.max(lly - y, y - ury))
    math.hypot(dx, dy)

/** Where a drop of an arrow end attaches on one node.
  *
  * @param cell    the cell under the drop (a record field or a table cell), or `None` for a node with no cells
  * @param compass the side or corner of the cell (or of the node with no cells) near the drop, from [[CompassZone]].
  *                It is `None` for a drop in the middle, and when the drawer does not read compass points.
  */
final case class DropSpot(cell: Option[RecordCellBox], compass: Option[String]) derives CanEqual:
  def cellPath: Option[RecordTree.Path] = cell.map(_.path)

/** One cell of a node, as the Arrow ends card offers it.
  *
  * @param port the port of the cell, or `None` when the cell has no port
  * @param text the text of the cell
  */
final case class CellChoice(path: RecordTree.Path, port: Option[String], text: String) derives CanEqual:

  /** The value of the option of the cell: the parts of the path, with `.` between them. */
  def key: String = path.mkString(".")

object DropSpot:
  val none: DropSpot = DropSpot(None, None)

/** Cell selection and structured (cell-level) label edits, for BOTH label
  * families that have cells:
  *
  *   - `shape=record` labels — paths address the [[RecordTree]] field tree;
  *   - HTML-like `<table>` labels — paths are declared `List(row, cell)`
  *     positions in the top-level table ([[HtmlLabelOps]]).
  *
  * The rendered SVG has no per-cell markup (the engine output is byte-exact
  * vs Graphviz and must stay so), so cell geometry comes from the MODEL: the
  * same layout the engine ran (`RecordLabel.layout` / `HtmlTableLayout.layout`
  * — both table-local = node-local, centre origin, y-up) with parameters read
  * off the node's attributes. Every edit funnels into
  * `ViewerGraph.withRecordLabel` / `withHtmlLabel`.
  */
trait RecordCellOps:
  this: ViewerState =>

  /** The selected cells. See [[CellSelection]]. */
  val cellSelectionV = Var(CellSelection.empty)

  /** The primary selected cell, read-only. The cell features read this. */
  object selectedCellV:
    def now(): Option[SelectedCell] = cellSelectionV.now().primary
    lazy val signal: Signal[Option[SelectedCell]] = cellSelectionV.signal.map(_.primary).distinct

  /** The cell open in the Edit Cell dialog. */
  val editingCellV = Var[Option[SelectedCell]](None)

  object recordCells:
    // gv const.h defaults. The numeric three come from the shared attribute
    // objects; DefFontName does NOT — FontName.default is the UI spelling
    // ("Times New Roman"), while layout needs the gv font name.
    private val DefFontSize   = FontSize.default
    private val DefFontName   = "Times-Roman"
    private val DefWidthIn    = Width.default
    private val DefHeightIn   = Height.default
    private val PointsPerInch = 72.0

    private enum CellKind derives CanEqual:
      case Record, Html

    private def nodeAttr(node: ViewerNode, name: String): Option[String] =
      node.attributes.values.get(AttributeId(name)).map(_.toString).filter(_.nonEmpty)

    private def labelIsHtml(node: ViewerNode): Boolean =
      node.label.value match
        case eq: AttrEq => eq.html
        // the html flag never survives the dot_json import — sniff content
        case s: String  => HtmlLabels.isHtml(s)

    /** The node's cell family, when it has one. HTML-in-record labels (a
      * record label whose fields hold html) match neither and stay raw-edited.
      */
    private def kindOf(nodeId: NodeId): Option[CellKind] = kindIn(fullGraphNow(), nodeId)

    private def kindIn(g: ViewerGraph, nodeId: NodeId): Option[CellKind] =
      g.getNode(nodeId).flatMap: node =>
        if labelIsHtml(node) then
          Option.when(HtmlLabelOps.parseTable(node.label.toString).isDefined)(CellKind.Html)
        else Option.when(g.isRecordNode(nodeId))(CellKind.Record)

    /** Structured cell editing applies to record labels and html `<table>` labels. */
    def isCellEditable(nodeId: NodeId): Boolean = kindOf(nodeId).isDefined

    def selectedCellIsHtml: Boolean =
      selectedCellV.now().exists(c => kindOf(c.nodeId).contains(CellKind.Html))

    def topLRNow(): Boolean = RecordTree.topLRFor(graphRankDirNow())

    private def getNodeNow(nodeId: NodeId): Option[ViewerNode] =
      fullGraphNow().getNode(nodeId)

    /** The record tree of a RECORD node (record ops only). */
    def cellTreeOf(nodeId: NodeId): Option[RecordTree.Group] =
      if kindOf(nodeId).contains(CellKind.Record) then
        getNodeNow(nodeId).map(node => RecordTree.parse(node.label.toString))
      else None

    private def htmlTableOf(nodeId: NodeId): Option[HtmlTable] =
      if kindOf(nodeId).contains(CellKind.Html) then
        getNodeNow(nodeId).flatMap(node => HtmlLabelOps.parseTable(node.label.toString))
      else None

    /** The cells of the node `nodeId` in `g`, in the order of the label: a record field or a cell of an HTML table,
      * with its port and its text. A node with no cells gives no cells. The Arrow ends card offers these cells.
      */
    def cellChoicesIn(g: ViewerGraph, nodeId: NodeId): Vector[CellChoice] =
      (kindIn(g, nodeId), g.getNode(nodeId)) match
        case (Some(CellKind.Record), Some(node)) =>
          val root = RecordTree.parse(node.label.toString)
          RecordTree.leafPaths(root).flatMap: p =>
            RecordTree.at(root, p).collect:
              case l: RecordTree.Leaf => CellChoice(p, l.port.map(_.trim).filter(_.nonEmpty), RecordTree.displayText(l.text).trim)
        case (Some(CellKind.Html), Some(node)) =>
          HtmlLabelOps.parseTable(node.label.toString).fold(Vector.empty): tbl =>
            HtmlLabelOps.declaredPaths(tbl).flatMap: p =>
              HtmlLabelOps.cellAt(tbl, p).map: c =>
                CellChoice(p, c.attrs.get("port").filter(_.nonEmpty), HtmlLabelOps.cellDisplayText(c).trim)
        case _ => Vector.empty

    /** Node-local cell boxes, from the SAME layout the engine used. */
    def cellBoxes(nodeId: NodeId): Vector[RecordCellBox] =
      kindOf(nodeId) match
        case Some(CellKind.Record) => recordBoxes(nodeId)
        case Some(CellKind.Html)   => htmlBoxes(nodeId)
        case None                  => Vector.empty

    private def recordBoxes(nodeId: NodeId): Vector[RecordCellBox] =
      getNodeNow(nodeId).fold(Vector.empty): node =>
        val margin = nodeAttr(node, "margin").flatMap: s =>
          s.split(",").map(_.trim).flatMap(_.toDoubleOption) match
            case Array(mx, my) => Some((mx * PointsPerInch, my * PointsPerInch))
            case Array(mx)     => Some((mx * PointsPerInch, mx * PointsPerInch))
            case _             => None
        val fixed = nodeAttr(node, "fixedsize").map(_.toLowerCase).exists(v => v == "true" || v == "shape")
        val (_, _, root) = RecordLabel.layout(
          nodeAttr(node, "label").getOrElse("\\N"),
          topLRNow(),
          nodeAttr(node, "fontsize").flatMap(_.toDoubleOption).getOrElse(DefFontSize),
          nodeAttr(node, "fontname").getOrElse(DefFontName),
          nodeAttr(node, "width").flatMap(_.toDoubleOption).getOrElse(DefWidthIn),
          nodeAttr(node, "height").flatMap(_.toDoubleOption).getOrElse(DefHeightIn),
          fixed,
          margin,
          ctx = NodeSize.LabelCtx(Some(node.id.value), "", latin1 = false)
        )
        val boxes = Vector.newBuilder[RecordCellBox]
        def walk(f: RecordLabel.Field, path: RecordTree.Path): Unit =
          if f.isLeaf then
            boxes += RecordCellBox(path, f.id.map(_.trim).filter(_.nonEmpty), f.llx, f.lly, f.urx, f.ury)
          else f.flds.zipWithIndex.foreach((c, i) => walk(c, path :+ i))
        root.flds.zipWithIndex.foreach((c, i) => walk(c, List(i)))
        boxes.result()

    private def htmlBoxes(nodeId: NodeId): Vector[RecordCellBox] =
      (for
        node <- getNodeNow(nodeId)
        tbl  <- HtmlLabelOps.parseTable(node.label.toString)
      yield
        // The html label's table is centred on the node, so table-local boxes
        // ARE node-local. Declared paths match layout cell order by construction.
        val laid = HtmlTableLayout.layout(
          tbl,
          nodeAttr(node, "fontsize").flatMap(_.toDoubleOption).getOrElse(DefFontSize),
          nodeAttr(node, "fontname").getOrElse(DefFontName)
        )
        laid.cells.zip(HtmlLabelOps.declaredPaths(tbl)).map: (pc, path) =>
          RecordCellBox(path, pc.cell.attrs.get("port").filter(_.nonEmpty), pc.box.llx, pc.box.lly, pc.box.urx, pc.box.ury)
      ).getOrElse(Vector.empty)

    /** The cell nearest to a point in node-local gv coords (a click on a
      * separator picks the closest cell rather than dropping the gesture). */
    def cellNearestLocalPoint(nodeId: NodeId, x: Double, y: Double): Option[RecordCellBox] =
      val boxes = cellBoxes(nodeId)
      boxes.find(_.contains(x, y)).orElse(boxes.minByOption(_.distanceTo(x, y)))

    /** The cell under a CLIENT point (click and drop targeting): finds the
      * node's group in the DOM, converts the point to node-local gv coords
      * (getScreenCTM covers viewBox + pan/zoom), hit-tests the model boxes.
      *
      * The box also gives the port of the cell. Its rule is the rule of the
      * label: the record field id, or the `port` attribute of the html cell.
      */
    def cellBoxAtClientPoint(nodeId: NodeId, clientX: Double, clientY: Double): Option[RecordCellBox] =
      if !isCellEditable(nodeId) then None
      else
        for
          (x, y, _) <- nodeLocalPoint(nodeId, clientX, clientY)
          box       <- cellNearestLocalPoint(nodeId, x, y)
        yield box

    /** Where a drop at a CLIENT point attaches an arrow end on the node `nodeId`.
      *
      * The cell is the cell of [[cellBoxAtClientPoint]]. The compass point comes from the box of that cell. A node
      * with no cells uses its own box. When the drawer does not read compass points (see `compassPointsApplyNow`),
      * the spot has no compass point.
      */
    def dropSpotAtClientPoint(nodeId: NodeId, clientX: Double, clientY: Double): DropSpot =
      nodeLocalPoint(nodeId, clientX, clientY).fold(DropSpot.none): (x, y, bbox) =>
        val cell = if isCellEditable(nodeId) then cellNearestLocalPoint(nodeId, x, y) else None
        val compass =
          if !compassPointsApplyNow() then None
          else
            cell match
              case Some(b) => CompassZone.at(b.llx, b.lly, b.urx, b.ury, x, y)
              case None =>
                val (hw, hh) = (bbox.width / 2, bbox.height / 2)
                CompassZone.at(-hw, -hh, hw, hh, x, y)
        DropSpot(cell, compass)

    /** A CLIENT point in the node-local gv frame of the node `nodeId` (centre origin, y up), and the own box of the
      * node in its group frame. The point can be out of the node.
      */
    private def nodeLocalPoint(nodeId: NodeId, clientX: Double, clientY: Double): Option[(Double, Double, dom.SVGRect)] =
      for
        group <- nodeGroupInDom(nodeId)
        local <- clientToLocal(group, clientX, clientY)
      yield
        val bbox = RecordCellOverlay.ownGeometryBBox(group)
        (local.x - (bbox.x + bbox.width / 2), (bbox.y + bbox.height / 2) - local.y, bbox)

    /** The path of the cell under a CLIENT point (see [[cellBoxAtClientPoint]]). */
    def cellPathAtClientPoint(nodeId: NodeId, clientX: Double, clientY: Double): Option[RecordTree.Path] =
      cellBoxAtClientPoint(nodeId, clientX, clientY).map(_.path)

    private def nodeGroupInDom(nodeId: NodeId): Option[dom.svg.G] =
      dom.document.documentElement
        .querySelectorAllT[dom.Element](SelectableElement.idSelector(nodeId.toSvg))
        // an exit ghost keeps the id but wears the PREVIOUS layout's geometry
        .filterNot(_.closest(s".${SelectableElement.exitGhostClass}") != null)
        .collectFirst { case g: dom.svg.G => g }

    private def clientToLocal(group: dom.svg.G, clientX: Double, clientY: Double): Option[SvgPoint] =
      Option(group.getScreenCTM()).map(ctm => ClientPoint(clientX, clientY).toSvgPoint(ctm))

    /** The port of the cell at `path`, MINTED into the label when the cell has
      * none (a fresh `f<n>`). Pure on the given graph, so arrow ops can compose
      * the mint and the arrow write in one update (one undo step).
      */
    def resolvePortIn(g: ViewerGraph, nodeId: NodeId, path: Option[RecordTree.Path]): (ViewerGraph, Option[String]) =
      val resolved =
        for
          p    <- path
          node <- g.getNode(nodeId)
        yield
          if labelIsHtml(node) then resolveHtmlPortIn(g, nodeId, node, p)
          else if g.isRecordNode(nodeId) then resolveRecordPortIn(g, nodeId, node, p)
          else (g, None)
      resolved.getOrElse((g, None))

    private def resolveRecordPortIn(
        g:      ViewerGraph,
        nodeId: NodeId,
        node:   ViewerNode,
        p:      RecordTree.Path
    ): (ViewerGraph, Option[String]) =
      val root = RecordTree.parse(node.label.toString)
      RecordTree.at(root, p) match
        case Some(l: RecordTree.Leaf) =>
          l.port match
            case some @ Some(_) => (g, some)
            case None =>
              val fresh = freshPortName(RecordTree.ports(root))
              (g.withRecordLabel(nodeId, RecordTree.serialize(RecordTree.setPort(root, p, Some(fresh)))), Some(fresh))
        case _ => (g, None)

    private def resolveHtmlPortIn(
        g:      ViewerGraph,
        nodeId: NodeId,
        node:   ViewerNode,
        p:      RecordTree.Path
    ): (ViewerGraph, Option[String]) =
      HtmlLabelOps.parseTable(node.label.toString) match
        case Some(tbl) =>
          HtmlLabelOps.cellAt(tbl, p) match
            case Some(cell) =>
              cell.attrs.get("port").filter(_.nonEmpty) match
                case some @ Some(_) => (g, some)
                case None =>
                  val fresh  = freshPortName(HtmlLabelOps.ports(tbl))
                  val newTbl = HtmlLabelOps.setCellAttr(tbl, p, "port", Some(fresh))
                  (g.withHtmlLabel(nodeId, HtmlLabelOps.printTable(newTbl)), Some(fresh))
            case None => (g, None)
        case None => (g, None)

    private def freshPortName(used: Set[String]): String =
      Iterator.from(0).map(i => s"f$i").filterNot(used).next()

    // ── selection ─────────────────────────────────────────────────────────

    def selectCell(nodeId: NodeId, path: RecordTree.Path): Unit =
      cellSelectionV.set(CellSelection.single(SelectedCell(nodeId, path)))

    /** Clear all the selected cells. */
    def clearCell(): Unit =
      if cellSelectionV.now().nonEmpty then cellSelectionV.set(CellSelection.empty)

    /** Escape pops one level: cell → node. @return true when consumed.
      *
      * "To the node" means the node is what ends up selected — not the node plus
      * whatever the row's successors were. Clearing only the cell left a
      * multi-selection with no cursor in it, so the record was still buried in
      * its own results and the only way back to it was the mouse. Now Escape
      * lands you on the record with the keyboard still in charge, and a second
      * Escape clears the selection (Commands.clearSelection).
      *
      * With several cells, Escape also lands on the node of the primary cell.
      */
    def escapeCell(): Boolean =
      selectedCellV.now() match
        case Some(cell) =>
          clearCell()
          selection.set2(cell.nodeId)
          true
        case None => false

    /** The cells exist only while the element selection is their owner (see
      * [[CellSelection]]) — called on every element-selection change. For one
      * clicked cell, the owner is its node alone, as before.
      */
    def pruneAgainstSelection(sel: ElementIds): Unit =
      val cells = cellSelectionV.now()
      if cells.nonEmpty && !cells.ownedBy(sel) then clearCell()

    private def clamped(cell: SelectedCell): SelectedCell =
      kindOf(cell.nodeId) match
        case Some(CellKind.Record) =>
          cellTreeOf(cell.nodeId).fold(cell): root =>
            SelectedCell(cell.nodeId, RecordTree.nearestLeafPath(root, cell.path))
        case Some(CellKind.Html) =>
          htmlTableOf(cell.nodeId).fold(cell): tbl =>
            SelectedCell(cell.nodeId, HtmlLabelOps.nearestPath(tbl, cell.path))
        case None => cell

    /** Enter on a cell-editable node: descend into cells (first cell); Enter
      * on a cell: open the cell editor. @return false when the selection has
      * no cells (caller falls back to the whole-label dialog).
      */
    def enterOrEdit(): Boolean =
      selectedCellV.now() match
        case Some(cell) =>
          openCellText(clamped(cell))
          true
        case None =>
          singleSelectedCellEditable() match
            case Some(nodeId) =>
              cellBoxes(nodeId).headOption.foreach(b => selectCell(nodeId, b.path))
              true
            case None => false

    def editCell(cell: SelectedCell): Unit =
      selectCell(cell.nodeId, cell.path)
      openCellText(clamped(cell))

    /** Open the text of `cell`. A cell of an HTML table opens the Edit Label
      * dialog with the whole table, and the cursor in that cell: one dialog
      * edits all the cells. A record field opens the Edit Cell dialog, because
      * the whole label of a record is record syntax.
      */
    private def openCellText(cell: SelectedCell): Unit =
      if kindOf(cell.nodeId).contains(CellKind.Html) then
        labelStartCell.set(Some(cell.path))
        editingElementV.set(Some(cell.nodeId))
      else editingCellV.set(Some(cell))

    private def singleSelectedCellEditable(): Option[NodeId] =
      val sel = selection.now()
      if sel.size == 1 then sel.classify.nodes.headOption.filter(isCellEditable)
      else None

    /** Move the cell selection to the previous/next cell, wrapping around.
      *
      * Cycling claims only the record's OWN axis. All four keys used to cycle,
      * which left a selected row with no way to follow its edges — the keyboard
      * could reach a row and then only ever walk to a sibling row. Now the
      * PERPENDICULAR keys fall through to keyboardNav, which (scoped by
      * selectedCellArrows) walks that row's arrows: on a vertical record
      * Up/Down cycles rows and Left/Right leaves along an edge.
      *
      * @return true when the key was consumed by cell cycling.
      */
    def moveCell(dir: NavDirection): Boolean =
      selectedCellV.now() match
        case Some(cell) =>
          if dir.horizontal == cellsStackVertically(cell.nodeId) then false
          else
            val paths = cellBoxes(cell.nodeId).map(_.path)
            if paths.nonEmpty then
              val delta = if dir == NavDirection.NavDown || dir == NavDirection.NavRight then 1 else -1
              val cur   = paths.indexOf(clamped(cell).path).max(0)
              val next  = ((cur + delta) % paths.length + paths.length) % paths.length
              // The cursor OWNS what it derived: row A's successors are not row
              // B's, so moving the cursor drops them. Without this the canvas
              // showed one row's neighbourhood while the cursor sat on another,
              // and comparing two rows meant re-clicking the record between them.
              selection.set2(cell.nodeId)
              selectCell(cell.nodeId, paths(next))
            true
        case None => false

    /** Which axis the record's cells are laid out along, measured from the
      * RENDERED boxes rather than read off `rankdir`: a record's own `{...}`
      * nesting flips orientation independently of the graph's direction, so the
      * geometry is the only honest answer. True = cells stacked vertically (the
      * usual `a|b|c` in a top-to-bottom graph, one row per line).
      *
      * A record with fewer than two cells has no axis; `true` keeps the vertical
      * keys inert-but-consumed there, which is the status quo for a single cell.
      */
    private def cellsStackVertically(nodeId: NodeId): Boolean =
      val boxes = cellBoxes(nodeId)
      if boxes.size < 2 then true
      else
        def spread(centre: RecordCellBox => Double): Double =
          val vs = boxes.map(centre)
          vs.max - vs.min
        spread(b => (b.lly + b.ury) / 2) >= spread(b => (b.llx + b.urx) / 2)

    // ── cell text (dialog plumbing) ───────────────────────────────────────

    def cellDisplayText(cell: SelectedCell): String =
      kindOf(cell.nodeId) match
        case Some(CellKind.Record) =>
          cellTreeOf(cell.nodeId).flatMap(root => RecordTree.at(root, cell.path)) match
            case Some(l: RecordTree.Leaf) => RecordTree.displayText(l.text)
            case _                        => ""
        case Some(CellKind.Html) =>
          (for
            tbl <- htmlTableOf(cell.nodeId)
            c   <- HtmlLabelOps.cellAt(tbl, cell.path)
          yield HtmlLabelOps.cellDisplayText(c)).getOrElse("")
        case None => ""

    def setCellText(cell: SelectedCell, display: String): Unit =
      kindOf(cell.nodeId) match
        case Some(CellKind.Record) =>
          cellTreeOf(cell.nodeId).foreach: root =>
            commitRecord(cell.nodeId, RecordTree.setText(root, cell.path, display))(reselectCell(cell))
        case Some(CellKind.Html) =>
          htmlTableOf(cell.nodeId).foreach: tbl =>
            commitHtml(cell.nodeId, HtmlLabelOps.setCellText(tbl, cell.path, display))(reselectCell(cell))
        case None => ()

    /** The node whose row is currently selected, if any. */
    def selectedCellNode: Option[NodeId] = selectedCellV.now().map(_.nodeId)

    /** The primary selected row. */
    def selectedCell: Option[SelectedCell] = selectedCellV.now()

    /** Select `cell` again after an edit. A cell that is still selected, with
      * its owner still the element selection, stays as it is: an edit of the
      * primary cell keeps the other selected cells.
      */
    private def reselectCell(cell: SelectedCell): Unit =
      val current = cellSelectionV.now()
      if !(current.cells.contains(cell) && current.ownedBy(selection.now())) then selectCell(cell.nodeId, cell.path)

    def selectedCellPort: Option[String] =
      selectedCellV.now().flatMap(cell => portOfIn(fullGraphNow(), cell))

    /** The arrows attached AT the selected cell — the ROW's own topology rather
      * than the whole record's. Navigation and successor/predecessor selection
      * both route through this, so they cannot disagree about what "this row's
      * edges" means.
      *
      * `None` means no row scope applies, and the caller should treat the whole
      * node as the subject: either no cell is selected, or the selected cell
      * carries no PORT. That second case is not a degenerate one to guard
      * against — in DOT an edge reaches a row only through `node:port`, so a
      * portless row genuinely has no edges of its own. Returning an empty scope
      * there would turn every arrow key and every "select successors" into a
      * silent no-op on a row that looks perfectly connected.
      *
      * `Some(Vector())` is different and is honoured: the row HAS a port and
      * nothing is attached to it, so there is nowhere to go and that is the
      * truthful answer.
      */
    def selectedCellArrows(g: ViewerGraph): Option[Vector[Arrow]] =
      for
        cell <- selectedCellV.now()
        port <- portOfIn(g, cell)
      yield g.arrows.values.iterator
        .filter: a =>
          // The cell part of the drawn port: `f1:n` is on the cell `f1`.
          (a.source == cell.nodeId && a.drawnSourceArrowPort.cell.contains(port)) ||
          (a.target == cell.nodeId && a.drawnTargetArrowPort.cell.contains(port))
        .toVector

    /** The port of `cell` in `g`, or `None` when the cell has no port. */
    def portIn(g: ViewerGraph, cell: SelectedCell): Option[String] = portOfIn(g, cell)

    /** A walk over the arrows of `g`, from cells and whole nodes ("cells all the way").
      *
      * From a cell, the walk follows only the arrows attached at the port of the cell. From a whole node, it follows
      * all the arrows of the node. The far end of an arrow is the cell of its port, when the far node has a cell with
      * that port. Else it is the whole far node. Thus a record from Combine into Record behaves as the nodes that it
      * holds: each cell is a node of its own.
      *
      * @param outgoing   true to walk along the arrows (successors), false to walk against them (predecessors)
      * @param transitive false for one step, true for all the steps
      * @param seedLevel  the level of each seed. Each step is one round: an end that the round reaches first gets the
      *                   smallest level plus 1 of the ends that the round went from (see [[SelectionLevels]]).
      * @return the arrows and the ends that the walk reached. A seed is in the result only when the walk reaches it
      *         again.
      */
    def walk(
        g:          ViewerGraph,
        seeds:      Vector[WalkEnd],
        outgoing:   Boolean,
        transitive: Boolean,
        seedLevel:  WalkEnd => Int = _ => 0
    ): CellWalk =
      def near(a: Arrow): (NodeId, ArrowPort) =
        if outgoing then (a.source, a.drawnSourceArrowPort) else (a.target, a.drawnTargetArrowPort)
      def far(a: Arrow): (NodeId, ArrowPort) =
        if outgoing then (a.target, a.drawnTargetArrowPort) else (a.source, a.drawnSourceArrowPort)
      val byNear: Map[NodeId, Vector[Arrow]] = g.arrows.values.toVector.groupBy(near(_)._1)
      val cellsOf = scala.collection.mutable.Map.empty[NodeId, Vector[CellChoice]]
      def endAt(a: Arrow): WalkEnd =
        val (nodeId, port) = far(a)
        port.cell
          .flatMap: p =>
            cellsOf
              .getOrElseUpdate(nodeId, cellChoicesIn(g, nodeId))
              .find(_.port.contains(p))
              .map(c => WalkEnd.Cell(SelectedCell(nodeId, c.path), p))
          .getOrElse(WalkEnd.Whole(nodeId))
      def arrowsFrom(from: WalkEnd): Vector[Arrow] =
        from match
          case WalkEnd.Whole(n)   => byNear.getOrElse(n, Vector.empty)
          case WalkEnd.Cell(c, p) => byNear.getOrElse(c.nodeId, Vector.empty).filter(a => near(a)._2.cell.contains(p))

      val arrows  = Set.newBuilder[ArrowId]
      val reached = scala.collection.mutable.LinkedHashSet.empty[WalkEnd]
      var visited = seeds.toSet
      var front   = seeds
      var levels  = seeds.map(s => s -> seedLevel(s)).toMap
      val arrowLevels = scala.collection.mutable.Map.empty[ArrowId, Int]
      while front.nonEmpty do
        val next  = Vector.newBuilder[WalkEnd]
        val round = scala.collection.mutable.Map.empty[WalkEnd, Int]
        for
          from <- front
          a    <- arrowsFrom(from)
        do
          arrows += a.id
          val level = levels(from)
          arrowLevels.updateWith(a.id)(l => Some(l.fold(level)(math.min(_, level))))
          val e = endAt(a)
          reached += e
          if !levels.contains(e) then round.updateWith(e)(l => Some(l.fold(level + 1)(math.min(_, level + 1))))
          if !visited.contains(e) then
            visited += e
            next += e
        levels = levels ++ round
        front = if transitive then next.result() else Vector.empty
      CellWalk(
        arrows.result(),
        reached.iterator.collect { case WalkEnd.Whole(n) => n }.toSet,
        reached.iterator.collect { case WalkEnd.Cell(c, _) => c }.toVector,
        levels,
        arrowLevels.toMap
      )

    /** The selected cell's port, tracking BOTH the selection and the graph:
      * renaming a port must update the chip showing it, and the context strip
      * deliberately does not rebuild on graph changes (that would destroy the
      * very control being typed into).
      */
    def selectedCellPortSignal: Signal[Option[String]] =
      selectedCellV.signal
        .combineWith(phases.fullGraphV.signal)
        .map((cellOpt, g) => cellOpt.flatMap(portOfIn(g, _)))

    private def portOfIn(g: ViewerGraph, cell: SelectedCell): Option[String] =
      g.getNode(cell.nodeId).flatMap: node =>
        if labelIsHtml(node) then
          for
            tbl <- HtmlLabelOps.parseTable(node.label.toString)
            c   <- HtmlLabelOps.cellAt(tbl, cell.path)
            p   <- c.attrs.get("port").filter(_.nonEmpty)
          yield p
        else if g.isRecordNode(cell.nodeId) then
          RecordTree
            .at(RecordTree.parse(node.label.toString), cell.path)
            .collect { case l: RecordTree.Leaf => l }
            .flatMap(_.port)
        else None

    // ── port name ─────────────────────────────────────────────────────────

    /** The characters that a port name must not contain. They break the port syntax: `:` separates the compass
      * point, `\` is the escape character of record syntax, and the others are record syntax or quotes.
      */
    private val badPortChars = ":<>{}|\"\\"

    /** Give the selected cell the port name `newName`, and move the arrows that use the old name to the new name.
      *
      * The method removes the spaces at the two ends of the name first. An empty name removes the port, and its
      * arrows attach to the whole node. The arrows keep their compass point. The method writes the graph one time,
      * thus the edit is one undo step. A name that is the same as the current name changes nothing.
      *
      * @return Left with the reason when the method refuses the name. A refused name changes nothing.
      */
    def renameSelectedCellPort(newName: String): Either[String, Unit] =
      val name = newName.trim
      selectedCellV.now().map(clamped) match
        case None => Left("Select a cell first.")
        case Some(cell) =>
          val g       = fullGraphNow()
          val current = portOfIn(g, cell)
          val newPort = Option(name).filter(_.nonEmpty)
          name.find(badPortChars.contains(_)) match
            case Some(c) => Left(s"A port name must not contain the character $c.")
            case None if newPort == current => Right(())
            case None =>
              val others = usedPortsIn(g, cell.nodeId) -- current
              if newPort.exists(others) then Left(s"Another cell of this node uses the port name $name.")
              else if !phases.graphEditApplies then
                // The setter shows its own message for a refused edit.
                phases.fullGraphV.update(withPortIn(_, cell, current, newPort))
                Left("The diagram does not accept edits now.")
              else
                phases.fullGraphV.update(withPortIn(_, cell, current, newPort))
                Right(())

    /** All the port names of the cells of the node `nodeId`. */
    private def usedPortsIn(g: ViewerGraph, nodeId: NodeId): Set[String] =
      (kindIn(g, nodeId), g.getNode(nodeId)) match
        case (Some(CellKind.Record), Some(node)) => RecordTree.ports(RecordTree.parse(node.label.toString))
        case (Some(CellKind.Html), Some(node)) =>
          HtmlLabelOps.parseTable(node.label.toString).fold(Set.empty[String])(HtmlLabelOps.ports)
        case _ => Set.empty

    /** The graph `g`, with the port `newPort` on the cell `cell`. The arrows on the port `current` follow. */
    private def withPortIn(g: ViewerGraph, cell: SelectedCell, current: Option[String], newPort: Option[String]): ViewerGraph =
      val relabelled =
        (kindIn(g, cell.nodeId), g.getNode(cell.nodeId)) match
          case (Some(CellKind.Record), Some(node)) =>
            val root = RecordTree.setPort(RecordTree.parse(node.label.toString), cell.path, newPort)
            g.withRecordLabel(cell.nodeId, RecordTree.serialize(root))
          case (Some(CellKind.Html), Some(node)) =>
            HtmlLabelOps.parseTable(node.label.toString).fold(g): tbl =>
              val newTbl = HtmlLabelOps.setCellAttr(tbl, cell.path, "port", newPort)
              g.withHtmlLabel(cell.nodeId, HtmlLabelOps.printTable(newTbl))
          case _ => g
      current.fold(relabelled)(old => relabelled.renamePort(cell.nodeId, old, newPort))

    // ── cell attributes (html cells) ──────────────────────────────────────

    /** The selected html cell's markup attributes, as the same
      * `AttributeUpdates` map element attributes use — so every attribute row
      * (color picker, dropdown, number, reset dot) works on a `<td>` unchanged.
      *
      * Reads ALL of the cell's attributes, not just the managed ones, so an
      * attribute the editor has no row for (`sides`, `href`, …) survives an
      * edit instead of being dropped by the write-back.
      */
    def cellAttributeUpdates(cell: SelectedCell): Var[AttributeUpdates] =
      phases.fullGraphV.zoomLazy(readCellAttrs(_, cell))((g, updates) => writeCellAttrs(g, cell, updates))

    private def cellAttrsIn(g: ViewerGraph, cell: SelectedCell): Option[Map[String, String]] =
      for
        node <- g.getNode(cell.nodeId)
        tbl  <- HtmlLabelOps.parseTable(node.label.toString)
        c    <- HtmlLabelOps.cellAt(tbl, cell.path)
      yield c.attrs

    private def readCellAttrs(g: ViewerGraph, cell: SelectedCell): AttributeUpdates =
      AttributeUpdates(
        cellAttrsIn(g, cell)
          .getOrElse(Map.empty)
          .map((k, v) => AttributeId(k) -> AttrStatus.Single(AttrValue(v)))
      )

    private def writeCellAttrs(g: ViewerGraph, cell: SelectedCell, updates: AttributeUpdates): ViewerGraph =
      (for
        node <- g.getNode(cell.nodeId)
        tbl  <- HtmlLabelOps.parseTable(node.label.toString)
        old  <- HtmlLabelOps.cellAt(tbl, cell.path).map(_.attrs)
      yield
        val applied = updates
          .applyTo(Attributes(old.map((k, v) => AttributeId(k) -> AttrValue(v))))
          .values
          .map((k, v) => k.value -> v.toString)
          .filter((_, v) => v.nonEmpty)
        // Colouring a cell whose effective border width is 0 paints NOTHING —
        // the engine only strokes a border it has a width for (gv does the
        // same). Setting a colour states intent to see a border, so mint the
        // minimum width that makes it visible.
        val newAttrs =
          if applied.get("color").exists(c => !old.get("color").contains(c)) &&
            HtmlLabelOps.effectiveCellBorder(tbl, applied) == 0
          then applied + ("border" -> "1")
          else applied
        val newTbl = newAttrs.keySet
          .union(old.keySet)
          .foldLeft(tbl): (acc, key) =>
            HtmlLabelOps.setCellAttr(acc, cell.path, key, newAttrs.get(key))
        // A port rename must follow the edges that name it, or they silently
        // fall back to the whole node (the cell they point at is gone).
        val withLabel = g.withHtmlLabel(cell.nodeId, HtmlLabelOps.printTable(newTbl))
        (old.get("port"), newAttrs.get("port")) match
          case (Some(before), after) if !after.contains(before) =>
            withLabel.renamePort(cell.nodeId, before, after)
          case _ => withLabel
      ).getOrElse(g)

    // ── structure ─────────────────────────────────────────────────────────

    /** Record: insert an empty sibling cell. Html table: insert a COLUMN of
      * empty cells left/right of the selected cell — the record-analog along
      * the row. */
    def insertSibling(after: Boolean): Unit =
      withSelected: (cell, kind) =>
        kind match
          case CellKind.Record =>
            cellTreeOf(cell.nodeId).foreach: root =>
              val (newRoot, newPath) = RecordTree.insertSibling(root, cell.path, after)
              commitRecord(cell.nodeId, newRoot)(selectCell(cell.nodeId, newPath))
          case CellKind.Html =>
            withSelectedHtml(cell): (tbl, r, c) =>
              val at = if after then c + 1 else c
              (HtmlLabelOps.insertCol(tbl, at), List(r, at))

    /** Html table only: insert a row of empty cells above/below the selected cell. */
    def insertHtmlRow(below: Boolean): Unit =
      withSelected: (cell, kind) =>
        if kind == CellKind.Html then
          withSelectedHtml(cell): (tbl, r, c) =>
            val at = if below then r + 1 else r
            (HtmlLabelOps.insertRow(tbl, at), List(at, c))

    /** Html table only: delete the selected cell's row. */
    def deleteHtmlRow(): Unit =
      withSelected: (cell, kind) =>
        if kind == CellKind.Html then
          withSelectedHtml(cell): (tbl, r, c) =>
            val newTbl = HtmlLabelOps.deleteRow(tbl, r)
            (newTbl, HtmlLabelOps.nearestPath(newTbl, List(r, c)))

    /** Html table only: delete the selected cell's column. */
    def deleteHtmlCol(): Unit =
      withSelected: (cell, kind) =>
        if kind == CellKind.Html then
          withSelectedHtml(cell): (tbl, r, c) =>
            val newTbl = HtmlLabelOps.deleteCol(tbl, c)
            (newTbl, HtmlLabelOps.nearestPath(newTbl, List(r, c)))

    /** Record only: split a cell perpendicular to its group. */
    def splitSelectedCell(): Unit =
      withSelected: (cell, kind) =>
        if kind == CellKind.Record then
          cellTreeOf(cell.nodeId).foreach: root =>
            val (newRoot, newPath) = RecordTree.splitCell(root, cell.path)
            commitRecord(cell.nodeId, newRoot)(selectCell(cell.nodeId, newPath))

    /** Backspace on a cell. Record: remove the cell. Html table: clear the
      * cell's content (a grid cell cannot disappear alone — use the row/column
      * deletes for structure). @return true when a cell was selected. */
    def removeSelectedCell(): Boolean =
      selectedCellV.now() match
        case Some(_) =>
          withSelected: (cell, kind) =>
            kind match
              case CellKind.Record =>
                cellTreeOf(cell.nodeId).foreach: root =>
                  val (newRoot, newPath) = RecordTree.removeCell(root, cell.path)
                  commitRecord(cell.nodeId, newRoot)(selectCell(cell.nodeId, newPath))
              case CellKind.Html =>
                setCellText(clamped(cell), "")
          true
        case None => false

    private def withSelected(f: (SelectedCell, CellKind) => Unit): Unit =
      for
        cell <- selectedCellV.now()
        kind <- kindOf(cell.nodeId)
      do f(clamped(cell), kind)

    /** Run an html-table edit from the selected cell's (row, col); commit and
      * reselect the returned path. The reselect is the follow-up of the edit
      * (see [[commitHtml]]). */
    private def withSelectedHtml(cell: SelectedCell)(f: (HtmlTable, Int, Int) => (HtmlTable, RecordTree.Path)): Unit =
      for
        tbl <- htmlTableOf(cell.nodeId)
        r   <- cell.path.headOption
        c   <- cell.path.lift(1)
      do
        val (newTbl, newPath) = f(tbl, r, c)
        commitHtml(cell.nodeId, newTbl)(selectCell(cell.nodeId, newPath))

    /** Write the label, and then do `followUp`, the selection of the new cell.
      *
      * A refused edit made no new cell, so the follow-up does not run then.
      * After a refusal for a loss of content, "Apply and reformat" writes the
      * label and runs the follow-up (see `InternalPhases.withFollowUp`).
      */
    private def commitRecord(nodeId: NodeId, root: RecordTree.Group)(followUp: => Unit): Unit =
      commitLabel(_.withRecordLabel(nodeId, RecordTree.serialize(root)))(followUp)

    /** The same as [[commitRecord]], for an html table. */
    private def commitHtml(nodeId: NodeId, tbl: HtmlTable)(followUp: => Unit): Unit =
      commitLabel(_.withHtmlLabel(nodeId, HtmlLabelOps.printTable(tbl)))(followUp)

    /** Write the label with `edit`, with the follow-up `followUp` (see [[commitRecord]]). */
    private def commitLabel(edit: ViewerGraph => ViewerGraph)(followUp: => Unit): Unit =
      val applies = phases.graphEditApplies
      phases.fullGraphV.update(g => phases.withFollowUp(edit(g), applies)(followUp))

  end recordCells

end RecordCellOps
