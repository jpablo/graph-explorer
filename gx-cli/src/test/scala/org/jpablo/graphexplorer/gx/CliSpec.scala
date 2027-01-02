package org.jpablo.graphexplorer.gx

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.fs.{AccessPolicy, Audit, Documents, FileOrigins, GxHome}
import org.jpablo.graphexplorer.gxcore.model.*
import org.jpablo.graphexplorer.gxcore.rpc.ChannelError
import org.jpablo.graphexplorer.gxcore.store.MetadataStore

import java.nio.file.{Files, Path, Paths}
import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters.*
import scala.util.chaining.scalaUtilChainingOps

/** The `gx` command surface of plan §2: the file comes first, and each
  * command is a verb.
  *
  * Each test runs the CLI in a temporary directory. `GX_HOME` and
  * `GX_DIAGRAMS_DIR` both point into that directory, so no test can reach the
  * real `~/.graph-explorer` or `~/Documents/Graph Explorer`.
  */
class CliSpec extends FunSuite:

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("gx-cli").toRealPath(),
    teardown = dir =>
      Files.walk(dir).sorted(java.util.Comparator.reverseOrder()).forEach(Files.deleteIfExists(_))
  )

  // ------------------------------------------------------------ sandbox

  /** The real defaults, with no environment variable. */
  private lazy val realHome: Path =
    GxHome.resolve(env = _ => None).fold(e => throw IllegalStateException(e), identity)
  private lazy val realDiagrams: Path =
    GxHome.diagramsDir(env = _ => None).fold(e => throw IllegalStateException(e), identity)

  /** Refuse an environment that can reach the real home directory. Each [[Run]]
    * calls this. `GX_HOME` does not move the folder for new diagrams, so both
    * folders need the check.
    */
  private def requireSandboxed(env: CliEnv, sandbox: Path): Unit =
    for (variable, dir, real) <- Seq(
        ("GX_HOME", env.gxHome, realHome),
        ("GX_DIAGRAMS_DIR", env.diagramsDir, realDiagrams)
      )
    do
      if dir.equals(real) || !dir.startsWith(sandbox) then
        throw IllegalStateException(s"the test environment uses $dir for $variable, outside the sandbox $sandbox")

  private final class Run(
      dir:       Path,
      stdinText: String = "",
      /** Runs between watch polls, so a test can change a file while `watch` is
        * actually watching.
        */
      duringWatch: () => Unit = () => (),
      /** Runs after a change command reads the file, before it writes it. */
      beforeWrite: Path => Unit = _ => (),
      /** The answer of the desktop. The default is no desktop. */
      answer: (String, ujson.Obj) => Either[ChannelError, ujson.Value] =
        (_, _) => Left(ChannelError.NoDesktop("no desktop in this test"))
  ):
    val out                = StringBuilder()
    val err                = StringBuilder()
    var clock              = 1000L
    private var watchTicks = 0

    /** Each (method, params) pair that the CLI sent, in order. */
    val sent = ArrayBuffer.empty[(String, ujson.Obj)]

    val env: CliEnv = CliEnv(
      gxHome = dir.resolve("gx-home"),
      diagramsDir = dir.resolve("diagrams"),
      policy = AccessPolicy(Nil, Nil),
      audit = Audit(dir.resolve("audit.jsonl"), () => clock),
      cwd = dir,
      out = s => out.append(s).append('\n'),
      err = s => err.append(s).append('\n'),
      stdin = () => stdinText,
      now = () => { clock += 1; clock },
      rpc = (method, params) =>
        sent += ((method, params))
        answer(method, params),
      keepWatching = () => { watchTicks += 1; watchTicks <= 4 },
      sleep = _ => duringWatch(),
      beforeWrite = beforeWrite
    )
    requireSandboxed(env, dir)

    def apply(args: String*): Int = Cli.run(args.toVector, env)
    def stdout: String            = out.toString
    def stderr: String            = err.toString
    def json: ujson.Value         = ujson.read(stdout)
    def lines: Vector[String]     = stdout.linesIterator.toVector

    def library: MetadataStore                   = env.library
    def entry(file: Path): Option[LibraryEntry] = library.get(file.toRealPath().toString).toOption

  private def write(dir: Path, name: String, text: String): Path =
    val f = dir.resolve(name)
    Files.writeString(f, text)
    f

  /** A diagram with a group, two labels and no comment. */
  private val Arch =
    """digraph G {
      |  subgraph cluster_svc { label="services"; api [label="API"]; db }
      |  web -> api
      |  api -> db [label="reads"]
      |}
      |""".stripMargin

  private def arch(dir: Path): Path = write(dir, "arch.dot", Arch)

  private def firstColumn(r: Run): Vector[String] = r.lines.map(_.takeWhile(_ != ' '))

  private def metadataDir(dir: Path): Path = GxHome.metadataDir(dir.resolve("gx-home"))

  // ------------------------------------------------------------ sandbox

  test("a CLI test environment that keeps a real default directory is refused"):
    val sandbox = Files.createTempDirectory("gx-cli-sandbox").toRealPath()
    try
      val ok = CliEnv(
        gxHome = sandbox.resolve("home"),
        diagramsDir = sandbox.resolve("diagrams"),
        policy = AccessPolicy(Nil, Nil),
        audit = Audit(sandbox.resolve("audit.jsonl")),
        cwd = sandbox,
        out = _ => (),
        err = _ => (),
        stdin = () => "",
        now = () => 0L
      )
      requireSandboxed(ok, sandbox)
      intercept[IllegalStateException](requireSandboxed(ok.copy(gxHome = realHome), sandbox))
      intercept[IllegalStateException](requireSandboxed(ok.copy(diagramsDir = realDiagrams), sandbox))
    finally Files.walk(sandbox).sorted(java.util.Comparator.reverseOrder()).forEach(Files.deleteIfExists(_))

  // --------------------------------------------------------------- read

  tmp.test("nodes prints each node with its name and its label, in the order of the source") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("nodes", "arch.dot"), ExitCode.Ok, r.stderr)
    assertEquals(firstColumn(r), Vector("api", "db", "web"))
    assert(r.lines.head.contains("API"), r.stdout)
  }

  tmp.test("nodes --json gives name, ref and label") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("nodes", "arch.dot", "--json"), ExitCode.Ok, r.stderr)
    val nodes = r.json.arr
    assertEquals(nodes.map(_("name").str).toVector, Vector("api", "db", "web"))
    assertEquals(nodes.head("ref").str, "node:api")
    assertEquals(nodes.head("label").str, "API")
    assertEquals(nodes(1)("label"), ujson.Null)
  }

  tmp.test("arrows prints the name that a command takes, and the two nodes") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("arrows", "arch.dot"), ExitCode.Ok, r.stderr)
    // The order of `Arrow.seq`: cgraph numbers the arrows by their tail node.
    assertEquals(firstColumn(r), Vector("api..db", "web..api"))
    assert(r.lines.head.contains("api -> db"), r.stdout)
    assert(r.lines.head.contains("reads"), r.stdout)
    assert(r.lines(1).contains("web -> api"), r.stdout)
  }

  tmp.test("arrows --json gives name, ref, source, target and label") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("arrows", "arch.dot", "--json"), ExitCode.Ok, r.stderr)
    val reads = r.json.arr.find(_("name").str == "api..db").getOrElse(fail(r.stdout))
    assertEquals(reads("name").str, "api..db")
    assertEquals(reads("source").str, "api")
    assertEquals(reads("target").str, "db")
    assertEquals(reads("label").str, "reads")
    assert(reads("ref").str.startsWith("arrow:"), reads.render())
  }

  tmp.test("two arrows between the same nodes get #1 and #2") { dir =>
    write(dir, "two.dot", "digraph G { a -> b; a -> b }")
    val r = Run(dir)
    assertEquals(r("arrows", "two.dot"), ExitCode.Ok, r.stderr)
    assertEquals(firstColumn(r), Vector("a..b#1", "a..b#2"))
  }

  // Ports (editable ports, the gx part). An arrow end shows the port that Graphviz draws: the port in the arrow
  // statement, or the tailport / headport attribute, which wins. A name can give a port: `r:f0..x`, `a..b:s`.
  private def Ported: String =
    """digraph G {
      |  r [shape=record label="<f0> A|<f1> B"]
      |  r:f0 -> x
      |  r:f1 -> x
      |  r -> y [tailport="f1:s"]
      |  a -> b
      |}
      |""".stripMargin

  tmp.test("arrows shows the port of each end, and the names tell apart the arrows by their ports") { dir =>
    write(dir, "ported.dot", Ported)
    val r = Run(dir)
    assertEquals(r("arrows", "ported.dot"), ExitCode.Ok, r.stderr)
    assertEquals(firstColumn(r), Vector("r:f0..x", "r:f1..x", "r..y", "a..b"))
    assert(r.lines(0).contains("r:f0 -> x"), r.stdout)
    assert(r.lines(2).contains("r:f1:s -> y"), r.stdout)
    assert(r.lines(3).contains("a -> b"), r.stdout)
  }

  tmp.test("arrows --json gives sourcePort and targetPort, with null for an end with no port") { dir =>
    write(dir, "ported.dot", Ported)
    val r = Run(dir)
    assertEquals(r("arrows", "ported.dot", "--json"), ExitCode.Ok, r.stderr)
    val byName = r.json.arr.map(a => a("name").str -> a).toMap
    assertEquals(byName("r..y")("sourcePort").str, "f1:s")
    assertEquals(byName("r..y")("targetPort"), ujson.Null)
    assertEquals(byName("r:f0..x")("sourcePort").str, "f0")
    assertEquals(byName("a..b")("sourcePort"), ujson.Null)
  }

  tmp.test("set with a port name changes only the arrow at that port") { dir =>
    val f = write(dir, "ported.dot", Ported)
    val r = Run(dir)
    assertEquals(r("set", "ported.dot", "r:f1..x", "color=red"), ExitCode.Ok, r.stderr)
    val text = Files.readString(f)
    val red  = text.linesIterator.filter(_.contains("red")).toVector
    assertEquals(red.size, 1, text)
    assert(red.head.contains("f1"), text)
  }

  tmp.test("a port name that no arrow end has is refused, and the message lists the ports") { dir =>
    val f = write(dir, "ported.dot", Ported)
    val r = Run(dir)
    assertNotEquals(r("set", "ported.dot", "r:f9..x", "color=red"), ExitCode.Ok)
    assert(r.stderr.contains("r:f0..x") && r.stderr.contains("r:f1..x"), r.stderr)
    assertEquals(Files.readString(f), Ported)
  }

  tmp.test("groups prints the name that the source gives each group") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("groups", "arch.dot"), ExitCode.Ok, r.stderr)
    assertEquals(firstColumn(r), Vector("cluster_svc"))
    assert(r.stdout.contains("services"), r.stdout)

    val j = Run(dir)
    assertEquals(j("groups", "arch.dot", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json.arr.head("name").str, "cluster_svc")
    assertEquals(j.json.arr.head("ref").str, "group:svc")
    assertEquals(j.json.arr.head("label").str, "services")
  }

  tmp.test("attrs prints the attributes of each element, without the internal ones") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("attrs", "arch.dot", "api", "api..db"), ExitCode.Ok, r.stderr)
    assert(r.lines.contains("api"), r.stdout)
    assert(r.lines.contains("  label=API"), r.stdout)
    assert(r.lines.contains("api..db"), r.stdout)
    assert(r.lines.contains("  label=reads"), r.stdout)
    assert(!r.stdout.contains("_gvid"), r.stdout)
  }

  tmp.test("attrs --json gives an array of objects with name and attributes") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("attrs", "arch.dot", "api", "cluster_svc", "--json"), ExitCode.Ok, r.stderr)
    val items = r.json.arr
    assertEquals(items.map(_("name").str).toVector, Vector("api", "cluster_svc"))
    assertEquals(items.head("attributes")("label").str, "API")
    assertEquals(items(1)("attributes")("label").str, "services")
    assert(!items(1)("attributes").obj.contains("name"), items(1).render())
    assert(!items.exists(_("attributes").obj.keys.exists(_.startsWith("_"))), r.stdout)
  }

  tmp.test("attrs shows a fill as DOT spells it, not as the internal attributes") { dir =>
    write(dir, "f.dot", """digraph G { a [style="filled", fillcolor="red"] }""")
    val r = Run(dir)
    assertEquals(r("attrs", "f.dot", "a", "--json"), ExitCode.Ok, r.stderr)
    val attributes = r.json.arr.head("attributes").obj
    assertEquals(attributes.get("style").map(_.str), Some("filled"))
    assert(!attributes.contains("fillstyle"), r.stdout)
  }

  tmp.test("attrs --json tells which attributes come from a node or an edge statement (ADR 0007)") { dir =>
    write(
      dir,
      "f.dot",
      """digraph G {
        |  node [shape=box, style="filled"]; edge [color=gray]; a [color=blue]
        |  subgraph cluster_x { node [color=green]; b [shape=box] }
        |  a -> b [label=go]
        |}""".stripMargin
    )
    val r = Run(dir)
    assertEquals(r("attrs", "f.dot", "a", "b", "a..b", "cluster_x", "--json"), ExitCode.Ok, r.stderr)
    def from(statement: String, group: ujson.Value) = ujson.Obj("statement" -> statement, "group" -> group)
    assertEquals(
      r.json.arr.toVector.map(_("inherited")),
      Vector[ujson.Value](
        ujson.Obj("shape" -> from("node", ujson.Null), "style" -> from("node", ujson.Null)),
        ujson.Obj("color" -> from("node", "cluster_x"), "shape" -> from("node", ujson.Null), "style" -> from("node", ujson.Null)),
        ujson.Obj("color" -> from("edge", ujson.Null)),
        ujson.Obj()
      )
    )
    assertEquals(r.json(0)("attributes")("shape").str, "box", "the attributes keep the inherited values")
  }

  tmp.test("attrs with no element is a usage error") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("attrs", "arch.dot"), ExitCode.Usage)
    assert(r.stderr.contains("element"), r.stderr)
  }

  tmp.test("a read command does not change the file, and does not touch the library") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    for command <- Seq("nodes", "arrows", "groups") do assertEquals(r(command, "arch.dot"), ExitCode.Ok, r.stderr)
    assertEquals(Files.readString(f), Arch)
    assert(!Files.exists(metadataDir(dir)), "a read of the file ran the migration")
  }

  tmp.test("a file that does not exist is exit 4, and the message names the file") { dir =>
    val r = Run(dir)
    assertEquals(r("nodes", "nope.dot"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("nope.dot"), r.stderr)
    assert(r.stderr.contains("does not exist"), r.stderr)
  }

  tmp.test("a file that does not parse is exit 4") { dir =>
    write(dir, "bad.dot", "digraph G { a -> }")
    val r = Run(dir)
    assertEquals(r("nodes", "bad.dot"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("could not parse"), r.stderr)
  }

  tmp.test("a PlantUML file is exit 4 with a clear message, and the file stays (M.17)") { dir =>
    val text = "' a header line\n@startuml\nAlice -> Bob : hello\n@enduml\n"
    val file = write(dir, "flow.puml", text)
    val r    = Run(dir)
    assertEquals(r("nodes", "flow.puml"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("PlantUML diagram"), r.stderr)
    assert(!r.stderr.contains("could not parse"), r.stderr)
    assertEquals(r("set", "flow.puml", "Alice", "color=red"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("PlantUML diagram"), r.stderr)
    assertEquals(Files.readString(file), text)
  }

  tmp.test("a .puml file with prose before its @startuml line gets the same message") { dir =>
    write(dir, "notes.puml", "These notes come first.\n@startuml\nAlice -> Bob\n@enduml\n")
    val r = Run(dir)
    assertEquals(r("arrows", "notes.puml"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("PlantUML diagram"), r.stderr)
  }

  tmp.test("a command with no file is a usage error") { dir =>
    val r = Run(dir)
    assertEquals(r("nodes"), ExitCode.Usage)
    assert(r.stderr.contains("<file>"), r.stderr)
  }

  // ------------------------------------------------------ element names

  tmp.test("an element name that names nothing is exit 4, and the file stays") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "nope", "color=red"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("'nope'"), r.stderr)
    assertEquals(Files.readString(f), Arch)
  }

  tmp.test("a malformed element name is a usage error") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "node:", "color=red"), ExitCode.Usage)
    assert(r.stderr.contains("node:"), r.stderr)
    assertEquals(Files.readString(f), Arch)

    val a = Run(dir)
    assertEquals(a("attrs", "arch.dot", ""), ExitCode.Usage)
  }

  tmp.test("an arrow written with -> says to write it with ..") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("attrs", "arch.dot", "api->db"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("api..db"), r.stderr)
  }

  // ------------------------------------------------------------- change

  tmp.test("set changes an attribute, writes the file, and prints the path and the new hash") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "api", "color=red"), ExitCode.Ok, r.stderr)
    val hash = Documents.hashOf(f).getOrElse(fail("the file is gone")).hex
    assertEquals(r.stdout.trim, s"${f.toRealPath()}  $hash")

    val a = Run(dir)
    assertEquals(a("attrs", "arch.dot", "api", "--json"), ExitCode.Ok, a.stderr)
    assertEquals(a.json.arr.head("attributes")("color").str, "red")
  }

  tmp.test("set --json gives the path and the hash") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "db", "shape=box", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json("path").str, f.toRealPath().toString)
    assertEquals(r.json("hash").str, Documents.hashOf(f).map(_.hex).getOrElse(fail("gone")))
  }

  tmp.test("a write gives no empty label to an arrow that has no label") { dir =>
    // The reader gives each unlabeled arrow `label=""` when a different arrow
    // has a label. Before the fix, each write printed that value, so a change
    // to one node also changed the text of each arrow with no label.
    // `set` and `reset` write a text patch (`SetPatchCliSpec`). `group` prints the whole file.
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("group", "arch.dot", "api", "--label", "Front"), ExitCode.Ok, r.stderr)
    val text = Files.readString(f)
    assert(text.contains("label=\"reads\""), s"precondition: the labeled arrow keeps its label:\n$text")
    assert(!text.contains("label=\"\""), s"the write added an empty label:\n$text")
  }

  tmp.test("a write keeps how the file ends: with a final newline, or with none") { dir =>
    // The same rule as for the line endings (V-04): a change to an attribute
    // must not change the last byte of the file.
    // `set` writes a text patch, and `group` prints the whole file: both keep the end.
    assert(Arch.endsWith("\n"), "precondition: the fixture ends with a newline")
    for
      (command, args) <- Seq("set" -> Seq("api", "color=red"), "group" -> Seq("api"))
      (name, text)    <- Seq(s"with-$command.dot" -> Arch, s"without-$command.dot" -> Arch.stripSuffix("\n"))
    do
      val f      = write(dir, name, text)
      val before = Files.readString(f)
      val r      = Run(dir)
      assertEquals(r((command +: name +: args)*), ExitCode.Ok, r.stderr)
      val after = Files.readString(f)
      assert(after != before, s"precondition: the write happened in $f")
      assertEquals(after.endsWith("\n"), before.endsWith("\n"), s"the write changed the end of $f")
  }

  tmp.test("one set call can set some attributes and remove others") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "api..db", "color=blue", "label="), ExitCode.Ok, r.stderr)
    val a = Run(dir)
    assertEquals(a("attrs", "arch.dot", "api..db", "--json"), ExitCode.Ok, a.stderr)
    val attributes = a.json.arr.head("attributes").obj
    assertEquals(attributes.get("color").map(_.str), Some("blue"))
    assert(!attributes.contains("label"), a.stdout)
  }

  tmp.test("set takes several elements, and a value can contain =") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "api", "db", "tooltip=a=b"), ExitCode.Ok, r.stderr)
    val a = Run(dir)
    a("attrs", "arch.dot", "api", "db", "--json")
    assertEquals(a.json.arr.map(_("attributes")("tooltip").str).toVector, Vector("a=b", "a=b"))
  }

  tmp.test("set with no attribute, or with no element, is a usage error, and the file stays") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "api"), ExitCode.Usage)
    assert(r.stderr.contains("<name>=<value>"), r.stderr)
    val n = Run(dir)
    assertEquals(n("set", "arch.dot", "color=red"), ExitCode.Usage)
    assert(n.stderr.contains("element"), n.stderr)
    assertEquals(Files.readString(f), Arch)
  }

  // ------------------------------------------------ diagram attributes

  /** The value of a graph attribute in a DOT text: `rankdir=LR` or `rankdir="LR"`. */
  private def graphValue(text: String, name: String): Option[String] =
    s"""(?m)\\b$name\\s*=\\s*"?([^";\\s\\]]*)"?""".r.findFirstMatchIn(text).map(_.group(1))

  tmp.test("set --diagram writes a diagram attribute") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "--diagram", "rankdir=LR", "nodesep=1"), ExitCode.Ok, r.stderr)
    val text = Files.readString(f)
    assertEquals(graphValue(text, "rankdir"), Some("LR"), text)
    assertEquals(graphValue(text, "nodesep"), Some("1"), text)
    val hash = Documents.hashOf(f).getOrElse(fail("the file is gone")).hex
    assertEquals(r.stdout.trim, s"${f.toRealPath()}  $hash")
    assertEquals(r.stderr, "")
  }

  // The person types a text with no form, so the content decides, as for `gx set <element>`.
  tmp.test("set --diagram writes a label with markup as an HTML-like label, and an other label as a string") { dir =>
    val f = write(dir, "d.dot", "digraph { label=\"old\"; a -> b }\n")
    val r = Run(dir)
    assertEquals(r("set", "d.dot", "--diagram", "label=<b>x</b>"), ExitCode.Ok, r.stderr)
    assertEquals(Files.readString(f), "digraph { label=<<b>x</b>>; a -> b }\n")
    val s = Run(dir)
    assertEquals(s("set", "d.dot", "--diagram", "label=hello"), ExitCode.Ok, s.stderr)
    assertEquals(Files.readString(f), "digraph { label=\"hello\"; a -> b }\n")
  }

  tmp.test("set --diagram with an empty value removes the diagram attribute") { dir =>
    val f = write(dir, "d.dot", "digraph { rankdir=LR; nodesep=1; a -> b }\n")
    val r = Run(dir)
    assertEquals(r("set", "d.dot", "--diagram", "rankdir="), ExitCode.Ok, r.stderr)
    val text = Files.readString(f)
    assertEquals(graphValue(text, "rankdir"), None, text)
    assertEquals(graphValue(text, "nodesep"), Some("1"), text)
  }

  tmp.test("set --diagram with an element, or with no attribute, is a usage error, and the file stays") { dir =>
    val f = arch(dir)
    val e = Run(dir)
    assertEquals(e("set", "arch.dot", "--diagram", "api", "rankdir=LR"), ExitCode.Usage)
    assert(e.stderr.contains("--diagram"), e.stderr)
    val n = Run(dir)
    assertEquals(n("set", "arch.dot", "--diagram"), ExitCode.Usage)
    assert(n.stderr.contains("<name>=<value>"), n.stderr)
    assertEquals(Files.readString(f), Arch)
  }

  tmp.test("set --diagram rankdir changes the direction of a Mermaid flowchart") { dir =>
    val f = write(dir, "flow.mmd", "flowchart TD\n  A --> B\n")
    val r = Run(dir)
    assertEquals(r("set", "flow.mmd", "--diagram", "rankdir=LR"), ExitCode.Ok, r.stderr)
    val text = Files.readString(f)
    assert(text.linesIterator.exists(_.trim == "flowchart LR"), text)
    assert(text.contains("A --> B"), text)
  }

  // In Mermaid, a `;` ends a statement. Thus `style A font-family:a;b` has a second statement, and gx refuses that text.
  tmp.test("set of a value with a `;` gives a Mermaid flowchart that gx reads") { dir =>
    val f = write(dir, "flow.mmd", "flowchart LR\n  A --> B\n")
    for (value, line) <- Vector("fontname=a;b" -> "style A font-family:a", "fillcolor=red;0.5:blue" -> "style A fill:red,font-family:a") do
      val set = Run(dir)
      assertEquals(set("set", "flow.mmd", "A", value), ExitCode.Ok, set.stderr)
      val text = Files.readString(f)
      assert(text.linesIterator.exists(_.trim == line), text)
      val nodes = Run(dir)
      assertEquals(nodes("nodes", "flow.mmd"), ExitCode.Ok, nodes.stderr)
  }

  tmp.test("a change of a Mermaid file keeps the link of a subgraph"): dir =>
    val click = "click S href \"https://example.com\" \"Open S\" _blank"
    Vector(
      s"flowchart LR\n  subgraph S\n    A\n  end\n  $click\n",
      s"flowchart LR\n  B --> S\n  $click\n  subgraph S\n    A\n  end\n"
    ).foreach: text =>
      val f = write(dir, "link.mmd", text)
      val r = Run(dir)
      assertEquals(r("set", "link.mmd", "A", "color=red"), ExitCode.Ok, r.stderr)
      val after = Files.readString(f)
      assert(after.contains("stroke:red"), after)
      assertEquals(after.linesIterator.count(_.trim == click), 1, after)

  tmp.test("set keeps the arrows of a Mermaid flowchart that have no space before the link") { dir =>
    val f = write(dir, "flow.mmd", "flowchart LR\n  A[x]-->B[y]\n  C --> D\n")
    val before = Run(dir)
    assertEquals(before("nodes", "flow.mmd"), ExitCode.Ok, before.stderr)
    assertEquals(firstColumn(before), Vector("A", "B", "C", "D"))

    val r = Run(dir)
    assertEquals(r("set", "flow.mmd", "C", "color=blue"), ExitCode.Ok, r.stderr)
    val text  = Files.readString(f)
    val lines = text.linesIterator.map(_.trim).toVector
    assert(lines.contains("A --> B"), text)
    assert(lines.contains("C --> D"), text)
    assert(lines.contains("A[x]"), text)
    assert(lines.contains("B[y]"), text)
  }

  tmp.test("set keeps the class and the label of a later declaration of a Mermaid node") { dir =>
    val f = write(dir, "flow.mmd", "flowchart LR\n  classDef red fill:#f00\n  A[x] --> B[y]\n  C --> B:::red\n  A[z] --> C\n")
    val r = Run(dir)
    assertEquals(r("set", "flow.mmd", "C", "color=blue"), ExitCode.Ok, r.stderr)
    val text  = Files.readString(f)
    val lines = text.linesIterator.map(_.trim).toVector
    assert(lines.contains("B[y]:::red"), text)
    assert(lines.contains("A[z]"), text)
    assert(lines.exists(_.startsWith("classDef red ")), text)
    assertEquals(lines.filter(_.contains("-->")).sorted, Vector("A --> B", "A --> C", "C --> B"), text)
  }

  // Mermaid draws no text for `A[" "]`, and it draws the text "A" for `A[A]`. A change of `C` must not change `A`.
  for node <- Seq(
      "A[\" \"]",
      "A(\" \")",
      "A@{ shape: doc, label: \" \" }",
      "A@{ img: \"i.png\", label: \" \" }"
    )
  do
    tmp.test(s"set keeps the empty label of the Mermaid node $node") { dir =>
      val f = write(dir, "flow.mmd", s"flowchart LR\n  $node\n  A --> B\n  C --> D\n")
      val r = Run(dir)
      assertEquals(r("set", "flow.mmd", "C", "color=blue"), ExitCode.Ok, r.stderr)
      val text = Files.readString(f)
      assert(text.linesIterator.exists(_.trim == node), text)
    }

  // Mermaid draws no title for `subgraph A[" "]`, and it draws the title "A" for `subgraph A`. A change of `C` must not
  // change one into the other.
  for (head, printed) <- Seq(
      "subgraph A[\" \"]"  -> "subgraph A [\" \"]",
      "subgraph A [ ]"     -> "subgraph A [\" \"]",
      "subgraph A"         -> "subgraph A",
      "subgraph A[\"T\"]"  -> "subgraph A [T]"
    )
  do
    tmp.test(s"set keeps the title of the Mermaid subgraph $head") { dir =>
      val f = write(dir, "flow.mmd", s"flowchart LR\n  $head\n    x\n  end\n  C --> x\n")
      val r = Run(dir)
      for color <- Seq("blue", "red") do
        assertEquals(r("set", "flow.mmd", "C", s"color=$color"), ExitCode.Ok, r.stderr)
        val text = Files.readString(f)
        assertEquals(text.linesIterator.map(_.trim).filter(_.startsWith("subgraph")).toVector, Vector(printed), text)
    }

  tmp.test("set keeps the titles of nested Mermaid subgraphs") { dir =>
    val source =
      """flowchart LR
        |  subgraph A["T"]
        |    subgraph B[" "]
        |      x
        |    end
        |    subgraph C
        |      y
        |    end
        |  end
        |""".stripMargin
    val f = write(dir, "flow.mmd", source)
    val r = Run(dir)
    assertEquals(r("set", "flow.mmd", "x", "color=blue"), ExitCode.Ok, r.stderr)
    val text = Files.readString(f)
    assertEquals(
      text.linesIterator.map(_.trim).filter(_.startsWith("subgraph")).toVector,
      Vector("subgraph A [T]", "subgraph B [\" \"]", "subgraph C"),
      text
    )
  }

  // The owner decided on 2027-01-01: a new Mermaid group with no typed title shows its id. In DOT, the group keeps
  // `label=""`: a cluster with no label shows the title of the diagram.
  tmp.test("group with no --label shows the id in Mermaid, and no title in DOT") { dir =>
    val r   = Run(dir)
    val mmd = write(dir, "flow.mmd", "flowchart LR\n  x --> y\n")
    assertEquals(r("group", "flow.mmd", "x", "--json"), ExitCode.Ok, r.stderr)
    val name = r.json("group").str
    // The second edit reads the text of the first one.
    assertEquals(r("set", "flow.mmd", "y", "color=blue"), ExitCode.Ok, r.stderr)
    val text = Files.readString(mmd)
    assert(text.linesIterator.exists(_.trim == s"subgraph $name"), text)

    val dot = write(dir, "titled.dot", "digraph { label=\"Title\"; x -> y }\n")
    assertEquals(r("group", "titled.dot", "x"), ExitCode.Ok, r.stderr)
    assert(Files.readString(dot).contains("label=\"\""), Files.readString(dot))
  }

  tmp.test("set keeps each `style` line of a Mermaid node and of a subgraph") { dir =>
    val source =
      """flowchart LR
        |  style A fill:#f00
        |  style A stroke:#00f
        |  subgraph g
        |    A[x] --> C
        |  end
        |  style g fill:#eee
        |  style g stroke:#333
        |""".stripMargin
    val f = write(dir, "flow.mmd", source)
    val r = Run(dir)
    assertEquals(r("set", "flow.mmd", "C", "color=blue"), ExitCode.Ok, r.stderr)
    val text = Files.readString(f)
    def styleOf(id: String) =
      text.linesIterator.map(_.trim).filter(_.startsWith(s"style $id ")).flatMap(_.stripPrefix(s"style $id ").split(",")).toSet
    assertEquals(styleOf("A"), Set("fill:#f00", "stroke:#00f"), text)
    assertEquals(styleOf("g"), Set("fill:#eee", "stroke:#333"), text)
  }

  tmp.test("set keeps a Mermaid node in its subgraph when a later subgraph names it too") { dir =>
    val f = write(dir, "flow.mmd", "flowchart LR\n  subgraph g\n    A\n  end\n  subgraph h\n    A --> B\n  end\n")
    val r = Run(dir)
    assertEquals(r("set", "flow.mmd", "B", "color=blue"), ExitCode.Ok, r.stderr)
    val text  = Files.readString(f)
    val lines = text.linesIterator.map(_.trim).toVector
    assert(lines.containsSlice(Vector("subgraph g", "A", "end", "subgraph h", "B", "end")), text)
    assertEquals(lines.filter(_.contains("-->")), Vector("A --> B"), text)
  }

  // The printer took a group with the id `G` for the root graph, and did not print it.
  tmp.test("set keeps a Mermaid subgraph with the id G, and can change it") { dir =>
    val f = write(dir, "flow.mmd", "flowchart LR\n  subgraph G [\"R&D\"]\n    C\n  end\n  A --> C\n")
    val r = Run(dir)
    assertEquals(r("set", "flow.mmd", "A", "color=blue"), ExitCode.Ok, r.stderr)
    val first = Files.readString(f)
    assert(first.linesIterator.map(_.trim).toVector.containsSlice(Vector("subgraph G [R&D]", "C", "end")), first)
    val again = Run(dir)
    assertEquals(again("set", "flow.mmd", "group:G", "label=Research"), ExitCode.Ok, again.stderr)
    val second = Files.readString(f)
    assert(second.linesIterator.map(_.trim).toVector.containsSlice(Vector("subgraph G [Research]", "C", "end")), second)
  }

  tmp.test("set refuses a Mermaid label that Mermaid does not accept, and does not change the file") { dir =>
    val source = "flowchart LR\n  A[x(y)]\n  C --> D\n"
    val f      = write(dir, "flow.mmd", source)
    val r      = Run(dir)
    assertEquals(r("set", "flow.mmd", "C", "color=blue"), ExitCode.InvalidPathOrPolicy, r.stderr)
    assert(r.stderr.contains("line 2"), r.stderr)
    assertEquals(Files.readString(f), source)
  }

  tmp.test("set --diagram warns, with no element, when the value has no effect") { dir =>
    val f = arch(dir)
    manualLayout(dir, "arch.dot.layout.json")
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "--diagram", "rankdir=LR"), ExitCode.Ok, r.stderr)
    assertEquals(
      warnings(r),
      Vector("warning: rankdir has no effect: the Manual mode places the nodes (Arrange in Graph Explorer makes it active)")
    )
    assertEquals(graphValue(Files.readString(f), "rankdir"), Some("LR"))

    val j = Run(dir)
    assertEquals(j("set", "arch.dot", "--diagram", "rankdir=TB", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.stderr, "")
    val w = j.json("warnings").arr
    assertEquals(w.size, 1, j.stdout)
    assertEquals(w.head("attribute").str, "rankdir")
    assertEquals(w.head("element"), ujson.Null)
    assertEquals(w.head("ref"), ujson.Null)
    assertEquals(w.head("fix").str, "arrange")
  }

  tmp.test("set --diagram of a value with an effect prints no warning") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "--diagram", "rankdir=LR", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json("warnings"), ujson.Arr())
  }

  tmp.test("set --diagram crossings=gap writes the value, with no warning for each layout that draws arrows") { dir =>
    for layout <- Vector("dot", "fdp", "free") do
      val f = write(dir, "arch.dot", if layout == "fdp" then Arch.replaceFirst("\\{", "{ layout=fdp") else Arch)
      if layout == "free" then manualLayout(dir, "arch.dot.layout.json")
      val r = Run(dir)
      assertEquals(r("set", "arch.dot", "--diagram", "crossings=gap"), ExitCode.Ok, r.stderr)
      assertEquals(r.stderr, "", layout)
      assertEquals(graphValue(Files.readString(f), "crossings"), Some("gap"), layout)
  }

  tmp.test("set --diagram crossings=gap warns when the drawing has no arrows") { dir =>
    val f = write(dir, "p.dot", "digraph { layout=patchwork; a -> b }\n")
    val p = Run(dir)
    assertEquals(p("set", "p.dot", "--diagram", "crossings=gap"), ExitCode.Ok, p.stderr)
    assertEquals(graphValue(Files.readString(f), "crossings"), Some("gap"))
    assertEquals(warnings(p).size, 1, p.stderr)
    assert(warnings(p).head.startsWith("warning: crossings has no effect: "), p.stderr)

    write(dir, "n.dot", "digraph { splines=none; a -> b }\n")
    val n = Run(dir)
    assertEquals(n("set", "n.dot", "--diagram", "crossings=gap"), ExitCode.Ok, n.stderr)
    assertEquals(warnings(n).size, 1, n.stderr)
    assert(warnings(n).head.startsWith("warning: crossings has no effect: "), n.stderr)
  }

  tmp.test("set --diagram writes the fan and the options of the gaps, and it warns when an option has no effect") { dir =>
    val f = write(dir, "s.dot", "digraph { a -> b; a -> c }\n")
    val r = Run(dir)
    val values = Vector("fan=true", "crossings=gap", "gapwidth=5", "gapopacity=0.3", "gapgroups=true")
    assertEquals(r((Vector("set", "s.dot", "--diagram") ++ values)*), ExitCode.Ok, r.stderr)
    assertEquals(r.stderr, "")
    for v <- values do
      val Array(name, value) = v.split("=")
      assertEquals(graphValue(Files.readString(f), name), Some(value), name)

    write(dir, "n.dot", "digraph { a -> b }\n")
    val n = Run(dir)
    assertEquals(n("set", "n.dot", "--diagram", "gapwidth=5", "fan=true"), ExitCode.Ok, n.stderr)
    assertEquals(warnings(n).map(_.takeWhile(_ != ':')).toSet, Set("warning"), n.stderr)
    assert(warnings(n).exists(_.startsWith("warning: gapwidth has no effect: ")), n.stderr)
    assert(warnings(n).exists(_.startsWith("warning: fan has no effect: ")), n.stderr)
  }

  tmp.test("set --diagram refuses a locked file") { dir =>
    val f = arch(dir)
    val l = Run(dir)
    assertEquals(l("lock", "arch.dot"), ExitCode.Ok, l.stderr)
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "--diagram", "rankdir=LR"), ExitCode.InvalidPathOrPolicy)
    assertEquals(Files.readString(f), Arch)
  }

  tmp.test("attrs --diagram gives the diagram attributes") { dir =>
    write(dir, "d.dot", "digraph { rankdir=LR; nodesep=1; a -> b }\n")
    val r = Run(dir)
    assertEquals(r("attrs", "d.dot", "--diagram"), ExitCode.Ok, r.stderr)
    assert(r.lines.exists(_.trim == "rankdir=LR"), r.stdout)
    assert(r.lines.exists(_.trim == "nodesep=1"), r.stdout)

    val j = Run(dir)
    assertEquals(j("attrs", "d.dot", "--diagram", "--json"), ExitCode.Ok, j.stderr)
    val items = j.json.arr
    assertEquals(items.size, 1, j.stdout)
    assertEquals(items.head("name"), ujson.Null)
    assertEquals(items.head("ref"), ujson.Null)
    assertEquals(items.head("attributes")("rankdir").str, "LR")
    assertEquals(items.head("attributes")("nodesep").str, "1")
  }

  tmp.test("attrs --diagram with an element is a usage error") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("attrs", "arch.dot", "--diagram", "api"), ExitCode.Usage)
    assert(r.stderr.contains("--diagram"), r.stderr)
  }

  tmp.test("reset removes each attribute except the label") { dir =>
    arch(dir)
    assertEquals(Run(dir)("set", "arch.dot", "api", "color=red", "shape=box"), ExitCode.Ok)
    val r = Run(dir)
    assertEquals(r("reset", "arch.dot", "api"), ExitCode.Ok, r.stderr)
    val a = Run(dir)
    a("attrs", "arch.dot", "api", "--json")
    assertEquals(a.json.arr.head("attributes").obj.keySet.toSet, Set("label"))
  }

  tmp.test("group makes a new group, and the output names it") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("group", "arch.dot", "web", "--label", "edge", "--json"), ExitCode.Ok, r.stderr)
    val name = r.json("group").str

    val g = Run(dir)
    assertEquals(g("groups", "arch.dot", "--json"), ExitCode.Ok, g.stderr)
    val made = g.json.arr.find(_("name").str == name).getOrElse(fail(s"no group $name in ${g.stdout}"))
    assertEquals(made("label").str, "edge")
  }

  // The person types a text with no form, so the content decides, as for `gx set`.
  tmp.test("group writes a label with markup as an HTML-like label") { dir =>
    val f = write(dir, "d.dot", "digraph { a -> b }\n")
    val r = Run(dir)
    assertEquals(r("group", "d.dot", "a", "--label", "<b>x</b>"), ExitCode.Ok, r.stderr)
    assert(Files.readString(f).contains("label=<<b>x</b>>"), Files.readString(f))
  }

  tmp.test("group refuses an arrow") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("group", "arch.dot", "api..db"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("arrow"), r.stderr)
    assertEquals(Files.readString(f), Arch)
  }

  tmp.test("ungroup removes the group, and its nodes stay") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("ungroup", "arch.dot", "cluster_svc"), ExitCode.Ok, r.stderr)
    val g = Run(dir)
    g("groups", "arch.dot", "--json")
    assertEquals(g.json.arr.size, 0, g.stdout)
    val n = Run(dir)
    n("nodes", "arch.dot")
    assertEquals(firstColumn(n).toSet, Set("api", "db", "web"))
    val a = Run(dir)
    a("arrows", "arch.dot")
    assertEquals(firstColumn(a).toSet, Set("api..db", "web..api"))
  }

  /** The lines of the audit log that record a write of a file. */
  private def writes(dir: Path): Int =
    val log = dir.resolve("audit.jsonl")
    if !Files.exists(log) then 0
    else Files.readAllLines(log).asScala.count(_.contains("\"event\":\"written\""))

  // The check for "no change" compared the rendered text with the text of the
  // file. The renderer gives LF, but a save keeps the line endings and the
  // end of the file (V-04). Thus a change that changed nothing on a CRLF file
  // wrote the file again, logged a write, and said "changed": true.
  tmp.test("a change that changes nothing writes nothing, also on a CRLF file") { dir =>
    for (name, text) <- Seq(
        "crlf.dot" -> "digraph G {\r\n  api\r\n  web -> api\r\n}\r\n",
        "lf.dot"   -> "digraph G {\n  api\n  web -> api\n}\n"
      )
    do
      val f = write(dir, name, text)
      val first = Run(dir)
      assertEquals(first("set", name, "api", "color=red", "--json"), ExitCode.Ok, first.stderr)
      assertEquals(first.json("changed").bool, true, name)
      val bytes  = Files.readAllBytes(f).toVector
      val logged = writes(dir)

      val again = Run(dir)
      assertEquals(again("set", name, "api", "color=red", "--json"), ExitCode.Ok, again.stderr)
      assertEquals(again.json("changed").bool, false, s"$name: the second set changes nothing")
      assertEquals(Files.readAllBytes(f).toVector, bytes, name)
      assertEquals(writes(dir), logged, s"$name: gx wrote nothing, so the audit log has no new write")
  }

  /** A diagram with an empty cluster (a legend) and a cluster with nodes. */
  private def legend(dir: Path): Path =
    write(
      dir,
      "legend.dot",
      """digraph G {
        |  subgraph cluster_legend { label="Legend" }
        |  subgraph cluster_svc { label="services"; api; db }
        |  web -> api
        |}
        |""".stripMargin
    )

  /** The names of the groups and of the nodes of a file, as gx reads them. */
  private def groupsAndNodes(dir: Path, file: String): (Set[String], Set[String]) =
    val g = Run(dir)
    g("groups", file)
    val n = Run(dir)
    n("nodes", file)
    (firstColumn(g).toSet, firstColumn(n).toSet)

  // The DOT reader read an empty cluster as a NODE with the name and the
  // label of the cluster (`SimpleGraphObject`, see `EmptySubgraphSpec`). Thus
  // each change wrote `"cluster_legend" [label="Legend"];` into the file.
  tmp.test("an empty cluster is a group, and a change keeps it a group") { dir =>
    val f = legend(dir)
    assertEquals(groupsAndNodes(dir, "legend.dot"), (Set("cluster_legend", "cluster_svc"), Set("api", "db", "web")))

    val r = Run(dir)
    assertEquals(r("set", "legend.dot", "web", "color=red"), ExitCode.Ok, r.stderr)
    assertEquals(
      groupsAndNodes(dir, "legend.dot"),
      (Set("cluster_legend", "cluster_svc"), Set("api", "db", "web")),
      Files.readString(f)
    )
    val a = Run(dir)
    a("attrs", "legend.dot", "cluster_legend", "--json")
    assertEquals(a.json.arr.head("attributes").obj.get("label").map(_.str), Some("Legend"), Files.readString(f))
  }

  // `ungroupSelection` removed EACH empty group of the graph, also a group
  // that the ungroup did not name (`GroupsOpsSpec`).
  tmp.test("ungroup keeps an empty group that it does not name") { dir =>
    val f = legend(dir)
    val r = Run(dir)
    assertEquals(r("ungroup", "legend.dot", "cluster_svc"), ExitCode.Ok, r.stderr)
    assertEquals(groupsAndNodes(dir, "legend.dot"), (Set("cluster_legend"), Set("api", "db", "web")), Files.readString(f))
  }

  // `moveToNewGroup` removed EACH empty group of the graph, so a new group
  // removed the empty legend from the file (`GroupsOpsSpec`).
  tmp.test("group keeps an empty group that it does not touch") { dir =>
    val f = legend(dir)
    val r = Run(dir)
    assertEquals(r("group", "legend.dot", "web", "--label", "edge"), ExitCode.Ok, r.stderr)
    val (groups, nodes) = groupsAndNodes(dir, "legend.dot")
    assert(groups.contains("cluster_legend"), Files.readString(f))
    assertEquals(nodes, Set("api", "db", "web"), Files.readString(f))
  }

  tmp.test("ungroup refuses a node") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("ungroup", "arch.dot", "api"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("group"), r.stderr)
  }

  tmp.test("combine-record, transpose-record and split-record change the record nodes") { dir =>
    write(dir, "r.dot", "digraph G { a; b; c; a -> c }")
    val c = Run(dir)
    assertEquals(c("combine-record", "r.dot", "a", "b"), ExitCode.Ok, c.stderr)

    val n = Run(dir)
    n("nodes", "r.dot")
    val record = firstColumn(n).filterNot(_ == "c") match
      case Vector(one) => one
      case other       => fail(s"expected one record node, got $other")

    val t = Run(dir)
    assertEquals(t("transpose-record", "r.dot", record), ExitCode.Ok, t.stderr)
    val s = Run(dir)
    assertEquals(s("split-record", "r.dot", record, "--json"), ExitCode.Ok, s.stderr)
    assert(s.json.obj.contains("hash"), s.stdout)
  }

  tmp.test("split-record refuses a node that is not a record, and takes exactly one node") { dir =>
    write(dir, "r.dot", "digraph G { a; b }")
    val r = Run(dir)
    assertEquals(r("split-record", "r.dot", "a"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("record"), r.stderr)
    val two = Run(dir)
    assertEquals(two("split-record", "r.dot", "a", "b"), ExitCode.Usage)
    val combine = Run(dir)
    assertEquals(combine("combine-record", "r.dot", "a"), ExitCode.InvalidPathOrPolicy)
  }

  // The owner decided on 2026-12-30: a Mermaid title has the rule of a node label. Mermaid writes a line break as
  // `<br/>` in the label of a node, and as `\n` in the YAML of the title.
  for (value, title, label) <- List(
      ("""C:\\logs""", """title: "C:\\logs"""", """A[C:\logs]"""),
      ("""C:\logs""", """title: "C:\nogs"""", """A["C:<br/>ogs"]"""),
      ("""a\nb\rc""", """title: "a\nb\nc"""", """A["a<br/>b<br/>c"]"""),
      ("""a\Nb""", """title: "a\\Nb"""", """A[a\Nb]""")
    )
  do
    tmp.test(s"set gives the escapes of `$value` one meaning in a Mermaid title and in a node label") { dir =>
      val f = write(dir, "flow.mmd", "---\ntitle: Plan\n---\nflowchart LR\n  A --> B\n")
      for target <- List("--diagram", "A") do
        val r = Run(dir)
        assertEquals(r("set", "flow.mmd", target, s"label=$value"), ExitCode.Ok, r.stderr)
      val lines = Files.readString(f).linesIterator.map(_.trim).toList
      assert(lines.contains(title), s"no $title in $lines")
      assert(lines.contains(label), s"no $label in $lines")
    }

  tmp.test("a Mermaid file stays Mermaid after a change") { dir =>
    val f = write(dir, "flow.mmd", "flowchart LR\n  A --> B\n")
    val r = Run(dir)
    assertEquals(r("set", "flow.mmd", "A", "label=Start"), ExitCode.Ok, r.stderr)
    assert(Files.readString(f).startsWith("flowchart"), Files.readString(f))
    val n = Run(dir)
    n("nodes", "flow.mmd", "--json")
    assertEquals(n.json.arr.head("label").str, "Start")
  }

  // ------------------------------------------- values with no effect (ADR 0005)

  /** The layout side file of a diagram in the Manual mode (ADR 0004). */
  private def manualLayout(dir: Path, name: String): Path =
    write(dir, name, "{\"version\": 1, \"manual\": true, \"nodes\": {}}\n")

  /** The lines of stderr that start with `warning:`. */
  private def warnings(r: Run): Vector[String] = r.stderr.linesIterator.filter(_.startsWith("warning:")).toVector

  tmp.test("set of a value that the Manual mode suspends prints one warning, writes the value and exits 0") { dir =>
    val f = arch(dir)
    manualLayout(dir, "arch.dot.layout.json")
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "web..api", "constraint=false"), ExitCode.Ok, r.stderr)
    assertEquals(
      warnings(r),
      Vector(
        "warning: constraint has no effect on web..api: the Manual mode places the nodes (Arrange in Graph Explorer makes it active)"
      )
    )
    assert("""constraint="?false"?""".r.findFirstIn(Files.readString(f)).isDefined, Files.readString(f))
    assert(r.stdout.startsWith(f.toRealPath().toString), r.stdout)
  }

  tmp.test("set --json puts the warnings in a list, and prints nothing on stderr for them") { dir =>
    arch(dir)
    manualLayout(dir, "arch.dot.layout.json")
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "web..api", "constraint=false", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.stderr, "")
    assertEquals(
      r.json("warnings"),
      ujson.Arr(
        ujson.Obj(
          "attribute" -> "constraint",
          "value"     -> "false",
          "element"   -> "web..api",
          "ref"       -> "arrow:web->api/1",
          "reason"    -> "The Manual mode places the nodes.",
          "fix"       -> "arrange",
          "hint"      -> "Arrange in Graph Explorer makes it active"
        )
      )
    )
  }

  tmp.test("set of a value with an effect prints no warning, and --json gives an empty list") { dir =>
    arch(dir)
    manualLayout(dir, "arch.dot.layout.json")
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "api", "color=red"), ExitCode.Ok, r.stderr)
    assertEquals(r.stderr, "")
    val j = Run(dir)
    assertEquals(j("set", "arch.dot", "api", "db", "fillcolor=yellow", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json("warnings"), ujson.Arr())
  }

  tmp.test("set of a value with no rule in the registry prints no warning") { dir =>
    write(dir, "e.dot", "digraph { a [shape=ellipse] }\n")
    val r = Run(dir)
    assertEquals(r("set", "e.dot", "a", "tooltip=hello", "gradientangle=90"), ExitCode.Ok, r.stderr)
    assertEquals(r.stderr, "")
  }

  tmp.test("set of a node value that its shape does not read warns, once for each element") { dir =>
    write(dir, "e.dot", "digraph { a [shape=ellipse]; b [shape=polygon]; c [shape=plaintext] }\n")
    val r = Run(dir)
    assertEquals(r("set", "e.dot", "a", "b", "c", "sides=7"), ExitCode.Ok, r.stderr)
    assertEquals(
      warnings(r),
      Vector(
        "warning: sides has no effect on a: the ellipse shape does not read the sides",
        "warning: sides has no effect on c: the plaintext shape does not read the sides"
      )
    )
  }

  tmp.test("set of style reads each part of the value") { dir =>
    write(dir, "e.dot", "digraph { a [shape=plaintext] }\n")
    val r = Run(dir)
    assertEquals(r("set", "e.dot", "a", "style=rounded,dashed", "--json"), ExitCode.Ok, r.stderr)
    val got = r.json("warnings").arr.map(w => (w("attribute").str, w("value").str, w("fix").str)).toVector
    assertEquals(got, Vector(("style", "rounded", "remove-value"), ("style", "dashed", "remove-value")))
  }

  tmp.test("set of a value that the engine of the file does not read names the engines that read it") { dir =>
    write(dir, "n.dot", "digraph { layout=neato; a -> b }\n")
    val r = Run(dir)
    assertEquals(r("set", "n.dot", "a..b", "constraint=false"), ExitCode.Ok, r.stderr)
    assertEquals(
      warnings(r),
      Vector("warning: constraint has no effect on a..b: the Spring model engine does not read the constraint (it applies with layout=dot)")
    )
  }

  tmp.test("set of a group value under twopi warns: twopi draws no group box") { dir =>
    write(dir, "t.dot", "digraph { layout=twopi; subgraph cluster_g { a; b } a -> b }\n")
    val r = Run(dir)
    assertEquals(r("set", "t.dot", "cluster_g", "pencolor=red", "--json"), ExitCode.Ok, r.stderr)
    val w = r.json("warnings").arr.toVector
    assertEquals(w.map(_("attribute").str), Vector("pencolor"))
    assertEquals(w.map(_("element").str), Vector("cluster_g"))
    assertEquals(w.map(_("fix").str), Vector("change-engine"))
    assert(w.head("reason").str.contains("Radial"), w.head("reason").str)
  }

  tmp.test("set of a shape that a Mermaid flowchart does not keep warns, and an exact shape does not") { dir =>
    write(dir, "flow.mmd", "flowchart LR\n  A --> B\n")
    val r = Run(dir)
    assertEquals(r("set", "flow.mmd", "A", "shape=star"), ExitCode.Ok, r.stderr)
    assertEquals(
      warnings(r),
      Vector("warning: shape has no effect on A: a Mermaid flowchart has no Mermaid shape for this shape (star)")
    )
    val c = Run(dir)
    assertEquals(c("set", "flow.mmd", "B", "shape=circle"), ExitCode.Ok, c.stderr)
    assertEquals(c.stderr, "")
  }

  tmp.test("set of a value that Mermaid does not draw warns when the library entry selects the Mermaid renderer") { dir =>
    val f = write(dir, "m.dot", "digraph { a -> b }\n")
    val a = Run(dir)
    assertEquals(a("add", "m.dot"), ExitCode.Ok, a.stderr)
    val entry = a.entry(f).getOrElse(fail("add did not make an entry"))
    a.library.put(entry.copy(metadata = entry.metadata.copy(renderer = Some("mermaid")))).fold(err => fail(s"$err"), identity)

    val r = Run(dir)
    assertEquals(r("set", "m.dot", "a", "peripheries=2"), ExitCode.Ok, r.stderr)
    assertEquals(
      warnings(r),
      Vector("warning: peripheries has no effect on a: Mermaid does not read this setting (it applies with Graphviz)")
    )
  }

  tmp.test("the layout file of an older build (<stem>.layout.json) also gives the Manual mode") { dir =>
    arch(dir)
    manualLayout(dir, "arch.layout.json")
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "web..api", "weight=5"), ExitCode.Ok, r.stderr)
    assertEquals(warnings(r).size, 1, r.stderr)
    assert(warnings(r).head.contains("the Manual mode places the nodes"), r.stderr)
  }

  tmp.test("a layout file with no manual flag and no position gives no Manual-mode warning") { dir =>
    arch(dir)
    write(dir, "arch.dot.layout.json", "{\"version\": 1, \"nodes\": {}}\n")
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "web..api", "constraint=false"), ExitCode.Ok, r.stderr)
    assertEquals(r.stderr, "")
  }

  tmp.test("an empty value removes the attribute and gives no warning") { dir =>
    write(dir, "e.dot", "digraph { a [shape=ellipse sides=7] }\n")
    val r = Run(dir)
    assertEquals(r("set", "e.dot", "a", "sides="), ExitCode.Ok, r.stderr)
    assertEquals(r.stderr, "")
  }

  tmp.test("group --label warns when the engine draws no group title") { dir =>
    write(dir, "t.dot", "digraph { layout=twopi; a -> b }\n")
    val r = Run(dir)
    assertEquals(r("group", "t.dot", "a", "b", "--label", "Pair", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.stderr, "")
    val w = r.json("warnings").arr.toVector
    assertEquals(w.map(_("attribute").str), Vector("label"))
    assertEquals(w.map(_("element").str), Vector(r.json("group").str))
  }

  // --------------------------------------------------- content and safety

  tmp.test("a change to a file with comments is refused, and the message names what it removes") { dir =>
    // `group` prints the whole file. `set` writes a text patch, which keeps the comments (`SetPatchCliSpec`).
    val text = "// generated\ndigraph G { a [color=blue]; a -> b }\n"
    val f    = write(dir, "c.dot", text)
    val r    = Run(dir)
    assertEquals(r("group", "c.dot", "a"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("the comments"), r.stderr)
    assert(r.stderr.contains("--reformat"), r.stderr)
    assertEquals(Files.readString(f), text, "a refused change wrote the file")
  }

  tmp.test("--reformat accepts the rewrite") { dir =>
    val f = write(dir, "c.dot", "// generated\ndigraph G { a [color=blue]; a -> b }\n")
    val r = Run(dir)
    assertEquals(r("group", "c.dot", "a", "--reformat"), ExitCode.Ok, r.stderr)
    assert(!Files.readString(f).contains("generated"), Files.readString(f))
    assert(Files.readString(f).contains("subgraph"), Files.readString(f))
  }

  tmp.test("a change to a Mermaid file keeps a title on more than one line") { dir =>
    val f = write(dir, "t.mmd", "---\ntitle: |-\n  first\n  second\n---\nflowchart LR\n  a --> b\n")
    val r = Run(dir)
    assertEquals(r("set", "t.mmd", "a", "label=Start"), ExitCode.Ok, r.stderr)
    val text = Files.readString(f)
    assert(text.startsWith("---\ntitle: \"first\\nsecond\"\n---\n"), text)
    assert(text.contains("Start"), text)
  }

  tmp.test("a change to a Mermaid file is refused when gx cannot read its title") { dir =>
    val text = "---\ntitle: [first, second]\n---\nflowchart LR\n  a --> b\n"
    val f    = write(dir, "l.mmd", text)
    val r    = Run(dir)
    assertEquals(r("set", "l.mmd", "a", "label=Start"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("the title"), r.stderr)
    assertEquals(Files.readString(f), text, "a refused change wrote the file")
  }

  tmp.test("the refusal names the strict keyword too") { dir =>
    write(dir, "s.dot", "strict digraph G { a -> b }\n")
    val r = Run(dir)
    assertEquals(r("group", "s.dot", "a"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("`strict`"), r.stderr)
  }

  tmp.test("a file that changes after gx reads it is a conflict: exit 5, and the file stays as the other writer left it") { dir =>
    val f     = arch(dir)
    val other = "digraph G { someone; else }\n"
    val r     = Run(dir, beforeWrite = p => Files.writeString(p, other))
    assertEquals(r("set", "arch.dot", "api", "color=red"), ExitCode.Conflict)
    assertEquals(Files.readString(f), other)
    assert(r.stderr.contains("changed"), r.stderr)
    assert(r.stderr.contains(f.toRealPath().toString), r.stderr)
  }

  tmp.test("a group keeps its source name after a write, so the next command finds it") { dir =>
    // `ungroup` prints the whole file (`set` writes a text patch).
    write(dir, "b.dot", "digraph G {\n  subgraph clusterB { a; b }\n  subgraph cluster_gone { z }\n  a -> b\n}\n")
    val r = Run(dir)
    assertEquals(r("ungroup", "b.dot", "cluster_gone"), ExitCode.Ok, r.stderr)
    val g = Run(dir)
    g("groups", "b.dot")
    assertEquals(firstColumn(g), Vector("clusterB"))
    val c = Run(dir)
    assertEquals(c("collapse", "b.dot", "clusterB"), ExitCode.Ok, c.stderr)
    val s = Run(dir)
    assertEquals(s("set", "b.dot", "clusterB", "label=B"), ExitCode.Ok, s.stderr)
  }

  tmp.test("two subgraphs whose names give one id keep their members after a write") { dir =>
    // `clusterB` and `cluster_B` both had the id `B`. A write kept one
    // subgraph, and `a` or `b` left its group, with no message.
    // `ungroup` prints the whole file (`set` writes a text patch).
    val f = write(dir, "two.dot", "digraph G {\n  subgraph clusterB { a }\n  subgraph cluster_B { b }\n  subgraph cluster_gone { c }\n}\n")
    val r = Run(dir)
    assertEquals(r("ungroup", "two.dot", "cluster_gone"), ExitCode.Ok, r.stderr)
    val text = Files.readString(f)
    assert("""(?s)subgraph "clusterB" \{[^}]*"a"[^}]*\}""".r.findFirstIn(text).isDefined, s"a left clusterB:\n$text")
    assert("""(?s)subgraph "cluster_B" \{[^}]*"b"[^}]*\}""".r.findFirstIn(text).isDefined, s"b left cluster_B:\n$text")
    val g = Run(dir)
    g("groups", "two.dot")
    assertEquals(firstColumn(g), Vector("clusterB", "cluster_B"))
  }

  tmp.test("an arrow to a subgraph goes to the nodes of its inner subgraphs, and a write keeps them") { dir =>
    // gx made only `x -> b`. Thus `gx arrows` did not show `x -> a`, and a
    // change to a different element removed it from the file, with no message.
    // `ungroup` prints the whole file (`set` writes a text patch).
    val f = write(dir, "in.dot", "digraph G {\n  subgraph cluster_gone { z }\n  x -> subgraph s { subgraph t { a } b }\n}\n")
    val r = Run(dir)
    assertEquals(r("arrows", "in.dot"), ExitCode.Ok, r.stderr)
    assertEquals(firstColumn(r), Vector("x..a", "x..b"))
    val s = Run(dir)
    assertEquals(s("ungroup", "in.dot", "cluster_gone"), ExitCode.Ok, s.stderr)
    val text = Files.readString(f)
    for target <- Vector("a", "b") do
      assert(text.contains(s""""x" -> "$target""""), s"the write lost x -> $target:\n$text")
  }

  tmp.test("a write keeps an id attribute, and gx set can write one") { dir =>
    // The DOT writer left out each `id`. Thus a change to one node removed the
    // `id` of the others, and gx refused `set … id=…`.
    // `ungroup` prints the whole file. `set` writes a text patch.
    val f = write(dir, "i.dot", "digraph G {\n  a [id=\"keep\"]\n  a -> b\n  subgraph cluster_gone { z }\n}\n")
    val r = Run(dir)
    assertEquals(r("ungroup", "i.dot", "cluster_gone"), ExitCode.Ok, r.stderr)
    assert(Files.readString(f).contains("id=\"keep\""), s"the write dropped the id of a:\n${Files.readString(f)}")
    val s = Run(dir)
    assertEquals(s("set", "i.dot", "b", "id=new"), ExitCode.Ok, s.stderr)
    val text = Files.readString(f)
    assert("""id="?new"?""".r.findFirstIn(text).isDefined, s"gx set did not write the id of b:\n$text")
    assert(text.contains("id=\"keep\""), s"gx set dropped the id of a:\n$text")
  }

  tmp.test("a write is audited with the injected clock") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "api", "color=red"), ExitCode.Ok, r.stderr)
    val line  = r.env.audit.entries.lastOption.getOrElse(fail("nothing was audited"))
    val event = ujson.read(line)
    assertEquals(event("event").str, "written")
    val stamp = event("timestampMs").num.toLong
    assert(stamp >= 1000L && stamp < 2000L, s"audit used a clock the test does not control: $stamp")
  }

  tmp.test("a denied path is refused with exit 4 and recorded") { dir =>
    val secret = Files.createDirectories(dir.resolve("secrets"))
    Files.writeString(secret.resolve("a.dot"), "digraph { a }")
    val r   = Run(dir)
    val env = r.env.copy(policy = AccessPolicy(Nil, List(secret)))
    assertEquals(Cli.run(Vector("nodes", "secrets/a.dot"), env), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("denied root"), r.stderr)
    assert(r.env.audit.entries.exists(_.contains("\"denied\"")), r.env.audit.entries.mkString("\n"))
  }

  // ------------------------------------------------------------ the lock

  /** A diagram that each change command can change: a group with two nodes,
    * a record node, and no comment.
    */
  private def Changeable =
    """digraph G {
      |  subgraph cluster_svc { label="services"; api; db }
      |  rec [shape=record, label="x|y"]
      |  web -> api
      |}
      |""".stripMargin

  /** One command line for each change command. Each one changes `Changeable`. */
  private def ChangeCommands: Seq[Seq[String]] = Seq(
    Seq("set", "c.dot", "api", "color=red"),
    Seq("reset", "c.dot", "rec"),
    Seq("group", "c.dot", "web"),
    Seq("ungroup", "c.dot", "cluster_svc"),
    Seq("combine-record", "c.dot", "api", "db"),
    Seq("split-record", "c.dot", "rec"),
    Seq("transpose-record", "c.dot", "rec")
  )

  tmp.test("each change command refuses a locked file, and the bytes of the file stay") { dir =>
    for args <- ChangeCommands do
      val line = args.mkString(" ")
      val f    = write(dir, "c.dot", Changeable)
      val path = f.toRealPath().toString
      assertEquals(Run(dir)("lock", "c.dot"), ExitCode.Ok, line)
      val before = Files.readAllBytes(f).toVector
      val logged = writes(dir)

      val r = Run(dir)
      assertEquals(r(args*), ExitCode.InvalidPathOrPolicy, s"$line: ${r.stderr}")
      assertEquals(
        r.stderr.linesIterator.toVector,
        Vector(s"gx: $path is locked, so gx did not write it. To remove the lock, run: gx unlock $path"),
        line
      )
      assertEquals(r.stdout, "", line)
      assertEquals(Files.readAllBytes(f).toVector, before, s"$line: a refused change wrote the file")
      assertEquals(writes(dir), logged, s"$line: gx wrote nothing, so the audit log has no new write")

      // After `unlock`, the same command writes the file.
      assertEquals(Run(dir)("unlock", "c.dot"), ExitCode.Ok, line)
      val u = Run(dir)
      assertEquals(u(args*), ExitCode.Ok, s"$line: ${u.stderr}")
      assertNotEquals(Files.readAllBytes(f).toVector, before, s"$line: the command wrote nothing after the unlock")
  }

  tmp.test("a change command refuses a locked file also when the change gives the same text") { dir =>
    val f = arch(dir)
    assertEquals(Run(dir)("set", "arch.dot", "api", "color=red"), ExitCode.Ok)
    val text = Files.readString(f)
    Run(dir)("lock", "arch.dot")
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "api", "color=red"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("is locked"), r.stderr)
    assertEquals(Files.readString(f), text)
  }

  tmp.test("the refusal of a locked file comes before the check of the element names") { dir =>
    arch(dir)
    Run(dir)("lock", "arch.dot")
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "nope", "color=red"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("is locked"), r.stderr)
    assert(!r.stderr.contains("nope"), r.stderr)
  }

  tmp.test("the refusal of a locked file gives the path as one word for a shell") { dir =>
    val f = write(dir, "my arch.dot", Arch)
    Run(dir)("lock", "my arch.dot")
    val r = Run(dir)
    assertEquals(r("set", "my arch.dot", "api", "color=red"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.trim.endsWith(s"gx unlock '${f.toRealPath()}'"), r.stderr)
  }

  tmp.test("a read command works on a locked file") { dir =>
    val f = arch(dir)
    Run(dir)("lock", "arch.dot")
    for args <- Seq(Seq("nodes"), Seq("arrows"), Seq("groups"), Seq("attrs", "api")) do
      val r = Run(dir)
      assertEquals(r((args.head +: "arch.dot" +: args.tail)*), ExitCode.Ok, s"${args.head}: ${r.stderr}")
      assert(r.stdout.nonEmpty, args.head)
    assertEquals(Files.readString(f), Arch)
  }

  tmp.test("a metadata command works on a locked file, and the lock stays") { dir =>
    val f = arch(dir)
    Run(dir)("lock", "arch.dot")
    for args <- Seq(
        Seq("hide", "arch.dot", "api"),
        Seq("unhide", "arch.dot", "--all"),
        Seq("collapse", "arch.dot", "cluster_svc"),
        Seq("expand", "arch.dot", "--all"),
        Seq("tag", "arch.dot", "infra", "draft"),
        Seq("untag", "arch.dot", "draft"),
        Seq("note", "arch.dot", "a tool makes this file"),
        Seq("info", "arch.dot")
      )
    do
      val r = Run(dir)
      assertEquals(r(args*), ExitCode.Ok, s"${args.mkString(" ")}: ${r.stderr}")
    val meta = Run(dir).entry(f).map(_.metadata).getOrElse(fail("the entry is gone"))
    assertEquals(meta.tags, List("infra"))
    assertEquals(meta.notes, "a tool makes this file")
    assertEquals(meta.locked, true, "a metadata command removed the lock")
    assertEquals(Files.readString(f), Arch)
  }

  tmp.test("a file with an entry and no lock is not locked") { dir =>
    val f = arch(dir)
    Run(dir)("add", "arch.dot")
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "api", "color=red"), ExitCode.Ok, r.stderr)
    assert(Files.readString(f).contains("red"), Files.readString(f))
  }

  // An entry that gx cannot read can hold a lock. Thus gx does not write the file.
  tmp.test("a change command writes nothing when gx cannot read the entry of the file") { dir =>
    val f = arch(dir)
    Run(dir)("add", "arch.dot")
    Files.writeString(metadataDir(dir).resolve(MetadataStore.fileNameOf(f.toRealPath().toString)), "not an entry")
    val r = Run(dir)
    assertEquals(r("set", "arch.dot", "api", "color=red"), ExitCode.Unknown)
    assert(r.stderr.contains("cannot be read"), r.stderr)
    assertEquals(Files.readString(f), Arch)
  }

  // ----------------------------------------------------------- metadata

  tmp.test("hide on a file that is not in the library puts it there, and does not change the file") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("hide", "arch.dot", "api", "api..db"), ExitCode.Ok, r.stderr)
    val e = r.entry(f).getOrElse(fail("hide did not make an entry"))
    assertEquals(e.metadata.hiddenElements.size, 2)
    assert(e.metadata.hiddenElements.contains("node:api"), e.metadata.hiddenElements.toString)
    assertEquals(Files.readString(f), Arch, "a metadata command changed the file")
    assert(r.stdout.contains("api..db"), r.stdout)
  }

  tmp.test("hide --json gives the metadata of the diagram") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("hide", "arch.dot", "api", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json("hidden").arr.map(_.str).toVector, Vector("api"))
    assertEquals(r.json("inLibrary").bool, true)
  }

  tmp.test("unhide on a file with no entry does nothing and exits 0") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("unhide", "arch.dot", "api"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(f), None, "a removal made an entry")
    assert(r.stdout.contains("not in the library"), r.stdout)
  }

  tmp.test("unhide removes what it names, and --all removes each one") { dir =>
    val f = arch(dir)
    Run(dir)("hide", "arch.dot", "api", "db", "web")
    val r = Run(dir)
    assertEquals(r("unhide", "arch.dot", "db"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(f).map(_.metadata.hiddenElements), Some(Set("node:api", "node:web")))
    val a = Run(dir)
    assertEquals(a("unhide", "arch.dot", "--all", "--json"), ExitCode.Ok, a.stderr)
    assertEquals(a.json("hidden").arr.size, 0)
  }

  tmp.test("unhide takes elements or --all, not both and not neither") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("unhide", "arch.dot"), ExitCode.Usage)
    val b = Run(dir)
    assertEquals(b("unhide", "arch.dot", "api", "--all"), ExitCode.Usage)
  }

  tmp.test("unhide takes the ref spelling of an element that the file no longer has") { dir =>
    val f = arch(dir)
    Run(dir)("hide", "arch.dot", "web")
    Files.writeString(f, "digraph G { api; db }")
    val r = Run(dir)
    assertEquals(r("unhide", "arch.dot", "node:web"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(f).map(_.metadata.hiddenElements), Some(Set.empty[String]))
  }

  tmp.test("collapse and expand take groups") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("collapse", "arch.dot", "cluster_svc"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(f).map(_.metadata.collapsedGroups), Some(Set("group:svc")))
    val n = Run(dir)
    assertEquals(n("collapse", "arch.dot", "api"), ExitCode.InvalidPathOrPolicy)
    assert(n.stderr.contains("group"), n.stderr)
    val e = Run(dir)
    assertEquals(e("expand", "arch.dot", "cluster_svc", "--json"), ExitCode.Ok, e.stderr)
    assertEquals(e.json("collapsed").arr.size, 0)
    Run(dir)("collapse", "arch.dot", "cluster_svc")
    val all = Run(dir)
    assertEquals(all("expand", "arch.dot", "--all"), ExitCode.Ok, all.stderr)
    assertEquals(all.entry(f).map(_.metadata.collapsedGroups), Some(Set.empty[String]))
  }

  tmp.test("tag and untag change the tags, in the order given") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("tag", "arch.dot", "infra", "draft"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(f).map(_.metadata.tags), Some(List("infra", "draft")))
    val u = Run(dir)
    assertEquals(u("untag", "arch.dot", "infra", "--json"), ExitCode.Ok, u.stderr)
    assertEquals(u.json("tags").arr.map(_.str).toVector, Vector("draft"))
  }

  tmp.test("tag of a file that does not exist is exit 4, and no entry is made") { dir =>
    val r = Run(dir)
    assertEquals(r("tag", "nope.dot", "x"), ExitCode.InvalidPathOrPolicy)
    assertEquals(r.library.list(), Vector.empty)
  }

  tmp.test("untag on a file with no entry does nothing and exits 0") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("untag", "arch.dot", "x"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(f), None)
  }

  // Review finding. A metadata write kept no key of the entry that this build
  // does not know. Thus `gx tag` removed each key of a later build, as an
  // older build removed `locked`.
  tmp.test("tag keeps each key of the entry that this build does not know, with its value") { dir =>
    val f = arch(dir)
    assertEquals(Run(dir)("tag", "arch.dot", "infra"), ExitCode.Ok)
    val entryFile = metadataDir(dir).resolve(MetadataStore.fileNameOf(f.toRealPath().toString))
    // A later build adds two keys to the entry.
    val written = Files.readString(entryFile).trim
    Files.writeString(entryFile, written.stripSuffix("}").stripTrailing + ",\n  \"pinned\": true,\n  \"rev\": 9007199254740993\n}")
    val r = Run(dir)
    assertEquals(r("tag", "arch.dot", "draft"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(f).map(_.metadata.tags), Some(List("infra", "draft")))
    val after = Files.readString(entryFile)
    assert(after.contains("\"pinned\": true") && after.contains("\"rev\": 9007199254740993"), after)
  }

  tmp.test("note sets the notes from an argument or from stdin, and --clear removes them") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("note", "arch.dot", "the services"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(f).map(_.metadata.notes), Some("the services"))
    val s = Run(dir, stdinText = "line one\nline two\n")
    assertEquals(s("note", "arch.dot", "--stdin"), ExitCode.Ok, s.stderr)
    assertEquals(s.entry(f).map(_.metadata.notes), Some("line one\nline two"))
    val c = Run(dir)
    assertEquals(c("note", "arch.dot", "--clear", "--json"), ExitCode.Ok, c.stderr)
    assertEquals(c.json("notes").str, "")
  }

  // An empty <text> is a usage error, so empty stdin is one too. Before, an
  // empty stdin (for example from a command that failed in a pipe) set the
  // note to "", and the note that was there went away with exit 0.
  tmp.test("note --stdin with no text is a usage error, and the note stays") { dir =>
    val f = arch(dir)
    Run(dir)("note", "arch.dot", "keep me")
    for input <- Seq("", "\n", "\r\n\n") do
      val r = Run(dir, stdinText = input)
      assertEquals(r("note", "arch.dot", "--stdin"), ExitCode.Usage, s"stdin=${input.map(_.toInt)} stderr=${r.stderr}")
      assert(r.stderr.contains("--clear"), r.stderr)
      assertEquals(r.entry(f).map(_.metadata.notes), Some("keep me"))
  }

  tmp.test("note needs exactly one of a text, --stdin and --clear") { dir =>
    arch(dir)
    for args <- Seq(Seq("note", "arch.dot"), Seq("note", "arch.dot", "a", "--clear"), Seq("note", "arch.dot", "a", "b")) do
      val r = Run(dir)
      assertEquals(r(args*), ExitCode.Usage, args.mkString(" "))
  }

  tmp.test("note --clear on a file with no entry does nothing and exits 0") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("note", "arch.dot", "--clear"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(f), None)
  }

  tmp.test("-- ends the flags, so a note can start with --") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("note", "arch.dot", "--", "--draft"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(f).map(_.metadata.notes), Some("--draft"))
  }

  tmp.test("lock sets the lock and puts the file in the library, and unlock removes the lock") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("lock", "arch.dot"), ExitCode.Ok, r.stderr)
    assertEquals(r.stdout.trim, s"${f.toRealPath()}  locked: true")
    val locked = r.entry(f).getOrElse(fail("lock did not make an entry"))
    assertEquals(locked.metadata.locked, true)
    assertEquals(Files.readString(f), Arch, "a metadata command changed the file")

    val again = Run(dir)
    assertEquals(again("lock", "arch.dot"), ExitCode.Ok, again.stderr)
    assertEquals(again.entry(f), Some(locked), "a second lock changed the entry")

    val u = Run(dir)
    assertEquals(u("unlock", "arch.dot"), ExitCode.Ok, u.stderr)
    assertEquals(u.stdout.trim, s"${f.toRealPath()}  locked: false")
    assertEquals(u.entry(f).map(_.metadata.locked), Some(false))
  }

  tmp.test("lock --json and unlock --json give the metadata of the diagram") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("lock", "arch.dot", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json("locked").bool, true)
    assertEquals(r.json("inLibrary").bool, true)
    val u = Run(dir)
    assertEquals(u("unlock", "arch.dot", "--json"), ExitCode.Ok, u.stderr)
    assertEquals(u.json("locked").bool, false)
    assertEquals(u.json("inLibrary").bool, true)
  }

  tmp.test("unlock on a file with no entry does nothing and exits 0") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("unlock", "arch.dot"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(f), None, "a removal made an entry")
    assert(r.stdout.contains("not in the library"), r.stdout)
  }

  tmp.test("lock of a file that does not exist is exit 4, and no entry is made") { dir =>
    val r = Run(dir)
    assertEquals(r("lock", "nope.dot"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("nope.dot"), r.stderr)
    assertEquals(r.library.list(), Vector.empty)
  }

  tmp.test("lock and unlock take exactly one file") { dir =>
    val f = arch(dir)
    write(dir, "b.dot", "digraph { x }")
    for command <- Seq("lock", "unlock") do
      val none = Run(dir)
      assertEquals(none(command), ExitCode.Usage, command)
      assert(none.stderr.contains("<file>"), none.stderr)
      val two = Run(dir)
      assertEquals(two(command, "arch.dot", "b.dot"), ExitCode.Usage, command)
      assert(two.stderr.contains("exactly one <file>"), two.stderr)
      assertEquals(two.entry(f), None, s"$command with two files made an entry")
  }

  tmp.test("info prints the metadata, with element names") { dir =>
    val f = arch(dir)
    Run(dir)("hide", "arch.dot", "api..db")
    Run(dir)("collapse", "arch.dot", "cluster_svc")
    Run(dir)("tag", "arch.dot", "infra")
    val r = Run(dir)
    assertEquals(r("info", "arch.dot"), ExitCode.Ok, r.stderr)
    val fields = r.lines.map(l => l.takeWhile(_ != ':') -> l.dropWhile(_ != ':').drop(1).trim).toMap
    assertEquals(fields.get("path"), Some(f.toRealPath().toString))
    assertEquals(fields.get("inLibrary"), Some("true"))
    assertEquals(fields.get("tags"), Some("infra"))
    assertEquals(fields.get("hidden"), Some("api..db"))
    assertEquals(fields.get("collapsed"), Some("cluster_svc"))
    assert(fields.contains("notes") && fields.contains("autoDetectFormat"), r.stdout)
    assertEquals(fields.get("location"), Some(LibraryEntry.keySource(f.toRealPath().toString)))
    assertEquals(fields.get("extractor"), Some("(not set)"))
    assertEquals(fields.get("renderer"), Some("(not set)"))
    assertEquals(fields.get("locked"), Some("false"))
  }

  tmp.test("info --json has exactly these fields, in this order") { dir =>
    val f = arch(dir)
    Run(dir)("hide", "arch.dot", "api")
    val r = Run(dir)
    assertEquals(r("info", "arch.dot", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(
      r.json.obj.keys.toVector,
      Vector(
        "path", "inLibrary", "tags", "notes", "hidden", "collapsed", "autoDetectFormat",
        "location", "extractor", "renderer", "locked"
      )
    )
    assertEquals(r.json("hidden").arr.map(_.str).toVector, Vector("api"))
    assertEquals(r.json("autoDetectFormat"), ujson.Null)
    // The location is the canonical `file:` URI of the file.
    val location = r.json("location").str
    assertEquals(location, LibraryEntry.keySource(f.toRealPath().toString))
    assert(location.startsWith("file:///") && location.endsWith("/arch.dot"), location)
    assertEquals(r.json("extractor"), ujson.Null)
    assertEquals(r.json("renderer"), ujson.Null)
    assertEquals(r.json("locked"), ujson.Bool(false))
  }

  tmp.test("info gives the extractor, the renderer and the lock of an entry") { dir =>
    val f = arch(dir)
    val a = Run(dir)
    assertEquals(a("lock", "arch.dot"), ExitCode.Ok, a.stderr)
    val entry    = a.entry(f).getOrElse(fail("lock did not make an entry"))
    val selected = entry.metadata.copy(extractor = Some("dot"), renderer = Some("mermaid"))
    a.library.put(entry.copy(metadata = selected)).fold(err => fail(s"$err"), identity)

    val r = Run(dir)
    assertEquals(r("info", "arch.dot", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json("location").str, entry.location.value)
    assertEquals(r.json("extractor"), ujson.Str("dot"))
    assertEquals(r.json("renderer"), ujson.Str("mermaid"))
    assertEquals(r.json("locked"), ujson.Bool(true))

    val t = Run(dir)
    assertEquals(t("info", "arch.dot"), ExitCode.Ok, t.stderr)
    val fields = t.lines.map(l => l.takeWhile(_ != ':') -> l.dropWhile(_ != ':').drop(1).trim).toMap
    assertEquals(fields.get("location"), Some(entry.location.value))
    assertEquals(fields.get("extractor"), Some("dot"))
    assertEquals(fields.get("renderer"), Some("mermaid"))
    assertEquals(fields.get("locked"), Some("true"))
  }

  tmp.test("info on a file that is not in the library says so, and makes no entry") { dir =>
    val f = arch(dir)
    val r = Run(dir)
    assertEquals(r("info", "arch.dot", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json("inLibrary").bool, false)
    // With no entry, the location is still the URI of the file, and there is no lock.
    assertEquals(r.json("location").str, LibraryEntry.keySource(f.toRealPath().toString))
    assertEquals(r.json("extractor"), ujson.Null)
    assertEquals(r.json("renderer"), ujson.Null)
    assertEquals(r.json("locked"), ujson.Bool(false))
    assertEquals(r.entry(f), None)
  }

  tmp.test("info prints the ref spelling when the file does not parse") { dir =>
    val f = arch(dir)
    Run(dir)("hide", "arch.dot", "api")
    Files.writeString(f, "digraph G { a -> }")
    val r = Run(dir)
    assertEquals(r("info", "arch.dot", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json("hidden").arr.map(_.str).toVector, Vector("node:api"))
  }

  tmp.test("info on a file that does not exist and has no entry is exit 4") { dir =>
    val r = Run(dir)
    assertEquals(r("info", "nope.dot"), ExitCode.InvalidPathOrPolicy)
  }

  tmp.test("ls lists each entry with its tags") { dir =>
    val a = arch(dir)
    val b = write(dir, "b.dot", "digraph { x }")
    Run(dir)("tag", "arch.dot", "infra")
    Run(dir)("add", "b.dot")
    val r = Run(dir)
    assertEquals(r("ls"), ExitCode.Ok, r.stderr)
    assertEquals(r.lines.size, 2, r.stdout)
    assert(r.lines.exists(l => l.startsWith(a.toRealPath().toString) && l.contains("infra")), r.stdout)
    assert(r.lines.exists(_.startsWith(b.toRealPath().toString)), r.stdout)

    val j = Run(dir)
    assertEquals(j("ls", "--json"), ExitCode.Ok, j.stderr)
    val items = j.json.arr
    assertEquals(items.map(_("path").str).toSet, Set(a.toRealPath().toString, b.toRealPath().toString))
    assert(items.forall(i => i.obj.contains("tags") && !i("missing").bool), j.stdout)
  }

  tmp.test("ls --tag keeps the entries with that tag") { dir =>
    val a = arch(dir)
    write(dir, "b.dot", "digraph { x }")
    Run(dir)("tag", "arch.dot", "infra")
    Run(dir)("tag", "b.dot", "other")
    val r = Run(dir)
    assertEquals(r("ls", "--tag", "infra", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json.arr.map(_("path").str).toVector, Vector(a.toRealPath().toString))
  }

  tmp.test("ls marks an entry whose file is missing") { dir =>
    val f    = arch(dir)
    val path = f.toRealPath().toString
    Run(dir)("add", "arch.dot")
    Files.delete(f)
    val r = Run(dir)
    assertEquals(r("ls"), ExitCode.Ok, r.stderr)
    assert(r.lines.exists(l => l.startsWith(path) && l.endsWith("missing")), r.stdout)
    val j = Run(dir)
    j("ls", "--json")
    assertEquals(j.json.arr.head("missing").bool, true)
  }

  /** A path that no local file can have: `Paths.get` refuses U+0000 on each
    * platform. An entry file that a person edited by hand, or an entry from a
    * different platform, can have such a path. Before, `ls`, `status` and
    * `selection` gave it to `Paths.get`, and the `InvalidPathException` made
    * the whole command fail with "unexpected failure".
    */
  private def UnusablePath = "/w/a\u0000b.dot"

  /** Put an entry with [[UnusablePath]] into the library. `metadata/` must exist. */
  private def putUnusable(dir: Path): Unit =
    val entry = LibraryEntry(path = UnusablePath, metadata = DiagramMetadata(tags = List("odd")), createdAt = 1L, updatedAt = 2L)
    Run(dir).library.put(entry).fold(err => fail(s"$err"), identity)

  tmp.test("ls lists an entry whose path no file can have, and marks it missing") { dir =>
    val f = arch(dir).toRealPath().toString
    Run(dir)("add", "arch.dot")
    putUnusable(dir)
    val r = Run(dir)
    assertEquals(r("ls"), ExitCode.Ok, r.stderr)
    assert(r.lines.exists(l => l.startsWith(UnusablePath) && l.endsWith("missing")), r.stdout)
    assert(r.lines.exists(l => l.startsWith(f) && !l.endsWith("missing")), r.stdout)
    val j = Run(dir)
    assertEquals(j("ls", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json.arr.map(e => e("path").str -> e("missing").bool).toMap, Map(f -> false, UnusablePath -> true))
  }

  tmp.test("ls of an empty library says so") { dir =>
    val r = Run(dir)
    assertEquals(r("ls"), ExitCode.Ok, r.stderr)
    assertEquals(r.stdout.trim, "(no diagrams)")
    val j = Run(dir)
    j("ls", "--json")
    assertEquals(j.json, ujson.Arr())
  }

  tmp.test("add puts files in the library, and a second add changes nothing") { dir =>
    val a = arch(dir)
    write(dir, "b.dot", "digraph { x }")
    val r = Run(dir)
    assertEquals(r("add", "arch.dot", "b.dot", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json.arr.map(_("added").bool).toVector, Vector(true, true))
    // V-08: each path that gx lets into the library is in the audit log.
    assert(r.env.audit.entries.count(_.contains("\"allowed\"")) == 2, r.env.audit.entries.mkString("\n"))
    val before = r.entry(a)
    val again  = Run(dir)
    assertEquals(again("add", "arch.dot"), ExitCode.Ok, again.stderr)
    assert(again.stdout.contains("already"), again.stdout)
    assertEquals(again.entry(a), before)
  }

  tmp.test("add of a file that does not exist is exit 4, and adds nothing") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("add", "arch.dot", "nope.dot"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("nope.dot"), r.stderr)
    assertEquals(r.library.list(), Vector.empty, "add wrote some entries before it failed")
  }

  tmp.test("add of the layout file of a diagram is exit 4, and adds nothing") { dir =>
    arch(dir)
    write(dir, "arch.layout.json", "{\"version\": 1, \"nodes\": {}}")
    val r = Run(dir)
    assertEquals(r("add", "arch.layout.json"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("layout file"), r.stderr)
    assertEquals(r.library.list(), Vector.empty, "add took a layout file as a diagram")
  }

  // The layout file keeps the full name of its diagram (`arch.dot.layout.json`, ADR 0004). The old name
  // (`arch.layout.json`) is above.
  tmp.test("add of the layout file with the full name of its diagram is exit 4, and adds nothing") { dir =>
    arch(dir)
    write(dir, "arch.dot.layout.json", "{\"version\": 1, \"nodes\": {}}")
    val r = Run(dir)
    assertEquals(r("add", "arch.dot.layout.json"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("layout file"), r.stderr)
    assertEquals(r.library.list(), Vector.empty, "add took a layout file as a diagram")
  }

  tmp.test("remove takes a diagram out of the library, and the file stays") { dir =>
    val f = arch(dir)
    Run(dir)("tag", "arch.dot", "x")
    val r = Run(dir)
    assertEquals(r("remove", "arch.dot"), ExitCode.Ok, r.stderr)
    assertEquals(r.entry(f), None)
    assertEquals(Files.readString(f), Arch)
    val again = Run(dir)
    assertEquals(again("remove", "arch.dot", "--json"), ExitCode.Ok, again.stderr)
    assertEquals(again.json.arr.head("removed").bool, false)
  }

  tmp.test("remove works on an entry whose file is missing") { dir =>
    val f    = arch(dir)
    val path = f.toRealPath().toString
    Run(dir)("add", "arch.dot")
    Files.delete(f)
    val r = Run(dir)
    assertEquals(r("remove", "arch.dot"), ExitCode.Ok, r.stderr)
    assertEquals(r.library.get(path).isLeft, true)
  }

  tmp.test("a metadata command names the file by its canonical path") { dir =>
    val f = arch(dir)
    Files.createDirectories(dir.resolve("sub"))
    val r = Run(dir)
    assertEquals(r("tag", "sub/../arch.dot", "x"), ExitCode.Ok, r.stderr)
    assertEquals(r.library.list().map(_.path), Vector(f.toRealPath().toString))
  }

  // ---------------------------------------------------------- migration

  /** Write an old record into `diagrams/`, in the shape of the old writer
    * (gx-core `LegacyRecordSpec` pins it). `origin` is a `file:` URI.
    */
  private def oldRecord(dir: Path, id: String, text: String, origin: Option[String] = None,
                        hidden: Set[String] = Set.empty): Unit =
    val diagrams = GxHome.libraryDir(dir.resolve("gx-home")).resolve("diagrams")
    Files.createDirectories(diagrams)
    val json = ujson.Obj(
      "id"     -> ujson.Obj("value" -> id),
      "name"   -> id,
      "folder" -> ujson.Obj("segments" -> ujson.Arr()),
      "format" -> "DOT",
      "text"   -> text,
      "binding" -> origin.fold(ujson.Null)(o => ujson.Obj("origin" -> o, "mode" -> "Pull", "baseHash" -> "00", "lastSyncAt" -> 1)),
      "metadata"  -> (if hidden.isEmpty then ujson.Obj() else ujson.Obj("hiddenElements" -> ujson.Arr.from(hidden.toSeq.sorted))),
      "createdAt" -> 1,
      "updatedAt" -> 1
    )
    Files.writeString(diagrams.resolve(s"$id.json"), ujson.write(json, indent = 2))

  tmp.test("the migration runs once, before the first library command, and reports to stderr") { dir =>
    oldRecord(dir, "Notes", "digraph Notes { x }")
    val r = Run(dir)
    assertEquals(r("ls", "--json"), ExitCode.Ok, r.stderr)
    assert(Files.isDirectory(metadataDir(dir)), "ls did not run the migration")
    assert(r.stderr.contains("Notes"), r.stderr)
    val made = dir.resolve("diagrams").resolve("Notes.dot")
    assertEquals(Files.readString(made), "digraph Notes { x }")
    assertEquals(r.json.arr.map(_("path").str).toVector, Vector(made.toRealPath().toString))

    val again = Run(dir)
    assertEquals(again("ls"), ExitCode.Ok, again.stderr)
    assertEquals(again.stderr, "", "the migration ran a second time")
  }

  tmp.test("the metadata of a record with a file moves to that file") { dir =>
    val f = arch(dir)
    oldRecord(
      dir,
      "arch",
      Arch,
      origin = Some(FileOrigins.originOf(f, dir).value),
      hidden = Set("node:api")
    )
    val r = Run(dir)
    assertEquals(r("info", "arch.dot", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json("inLibrary").bool, true)
    assertEquals(r.json("hidden").arr.map(_.str).toVector, Vector("api"))
  }

  tmp.test("only a library command runs the migration") { dir =>
    oldRecord(dir, "Notes", "digraph Notes { x }")
    arch(dir)
    for args <- Seq(
        Seq("help"),
        Seq("--version"),
        Seq("skill"),
        Seq("nodes", "arch.dot"),
        Seq("arrows", "arch.dot"),
        Seq("groups", "arch.dot"),
        Seq("attrs", "arch.dot", "api"),
        Seq("set", "arch.dot", "api", "color=red"),
        Seq("run", "arch.dot", "list-nodes"),
        Seq("frobnicate")
      )
    do
      Run(dir)(args*)
      assert(!Files.exists(metadataDir(dir)), s"'${args.mkString(" ")}' ran the migration")
    assert(!Files.exists(dir.resolve("diagrams")), "a command that touches only the file wrote a new diagram")

    for args <- Seq(
        Seq("status"),
        Seq("ls"),
        Seq("info", "arch.dot"),
        Seq("add", "arch.dot"),
        Seq("remove", "arch.dot"),
        Seq("hide", "arch.dot", "api"),
        Seq("unhide", "arch.dot", "api"),
        Seq("collapse", "arch.dot", "cluster_svc"),
        Seq("expand", "arch.dot", "--all"),
        Seq("tag", "arch.dot", "x"),
        Seq("untag", "arch.dot", "x"),
        Seq("note", "arch.dot", "n"),
        Seq("lock", "arch.dot"),
        Seq("unlock", "arch.dot")
      )
    do
      // Each library command starts with the old records and no metadata/.
      if Files.exists(metadataDir(dir)) then
        Files.walk(metadataDir(dir)).sorted(java.util.Comparator.reverseOrder()).forEach(Files.deleteIfExists(_))
      val c = Run(dir)
      assertEquals(c(args*), ExitCode.Ok, s"${args.mkString(" ")}: ${c.stderr}")
      assert(Files.isDirectory(metadataDir(dir)), s"'${args.mkString(" ")}' did not run the migration")
  }

  // ------------------------------------------------------------- desktop

  tmp.test("open sends `show` with the canonical path of the file") { dir =>
    val f = arch(dir)
    val r = Run(dir, answer = (_, _) => Right(ujson.Obj("focused" -> true)))
    assertEquals(r("open", "./arch.dot"), ExitCode.Ok, r.stderr)
    val (method, params) = r.sent.headOption.getOrElse(fail("nothing was sent"))
    assertEquals(method, "show")
    assertEquals(params("target")("kind").str, "file")
    assertEquals(params("target")("path").str, f.toRealPath().toString)
    assert(r.stdout.contains("showing"), r.stdout)

    val j = Run(dir, answer = (_, _) => Right(ujson.Obj("focused" -> true)))
    assertEquals(j("open", "arch.dot", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json("path").str, f.toRealPath().toString)
    assertEquals(j.json("focused").bool, true)
  }

  tmp.test("open with no desktop is exit 2, and says that each other command works") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("open", "arch.dot"), ExitCode.NeedsDesktop)
    assert(r.stderr.contains("no desktop is running"), r.stderr)
    assert(r.stderr.contains("every other gx command works without it"), r.stderr)
  }

  tmp.test("open says so when there was no window to raise") { dir =>
    arch(dir)
    val r = Run(dir, answer = (_, _) => Right(ujson.Obj("focused" -> false)))
    assertEquals(r("open", "arch.dot"), ExitCode.Ok, r.stderr)
    assert(r.stderr.contains("no window to raise"), r.stderr)
  }

  tmp.test("a desktop with no window is exit 2, and a refusal of the desktop is exit 4") { dir =>
    arch(dir)
    val w = Run(dir, answer = (_, _) => Left(ChannelError.Rpc("NO_WINDOW", "no window", ujson.Obj())))
    assertEquals(w("open", "arch.dot"), ExitCode.NeedsDesktop)
    assert(!w.stderr.contains("refused"), w.stderr)
    val d = Run(dir, answer = (_, _) => Left(ChannelError.Rpc("WATCH_FAILED", "blocked by denylist", ujson.Obj())))
    assertEquals(d("open", "arch.dot"), ExitCode.InvalidPathOrPolicy)
    assert(d.stderr.contains("blocked by denylist"), d.stderr)
  }

  tmp.test("open of a file that does not exist is exit 4, and nothing goes to the desktop") { dir =>
    val r = Run(dir, answer = (_, _) => Right(ujson.Obj("focused" -> true)))
    assertEquals(r("open", "nope.dot"), ExitCode.InvalidPathOrPolicy)
    assert(r.sent.isEmpty)
  }

  tmp.test("select resolves the names against the file, and sends the refs and the path") { dir =>
    val f = arch(dir)
    val r = Run(dir, answer = (_, _) => Right(ujson.Null))
    assertEquals(r("select", "arch.dot", "api", "api..db"), ExitCode.Ok, r.stderr)
    val (method, params) = r.sent.headOption.getOrElse(fail("nothing was sent"))
    assertEquals(method, "live-view")
    assertEquals(params("command").str, "select")
    val targets = params("params")("targets").arr.map(_.str).toVector
    assert(targets.contains("node:api") && targets.exists(_.startsWith("arrow:")), targets.toString)
    assertEquals(params("params")("path").str, f.toRealPath().toString)

    val j = Run(dir, answer = (_, _) => Right(ujson.Null))
    assertEquals(j("select", "arch.dot", "api", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json("selected").arr.map(_.str).toVector, Vector("node:api"))
    assertEquals(j.json("path").str, f.toRealPath().toString)
  }

  tmp.test("select of a name that names nothing is exit 4, and nothing goes to the desktop") { dir =>
    arch(dir)
    val r = Run(dir, answer = (_, _) => Right(ujson.Null))
    assertEquals(r("select", "arch.dot", "nope"), ExitCode.InvalidPathOrPolicy)
    assert(r.sent.isEmpty)
  }

  tmp.test("select with no desktop, or with nothing on the screen, is exit 2") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("select", "arch.dot", "api"), ExitCode.NeedsDesktop)
    assert(r.stderr.contains("no desktop is running"), r.stderr)
    val n = Run(dir, answer = (_, _) => Left(ChannelError.Rpc("NO_LIVE_VIEW", "the desktop has none open", ujson.Obj())))
    assertEquals(n("select", "arch.dot", "api"), ExitCode.NeedsDesktop)
    assert(n.stderr.contains("none open"), n.stderr)
  }

  /** A desktop that refuses a live view command for a different diagram, as
    * the page does (`LiveViewCommands`).
    */
  private def showing(onScreen: String): (String, ujson.Obj) => Either[ChannelError, ujson.Value] =
    (_, frame) =>
      val path = frame("params").obj.get("path").flatMap(_.strOpt).getOrElse("")
      if path == onScreen then Right(ujson.Null)
      else Left(ChannelError.Rpc("VIEW_REJECTED", s"the desktop shows $onScreen, not $path", ujson.Obj()))

  tmp.test("select for a diagram that is not on the screen is exit 4, and says what is on the screen and what to do") {
    dir =>
      val f = arch(dir).toRealPath().toString
      val r = Run(dir, answer = showing("/w/other.dot"))
      assertEquals(r("select", "arch.dot", "api"), ExitCode.InvalidPathOrPolicy, r.stderr)
      assert(r.stderr.contains("the desktop shows /w/other.dot, not " + f), r.stderr)
      assert(r.stderr.contains("gx open " + f), r.stderr)
      assertEquals(r.stdout, "")
      val ok = Run(dir, answer = showing(f))
      assertEquals(ok("select", "arch.dot", "api"), ExitCode.Ok, ok.stderr)
  }

  tmp.test("fit for a diagram that is not on the screen is exit 4, and says what is on the screen") { dir =>
    val f = arch(dir).toRealPath().toString
    val r = Run(dir, answer = (_, _) => Left(ChannelError.Rpc("VIEW_REJECTED", "the desktop shows an example (\"Logo\"), not " + f, ujson.Obj())))
    assertEquals(r("fit", "arch.dot"), ExitCode.InvalidPathOrPolicy, r.stderr)
    assert(r.stderr.contains("an example (\"Logo\")"), r.stderr)
    assert(r.stderr.contains("gx open " + f), r.stderr)
  }

  /** The answer of the page to `what-is-selected`. */
  private def selectionAnswer(path: Option[String], shows: String, refs: String*): ujson.Value =
    ujson.Obj("path" -> path.fold(ujson.Null)(ujson.Str(_)), "shows" -> shows, "selection" -> ujson.Arr.from(refs))

  tmp.test("selection prints the names of the selected elements and the path of the file") { dir =>
    val f        = arch(dir).toRealPath().toString
    val arrowRef = Run(dir).pipe(a => { a("arrows", "arch.dot", "--json"); a.json.arr.find(_("name").str == "api..db").get("ref").str })
    val answer   = selectionAnswer(Some(f), f, "node:api", arrowRef)
    val r        = Run(dir, answer = (_, _) => Right(answer))
    assertEquals(r("selection"), ExitCode.Ok, r.stderr)
    assertEquals(r.sent.head._1, "live-view")
    assertEquals(r.sent.head._2("command").str, "what-is-selected")
    assertEquals(r.lines, Vector(s"$f  selected: api, api..db"))
    val j = Run(dir, answer = (_, _) => Right(answer))
    assertEquals(j("selection", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json, ujson.Obj("path" -> f, "selection" -> ujson.Arr("api", "api..db"), "board" -> ujson.Null))
    val e = Run(dir, answer = (_, _) => Right(selectionAnswer(Some(f), f)))
    assertEquals(e("selection"), ExitCode.Ok, e.stderr)
    assertEquals(e.lines, Vector(s"$f  nothing selected"))
  }

  tmp.test("selection says so when the screen shows no file, and gives the refs") { dir =>
    val answer = selectionAnswer(None, "an example (\"Logo\")", "node:a")
    val r      = Run(dir, answer = (_, _) => Right(answer))
    assertEquals(r("selection"), ExitCode.Ok, r.stderr)
    assert(r.stderr.contains("the desktop shows an example (\"Logo\")"), r.stderr)
    assert(r.stderr.contains("not a file"), r.stderr)
    assertEquals(r.lines, Vector("selected: node:a"))
    val j = Run(dir, answer = (_, _) => Right(answer))
    assertEquals(j("selection", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json, ujson.Obj("path" -> ujson.Null, "selection" -> ujson.Arr("node:a"), "board" -> ujson.Null))
  }

  tmp.test("selection gives the refs when gx cannot read the file on the screen") { dir =>
    val gone = dir.resolve("gone.dot").toString
    val r    = Run(dir, answer = (_, _) => Right(selectionAnswer(Some(gone), gone, "node:a")))
    assertEquals(r("selection", "--json"), ExitCode.Ok, r.stderr)
    assert(r.stderr.contains(gone), r.stderr)
    assertEquals(r.json, ujson.Obj("path" -> gone, "selection" -> ujson.Arr("node:a"), "board" -> ujson.Null))
  }

  tmp.test("selection gives the refs when the desktop sends a path that no file can have") { dir =>
    val r = Run(dir, answer = (_, _) => Right(selectionAnswer(Some(UnusablePath), UnusablePath, "node:a")))
    assertEquals(r("selection", "--json"), ExitCode.Ok, r.stderr)
    assert(r.stderr.contains("The selection is in the ref spelling"), r.stderr)
    assertEquals(r.json, ujson.Obj("path" -> UnusablePath, "selection" -> ujson.Arr("node:a"), "board" -> ujson.Null))
  }

  tmp.test("selection with nothing on the screen is exit 2, as before") { dir =>
    val n = Run(dir, answer = (_, _) => Left(ChannelError.Rpc("NO_LIVE_VIEW", "no diagram is open", ujson.Obj())))
    assertEquals(n("selection"), ExitCode.NeedsDesktop)
    assert(n.stderr.contains("no diagram is open"), n.stderr)
  }

  tmp.test("selection refuses an answer that it cannot read, and says to use one version of the desktop and gx") { dir =>
    val r = Run(dir, answer = (_, _) => Right(ujson.Arr("node:a")))
    assertEquals(r("selection"), ExitCode.Unknown, r.stderr)
    assert(r.stderr.contains("same version"), r.stderr)
  }

  tmp.test("fit sends reset-view with the path") { dir =>
    val f = arch(dir)
    val r = Run(dir, answer = (_, _) => Right(ujson.Null))
    assertEquals(r("fit", "arch.dot"), ExitCode.Ok, r.stderr)
    assertEquals(r.sent.head._2("command").str, "reset-view")
    assertEquals(r.sent.head._2("params")("path").str, f.toRealPath().toString)
    val j = Run(dir, answer = (_, _) => Right(ujson.Null))
    assertEquals(j("fit", "arch.dot", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json("path").str, f.toRealPath().toString)
  }

  // -------------------------------------------------------------- status

  tmp.test("status reports the library and a missing desktop, and exits 0") { dir =>
    arch(dir)
    Run(dir)("add", "arch.dot")
    val r = Run(dir)
    assertEquals(r("status"), ExitCode.Ok, r.stderr)
    assert(r.stdout.contains(metadataDir(dir).toString), r.stdout)
    assert(r.stdout.contains("diagrams: 1"), r.stdout)
    assert(r.stdout.contains("not running"), r.stdout)
    val j = Run(dir)
    assertEquals(j("status", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json("diagrams").num.toInt, 1)
    assertEquals(j.json("desktopRunning").bool, false)
  }

  tmp.test("status counts an entry whose path no file can have as missing, and exits 0") { dir =>
    arch(dir)
    Run(dir)("add", "arch.dot")
    putUnusable(dir)
    val j = Run(dir)
    assertEquals(j("status", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json("diagrams").num.toInt, 2)
    assertEquals(j.json("missing").num.toInt, 1)
  }

  tmp.test("status says what the desktop is watching, with a plural that is a plural") { dir =>
    def withWatches(n: Int) =
      Right(ujson.Obj("running" -> true, "watches" -> ujson.Arr.from((1 to n).map(i => ujson.Obj("path" -> s"/tmp/$i.dot")))))
    val none = Run(dir, answer = (_, _) => withWatches(0))
    none("status")
    assert(none.stdout.contains("running (watching nothing)"), none.stdout)
    val one = Run(dir, answer = (_, _) => withWatches(1))
    one("status")
    assert(one.stdout.contains("running (watching 1 file)"), one.stdout)
    val two = Run(dir, answer = (_, _) => withWatches(2))
    two("status")
    assert(two.stdout.contains("running (watching 2 files)"), two.stdout)
  }

  tmp.test("a starting desktop is starting, not missing") { dir =>
    val r = Run(dir, answer = (_, _) => Right(ujson.Obj("running" -> false, "state" -> "starting", "watches" -> ujson.Arr())))
    assertEquals(r("status"), ExitCode.Ok, r.stderr)
    assert(r.stdout.contains("starting"), r.stdout)
    assert(!r.stdout.contains("not running"), r.stdout)
    val j = Run(dir, answer = (_, _) => Right(ujson.Obj("running" -> false, "state" -> "starting", "watches" -> ujson.Arr())))
    j("status", "--json")
    assertEquals(j.json("desktopStarting").bool, true)
    assertEquals(j.json("desktopRunning").bool, false)
  }

  // --------------------------------------------------------------- watch

  tmp.test("watch streams a change to stdout with no desktop") { dir =>
    val f = write(dir, "gen.dot", "digraph { v1 }")
    val w = Run(dir, duringWatch = () => Files.writeString(f, "digraph { v2 }"))
    assertEquals(w("watch", "gen.dot", "--interval", "1"), ExitCode.Ok, w.stderr)
    assert(w.stdout.contains("changed"), s"stdout=${w.stdout} stderr=${w.stderr}")
    assert(w.stdout.contains(f.toRealPath().toString), w.stdout)
  }

  tmp.test("watch --json prints one JSON object per line") { dir =>
    val f = write(dir, "gen.dot", "digraph { v1 }")
    val w = Run(dir, duringWatch = () => Files.writeString(f, "digraph { v2 }"))
    w("watch", "gen.dot", "--json", "--interval", "1")
    assert(w.stdout.contains("\"event\":\"changed\""), w.stdout)
    ujson.read(w.stdout.linesIterator.next())
  }

  tmp.test("watch reports a deleted file") { dir =>
    val f = write(dir, "gen.dot", "digraph { v1 }")
    val w = Run(dir, duringWatch = () => Files.deleteIfExists(f))
    assertEquals(w("watch", "gen.dot", "--interval", "1"), ExitCode.Ok, w.stderr)
    assert(w.stdout.contains("deleted"), w.stdout)
  }

  // `--interval 0` gave `sleep(0)` and a debounce of 0, so the loop polled
  // each file with no pause and used one CPU core at 100%.
  tmp.test("watch refuses an interval of 0") { dir =>
    write(dir, "gen.dot", "digraph { v1 }")
    val w = Run(dir)
    assertEquals(w("watch", "gen.dot", "--interval", "0"), ExitCode.Usage, w.stderr)
    assert(w.stderr.contains("--interval"), w.stderr)
    assert(!w.stderr.contains("watching "), w.stderr)
  }

  tmp.test("watch with no file is a usage error, and watch refuses a denied path") { dir =>
    val r = Run(dir)
    assertEquals(r("watch"), ExitCode.Usage)
    val secret = Files.createDirectories(dir.resolve("secrets"))
    Files.writeString(secret.resolve("a.dot"), "x")
    val d   = Run(dir)
    val env = d.env.copy(policy = AccessPolicy(Nil, List(secret)))
    assertEquals(Cli.run(Vector("watch", "secrets/a.dot"), env), ExitCode.InvalidPathOrPolicy)
    assert(!d.stderr.contains("watching "), d.stderr)
  }

  // ------------------------------------------------------ removed commands

  for name <- CliSpec.GoneCommands do
    tmp.test(s"'$name' is gone: exit 1, and one line names the replacement") { dir =>
      arch(dir)
      val r = Run(dir, answer = (_, _) => Right(ujson.Null))
      assertEquals(r(name, "arch.dot", "x"), ExitCode.Usage)
      val lines = r.stderr.linesIterator.toVector
      assertEquals(lines.size, 1, r.stderr)
      assert(lines.head.startsWith(s"gx: '$name' is gone; "), lines.head)
      assert(lines.head.contains("gx help"), lines.head)
      assert(r.sent.isEmpty, "a removed command reached the desktop")
      assert(!Files.exists(metadataDir(dir)), "a removed command ran the migration")
    }

  tmp.test("'run' names a verb that replaces it") { dir =>
    val r = Run(dir)
    r("run", "arch.dot", "list-nodes")
    assertEquals(r.stderr.trim, "gx: 'run' is gone; use a verb such as 'gx set <file> …' (see 'gx help')")
  }

  tmp.test("a removed flag is a usage error with one line that names what to do") { dir =>
    val f = arch(dir)
    for args <- Seq(
        Seq("set", "arch.dot", "--stdin"),
        Seq("set", "arch.dot", "--text", "digraph {}"),
        Seq("ls", "--folder", "/x"),
        Seq("open", "arch.dot", "--loose"),
        Seq("nodes", "arch.dot", "--mode", "pull"),
        Seq("set", "arch.dot", "api", "color=red", "--base", "00"),
        Seq("tag", "arch.dot", "x", "--params", "{}")
      )
    do
      val r = Run(dir)
      assertEquals(r(args*), ExitCode.Usage, args.mkString(" "))
      val lines = r.stderr.linesIterator.toVector
      assertEquals(lines.size, 1, r.stderr)
      assert(lines.head.contains("is gone"), lines.head)
    assertEquals(Files.readString(f), Arch)
  }

  tmp.test("an unknown flag is refused, and the message names the flags that the command takes") { dir =>
    arch(dir)
    val r = Run(dir)
    assertEquals(r("nodes", "arch.dot", "--frob"), ExitCode.Usage)
    assert(r.stderr.contains("--frob"), r.stderr)
    assert(r.stderr.contains("--json"), r.stderr)
  }

  // -------------------------------------------------------------- basics

  tmp.test("no arguments prints the usage and exits 1, help exits 0") { dir =>
    val r = Run(dir)
    assertEquals(r(), ExitCode.Usage)
    assert(r.stdout.contains("gx set     <file> <element>... <name>=<value>..."), r.stdout)
    val h = Run(dir)
    assertEquals(h("help"), ExitCode.Ok)
    assertEquals(Run(dir)("--help"), ExitCode.Ok)
  }

  tmp.test("an unknown command is refused, not ignored") { dir =>
    val r = Run(dir)
    assertEquals(r("frobnicate"), ExitCode.Usage)
    assert(r.stderr.contains("unknown command 'frobnicate'"), r.stderr)
    assert(r.stderr.contains("gx help"), r.stderr)
  }

  tmp.test("the usage names each command of the plan, and no removed one") { dir =>
    val r = Run(dir)
    r("help")
    for command <- Seq(
        "nodes", "arrows", "groups", "attrs", "set", "reset", "group", "ungroup", "combine-record",
        "split-record", "transpose-record", "hide", "unhide", "collapse", "expand", "tag", "untag", "note",
        "lock", "unlock", "info", "ls", "add", "remove", "open", "select", "selection", "fit", "status", "watch",
        "skill"
      )
    do assert(r.stdout.contains(s"gx $command"), s"the usage does not name $command")
    for gone <- Seq("gx import", "gx get", "gx bind", "gx sync", "gx run", "gx view", "--mode") do
      assert(!r.stdout.contains(gone), s"the usage still names $gone")
  }

  // --------------------------------------------------------------- skill

  tmp.test("skill prints a location and an instruction, and writes nothing") { dir =>
    val r = Run(dir)
    assertEquals(r("skill"), ExitCode.Ok, r.stderr)
    assert(r.stdout.contains(SkillLocation.File), r.stdout)
    assert(r.stdout.contains("Tell your coding agent"), r.stdout)
    assert(!Files.exists(dir.resolve(SkillLocation.File)), "skill must not install anything")
  }

  tmp.test("skill --json is machine-readable and says whether it is pinned") { dir =>
    val r = Run(dir)
    assertEquals(r("skill", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json("skill").str, SkillLocation.Name)
    assert(r.json("raw").str.endsWith(SkillLocation.File), r.json("raw").str)
    r.json("pinned").bool
  }

  tmp.test("skill takes an explicit version and pins to that tag") { dir =>
    val r = Run(dir)
    assertEquals(r("skill", "0.9.4", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json("ref").str, "v0.9.4")
    assertEquals(r.json("pinned").bool, true)
  }

  tmp.test("skill refuses something that is not a version, and will not guess between --latest and a version") { dir =>
    val r = Run(dir)
    assertEquals(r("skill", "yesterday"), ExitCode.Usage)
    assert(r.stderr.contains("not a version"), r.stderr)
    val b = Run(dir)
    assertEquals(b("skill", "0.9.4", "--latest"), ExitCode.Usage)
    assert(b.stderr.contains("pick one"), b.stderr)
  }

  tmp.test("skill --latest is the branch tip, and not pinned") { dir =>
    val r = Run(dir)
    assertEquals(r("skill", "--latest", "--json"), ExitCode.Ok, r.stderr)
    assertEquals(r.json("ref").str, SkillLocation.DefaultBranch)
    assertEquals(r.json("pinned").bool, false)
  }

  test("a released version resolves to its tag; a dev build falls back to the tip") {
    val release = SkillLocation.resolve(None, latest = false, running = "0.9.4")
    assertEquals(release.map(_.ref), Right("v0.9.4"))
    assertEquals(release.map(_.pinned), Right(true))

    val dev = SkillLocation.resolve(None, latest = false, running = "0.9.3+13-2b8d0a46+20260730-2334")
    assertEquals(dev.map(_.ref), Right(SkillLocation.DefaultBranch))
    assertEquals(dev.map(_.pinned), Right(false))
    assertEquals(SkillLocation.baseRelease("0.9.3+13-2b8d0a46+20260730-2334"), Some("0.9.3"))
  }

  test("a version given with the tag's own 'v' is accepted") {
    val found = SkillLocation.resolve(Some("v1.2.3"), latest = false, running = "0.9.4")
    assertEquals(found.map(_.ref), Right("v1.2.3"))
  }

  /** The path `gx skill` advertises has to be the path the skill is actually
    * at, or every URL the command prints is a 404.
    */
  test("the advertised location exists in this repository") {
    val root  = repoRoot()
    val skill = root.resolve(SkillLocation.File)
    assert(Files.exists(skill), s"gx skill points at ${SkillLocation.File}, which does not exist")
    for name <- SkillLocation.SupportingFiles do
      val f = root.resolve(SkillLocation.Directory).resolve(name)
      assert(Files.exists(f), s"SKILL.md links $name, which does not exist")
    val linked = """\]\(([a-z-]+\.md)\)""".r.findAllMatchIn(Files.readString(skill)).map(_.group(1)).toSet
    assertEquals(linked, SkillLocation.SupportingFiles.toSet, "SKILL.md links a file that SupportingFiles does not name")
  }

  /** Only the six fields the Agent Skills spec allows. */
  test("the skill's frontmatter is portable") {
    val allowed = Set("allowed-tools", "compatibility", "description", "license", "metadata", "name")
    val lines   = Files.readAllLines(repoRoot().resolve(SkillLocation.File)).asScala.toVector
    assertEquals(lines.headOption, Some("---"), "SKILL.md must open with YAML frontmatter")

    val body = lines.drop(1)
    val end  = body.indexOf("---")
    assert(end > 0, "the frontmatter is not closed")

    val keys = body.take(end).filterNot(_.startsWith(" ")).filter(_.contains(":")).map(_.takeWhile(_ != ':'))
    val bad  = keys.filterNot(allowed.contains)
    assertEquals(bad, Vector.empty[String], s"non-portable frontmatter key(s): ${bad.mkString(", ")}")
    assert(keys.contains("name"), "SKILL.md needs a name")
    assert(
      body.take(end).contains(s"name: ${SkillLocation.Name}"),
      s"the skill's name must match its directory (${SkillLocation.Name})"
    )
  }

  /** The skill teaches the commands of this binary. A removed command in it
    * sends an agent to a dead end. Only the table of removed commands can
    * name them.
    */
  test("the skill files name no removed command") {
    val dir = repoRoot().resolve(SkillLocation.Directory)
    for file <- SkillLocation.File.split('/').lastOption.toSeq ++ SkillLocation.SupportingFiles do
      val text = Files.readString(dir.resolve(file)).split("## Removed commands").head
      for gone <- Seq("gx import", "gx get", "gx bind", "gx unbind", "gx sync", "gx run", "gx view", "--mode", "--params") do
        assert(!text.contains(gone), s"$file still names '$gone'")
  }

  // -------------------------------------------------------------- boards

  /** A board file (ADR 0003) with one item. gx does not read a board as a
    * diagram, but it keeps a board in the library, and the desktop shows it.
    */
  private def plan(dir: Path): Path =
    write(dir, "plan.gxboard", """{ "version": 1, "items": [ { "id": "arch", "location": "arch.dot", "x": 0, "y": 0 } ] }""")

  /** Each command that reads a board as a diagram. */
  private def DiagramCommands: Seq[Seq[String]] = Seq(
    Seq("nodes", "plan.gxboard"),
    Seq("arrows", "plan.gxboard", "--json"),
    Seq("groups", "plan.gxboard"),
    Seq("attrs", "plan.gxboard", "arch"),
    Seq("set", "plan.gxboard", "arch", "color=red"),
    Seq("reset", "plan.gxboard", "arch"),
    Seq("group", "plan.gxboard", "arch"),
    Seq("ungroup", "plan.gxboard", "arch"),
    Seq("combine-record", "plan.gxboard", "a", "b"),
    Seq("split-record", "plan.gxboard", "arch"),
    Seq("transpose-record", "plan.gxboard", "arch"),
    Seq("hide", "plan.gxboard", "arch"),
    Seq("unhide", "plan.gxboard", "arch"),
    Seq("unhide", "plan.gxboard", "--all"),
    Seq("collapse", "plan.gxboard", "arch"),
    Seq("expand", "plan.gxboard", "--all"),
    Seq("select", "plan.gxboard", "arch")
  )

  tmp.test("a diagram command refuses a board file: exit 4, a message that says what to do, and no change") { dir =>
    arch(dir)
    val board = plan(dir)
    val bytes = Files.readString(board)
    for args <- DiagramCommands do
      val r = Run(dir, answer = (_, _) => Right(ujson.Null))
      assertEquals(r(args*), ExitCode.InvalidPathOrPolicy, s"${args.mkString(" ")}: ${r.stderr}")
      assert(r.stderr.contains("is a board, not a diagram"), s"${args.mkString(" ")}: ${r.stderr}")
      assert(r.stderr.contains("gx open " + board.toRealPath()), s"${args.mkString(" ")}: ${r.stderr}")
      // Before, gx parsed the board as DOT and gave "Expected graphP".
      assert(!r.stderr.contains("graphP"), s"${args.mkString(" ")}: ${r.stderr}")
      assertEquals(r.stdout, "", args.mkString(" "))
      assert(r.sent.isEmpty, s"${args.mkString(" ")} sent ${r.sent}")
      assertEquals(Files.readString(board), bytes, s"${args.mkString(" ")} changed the board file")
      assertEquals(r.entry(board), None, s"${args.mkString(" ")} made an entry")
  }

  tmp.test("the check of a board file looks at the extension, also in capitals") { dir =>
    write(dir, "PLAN.GXBOARD", "{}")
    val r = Run(dir)
    assertEquals(r("nodes", "PLAN.GXBOARD"), ExitCode.InvalidPathOrPolicy)
    assert(r.stderr.contains("is a board, not a diagram"), r.stderr)
  }

  tmp.test("ls marks a board, and --json gives the kind of each entry") { dir =>
    val a = arch(dir).toRealPath().toString
    val b = plan(dir).toRealPath().toString
    Run(dir)("add", "arch.dot", "plan.gxboard")
    Run(dir)("tag", "plan.gxboard", "q3")
    val r = Run(dir)
    assertEquals(r("ls"), ExitCode.Ok, r.stderr)
    assert(r.lines.contains(s"$b  board  tags: q3"), r.stdout)
    assert(r.lines.contains(a), r.stdout)
    val j = Run(dir)
    assertEquals(j("ls", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json.arr.map(e => e("path").str -> e("kind").str).toMap, Map(a -> "diagram", b -> "board"))
  }

  tmp.test("status counts the boards apart from the diagrams") { dir =>
    arch(dir)
    plan(dir)
    Run(dir)("add", "arch.dot", "plan.gxboard")
    val r = Run(dir)
    assertEquals(r("status"), ExitCode.Ok, r.stderr)
    assert(r.stdout.contains("diagrams: 1"), r.stdout)
    assert(r.stdout.contains("boards:   1"), r.stdout)
    val j = Run(dir)
    assertEquals(j("status", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json("diagrams").num.toInt, 1)
    assertEquals(j.json("boards").num.toInt, 1)
  }

  tmp.test("lock refuses a board, because the desktop does not read a lock for a board") { dir =>
    val board = plan(dir)
    val r     = Run(dir)
    assertEquals(r("lock", "plan.gxboard"), ExitCode.InvalidPathOrPolicy, r.stderr)
    assert(r.stderr.contains("is a board"), r.stderr)
    assertEquals(r.entry(board), None, "lock made an entry")
    // unlock removes a lock, so it is safe on each file.
    val u = Run(dir)
    assertEquals(u("unlock", "plan.gxboard"), ExitCode.Ok, u.stderr)
  }

  tmp.test("tag, note, info, add, remove and open work on a board") { dir =>
    val board = plan(dir).toRealPath().toString
    for args <- Seq(
        Seq("add", "plan.gxboard"),
        Seq("tag", "plan.gxboard", "q3"),
        Seq("note", "plan.gxboard", "the plan"),
        Seq("info", "plan.gxboard"),
        Seq("untag", "plan.gxboard", "q3"),
        Seq("remove", "plan.gxboard")
      )
    do
      val r = Run(dir)
      assertEquals(r(args*), ExitCode.Ok, s"${args.mkString(" ")}: ${r.stderr}")
    val o = Run(dir, answer = (_, _) => Right(ujson.Obj("focused" -> true)))
    assertEquals(o("open", "plan.gxboard"), ExitCode.Ok, o.stderr)
    assertEquals(o.sent.head._2("target")("path").str, board)
  }

  tmp.test("fit of a board sends the path of the board") { dir =>
    val board = plan(dir).toRealPath().toString
    val r     = Run(dir, answer = showing(board))
    assertEquals(r("fit", "plan.gxboard"), ExitCode.Ok, r.stderr)
    assertEquals(r.sent.head._2("command").str, "reset-view")
    assertEquals(r.sent.head._2("params")("path").str, board)
  }

  tmp.test("selection with a board on the screen names the board, and says how to select") { dir =>
    val board  = plan(dir).toRealPath().toString
    val answer = ujson.Obj("path" -> ujson.Null, "shows" -> s"the board $board", "selection" -> ujson.Arr(), "board" -> board)
    val r      = Run(dir, answer = (_, _) => Right(answer))
    assertEquals(r("selection"), ExitCode.Ok, r.stderr)
    assertEquals(r.lines, Vector("nothing selected"))
    assert(r.stderr.contains(s"the desktop shows the board $board"), r.stderr)
    assert(r.stderr.contains("gx open <file>"), r.stderr)
    // A board has no elements, so there is no ref spelling to warn about.
    assert(!r.stderr.contains("ref spelling"), r.stderr)
    val j = Run(dir, answer = (_, _) => Right(answer))
    assertEquals(j("selection", "--json"), ExitCode.Ok, j.stderr)
    assertEquals(j.json, ujson.Obj("path" -> ujson.Null, "selection" -> ujson.Arr(), "board" -> board))
  }

  private def repoRoot(): Path =
    Iterator
      .iterate(Paths.get(sys.props.getOrElse("user.dir", ".")).toAbsolutePath)(_.getParent)
      .takeWhile(_ != null)
      .find(p => Files.exists(p.resolve("build.sbt")))
      .getOrElse(fail("could not find the repository root"))

object CliSpec:
  /** The commands that plan §2 removes. */
  val GoneCommands: Seq[String] = Seq(
    "import", "get", "bind", "unbind", "sync", "run", "view", "session", "push-text", "unset",
    "rename-diagram", "move-to-folder"
  )
