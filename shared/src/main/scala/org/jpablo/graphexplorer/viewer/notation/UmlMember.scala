package org.jpablo.graphexplorer.viewer.notation

import scala.collection.immutable.VectorMap

/** The text of a member of a class: its visibility, and the split of a method into a name, the parameters and the
  * rest. Mermaid, PlantUML and the rows of a lowered label use these rules.
  */
object UmlMember:

  /** The visibility of a member, and its symbol in UML text. */
  val visibilities: Seq[(String, String)] =
    Seq("public" -> "+", "private" -> "-", "protected" -> "#", "package" -> "~")

  def symbolOf(visibility: String): String =
    visibilities.collectFirst { case (`visibility`, s) => s }.getOrElse("")

  def visibilityOf(symbol: Char): Option[String] =
    visibilities.collectFirst { case (v, s) if s == symbol.toString => v }

  /** The parts of the text of a method.
    *
    * @param visibility the visibility symbol, or empty
    * @param rest       the text after the closing parenthesis, not trimmed
    */
  final case class MethodText(visibility: String, name: String, params: String, separator: String, rest: String)
      derives CanEqual

  // The rule of Mermaid 11.12 (`ClassMember.parseMember`). The name is greedy: it goes up to the last `(` that has a
  // `)` after it.
  private val MethodRegex = raw"^([#+~-])?(.+)\((.*)\)([\s$$*])?(.*)$$".r

  /** The parts of `text` as a method, or None when `text` is not a method. */
  def splitMethod(text: String): Option[MethodText] =
    text match
      case MethodRegex(vis, name, params, sep, rest) =>
        Some(MethodText(Option(vis).getOrElse(""), name, params, Option(sep).getOrElse(""), Option(rest).getOrElse("")))
      case _ => None

  /** Mermaid and PlantUML read a member as a method when it has a `)` after its first character. */
  def isMethod(text: String): Boolean = text.indexOf(')') > 0

  /** The return type in the rest of a method text: the text with no spaces at the ends, and with no `:` in front. */
  def returnTypeOf(rest: String): String =
    val t = rest.trim
    if t.startsWith(":") then t.drop(1).trim else t

  private def text(attrs: VectorMap[String, Value], name: String): String =
    attrs.get(name).map(_.text).getOrElse("")

  private def fonts(attrs: VectorMap[String, Value]): (Boolean, Boolean) =
    val c = text(attrs, "classifier")
    (c == "static", c == "abstract")

  private def common(vis: Option[String], underline: Boolean, italic: Boolean): VectorMap[String, Value] =
    VectorMap.from(
      vis.map(v => "visibility" -> Value.Text(v)) ++
        Option.when(underline)("classifier" -> Value.Text("static")) ++
        Option.when(italic && !underline)("classifier" -> Value.Text("abstract"))
    )

  /** The row of an attribute: `+text`. A static member is underlined, and an abstract member is italic (UML). */
  val attributeRow: RowFormat = new RowFormat:
    def print(attrs: VectorMap[String, Value]): Row =
      val (u, i) = fonts(attrs)
      Row(symbolOf(text(attrs, "visibility")) + text(attrs, "text"), u, i)

    def parse(row: Row): Option[VectorMap[String, Value]] =
      val vis  = row.text.headOption.flatMap(visibilityOf)
      val body = if vis.isDefined then row.text.drop(1) else row.text
      Some(common(vis, row.underline, row.italic) + ("text" -> Value.Text(body)))

  /** The row of a method: `+name(params) : returnType`, the UML form. */
  val methodRow: RowFormat = new RowFormat:
    def print(attrs: VectorMap[String, Value]): Row =
      val (u, i) = fonts(attrs)
      val ret    = attrs.get("returnType").map(r => s" : ${r.text}").getOrElse("")
      Row(s"${symbolOf(text(attrs, "visibility"))}${text(attrs, "name")}(${text(attrs, "params")})$ret", u, i)

    def parse(row: Row): Option[VectorMap[String, Value]] =
      splitMethod(row.text).map: m =>
        val vis = m.visibility.headOption.flatMap(visibilityOf)
        val ret = returnTypeOf(m.separator + m.rest)
        common(vis, row.underline, row.italic) ++
          VectorMap("name" -> Value.Text(m.name), "params" -> Value.Text(m.params)) ++
          Option.when(ret.nonEmpty)("returnType" -> Value.Text(ret))
