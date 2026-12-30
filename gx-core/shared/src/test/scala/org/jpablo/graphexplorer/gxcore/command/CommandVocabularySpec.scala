package org.jpablo.graphexplorer.gxcore.command

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabels
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.models.{ArrowId, AttrStatus, GroupId, NodeId}

/** The vocabulary as an interface: names, references, and the wire form.
  *
  * D7.1's finding is that the six `Ops` modules already are the vocabulary and
  * what they lack is *addressability*. These are the tests for the addressing —
  * the interpreter's behaviour is tested separately, against a real graph.
  */
class CommandVocabularySpec extends FunSuite:

  // ------------------------------------------------------------ references

  test("a reference renders and parses back to the same id"):
    val ids = Vector(NodeId("a"), ArrowId("a->b"), GroupId("cluster_1"))
    for id <- ids do
      assertEquals(ElementRef.parse(ElementRef.render(id)), Right(id))

  test("the wire spelling is the one the model already uses"):
    // Not a new scheme: this string is what `toSvg` has produced for years, so
    // a reference read off the DOM, out of a command, or out of an audit log is
    // the same text.
    assertEquals(ElementRef.render(NodeId("a")), "node:a")
    assertEquals(ElementRef.render(ArrowId("e1")), "arrow:e1")
    assertEquals(ElementRef.render(GroupId("g1")), "group:g1")

  test("an id containing a colon survives, because only the FIRST is a separator"):
    // Graphviz ports are spelled `node:port`, so this is not a hypothetical.
    val id = NodeId("record:port")
    assertEquals(ElementRef.parse(ElementRef.render(id)), Right(id))

  test("a bad reference says what is wrong and what was expected"):
    val cases = Vector("banana:x", "a", "node:")
    for text <- cases do
      ElementRef.parse(text) match
        case Left(message) =>
          assert(message.contains(text), s"the message should quote the input: $message")
        case Right(id) => fail(s"'$text' should not have parsed, got $id")

    // A wrong KIND names the kinds that exist, rather than only rejecting.
    assert(ElementRef.parse("banana:x").left.exists(_.contains("node")))

  test("parsing many reports every bad one, not just the first"):
    val result = ElementRef.parseAll(Vector("node:a", "banana:b", "node:c", "melon:d"))
    val message = result.left.getOrElse(fail("should have failed"))
    assert(message.contains("banana"), message)
    // The failure an agent issuing a batch actually cares about: it should not
    // have to fix one reference, resend, and learn about the next.
    assert(message.contains("melon"), message)

  // ----------------------------------------------------------------- names

  test("every command has a name, and every name is distinct"):
    // A refusal names the command (`CommandError`), so two commands with one
    // name would give one message for two different refusals.
    val names = CommandVocabularySpec.EveryCommand.map(_.name)
    assertEquals(names.distinct.size, names.size, s"duplicate command names: $names")

  test("names are kebab-case, because they are typed and not written in Scala"):
    for name <- CommandVocabularySpec.EveryCommand.map(_.name) do
      assert(
        name.forall(c => c.isLower || c == '-'),
        s"'$name' should be lower-kebab-case"
      )

  // ----------------------------------------------------------------- tiers

  test("the source tier is headless, the live view tier is not"):
    // D7.2's whole point: the split is about what an operation is ABOUT, and
    // that is what decides whether it needs a window.
    assert(Tier.Source.headless)
    assert(Tier.Metadata.headless)
    assert(!Tier.LiveView.headless)
    assertEquals(SourceCommand.tier, Tier.Source)

  test("queries are distinguished from mutations"):
    assert(SourceCommand.ListNodes.isQuery)
    assert(SourceCommand.GetAttributes(Set(NodeId("a"))).isQuery)
    assert(!SourceCommand.Ungroup(Set(GroupId("g"))).isQuery)

  // ------------------------------------------- attribute edits at a focus (D1)

  test("each attribute edit at a focus is a mutation, with its own name"):
    val names = Vector(
      SourceCommand.ChangeAttributes(Set(NodeId("a")), Vector(AttributeChange.Put("color", "red"))) -> "change-attributes",
      SourceCommand.SetDiagramAttribute("rankdir", "LR")                     -> "set-diagram-attribute",
      SourceCommand.RemoveDiagramAttribute("rankdir")                        -> "remove-diagram-attribute",
      SourceCommand.SetCellAttribute(NodeId("t"), List(0, 1), "bgcolor", "red") -> "set-cell-attribute",
      SourceCommand.RemoveCellAttribute(NodeId("t"), List(0, 1), "bgcolor")  -> "remove-cell-attribute"
    )
    for (command, name) <- names do
      assertEquals(command.name, name)
      assert(!command.isQuery, s"$name is a mutation")

  test("a value of a command gives back the value of the model, also an HTML-like label"):
    // The label dialogs write an HTML-like label as `AttrEq(markup, html = true)`. A command that kept only the
    // text would print the label as a quoted string.
    val values = Vector(AttrValue("red"), AttrValue(AttrEq("<b>T</b>", html = true)))
    for value <- values do
      assertEquals(AttributeChange.put("label", value).status, AttrStatus.Single(value))
    assertEquals(AttributeChange.put("label", values(1)), AttributeChange.Put("label", "<b>T</b>", html = true))
    assertEquals(AttributeChange.Remove("label").status, AttrStatus.Missing)

  test("a diagram value and an element value read the html flag in the same way"):
    assertEquals(AttributeChange.attrValue("label", "<b>T</b>", html = true), AttrValue(AttrEq("<b>T</b>", html = true)))
    // `html = false` says that the label is a string. A bare text says that the form is not known.
    assertEquals(AttributeChange.attrValue("label", "<b>T</b>", html = false), AttrValue(AttrEq("<b>T</b>", html = false)))
    assertEquals(AttributeChange.attrValue("label", "T", html = false), AttrValue("T"))
    // Only a label has a form.
    assertEquals(AttributeChange.attrValue("tooltip", "<b>T</b>", html = false), AttrValue("<b>T</b>"))

  test("a label with a known form goes through a command with its form"):
    for
      key  <- Vector("label", "xlabel", "headlabel", "taillabel")
      text <- Vector("<b>T</b>", "Map<b> k", "hello")
      html <- Vector(true, false)
    do
      val value  = HtmlLabels.labelValue(text, html)
      val change = AttributeChange.put(key, value)
      assertEquals(change, AttributeChange.Put(key, text, html))
      assertEquals(change.status, AttrStatus.Single(value))

  test("a typed label has no known form, and a command gives it the form of its content"):
    assertEquals(AttributeChange.put("label", AttrValue("<b>T</b>")), AttributeChange.Put("label", "<b>T</b>", html = true))
    assertEquals(AttributeChange.put("label", AttrValue("T")), AttributeChange.Put("label", "T", html = false))
    assertEquals(AttributeChange.put("tooltip", AttrValue("<b>T</b>")), AttributeChange.Put("tooltip", "<b>T</b>", html = false))

