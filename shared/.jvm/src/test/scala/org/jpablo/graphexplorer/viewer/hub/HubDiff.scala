package org.jpablo.graphexplorer.viewer.hub

/** The elements that differ between two models, as text for a failure message. */
object HubDiff:

  def apply(obtained: SGraph, expected: SGraph): String =
    val out = Vector.newBuilder[String]
    def maps[V](what: String, a: Map[String, V], b: Map[String, V])(using CanEqual[V, V]): Unit =
      for k <- (a.keySet ++ b.keySet).toVector.sorted if a.get(k) != b.get(k) do
        out += s"$what $k:\n  obtained ${a.get(k)}\n  expected ${b.get(k)}"
    if obtained.notation != expected.notation then out += s"notation ${obtained.notation} != ${expected.notation}"
    if obtained.attrs != expected.attrs then out += s"attrs ${obtained.attrs} != ${expected.attrs}"
    if obtained.look != expected.look then out += s"look ${obtained.look} != ${expected.look}"
    maps("group", obtained.groups, expected.groups)
    maps("thing", obtained.things, expected.things)
    maps("link", obtained.links, expected.links)
    val r = out.result()
    if r.isEmpty then "no difference" else r.mkString("\n")
