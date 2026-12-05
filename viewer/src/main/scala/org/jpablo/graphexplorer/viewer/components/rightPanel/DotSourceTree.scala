package org.jpablo.graphexplorer.viewer.components.rightPanel

import org.jpablo.graphexplorer.graphviz.dotlang.{AttrTarget, Cst, CstParser, Span}
import org.jpablo.graphexplorer.gxcore.patch.{DotIndex, TextEdit, TextPatch}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{GvId, Name}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementId, GroupId, NodeId}

private[rightPanel] object DotSourceTree:
  final case class Row(
      label:         String,
      span:          Span,
      children:      Vector[Row] = Vector.empty,
      value:         Option[Span] = None,
      nodes:         Set[String] = Set.empty,
      groupBody:     Option[Int] = None,
      initiallyOpen: Boolean = false
  ):
    def key: String = groupBody.fold(statementKey(span))(open => s"group-$open")

    def all: Iterator[Row] = Iterator.single(this) ++ children.iterator.flatMap(_.all)

  final class Document(val graph: Cst.Graph):
    val source: String = graph.text

    private def compact(span: Span): String = span.text(source).trim

    val heading: String =
      val kind   = if graph.directed then "digraph" else "graph"
      val prefix = if graph.strict then s"strict $kind" else kind
      graph.id.fold(prefix)(id => s"$prefix ${compact(id.span)}")

    private def names(refs: Vector[Cst.NodeRef]): Set[String] = refs.iterator.map(_.id.id.value).toSet

    private def attribute(attr: Cst.Attr): Row =
      Row(compact(attr.key.span), attr.span, value = Some(attr.value.span))

    private def attributes(lists: Vector[Cst.AttrList]): Vector[Row] = lists match
      case Vector(list) if list.attrs.nonEmpty => list.attrs.map(attribute)
      case many =>
        many.map: list =>
          val label = if list.attrs.isEmpty then "[]" else "[…]"
          Row(label, list.span, list.attrs.map(attribute), initiallyOpen = true)

    private def groupLabel(group: Cst.Subgraph): String =
      val prefix = compact(Span(group.span.start, group.body.open))
      if prefix.isEmpty then "{…}" else s"$prefix {…}"

    private def subgraph(group: Cst.Subgraph, span: Span, lists: Vector[Cst.AttrList] = Vector.empty): Row =
      Row(groupLabel(group), span, group.body.stmts.map(statement) ++ attributes(lists), groupBody = Some(group.body.open))

    private def statement(stmt: Cst.Stmt): Row = stmt match
      case Cst.Stmt.Node(refs, lists, span, _) =>
        Row(compact(refs.head.span.to(refs.last.span)), span, attributes(lists), nodes = names(refs))
      case Cst.Stmt.Edge(ends, lists, span, _) =>
        val operator = if graph.directed then " -> " else " -- "
        val operands = ends.map:
          case Cst.End.Nodes(_, span) => compact(span)
          case Cst.End.Sub(group, _)  => groupLabel(group)
        val groups = ends.collect { case Cst.End.Sub(group, _) => subgraph(group, group.span) }
        val refs   = ends.collect { case Cst.End.Nodes(nodes, _) => nodes }.flatten
        Row(operands.mkString(operator), span, groups ++ attributes(lists), nodes = names(refs))
      case Cst.Stmt.Attr(target, lists, span, _) =>
        val label = compact(Span(span.start, lists.head.open))
        Row(s"$label […]", span, attributes(lists), initiallyOpen = target == AttrTarget.Graph)
      case Cst.Stmt.Assign(name, value, span, _) =>
        Row(compact(name.span), span, value = Some(value.span))
      case Cst.Stmt.Sub(group, lists, span, _) =>
        subgraph(group, span, lists)

    val rows: Vector[Row] =
      val comments = graph.comments.iterator.buffered
      def before(end: Int): Vector[Row] =
        val prefix = Vector.newBuilder[Row]
        while comments.hasNext && comments.head.span.start < end do
          val comment = comments.next()
          prefix += Row(compact(comment.span), comment.span)
        prefix.result()

      def withComments(children: Vector[Row], end: Int): Vector[Row] =
        children.flatMap: row =>
          before(row.span.start) :+ row.copy(children = withComments(row.children, row.span.end))
        .appendedAll(before(end))

      withComments(graph.body.stmts.map(statement), source.length)

    private lazy val index = DotIndex(graph)
    private lazy val nodeRows = rows.iterator.flatMap(_.all).flatMap(row => row.nodes.iterator.map(_ -> row.key))
      .toVector.groupMap(_._1)(_._2)

    /** The graph can have several source occurrences for one canvas element. */
    def matches(selection: Set[ElementId], model: ViewerGraph): Set[String] =
      selection.flatMap:
        case id: NodeId => nodeRows.getOrElse(id.value, Vector.empty)
        case id: GroupId =>
          model.groups.get(id).toVector.flatMap: group =>
            val attrs = group.attributes.values
            val scope =
              for
                number <- attrs.get(GvId.attrId).flatMap(_.toString.toIntOption)
                name   <- attrs.get(Name.attrId)
                scope  <- index.subgraphs.lift(number) if scope.name == name.toString
              yield scope
            scope.toVector.flatMap(_.bodies.map(body => s"group-${body.open}"))
        case id: ArrowId =>
          model.arrows.get(id).toVector.flatMap: arrow =>
            def sameEnds(edge: DotIndex.Edge): Boolean =
              (edge.tail == arrow.source.value && edge.head == arrow.target.value) ||
                (!graph.directed && edge.tail == arrow.target.value && edge.head == arrow.source.value)
            val exact = index.edgeOfGvid.get(arrow.seq).map(index.edges).filter(sameEnds)
            val edges =
              if graph.strict then index.edges.filter(sameEnds)
              else exact.toVector
            edges.map(edge => statementKey(edge.stmt.span))

  private def statementKey(span: Span): String = s"statement-${span.start}-${span.end}"

  def parse(source: String): Either[String, Document] = CstParser.parse(source).map(new Document(_))

  /** Change one concrete value. Reparse to check that the replacement still occupies exactly one value token. */
  def replaceValue(source: String, span: Span, input: String): Either[String, String] =
    val replacement = input.trim
    val valueSpan   = Span(span.start, span.start + replacement.length)
    val next        = TextPatch(Vector(TextEdit(span, replacement)))(source)
    parse(next).toOption
      .filter(_.rows.iterator.flatMap(_.all).exists(_.value.contains(valueSpan)))
      .map(_ => next)
      .toRight("Enter one DOT value, such as 20 or \"Quick Sort\".")