object CommandVocabularySpec:
  /** One value of each source command. */
  val EveryCommand: Vector[SourceCommand] = Vector(
    SourceCommand.SetAttribute(Set(NodeId("a")), "color", "red"),
    SourceCommand.RemoveAttribute(Set(NodeId("a")), "color"),
    SourceCommand.ChangeAttributes(Set(NodeId("a")), Vector(AttributeChange.Put("color", "red"))),
    SourceCommand.SetDiagramAttribute("rankdir", "LR"),
    SourceCommand.RemoveDiagramAttribute("rankdir"),
    SourceCommand.SetCellAttribute(NodeId("t"), List(0, 1), "bgcolor", "red"),
    SourceCommand.RemoveCellAttribute(NodeId("t"), List(0, 1), "bgcolor"),
    SourceCommand.ResetAttributes(Set(NodeId("a"))),
    SourceCommand.Group(Set(NodeId("a")), "g"),
    SourceCommand.Ungroup(Set(GroupId("g"))),
    SourceCommand.CombineIntoRecord(Set(NodeId("a"))),
    SourceCommand.SplitRecord(NodeId("a")),
    SourceCommand.TransposeRecord(NodeId("a")),
    SourceCommand.CombineIntoTable(Vector(NodeId("a"), NodeId("b")), vertical = true),
    SourceCommand.SplitTable(NodeId("a")),
    SourceCommand.ListNodes,
    SourceCommand.ListArrows,
    SourceCommand.ListGroups,
    SourceCommand.GetAttributes(Set(NodeId("a")))
  )
