package org.jpablo.graphexplorer.graphviz.dotlang

/** A range of the source text. `start` is the index of the first character, and `end` is the index after the last
  * character. Thus `text.substring(start, end)` gives the text of the range.
  */
final case class Span(start: Int, end: Int) derives CanEqual:
  require(0 <= start && start <= end, s"bad span $start..$end")

  def length: Int                     = end - start
  def isEmpty: Boolean                = start == end
  def text(source: String): String    = source.substring(start, end)
  def contains(other: Span): Boolean  = start <= other.start && other.end <= end
  def overlaps(other: Span): Boolean  = start < other.end && other.start < end
  def to(other: Span): Span           = Span(start, other.end)

/** A concrete syntax tree (CST) of a DOT text.
  *
  * The tree has the same statements as the [[Ast]] of [[DotParser]] (`toAst` gives the same [[Graph]]), and it also
  * keeps the text range of each statement, each attribute list, each attribute and each id. The comments are in
  * [[Cst.Graph.comments]]. A text patch uses the ranges: it changes one value or adds one attribute, and each other
  * character of the text stays the same.
  *
  * The tree keeps two forms that the AST changes:
  *
  *   - A node statement with a node list (`a, b [color=red]`) is one [[Cst.Stmt.Node]] with two node references. The
  *     AST has one node statement for each node.
  *   - A subgraph statement with attribute lists (`{a b} [color=red]`) keeps the lists. The AST drops them, as
  *     Graphviz does.
  */
