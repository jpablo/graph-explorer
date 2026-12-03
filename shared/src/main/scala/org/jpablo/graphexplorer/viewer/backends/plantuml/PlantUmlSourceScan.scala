package org.jpablo.graphexplorer.viewer.backends.plantuml

/** An include of a PlantUML source that names a URL. The renderer blocks it (M.17).
  *
  * @param line      the number of the line in the source, from 1
  * @param directive the line, with no space at its start and at its end
  */
final case class RemoteInclude(line: Int, directive: String) derives CanEqual

/** Scans of a PlantUML source text, line by line, with no parser.
  *
  * The app does not read a PlantUML source into a graph (M.17). Thus these scans are the only reads of the text:
  * the detection of the language, the title, the kind, and the includes that the renderer blocks. They must be fast,
  * because the app calls them on each keystroke and for each library card.
  *
  * `private[backends]`, as `MermaidSourceScan`: `DiagramFormat` and `SourceTitle` use it through the `backends`
  * package.
  */
private[backends] object PlantUmlSourceScan:

  /** A `@start` line: `@startuml`, `@startmindmap`, `@startgantt`. The word after `@start` is the kind. */
  private val StartLine = """(?i)@start([a-z]+)(?:\s.*|\(.*)?""".r

  /** A line of the preprocessor that reads a file: each kind of include, and `!import`. */
  private val IncludeLine = """(?i)!(include|include_many|include_once|includeurl|includesub|includedef|import)\s+(.*)""".r

  /** A `!theme` line that reads the theme from a folder or from a URL. */
  private val ThemeFromLine = """(?i)!theme\s+\S+\s+from\s+(.*)""".r

  /** A URL: a scheme with `//`, or `//` alone (a URL with no scheme). */
  private val Url = """(?i)([a-z][a-z0-9+.-]*:)?//.*""".r

  /** A `title` line with its text. */
  private val TitleLine = """(?i)title\s+(.+)""".r

  /** The kind of the diagram: the word of its `@start` line, in lower case. `None` when the text has no `@start`
    * line in front of its content.
    *
    * Blank lines and comments can come before the `@start` line: a line comment starts with `'`, and a block comment
    * goes from `/'` to `'/`. PlantUML ignores each other line before `@start`, but here such a line is evidence of
    * nothing. Thus a text with prose before its `@start` line declares no language. The extension of its file can
    * still tell the language (`DiagramFormat.ofFile`).
    */
  def startKind(text: String): Option[String] =
    contentLines(text).nextOption().collect { case (_, StartLine(kind)) => kind.toLowerCase }

  /** True when the text declares a PlantUML diagram (see [[startKind]]). */
  def looksLikePlantUml(text: String): Boolean = startKind(text).isDefined

  /** The kind of the diagram, for the badge of a library card: the word of the `@start` line, for example `mindmap`.
    * `None` for `@startuml`, because one `@startuml` holds many kinds of diagram (sequence, class, use case...), and
    * only the engine knows which.
    */
  def diagramKind(text: String): Option[String] =
    startKind(text).filter(_ != "uml")

  /** The title of the diagram: the text of the first `title` line outside each `{ }` block. A class body can have
    * a member with the name `title`, so a line in a block is not a title. A `title` block over many lines
    * (`title` ... `end title`) gives no title.
    */
  def diagramTitle(text: String): Option[String] =
    var depth = 0
    contentLines(text)
      .map: (_, line) =>
        val title = if depth == 0 then Some(line).collect { case TitleLine(t) => t.trim } else None
        depth = math.max(0, depth + line.count(_ == '{') - line.count(_ == '}'))
        title
      .collectFirst { case Some(t) if t.nonEmpty => t }

  /** Each include of the text that names a URL, in the order of the text.
    *
    * An include names a URL when its argument starts with a scheme and `//` (`https://`, `ftp://`, `file://`), or
    * with `//`. `!includeurl` always names a URL. `!theme ... from <url>` reads the theme from a URL. A library
    * include (`<C4/C4_Context>`) and a local file are not remote. The scan sees the text only: an include that takes
    * its URL from a variable (`!include $base`) is not in the result. The engine refuses such an include itself,
    * because it has no route to the network (see `PlantUmlRendererSpec`).
    */
  def remoteIncludes(text: String): List[RemoteInclude] =
    val remote = contentLines(text).collect:
      case (n, line @ IncludeLine(kind, argument)) if kind.equalsIgnoreCase("includeurl") || isUrl(argument) =>
        RemoteInclude(n, line)
      case (n, line @ ThemeFromLine(place)) if isUrl(place) =>
        RemoteInclude(n, line)
    remote.toList

  private def isUrl(argument: String): Boolean =
    Url.matches(argument.trim.stripPrefix("\"").stripPrefix("<"))

  /** Each line that is not blank and not a comment, with its number from 1, with no space at its start and at its
    * end. An iterator, so that a scan that needs the first line only does not read the whole text.
    */
  private def contentLines(text: String): Iterator[(Int, String)] =
    var inBlockComment = false
    text.linesIterator.zipWithIndex
      .flatMap: (raw, index) =>
        val line = raw.trim
        if inBlockComment then
          if line.contains("'/") then inBlockComment = false
          None
        else if line.startsWith("/'") then
          inBlockComment = !line.drop(2).contains("'/")
          None
        else if line.isEmpty || line.startsWith("'") then None
        else Some(index + 1 -> line)
