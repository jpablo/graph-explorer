package org.jpablo.graphexplorer.viewer.components.rightPanel

import org.jpablo.graphexplorer.graphviz.dotlang.{AttrTarget, Cst, CstParser, Span}
import org.jpablo.graphexplorer.gxcore.patch.{DotIndex, TextEdit, TextPatch}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{GvId, Name}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{Arrow, ArrowId, ElementId, GroupId, NodeId, ViewerGroup}

private[rightPanel] object DotSourceTree:
  enum FieldKind(val label: String, val hint: String) derives CanEqual:
    case Value extends FieldKind("DOT value", "Enter one DOT value, such as 20 or \"Quick Sort\".")
    case Node  extends FieldKind("Node references", "Enter a node ID or a comma-separated list of node IDs.")
    case Arrow extends FieldKind("Arrow endpoints", "Enter the endpoints with the DOT arrow operator between them.")
    case Group extends FieldKind("Subgraph header", "Enter a subgraph header, such as subgraph cluster_back.")

  final case class Field(span: Span, kind: FieldKind) derives CanEqual

  final case class Row(
      label:         String,
      span:          Span,
      children:      Vector[Row] = Vector.empty,
      field:         Option[Field] = None,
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
      Row(compact(attr.key.span), attr.span, field = Some(Field(attr.value.span, FieldKind.Value)))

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
      val start      = group.span.start
      val keywordEnd = if start == group.body.open then start else start + "subgraph".length
      val header     = Span(start, group.id.fold(keywordEnd)(_.span.end))
      Row(
        groupLabel(group),
        span,
        group.body.stmts.map(statement) ++ attributes(lists),
        field = Some(Field(header, FieldKind.Group)),
        groupBody = Some(group.body.open)
      )

    private def statement(stmt: Cst.Stmt): Row = stmt match
      case Cst.Stmt.Node(refs, lists, span, _) =>
        val head = refs.head.span.to(refs.last.span)
        Row(compact(head), span, attributes(lists), field = Some(Field(head, FieldKind.Node)), nodes = names(refs))
      case Cst.Stmt.Edge(ends, lists, span, _) =>
        val operator = if graph.directed then " -> " else " -- "
        val operands = ends.map:
          case Cst.End.Nodes(_, span) => compact(span)
          case Cst.End.Sub(group, _)  => groupLabel(group)
        val groups = ends.collect { case Cst.End.Sub(group, _) => subgraph(group, group.span) }
        val refs   = ends.collect { case Cst.End.Nodes(nodes, _) => nodes }.flatten
        val head   = ends.head.span.to(ends.last.span)
        Row(operands.mkString(operator), span, groups ++ attributes(lists), field = Some(Field(head, FieldKind.Arrow)), nodes = names(refs))
      case Cst.Stmt.Attr(target, lists, span, _) =>
        val label = compact(Span(span.start, lists.head.open))
        Row(s"$label […]", span, attributes(lists), initiallyOpen = target == AttrTarget.Graph)
      case Cst.Stmt.Assign(name, value, span, _) =>
        Row(compact(name.span), span, field = Some(Field(value.span, FieldKind.Value)))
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

    private def groupRows(group: ViewerGroup): Vector[String] =
      val attrs = group.attributes.values
      val scope =
        for
          number <- attrs.get(GvId.attrId).flatMap(_.toString.toIntOption)
          name   <- attrs.get(Name.attrId)
          scope  <- index.subgraphs.lift(number) if scope.name == name.toString
        yield scope
      scope.toVector.flatMap(_.bodies.map(body => s"group-${body.open}"))

    private def arrowRows(arrow: Arrow): Vector[String] =
      val ends = endpointPair(arrow.source.value, arrow.target.value)
      def sameEnds(edge: DotIndex.Edge): Boolean =
        endpointPair(edge.tail, edge.head) == ends
      val edges =
        if graph.strict then edgesByEnds.getOrElse(ends, Vector.empty)
        else index.edgeOfGvid.get(arrow.seq).map(index.edges).filter(sameEnds).toVector
      edges.map(edge => statementKey(edge.stmt.span))

    private def endpointPair(tail: String, head: String): (String, String) =
      if !graph.directed && head < tail then head -> tail else tail -> head

    private lazy val edgesByEnds = index.edges.groupBy(edge => endpointPair(edge.tail, edge.head))

    /** The graph can have several source occurrences for one canvas element. */
    def matches(selection: Set[ElementId], model: ViewerGraph): Set[String] =
      selection.flatMap:
        case id: NodeId  => nodeRows.getOrElse(id.value, Vector.empty)
        case id: GroupId => model.groups.get(id).toVector.flatMap(groupRows)
        case id: ArrowId => model.arrows.get(id).toVector.flatMap(arrowRows)

    /** A chained arrow or a node list can select several canvas elements at once. */
    def elements(row: Row, model: ViewerGraph): Set[ElementId] =
      row.field.map(_.kind) match
        case Some(FieldKind.Node)  => row.nodes.iterator.map(NodeId(_)).filter(model.nodes.contains).toSet
        case Some(FieldKind.Group) => model.groups.valuesIterator.filter(groupRows(_).contains(row.key)).map(_.id).toSet
        case Some(FieldKind.Arrow) => model.arrows.valuesIterator.filter(arrowRows(_).contains(row.key)).map(_.id).toSet
        case _                     => Set.empty

    /** Keep the edit inside the field and verify that it still belongs to the same kind of row. */
    def replace(row: Row, field: Field, input: String): Either[String, String] =
      val text = input.trim
      val inserted =
        if field.kind == FieldKind.Group && field.span.isEmpty && text.nonEmpty then s"$text "
        else text
      val next      = TextPatch(Vector(TextEdit(field.span, inserted)))(source)
      val expected  = Field(Span(field.span.start, field.span.start + text.length), field.kind)
      val groupBody = row.groupBody.map(_ + inserted.length - field.span.length)
      val valid = parse(next).exists: document =>
        document.rows.iterator.flatMap(_.all).exists: candidate =>
          if field.kind == FieldKind.Group then
            candidate.groupBody == groupBody && candidate.field.exists(_.span.length == text.length)
          else candidate.field.contains(expected)
      Either.cond(valid, next, field.kind.hint)

  private def statementKey(span: Span): String = s"statement-${span.start}-${span.end}"

  def parse(source: String): Either[String, Document] = CstParser.parse(source).map(new Document(_))
