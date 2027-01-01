package org.jpablo.graphexplorer.gxcore.patch

import org.jpablo.graphexplorer.graphviz.dotlang.{Cst, CstParser, Span}
import org.jpablo.graphexplorer.gxcore.command.{SourceCommand, SourceCommands}
import org.jpablo.graphexplorer.gxcore.fs.LineEnding
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabels
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{FillColor, HeadPort, Name, Style, TailPort}
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements, viewerGraphElementsToText}
import org.jpablo.graphexplorer.viewer.models.{Arrow, ArrowId, Attributes, ElementId, GroupId, NodeId}

import scala.collection.immutable.VectorMap
import scala.collection.mutable
import scala.util.control.NonFatal

/** Why the planner gives no patch. The caller then prints the whole text again (the path of today). */
enum Fallback derives CanEqual:
  /** The text is not DOT. */
  case NotDot

  /** The concrete syntax tree has no parse of the text. */
  case NoTree(detail: String)

  /** The model edit changes more than the values of attributes, for example the ends of an arrow. */
  case NotAttributeEdit(detail: String)

  /** The value is in a statement of more than one element, and the edit names only some of them. */
  case SharedStatement(detail: String)

  /** A remove of a value that a node or an arrow gets from a default. The model gives the value of the default to such an
    * element (ADR 0007), thus an edit of `updateAttributes` or `resetAttributes` does not give this reason. It is a guard
    * for a model with no default statements, and for an edit that removes the value in a different way.
    */
  case InheritedValue(detail: String)

  /** The planner cannot find the element in the text. */
  case Unmapped(detail: String)

  /** Two changes touch one part of the text, or a comment is in a part that a change removes. */
  case Overlap(detail: String)

  /** The patched text does not agree with the model edit (law L1). */
  case Disagrees(detail: String)

  /** The model refuses the edit, for example an edit that leaves a node with a `fillcolor` and no fill. The path of
    * today gives the same error.
    */
  case ModelError(detail: String)

  /** A short name of the reason, for a count. */
  def code: String = this match
    case NotDot              => "not-dot"
    case NoTree(_)           => "no-tree"
    case NotAttributeEdit(_) => "not-attribute-edit"
    case SharedStatement(_)  => "shared-statement"
    case InheritedValue(_)   => "inherited-value"
    case Unmapped(_)         => "unmapped"
    case Overlap(_)          => "overlap"
    case Disagrees(_)        => "disagrees"
    case ModelError(_)       => "model-error"

  def message: String = this match
    case NotDot              => "the text is not DOT"
    case NoTree(d)           => s"no syntax tree: $d"
    case NotAttributeEdit(d) => d
    case SharedStatement(d)  => d
    case InheritedValue(d)   => d
    case Unmapped(d)         => d
    case Overlap(d)          => d
    case Disagrees(d)        => d
    case ModelError(d)       => d

/** A planned patch and the text after it. */
final case class Planned(patch: TextPatch, text: String) derives CanEqual

/** Text patches for the attribute edits of a DOT text (design D2, first slice).
  *
  * The text stays the truth. An attribute edit changes the smallest part of the text: one value, one attribute in an
  * attribute list, one new attribute list, or one new statement. Each other character stays the same, also the
  * comments (law L3).
  *
  * ## How the planner works
  *
  *   1. The model edit gives the new model (`after`). The planner compares the values of each element in the two
  *      models. Thus the edit has one meaning, the meaning of the operations of the model (`updateAttributes`), also
  *      for `style` and `fillcolor`. An edit that changes more than values has no patch.
  *   2. For each changed value, the planner finds the statements of the element in the [[Cst]] ([[DotIndex]]) and
  *      writes the change there:
  *      - A node: the last own statement that sets the value. Else an own statement after the last statement that
  *        sets it. Else a new statement `web [color=red];` at the end of the root graph, because a node statement in
  *        a subgraph puts the node in that subgraph.
  *      - A value that a node or an arrow has from the `node [...]` and `edge [...]` statements (its base, ADR 0007):
  *        the own statements lose the value. Thus a reset removes text. When a node list sets the value too, the node
  *        gets the value as text, because the other nodes of the list keep it. A remove of a value of the base has no
  *        patch, with one exception: a new style that does not fill the node also removes its `fillcolor`. The default
  *        then stays, because the reader drops a `fillcolor` that the style of the node does not use. For the same
  *        reason, a new style that fills the node removes an own `fillcolor` that the model does not have.
  *      - An arrow: its edge statement. A statement with more than two ends splits when the edit names only some of
  *        its arrows (`a -> b -> c` becomes `a -> b; b -> c`). A statement with a subgraph end or a node list
  *        has no patch then.
  *        In a strict graph, or with the same `key`, more than one statement can write an arrow, and the last write
  *        wins. A value then changes in the last statement that sets it, or else in the last statement of the arrow. A
  *        remove changes each statement that sets the value. An edit of a `key` can change which arrows the text has.
  *        It has no special rule, because step 3 finds each such text.
  *      - A group or the diagram: the last statement in its bodies that sets the value. The inner groups that get
  *        the value from this scope get the change too, as in Graphviz (decision M.15). A new value goes at the top
  *        of the scope when the scope has inner groups, because the model puts a value with no place there
  *        (`AttributePlaces`). Else it goes at the end of the last body. A remove lets the group get the value of
  *        its parent.
  *   3. The planner parses the patched text and compares it with `after` (law L1). When they do not agree, the
  *      planner gives no patch, and the caller prints the whole text again.
  */