object Cst:

  /** An id token. `span` holds the whole token: the quotes of a quoted string, the `<` and `>` of an HTML-like
    * string, and each part of a `"a" + "b"` concatenation.
    */
  final case class IdTok(id: Id, span: Span) derives CanEqual:
    /** True when the token is a quoted string in `source`. */
    def isQuoted(source: String): Boolean = !id.html && source.charAt(span.start) == '"'

  /** A node reference: an id and an optional port (`web`, `"a b":p:n`). `span` holds the id and the port. */
  final case class NodeRef(id: IdTok, port: Option[Port], span: Span) derives CanEqual:
    def toAst: NodeId = NodeId(id.id, port)

  /** One `key = value` pair. `separator` is the index of the `,` or `;` after the pair, if the text has one. */
  final case class Attr(key: IdTok, value: IdTok, separator: Option[Int]) derives CanEqual:
    def span: Span = key.span.to(value.span)

    /** The range of the pair and its separator. */
    def spanWithSeparator: Span = Span(key.span.start, separator.fold(value.span.end)(_ + 1))

  /** One `[ ... ]` attribute list. `span` starts at `[` and ends after `]`. */
  final case class AttrList(attrs: Vector[Attr], span: Span) derives CanEqual:
    def open: Int  = span.start
    def close: Int = span.end - 1

  /** One end of an edge statement. */
  enum End derives CanEqual:
    /** A node, or a node list (`a, b`). The AST makes a node list an anonymous subgraph. */
    case Nodes(nodes: Vector[NodeRef], span: Span)

    /** A subgraph end. `span` is the span of the subgraph. */
    case Sub(subgraph: Subgraph, span: Span)

    def span: Span

  /** The `{ ... }` of a graph or of a subgraph. `open` is the index of `{`, and `close` is the index of `}`. */
  final case class Body(open: Int, stmts: Vector[Stmt], close: Int) derives CanEqual

  /** A subgraph: `subgraph name { ... }`, `subgraph { ... }` or `{ ... }`. */
  final case class Subgraph(id: Option[IdTok], body: Body, span: Span) derives CanEqual

  /** A statement. `span` starts at the first token and ends after the last token. It does not hold the `;`.
    * `semicolon` is the index of the `;` after the statement, if the text has one.
    */
  enum Stmt derives CanEqual:
    /** A node statement. `nodes` has more than one node for a node list (`a, b [color=red]`). */
    case Node(nodes: Vector[NodeRef], lists: Vector[AttrList], span: Span, semicolon: Option[Int])

    /** An edge statement with two or more ends. */
    case Edge(ends: Vector[End], lists: Vector[AttrList], span: Span, semicolon: Option[Int])

    /** A default statement: `graph [...]`, `node [...]` or `edge [...]`. */
    case Attr(target: AttrTarget, lists: Vector[AttrList], span: Span, semicolon: Option[Int])

    /** A graph attribute: `name = value`. */
    case Assign(name: IdTok, value: IdTok, span: Span, semicolon: Option[Int])

    /** A subgraph statement. The AST drops `lists`, as Graphviz does. */
    case Sub(subgraph: Subgraph, lists: Vector[AttrList], span: Span, semicolon: Option[Int])

    def span: Span
    def semicolon: Option[Int]

    /** The range of the statement and its `;`. */
    def spanWithSemicolon: Span = Span(span.start, semicolon.fold(span.end)(_ + 1))

    /** The attribute lists of the statement. An `Assign` has none. */
    def attrLists: Vector[AttrList] = this match
      case Stmt.Node(_, lists, _, _) => lists
      case Stmt.Edge(_, lists, _, _) => lists
      case Stmt.Attr(_, lists, _, _) => lists
      case Stmt.Assign(_, _, _, _)   => Vector.empty
      case Stmt.Sub(_, lists, _, _)  => lists

  /** A comment: `// ...` or `# ...` up to the end of the line (`block` is false), or `/* ... */` (`block` is true).
    * The span of a line comment does not hold the line ending.
    */
  final case class Comment(span: Span, block: Boolean) derives CanEqual

  /** The tree of a whole DOT text. `text` is the source. */
  final case class Graph(
      text:     String,
      strict:   Boolean,
      directed: Boolean,
      id:       Option[IdTok],
      body:     Body,
      comments: Vector[Comment]
  ) derives CanEqual:

    /** The same graph as [[DotParser.parse]] gives for `text`. */
    def toAst: org.jpablo.graphexplorer.graphviz.dotlang.Graph =
      org.jpablo.graphexplorer.graphviz.dotlang.Graph(strict, directed, id.map(_.id), Cst.toAst(body.stmts))

    /** True when a comment overlaps `span`. */
    def hasComment(span: Span): Boolean = comments.exists(c => c.span.overlaps(span))

  /** The AST statements of CST statements, with the rules of [[DotParser]]. */
  def toAst(stmts: Vector[Stmt]): List[org.jpablo.graphexplorer.graphviz.dotlang.Stmt] =
    import org.jpablo.graphexplorer.graphviz.dotlang.Stmt as A
    def attrs(lists: Vector[AttrList]): AttrList0 = lists.iterator.flatMap(_.attrs).map(a => (a.key.id, a.value.id)).toList
    def sub(sg: Subgraph): org.jpablo.graphexplorer.graphviz.dotlang.Subgraph =
      org.jpablo.graphexplorer.graphviz.dotlang.Subgraph(sg.id.map(_.id), toAst(sg.body.stmts))
    def end(e: End): EdgeEnd = e match
      case End.Nodes(Vector(n), _) => EdgeEnd.Node(n.toAst)
      case End.Nodes(ns, _) =>
        EdgeEnd.Sub(org.jpablo.graphexplorer.graphviz.dotlang.Subgraph(None, ns.toList.map(n => A.NodeStmt(n.toAst, Nil))))
      case End.Sub(sg, _) => EdgeEnd.Sub(sub(sg))
    stmts.toList.flatMap:
      case Stmt.Node(nodes, lists, _, _)     => nodes.toList.map(n => A.NodeStmt(n.toAst, attrs(lists)))
      case Stmt.Edge(ends, lists, _, _)      => List(A.EdgeStmt(ends.toList.map(end), attrs(lists)))
      case Stmt.Attr(target, lists, _, _)    => List(A.AttrStmt(target, attrs(lists)))
      case Stmt.Assign(name, value, _, _)    => List(A.Assign(name.id, value.id))
      case Stmt.Sub(subgraph, _, _, _)       => List(A.SubStmt(sub(subgraph)))

  private type AttrList0 = org.jpablo.graphexplorer.graphviz.dotlang.AttrList

  /** The comments of a DOT text. The scan knows quoted strings (with `\` escapes) and HTML-like strings (with nested
    * `<` and `>`), so a `//` in a string is not a comment. The rules are the rules of the whitespace of [[DotParser]]:
    * `//` and `#` start a line comment, and a slash with a star starts a block comment.
    */
  def comments(text: String): Vector[Comment] =
    val out = Vector.newBuilder[Comment]
    var i   = 0
    val n   = text.length
    while i < n do
      text.charAt(i) match
        case '"' =>
          i += 1
          while i < n && text.charAt(i) != '"' do i += (if text.charAt(i) == '\\' then 2 else 1)
          i += 1
        case '<' =>
          var depth = 0
          var done  = false
          while i < n && !done do
            text.charAt(i) match
              case '<' => depth += 1
              case '>' => depth -= 1; if depth == 0 then done = true
              case _   => ()
            i += 1
        case '#' =>
          val start = i
          while i < n && text.charAt(i) != '\n' && text.charAt(i) != '\r' do i += 1
          out += Comment(Span(start, i), block = false)
        case '/' if i + 1 < n && text.charAt(i + 1) == '/' =>
          val start = i
          while i < n && text.charAt(i) != '\n' && text.charAt(i) != '\r' do i += 1
          out += Comment(Span(start, i), block = false)
        case '/' if i + 1 < n && text.charAt(i + 1) == '*' =>
          val start = i
          val close = text.indexOf("*/", i + 2)
          i = if close < 0 then n else close + 2
          out += Comment(Span(start, i), block = true)
        case _ => i += 1
    out.result()

end Cst
