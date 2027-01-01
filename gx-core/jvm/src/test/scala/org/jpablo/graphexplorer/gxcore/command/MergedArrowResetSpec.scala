package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.gxcore.patch.DotPatches
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.*
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** A reset of an arrow that more than one statement writes: an arrow of a strict graph, or an arrow with a `key`.
  *
  * Graphviz gives the `edge [...]` values to an arrow only when it makes the arrow. Thus a reset goes back to the values of
  * the statements before the first statement of the arrow (ADR 0007). A later `edge [...]` statement gives nothing.
  *
  * The oracle of the generated tests is a second text, as in `DefaultResetSpec`: the same text with no own value in each
  * statement of the arrow.
  */
class MergedArrowResetSpec extends ScalaCheckSuite:
  import MergedArrowResetSpec.*

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(300)

  private def parse(text: String): ViewerGraph = DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private def run(graph: ViewerGraph, command: SourceCommand): ViewerGraph =
    SourceCommands.run(graph, command).fold(e => fail(e.message), _.updatedGraph.getOrElse(fail("expected a graph")))

  private def patched(text: String, after: ViewerGraph): String =
    DotPatches.plan(text, parse(text), after, DiagramText.parse).fold(f => fail(s"no patch: ${f.message}\n$text"), _.text)

  private def edited(text: String, command: SourceCommand): String = patched(text, run(parse(text), command))

  private def only(text: String): ElementId =
    val arrows = parse(text).arrows
    assertEquals(arrows.size, 1, text)
    arrows.keys.head

  private def reset(text: String, key: String): SourceCommand = SourceCommand.RemoveAttribute(Set(only(text)), key)
  private def set(text: String, key: String, value: String): SourceCommand =
    SourceCommand.SetAttribute(Set(only(text)), key, value)
  private def resetAll(text: String): SourceCommand = SourceCommand.ResetAttributes(Set(only(text)))

  // ------------------------------------------------------------- small texts

  /** Two statements of one arrow, with a different `edge [...]` statement before each of them. */
  private def strict(first: String, second: String) =
    s"strict digraph { edge [color=red]; a -> b$first; edge [color=green]; a -> b$second; }"

  test("a reset gives the value of the statement before the first statement of the arrow"):
    val text = strict(" [color=blue]", "")
    assertNoDiff(edited(text, reset(text, "color")), strict("", ""))
    assertEquals(look(parse(strict("", ""))), Map("color" -> "red"))

  test("a reset removes the value from each statement of the arrow"):
    val text = strict(" [color=blue]", " [color=pink, style=dashed]")
    assertNoDiff(edited(text, reset(text, "color")), strict("", " [style=dashed]"))
    assertNoDiff(edited(text, resetAll(text)), strict("", ""))

  test("a reset removes a value that only the later statement has"):
    val text = strict("", " [color=blue]")
    assertNoDiff(edited(text, reset(text, "color")), strict("", ""))

  test("the value of a later edge [...] statement is an own value of the arrow"):
    val text = strict("", "")
    assertNoDiff(edited(text, set(text, "color", "green")), strict("", " [color=green]"))

  test("a new value that is equal to the value of the first edge [...] statement removes the own values"):
    val text = strict(" [color=blue]", " [color=pink]")
    assertNoDiff(edited(text, set(text, "color", "red")), strict("", ""))

  test("a reset with no edge [...] statement before the first statement of the arrow removes the value"):
    def source(own: String) = s"strict digraph { a -> b; edge [color=green]; a -> b$own; }"
    assertNoDiff(edited(source(" [color=blue]"), reset(source(" [color=blue]"), "color")), source(""))
    assertEquals(look(parse(source(""))), Map.empty)

  test("a reset of an arrow with a key"):
    def source(first: String, second: String) =
      s"digraph { edge [color=red]; a -> b [key=x$first]; edge [color=green]; a -> b [key=x$second]; }"
    val text = source(", color=blue", ", color=pink")
    assertNoDiff(edited(text, reset(text, "color")), source("", ""))

  test("a reset of a port: a port in the end of each statement counts, also with the ends in the other order"):
    def source(second: String) = s"strict graph { edge [tailport=e]; a -- b [tailport=n]; edge [tailport=w]; $second; }"
    val plain = source("b -- a")
    assertNoDiff(edited(plain, reset(plain, "tailport")), plain.replace(" [tailport=n]", ""))
    // `a:s` is the tail of the arrow, and it wins over the base. Thus the list gets the port of the base.
    val port  = source("b -- a:s")
    val after = edited(port, reset(port, "tailport"))
    assertEquals(look(parse(after)).get("tailport"), Some("e"), after)

  // `a:s` wins over the base, and `b` has no port. Thus the two arrows need different lists, and a node list has one.
  test("a reset of the ports of a node list with a port has no patch, and the print of the whole text has the base"):
    val text  = "digraph { edge [tailport=e]; a:s, b -> c [tailport=n]; }"
    val ids   = parse(text).arrows.keySet.map(id => id: ElementId)
    val after = run(parse(text), SourceCommand.RemoveAttribute(ids, "tailport"))
    assertEquals(DotPatches.plan(text, parse(text), after, DiagramText.parse).left.map(_.code).swap.toOption, Some("shared-statement"))
    val out = DiagramText.render(after)
    assertEquals(parse(out).arrows.values.map(_.drawnSourcePort).toVector, Vector(Some("e"), Some("e")), out)

  // ------------------------------------------------- the name of the arrow

  // `key` is the name of an arrow and not a value of its look. Without it, two arrows can become one.
  test("a reset of all the values keeps the key, because it is the name of the arrow"):
    def source(own: String) = s"strict graph { a -- b; b -- a [key=x$own]; }"
    val text  = source(", color=red")
    val named = parse(text).arrows.values.find(_.attributes.get(AttributeId("key")).isDefined).get.id
    assertNoDiff(edited(text, SourceCommand.ResetAttributes(Set(named))), source(""))

  // --------------------------------------------------------- generated texts

  private def checkEdit(source: Source, command: SourceCommand, expected: Map[String, String]): Unit =
    val text  = source.text
    val after = run(parse(text), command)
    assertEquals(look(after), expected, s"$command\n$text")
    val out = patched(text, after)
    assertEquals(look(parse(out)), expected, s"the load of the patch: $command\n$text\n$out")
    for d <- source.defaults.map(listOf("edge", _)) if d.nonEmpty do assert(out.contains(d), s"$d\n$text\n$out")

  property("a reset of one value gives the text with no own value in each statement"):
    forAllNoShrink(genSource, Gen.oneOf(keys)): (source, key) =>
      checkEdit(source, reset(source.text, key), look(parse(source.without(key).text)))

  property("a new value is the value of the arrow, also when a statement has the same value"):
    forAllNoShrink(genSource, Gen.oneOf(keys.filterNot(_ == "style"))): (source, key) =>
      forAllNoShrink(Gen.oneOf(valuesOf(key).filter(_.nonEmpty))): value =>
        checkEdit(source, set(source.text, key, value), look(parse(source.without(key).withOwn(key, value).text)))

  property("a reset of all the values keeps the ports"):
    forAllNoShrink(genSource): source =>
      val bare = keys.filterNot(_.endsWith("port")).foldLeft(source)(_.withNoOwn(_))
      checkEdit(source, resetAll(source.text), look(parse(bare.text)))
