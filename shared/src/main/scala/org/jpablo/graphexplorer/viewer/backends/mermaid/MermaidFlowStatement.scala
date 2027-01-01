package org.jpablo.graphexplorer.viewer.backends.mermaid

import scala.annotation.tailrec
import scala.collection.mutable
import scala.util.matching.Regex

/** What one statement says about a node. A node can have many declarations, and [[mergeInto]] makes one node from them.
  *
  * A value is `None` when the statement does not give it. Thus `A` has no label, and `A[A]` has the label `A`. A
  * [[MermaidVertex]] cannot show this difference, because its text is the id in the two cases.
  *
  * @param id
  *   The id of the node. The reader never gives an empty id.
  * @param label
  *   The text of the bracket, or the `label` of the shape data. The text of a bracket can be empty (`A[" "]`).
  * @param classes
  *   The classes of this statement, in the order of the text
  * @param styles
  *   The styles of a `style` line (`fill:#f00`), in the order of the text
  */
private[mermaid] final case class MermaidNodeDeclaration(
    id:          String,
    label:       Option[String] = None,
    shape:       Option[String] = None,
    img:         Option[String] = None,
    assetWidth:  Option[Double] = None,
    assetHeight: Option[Double] = None,
    classes:     List[String] = Nil,
    styles:      List[String] = Nil
):

  /** The node after this declaration, with the rules of `FlowDB.addVertex` of Mermaid 11.12. `earlier` is the node with
    * the same id before this declaration, or `None` for the first declaration.
    *
    * A value that the declaration gives replaces the earlier value, and each other value stays. The classes and the
    * styles are different: they go after the earlier ones. A class or a style that comes again stays in the list,
    * because the last one has priority in the drawing.
    */
  def mergeInto(earlier: Option[MermaidVertex]): MermaidVertex =
    val vertex = earlier.getOrElse(MermaidVertex(id = id, text = id))
    // An image with no label has no text. But a text that is not the id is the label of an earlier declaration.
    val textWithNoLabel = if img.isDefined && vertex.text == id then "" else vertex.text
    vertex.copy(
      text = label.getOrElse(textWithNoLabel),
      classes = vertex.classes ++ classes,
      styles = vertex.styles ++ styles,
      shape = shape.orElse(vertex.shape),
      img = img.orElse(vertex.img),
      assetWidth = assetWidth.orElse(vertex.assetWidth),
      assetHeight = assetHeight.orElse(vertex.assetHeight)
    )

/** One statement of a flowchart that declares nodes: a node, or a link between two nodes. */
private[mermaid] enum MermaidFlowStatement:
  case Node(node: MermaidNodeDeclaration)
  case Link(source: MermaidNodeDeclaration, link: MermaidLinks.Link, label: Option[String], target: MermaidNodeDeclaration)

/** The reader of the statements `node` and `node link node`.
  *
  * The source of the rules is the lexer and the grammar of Mermaid 11.12 (`flow.jison`). The reader goes from left to
  * right, and at each position the first rule that matches wins, as in the lexer. Thus the white space around a link is
  * optional, and only the lexer rules decide where an id or a label ends.
  *
  * Invariant: when the reader gives a result, the nodes and the arrow are the ones that Mermaid reads. A reader that
  * guesses is not safe here: a change of the graph prints the whole text again, thus a wrong reading removes content
  * of the file. The reader gives `None` for each other text. Some of these texts are correct Mermaid that the graph
  * reader does not support: a chain (`a --> b --> c`), `&`, a text in the link (`a -- text --> b`), a link id
  * (`a e1@--> b`), two statements on one line, and an id with a character such as `.` or `/`.
  *
  * The reader is less strict than Mermaid at these places, where the text has only one meaning: an empty quoted label
  * (`""`), more than one space after an arrow label, a space between the shape data and the `;`, and a list of classes
  * after a node with no link (`a:::c d`, a form that an old writer printed).
  */
