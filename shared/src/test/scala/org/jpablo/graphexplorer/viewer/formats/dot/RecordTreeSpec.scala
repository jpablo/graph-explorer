package org.jpablo.graphexplorer.viewer.formats.dot

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.formats.dot.RecordTree.{Group, Leaf}
import org.scalacheck.Gen
import org.scalacheck.Prop.{forAll, forAllNoShrink}

class RecordTreeSpec extends ScalaCheckSuite:

  // All fields before the first test(): registering a test captures `this`,
  // and -Wsafe-init requires it fully initialized by then.

  val abTree = Group(None, Vector(Leaf(None, "a"), Leaf(None, "b")))

  private val genPort: Gen[Option[String]] =
    Gen.option(Gen.identifier.map(_.take(8)))

  // The text that a person types in the cell dialog. A person can type a
  // backslash, a quote and a tab too, so the generator makes them.
  private val genDisplayText: Gen[String] =
    Gen.listOf(
      Gen.frequency(
        8 -> Gen.alphaNumChar,
        2 -> Gen.oneOf('{', '}', '|', '<', '>', '.', ',', '-', '(', ')'),
        2 -> Gen.const(' '),
        2 -> Gen.const('\\'),
        1 -> Gen.const('"'),
        1 -> Gen.oneOf('\n', '\r', '\t')
      )
    ).map(_.mkString)

  private val genCanonicalLeaf: Gen[RecordTree] =
    for
      p <- genPort
      t <- genDisplayText
    yield Leaf(p, RecordTree.storedText(t))

  private def genTree(depth: Int): Gen[RecordTree] =
    if depth <= 0 then genCanonicalLeaf
    else
      Gen.frequency(
        3 -> genCanonicalLeaf,
        1 -> (for
          p  <- genPort
          n  <- Gen.choose(1, 3)
          cs <- Gen.listOfN(n, genTree(depth - 1))
        yield Group(p, cs.toVector))
      )

  private val genRoot: Gen[Group] =
    for
      n  <- Gen.choose(1, 4)
      cs <- Gen.listOfN(n, genTree(2))
    yield Group(None, cs.toVector)

  private val genAnyLabel: Gen[String] =
    Gen.listOf(
      Gen.frequency(
        6 -> Gen.alphaNumChar,
        3 -> Gen.oneOf('{', '}', '|', '<', '>', '\\', ' '),
        1 -> Gen.oneOf('\n', '\t')
      )
    ).map(_.mkString)

  // A label that a DOT source can give. The DOT reader turns `\"` into `"`, and
  // a backslash at the end escapes the closing quote. Thus the generator makes
  // a backslash only as a part of a pair, and no pair has a quote. A source
  // can have real line breaks and tabs in a label.
  private val genDotLabel: Gen[String] =
    val single = Gen.frequency(
      6 -> Gen.alphaNumChar,
      3 -> Gen.oneOf('{', '}', '|', '<', '>', ' '),
      1 -> Gen.const('"'),
      1 -> Gen.oneOf('\n', '\r', '\t')
    )
    val escaped = Gen.oneOf('{', '}', '|', '<', '>', ' ', '\\', 'n', 'l', 'r', 'N', 'G', 'x', '\t')
    Gen.listOf(Gen.frequency(3 -> single.map(_.toString), 1 -> escaped.map(c => s"\\$c"))).map(_.mkString)

  // The text that a person types or pastes in the dialog of the whole label, or
  // in the dialog of one cell. It has many backslashes and quotes.
  private val genTypedLabel: Gen[String] =
    Gen.listOf(
      Gen.frequency(
        6 -> Gen.alphaNumChar,
        2 -> Gen.oneOf('{', '}', '|', '<', '>', ' '),
        3 -> Gen.const('\\'),
        2 -> Gen.const('"'),
        2 -> Gen.oneOf('\n', '\r', '\t', '\u0001')
      )
    ).map(_.mkString)

  // ── parse ────────────────────────────────────────────────────────────────

  test("parse: ports, fields, outer braces"):
    val root = RecordTree.parse("{<f0> a2 | <f1> c | <f2> d}")
    assertEquals(
      root,
      Group(
        None,
        Vector(
          Group(None, Vector(Leaf(Some("f0"), "a2"), Leaf(Some("f1"), "c"), Leaf(Some("f2"), "d")))
        )
      )
    )

  test("parse: pipes without spaces still separate fields (old parser bug)"):
    val root = RecordTree.parse("{<f0> a|<f1> b}")
    assertEquals(RecordTree.leaves(root).map(_.text), Vector("a", "b"))

  test("parse: escaped pipe stays inside one field"):
    val root = RecordTree.parse("a\\|b")
    assertEquals(root, Group(None, Vector(Leaf(None, "a\\|b"))))

  test("parse: empty fields are preserved positionally"):
    val root = RecordTree.parse("a||b")
    assertEquals(RecordTree.leaves(root).map(_.text), Vector("a", "", "b"))

  test("parse: nested group flips one level down"):
    val root = RecordTree.parse("a | {b | c}")
    assertEquals(
      root,
      Group(None, Vector(Leaf(None, "a"), Group(None, Vector(Leaf(None, "b"), Leaf(None, "c")))))
    )

  test("parse: a group can carry a port"):
    val root = RecordTree.parse("<g>{a | b}")
    assertEquals(root, Group(None, Vector(Group(Some("g"), Vector(Leaf(None, "a"), Leaf(None, "b"))))))

  // ── serialize ────────────────────────────────────────────────────────────

  test("serialize: canonical form is stable on canonical input"):
    val label = "{<f0> Node A | <f1> Node B}"
    assertEquals(RecordTree.serialize(RecordTree.parse(label)), label)

  test("serialize: port with empty text has no trailing space"):
    assertEquals(RecordTree.serialize(Group(None, Vector(Leaf(Some("p"), ""), Leaf(None, "x")))), "<p> | x")

  // ── structural edits ─────────────────────────────────────────────────────

  test("insertSibling after"):
    val (r, p) = RecordTree.insertSibling(abTree, List(0), after = true)
    assertEquals(r, Group(None, Vector(Leaf(None, "a"), Leaf(None, ""), Leaf(None, "b"))))
    assertEquals(p, List(1))

  test("insertSibling before"):
    val (r, p) = RecordTree.insertSibling(abTree, List(1), after = false)
    assertEquals(r, Group(None, Vector(Leaf(None, "a"), Leaf(None, ""), Leaf(None, "b"))))
    assertEquals(p, List(1))

  test("insertSibling: stale path is a no-op"):
    val (r, p) = RecordTree.insertSibling(abTree, List(7), after = true)
    assertEquals(r, abTree)
    assertEquals(p, List(7))

  test("splitCell keeps the port on the inner leaf"):
    val root   = Group(None, Vector(Leaf(Some("p"), "a")))
    val (r, p) = RecordTree.splitCell(root, List(0))
    assertEquals(r, Group(None, Vector(Group(None, Vector(Leaf(Some("p"), "a"), Leaf(None, ""))))))
    assertEquals(p, List(0, 1))

  test("splitCell on a group is a no-op (would flip its contents)"):
    val root = Group(None, Vector(Group(None, Vector(Leaf(None, "a"), Leaf(None, "b")))))
    assertEquals(RecordTree.splitCell(root, List(0))._1, root)

  test("removeCell: a group left with one leaf collapses to the leaf"):
    val root   = RecordTree.parse("a | {b | c}")
    val (r, p) = RecordTree.removeCell(root, List(1, 1))
    assertEquals(r, Group(None, Vector(Leaf(None, "a"), Leaf(None, "b"))))
    assertEquals(p, List(1))

  test("removeCell: a group left with one GROUP is kept (depth parity)"):
    val root = RecordTree.parse("{a | {b | c}}")
    val (r, _) = RecordTree.removeCell(root, List(0, 0))
    assertEquals(RecordTree.serialize(r), "{{b | c}}")

  test("removeCell: collapsing inherits the group's port when the leaf has none"):
    val root   = RecordTree.parse("<p>{x | y}")
    val (r, _) = RecordTree.removeCell(root, List(0, 1))
    assertEquals(r, Group(None, Vector(Leaf(Some("p"), "x"))))

  test("removeCell: emptied groups disappear recursively"):
    val root   = RecordTree.parse("{a} | b")
    val (r, p) = RecordTree.removeCell(root, List(0, 0))
    assertEquals(r, Group(None, Vector(Leaf(None, "b"))))
    assertEquals(p, List(0))

  test("removeCell: the last cell leaves one empty cell"):
    val root   = Group(None, Vector(Leaf(None, "a")))
    val (r, p) = RecordTree.removeCell(root, List(0))
    assertEquals(r, Group(None, Vector(Leaf(None, ""))))
    assertEquals(p, List(0))

  test("setPort sets (trimmed), and clears back"):
    val withPort = RecordTree.setPort(abTree, List(0), Some(" p0 "))
    assertEquals(withPort, Group(None, Vector(Leaf(Some("p0"), "a"), Leaf(None, "b"))))
    assertEquals(RecordTree.setPort(withPort, List(0), None), abTree)

  test("ports collects leaf and group ports"):
    val root = RecordTree.parse("<g>{<f0> a | b} | <f1> c")
    assertEquals(RecordTree.ports(root), Set("g", "f0", "f1"))

  test("setText escapes and canonicalizes"):
    val r = RecordTree.setText(abTree, List(0), "x | {y}  z")
    assertEquals(r, Group(None, Vector(Leaf(None, "x \\| \\{y\\} z"), Leaf(None, "b"))))

  // ── text helpers ─────────────────────────────────────────────────────────

  test("storedText: specials escaped, newlines become \\n, spaces collapse"):
    assertEquals(RecordTree.storedText("a|b"), "a\\|b")
    assertEquals(RecordTree.storedText("a\nb"), "a\\nb")
    assertEquals(RecordTree.storedText("  a   b  "), "a b")
    assertEquals(RecordTree.storedText("a\\lb"), "a\\lb")

  test("storedText: \\\" becomes a quote"):
    // The DOT printer writes a stored `\"` as `\\"`, and that quote closes the string.
    assertEquals(RecordTree.storedText("say \\\"hi\\\""), "say \"hi\"")
    assertEquals(RecordTree.storedText("say \"hi\""), "say \"hi\"")
    // `\\` is one pair. It does not escape the quote.
    assertEquals(RecordTree.storedText("a\\\\\""), "a\\\\\"")

  test("storedText: a backslash with no character to escape becomes \\\\"):
    // The same rule as storedLabel. The backslash stays visible, and the line
    // break after it stays a line break.
    assertEquals(RecordTree.storedText("a\\\nb"), "a\\\\\\nb")
    assertEquals(RecordTree.storedText("a\\\r\nb"), "a\\\\\\nb")
    assertEquals(RecordTree.storedText("a\\"), "a\\\\")
    // The two backslashes at the end are one pair, and they stay.
    assertEquals(RecordTree.storedText("a\\\\"), "a\\\\")

  test("storedText: a control character drops, and a backslash before it does not join the next character"):
    // If the backslash joins the next character, `n` becomes the line break `\n`.
    assertEquals(RecordTree.storedText("\\\tn"), "\\\\n")
    assertEquals(RecordTree.storedText("a\\\u0001b"), "a\\\\b")
    // A pair of backslashes is one escaped backslash. It does not escape the
    // control character after it, so only the control character goes.
    assertEquals(RecordTree.storedText("a\\\\\tb"), "a\\\\b")
    // A newline is not dropped: it becomes `\n`, as before.
    assertEquals(RecordTree.storedText("a\nb"), "a\\nb")

  /** A backslash that a person types before a record special. In the dialog,
    * as in a plain DOT label, a backslash escapes the next character. Thus
    * `\{` is a literal brace, the same as `{` alone.
    *
    * Before, storedText kept the typed backslash and added its own: `\{`
    * became `\\{`. The parser reads `\\` as one escaped backslash, and then
    * the bare `{` opened a group. Thus the cell became a group. A fuzzer found
    * it on 2026-11-09. `gx combine-record` uses storedText on plain labels,
    * so a node label `a\{b` broke the record in the same way.
    */
  test("storedText: a typed backslash before a special escapes it, and the cell stays one cell"):
    for special <- Vector('{', '}', '|', '<', '>') do
      assertEquals(RecordTree.storedText(s"\\$special"), s"\\$special", s"one backslash before $special")
      assertEquals(RecordTree.storedText(s"a\\${special}b"), s"a\\${special}b", s"one backslash before $special")
      // `\\` is one escaped backslash, so three backslashes are a literal
      // backslash and an escaped special.
      assertEquals(RecordTree.storedText(s"\\\\\\$special"), s"\\\\\\$special", s"three backslashes before $special")
      // Two backslashes are a literal backslash. Then the special is bare,
      // and storedText escapes it.
      assertEquals(RecordTree.storedText(s"\\\\$special"), s"\\\\\\$special", s"two backslashes before $special")

  test("storedText: a typed backslash before a space gives a plain space"):
    // The parser turns `\ ` into a plain space, and then trims and collapses
    // it. Thus `\ ` is not canonical, and storedText must not keep it.
    assertEquals(RecordTree.storedText("\\ a"), "a")
    assertEquals(RecordTree.storedText("a\\ b"), "a b")
    assertEquals(RecordTree.storedText("a \\ b"), "a b")
    assertEquals(RecordTree.storedText("a\\ "), "a")
    assertEquals(RecordTree.storedText("\\ \n"), "\\n")
    // `\\` is one escaped backslash, so the space after it is a plain space.
    assertEquals(RecordTree.storedText("\\\\ a"), "\\\\ a")

  test("storedText gives a cell that survives a round trip, for the inputs that the fuzzer found"):
    val inputs = Vector(
      "\\ \\", "\\ \n", "\\ \r", "\\ a", "\\<", "\\>", "\\{", "\\|", "\\}",
      "\\\\\\ \\", "\\\\\\ a", "\\\\\\<", "\\\\\\{", "\\\\\\|", "\\\\\\}",
      "\\\\\\\\\\ a", "\\\\\\\\\\{", "\\\\\\\\\\|", "\\\\\\\\\\}", "\\\\\\\\\\\\\\>",
      "say \\\"hi\\\"", "a\\\nb", "a\\"
    )
    for display <- inputs do
      val tree = Group(None, Vector(Leaf(None, RecordTree.storedText(display)), Leaf(None, "z")))
      assertEquals(RecordTree.parse(RecordTree.serialize(tree)), tree, s"not a round trip: ${display.replace("\n", "\\u000a")}")

  test("displayText: specials unescape, \\n becomes a newline, \\l stays"):
    assertEquals(RecordTree.displayText("a\\|b"), "a|b")
    assertEquals(RecordTree.displayText("a\\nb"), "a\nb")
    assertEquals(RecordTree.displayText("a\\lb"), "a\\lb")
    assertEquals(RecordTree.displayText("a\\\\b"), "a\\\\b")

  test("unescapeSpecials keeps \\n (plain labels use the same escape)"):
    assertEquals(RecordTree.unescapeSpecials("a\\nb"), "a\\nb")
    assertEquals(RecordTree.unescapeSpecials("a\\{b\\}"), "a{b}")

  // ── whole label ⇄ dialog text ────────────────────────────────────────────

  test("displayLabel: record syntax and each escape stay as they are"):
    for label <- Vector("<f0> a | {b | <p> c}", "\\{ \\} \\| \\< \\>", "a\\ \\ b", "\\N \\G", "a\\lb\\r", "say \"a\"") do
      assertEquals(RecordTree.displayLabel(label), label)

  test("displayLabel: \\n becomes a real line break, and \\\\ is one pair"):
    assertEquals(RecordTree.displayLabel("a\\nb"), "a\nb")
    assertEquals(RecordTree.displayLabel("a\\\\nb"), "a\\\\nb")
    assertEquals(RecordTree.displayLabel("a\\\\\\nb"), "a\\\\\nb")

  test("displayLabel: a control character of the source drops, with the backslash that escapes it"):
    assertEquals(RecordTree.displayLabel("{\n  a |\r\n\tb\n}"), "{  a |b}")
    assertEquals(RecordTree.displayLabel("a\\\tb"), "ab")
    // `\\` is one pair. It does not escape the control character.
    assertEquals(RecordTree.displayLabel("a\\\\\tb"), "a\\\\b")

  test("storedLabel: record syntax and each escape stay as they are"):
    for text <- Vector("<f0> a | {b | <p> c}", "\\{ \\} \\| \\< \\>", "a\\ \\ b", "\\N \\G", "a\\lb\\r", "a\\nb", "a\\\\b", "say \"a\"") do
      assertEquals(RecordTree.storedLabel(text), text)

  test("storedLabel: a line break becomes \\n, and another control character drops"):
    assertEquals(RecordTree.storedLabel("a\nb\r\nc\rd"), "a\\nb\\nc\\nd")
    assertEquals(RecordTree.storedLabel("a\tb\u0001c"), "abc")

  test("storedLabel: \\\" becomes a quote"):
    // The DOT printer writes a stored `\"` as `\\"`, and that quote closes the string.
    assertEquals(RecordTree.storedLabel("say \\\"a\\\""), "say \"a\"")
    // `\\` is one pair. It does not escape the quote.
    assertEquals(RecordTree.storedLabel("a\\\\\""), "a\\\\\"")

  test("storedLabel: a backslash with no character to escape becomes \\\\"):
    assertEquals(RecordTree.storedLabel("a\\"), "a\\\\")
    assertEquals(RecordTree.storedLabel("a\\\nb"), "a\\\\\\nb")
    assertEquals(RecordTree.storedLabel("a\\\r\nb"), "a\\\\\\nb")
    assertEquals(RecordTree.storedLabel("a\\\tb"), "a\\\\b")
    // The two backslashes at the end are one pair, and they stay.
    assertEquals(RecordTree.storedLabel("a\\\\"), "a\\\\")

  // ── navigation ───────────────────────────────────────────────────────────

  test("leafPaths in field order"):
    val root = RecordTree.parse("a | {b | c} | d")
    assertEquals(RecordTree.leafPaths(root), Vector(List(0), List(1, 0), List(1, 1), List(2)))

  test("nearestLeafPath clamps and descends to a leaf"):
    val root = RecordTree.parse("a | {b | c}")
    assertEquals(RecordTree.nearestLeafPath(root, List(5)), List(1, 0))
    assertEquals(RecordTree.nearestLeafPath(root, List(1, 9)), List(1, 1))
    assertEquals(RecordTree.nearestLeafPath(root, List(1)), List(1, 0))

  test("parentIsLR flips with depth"):
    assertEquals(RecordTree.parentIsLR(List(0), topLR = true), true)
    assertEquals(RecordTree.parentIsLR(List(0, 1), topLR = true), false)
    assertEquals(RecordTree.parentIsLR(List(0, 1, 2), topLR = true), true)

  // ── properties ───────────────────────────────────────────────────────────

  property("parse ∘ serialize = identity on canonical trees"):
    forAll(genRoot): root =>
      assertEquals(RecordTree.parse(RecordTree.serialize(root)), root)

  property("a cell that a person opens and saves with no change keeps its text"):
    // The dialog shows displayText, and a save gives storedText. A save with
    // no change must not change the label.
    forAll(genAnyLabel): label =>
      for leaf <- RecordTree.leaves(RecordTree.parse(label)) do
        assertEquals(RecordTree.storedText(RecordTree.displayText(leaf.text)), leaf.text)

  property("a typed cell text is safe in a DOT string"):
    // Each backslash starts a pair, and no pair has a quote (see the same
    // property of a whole label below).
    val pairs = """(?:[^\\]|\\[^"])*""".r
    forAll(genTypedLabel): text =>
      val stored = RecordTree.storedText(text)
      assert(!stored.exists(_ < ' '), s"a control character in the cell of [$text]")
      assert(pairs.matches(stored), s"an unpaired backslash, or an escaped quote, in [$stored]")

  property("a second read and write of a typed cell text changes nothing"):
    forAll(genTypedLabel): text =>
      val stored = RecordTree.storedText(text)
      assertEquals(RecordTree.storedText(RecordTree.displayText(stored)), stored)

  property("a typed cell text keeps each of its line breaks"):
    // A typed pair `\n` is a line break too. `\\` is one pair, and an `n` after it is a letter.
    forAll(genTypedLabel): text =>
      val typed  = text.replace("\r\n", "\n").replace('\r', '\n').replace("\\\\", "")
      val breaks = """\\n|\n""".r.findAllIn(typed).size
      assertEquals(RecordTree.displayText(RecordTree.storedText(text)).count(_ == '\n'), breaks)

  property("a label that a person opens and saves in the dialog keeps its fields, its ports and its texts"):
    // No shrink: a shorter String can have a backslash with no pair, and a DOT
    // source cannot give such a label.
    forAllNoShrink(genDotLabel): label =>
      val saved = RecordTree.storedLabel(RecordTree.displayLabel(label))
      assertEquals(RecordTree.parse(saved), RecordTree.parse(label))

  property("a typed label is safe in a DOT string"):
    // Each backslash of the label starts a pair, and no pair has a quote. Thus
    // the printer can escape each quote, and the string ends at its last quote.
    val pairs = """(?:[^\\]|\\[^"])*""".r
    forAll(genTypedLabel): text =>
      val stored = RecordTree.storedLabel(text)
      assert(!stored.exists(_ < ' '), s"a control character in the label of [$text]")
      assert(pairs.matches(stored), s"an unpaired backslash, or an escaped quote, in [$stored]")

  property("a second read and write of a typed label changes nothing"):
    forAll(genTypedLabel): text =>
      val stored = RecordTree.storedLabel(text)
      assertEquals(RecordTree.storedLabel(RecordTree.displayLabel(stored)), stored)

  property("serialize ∘ parse reaches a fixed point after one pass"):
    forAll(genAnyLabel): label =>
      val once = RecordTree.serialize(RecordTree.parse(label))
      assertEquals(RecordTree.serialize(RecordTree.parse(once)), once)

  /** An ESCAPED space, pinned for the same reason as the backslash case below:
    * so it is checked on every run rather than whenever a seed reaches it.
    *
    * `RecordLabel` unescapes `\ ` into a plain space, which can land beside a
    * space that was already there. Nothing re-collapsed the run, so `"a \ b"`
    * parsed to `"a  b"` and only a SECOND pass made it `"a b"` — the fixed
    * point took two passes. Seed fnhHBfBywyBmFFfParrwTOZw44DeS3tJVIL13egJZnO=
    * shrank it to `" \ !` on 2026-08-18.
    */
  test("an escaped space settles in ONE pass"):
    for label <- Vector("a \\ b", "\" \\ !", "x \\  y", "\\ leading", "trailing \\ ") do
      val once = RecordTree.serialize(RecordTree.parse(label))
      assertEquals(
        RecordTree.serialize(RecordTree.parse(once)),
        once,
        s"not a fixed point after one pass: ${label.replace("\\", "\\\\")}"
      )

  test("collapsing an unescaped run does not eat a deliberate escaped space"):
    // The collapse is escape-aware on purpose: `\ ` is how a user writes a
    // space they want kept, and canonicalising must not silently delete it.
    val tree = RecordTree.parse("a \\ b")
    assertEquals(RecordTree.serialize(tree), "a b")

  /** A control character after a backslash. On 2026-11-08 the seed
    * lAzZcFrC6Q-0j-OKtl5vwpWI3wf-i2d2OmDEt8ze3WL= found it. ScalaCheck shrank
    * it to three characters: a backslash, a NUL character, and a backslash.
    *
    * The parser skips a control character, but it keeps a control character
    * that follows a backslash. The first pass gave a backslash and a NUL
    * character. The second parse trimmed the NUL character at the end, and
    * the field became empty. Thus the first pass was not a fixed point.
    */
  test("an escaped control character settles in ONE pass"):
    def once(s: String) = RecordTree.serialize(RecordTree.parse(s))
    def shown(s: String) = s.flatMap(c => if c < ' ' then f"\\u${c.toInt}%04x" else c.toString)

    val labels = Vector("\\\u0000\\", "\\\u0000", "a\\\u0001b", "a \\\t b", "\\\u0000 a", "x\\\\\\\u0000", "a|\\\u0000|b")
    for label <- labels do
      assertEquals(shown(once(once(label))), shown(once(label)), s"not a fixed point after one pass: ${shown(label)}")
      // Leaf text holds no control character, as with the text from the dialog.
      for leaf <- RecordTree.leaves(RecordTree.parse(label)) do
        assert(!leaf.text.exists(_ < ' '), s"a control character in the leaf text ${shown(leaf.text)}, from ${shown(label)}")

  test("a backslash before a control character goes with it, and the next character keeps its meaning"):
    // The renderer shows a backslash and a control character as the control
    // character alone, which is invisible. If only the control character
    // goes, the backslash joins the next character: `n` becomes the line
    // break `\n`.
    def once(s: String) = RecordTree.serialize(RecordTree.parse(s))
    assertEquals(once("\\\u0001n"), "n")
    assertEquals(once("a\\\u0001b"), "ab")
    assertEquals(once("\\\u0000\\"), "")

  /** The counterexample the property above found, pinned so it is checked on
    * every run rather than whenever a seed happens to reach it.
    *
    * A dangling trailing backslash used to be dropped without re-trimming, so
    * `"x \"` settled to `"x "` on the first pass and only reached `"x"` on the
    * second. Leaf text is documented to carry unescaped spaces already trimmed,
    * so the first pass was the one that was wrong.
    */
  test("a dangling trailing backslash settles in ONE pass"):
    def once(s: String)  = RecordTree.serialize(RecordTree.parse(s))
    def twice(s: String) = once(once(s))

    for label <- List("x \\", "= \\", "a \\", "ab\\", "a|b \\", "a\\ \\") do
      assertEquals(twice(label), once(label), s"not a fixed point after one pass: [$label]")

    // The first pass now lands where the second used to.
    assertEquals(once("x \\"), "x")
    assertEquals(once("a|b \\"), "a | b")

    // And the trim stops at the text, rather than eating into it: an interior
    // escaped space is the user's and survives as a space.
    assertEquals(once("a\\ b"), "a b")
    assertEquals(once("a\\ b \\"), "a b")
