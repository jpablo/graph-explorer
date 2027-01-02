package org.jpablo.graphexplorer.viewer.notation

import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabels, LabelSummary, TextUtils}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, Layout, Rankdir, Tooltip}
import org.jpablo.graphexplorer.viewer.graph.{NodeStack, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*

import scala.annotation.tailrec

/** The parts of the look of a call graph that read the whole graph: the side and the distance of each member, the stacks
  * of the overrides, and the labels with the type name (`docs/plan-notations.md`, "Flow").
  */
object CallGraphRules extends GraphRules:
  import CallGraphColors.*

  // The attributes of the grades. `CallGraph` reads them. They are not in a source.
  val CallerAttr = "caller"
  val CalleeAttr = "callee"

  /** The attribute of the drawn node of a stack. */
  val StackAttr = "stack"

  val MoreMark    = "⋯"
  val PackageSign = "■"

  /** A method with more overrides than this draws them as one node. A smaller stack saves no space. */
  val LargestOpenSet = 4

  private val Kind      = Notation.KindAttribute
  private val Focus     = AttributeId("focus")
  private val Truncated = AttributeId("truncated")

  private def is(attrs: Attributes, id: AttributeId, value: String): Boolean =
    attrs.get(id).exists(_.toString == value)

  // ------------------------------------------------------------ the side and the distance

  /** The place of a member around the focus: its side, and the number of calls between it and the nearest focus. */
  private enum Place derives CanEqual:
    case Caller(steps: Int)
    case Callee(steps: Int)

    def steps: Int

    def attributes: Attributes = this match
      case Caller(n) => Attributes.of(CallerAttr -> n.toString)
      case Callee(n) => Attributes.of(CalleeAttr -> n.toString)

  private def fociOf(graph: ViewerGraph): Set[NodeId] =
    graph.nodes.collect { case (id, n) if is(n.attributes, Focus, "true") => id }.toSet

  /** The number of steps from the nearest node of `start` to each node that `next` reaches. The nodes of `start` have 0
    * steps.
    */
  private def distances(start: Set[NodeId], next: NodeId => Iterable[NodeId]): Map[NodeId, Int] =
    @tailrec
    def walk(front: Set[NodeId], steps: Int, found: Map[NodeId, Int]): Map[NodeId, Int] =
      if front.isEmpty then found
      else
        val known = found ++ front.map(_ -> steps)
        walk(front.flatMap(next).filterNot(known.contains), steps + 1, known)
    walk(start, 0, Map.empty)

  /** The place of each member that a focus reaches, along the arrows or against them. The nearer side wins, and a caller
    * wins when the two distances are equal. A focus has no place.
    */
  private def placesOf(graph: ViewerGraph): Map[NodeId, Place] =
    val foci = fociOf(graph)
    placesOf(foci, stepsTo(graph, foci), stepsFrom(graph, foci))

  /** The number of calls from each node to the nearest focus. */
  private def stepsTo(graph: ViewerGraph, foci: Set[NodeId]): Map[NodeId, Int] =
    distances(foci, id => graph.arrowsByTarget.getOrElse(id, Vector.empty).map(_.source))

  /** The number of calls from the nearest focus to each node. */
  private def stepsFrom(graph: ViewerGraph, foci: Set[NodeId]): Map[NodeId, Int] =
    distances(foci, id => graph.arrowsBySource.getOrElse(id, Vector.empty).map(_.target))

  private def placesOf(foci: Set[NodeId], callers: Map[NodeId, Int], callees: Map[NodeId, Int]): Map[NodeId, Place] =
    (callers.keySet ++ callees.keySet -- foci).iterator
      .flatMap: id =>
        val place = (callers.get(id), callees.get(id)) match
          case (Some(up), Some(down)) => Some(if up <= down then Place.Caller(up) else Place.Callee(down))
          case (Some(up), None)       => Some(Place.Caller(up))
          case (None, Some(down))     => Some(Place.Callee(down))
          case (None, None)           => None
        place.map(id -> _)
      .toMap

  /** The place of an arrow. The arrows that touch a focus have step 1. Each other arrow has step 2 or more, with the
    * side of its head: an arrow to a callee is on the side of the callees.
    */
  private def placeOf(arrow: Arrow, foci: Set[NodeId], places: Map[NodeId, Place]): Option[Place] =
    if foci.contains(arrow.source) then Some(Place.Callee(1))
    else if foci.contains(arrow.target) then Some(Place.Caller(1))
    else
      places.get(arrow.target).map:
        case Place.Callee(n) => Place.Callee(n.max(2))
        case Place.Caller(n) =>
          // The color of the tail. A tail on the other side has no distance as a caller.
          places.get(arrow.source) match
            case Some(Place.Caller(tail)) => Place.Caller(tail.max(2))
            case _                        => Place.Caller(n + 1)

  override def derived(graph: ViewerGraph): Map[ElementId, Attributes] =
    val foci = fociOf(graph)
    if foci.isEmpty then Map.empty
    else
      val places = placesOf(graph)
      val nodes  = places.iterator.map((id, p) => (id: ElementId) -> p.attributes)
      val arrows = graph.arrows.iterator.flatMap((id, a) => placeOf(a, foci, places).map(p => (id: ElementId) -> p.attributes))
      (nodes ++ arrows).toMap

  // ------------------------------------------------------------ the columns

  /** The columns come from the view: they are true for the arrows that the view has. The colors come from the full graph,
    * so after a hide a color and a column can be different. The box of a collapsed group with a focus is a focus.
    */
  override def columns(full: ViewerGraph, view: ViewerGraph): Option[Columns] =
    val sources = fociOf(full)
    val foci = view.nodeIds.filter: id =>
      sources.contains(id) || view.nodesBehind(full, id).exists(_.exists(sources.contains))
    Option.when(foci.nonEmpty):
      val (up, down) = (stepsTo(view, foci), stepsFrom(view, foci))
      val columnOf = placesOf(foci, up, down).view.mapValues:
        case Place.Caller(n) => -n
        case Place.Callee(n) => n
      Columns.of(view, columnOf.toMap ++ foci.map(_ -> 0), up, down)

  // ------------------------------------------------------------ the stacks

  /** The overrides of each method with more than [[LargestOpenSet]] of them.
    *
    * An override with two bases goes to the first base, in the order of the ids. Thus two stacks have no common member.
    * The focus is in no stack, and the box of a collapsed group and the node of a stack are in no stack.
    */
  override def stacks(graph: ViewerGraph): Seq[NodeStack] =
    val dispatches = graph.arrows.values.filter(a => is(a.attributes, Kind, "dispatch")).toVector
    if dispatches.sizeIs <= LargestOpenSet then Seq.empty
    else
      def canStack(id: NodeId): Boolean =
        graph.nodes.get(id).exists(n => !is(n.attributes, Focus, "true")) && !graph.standInIds.contains(id)
      dispatches
        .filter(a => a.source != a.target && canStack(a.target) && !graph.standInIds.contains(a.source))
        .groupBy(_.source)
        .toVector
        .sortBy((base, _) => base.value)
        .foldLeft((Vector.empty[NodeStack], Set.empty[NodeId])):
          case ((made, taken), (base, all)) =>
            val own     = all.filterNot(a => taken.contains(a.target))
            val members = own.map(_.target).toSet
            if members.sizeIs <= LargestOpenSet then (made, taken)
            else (made :+ NodeStack(stackId(graph, base), base, members, own.map(_.id).toSet, stackAttributes(graph, base, members)), taken ++ members)
        ._1

  /** An id that no node of `graph` has. */
  private def stackId(graph: ViewerGraph, base: NodeId): NodeId =
    Iterator.iterate(s"overrides of ${base.value}")(_ + "'").map(NodeId(_)).dropWhile(graph.nodeIds.contains).next()

  private def stackAttributes(graph: ViewerGraph, base: NodeId, members: Set[NodeId]): Attributes =
    val label = graph.nodes.get(base).flatMap(_.attributes.get(Label)).getOrElse(AttrValue(base.value))
    val more  = members.exists(id => graph.nodes.get(id).exists(n => is(n.attributes, Truncated, "true")))
    Attributes(Map(Label.attrId -> label)) ++ Attributes.of(
      (Seq(Kind.value -> "function", StackAttr -> "true") ++ Option.when(more)(Truncated.value -> "true"))*
    )

  // ------------------------------------------------------------ the drawing

  override def arrange(full: ViewerGraph, view: ViewerGraph, freeLayout: Boolean): ViewerGraph =
    val owners = Owners(full)
    val places = if view.stacks.isEmpty then Map.empty else placesOf(full)
    val looked = view.modifyElements.using: e =>
      e.copy(nodes = e.nodes.transform: (id, node) =>
        view.stacks.get(id) match
          case Some(stack) => node.modifyAttrs.using(asNearest(full, stack, places, owners, _))
          case None        => node)
    val labelled = looked.modifyElements.using: e =>
      e.copy(nodes = e.nodes.transform: (id, node) =>
        labelOf(view, owners, id, node).fold(node)(l => node.modifyAttrs.using(_ + (Label.attrId -> AttrValue(l)))))
    if freeLayout then labelled else withPorts(labelled)

  /** The attributes of the node of a stack: the looks of the member that is nearest to the focus, and the attributes of
    * the stack. The tooltip names the type of each member.
    */
  private def asNearest(full: ViewerGraph, stack: NodeStack, places: Map[NodeId, Place], owners: Owners, own: Attributes): Attributes =
    val nearest = stack.members.toSeq.sortBy(id => (places.get(id).fold(Int.MaxValue)(_.steps), id.value)).headOption
    val look    = nearest.flatMap(full.nodes.get).fold(Attributes.empty)(_.attributes - Truncated)
    val names   = stack.members.toVector.map(id => TextUtils.escape(owners.nameOf(id).getOrElse(id.value))).sorted
    val shown   = names.take(MaxNamesInTooltip) ++ Option.when(names.sizeIs > MaxNamesInTooltip)(s"and ${names.size - MaxNamesInTooltip} more")
    look ++ CallGraph.nodes.modifiers.filter(_.appliesTo(own)).foldLeft(own)(_ ++ _.look.attributes) ++
      Attributes.of(Tooltip.attrId.value -> shown.mkString("\\n"))

  private val MaxNamesInTooltip = 30

  /** The type or the file, and the package, of each member. They come from the full graph, so the color of a package does
    * not change with a hide.
    */
  private final class Owners(full: ViewerGraph):
    private def isKind(id: GroupId, kinds: Set[String]): Boolean =
      full.groups.get(id).flatMap(_.attributes.get(Kind)).exists(k => kinds.contains(k.toString))

    private val packageMarks: Map[GroupId, PackageMark] =
      full.groupIds.filter(isKind(_, Set("package"))).toVector.sortBy(_.value).zipWithIndex
        .map((id, i) => id -> Packages(i % Packages.size))
        .toMap

    /** The nearest group of one of `kinds` that holds the member `id`. A walk up the groups, with a limit, because a bad
      * membership map must not loop.
      */
    private def nearest(id: NodeId, kinds: Set[String]): Option[GroupId] =
      Iterator.iterate(full.membership(id))(_.flatMap(full.membership)).take(64).takeWhile(_.isDefined).flatten.find(isKind(_, kinds))

    /** The name of the type or of the file of a member, with no keyword: `Settings` for `object Settings`. It is the
      * drawn text, so a backslash is a character. A label or a tooltip needs its DOT form (`TextUtils.escape`): else
      * Graphviz changes `\N` in the name into the name of the node.
      */
    def nameOf(id: NodeId): Option[String] =
      nearest(id, Set("type", "file")).flatMap(full.groups.get).map(g => LabelSummary.short(g.label)).filter(_.nonEmpty).map(withoutKeyword)

    def packageMarkOf(id: NodeId): Option[PackageMark] = nearest(id, Set("package")).flatMap(packageMarks.get)

  private val Keyword = """^(?:(?:abstract|sealed|final|open|case|package) )*(?:class|trait|object|enum|interface|struct|module|type) (?=\S)""".r

  private[notation] def withoutKeyword(label: String): String = Keyword.replaceFirstIn(label, "")

  /** The HTML-like label of a member: its type, with the square of its package, above its name. None when the label must
    * stay as it is: a label with markup in the source, a record, a collapsed group, or a node with no known kind.
    *
    * The attributes have single quotes. A Mermaid label cannot hold a double quote: the Mermaid writer escapes it, and
    * the value of each attribute then has two more quotes in it.
    */
  private def labelOf(view: ViewerGraph, owners: Owners, id: NodeId, node: ViewerNode): Option[String] =
    val attrs    = node.attributes
    val defaults = view.elements.defaultNodeAttributes
    val skip = view.proxyOrigin(id).isDefined || CallGraph.nodes.kindOf(attrs).isEmpty || HtmlLabels.isHtml(node.shownLabel(defaults)) ||
      view.isRecordNode(id)
    Option.unless(skip):
      val focus = is(attrs, Focus, "true")
      val plain = HtmlLabels.labelValue(node.shownText(defaults), html = false)
      val name  = LabelSummary.lines(plain, maxLen = Int.MaxValue, maxLines = Int.MaxValue).map(escape).mkString("<BR ALIGN='LEFT'/>")
      val more  = if is(attrs, Truncated, "true") then font(s" $MoreMark", 11, if focus then MoreOnFocus else More) else ""
      val text  = s"<B>${if name.isEmpty then escape(id.value) else name}</B>$more"
      val size  = if focus then 11 else 10
      val color = if focus then OwnerTextOnFocus else OwnerText
      val stack = view.stacks.get(id)
      val owner = stack.fold(owners.nameOf(id))(s => Some(s"${s.members.size} overrides")).map(o => font(escape(TextUtils.escape(o)), size, color))
      val mark  = if stack.isDefined then None else owners.packageMarkOf(id).map(m => font(PackageSign + " ", size - 1, if focus then m.onFocus else m.color))
      val above = mark.toSeq ++ owner
      if above.isEmpty then text
      else
        def row(content: String) = s"<TR><TD ALIGN='LEFT'>$content</TD></TR>"
        s"<TABLE BORDER='0' CELLBORDER='0' CELLSPACING='0' CELLPADDING='0'>${row(above.mkString)}${row(text)}</TABLE>"

  /** `text` in a font. The size is a whole number, because Graphviz reads POINT-SIZE as an integer. */
  private def font(text: String, size: Int, color: String): String =
    s"<FONT FACE='Helvetica' POINT-SIZE='$size' COLOR='$color'>$text</FONT>"

  private def escape(text: String): String =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

  /** The arrows leave a member on the side of its callees and arrive on the side of its callers. A port of the source
    * stays, and a call from a member to itself keeps its loop. Only the `dot` engine has these sides.
    */
  private def withPorts(graph: ViewerGraph): ViewerGraph =
    val attrs = graph.elements.graphAttributes
    if attrs.getAs(Layout) != Layout.dot then graph
    else
      val (tail, head) = attrs.getAs(Rankdir) match
        case Rankdir.LR => ("e", "w")
        case Rankdir.RL => ("w", "e")
        case Rankdir.TB => ("s", "n")
        case Rankdir.BT => ("n", "s")
      graph.modifyElements.using: e =>
        e.copy(arrows = e.arrows.transform: (_, a) =>
          if a.source == a.target then a
          else
            val left = if a.drawnSourcePort.isEmpty then a.withDrawnSourcePort(ArrowPort(None, Some(tail))) else a
            if left.drawnTargetPort.isEmpty then left.withDrawnTargetPort(ArrowPort(None, Some(head))) else left)