end MergedArrowResetSpec

private object MergedArrowResetSpec:

  type Values = Map[String, String]

  /** The values that a drawing of the only arrow uses, with its drawn ports. */
  def look(graph: ViewerGraph): Values =
    graph.elements.combineStyleAttributes.arrows.values.head match
      case arrow =>
        val own = arrow.attributes.values.iterator.map((k, v) => k.value -> v.toString)
          .filterNot((k, _) => k.startsWith("_") || k == "name" || k == "key" || k.endsWith("port")).toMap
        val ports = Map("tailport" -> arrow.drawnSourcePort, "headport" -> arrow.drawnTargetPort)
        own ++ ports.collect { case (k, Some(p)) if p.nonEmpty => k -> p }

  def listOf(head: String, values: Values): String =
    if values.isEmpty then "" else values.toVector.sorted.map((k, v) => s"$k=\"$v\"").mkString(s"$head [", ", ", "]")

  /** One statement of the arrow. `opposite` writes `b -- a`. The ports are in the ends of the statement. */
  final case class Write(own: Values, tail: Option[String], head: Option[String], opposite: Boolean)

  enum Kind derives CanEqual:
    case Strict, StrictUndirected, Keyed

  /** A text with one arrow from `a` to `b`. The third statement is in a subgraph. */
  final case class Source(kind: Kind, defaults: Vector[Values], writes: Vector[Write]):
    def withNoOwn(key: String): Source = copy(writes = writes.map(w => w.copy(own = w.own - key)))

    /** The text with no own value of `key`, and with no port in the ends when `key` is a port. */
    def without(key: String): Source =
      val bare = withNoOwn(key)
      key match
        case "tailport" => bare.copy(writes = bare.writes.map(_.copy(tail = None)))
        case "headport" => bare.copy(writes = bare.writes.map(_.copy(head = None)))
        case _          => bare

    def withOwn(key: String, value: String): Source =
      copy(writes = writes.updated(0, writes(0).copy(own = writes(0).own + (key -> value))))

    def text: String =
      val op = if kind == Kind.StrictUndirected then "--" else "->"
      def statement(i: Int): String =
        val w    = writes(i)
        val tail = "a" + w.tail.fold("")(":" + _)
        val head = "b" + w.head.fold("")(":" + _)
        val ends = if w.opposite && kind == Kind.StrictUndirected && i > 0 then s"$head $op $tail" else s"$tail $op $head"
        listOf(ends, if kind == Kind.Keyed then w.own + ("key" -> "x") else w.own) match
          case "" => ends
          case s  => s
      def default(i: Int): String = listOf("edge", defaults(i)) + ";"
      val head = kind match
        case Kind.Strict           => "strict digraph"
        case Kind.StrictUndirected => "strict graph"
        case Kind.Keyed            => "digraph"
      s"""$head {
         |  a; b;
         |  ${default(0).stripPrefix(";")}
         |  ${statement(0)};
         |  ${default(1).stripPrefix(";")}
         |  ${statement(1)};
         |  subgraph s {
         |    ${default(2).stripPrefix(";")}
         |    ${statement(2)};
         |  }
         |}""".stripMargin

  val keys: Vector[String] = Vector("color", "style", "arrowhead", "penwidth", "tailport", "headport")

  /** The values of `key`. The empty value stops a default. */
  def valuesOf(key: String): Vector[String] = key match
    case "color"                 => Vector("red", "blue", "green", "")
    case "style"                 => Vector("dashed", "bold", "solid", "dashed,bold", "")
    case "penwidth"              => Vector("1", "2", "")
    case "arrowhead"             => Vector("dot", "vee")
    case "tailport" | "headport" => Vector("n", "e", "s")

  private val genValues: Gen[Values] =
    for
      n      <- Gen.choose(0, 3)
      names  <- Gen.pick(n, keys)
      values <- Gen.sequence[List[(String, String)], (String, String)](names.map(k => Gen.oneOf(valuesOf(k)).map(k -> _)))
    yield values.toMap

  private val genPort: Gen[Option[String]] = Gen.frequency(3 -> Gen.const(None), 1 -> Gen.oneOf("n", "w").map(Some(_)))

  private val genWrite: Gen[Write] =
    for
      own      <- genValues
      tail     <- genPort
      head     <- genPort
      opposite <- Gen.oneOf(true, false)
    yield Write(own, tail, head, opposite)

  val genSource: Gen[Source] =
    for
      kind     <- Gen.oneOf(Kind.values.toSeq)
      defaults <- Gen.listOfN(3, genValues)
      writes   <- Gen.listOfN(3, genWrite)
    yield Source(kind, defaults.toVector, writes.toVector)
end MergedArrowResetSpec
