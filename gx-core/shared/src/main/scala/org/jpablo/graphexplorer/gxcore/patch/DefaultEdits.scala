package org.jpablo.graphexplorer.gxcore.patch

import org.jpablo.graphexplorer.graphviz.dotlang.{AttrTarget, Cst, CstParser, Span}
import org.jpablo.graphexplorer.gxcore.command.{AttributeForms, SourceCommand, SourceCommands}
import org.jpablo.graphexplorer.gxcore.fs.LineEnding
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{GvId, Style}
import org.jpablo.graphexplorer.viewer.graph.{DefaultTarget, RowSources, ValueSource, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*

import scala.util.control.NonFatal

/** The place of one `node [...]` or `edge [...]` statement: the `index`-th statement of its kind in the body of the group
  * `scope`, or of the root graph. The index 0 of a scope with no such statement is the place of a new one.
  */
final case class DefaultPlace(scope: Option[GroupId], target: DefaultTarget, index: Int = 0) derives CanEqual

/** The values of the default statements of a DOT text, and the edit of one of them (ADR 0007, step 5).
  *
  * The edit changes the text, not the graph. The graph cannot do it: an element has its effective values there, and
  * `b [color=red]` under `node [color=red]` is equal to `b`. In the text the two are different. Thus `b` keeps its red when
  * the default changes, as in Graphviz.
  *
  * ==The sample==
  *
  * The [[Sample]] of a statement is a small DOT text. It has the statements in force before the statement, and one element
  * with the attribute lists of the statement, character by character. The parse of this text gives a real element with the
  * values of the statement as its own values, over the base that the earlier statements give. Thus the rows, the sources of
  * the values and the edits are those of an element, and no rule has a second definition. For example, a new fill color
  * also gives the style `filled`.
  *
  * After an edit of the element, its new attribute lists go back to the statement. `DotPatches.plan` verifies the edit in
  * the sample (law L1). The text outside the statement does not change (law L3).
  */
object DefaultEdits:

  private type Parse = String => Either[String, ViewerGraph]

  /** One default statement with its values.
    *
    * @param place   the place of the statement
    * @param span    the statement in the text. None: the text does not have it yet
    * @param graph   the graph of the sample
    * @param element the element of the sample: a node or an arrow. Its values are the values of the statement
    * @param sources the source of the value of each row. A value of an earlier statement has the scope of that statement
    * @param places  the place of the earlier statement that gives the value of a row
    */
  final case class Entry(
      place:   DefaultPlace,
      span:    Option[Span],
      graph:   ViewerGraph,
      element: ElementId,
      sources: RowSources,
      places:  Map[AttributeId, DefaultPlace]
  ) derives CanEqual

  /** The `target` statements of `scope`, in the order of the text. With no statement, the result has the place of a new one.
    * The result is never empty.
    *
    * @param graph the graph of `text`. It gives the subgraph of a group
    */
  def entries(
      text:   String,
      graph:  ViewerGraph,
      scope:  Option[GroupId],
      target: DefaultTarget,
      parse:  Parse
  ): Either[Fallback, Vector[Entry]] =
    located(text, graph, scope, target).flatMap: found =>
      val places = (0 until math.max(1, found.statements.size)).toVector
      places.foldLeft[Either[Fallback, Vector[Entry]]](Right(Vector.empty)): (done, i) =>
        for
          all    <- done
          sample <- found.sample(i, parse)
        yield
          val place = DefaultPlace(scope, target, i)
          all :+ Entry(place, found.statements.lift(i).map(_.span), sample.graph, sample.element, sample.sources, sample.places)

  /** The patch for a write of the rows of the statement `place`. `next` is the new map of the rows. */
  def write(text: String, graph: ViewerGraph, place: DefaultPlace, next: AttributeUpdates, parse: Parse): Either[Fallback, Planned] =
    edit(text, graph, place, parse)((sample, id) => AttributeForms.elements(sample, Set(id), next))

  /** The patch that removes each value of the statement `place`, as `ResetAttributes` does for an element. */
  def reset(text: String, graph: ViewerGraph, place: DefaultPlace, parse: Parse): Either[Fallback, Planned] =
    edit(text, graph, place, parse)((_, id) => Vector(SourceCommand.ResetAttributes(Set(id))))

  private def edit(text: String, graph: ViewerGraph, place: DefaultPlace, parse: Parse)(
      commands: (ViewerGraph, ElementId) => Seq[SourceCommand]
  ): Either[Fallback, Planned] =
    for
      found   <- located(text, graph, place.scope, place.target)
      sample  <- found.sample(place.index, parse)
      after   <- commands(sample.graph, sample.element).foldLeft[Either[Fallback, ViewerGraph]](Right(sample.graph)): (g, command) =>
                   g.flatMap(SourceCommands.run(_, command).left.map(e => Fallback.NotAttributeEdit(e.message)).flatMap: result =>
                     result.updatedGraph.toRight(Fallback.NotAttributeEdit(s"${command.name} gave no graph")))
      planned <- DotPatches.plan(sample.text, sample.graph, after, parse)
      lists   <- if planned.patch.isEmpty then Right(None) else sampleLists(planned.text).map(Some(_))
    yield
      val patch = lists.fold(TextPatch.empty)(found.withLists(place.index, _))
      Planned(patch, patch(text))

  /** The attribute lists of the element of a sample text, or "" when it has none. The element is the last statement. */
  private def sampleLists(sample: String): Either[Fallback, String] =
    CstParser.parse(sample).left.map(Fallback.NoTree(_)).map: cst =>
      cst.body.stmts.lastOption.fold("")(listsText(sample, _))

  /** The attribute lists of `stmt` as one text, with what is between them. */
  private def listsText(text: String, stmt: Cst.Stmt): String =
    stmt.attrLists match
      case lists if lists.nonEmpty => lists.head.span.to(lists.last.span).text(text)
      case _                       => ""

  private final case class Sample(
      text:    String,
      graph:   ViewerGraph,
      element: ElementId,
      sources: RowSources,
      places:  Map[AttributeId, DefaultPlace]
  )

  private def located(text: String, graph: ViewerGraph, scope: Option[GroupId], target: DefaultTarget): Either[Fallback, Located] =
    try
      CstParser.parse(text).left.map(e => Fallback.NoTree(e.linesIterator.nextOption().getOrElse(e))).map: cst =>
        val index   = DotIndex(cst)
        val planner = DotPatches.Planner(cst, index, graph)
        Located(cst, planner, graph, target, pathTo(index, scope.fold(index.root)(planner.scopeOf)))
    catch
      case r: DotPatches.Refused => Left(r.fallback)
      case NonFatal(e)           => Left(Fallback.ModelError(Option(e.getMessage).getOrElse(e.toString)))

  /** The scopes from the root graph to `scope`, each with the number of its subgraph. */
  private def pathTo(index: DotIndex, scope: DotIndex.Scope): Vector[(DotIndex.Scope, Option[Int])] =
    def number(s: DotIndex.Scope): Option[Int] = Some(index.subgraphs.indexWhere(_ eq s)).filter(_ >= 0)
    def walk(from: DotIndex.Scope): Option[Vector[DotIndex.Scope]] =
      if from eq scope then Some(Vector(from))
      else from.children.iterator.flatMap(walk).nextOption().map(from +: _)
    walk(index.root).getOrElse(Vector(scope)).map(s => s -> number(s))

  /** The `target` statements of the last scope of `path` in the text. */
  private final class Located(
      cst:     Cst.Graph,
      planner: DotPatches.Planner,
      graph:   ViewerGraph,
      target:  DefaultTarget,
      path:    Vector[(DotIndex.Scope, Option[Int])]
  ):
    private val text  = cst.text
    private val scope = path.last._1

    private def isTarget(t: AttrTarget): Boolean = target match
      case DefaultTarget.Node => t == AttrTarget.Node
      case DefaultTarget.Edge => t == AttrTarget.Edge

    private def statementsOf(s: DotIndex.Scope): Vector[Cst.Stmt.Attr] =
      s.bodies.flatMap(_.stmts).collect { case stmt @ Cst.Stmt.Attr(t, _, _, _) if isTarget(t) => stmt }

    val statements: Vector[Cst.Stmt.Attr] = statementsOf(scope)

    private val body: Cst.Body = scope.bodies.head

    /** The statements before the first node, arrow or subgraph of the scope. A new default goes after them, so that it
      * reaches each element of the scope (the rule G1 of ADR 0007).
      */
    private val leading: Vector[Cst.Stmt] = body.stmts.takeWhile:
      case _: Cst.Stmt.Assign | _: Cst.Stmt.Attr => true
      case _                                     => false

    private val newAt: Int = leading.lastOption.fold(body.open + 1)(_.spanWithSemicolon.end)

    private lazy val groupOfNumber: Map[Int, GroupId] =
      graph.elements.groups.iterator.flatMap((id, g) => g.attributes.get(GvId).flatMap(_.toString.toIntOption).map(_ -> id)).toMap

    def sample(index: Int, parse: Parse): Either[Fallback, Sample] =
      // A place can be older than the text. Only the index 0 can name a statement that the text does not have.
      if index > 0 && !statements.isDefinedAt(index) then Left(Fallback.Unmapped("the text does not have this default statement"))
      else sampleAt(statements.lift(index), parse)

    private def sampleAt(own: Option[Cst.Stmt.Attr], parse: Parse): Either[Fallback, Sample] =
      val at  = own.fold(newAt)(_.span.start)
      // The statements in force before this one: those of the outer scopes, then those of this scope.
      val earlier = path.flatMap: (s, number) =>
        statementsOf(s).zipWithIndex.filter(_._1.span.start < at).map: (stmt, i) =>
          DefaultPlace(number.flatMap(groupOfNumber.get), target, i) -> stmt
      val (graphKind, element) = (if cst.directed then "digraph" else "graph", target) match
        case (kind, DefaultTarget.Node) => kind -> "sample"
        case (kind, DefaultTarget.Edge) => kind -> (if cst.directed then "a -> b" else "a -- b")
      val lists = own.fold("")(stmt => " " + listsText(text, stmt))
      val eol   = LineEnding.detect(text).chars
      val out   = (s"$graphKind {" +: earlier.map((_, stmt) => s"${stmt.span.text(text)}$eol;") :+ s"$element$lists" :+ "}").mkString("", eol, eol)
      parse(out).left.map(why => Fallback.Disagrees(s"the default statement has no parse: $why")).flatMap: g =>
        val id: Option[ElementId] = target match
          case DefaultTarget.Node => g.nodes.keysIterator.nextOption()
          case DefaultTarget.Edge => g.arrows.keysIterator.nextOption()
        id.toRight(Fallback.Unmapped("the sample has no element")).map: i =>
          val (sources, places) = sourcesOf(g, i, earlier)
          Sample(out, g, i, sources, places)

    /** The sources of the rows of the sample, and the place of each earlier statement that gives a value. All its statements
      * are in the root graph there, thus each value of a statement gets the scope of the statement in the text.
      */
    private def sourcesOf(
        g:       ViewerGraph,
        id:      ElementId,
        earlier: Vector[(DefaultPlace, Cst.Stmt.Attr)]
    ): (RowSources, Map[AttributeId, DefaultPlace]) =
      def placeOf(row: AttributeId): Option[DefaultPlace] =
        val key = if StyleSubAttributes.subAttributeIds(row) then Style.attrId.value else row.value
        earlier.reverseIterator.find((_, stmt) => stmt.lists.exists(_.attrs.exists(_.key.id.value == key))).map(_._1)
      val inSample = g.rowSources(ElementIds(Set(id))).sources
      val places = inSample.collect:
        case (row, found) if found.exists { case _: ValueSource.Statement => true; case _ => false } => placeOf(row).map(row -> _)
      .flatten.toMap
      val sources = inSample.map: (row, found) =>
        row -> found.map:
          case ValueSource.Statement(t, _) => ValueSource.Statement(t, places.get(row).flatMap(_.scope))
          case other                       => other
      (graph.withNotes(sources), places)

    /** The patch that gives the attribute lists `lists` to the statement `index`. With no lists, the statement goes away. A
      * statement that the text does not have goes into the text.
      */
    def withLists(index: Int, lists: String): TextPatch =
      statements.lift(index) match
        case Some(stmt) if lists.isEmpty => TextPatch(Vector(planner.removeStmtEdit(stmt)))
        case Some(stmt) =>
          stmt.lists match
            case all if all.nonEmpty => TextPatch(Vector(TextEdit(all.head.span.to(all.last.span), lists)))
            case _                   => TextPatch(Vector(TextEdit(Span(stmt.span.end, stmt.span.end), s" $lists")))
        case None if lists.isEmpty => TextPatch.empty
        case None                  => TextPatch(Vector(newStatement(lists)))

    private def newStatement(lists: String): TextEdit =
      val keyword = target match
        case DefaultTarget.Node => "node"
        case DefaultTarget.Edge => "edge"
      val next    = body.stmts.lift(leading.size)
      val nextAt  = next.fold(body.close)(_.span.start)
      val lineEnd = planner.lineEnd(newAt)
      // A comment of more than one line can start here. A new line at the end of the first line is then in the comment.
      val inComment = cst.comments.exists(c => c.span.start < lineEnd && lineEnd < c.span.end)
      if nextAt > lineEnd && !inComment then
        val end    = if planner.lastPlain(body).forall(_.semicolon.isDefined) then ";" else ""
        val indent = (next.toVector ++ leading.lastOption).map(_.span.start).flatMap(indentAt).headOption
        val closeIndent = indentAt(body.close).getOrElse("")
        TextEdit(Span(lineEnd, lineEnd), s"${LineEnding.detect(text).chars}${indent.getOrElse(closeIndent + "  ")}$keyword $lists$end")
      else
        val lead = if nextAt > 0 && text.charAt(nextAt - 1).isWhitespace then "" else " "
        TextEdit(Span(nextAt, nextAt), s"$lead$keyword $lists; ")

    /** The spaces before the token at `start`, when it is the first token of its line. */
    private def indentAt(start: Int): Option[String] =
      val ls = planner.lineStart(start)
      Option.when(planner.blank(ls, start))(text.substring(ls, start))
