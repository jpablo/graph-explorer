package org.jpablo.graphexplorer.graphviz.dotlang

import fastparse.*

/** The parser of the [[Cst]]: the grammar of [[DotParser]], with the text range of each part.
  *
  * The tokens (ids, ports, keywords, the edge operator) and the whitespace with its comments are the parsers of
  * [[DotParser]]. Thus the two parsers accept the same texts, and `toAst` of the tree is the AST of [[DotParser]].
  * `CstParserSpec` checks this on each file of the Graphviz corpus.
  *
  * A range comes from `Index`. An `Index` after a token is joined with `~~`, so the range does not hold the spaces
  * and the comments after the token. An `Index` is never alone on the right of a `~`: there fastparse gives the index
  * before the spaces, because the right side reads no character.
  */
object CstParser:
  import DotParser.dotWhitespace

  private def idTok[$: P]: P[Cst.IdTok] =
    P(Index ~~ DotParser.id ~~ Index).map((s, id, e) => Cst.IdTok(id, Span(s, e)))

  /** An optional `,` or `;` after an attribute: the index of the character. */
  private def separator[$: P]: P[Option[Int]] =
    P((Index ~~ CharIn(";,")).?)

  private def attr[$: P]: P[Cst.Attr] =
    P(idTok ~ "=" ~ idTok ~ separator).map((k, v, sep) => Cst.Attr(k, v, sep))

  private def attrList[$: P]: P[Cst.AttrList] =
    P(Index ~~ "[" ~ attr.rep ~ "]" ~~ Index).map((s, as, e) => Cst.AttrList(as.toVector, Span(s, e)))

  private def attrLists[$: P]: P[Vector[Cst.AttrList]]  = P(attrList.rep).map(_.toVector)
  private def attrLists1[$: P]: P[Vector[Cst.AttrList]] = P(attrList.rep(1)).map(_.toVector)

  private def nodeRef[$: P]: P[Cst.NodeRef] =
    P(idTok ~ (DotParser.port ~~ Index).?).map:
      case (id, Some((port, end))) => Cst.NodeRef(id, Some(port), Span(id.span.start, end))
      case (id, None)              => Cst.NodeRef(id, None, id.span)

  private def nodeList[$: P]: P[Vector[Cst.NodeRef]] =
    P(nodeRef ~ ("," ~ nodeRef).rep).map((h, t) => h +: t.toVector)

  private def body[$: P]: P[Cst.Body] =
    P(Index ~~ "{" ~ stmtList ~ ("}" ~~ Index)).map((open, stmts, end) => Cst.Body(open, stmts, end - 1))

  private def subgraph[$: P]: P[Cst.Subgraph] =
    P(Index ~~ (DotParser.kw("subgraph") ~ idTok.?).? ~ body).map: (start, id, b) =>
      Cst.Subgraph(id.flatten, b, Span(start, b.close + 1))

  private def end[$: P]: P[Cst.End] =
    P(
      subgraph.map(sg => Cst.End.Sub(sg, sg.span))
        | nodeList.map(ns => Cst.End.Nodes(ns, ns.head.span.to(ns.last.span)))
    )

  /** A statement with no `;`. The `;` comes in [[stmtList]]. */
  private def attrStmt[$: P]: P[Option[Int] => Cst.Stmt] =
    P(Index ~~ DotParser.attrTarget ~ attrLists1).map: (start, target, lists) =>
      semi => Cst.Stmt.Attr(target, lists, Span(start, lists.last.span.end), semi)

  private def assignStmt[$: P]: P[Option[Int] => Cst.Stmt] =
    P(idTok ~ "=" ~ idTok).map: (name, value) =>
      semi => Cst.Stmt.Assign(name, value, name.span.to(value.span), semi)

  private def edgeOrNodeStmt[$: P]: P[Option[Int] => Cst.Stmt] =
    P(end ~ (DotParser.edgeOp ~ end).rep ~ attrLists).map: (first, rest, lists) =>
      val last = lists.lastOption.map(_.span).getOrElse(rest.lastOption.getOrElse(first).span)
      val span = first.span.to(last)
      (first, rest) match
        case (_, rest) if rest.nonEmpty   => semi => Cst.Stmt.Edge(first +: rest.toVector, lists, span, semi)
        case (Cst.End.Nodes(ns, _), _)    => semi => Cst.Stmt.Node(ns, lists, span, semi)
        case (Cst.End.Sub(sg, _), _)      => semi => Cst.Stmt.Sub(sg, lists, span, semi)

  private def stmt[$: P]: P[Option[Int] => Cst.Stmt] =
    P(attrStmt | assignStmt | edgeOrNodeStmt)

  private def stmtList[$: P]: P[Vector[Cst.Stmt]] =
    P((stmt ~ (Index ~~ ";").?).rep).map(_.iterator.map((make, semi) => make(semi)).toVector)

  private def graphP[$: P]: P[(Boolean, Boolean, Option[Cst.IdTok], Cst.Body)] =
    P(
      Start ~ (DotParser.kw("strict").map(_ => true) | Pass.map(_ => false))
        ~ (DotParser.kw("digraph").map(_ => true) | DotParser.kw("graph").map(_ => false))
        ~ idTok.? ~ body ~ End
    )

  /** Parse a complete DOT document. The error message is the message of fastparse. */
  def parse(text: String): Either[String, Cst.Graph] =
    fastparse.parse(text, graphP(using _)) match
      case Parsed.Success((strict, directed, id, b), _) =>
        Right(Cst.Graph(text, strict, directed, id, b, Cst.comments(text)))
      case f: Parsed.Failure => Left(f.trace().longMsg)

end CstParser