private[mermaid] object MermaidFlowStatement:

  /** The statement on the line `text`, with an optional `;` at its end. */
  def read(text: String): Option[MermaidFlowStatement] =
    node(text.trim).flatMap: (source, rest) =>
      if isEnd(rest) then Some(Node(source))
      else classList(source, rest).orElse(link(source, rest))

  /** The title of a subgraph. `text` is the title in its brackets, with the brackets. */
  def subgraphTitle(text: String): Option[String] =
    bracket(text).collect { case (SquareShape, title, "") => title }

  /** True when Mermaid reads `label` with no quotes as this same text, in each bracket and between `|` and `|`.
    *
    * The writer puts quotes around each other label. The rule is the rule of [[bracket]] and [[arrowLabel]] for all the
    * brackets together: `/`, `\` and `-` at the start make an open bracket of another shape, `~~~` at the start is a
    * link, and an `@` before the first space makes a link id. A `<` and a `>` are correct in Mermaid, but the writer
    * also puts them in quotes, because a label can have HTML tags.
    */
  def isPlainLabel(label: String): Boolean = PlainLabel.matches(label)

  private val PlainLabel = raw"""(?![/\\-]|\s*~~~|\S*@)[^\[\](){}|"<>]*""".r

  private def isEnd(rest: String): Boolean =
    val end = rest.trim
    end.isEmpty || end == ";"

  // ---------------------------------------------------------------- the link

  private val LinkToken = (raw"\s*(" + MermaidLinks.TokenPattern + raw")\s*").r

  private def link(source: MermaidNodeDeclaration, text: String): Option[MermaidFlowStatement] =
    for
      token               <- LinkToken.findPrefixMatchOf(text)
      link                <- MermaidLinks.decode(token.group(1))
      (label, afterLabel) <- arrowLabel(text.substring(token.end))
      (target, rest)      <- node(afterLabel)
      if isEnd(rest)
    yield Link(source, link, label, target)

  private val ArrowLabel = raw"""\|(?:"([^"]*)")?([^\[\](){}|"]*)\|\s*""".r

  /** The optional `|label|` of a link, and the text after it. */
  private def arrowLabel(text: String): Option[(Option[String], String)] =
    if !text.startsWith("|") then Some((None, text))
    else
      for
        m     <- ArrowLabel.findPrefixMatchOf(text)
        if !startsLinkId(text)
        label <- labelText(Option(m.group(1)), m.group(2), LinkAtStart)
      yield (Some(label).filter(_.nonEmpty), text.substring(m.end))

  // ---------------------------------------------------------------- the node

  /** The node at the start of `text`, and the text after it: an id, then its shape data, or a bracket and a class. */
  private def node(text: String): Option[(MermaidNodeDeclaration, String)] =
    val (id, rest) = name(text)
    if id.isEmpty || !id.forall(MermaidSourceScan.isIdentifierChar) then None
    else if rest.startsWith("@{") then shapeDataNode(id, rest)
    else
      // When the bracket is not correct, its open token stays in the text, and no rule after this one accepts it.
      val (declaration, afterShape) = bracket(rest) match
        case Some((shape, label, after)) => (MermaidNodeDeclaration(id, label = Some(label), shape = Some(shape)), after)
        case None                        => (MermaidNodeDeclaration(id), rest)
      if !afterShape.startsWith(ClassSeparator) then Some((declaration, afterShape))
      else
        val (className, after) = name(afterShape.drop(ClassSeparator.length))
        Option.when(className.nonEmpty)((declaration.copy(classes = List(className)), after))

  private val ClassSeparator = ":::"

  /** A node with a list of classes: `text` is the second class and the classes after it, with a space before each one.
    *
    * Mermaid does not accept this form. But an old writer printed it for a node with more than one class, thus files
    * have it. A bracket, a link, a keyword or an `&` after the class gives `None`.
    */
  private def classList(source: MermaidNodeDeclaration, text: String): Option[MermaidFlowStatement] =
    val names = text.trim.stripSuffix(";").split("\\s+").toList
    Option.when(source.classes.nonEmpty && text.headOption.exists(_.isWhitespace) && names.forall(isListedClass)):
      Node(source.copy(classes = source.classes ++ names))

  private def isListedClass(className: String): Boolean =
    className.nonEmpty && !className.contains('&') && name(className) == (className, "")

  // ---------------------------------------------------------------- an id, or the name of a class

  /** The start of a link: a link token, or the open token of a link with its text in it (`--`, `==` and `-.`). */
  private val LinkStart = (MermaidLinks.TokenPattern + raw"|[xo<]?(?:--|==|-\.)").r

  /** The characters of the lexer token `NODE_STRING`, without the `"`. A `-` has its own rule in [[isWordAt]]. */
  private val WordChars: Set[Char] = (('a' to 'z') ++ ('A' to 'Z') ++ ('0' to '9') ++ "!#$%&'*+.`?\\_/").toSet

  /** The characters that are a token of an id by themselves. */
  private val SingleCharTokens: Set[Char] = Set('#', ':', '&', ',', '*')

  /** The name at the start of `text` (an id or a class name), and the text after it.
    *
    * A name is a sequence of tokens with no space between them. At the start of each token, the lexer looks for a link
    * before it looks for a name. Thus `ax-->b` starts with the id `ax`, because `ax` is one token. But `1x-->b` starts
    * with the id `1` and the link `x-->`, because a number is a token of its own.
    */
  private def name(text: String): (String, String) =
    @tailrec
    def end(from: Int): Int = tokenEnd(text, from) match
      case Some(next) => end(next)
      case None       => from
    text.splitAt(end(0))

  /** The end of the name token that starts at `i`. It is always after `i`. */
  private def tokenEnd(text: String, i: Int): Option[Int] =
    if i >= text.length then None
    else
      val rest = text.substring(i)
      val c    = text.charAt(i)
      if LinkStart.findPrefixOf(rest).isDefined || rest.startsWith(ClassSeparator) || MermaidKeywordIds.opens(rest) then None
      else if isAsciiDigit(c) then Some(i + rest.takeWhile(isAsciiDigit).length)
      else if SingleCharTokens.contains(c) then Some(i + 1)
      // The word `v` is a direction token.
      else if c == 'v' && !rest.lift(1).exists(MermaidKeywordIds.isAsciiWordChar) then Some(i + 1)
      else if isWordAt(text, i) then Some(wordEnd(text, i + 1))
      else if c == '-' || (c > 127 && c.isLetterOrDigit) then Some(i + 1)
      else None

  @tailrec
  private def wordEnd(text: String, i: Int): Int =
    if isWordAt(text, i) then wordEnd(text, i + 1) else i

  /** True when the character at `i` is a part of a word. A `-` is a part of it, but not before `>`, `-` or `.`. */
  private def isWordAt(text: String, i: Int): Boolean =
    text.lift(i).exists: c =>
      WordChars.contains(c) || (c == '-' && !text.lift(i + 1).exists(next => next == '>' || next == '-' || next == '.'))

  private def isAsciiDigit(c: Char): Boolean = c >= '0' && c <= '9'

  // ---------------------------------------------------------------- a bracket with its label

  /** One open token, with the rule of the text in it. `body` has the groups: the quoted text, the text with no quotes,
    * and the close token.
    */
  private final case class Bracket(open: String, body: Regex, refused: Regex, shapeByClose: Map[String, String])

  /** The text with no quotes starts with a link (`~~~`). */
  private val LinkAtStart = raw"\s*~~~".r

  /** As [[LinkAtStart]]. Also, `(-` is the open token of an ellipse, and the lexer looks for it after the first `(`. */
  private val LinkOrEllipseAtStart = raw"-|\s*~~~".r

  /** Each character is a token of its own, thus a link is an error at each place. */
  private val LinkAtAnyPlace = raw"[\s\S]*~~~".r

  /** A `/` and a `\` are tokens of their own, thus a string or a link is an error after each of them. */
  private val LinkOrStringAfterSlash = raw"""(?:[\s\S]*[/\\])?(?:"|\s*~~~)""".r

  /** The brackets of the grammar. The order is the order of the table: a longer open token comes before a shorter one. */
  private val Brackets: List[Bracket] =
    MermaidShapes.brackets.map(_._1).distinct.map: open =>
      val shapeByClose = MermaidShapes.brackets.collect { case (`open`, close, shape) => close -> shape }.toMap
      val (excluded, refused) = open match
        case "[/" | "[\\" => (raw"\[\](){}", LinkOrStringAfterSlash)
        case "(-"         => (raw"""\[\](){}"""", LinkAtAnyPlace)
        case "(("         => (raw"""\[\](){}|"""", LinkOrEllipseAtStart)
        case _            => (raw"""\[\](){}|"""", LinkAtStart)
      val closes = shapeByClose.keys.map(Regex.quote).mkString("|")
      Bracket(open, (raw"""(?:"([^"]*)")?([^""" + excluded + s"]*)($closes)").r, refused, shapeByClose)

  private val SquareShape = "square"

  /** The bracket at the start of `text`: the name of its shape, its label, and the text after it. The open token alone
    * selects the shape, and the label cannot have a bracket with no quotes.
    */
  private def bracket(text: String): Option[(String, String, String)] =
    for
      bracket <- Brackets.find(b => text.startsWith(b.open))
      if !startsLinkId(text)
      body     = text.substring(bracket.open.length)
      m       <- bracket.body.findPrefixMatchOf(body)
      shape   <- bracket.shapeByClose.get(m.group(3))
      label   <- labelText(Option(m.group(1)), m.group(2), bracket.refused)
    yield (shape, label, body.substring(m.end))

  /** The text of a label: an optional quoted text, and then a text with no quotes that does not start with `refused`. */
  private def labelText(quoted: Option[String], plain: String, refused: Regex): Option[String] =
    Option.when((quoted.isDefined || plain.nonEmpty) && refused.findPrefixOf(plain).isEmpty):
      MermaidSourceScan.normalizeLabel(quoted.getOrElse("") + plain)

  /** The lexer reads the text before an `@` as a link id (`e1@-->`) before it looks for a bracket or a `|`. Thus an `@`
    * is an error in a label with no quotes, when no space comes before it. The `@{` of the shape data is not a link id.
    */
  private def startsLinkId(text: String): Boolean = LinkId.findPrefixOf(text).isDefined

  private val LinkId = raw"""[^\s"]+@(?![{"])""".r

  // ---------------------------------------------------------------- the shape data

  /** The node `id` with the shape data at the start of `text` (`@{ shape: rect, label: "Text" }`), and the text after
    * it. The data ends at the first `}` that is not in a string.
    */
  private def shapeDataNode(id: String, text: String): Option[(MermaidNodeDeclaration, String)] =
    val start = "@{".length
    // A loop and not a regex: the data can have an image as a long `data:` URL.
    @tailrec
    def end(i: Int, quoted: Boolean): Option[Int] =
      if i >= text.length then None
      else
        text.charAt(i) match
          case '"'            => end(i + 1, !quoted)
          case '}' if !quoted => Some(i)
          case _              => end(i + 1, quoted)
    end(start, quoted = false).map(i => (shapeDataDeclaration(id, shapeData(text.substring(start, i))), text.substring(i + 1)))

  /** The keys and the values of the shape data `body` (the text between `@{` and `}`). The data is a YAML map on one
    * line: `key: value` pairs with `,` between them. A value in quotes can have a `,` or a `:`. Mermaid ends a string
    * at the next quote, so the text has `#quot;` for a quote in a value.
    */
  private def shapeData(body: String): Map[String, String] =
    val pairs   = mutable.ListBuffer[String]()
    val current = StringBuilder()
    var quote   = Option.empty[Char]
    body.foreach: c =>
      quote match
        case Some(q) =>
          current += c
          if c == q then quote = None
        case None if c == '"' || c == '\'' =>
          current += c
          quote = Some(c)
        case None if c == ',' =>
          pairs += current.toString
          current.clear()
        case None => current += c
    pairs += current.toString
    pairs.iterator
      .map(_.trim)
      .filter(_.nonEmpty)
      .flatMap: pair =>
        val colon = pair.indexOf(':')
        Option.when(colon > 0)(pair.substring(0, colon).trim -> unquote(pair.substring(colon + 1).trim))
      .toMap

  private def unquote(value: String): String =
    val bare =
      if value.length >= 2 && (value.head == '"' || value.head == '\'') && value.last == value.head then
        value.substring(1, value.length - 1)
      else value
    MermaidSourceScan.decodeQuotes(bare)

  /** The declaration of a node with shape data. As `FlowDB.addVertex`, it does not have an empty text or a size of 0.
    * But a text of one space is a value.
    */
  private def shapeDataDeclaration(id: String, data: Map[String, String]): MermaidNodeDeclaration =
    def text(key: String): Option[String] = data.get(key).filter(_.nonEmpty)
    def size(key: String): Option[Double] = data.get(key).flatMap(_.toDoubleOption).filter(_ != 0)
    MermaidNodeDeclaration(
      id = id,
      label = text("label"),
      shape = text("shape"),
      img = text("img"),
      assetWidth = size("w"),
      assetHeight = size("h")
    )
