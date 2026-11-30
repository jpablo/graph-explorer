package org.jpablo.graphexplorer.viewer.settings

import scala.util.Random

/** Small generated graphs for the oracles of the rules that read the structure of the graph (ADR 0005).
  *
  * The oracle tests (`SettingsOracleSpec` on the JVM, `SettingsBrowserOracleSpec` in the browser) draw each graph with
  * and without a setting, and compare the result with the rule. The generator is deterministic: one seed gives the same
  * graphs on the JVM and in the browser.
  */
object ProbeGraphs:

  /** An arrow of a generated graph. An empty port is no port. */
  final case class Edge(tail: String, head: String, tailPort: String, headPort: String, attrs: List[(String, String)])

  /** A generated graph.
    *
    * @param graph the graph attributes
    * @param group a group of the nodes `a` and `b`: `cluster` (a group box) or `same` (one rank)
    */
  final case class Graph(directed: Boolean, edges: List[Edge], graph: List[(String, String)], group: Option[String]):
    def hasPorts: Boolean = edges.exists(e => e.tailPort.nonEmpty || e.headPort.nonEmpty)

    /** The DOT text, with the graph attributes `extra` after the attributes of the graph. */
    def text(extra: Seq[(String, String)] = Nil): String = lines(graph ++ extra, Nil)

    /** The DOT text that the Manual mode draws: the graph attributes of the free layout, and a pinned place for each
      * node (as `FreeLayout.renderGraph` gives).
      */
    def manualText(extra: Seq[(String, String)] = Nil): String =
      val pins = Probe.places.map((n, p) => s"$n [pos=${quote(s"${p._1},${p._2}!")}]")
      lines(FreeLayoutAttributes.forRender(graph ++ extra), pins)

    private def lines(attrs: Seq[(String, String)], pins: Seq[String]): String =
      val op = if directed then "->" else "--"
      def end(n: String, p: String) = if p.isEmpty then n else s"$n:$p"
      val groupLine = group.toList.map:
        case "cluster" => "subgraph cluster_k { a; b }"
        case _         => "{ rank=same; a; b }"
      val arrows = edges.map: e =>
        val as = if e.attrs.isEmpty then "" else e.attrs.map((k, v) => s"$k=${quote(v)}").mkString(" [", " ", "]")
        s"${end(e.tail, e.tailPort)} $op ${end(e.head, e.headPort)}$as"
      val body = attrs.map((k, v) => s"$k=${quote(v)}") ++ pins ++ groupLine ++ arrows
      body.mkString(if directed then "digraph G {\n  " else "graph G {\n  ", "\n  ", "\n}\n")

  private def quote(v: String): String = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

  /** The routings of the generated graphs. None is no `splines` value. */
  val routings: List[Option[String]] =
    List(None, Some("spline"), Some("true"), Some("polyline"), Some("line"), Some("false"), Some("curved"), Some("ortho"), Some("none"))

  /** `n` generated graphs with 1 to 8 arrows between at most 6 nodes (`a` to `f`, the nodes of [[Probe.places]]).
    *
    * The graphs have loops, repeated and opposite arrows, undirected edges, compass ports, labels, `dir=back`, a group,
    * each routing of [[routings]], `rankdir=LR` and the values of `overlap`.
    *
    * @param constraintFalse true to also give `constraint=false` to some arrows
    */
  def generate(seed: Long, n: Int, constraintFalse: Boolean = true): List[Graph] =
    val rnd   = Random(seed)
    val names = Probe.places.map(_._1)
    def pick[A](as: Seq[A]): A = as(rnd.nextInt(as.size))
    List.fill(n):
      val k      = 2 + rnd.nextInt(names.size - 1)
      val nodes  = names.take(k)
      val ports  = rnd.nextInt(5) == 0
      val labels = rnd.nextInt(6) == 0
      def port() = if ports && rnd.nextBoolean() then pick(List("n", "s", "e", "w")) else ""
      val edges = List.fill(1 + rnd.nextInt(8)):
        val tail = pick(nodes)
        val head = if rnd.nextInt(8) == 0 then tail else pick(nodes)
        val attrs =
          (if labels && rnd.nextBoolean() then List("label" -> "x") else Nil) ++
            (if rnd.nextInt(12) == 0 then List("dir" -> "back") else Nil) ++
            (if constraintFalse && rnd.nextInt(12) == 0 then List("constraint" -> "false") else Nil)
        Edge(tail, head, port(), port(), attrs)
      val graph =
        pick(routings).map("splines" -> _).toList ++
          (if rnd.nextInt(6) == 0 then List("rankdir" -> "LR") else Nil) ++
          pick(List(Nil, List("overlap" -> "false"), List("overlap" -> "true")))
      val group = if rnd.nextInt(6) == 0 then Some(pick(List("cluster", "same"))) else None
      Graph(directed = rnd.nextInt(4) != 0, edges, graph, group)
