package org.jpablo.graphexplorer.viewer.backends.mermaid

import scala.annotation.tailrec
import scala.collection.immutable.VectorMap
import scala.collection.mutable
import scala.util.matching.Regex

/** A deterministic, platform-independent reader for Mermaid flowcharts.
  *
  * Mermaid's JavaScript parser needs a browser-like runtime. The graph model does not: the CLI needs only the declarations, links and
  * subgraph memberships. This reader covers the flowchart grammar that Graph Explorer can model and edit. Other Mermaid diagram kinds
  * remain render-only.
  */
object MermaidFlowchartParser:

  // Real Mermaid matches its keywords and directions with case (Mermaid 11.12): `Class --> b` is an arrow, and
  // `Style a fill:#f00` and `flowchart lr` are errors. Thus these patterns also match with case.
  // The header that the Mermaid 11.12 lexer reads: the keyword alone, a letter direction after a space, or an arrow
  // direction with or without a space. Only a header with a direction can have a `;`.
  private val HeaderLine    = raw"^(?:flowchart|graph)(?:(?:\s+(TD|TB|BT|LR|RL|BR|v)|\s*([<>^]))\s*;?|\s*)$$".r
  private val DirectionLine = raw"^direction\s+(TD|TB|BT|LR|RL)\s*;?$$".r
  private val SubgraphLine  = raw"^subgraph\s+([A-Za-z0-9_][A-Za-z0-9_-]*)(?:\s*(\[.*\]))?\s*;?$$".r
  private val StyleLine     = Directive(raw"^style\s+([A-Za-z0-9_][A-Za-z0-9_-]*)\s+(.+)$$".r)
  private val ClassDefLine  = Directive(raw"^classDef\s+([^\s]+)\s+(.+)$$".r)
  private val ClassLine     = Directive(raw"^class\s+([^\s]+)\s+(.+)$$".r)
  private val LinkStyleLine = Directive(raw"^linkStyle\s+(default|\d+)\s+(.+)$$".r)
  // `accTitle` and `accDescr` are text for screen readers. The graph does not keep them. With case, as Mermaid.
  private val AccessibleLine = raw"^acc(?:Title|Descr)\s*:.*$$".r
  private val AccDescrBlock  = raw"^accDescr\s*\{(.*)$$".r
  // The link of a node or a subgraph (`click id href "url"`, or `click id "url"`), with a tooltip and a target. Mermaid
  // reads the other `click` lines as a callback, which the graph does not keep.
  private val LinkClickLine =
    Directive(raw"""^click\s+([^\s,"]+)\s+(?:href\s+)?"([^"]*)"(?:\s+"([^"]*)")?(?:\s+(_self|_blank|_parent|_top))?$$""".r)
  private val CallbackLine = Directive(raw"^click .*$$".r)

  /** A line that is one directive. `pattern` reads the line with no `;` at its end (see [[oneStatement]]).
    *
    * A line with a second statement does not match. Its first word is a keyword and not the id of a node, thus
    * [[MermaidFlowStatement]] does not read the line, and [[parse]] gives an error.
    */
  private final class Directive(pattern: Regex):
    def unapplySeq(line: String): Option[List[String]] = oneStatement(line).flatMap(pattern.unapplySeq(_))

  /** The directive `line` with no `;` at its end, or `None` when a `;` comes before its end.
    *
    * In Mermaid, a `;` ends a statement, and a line can have more than one statement. This reader reads one statement on
    * a line. In a `click` line, a `;` in a quoted text or in the arguments of a callback is text. In the other
    * directives, quotes do not change the `;`: Mermaid refuses `classDef c font-family:"a;b"`.
    */
  private def oneStatement(line: String): Option[String] =
    val statement = line.take(line.lastIndexWhere(!endsStatement(_)) + 1)
    val checked   = if statement.startsWith("click") then ClickText.replaceAllIn(statement, "") else statement
    Option.unless(checked.contains(';'))(statement)

  private val ClickText = raw"""(?:"[^"]*"|\([^)]*\))""".r

  /** True for a character that can come after the end of a statement: a `;` or white space. */
  private def endsStatement(c: Char): Boolean = c == ';' || c.isWhitespace

  /** The text after a block that `close` ends on the line `text`, or `None` when the block continues on the next line. */
  private def afterBlock(text: String, close: String): Option[String] =
    val end = text.indexOf(close)
    Option.when(end >= 0)(text.substring(end + close.length).trim)

  /** As [[afterBlock]], for a `%%{...}%%` directive. Mermaid removes each directive and each comment before it reads the
    * statements. Thus another directive or a comment can come after the `}%%`.
    */
  @tailrec
  private def afterInitDirective(text: String): Option[String] =
    afterBlock(text, "}%%") match
      case Some(rest) if rest.startsWith("%%{") => afterInitDirective(rest)
      case Some(rest) if rest.startsWith("%%")  => Some("")
      case rest                                 => rest

  def parse(text: String): Either[String, MermaidGraph] =
    val rawLines               = text.linesIterator.toVector
    val (title, firstBodyLine) = frontmatter(rawLines)

    val vertices         = mutable.LinkedHashMap[String, MermaidVertex]()
    val edges            = mutable.ListBuffer[MermaidEdge]()
    val subgraphsInOrder = mutable.ListBuffer[String]()
    val subgraphTitles   = mutable.Map[String, Option[String]]()
    val subgraphMembers  = mutable.Map[String, mutable.LinkedHashSet[String]]()
    val closedMembers    = mutable.Set[String]()
    val subgraphDirs     = mutable.Map[String, String]()
    // The classes of each closed subgraph. An open subgraph is not in this map.
    val subgraphClasses  = mutable.Map[String, List[String]]()
    val stack            = mutable.Stack[String]()
    val classDefs        = mutable.LinkedHashMap[String, MermaidClassDef]()
    val linkStyles       = mutable.Map[Int, (List[String], Option[String])]()
    val links            = mutable.Map[String, MermaidClickLink]()

    var direction: Option[String]              = None
    var defaultEdgeStyle: List[String]         = Nil
    var defaultEdgeInterpolate: Option[String] = None
    var sawHeader                              = false
    var inAccDescrBlock                        = false
    var inDirective                            = false
    var failure: Option[String]                = None

    def registerVertex(node: MermaidNodeDeclaration): Unit =
      vertices(node.id) = node.mergeInto(vertices.get(node.id))

    def addMember(id: String): Unit =
      stack.headOption.foreach(parent => subgraphMembers(parent) += id)

    def splitCss(body: String): (List[String], Option[String]) =
      val declarations          = body.split(",").iterator.map(_.trim).filter(_.nonEmpty).toList
      val (interpolate, styles) = declarations.partition(_.toLowerCase.startsWith("interpolate:"))
      (styles, interpolate.headOption.map(_.split(":", 2)(1).trim))

    rawLines.drop(firstBodyLine).zipWithIndex.foreach { case (rawLine, relativeIndex) =>
      if failure.isEmpty then
        val lineNumber = firstBodyLine + relativeIndex + 1
        val line       = rawLine.trim

        // `rest` is the text after a block (see `afterBlock`). True when the block continues on the next line. A
        // statement after the block is an error.
        def blockContinues(rest: Option[String]): Boolean =
          if rest.exists(!_.forall(endsStatement)) then failure = Some(unsupported(lineNumber, line))
          rest.isEmpty

        line match
          case ""                         => ()
          // A `%%{...}%%` directive can have more than one line. MermaidInitDirective reads the init directive.
          case _ if inDirective || line.startsWith("%%{") => inDirective = blockContinues(afterInitDirective(line))
          case _ if line.startsWith("%%") => ()
          // A multi-line `accDescr { ... }` block continues to the line with `}`.
          case _ if inAccDescrBlock       => inAccDescrBlock = blockContinues(afterBlock(line, "}"))
          case HeaderLine(letters, arrow) if !sawHeader =>
            direction = Some(headerDirection(Option(letters), Option(arrow)))
            sawHeader = true
          case HeaderLine(_, _) =>
            failure = Some(s"could not parse the Mermaid flowchart: duplicate header at line $lineNumber")
          case _ if !sawHeader =>
            failure = Some(s"could not parse the Mermaid flowchart: expected a flowchart header at line $lineNumber")
          // The direction of a subgraph. The graph keeps it on the group, and the printer writes it back.
          case DirectionLine(dir) => stack.headOption.foreach(id => subgraphDirs(id) = dir)
          case AccDescrBlock(rest) => inAccDescrBlock = blockContinues(afterBlock(rest, "}"))
          case "end" | "end;" =>
            if stack.nonEmpty then
              // As `FlowDB.addSubGraph`, an id stays in the subgraph that closes first, and `closedMembers` has the ids
              // of all closed subgraphs. Thus, after the parse, an id is a member of one subgraph at most.
              val id      = stack.pop()
              val members = subgraphMembers(id)
              members --= closedMembers
              closedMembers ++= members
              // The subgraph exists from this line, with no classes.
              subgraphClasses(id) = Nil
            else failure = Some(s"could not parse the Mermaid flowchart: unmatched 'end' at line $lineNumber")
          case SubgraphLine(id, rawTitle) =>
            Option(rawTitle).fold(Some(""))(MermaidFlowStatement.subgraphTitle) match
              case _ if subgraphTitles.contains(id) =>
                failure = Some(s"could not parse the Mermaid flowchart: duplicate subgraph '$id' at line $lineNumber")
              case None => failure = Some(unsupported(lineNumber, line))
              case Some(title) =>
                addMember(id)
                stack.push(id)
                subgraphsInOrder += id
                subgraphTitles(id) = Some(title).filter(_.nonEmpty)
                subgraphMembers.getOrElseUpdate(id, mutable.LinkedHashSet())
          case ClassDefLine(rawNames, body) =>
            // As `FlowDB.addClass`, a style has a plain comma in place of the escape `\,`.
            val declarations = MermaidStyleDeclarations
              .split(body)
              .map(style => MermaidStyleDeclarations.unescapeCommas(style.trim))
              .filter(_.contains(":"))
              .toList
            rawNames.split(",").iterator.map(_.trim).filter(_.nonEmpty).foreach: name =>
              val previous = classDefs.getOrElse(name, MermaidClassDef())
              classDefs(name) = previous.copy(styles = (previous.styles ++ declarations).distinct)
          case ClassLine(rawIds, rawClasses) =>
            // As `FlowDB.setClass`, the line gives its classes only to a node and to a subgraph that exist at this line. A
            // class that comes again stays in the list, because the last class has priority in the drawing.
            val classes = splitNames(rawClasses)
            splitNames(rawIds).foreach: id =>
              vertices.get(id).foreach(v => vertices(id) = v.copy(classes = v.classes ++ classes))
              subgraphClasses.get(id).foreach(previous => subgraphClasses(id) = previous ++ classes)
          case LinkStyleLine(target, body) =>
            val (styles, interpolate) = splitCss(body)
            if target == "default" then
              defaultEdgeStyle = styles
              defaultEdgeInterpolate = interpolate
            else linkStyles(target.toInt) = (styles, interpolate)
          // As in Mermaid, this line makes the node, but it does not put the node in the open subgraph. A subgraph with a
          // style thus has a vertex too, and `toViewerGraph` moves the styles of that vertex to the group.
          case StyleLine(id, body) =>
            val styles = body.split(",").iterator.map(_.trim).filter(_.nonEmpty).toList
            registerVertex(MermaidNodeDeclaration(id, styles = styles))
          case LinkClickLine(id, url, tooltip, target) =>
            links(id) = MermaidClickLink(url.trim, Option(tooltip).filter(_.nonEmpty), Option(target))
          case CallbackLine() | AccessibleLine() => ()
          case other =>
            MermaidFlowStatement.read(other) match
              case Some(MermaidFlowStatement.Node(node)) =>
                registerVertex(node)
                addMember(node.id)
              case Some(MermaidFlowStatement.Link(source, link, label, target)) =>
                registerVertex(source)
                registerVertex(target)
                addMember(source.id)
                addMember(target.id)
                edges += MermaidEdge(
                  start = source.id,
                  end = target.id,
                  edgeType = Some(link.typeName),
                  text = label,
                  stroke = Option.when(link.stroke != MermaidLinks.Stroke.normal)(link.stroke.toString),
                  length = Some(link.length)
                )
              case None => failure = Some(unsupported(lineNumber, other))
    }

    failure match
      case Some(message)      => Left(message)
      case None if !sawHeader => Left("could not parse the Mermaid flowchart: no flowchart header")
      case None if stack.nonEmpty =>
        Left(s"could not parse the Mermaid flowchart: subgraph '${stack.head}' has no matching 'end'")
      case None =>
        val edgeList = edges.toList.zipWithIndex.map { case (edge, index) =>
          linkStyles.get(index) match
            case Some((styles, interpolate)) => edge.copy(styles = styles, interpolate = interpolate)
            case None                        => edge
        }

        // A `click` line with a blank URL gives no link, as in `FlowDB.setLink`.
        def linkOf(id: String): Option[MermaidClickLink] = links.get(id).filter(_.url.nonEmpty)

        // As `FlowDB.setLink`, a link goes only to a node that exists.
        val vertexMap = VectorMap.from(vertices.iterator.map { case (id, vertex) =>
          val link = linkOf(id)
          id -> vertex.copy(
            link = link.map(_.url).orElse(vertex.link),
            tooltip = link.flatMap(_.tooltip).orElse(vertex.tooltip),
            linkTarget = link.flatMap(_.target).orElse(vertex.linkTarget)
          )
        })

        Right(
          MermaidGraph(
            vertices = vertexMap,
            edges = edgeList,
            subgraphs = subgraphsInOrder.toList.map: id =>
              MermaidSubgraph(
                id = id,
                title = subgraphTitles(id),
                nodes = subgraphMembers(id).toList,
                classes = subgraphClasses(id),
                direction = subgraphDirs.get(id),
                // `FlowDB` has no place for the link of a subgraph with no vertex. The graph keeps the link on the group.
                link = linkOf(id)
              ),
            direction = direction,
            title = title,
            classDefs = VectorMap.from(classDefs),
            defaultEdgeStyle = defaultEdgeStyle,
            defaultEdgeInterpolate = defaultEdgeInterpolate,
            initConfig = MermaidInitDirective.configOf(text),
            comments = MermaidComments.outlineOf(text)
          )
        )

  private def unsupported(lineNumber: Int, line: String): String =
    s"could not parse the Mermaid flowchart: unsupported or invalid statement at line $lineNumber: $line"

  private def frontmatter(lines: Vector[String]): (Option[String], Int) =
    if !lines.headOption.exists(_.trim == "---") then (None, 0)
    else
      val closing = lines.indexWhere(_.trim == "---", from = 1)
      if closing < 0 then (None, 0)
      else
        val title = lines.slice(1, closing).iterator
          .map(_.trim)
          .collectFirst { case line if line.startsWith("title:") => line.drop("title:".length).trim }
          .map(MermaidSourceScan.titleFromYaml)
          .filter(_.nonEmpty)
        (title, closing + 1)

  /** The layout direction of a header, as `getDirection()` of real Mermaid 11.12 gives it.
    *
    * Mermaid changes `>` to LR, `<` to RL, `^` to BT and `v` to TB, and it gives TB to a header with no direction. It
    * keeps BR. Mermaid also changes TD to TB, but this reader keeps the letters of the text, as it did before.
    */
  private def headerDirection(letters: Option[String], arrow: Option[String]): String =
    letters.orElse(arrow).fold("TB")(dir => DirectionAliases.getOrElse(dir, dir))

  private val DirectionAliases = Map("v" -> "TB", ">" -> "LR", "<" -> "RL", "^" -> "BT")

  private def splitNames(value: String): List[String] =
    value.split("[\\s,]+").iterator.map(_.trim).filter(_.nonEmpty).toList