object DotPatches:

  /** The thing whose value changes. */
  enum Target derives CanEqual:
    case Node(id: NodeId)
    case Arrow(id: ArrowId)
    case Group(id: GroupId)
    case Root

  /** One changed value. `value` is None for a remove. The value of a label key has a known form (see [[values]]). */
  final case class Change(target: Target, key: String, value: Option[AttrValue]) derives CanEqual

  /** The patch that changes `text` (whose parse is `before`) to a text whose parse agrees with `after`. `parse` is
    * the parse of the caller (`DiagramText.parse` on the JVM). The planner uses it to check the patch.
    */
  def plan(
      text:   String,
      before: ViewerGraph,
      after:  ViewerGraph,
      parse:  String => Either[String, ViewerGraph]
  ): Either[Fallback, Planned] =
    if DiagramFormat.detect(text) != DiagramFormat.DOT then Left(Fallback.NotDot)
    else
      guarded:
        diff(before, after).flatMap: changes =>
          if changes.isEmpty then Right(Planned(TextPatch.empty, text))
          else
            CstParser.parse(text).left.map(e => Fallback.NoTree(e.linesIterator.nextOption().getOrElse(e))).flatMap: cst =>
              for
                edits <- Planner(cst, DotIndex(cst), before).edits(changes)
                patch <- checked(cst, edits)
                out    = patch(text)
                _     <- verify(out, after, parse)
              yield Planned(patch, out)

  /** The result of `body`, or `ModelError` when the model throws an error (an assertion of the model). */
  private def guarded[A](body: => Either[Fallback, A]): Either[Fallback, A] =
    try body
    catch case NonFatal(e) => Left(Fallback.ModelError(Option(e.getMessage).getOrElse(e.toString)))

  /** [[plan]] for the model edit of `commands`. Only `SetAttribute`, `RemoveAttribute` and `ResetAttributes` have a
    * patch here.
    */
  def planCommands(
      text:     String,
      before:   ViewerGraph,
      commands: Seq[SourceCommand],
      parse:    String => Either[String, ViewerGraph]
  ): Either[Fallback, Planned] =
    val attributeEdits = commands.forall:
      case SourceCommand.SetAttribute(_, _, _) | SourceCommand.RemoveAttribute(_, _) | SourceCommand.ResetAttributes(_) => true
      case _ => false
    if !attributeEdits then
      Left(Fallback.NotAttributeEdit("only set-attribute, remove-attribute and reset-attributes have a patch"))
    else
      guarded:
        commands.foldLeft[Either[Fallback, ViewerGraph]](Right(before)): (graph, command) =>
          graph.flatMap: g =>
            SourceCommands.run(g, command) match
              case Right(result) => result.updatedGraph.toRight(Fallback.NotAttributeEdit(s"${command.name} gave no graph"))
              case Left(error)   => Left(Fallback.NotAttributeEdit(error.message))
      .flatMap(after => plan(text, before, after, parse))

  // ---------------------------------------------------------------- diff

  /** The values of an element as the DOT writer has them: no internal `_` key, and `style` in one string.
    *
    * Each label has a known form here, and each other value is its text. Thus two values are equal only when the writer
    * prints the same token for them. A change of only the form of a label is a change.
    */
  private def values(attributes: Attributes, drop: Set[String]): VectorMap[String, AttrValue] =
    def written(key: String, value: AttrValue): AttrValue =
      if HtmlLabels.acceptsHtml(key) then HtmlLabels.labelValue(value.toString, HtmlLabels.isHtml(value))
      else AttrValue(value.toString)
    VectorMap.from(attributes.values.iterator.collect:
      case (k, v) if !k.value.startsWith("_") && !drop(k.value) => k.value -> written(k.value, v))

  private def changesOf(target: Target, before: Attributes, after: Attributes, drop: Set[String]): Vector[Change] =
    val b = values(before, drop)
    val a = values(after, drop)
    val set     = a.iterator.collect { case (k, v) if !b.get(k).contains(v) => Change(target, k, Some(v)) }.toVector
    val removed = b.keysIterator.filterNot(a.contains).map(k => Change(target, k, None)).toVector
    set ++ removed

  private def sameEnds(x: Arrow, y: Arrow): Boolean =
    x.source == y.source && x.target == y.target && x.sourcePort == y.sourcePort && x.targetPort == y.targetPort &&
      x.seq == y.seq

  /** `after` with `style` in one string, as the patch writes it. An edit can give a group only default style parts, and
    * the model then has `style=solid`. When that `solid` changes nothing (`ViewerGraphElements.isNeedlessSolid`), the
    * group gets no `style` here, thus the text gets no new `solid`. Two values stay:
    *   - a `solid` that `before` has, because the text has it;
    *   - a `solid` that the edit writes as the value of `style`, for example `gx set b style=solid`.
    */
  private def withoutNeedlessSolid(before: ViewerGraphElements, after: ViewerGraphElements): ViewerGraphElements =
    val a = after.combineStyleAttributes
    def isNew(id: GroupId): Boolean =
      before.groups.get(id).flatMap(_.attributes.get(Style.attrId)) != a.groups(id).attributes.get(Style.attrId)
    a.copy(groups = a.groups.transform: (id, g) =>
      val fromParts = !after.groups(id).attributes.contains(Style.attrId)
      // The result for a new group has no effect: a new group gives `NotAttributeEdit`.
      if fromParts && isNew(id) && a.isNeedlessSolid(id) then
        g.modifyAttrs.using(_ - Style.attrId)
      else g)

  /** The changed values from `before` to `after`. An edit that changes more than values gives `NotAttributeEdit`. */
  def diff(before: ViewerGraph, after: ViewerGraph): Either[Fallback, Vector[Change]] =
    val b = before.elements.combineStyleAttributes
    val a = withoutNeedlessSolid(b, after.elements)
    val structure = Vector(
      "the name or the kind of the graph" -> (before.id == after.id && before.tpe == after.tpe),
      "the nodes"                         -> (b.nodes.keys.toVector == a.nodes.keys.toVector),
      "the arrows" -> (b.arrows.keySet.equals(a.arrows.keySet) &&
        b.arrows.forall((id, x) => a.arrows.get(id).exists(sameEnds(x, _)))),
      "the groups" -> b.groups.keySet.equals(a.groups.keySet),
      "the members of the groups" -> (b.memberships.equals(a.memberships) &&
        b.arrowMemberships.equals(a.arrowMemberships) && b.rankMembers.equals(a.rankMembers)),
      "the default values" -> (b.defaultNodeAttributes.values.equals(a.defaultNodeAttributes.values) &&
        b.defaultArrowAttributes.values.equals(a.defaultArrowAttributes.values))
    )
    structure.collectFirst { case (what, false) => what } match
      case Some(what) => Left(Fallback.NotAttributeEdit(s"the edit changes $what, not only values"))
      case None =>
        Right(
          b.nodes.toVector.flatMap((id, n) => changesOf(Target.Node(id), n.attributes, a.nodes(id).attributes, Set.empty)) ++
            b.arrows.toVector.sortBy(_._2.seq).flatMap((id, x) =>
              changesOf(Target.Arrow(id), x.attributes, a.arrows(id).attributes, Set.empty)) ++
            b.groups.toVector.sortBy(_._1.value).flatMap((id, g) =>
              changesOf(Target.Group(id), g.attributes, a.groups(id).attributes, Set(Name.attrId.value))) ++
            changesOf(Target.Root, b.graphAttributes, a.graphAttributes, Set.empty)
        )

  // -------------------------------------------------------------- check

  /** The edits as a patch. Two edits must not overlap, and no edit can change a comment. */
  private def checked(cst: Cst.Graph, edits: Vector[TextEdit]): Either[Fallback, TextPatch] =
    val sorted = TextPatch.of(edits).edits
    if sorted.zip(sorted.drop(1)).exists((x, y) => x.span.end > y.span.start) then
      Left(Fallback.Overlap("two changes touch one part of the text"))
    else if sorted.exists(e => cst.hasComment(e.span)) then
      Left(Fallback.Overlap("a comment is in a part of the text that the patch changes"))
    else Right(TextPatch(sorted))

  /** Law L1: the parse of the patched text agrees with the model edit. The two models agree when the DOT writer
    * prints the same text for them, with `style` in one string and the attributes of each element in the order of
    * their names. The writer
    * leaves out what the text cannot say (`_gvid`, a group with the default `labelloc`), and an empty `label` of an
    * arrow, a group or the root graph: the reader gives it to each of them when one of them has a label.
    */
  private def verify(text: String, after: ViewerGraph, parse: String => Either[String, ViewerGraph]): Either[Fallback, Unit] =
    parse(text) match
      case Left(why) => Left(Fallback.Disagrees(s"the patched text has no parse: $why"))
      case Right(read) =>
        val (x, y) = (canonical(read), canonical(after))
        if x == y then Right(())
        else
          val diffLine = x.linesIterator.zipAll(y.linesIterator, "", "").find((l, r) => l != r)
          Left(Fallback.Disagrees(s"the patched text does not agree with the edit: ${diffLine.fold("")((l, r) => s"'$l' / '$r'")}"))

  private def canonical(graph: ViewerGraph): String =
    def sorted(a: Attributes, dropEmptyLabel: Boolean): Attributes =
      Attributes(VectorMap.from(a.values.toVector
        .filterNot((k, v) => dropEmptyLabel && k.value == "label" && v.toString.isEmpty)
        .sortBy(_._1.value)))
    // Without the default statements, the text has all the values of each element. The two models can have a different
    // reach: the edit does not change it, and the load of the patched text gives a new one.
    val e = graph.elements.withoutSourceDefaults.combineStyleAttributes
    val c = e.copy(
      nodes = e.nodes.transform((_, n) => n.modifyAttrs.using(sorted(_, dropEmptyLabel = false))),
      arrows = e.arrows.transform((_, a) => a.modifyAttrs.using(sorted(_, dropEmptyLabel = true))),
      groups = e.groups.transform((_, g) => g.modifyAttrs.using(sorted(_, dropEmptyLabel = true))),
      graphAttributes = sorted(e.graphAttributes, dropEmptyLabel = true)
    )
    // `viewerGraphToText` joins `style` again, and a second join fails. Thus the call goes to the writer itself.
    viewerGraphElementsToText(c, graph.id, graph.tpe, omitInternal = true)

  // ------------------------------------------------------------ planner

  /** A stop of the planner, with its reason. */
  private[patch] final class Refused(val fallback: Fallback) extends RuntimeException(fallback.code, null, false, false)

  private def refuse(f: Fallback): Nothing = throw Refused(f)

  /** The changes of one statement. `replaces` maps the start of a value token to the token and its new text. */
  private final case class StmtOps(
      replaces:   Vector[(Cst.IdTok, String)] = Vector.empty,
      removes:    Vector[Cst.Attr] = Vector.empty,
      adds:       Vector[(String, AttrValue)] = Vector.empty,
      removeStmt: Boolean = false
  )

  private val BareId   = "[A-Za-z_][A-Za-z_0-9]*".r
  private val Numeral  = "-?(\\.[0-9]+|[0-9]+(\\.[0-9]*)?)".r
  private val Keywords = Set("node", "edge", "graph", "digraph", "subgraph", "strict")

  private def bare(s: String): Boolean =
    (BareId.matches(s) && !Keywords.contains(s.toLowerCase)) || Numeral.matches(s)

  private def quoted(s: String): String = "\"" + s.replace("\"", "\\\"") + "\""

  private[patch] final class Planner(cst: Cst.Graph, index: DotIndex, before: ViewerGraph):
    private val text = cst.text
    private val eol  = LineEnding.detect(text).chars

    private val stmtOps  = mutable.LinkedHashMap.empty[Int, (Cst.Stmt, StmtOps)]
    private val newStmts = mutable.LinkedHashMap.empty[Int, (Cst.Body, Vector[String])]
    private val topStmts = mutable.LinkedHashMap.empty[Int, (Cst.Body, Vector[String])]
    private val splits   = mutable.LinkedHashMap.empty[Int, (Cst.Stmt.Edge, Map[Int, Vector[Change]])]

    def edits(changes: Vector[Change]): Either[Fallback, Vector[TextEdit]] =
      try
        val arrows = Vector.newBuilder[(ArrowId, Change)]
        changes.foreach: c =>
          c.target match
            case Target.Node(id) =>
              // When the new style fills the node, the text does not agree with the model, and `verify` gives no patch.
              val newStyle = changes.exists(other => other.target == c.target && other.key == Style.attrId.value)
              planNode(id, c.key, c.value, canKeepDefault = newStyle && c.key == FillColor.attrId.value)
              val hasColorChange = changes.exists(other => other.target == c.target && other.key == FillColor.attrId.value)
              if c.key == Style.attrId.value && !hasColorChange && c.value.exists(fillsNode) then removeUnusedFillColor(id)
            case Target.Arrow(id) => arrows += id -> c
            case Target.Group(id) => planScope(scopeOf(id), c.key, c.value)
            case Target.Root      => planScope(index.root, c.key, c.value)
        planArrows(arrows.result())
        Right(render())
      catch case r: Refused => Left(r.fallback)

    // ------------------------------------------------ what to change

    /** True when the default values `defaults` give a value for `key`. An empty value stops an earlier default. */
    private def givesValue(defaults: Map[String, String], key: String): Boolean = defaults.get(key).exists(_.nonEmpty)

    /** The values that the default statements give to the element `id`, as the DOT writer has them. */
    private def baseOf(id: ElementId): VectorMap[String, AttrValue] =
      values(before.elements.writtenBaseOf(id), Set.empty)

    private def lastAttr(lists: Vector[Cst.AttrList], key: String): Option[Cst.Attr] =
      lists.iterator.flatMap(_.attrs).filter(_.key.id.value == key).toVector.lastOption

    private def allAttrs(lists: Vector[Cst.AttrList], key: String): Vector[Cst.Attr] =
      lists.iterator.flatMap(_.attrs).filter(_.key.id.value == key).toVector

    private def update(stmt: Cst.Stmt)(f: StmtOps => StmtOps): Unit =
      val (_, ops) = stmtOps.getOrElse(stmt.span.start, (stmt, StmtOps()))
      stmtOps(stmt.span.start) = (stmt, f(ops))

    private def replace(stmt: Cst.Stmt, token: Cst.IdTok, key: String, value: AttrValue): Unit =
      update(stmt)(ops => ops.copy(replaces = ops.replaces :+ (token -> formatValue(key, value, Some(token)))))

    private def add(stmt: Cst.Stmt, key: String, value: AttrValue): Unit =
      update(stmt)(ops => ops.copy(adds = ops.adds :+ (key -> value)))

    private def remove(stmt: Cst.Stmt, attr: Cst.Attr): Unit =
      update(stmt)(ops => ops.copy(removes = ops.removes :+ attr))

    private def newStmt(body: Cst.Body, stmt: String): Unit =
      val (_, all) = newStmts.getOrElse(body.close, (body, Vector.empty))
      newStmts(body.close) = (body, all :+ stmt)

    private def newTopStmt(body: Cst.Body, stmt: String): Unit =
      val (_, all) = topStmts.getOrElse(body.open, (body, Vector.empty))
      topStmts(body.open) = (body, all :+ stmt)

    /** @param canKeepDefault
      *   true when a remove changes only the own statements of the node, also when a default gives the value
      */
    private def planNode(id: NodeId, key: String, value: Option[AttrValue], canKeepDefault: Boolean): Unit =
      val name     = id.value
      val mentions = index.mentions.getOrElse(name, Vector.empty)
      val inList   = mentions.exists(m => m.shared && lastAttr(m.stmt.lists, key).isDefined)
      def removeOwn(): Unit = mentions.foreach(m => allAttrs(m.stmt.lists, key).foreach(remove(m.stmt, _)))
      value match
        case Some(v) if !inList && baseOf(id).get(key).contains(v) => removeOwn()
        case Some(v) =>
          val setters = mentions.filter(m => lastAttr(m.stmt.lists, key).isDefined)
          setters.lastOption match
            case Some(m) if !m.shared =>
              lastAttr(m.stmt.lists, key).foreach(a => replace(m.stmt, a.value, key, v))
            case last =>
              val from = last.fold(-1)(_.stmt.span.start)
              val own  = mentions.filter(m => !m.shared && m.stmt.span.start > from)
              own.find(_.stmt.lists.nonEmpty).orElse(own.headOption) match
                case Some(m) => add(m.stmt, key, v)
                case None =>
                  val ref = index.firstRef.getOrElse(name, refuse(Fallback.Unmapped(s"the text names no node $name")))
                  newStmt(cst.body, s"${ref.id.span.text(text)} [${formatKey(key)}=${formatValue(key, v, None)}]")
        case None =>
          if inList then
            refuse(Fallback.SharedStatement(s"a node list sets $key of the node $name"))
          if !canKeepDefault && index.nodeDefaults.get(name).exists(givesValue(_, key)) then
            refuse(Fallback.InheritedValue(s"the node $name gets $key from a node default"))
          removeOwn()

    /** Removes the own `fillcolor` of the node `id` from the text when the model does not have it. The reader drops a
      * `fillcolor` that the style of the node does not use. A new style that fills the node uses it again. An empty value
      * stays: it stops the color of a default statement.
      */
    private def removeUnusedFillColor(id: NodeId): Unit =
      val key    = FillColor.attrId.value
      val inText = index.mentions.getOrElse(id.value, Vector.empty).flatMap(m => lastAttr(m.stmt.lists, key)).lastOption
      if inText.exists(_.value.id.value.nonEmpty) && !before.getAttributesById(id).contains(FillColor.attrId) then
        planNode(id, key, None, canKeepDefault = true)

    private def fillsNode(style: AttrValue): Boolean =
      StyleSubAttributes.fillsNode(StyleSubAttributes.expandStyle(Attributes.empty, style.toString))

    private[patch] def edgeOf(id: ArrowId): Int =
      val arrow = before.arrows.getOrElse(id, refuse(Fallback.Unmapped(s"no arrow $id")))
      val ix    = index.edgeOfGvid.getOrElse(arrow.seq, refuse(Fallback.Unmapped(s"no edge for the arrow $id")))
      val edge  = index.edges(ix)
      if edge.tail != arrow.source.value || edge.head != arrow.target.value then
        refuse(Fallback.Unmapped(s"the edge of the arrow $id has other ends in the text"))
      ix

    /** The statements of an arrow that take a change. Only an arrow of a strict graph and an arrow with a `key` can have
      * more than one statement.
      */
    private def stmtsFor(edge: DotIndex.Edge, change: Change): Vector[Cst.Stmt.Edge] =
      val stmts   = edge.stmts
      val setters = stmts.filter(s => lastAttr(s.lists, change.key).isDefined)
      if stmts.sizeIs == 1 then stmts
      else
        change.value match
          // The arrow end of a later statement (`a:s -> b`) also writes the port, thus only the last statement is safe.
          case Some(_) if ports(change.key) => stmts.takeRight(1)
          case Some(_)                      => setters.lastOption.orElse(stmts.lastOption).toVector
          case None                         => setters

    /** The change `c` of the edge `ix`, or its remove when the edge gets the value from its base with no own value. The
      * model writes "no port" as an empty value (see `Arrow.withDrawnSourcePort`). A port in the arrow end (`a:s -> b`)
      * wins over the base. Thus the list then keeps the key, with the value of the base or with an empty value.
      *
      * The base of an arrow with more than one statement comes from the `edge [...]` statements before the first one,
      * because the later ones only write values on the arrow that the graph has. The remove changes each statement.
      */
    private def orRemove(ix: Int, c: Change): Change =
      val ofBase = (c.target, c.value) match
        case (Target.Arrow(id), Some(v)) =>
          baseOf(id).get(c.key) match
            case Some(ofStatement) => ofStatement == v
            case None              => ports(c.key) && v.toString.isEmpty
        case _ => false
      val edge = index.edges(ix)
      if ofBase && !hasPortInEnd(edge, c.key) && edge.stmts.exists(s => lastAttr(s.lists, c.key).isDefined) then c.copy(value = None)
      else c

    private val ports = Set(TailPort.attrId.value, HeadPort.attrId.value)

    /** True when `key` is a port and a statement of `edge` has a port in that end: `a:s -> b` for `tailport`.
      *
      * It can also be true for a port that a different edge uses: a node can be in a list two times (`a:n, a -> b`), and
      * an undirected edge can have its ends in the other order (`a -- b; b:n -- a`). Then the list keeps a value that it
      * does not need, and the arrow is correct.
      */
    private def hasPortInEnd(edge: DotIndex.Edge, key: String): Boolean =
      def refs(stmt: Cst.Stmt.Edge, end: Int, node: String): Vector[Cst.NodeRef] =
        stmt.ends.lift(end).toVector.flatMap:
          case Cst.End.Nodes(ns, _) => ns.filter(_.id.id.value == node)
          case Cst.End.Sub(_, _)    => Vector.empty
      val ofTail     = key == TailPort.attrId.value
      val node       = if ofTail then edge.tail else edge.head
      val undirected = !index.graph.directed && edge.tail != edge.head
      ports(key) && edge.writes.exists: w =>
        val own   = refs(w.stmt, if ofTail then w.pair else w.pair + 1, node)
        val other = if undirected then refs(w.stmt, if ofTail then w.pair + 1 else w.pair, node) else Vector.empty
        (own ++ other).exists(_.port.isDefined)

    private def planArrows(changes: Vector[(ArrowId, Change)]): Unit =
      val byEdge = changes.map((id, c) => edgeOf(id) -> c).sortBy(_._1)
      // A port is a field of the arrow. The model gives no `tailport` when the field has the port of the base.
      byEdge.foreach: (ix, c) =>
        if c.value.isEmpty && !ports(c.key) && givesValue(index.edges(ix).defaults, c.key) then
          refuse(Fallback.InheritedValue(s"an arrow gets ${c.key} from an edge default"))
      val byStmt = byEdge.flatMap: (ix, c) =>
        val change = orRemove(ix, c)
        stmtsFor(index.edges(ix), change).map(stmt => (stmt, ix, change))
      byStmt.map(_._1).distinctBy(_.span.start).foreach: stmt =>
        val all     = index.edgesOf(stmt)
        val ofEdge  = byStmt.collect { case (s, ix, c) if s eq stmt => ix -> c }.groupMap(_._1)(_._2)
        val perEdge = all.map(ix => ofEdge.getOrElse(ix, Vector.empty))
        if perEdge.map(_.map(c => (c.key, c.value)).toSet).distinct.sizeIs == 1 then
          perEdge.head.foreach: c =>
            c.value match
              case Some(v) =>
                lastAttr(stmt.lists, c.key) match
                  case Some(a) => replace(stmt, a.value, c.key, v)
                  case None    => add(stmt, c.key, v)
              case None => allAttrs(stmt.lists, c.key).foreach(remove(stmt, _))
        else if stmt.ends.forall { case Cst.End.Nodes(ns, _) => ns.sizeIs == 1; case _ => false } then
          val pairs = all.zip(perEdge).flatMap: (ix, cs) =>
            index.edges(ix).writes.filter(_.stmt eq stmt).map(_.pair -> cs)
          splits(stmt.span.start) = (stmt, pairs.toMap)
        else
          refuse(
            Fallback.SharedStatement(
              "an edge statement with a subgraph end or a node list writes more arrows than the edit names"
            )
          )

    private[patch] def scopeOf(id: GroupId): DotIndex.Scope =
      val group = before.elements.groups.getOrElse(id, refuse(Fallback.Unmapped(s"no group $id")))
      val attrs = group.attributes.values
      val gvid  = attrs.collectFirst { case (k, v) if k.value == "_gvid" => v.toString.toIntOption }.flatten
      val name  = attrs.collectFirst { case (k, v) if k.value == Name.attrId.value => v.toString }
      gvid.flatMap(index.subgraphs.lift).filter(s => name.contains(s.name)) match
        case Some(scope) => scope
        case None        => refuse(Fallback.Unmapped(s"the text has no subgraph for the group $id"))

    /** A graph value of the root or of a group. The model keeps the own values of each group and the place of each
      * value among the inner groups (`AttributePlaces`, decision M.15). Thus a value changes in place, and the inner
      * groups that get it from this scope get the change too, as in Graphviz. A new value has no place in the model:
      * it is at the top of the scope, before the inner groups. A remove lets the scope get the value of its parent.
      */
    private def planScope(scope: DotIndex.Scope, key: String, value: Option[AttrValue]): Unit =
      val settings = scope.settings.filter(_.key == key)
      value match
        case Some(v) =>
          val stmt = s"${formatKey(key)}=${formatValue(key, v, None)}"
          settings.lastOption match
            case Some(s)                         => replace(s.stmt, s.value, key, v)
            case None if scope.children.nonEmpty => newTopStmt(scope.bodies.head, stmt)
            case None                            => newStmt(scope.lastBody, stmt)
        case None =>
          settings.foreach: s =>
            s.attr match
              case Some(a) => remove(s.stmt, a)
              case None    => update(s.stmt)(_.copy(removeStmt = true))

    // ------------------------------------------------- how to write it

    private def formatKey(key: String): String = if bare(key) then key else quoted(key)

    private def formatValue(key: String, value: AttrValue, old: Option[Cst.IdTok]): String =
      val s = value.toString
      if HtmlLabels.isHtmlFor(key, value) then s"<$s>"
      else
        old match
          case Some(t) if t.id.html || t.isQuoted(text) => quoted(s)
          case _                                        => if bare(s) then s else quoted(s)

    private[patch] def lineStart(i: Int): Int = text.lastIndexOf('\n', i - 1) + 1

    private[patch] def lineEnd(i: Int): Int =
      var j = i
      while j < text.length && text.charAt(j) != '\n' && text.charAt(j) != '\r' do j += 1
      j

    private def nextLineStart(i: Int): Int =
      val e = lineEnd(i)
      if e < text.length && text.charAt(e) == '\r' && e + 1 < text.length && text.charAt(e + 1) == '\n' then e + 2
      else math.min(e + 1, text.length)

    private[patch] def blank(from: Int, to: Int): Boolean = (from until to).forall(i => text.charAt(i) == ' ' || text.charAt(i) == '\t')

    private def spacesAfter(i: Int): Int =
      var j = i
      while j < text.length && (text.charAt(j) == ' ' || text.charAt(j) == '\t') do j += 1
      j

    private def render(): Vector[TextEdit] =
      stmtOps.values.toVector.flatMap((stmt, ops) => stmtEdits(stmt, ops)) ++
        newStmts.values.toVector.flatMap((body, stmts) => newStmtsEdits(body, stmts)) ++
        topStmts.values.toVector.flatMap((body, stmts) => topStmtsEdits(body, stmts)) ++
        splits.values.toVector.map((stmt, pairs) => splitEdit(stmt, pairs))

    /** Remove a whole statement: its line when the line has nothing else, or else the statement, its `;` and the
      * spaces after it.
      */
    private[patch] def removeStmtEdit(stmt: Cst.Stmt): TextEdit =
      val s  = stmt.spanWithSemicolon
      val ls = lineStart(s.start)
      val le = lineEnd(s.end)
      if blank(ls, s.start) && blank(s.end, le) then TextEdit(Span(ls, nextLineStart(s.end)), "")
      else TextEdit(Span(s.start, spacesAfter(s.end)), "")

    /** The end of the text before the attribute lists of a statement. */
    private def headEnd(stmt: Cst.Stmt): Int = stmt match
      case Cst.Stmt.Node(refs, _, _, _) => refs.last.span.end
      case Cst.Stmt.Edge(ends, _, _, _) => ends.last.span.end
      case Cst.Stmt.Sub(sg, _, _, _)    => sg.span.end
      case other                        => refuse(Fallback.Unmapped(s"no place for an attribute list in $other"))

    private def stmtEdits(stmt: Cst.Stmt, ops: StmtOps): Vector[TextEdit] =
      if ops.removeStmt then Vector(removeStmtEdit(stmt))
      else
        val replaced = ops.replaces.map((tok, v) => TextEdit(tok.span, v))
        val removed  = ops.removes.map(_.key.span.start).toSet
        val removals = stmt.attrLists.zipWithIndex.flatMap((list, i) => listRemovals(stmt, i, list, removed))
        replaced ++ removals ++ addEdits(stmt, ops.adds, removed)

    /** The edits that remove the attributes of `removed` (by the start of the key) from one list. */
    private def listRemovals(stmt: Cst.Stmt, at: Int, list: Cst.AttrList, removed: Set[Int]): Vector[TextEdit] =
      val attrs = list.attrs
      val gone  = attrs.map(a => removed(a.key.span.start))
      if !gone.contains(true) then Vector.empty
      else if gone.forall(identity) then
        val lists = stmt.attrLists
        stmt match
          case Cst.Stmt.Attr(_, Vector(_), _, _) => Vector(removeStmtEdit(stmt))
          case _ =>
            val wide =
              if at + 1 < lists.size then Span(list.span.start, lists(at + 1).span.start)
              else Span(if at > 0 then lists(at - 1).span.end else headEnd(stmt), list.span.end)
            Vector(TextEdit(if cst.hasComment(wide) then list.span else wide, ""))
      else
        // Each run of removed attributes, as (first, last) indices.
        val runs = attrs.indices.filter(gone).foldLeft(Vector.empty[(Int, Int)]):
          case (acc :+ ((i, j)), k) if k == j + 1 => acc :+ (i, k)
          case (acc, k)                           => acc :+ (k, k)
        runs.map: (i, j) =>
          val first = attrs(i).key.span.start
          val last  = attrs(j).spanWithSeparator.end
          val ls    = lineStart(first)
          val le    = lineEnd(last)
          val alone = blank(ls, first) && blank(last, le) && list.open < ls && list.close > le
          val narrow = Span(first, spacesAfter(last))
          val span =
            if alone then Span(ls, nextLineStart(last))
            else if j + 1 < attrs.size then Span(first, attrs(j + 1).key.span.start)
            else Span(attrs(i - 1).value.span.end, last)
          TextEdit(if !alone && cst.hasComment(span) then narrow else span, "")

    /** The edits that add the attributes `adds` to a statement. */
    private def addEdits(stmt: Cst.Stmt, adds: Vector[(String, AttrValue)], removed: Set[Int]): Vector[TextEdit] =
      if adds.isEmpty then Vector.empty
      else
        val pairs = adds.map((k, v) => s"${formatKey(k)}=${formatValue(k, v, None)}")
        stmt.attrLists.lastOption match
          case None =>
            val at = headEnd(stmt)
            Vector(TextEdit(Span(at, at), s" [${pairs.mkString(", ")}]"))
          case Some(list) if list.attrs.isEmpty =>
            Vector(TextEdit(Span(list.open + 1, list.open + 1), pairs.mkString(", ")))
          case Some(list) =>
            val anchor = list.attrs.filterNot(a => removed(a.key.span.start)).lastOption.getOrElse(
              refuse(Fallback.Overlap("the edit removes each attribute of a list and adds one"))
            )
            val sep    = list.attrs.flatMap(_.separator).headOption.map(text.charAt).getOrElse(',')
            val after  = anchor.spanWithSeparator.end
            val ls     = lineStart(anchor.key.span.start)
            val oneEachLine =
              lineStart(list.open) != lineStart(list.close) && blank(ls, anchor.key.span.start) &&
                list.close > lineEnd(after) && (anchor eq list.attrs.last)
            if oneEachLine then
              val indent = text.substring(ls, anchor.key.span.start)
              val at     = lineEnd(after)
              anchor.separator match
                case Some(_) =>
                  Vector(TextEdit(Span(at, at), pairs.map(p => s"$eol$indent$p$sep").mkString))
                case None =>
                  val usesSeparators = list.attrs.exists(_.separator.isDefined)
                  val lines          = pairs.map(p => s"$eol$indent$p").mkString(if usesSeparators then sep.toString else "")
                  val end            = anchor.value.span.end
                  if usesSeparators then Vector(TextEdit(Span(end, end), sep.toString), TextEdit(Span(at, at), lines))
                  else Vector(TextEdit(Span(at, at), lines))
            else
              val lead = if anchor.separator.isDefined then " " else s"$sep "
              Vector(TextEdit(Span(after, after), lead + pairs.mkString(s"$sep ")))

    /** New statements (with no `;`) at the end of a body.
      *
      * When `}` is first on its line, each statement goes on a line of its own. It ends with `;` when the last
      * statement of the body (not a subgraph) has one, or when the body has no such statement. Else the statements go
      * before `}`, each with `;`, and a `;` goes after the last statement of the body when it has none: thus
      * `a -> b }` becomes `a -> b; a [color=red]; }`, not `a -> b a [color=red]; }`.
      */
    private def newStmtsEdits(body: Cst.Body, stmts: Vector[String]): Vector[TextEdit] =
      val close = body.close
      val ls    = lineStart(close)
      val last  = lastPlain(body)
      if blank(ls, close) then
        val end = if last.forall(_.semicolon.isDefined) then ";" else ""
        val indent = body.stmts.lastOption
          .map(_.span.start)
          .filter(s => blank(lineStart(s), s) && lineStart(s) > body.open)
          .map(s => text.substring(lineStart(s), s))
          .getOrElse(text.substring(ls, close) + "  ")
        Vector(TextEdit(Span(ls, ls), stmts.map(s => s"$indent$s$end$eol").mkString))
      else
        val lead      = if close > 0 && text.charAt(close - 1).isWhitespace then "" else " "
        val separator = body.stmts.lastOption.filter(_.semicolon.isEmpty).collect { case s if last.contains(s) => s.span.end }
        separator.map(at => TextEdit(Span(at, at), ";")).toVector :+
          TextEdit(Span(close, close), lead + stmts.map(_ + ";").mkString(" ") + " ")

    /** The last statement of the body that is not a subgraph. */
    private[patch] def lastPlain(body: Cst.Body): Option[Cst.Stmt] =
      body.stmts.filter { case _: Cst.Stmt.Sub => false; case _ => true }.lastOption

    /** New statements at the top of a body, before its first statement. When the first statement is first on its
      * line, each new statement goes on its own line before it, with the same indent and the `;` rule of
      * [[newStmtsEdits]]. Else the new statements go before the first statement, each with `;`.
      */
    private def topStmtsEdits(body: Cst.Body, stmts: Vector[String]): Vector[TextEdit] =
      body.stmts.headOption match
        case None => newStmtsEdits(body, stmts)
        case Some(first) =>
          val start = first.span.start
          val ls    = lineStart(start)
          if ls > body.open && blank(ls, start) then
            val end = if lastPlain(body).forall(_.semicolon.isDefined) then ";" else ""
            Vector(TextEdit(Span(ls, ls), stmts.map(s => s"${text.substring(ls, start)}$s$end$eol").mkString))
          else Vector(TextEdit(Span(start, start), stmts.map(_ + "; ").mkString))

    /** Split an edge chain: each run of pairs with the same changes becomes one statement. */
    private def splitEdit(stmt: Cst.Stmt.Edge, changes: Map[Int, Vector[Change]]): TextEdit =
      val refs  = stmt.ends.map(_.span.text(text))
      val op    = if cst.directed then "->" else "--"
      val pairs = refs.size - 1
      val runs = (0 until pairs).foldLeft(Vector.empty[(Int, Int)]):
        case (acc :+ ((i, j)), k) if changes.getOrElse(k, Vector.empty) == changes.getOrElse(j, Vector.empty) => acc :+ (i, k)
        case (acc, k) => acc :+ (k, k)
      val statements = runs.map: (i, j) =>
        val ends = refs.slice(i, j + 2).mkString(s" $op ")
        ends + listsWith(stmt, changes.getOrElse(i, Vector.empty))
      TextEdit(stmt.span, statements.mkString("; "))

    /** The attribute lists of `stmt` with `changes`, and a space before them; or "" when the result has no list. */
    private def listsWith(stmt: Cst.Stmt.Edge, changes: Vector[Change]): String =
      val ops = changes.foldLeft(StmtOps()): (ops, c) =>
        c.value match
          case Some(v) =>
            lastAttr(stmt.lists, c.key) match
              case Some(a) => ops.copy(replaces = ops.replaces :+ (a.value -> formatValue(c.key, v, Some(a.value))))
              case None    => ops.copy(adds = ops.adds :+ (c.key -> v))
          case None => ops.copy(removes = ops.removes ++ allAttrs(stmt.lists, c.key))
      val removed   = ops.removes.map(_.key.span.start).toSet
      val losesEach = stmt.lists.flatMap(_.attrs).forall(a => removed(a.key.span.start))
      if losesEach then
        if ops.adds.isEmpty then ""
        else s" [${ops.adds.map((k, v) => s"${formatKey(k)}=${formatValue(k, v, None)}").mkString(", ")}]"
      else
        val region = stmt.lists.head.span.to(stmt.lists.last.span)
        val edits  = stmtEdits(stmt, ops)
        if !edits.forall(e => region.contains(e.span)) then
          refuse(Fallback.Overlap("the split of an edge statement removes an attribute list"))
        val local = TextPatch.of(edits.map(e => TextEdit(Span(e.span.start - region.start, e.span.end - region.start), e.replacement)))
        " " + local(region.text(text))
