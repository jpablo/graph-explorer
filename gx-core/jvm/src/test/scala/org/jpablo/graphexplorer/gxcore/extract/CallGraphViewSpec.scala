package org.jpablo.graphexplorer.gxcore.extract

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.gxcore.command.DiagramText
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{AttributeId, NodeId}
import org.jpablo.graphexplorer.viewer.notation.CallGraph

/** The call graph extractor: the facts of the TASTy inspector in, a DOT file in the call graph notation out. */
class CallGraphViewSpec extends FunSuite:

  /** Facts in the form of the inspector, with the names that Scala 3.7.1 gives:
    *
    *   - `p.Main$.main` calls `p.Api$.handle`, which calls the abstract `p.Service.run`.
    *   - `p.ServiceImpl.run` overrides `p.Service.run`. It calls the top-level `p.helper` of `Util.scala` twice, and
    *     it reads the val `p.Config$.timeout`.
    *   - `p.helper` calls itself.
    *   - The class `p.Box` and its companion object each have a `size`.
    *   - `q.Other$.unused` has no reference.
    */
  private val factsText =
    """N	p.Main$.main	def	p.Main$	object	p	src/p/Main.scala:3
      |N	p.Api$.handle	def	p.Api$	object	p	src/p/Api.scala:5
      |N	p.Service.run	def	p.Service	trait	p	src/p/Service.scala:2
      |N	p.ServiceImpl.run	def	p.ServiceImpl	class	p	src/p/Service.scala:5
      |N	p.Util$package$.helper	def	p.Util$package$	file	p	src/p/Util.scala:1
      |N	p.Util$package$.helper	def	p.Util$package$	file	p	src/p/Util.scala:2
      |N	p.Config$.timeout	val	p.Config$	object	p	src/p/Config.scala:2
      |N	p.Box.size	def	p.Box	class	p	src/p/Box.scala:1
      |N	p.Box$.size	def	p.Box$	object	p	src/p/Box.scala:4
      |N	q.Other$.unused	def	q.Other$	object	q	src/q/Other.scala:1
      |E	p.Main$.main	p.Api$.handle	1	src/p/Main.scala:4
      |E	p.Api$.handle	p.Service.run	1	src/p/Api.scala:6
      |E	p.ServiceImpl.run	p.Util$package$.helper	2	src/p/Service.scala:6
      |E	p.ServiceImpl.run	p.Config$.timeout	1	src/p/Service.scala:7
      |E	p.Util$package$.helper	p.Util$package$.helper	1	src/p/Util.scala:3
      |E	p.Box.size	p.Box$.size	1	src/p/Box.scala:2
      |O	p.Service.run	p.ServiceImpl.run	src/p/Service.scala:5
      |""".stripMargin

  private lazy val facts: CallGraphFacts = CallGraphFacts.parse(factsText).fold(e => fail(e), identity)

  private val Base = CallGraphParams(Vector("classes"), "classpath.txt")

  private def view(params: CallGraphParams = Base): CallGraphView.View =
    CallGraphView.render(facts, params).fold(e => fail(e), identity)

  private def graph(v: CallGraphView.View): ViewerGraph =
    DiagramText.parse(v.text).fold(e => fail(s"$e\n${v.text}"), identity)

  private def node(g: ViewerGraph, id: String): Map[String, String] =
    g.nodes.get(NodeId(id)).map(_.attributes.values.map((k, v) => k.value -> v.toString).toMap)
      .getOrElse(fail(s"no node $id in ${g.nodeIds}"))

  /** Each arrow as (tail, head, kind). */
  private def arrows(g: ViewerGraph): Set[(String, String, String)] =
    g.arrows.values.map(a => (a.source.value, a.target.value, a.attributes.get(AttributeId("kind")).fold("")(_.toString))).toSet

  private def groupLabels(g: ViewerGraph): Set[String] =
    g.groups.values.map(_.attributes.get(AttributeId("label")).fold("")(_.toString)).toSet

  // ------------------------------------------------------------ the facts

  test("the facts keep one member for each name, and the references of two overloads add their counts"):
    val text = factsText + "E\tp.ServiceImpl.run\tp.Util$package$.helper\t3\tsrc/p/Service.scala:9\n"
    val f    = CallGraphFacts.parse(text).fold(e => fail(e), identity)
    assertEquals(f.members.count(_.name == "p.Util$package$.helper"), 1)
    assertEquals(f.members.find(_.name == "p.Util$package$.helper").map(_.site), Some("src/p/Util.scala:1"))
    assertEquals(
      f.references.find(r => r.caller == "p.ServiceImpl.run" && r.callee == "p.Util$package$.helper"),
      Some(ReferenceFact("p.ServiceImpl.run", "p.Util$package$.helper", 5, "src/p/Service.scala:6"))
    )

  test("a fact with an empty place, or in the default package, is a fact"):
    val f = CallGraphFacts.parse("N\tTop$.run\tdef\tTop$\tobject\t\t\nE\tTop$.run\tTop$.run\t1\t\n").fold(e => fail(e), identity)
    assertEquals(f.members, Vector(MemberFact("Top$.run", "def", "Top$", "object", "", "")))
    assertEquals(f.references.map(_.site), Vector(""))

  test("a line that is not a fact is an error that names the line"):
    val bad = CallGraphFacts.parse("N\ta\tdef\to\tclass\tp\tf:1\nread 3 TASTy files\n")
    assert(bad.left.exists(_.contains("line 2")), bad)

  // ------------------------------------------------------------ the names

  test("an id is the name that a person writes, and two members with one such name keep the names of the compiler"):
    assertEquals(CallGraphView.plainName("p.Api$.handle"), "p.Api.handle")
    assertEquals(CallGraphView.plainName("p.Util$package$.helper"), "p.helper")
    val g = graph(view())
    for id <- Seq("p.Main.main", "p.Api.handle", "p.helper", "p.Config.timeout", "p.Box.size", "p.Box$.size") do node(g, id)

  test("a def is a function, a val is a value, and the label is the name of the member"):
    val g = graph(view())
    assertEquals(node(g, "p.Api.handle").get("kind"), Some("function"))
    assertEquals(node(g, "p.Config.timeout").get("kind"), Some("value"))
    assertEquals(node(g, "p.Config.timeout").get("label"), Some("timeout"))
    assertEquals(node(g, "p.helper").get("tooltip"), Some("p.helper at src/p/Util.scala:1"))

  // ------------------------------------------------------------ the view

  test("a view with no focus draws each member that has an arrow, and counts the others"):
    val v = view()
    val g = graph(v)
    assert(!g.nodeIds.contains(NodeId("q.Other.unused")), v.text)
    assertEquals(v.isolated, 1)
    assertEquals(v.members, 8)
    assertEquals(
      arrows(g),
      Set(
        ("p.Main.main", "p.Api.handle", "call"),
        ("p.Api.handle", "p.Service.run", "call"),
        ("p.ServiceImpl.run", "p.helper", "call"),
        ("p.ServiceImpl.run", "p.Config.timeout", "call"),
        ("p.helper", "p.helper", "call"),
        ("p.Box.size", "p.Box$.size", "call"),
        ("p.Service.run", "p.ServiceImpl.run", "dispatch")
      )
    )

  test("each member is in the group of its owner, and a view of one package has no package group"):
    val v = view(Base.copy(packagePrefix = Some("p")))
    assertEquals(
      groupLabels(graph(v)),
      Set("object Main", "object Api", "trait Service", "class ServiceImpl", "Util.scala", "object Config", "class Box", "object Box")
    )
    assert(v.text.contains("kind=\"file\""), v.text)
    assert(v.text.contains("kind=\"type\""), v.text)
    assert(!v.text.contains("kind=\"package\""), v.text)

  test("a view of more packages has a group for each package"):
    val more = CallGraphFacts.parse(factsText + "E\tq.Other$.unused\tp.Util$package$.helper\t1\tsrc/q/Other.scala:2\n")
    val v    = CallGraphView.render(more.fold(e => fail(e), identity), Base).fold(e => fail(e), identity)
    assert(Set("p", "q").subsetOf(groupLabels(graph(v))), v.text)
    assert(v.text.contains("kind=\"package\""), v.text)

  test("a focus view has the focus, all its callers through the overrides, and its direct callees"):
    val v = view(Base.copy(focus = Vector("ServiceImpl.run")))
    val g = graph(v)
    assertEquals(
      g.nodeIds.map(_.value).toSet,
      Set("p.ServiceImpl.run", "p.Service.run", "p.Api.handle", "p.Main.main", "p.helper", "p.Config.timeout")
    )
    assertEquals(node(g, "p.ServiceImpl.run").get("focus"), Some("true"))
    assert(arrows(g).contains(("p.Service.run", "p.ServiceImpl.run", "dispatch")), v.text)
    assert(arrows(g).contains(("p.helper", "p.helper", "call")), v.text)
    assert(v.text.contains("label=\"Calls of p.ServiceImpl.run\""), v.text)
    assertEquals(g.nodeIds.flatMap(id => g.nodes(id).attributes.get(AttributeId("truncated"))).size, 0, v.text)

  test("a member at the end of a depth, with a caller that the view does not show, is truncated"):
    val g = graph(view(Base.copy(focus = Vector("p.ServiceImpl.run"), callers = Depth.Steps(1), callees = Depth.Steps(0))))
    assertEquals(g.nodeIds.map(_.value).toSet, Set("p.ServiceImpl.run", "p.Service.run"))
    assertEquals(node(g, "p.Service.run").get("truncated"), Some("true"))
    // The focus is at the end of the depth of the callees, and it has callees that the view does not show.
    assertEquals(node(g, "p.ServiceImpl.run").get("truncated"), Some("true"))

  test("a focus that two members end with is an error that names them; a longer name finds one"):
    val e = CallGraphView.render(facts, Base.copy(focus = Vector("run")))
    assert(e.left.exists(m => m.contains("p.Service.run") && m.contains("p.ServiceImpl.run")), e)
    assert(CallGraphView.render(facts, Base.copy(focus = Vector("Service.run"))).isRight)
    assert(CallGraphView.render(facts, Base.copy(focus = Vector("p.Box$.size"))).isRight)
    assertEquals(CallGraphView.render(facts, Base.copy(focus = Vector("nothing"))).left.toOption, Some("no member is named nothing"))

  // ------------------------------------------------------------ more than one focus

  /** A decider: `p.Journal$.run` calls `p.decide` and `p.evolve`. `p.decide` calls `p.after`, which calls `p.evolve`,
    * and it calls `p.check`. `p.state` calls `p.evolve`. `p.Replay$.load` calls `p.state` and `p.check`.
    */
  private def deciderText: String =
    """N	p.Journal$.run	def	p.Journal$	object	p	src/p/Journal.scala:3
      |N	p.Decide$package$.decide	def	p.Decide$package$	file	p	src/p/Decide.scala:10
      |N	p.Decide$package$.after	def	p.Decide$package$	file	p	src/p/Decide.scala:20
      |N	p.Decide$package$.check	def	p.Decide$package$	file	p	src/p/Decide.scala:30
      |N	p.State$package$.evolve	def	p.State$package$	file	p	src/p/State.scala:10
      |N	p.State$package$.state	def	p.State$package$	file	p	src/p/State.scala:20
      |N	p.Replay$.load	def	p.Replay$	object	p	src/p/Replay.scala:2
      |E	p.Journal$.run	p.Decide$package$.decide	1	src/p/Journal.scala:4
      |E	p.Journal$.run	p.State$package$.evolve	1	src/p/Journal.scala:5
      |E	p.Decide$package$.decide	p.Decide$package$.after	1	src/p/Decide.scala:11
      |E	p.Decide$package$.decide	p.Decide$package$.check	1	src/p/Decide.scala:12
      |E	p.Decide$package$.after	p.State$package$.evolve	1	src/p/Decide.scala:21
      |E	p.State$package$.state	p.State$package$.evolve	1	src/p/State.scala:21
      |E	p.Replay$.load	p.State$package$.state	1	src/p/Replay.scala:3
      |E	p.Replay$.load	p.Decide$package$.check	1	src/p/Replay.scala:4
      |""".stripMargin

  private lazy val decider: CallGraphFacts = CallGraphFacts.parse(deciderText).fold(e => fail(e), identity)

  private def deciderView(params: CallGraphParams): CallGraphView.View =
    CallGraphView.render(decider, params).fold(e => fail(e), identity)

  private def truncated(g: ViewerGraph): Set[String] =
    g.nodeIds.filter(id => g.nodes(id).attributes.get(AttributeId("truncated")).isDefined).map(_.value).toSet

  test("a view of two foci has each focus with its callers and callees, and each arrow between the members"):
    val v = deciderView(Base.copy(focus = Vector("evolve", "decide")))
    val g = graph(v)
    assertEquals(
      g.nodeIds.map(_.value).toSet,
      Set("p.evolve", "p.decide", "p.after", "p.check", "p.Journal.run", "p.state", "p.Replay.load")
    )
    assertEquals(g.nodeIds.filter(id => node(g, id.value).get("focus").contains("true")).map(_.value).toSet, Set("p.evolve", "p.decide"))
    // p.Replay.load is a caller of p.evolve only, and p.check is a callee of p.decide only. The view of one focus does
    // not draw this arrow, and the view of the two foci does.
    assert(arrows(g).contains(("p.Replay.load", "p.check", "call")), v.text)
    assert(v.text.contains("label=\"Calls of p.evolve and p.decide\""), v.text)
    assertEquals(truncated(g), Set.empty[String], v.text)
    assertEquals(v.isolated, 0)

  test("a member at the end of a depth from one focus is not truncated when its callers are near the other focus"):
    val g = graph(deciderView(Base.copy(focus = Vector("evolve", "decide"), callers = Depth.Steps(1), callees = Depth.Steps(0))))
    assertEquals(g.nodeIds.map(_.value).toSet, Set("p.evolve", "p.decide", "p.after", "p.Journal.run", "p.state"))
    // p.after is at the end of the depth from p.evolve, and its caller p.decide is a focus. p.state has the caller
    // p.Replay.load, and p.decide has the callee p.check, which the view does not show.
    assertEquals(truncated(g), Set("p.state", "p.decide"))

  test("each focus that names no member is in the error"):
    assertEquals(
      CallGraphView.render(decider, Base.copy(focus = Vector("nothing", "evolve", "other"))).left.toOption,
      Some("no member is named nothing; no member is named other")
    )

  test("two names of one member give one focus, and three foci give a title with commas"):
    val one = deciderView(Base.copy(focus = Vector("evolve", "p.evolve")))
    assertEquals(graph(one).nodeIds.map(_.value).toSet, graph(deciderView(Base.copy(focus = Vector("evolve")))).nodeIds.map(_.value).toSet)
    assert(one.text.contains("label=\"Calls of p.evolve\""), one.text)
    val three = deciderView(Base.copy(focus = Vector("evolve", "decide", "check")))
    assert(three.text.contains("label=\"Calls of p.evolve, p.decide and p.check\""), three.text)

  test("the foci of a flag or of an attribute are the names with a comma between them"):
    assertEquals(CallGraphParams.foci(" evolve, decide,,evolve "), Vector("evolve", "decide"))
    assertEquals(CallGraphParams.foci(""), Vector.empty)

  test("a scope with no member is an error"):
    assertEquals(
      CallGraphView.render(facts, Base.copy(packagePrefix = Some("r"))).left.toOption,
      Some("no member is in the package r")
    )

  test("an arrow tells the number of references and the place of the first"):
    val v = view()
    assert(v.text.contains("tooltip=\"2 references. The first is at src/p/Service.scala:6\""), v.text)
    assert(v.text.contains("tooltip=\"src/p/Main.scala:4\""), v.text)

  test("a view keeps its parameters in graph attributes, so a later run can make it again"):
    val params = CallGraphParams(
      Vector("../a/classes", "../b/classes"),
      "../cp.txt",
      Some("p"),
      Vector("ServiceImpl.run", "helper"),
      Depth.Steps(3),
      Depth.All
    )
    val text  = CallGraphView.render(facts, params).fold(e => fail(e), _.text)
    val attrs = graph(CallGraphView.View(text, 0, 0, 0)).elements.graphAttributes.values.map((k, v) => k.value -> v.toString).toMap
    assertEquals(attrs.get("notation"), Some("call-graph"))
    assertEquals(ExtractParams.fromAttributes(attrs), Right(params))

  test("the graph attributes give the default depths, and an unknown notation or a bad depth gives no parameters"):
    val attrs = Map("gx_extract" -> "call-graph", "gx_tasty" -> "c", "gx_classpath" -> "cp.txt")
    assertEquals(ExtractParams.fromAttributes(attrs), Right(CallGraphParams(Vector("c"), "cp.txt")))
    assert(ExtractParams.fromAttributes(attrs + ("gx_callers" -> "-1")).isLeft)
    assert(ExtractParams.fromAttributes(attrs - "gx_classpath").isLeft)
    assert(ExtractParams.fromAttributes(Map("gx_extract" -> "string-diagram")).left.exists(_.contains("call-graph")))

  test("the same facts give the same text, in any order"):
    val reversed = CallGraphFacts.parse(factsText.linesIterator.toVector.reverse.mkString("\n")).fold(e => fail(e), identity)
    assertEquals(CallGraphView.render(reversed, Base).map(_.text), CallGraphView.render(facts, Base).map(_.text))

  test("each kind that the view writes is a kind of the notation"):
    val text = view().text
    val kinds = "kind=\"([^\"]+)\"".r.findAllMatchIn(text).map(_.group(1)).toSet
    val known = (CallGraph.nodes.kinds ++ CallGraph.arrows.kinds ++ CallGraph.groups.kinds).map(_.name).toSet
    assert(kinds.nonEmpty && kinds.subsetOf(known), kinds.diff(known))

  test("Graphviz draws the view with no error"):
    val text   = view().text
    val result = ScalaGraphviz.renderFormats(text, Seq("svg"))
    assertEquals(result.errors.map(_.message), Vector.empty, text)
