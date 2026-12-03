package org.jpablo.graphexplorer.viewer.hub.mermaid

import org.jpablo.graphexplorer.viewer.hub.*
import org.jpablo.graphexplorer.viewer.notation.{UmlMember, Value}

import scala.collection.immutable.VectorMap
import scala.collection.mutable

/** Mermaid `classDiagram`: a reader with the line range of each statement, a printer of the whole file and of one
  * statement, and the loss report of the printer (law L7).
  *
  * The core subset: classes with members, annotations and generics, the relations with their multiplicities and
  * labels, namespaces, notes, the direction and the title of the front matter. Each other statement is opaque: the
  * splice keeps it, and the hub does not edit it.
  */
object MermaidClass extends LineLanguage:

  val id = "mermaid"

  // ------------------------------------------------------------------ syntax

  private val Name = """(?:`[^`]+`|[\w.\-]+)"""
  private def rx(s: String) = s.replace("NAME", Name).r

  private val HeaderLine    = """^(classDiagram|classDiagram-v2)\s*;?$""".r
  private val DirectionLine = """^direction\s+(TB|BT|LR|RL)\s*;?$""".r
  private val TitleLine     = """^title\s*:\s*(.*)$""".r
  private val ClassLine     =
    rx("""^class\s+(NAME)(?:~([^~]*)~)?(?:\[\s*"([^"]*)"\s*\])?(?::::(\w+))?\s*(\{)?\s*(?:(.*?)\s*(\}))?\s*;?$""")
  private val AnnotationLine = rx("""^<<(.+?)>>\s*(NAME)\s*;?$""")
  private val MemberLine     = rx("""^(NAME)\s*:(.*)$""")
  private val RelationLine   = rx(
    """^(NAME)\s*(?:"([^"]*)")?\s*(<\||\*|o(?!\w)|<|\(\))?(--|\.\.)(\|>|\*|o(?!\w)|>|\(\))?\s*(?:"([^"]*)")?\s*(NAME)\s*(?::(.*))?$"""
  )
  private val NoteForLine   = rx("""^note\s+for\s+(NAME)\s+"([^"]*)"\s*;?$""")
  private val NoteLine      = """^note\s+"([^"]*)"\s*;?$""".r
  private val NamespaceLine = """^namespace\s+([\w.\-]+)\s*\{\s*$""".r
  private val OpaqueWord    = """^(style|classDef|cssClass|click|callback|link)\b.*$""".r
  private val AccLine       = """^acc(Title|Descr)\s*:.*$""".r
  private val AccBlock      = """^accDescr\s*\{.*$""".r

  private def unquote(name: String): String =
    if name.startsWith("`") && name.endsWith("`") && name.length >= 2 then name.substring(1, name.length - 1) else name

  private def opt(s: String | Null): Option[String] = Option(s).map(_.toString)

  /** A statement as the reader sees it, before the model. */
  private enum Ast derives CanEqual:
    case Header
    case Delimiter
    case Comment
    case Title(value: String, whole: Boolean)
    case Direction(dir: String)
    case ClassDecl(id: String, generic: Option[String], label: Option[String], css: Option[String], body: Vector[String])
    case Member(id: String, text: String)
    case Annotation(id: String, annotation: String)
    case Relation(
        l:     String,
        lc:    Option[String],
        lm:    Option[String],
        line:  String,
        rm:    Option[String],
        rc:    Option[String],
        r:     String,
        label: Option[String]
    )
    case Note(text: String, target: Option[String])
    case NamespaceOpen(name: String)
    case NamespaceClose(name: String)
    case Opaque(reason: String)

  private final case class Raw(start: Int, end: Int, block: Option[String], ast: Ast)

  // ------------------------------------------------------------------ reader

  /** The source of `text`, or the reason why `text` is not a class diagram. */
  def parse(text: String): Either[String, Source] =
    scan(text).map((lines, raws) => build(lines, raws))

  private def scan(text: String): Either[String, (Vector[String], Vector[Raw])] =
    val lines  = text.split("\n", -1).toVector
    val n      = lines.size
    val out    = Vector.newBuilder[Raw]
    val stack  = mutable.Stack.empty[String]
    var header = false
    var i      = 0
    var error  = Option.empty[String]
    def add(start: Int, end: Int, ast: Ast) = out += Raw(start, end, stack.headOption, ast)
    while i < n && error.isEmpty do
      val t = lines(i).trim
      if i == 0 && t == "---" then
        val close = lines.indexWhere(_.trim == "---", 1)
        val inner = if close < 0 then Vector.empty else (1 until close).filter(k => lines(k).trim.nonEmpty).toVector
        if inner.isEmpty then error = Some("the front matter has no end, or no key: Mermaid does not accept it")
        else
          // A front matter with only a title is one statement, so that a removed title removes its delimiters.
          inner.map(k => lines(k).trim) match
            case Vector(TitleLine(v)) => add(0, close, Ast.Title(yamlValue(v), whole = true))
            case _ =>
              add(0, 0, Ast.Delimiter)
              for k <- inner do
                lines(k).trim match
                  case TitleLine(v) => add(k, k, Ast.Title(yamlValue(v), whole = false))
                  case _            => add(k, k, Ast.Opaque("a key of the front matter other than `title`"))
              add(close, close, Ast.Delimiter)
          i = close + 1
      else
        if t.isEmpty then ()
        else if t.startsWith("%%{") then add(i, i, Ast.Opaque("a directive"))
        else if t.startsWith("%%") then add(i, i, Ast.Comment)
        else if !header then
          t match
            case HeaderLine(_) => header = true; add(i, i, Ast.Header)
            case _             => error = Some(s"not a class diagram: line ${i + 1} is `$t`")
        else
          t match
            case DirectionLine(d) => add(i, i, Ast.Direction(d))
            case ClassLine(name, gen, label, css, brace, inline, close) =>
              val id = unquote(name)
              if brace != null && close == null then
                var j      = i + 1
                var closed = false
                val body   = Vector.newBuilder[String]
                while j < n && !closed do
                  val bt = lines(j).trim
                  if bt == "}" then closed = true
                  else if bt.endsWith("}") then
                    body += bt.dropRight(1).trim
                    closed = true
                  else if bt.nonEmpty then body += bt
                  if !closed then j += 1
                if !closed then error = Some(s"the body of the class `$id` at line ${i + 1} has no `}`")
                else
                  add(i, j, Ast.ClassDecl(id, opt(gen), opt(label), opt(css), body.result().filter(_.nonEmpty)))
                  i = j
              else add(i, i, Ast.ClassDecl(id, opt(gen), opt(label), opt(css), opt(inline).filter(_.nonEmpty).toVector))
            case NamespaceLine(name) if stack.nonEmpty =>
              error = Some(s"a namespace in a namespace at line ${i + 1}: Mermaid does not accept it")
            case NamespaceLine(name) =>
              add(i, i, Ast.NamespaceOpen(name))
              stack.push(name)
            case "}" if stack.nonEmpty =>
              val name = stack.pop()
              out += Raw(i, i, stack.headOption, Ast.NamespaceClose(name))
            case AnnotationLine(a, name) => add(i, i, Ast.Annotation(unquote(name), a))
            case RelationLine(l, lc, lm, line, rm, rc, r, label) =>
              add(i, i, Ast.Relation(unquote(l), opt(lc), opt(lm), line, opt(rm), opt(rc), unquote(r), opt(label).map(_.trim)))
            case NoteForLine(name, note) => add(i, i, Ast.Note(note, Some(unquote(name))))
            case NoteLine(note)          => add(i, i, Ast.Note(note, None))
            case MemberLine(name, m)     => add(i, i, Ast.Member(unquote(name), m.trim))
            case AccBlock()              =>
              var j = i
              while j < n && !lines(j).contains("}") do j += 1
              add(i, j min (n - 1), Ast.Opaque("accessibility text"))
              i = j
            case AccLine(_)              => add(i, i, Ast.Opaque("accessibility text"))
            case OpaqueWord(word)        => add(i, i, Ast.Opaque(s"a `$word` statement"))
            case _                       => add(i, i, Ast.Opaque("a statement outside the core subset"))
        i += 1
    error.toLeft((lines, out.result()))

  private def yamlValue(v: String): String =
    val t = v.trim
    if t.length >= 2 && t.startsWith("\"") && t.endsWith("\"") then
      t.substring(1, t.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
    else if t.length >= 2 && t.startsWith("'") && t.endsWith("'") then t.substring(1, t.length - 1).replace("''", "'")
    else t

  private val markers: Map[String, String] = Map(
    "<|" -> "inheritance", "|>" -> "inheritance", "*" -> "composition", "o" -> "aggregation", "<" -> "arrow",
    ">" -> "arrow", "()" -> "lollipop"
  )

  /** The member of the text `m`, with the rules of Mermaid 11.12 (`ClassMember.parseMember`). The text of a member
    * keeps `<` and `>` for the `~` of a generic type.
    */
  def parseMember(m: String): Part =
    def quirk(id: String) = if id.startsWith(" ") then " " + id.trim else id.trim
    def cls(c: String)    = c match
      case "$" => Some("static")
      case "*" => Some("abstract")
      case _   => None
    if UmlMember.isMethod(m) then
      UmlMember.splitMethod(m) match
        case Some(mt) =>
          var classifier = mt.separator.trim
          var ret        = mt.rest.trim
          if classifier.isEmpty && ret.nonEmpty && "$*".contains(ret.last) then
            classifier = ret.last.toString
            ret = ret.dropRight(1)
          val rt = UmlMember.returnTypeOf(ret)
          val p  = ClassText.part(
            "method",
            mt.visibility,
            cls(classifier),
            "name"   -> MermaidGenerics.parse(quirk(mt.name)),
            "params" -> MermaidGenerics.parse(mt.params.trim)
          )
          if rt.isEmpty then p else p.copy(attrs = p.attrs.updated("returnType", Value.Text(MermaidGenerics.parse(rt))))
        case None => ClassText.part("method", "", None, "name" -> m, "params" -> "")
    else
      val vis        = m.headOption.filter(c => "+-#~".contains(c)).map(_.toString).getOrElse("")
      val classifier = m.lastOption.filter(c => "$*".contains(c)).map(_.toString)
      val body       = m.substring(vis.length, m.length - classifier.size max vis.length)
      ClassText.part("attribute", vis, classifier.flatMap(cls), "text" -> MermaidGenerics.parse(quirk(body)))

  private def build(lines: Vector[String], raws: Vector[Raw]): Source =
    val b = ClassBuilder()
    val classIds = raws.flatMap(_.ast match
      case Ast.ClassDecl(id, _, _, _, _)            => Seq(id)
      case Ast.Member(id, _)                        => Seq(id)
      case Ast.Annotation(id, _)                    => Seq(id)
      case Ast.Relation(l, _, _, _, _, _, r, _)     => Seq(l, r)
      case _                                        => Seq.empty
    ).toSet
    val noteIds = ClassText.noteIds(raws.count(_.ast.isInstanceOf[Ast.Note]), classIds).iterator
    def annotate(id: String, a: String): Option[String] =
      b.ensure(id)
      val (t, partial) = ClassText.annotate(b.get(id).get, a)
      b.put(t)
      partial
    def member(id: String, text: String): Option[String] =
      if text.startsWith("<<") && text.endsWith(">>") then annotate(id, text.substring(2, text.length - 2))
      else
        b.update(id)(t => t.copy(parts = t.parts :+ parseMember(text)))
        None
    val stmts = raws.map: r =>
      def stmt(role: Role, owns: Set[Key] = Set.empty, mentions: Set[String] = Set.empty, form: Map[String, String] = Map.empty, partial: Vector[String] = Vector.empty) =
        Stmt(r.start, r.end, role, owns, mentions, r.block, form, partial)
      r.ast match
        case Ast.Header | Ast.Delimiter => stmt(Role.Header)
        case Ast.Comment                => stmt(Role.Comment)
        case Ast.Opaque(reason)         => stmt(Role.Opaque(reason))
        case Ast.Title(v, whole)        =>
          b.attrs = b.attrs.removed("title") ++ ClassText.text("title", v)
          stmt(Role.Element, Set(Key.DiagramKey("title")), form = Map("frontMatter" -> (if whole then "whole" else "line")))
        case Ast.Direction(d)           =>
          b.attrs = b.attrs.updated("direction", Value.Text(d))
          stmt(Role.Element, Set(Key.DiagramKey("direction")))
        case Ast.ClassDecl(id, gen, label, css, body) =>
          b.update(id): t =>
            t.copy(
              attrs = t.attrs ++ gen.flatMap(g => ClassText.text("generic", g)) ++
                label.filter(_ != id).flatMap(l => ClassText.text("displayName", l)),
              look = t.look ++ css.map("class" -> _),
              group = r.block.orElse(t.group)
            )
          // Mermaid removes each `%%` line before it parses, also in a class body.
          val partial = body.flatMap: m =>
            if m.startsWith("%%") then Some("a comment in the class body: a new print drops it") else member(id, m)
          stmt(Role.Element, Set(Key.ThingKey(id)), Set(id), partial = partial)
        case Ast.Member(id, text) =>
          stmt(Role.Element, Set(Key.ThingKey(id)), Set(id), partial = member(id, text).toVector)
        case Ast.Annotation(id, a) =>
          stmt(Role.Element, Set(Key.ThingKey(id)), Set(id), partial = annotate(id, a).toVector)
        case Ast.Relation(l, lc, lm, line, rm, rc, r, label) =>
          val lmK = lm.map(markers)
          val rmK = rm.map(markers)
          if lmK.contains("lollipop") || rmK.contains("lollipop") then
            val cls = if lmK.contains("lollipop") then r else l
            b.ensure(cls)
            stmt(Role.Element, mentions = Set(cls), partial = Vector("a lollipop interface"))
          else
            b.ensure(l)
            b.ensure(r)
            val (from, to, head, tail, fc, tc, orientation) =
              if rmK.isDefined then (l, r, rmK, lmK, lc, rc, "right")
              else if lmK.isDefined then (r, l, lmK, None, rc, lc, "left")
              else (l, r, None, None, lc, rc, "right")
            ClassText.relationKind(head, line == "..") match
              case None =>
                stmt(Role.Element, mentions = Set(l, r), partial = Vector("a dashed composition or aggregation"))
              case Some(kind) =>
                val attrs = VectorMap.from(
                  label.flatMap(ClassText.text("label", _)) ++
                    fc.map(_.trim).flatMap(ClassText.text("fromMultiplicity", _)) ++
                    tc.map(_.trim).flatMap(ClassText.text("toMultiplicity", _)) ++
                    tail.map("tailMarker" -> Value.Text(_))
                )
                val key = b.addLink(Link(kind, from, to, attrs))
                stmt(Role.Element, Set(Key.LinkKey(key)), Set(l, r), Map("orientation" -> orientation))
        case Ast.Note(text, target) =>
          val id = noteIds.next()
          b.put(Thing(id, "note", VectorMap.from(ClassText.text("text", text))))
          // Mermaid makes no class for the target of a note: a target that no other statement names is not read.
          val known  = target.filter(classIds)
          val anchor = known.map(t => b.addLink(Link("anchor", id, t)))
          val partial = target.filterNot(classIds).map(t => s"a note for `$t`, which the diagram does not have").toVector
          stmt(Role.Element, Set(Key.ThingKey(id)) ++ anchor.map(Key.LinkKey(_)), Set(id) ++ known, partial = partial)
        case Ast.NamespaceOpen(name) =>
          b.addGroup(Group(name, "namespace", parent = r.block))
          stmt(Role.BlockOpen(name), Set(Key.GroupKey(name)))
        case Ast.NamespaceClose(name) => stmt(Role.BlockClose(name))
    Source(lines, stmts, b.result)

  // ------------------------------------------------------------------ printer

  private val Indent = "    "

  /** The Mermaid name of `id`: bare, or in backticks. */
  def name(id: String): String = if id.matches("""\w+""") then id else s"`$id`"

  private def printableId(id: String): Boolean = id.nonEmpty && !id.contains("`") && !id.contains("\n")
  private def printableGroup(g: Group, m: SGraph): Boolean =
    g.id.matches("""\w+(?:\.\w+)*""") && m.things.values.exists(t => t.group.contains(g.id) && printableClass(t))
  private def printableClass(t: Thing): Boolean = ClassText.isClass(t) && printableId(t.id)
  private def css(t: Thing): Option[String] = t.look.get("class").filter(_.matches("""\w+"""))

  private def memberBad(text: String) = text.exists(c => c == '{' || c == '}' || c == '\n')

  /** The Mermaid text of a member, or None when Mermaid cannot hold it. */
  def printMember(p: Part): Option[String] =
    def a(n: String) = p.attrs.get(n).map(_.text)
    val sym = a("visibility").map(UmlMember.symbolOf).getOrElse("")
    val cls = a("classifier").map { case "static" => "$"; case _ => "*" }.getOrElse("")
    val text = p.kind match
      case "method" =>
        val ret = a("returnType").map(r => " " + MermaidGenerics.print(r)).getOrElse("")
        s"$sym${MermaidGenerics.print(a("name").getOrElse(""))}(${MermaidGenerics.print(a("params").getOrElse(""))})$cls$ret"
      case _ => s"$sym${MermaidGenerics.print(a("text").getOrElse(""))}$cls"
    val t = text.trim
    Option.unless(memberBad(text) || t.isEmpty || (t.startsWith("<<") && t.endsWith(">>")))(text)

  private def annotations(t: Thing): Vector[String] =
    ClassText.annotationOfKind(t.kind).toVector ++
      ClassText.attrText(t.attrs, "stereotype").filter(s => !s.contains(">>") && !s.contains("\n"))

  private def classLines(t: Thing, indent: String): Vector[String] =
    val gen   = ClassText.attrText(t.attrs, "generic").filter(g => !g.exists("~\n".contains(_))).map(g => s"~$g~").getOrElse("")
    val label = ClassText.attrText(t.attrs, "displayName").filter(l => !l.exists("\"\n".contains(_))).map(l => s"""["$l"]""").getOrElse("")
    val head  = s"${indent}class ${name(t.id)}$gen$label${css(t).map(":::" + _).getOrElse("")}"
    val body  = annotations(t).map(a => s"<<$a>>") ++ t.parts.flatMap(printMember)
    if body.isEmpty then Vector(head)
    else Vector(head + " {") ++ body.map(indent + Indent + _) :+ s"$indent}"

  private def noteText(t: Thing): String =
    ClassText.attrText(t.attrs, "text").getOrElse("").replace("\"", "'").replace("\n", "<br/>")

  /** The anchor of a note that Mermaid prints: the first anchor to a class. */
  private def printedAnchor(note: String, m: SGraph): Option[(String, Link)] =
    m.linksFrom(note).find((_, l) => l.kind == "anchor" && m.things.get(l.to).exists(printableClass))

  private def noteLine(t: Thing, m: SGraph, indent: String): String =
    printedAnchor(t.id, m) match
      case Some((_, l)) => s"""${indent}note for ${name(l.to)} "${noteText(t)}""""
      case None         => s"""${indent}note "${noteText(t)}""""

  private val leftForm  = Map("inheritance" -> "<|", "composition" -> "*", "aggregation" -> "o", "arrow" -> "<")
  private val rightForm = Map("inheritance" -> "|>", "composition" -> "*", "aggregation" -> "o", "arrow" -> ">")

  private def labelOk(s: String)        = !s.exists(";:\n".contains(_))
  private def multiplicityOk(s: String) = !s.exists("\"\n".contains(_))

  /** True when Mermaid prints the relation `l` (a link between two classes, not an anchor). */
  private def printableLink(l: Link, m: SGraph): Boolean =
    l.kind != "anchor" && Seq(l.from, l.to).forall(id => m.things.get(id).exists(printableClass))

  private def defaultOrientation(kind: String) =
    if Set("inheritance", "realization", "composition", "aggregation")(kind) then "left" else "right"

  private def relationLine(l: Link, indent: String, orientation: String): String =
    val (head, dashed) = ClassText.markerOf(l.kind)
    val tail           = ClassText.attrText(l.attrs, "tailMarker").filter(_ => head.isDefined)
    val line           = if dashed then ".." else "--"
    val label          = ClassText.attrText(l.attrs, "label").filter(labelOk).map(" : " + _).getOrElse("")
    def card(n: String) = ClassText.attrText(l.attrs, n).filter(multiplicityOk).map(c => s" \"$c\"").getOrElse("")
    if orientation == "left" && head.isDefined && tail.isEmpty then
      s"$indent${name(l.to)}${card("toMultiplicity")} ${leftForm(head.get)}$line${card("fromMultiplicity")} ${name(l.from)}$label"
    else
      s"$indent${name(l.from)}${card("fromMultiplicity")} ${tail.map(leftForm).getOrElse("")}$line${head.map(rightForm).getOrElse("")}${card("toMultiplicity")} ${name(l.to)}$label"

  private def titleLine(title: String): String =
    if title.matches("""[^:#"'\s][^:#"']*[^:#"'\s]|[^:#"'\s]""") then s"title: $title"
    else s"""title: "${title.replace("\\", "\\\\").replace("\"", "\\\"")}""""

  /** The whole text of `m` in Mermaid. [[losses]] names what it cannot hold. */
  def print(m: SGraph): String =
    val out = Vector.newBuilder[String]
    for title <- ClassText.attrText(m.attrs, "title") if !title.contains("\n") do
      out += "---"
      out += titleLine(title)
      out += "---"
    out += "classDiagram"
    for d <- ClassText.attrText(m.attrs, "direction") do out += s"${Indent}direction $d"
    val groups = m.groups.values.filter(printableGroup(_, m)).map(_.id).toSet
    for t <- m.things.values if printableClass(t) && !t.group.exists(groups) do out ++= classLines(t, Indent)
    for g <- m.groups.values if groups(g.id) do
      out += s"${Indent}namespace ${g.id} {"
      for t <- m.things.values if printableClass(t) && t.group.contains(g.id) do out ++= classLines(t, Indent * 2)
      out += s"$Indent}"
    for l <- m.links.values if printableLink(l, m) do out += relationLine(l, Indent, defaultOrientation(l.kind))
    for t <- m.things.values if t.kind == "note" do out += noteLine(t, m, Indent)
    out.result().mkString("", "\n", "\n")

  // ------------------------------------------------------------------ splice

  /** The printer of one statement, for the statement splice. */
  val printer: StatementPrinter = new StatementPrinter:
    def unitOf(key: Key, m: SGraph): Key = key match
      case Key.LinkKey(k) => m.links.get(k).filter(_.kind == "anchor").fold(key)(l => Key.ThingKey(l.from))
      case _              => key

    def keysOf(unit: Key, m: SGraph): Set[Key] = unit match
      case Key.ThingKey(id) if m.things.get(id).exists(_.kind == "note") =>
        Set(unit) ++ m.linksFrom(id).filter(_._2.kind == "anchor").map(p => Key.LinkKey(p._1))
      case _ => Set(unit)

    def printUnit(unit: Key, m: SGraph, indent: String, old: Option[Stmt]): Vector[String] = unit match
      case Key.ThingKey(id) =>
        m.things.get(id).toVector.flatMap: t =>
          if t.kind == "note" then Vector(noteLine(t, m, indent))
          else if printableClass(t) then classLines(t, indent)
          else Vector.empty
      case Key.LinkKey(k) =>
        m.links.get(k).filter(printableLink(_, m)).toVector.map: l =>
          relationLine(l, indent, old.flatMap(_.form.get("orientation")).getOrElse(defaultOrientation(l.kind)))
      case Key.GroupKey(g) => m.groups.get(g).filter(printableGroup(_, m)).toVector.map(_ => openBlock(g, m, indent))
      case Key.DiagramKey("direction") => ClassText.attrText(m.attrs, "direction").toVector.map(d => s"${indent}direction $d")
      case Key.DiagramKey("title")     =>
        ClassText.attrText(m.attrs, "title").filterNot(_.contains("\n")).toVector.flatMap: t =>
          if old.exists(_.form.get("frontMatter").contains("line")) then Vector(titleLine(t))
          else Vector("---", titleLine(t), "---")
      case Key.DiagramKey(_)           => Vector.empty

    def placement(unit: Key, m: SGraph): Option[String] = unit match
      case Key.ThingKey(id) => m.things.get(id).filter(printableClass).flatMap(_.group).filter(g => m.groups.get(g).exists(printableGroup(_, m)))
      case _                => None

    override def blockParent(group: String, m: SGraph): Option[String] = None
    def openBlock(group: String, m: SGraph, indent: String): String = s"${indent}namespace $group {"
    def closeBlock(indent: String): String                         = s"$indent}"
    def indentUnit: String                                         = Indent
    def rootIndent: String                                         = Indent
    def rootEnd(src: Source): Int = src.lines.lastIndexWhere(_.trim.nonEmpty) + 1

    override def fixedPlace(unit: Key, lines: Vector[String], src: Source): Option[(Int, Vector[String])] =
      unit match
        case Key.DiagramKey("title") =>
          if src.lines.headOption.exists(_.trim == "---") then Some((1, lines.filterNot(_ == "---")))
          else Some((0, lines))
        case Key.DiagramKey("direction") =>
          val header = src.stmts.find(s => s.role == Role.Header && src.lines(s.start).trim.startsWith("classDiagram"))
          header.map(h => (h.end + 1, lines.map(Indent + _.trim)))
        case _ => None

  /** The text of `src` after the model becomes `after`: the statement splice. */
  def write(src: Source, after: SGraph): String = Splice.write(src, after, printer)

  // ------------------------------------------------------------------ loss report

  /** What [[print]] of `m` cannot hold, and what a read of the printed text gives in its place (law L7). */
  def losses(m: SGraph): Vector[Loss] =
    val out = Vector.newBuilder[Loss]
    def looks(ref: Ref, look: LookAttrs, keep: Set[String] = Set.empty) =
      for key <- look.keys if !keep(key) do out += Loss.Look(ref, key, "Mermaid has no syntax for this look")
    looks(Ref.Diagram, m.look)
    for title <- ClassText.attrText(m.attrs, "title") if title.contains("\n") do
      out += Loss.Attr(Ref.Diagram, "title", "a title with a line break")
    val printedGroups = m.groups.values.filter(printableGroup(_, m)).map(_.id).toSet
    for g <- m.groups.values do
      val ref = Ref.GroupRef(g.id)
      if !printedGroups(g.id) then
        out += Loss.Element(ref, "Mermaid has no namespace with this name, or with no class")
        for t <- m.things.values if t.group.contains(g.id) && g.parent.isDefined do
          out += Loss.ThingGroup(t.id, "a Mermaid namespace is at the top")
      else
        if g.kind != "namespace" then out += Loss.Kind(ref, "namespace", "Mermaid has only namespaces")
        for a <- g.attrs.keys do out += Loss.Attr(ref, a, "a Mermaid namespace has no attributes")
        if g.parent.isDefined then out += Loss.Parent(g.id, "Mermaid has no namespace in a namespace")
        looks(ref, g.look)
    for t <- m.things.values do
      val ref = Ref.ThingRef(t.id)
      if ClassText.isClass(t) then
        if !printableId(t.id) then out += Loss.Element(ref, "Mermaid has no name with a backtick or a line break")
        else
          looks(ref, t.look, css(t).map(_ => "class").toSet)
          for g <- ClassText.attrText(t.attrs, "generic") if g.exists("~\n".contains(_)) do
            out += Loss.Attr(ref, "generic", "a Mermaid generic type has no `~`")
          for l <- ClassText.attrText(t.attrs, "displayName") if l.exists("\"\n".contains(_)) do
            out += Loss.Attr(ref, "displayName", "a Mermaid label has no `\"`")
          for s <- ClassText.attrText(t.attrs, "stereotype") do
            if s.contains(">>") || s.contains("\n") then out += Loss.Attr(ref, "stereotype", "a Mermaid annotation has no `>>`")
            else
              ClassText.kindOfAnnotation(s).filter(_ => t.kind == "class").foreach: k =>
                out += Loss.Kind(ref, k, s"Mermaid reads the annotation `<<$s>>` as the kind")
                out += Loss.Attr(ref, "stereotype", s"Mermaid reads the annotation `<<$s>>` as the kind")
          for (p, i) <- t.parts.zipWithIndex do
            printMember(p) match
              case None => out += Loss.Element(Ref.PartRef(t.id, i), "Mermaid cannot hold this member")
              case Some(text) =>
                val back = parseMember(text.trim)
                if back != p.copy(look = VectorMap.empty) then
                  out += Loss.PartChanged(t.id, i, back.copy(look = p.look), "Mermaid reads the text of the member in another way")
                looks(Ref.PartRef(t.id, i), p.look)
          if t.group.exists(g => !printedGroups(g)) && m.groups.get(t.group.get).exists(_.parent.isEmpty) then ()
      else
        looks(ref, t.look)
        if t.group.isDefined then out += Loss.ThingGroup(t.id, "a Mermaid note is not in a namespace")
        val text = ClassText.attrText(t.attrs, "text").getOrElse("")
        if noteText(t) != text then
          out += Loss.Changed(ref, "text", ClassText.text("text", noteText(t)).map(_._2), "a Mermaid note has no `\"` and no line break")
        val printed = printedAnchor(t.id, m)
        for (key, l) <- m.linksFrom(t.id) if l.kind == "anchor" && !printed.exists(_._1 == key) do
          out += Loss.Element(Ref.LinkRef(key), "a Mermaid note has one class")
        for (key, l) <- printed do
          looks(Ref.LinkRef(key), l.look)
          for a <- l.attrs.keys do out += Loss.Attr(Ref.LinkRef(key), a, "a Mermaid note has no attributes on its line")
    for (key, l) <- m.links if l.kind != "anchor" do
      val ref = Ref.LinkRef(key)
      if !printableLink(l, m) then out += Loss.Element(ref, "Mermaid has relations only between classes")
      else
        looks(ref, l.look)
        for v <- ClassText.attrText(l.attrs, "label") if !labelOk(v) do
          out += Loss.Attr(ref, "label", "a Mermaid label has no `:`, `;` or line break")
        for n <- Seq("fromMultiplicity", "toMultiplicity"); v <- ClassText.attrText(l.attrs, n) if !multiplicityOk(v) do
          out += Loss.Attr(ref, n, "a Mermaid multiplicity has no `\"`")
        if l.attrs.contains("tailMarker") && ClassText.markerOf(l.kind)._1.isEmpty then
          out += Loss.Attr(ref, "tailMarker", "a Mermaid relation has a marker at its tail only with a marker at its head")
    for (key, l) <- m.links if l.kind == "anchor" && !m.things.get(l.from).exists(_.kind == "note") do
      out += Loss.Element(Ref.LinkRef(key), "an anchor starts at a note")
    // The ids of the notes: Mermaid gives each note the id of its place.
    val notes  = m.things.values.filter(_.kind == "note").map(_.id).toVector
    val taken  = m.things.values.filter(printableClass).map(_.id).toSet
    for (id, generated) <- notes.zip(ClassText.noteIds(notes.size, taken)) if id != generated do
      out += Loss.Renamed(id, generated, "a Mermaid note has no id")
    out.result()
