package org.jpablo.graphexplorer.viewer.hub

import org.jpablo.graphexplorer.graphviz.html.{HtmlLabel, HtmlParser}
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Style
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.{AttrShow, AttrSpec, Kind, Notation, PartSpec, Row}

import scala.collection.immutable.VectorMap

/** The maps between level S (an [[SGraph]]) and level D (a [[ViewerGraph]]): "lower" and "lift" (M.4).
  *
  * Both maps read only the schema of the notation, so they work for each notation with a schema (H2).
  *
  * The trace of each element of level D (as ADR 0006):
  *   - the graph attribute `notation` names the notation;
  *   - the attribute `kind` names the kind of each node, arrow and group;
  *   - the id of a node or a group is the id of its element of level S. The key of a link comes from the ends and the
  *     order of its arrow (see [[SGraph.linkKey]]);
  *   - each typed attribute is the level D attribute that its schema names (`AttrSpec.dot`);
  *   - each part is one row of an HTML-like table label. The `ID` of the cell of the row names the kind of the part,
  *     its place in the thing, and the thing: `method:2:Account`. Graphviz has no free attribute on a cell, so the
  *     trace uses `ID`.
  */
object Lowering:

  private val KindKey = Notation.KindAttribute.value

  // The values that the level D model gives to each element of a type with no source value (`nodeWithDefaults`,
  // `ViewerGroup.group`). "Lift" reads them as no value.
  private def defaults(dflt: Attributes): Map[String, String] = dflt.values.map((k, v) => k.value -> v.toString)
  private lazy val nodeDefaults  = defaults(ViewerNode.defaultNodeAttributes)
  private lazy val groupDefaults = defaults(ViewerGroup.defaultGroupAttributes)

  // ----------------------------------------------------------------- lower

  /** The level D graph of `m`. The look of the notation is not in the result: the app adds it when it draws the graph
    * (`Notation.drawn`), as for a DOT source with kinds.
    */
  def lower(n: Notation, m: SGraph): ViewerGraph =
    val graphAttrs =
      Map(Notation.NotationAttribute.value -> n.id) ++ dotAttrs(n.diagramAttrs, m.attrs) ++ m.look
    val groups = m.groups.values.toVector.map: g =>
      val k     = n.groups.kind(g.kind)
      val label = Option.when(k.forall(Schema.makesLabel))("label" -> g.id)
      val attrs = Map(KindKey -> g.kind) ++ label ++ k.fold(Map.empty[String, String])(kk => dotAttrs(kk.attrs, g.attrs)) ++ g.look
      GroupId(g.id) -> ViewerGroup.group(GroupId(g.id), attributes(attrs))
    val nodes = m.things.values.toVector.map: t =>
      val k     = n.nodes.kind(t.kind)
      val label = k.filter(_.parts.nonEmpty).map(kk => "label" -> tableLabel(kk, t))
      val attrs = Map(KindKey -> t.kind) ++ k.fold(Map.empty[String, String])(kk => dotAttrs(kk.attrs, t.attrs)) ++ label ++ t.look
      NodeId(t.id) -> ViewerNode.nodeWithDefaults(NodeId(t.id), attributes(attrs))
    val counts = scala.collection.mutable.Map.empty[(String, String), Int]
    val arrows = m.links.values.toVector.map: l =>
      val seq   = counts.getOrElse((l.from, l.to), 0) + 1
      counts((l.from, l.to)) = seq
      val k     = n.arrows.kind(l.kind)
      val attrs = Map(KindKey -> l.kind) ++ k.fold(Map.empty[String, String])(kk => dotAttrs(kk.attrs, l.attrs)) ++ l.look
      val arrow = Arrow(NodeId(l.from), NodeId(l.to), attributes(attrs), seq = seq)
      arrow.id -> arrow
    val memberships: Map[GroupMemberId, GroupId] =
      m.things.values.flatMap(t => t.group.map(g => (NodeId(t.id): GroupMemberId) -> GroupId(g))).toMap ++
        m.groups.values.flatMap(g => g.parent.map(p => (GroupId(g.id): GroupMemberId) -> GroupId(p))).toMap
    ViewerGraph(
      ViewerGraphElements(
        nodes = VectorMap.from(nodes),
        arrows = arrows.toMap,
        memberships = memberships,
        groups = groups.toMap,
        graphAttributes = attributes(graphAttrs)
      )
    )

  private def attributes(m: Map[String, String]): Attributes =
    Attributes(m.map((k, v) => AttributeId(k) -> AttrValue(v)))

  private def dotAttrs(specs: Seq[AttrSpec], values: SAttrs): Map[String, String] =
    specs.flatMap(s => values.get(s.name).map(v => s.dot -> v.text)).toMap

  /** The HTML-like table of a thing: a header with its name, then one row for each part, with the parts of one kind
    * together (one compartment for each kind, as in UML).
    */
  def tableLabel(k: Kind, t: Thing): String =
    def shown(s: AttrShow) = k.attrs.filter(_.show == s).flatMap(a => t.attrs.get(a.name).map(_.text))
    val header =
      shown(AttrShow.Above).map(v => s"«${esc(v)}»<BR/>").mkString +
        s"<B>${esc(shown(AttrShow.Name).headOption.getOrElse(t.id))}</B>" +
        shown(AttrShow.AfterName).map(v => s"&lt;${esc(v)}&gt;").mkString
    val compartments = k.parts.flatMap: ps =>
      val rows = t.parts.zipWithIndex.filter(_._1.kind == ps.kind).map((p, i) => row(ps, p, i, t.id))
      Option.when(rows.nonEmpty)(rows.mkString)
    val body = compartments.map(c => s"<HR/>$c").mkString
    s"""<TABLE BORDER="0" CELLBORDER="0" CELLSPACING="0" CELLPADDING="4"><TR><TD>$header</TD></TR>$body</TABLE>"""

  private def row(ps: PartSpec, p: Part, index: Int, thing: String): String =
    val r     = ps.row.print(p.attrs)
    val text  = esc(r.text)
    val fonts = (if r.italic then s"<I>$text</I>" else text) match
      case s if r.underline => s"<U>$s</U>"
      case s                => s
    val look = p.look.map((k, v) => s""" ${k.toUpperCase}="${esc(v)}"""").mkString
    s"""<TR><TD ALIGN="LEFT" ID="${esc(s"${p.kind}:$index:$thing")}"$look>$fonts</TD></TR>"""

  private def esc(s: String): String =
    s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

  // ----------------------------------------------------------------- lift

  /** The level S graph of `g`, or the reasons why `g` is not a diagram of the notation `n`. "Lift" reads only the
    * trace and the schema. `lift(n, lower(n, m)) == Right(m)` for each `m` that agrees with the schema (law L6).
    */
  def lift(n: Notation, g: ViewerGraph): Either[Vector[String], SGraph] =
    val errors = Vector.newBuilder[String]
    val e      = g.elements
    def str(a: Attributes): Map[String, String] =
      a.values.map((k, v) => k.value -> v.toString).filterNot((k, v) => internal(k) || (k == "label" && v.isEmpty))
    def typed(what: String, specs: Seq[AttrSpec], attrs: Map[String, String]): SAttrs =
      VectorMap.from(specs.flatMap: s =>
        attrs.get(s.dot).filter(_.nonEmpty).flatMap: raw =>
          val v = s.tpe.read(raw)
          if v.isEmpty then errors += s"$what: `${s.dot}` has the value `$raw`, not a ${s.tpe}"
          v.map(s.name -> _))
    def look(attrs: Map[String, String], used: Set[String], dflt: Map[String, String]): LookAttrs =
      VectorMap.from(withStyle(attrs).toSeq.filterNot((k, v) => used(k) || dflt.get(k).contains(v)).sortBy(_._1))

    val graphAttrs = str(e.graphAttributes)
    if !graphAttrs.get(Notation.NotationAttribute.value).contains(n.id) then
      errors += s"the graph does not have the notation `${n.id}`"
    val diagramUsed = n.diagramAttrs.map(_.dot).toSet + Notation.NotationAttribute.value
    val groups = e.groups.toVector.map: (id, vg) =>
      // "Lift" keeps each value of a group, also a value that is the same as the graph value: "lower" writes only the
      // values of the group. On the DOT path, Graphviz gives a cluster each value of the graph that the cluster does
      // not set. The DOT reader of the app (`toViewerGraph`) drops these inherited values, so "lift" does not.
      val attrs = str(vg.attributes)
      val kind  = attrs.getOrElse(KindKey, "")
      val k     = n.groups.kind(kind)
      if k.isEmpty then errors += s"group `$id`: the notation has no group kind `$kind`"
      val specs = k.fold(Seq.empty[AttrSpec])(_.attrs)
      val used  = Schema.reserved(k.getOrElse(dummy))
      id.value -> Group(
        id.value,
        kind,
        typed(s"group `$id`", specs, attrs),
        e.memberships.get(id).map(_.value),
        look(attrs, used, groupDefaults)
      )
    val things = e.nodes.toVector.map: (id, vn) =>
      val attrs = str(vn.attributes)
      val kind  = attrs.getOrElse(KindKey, "")
      val k     = n.nodes.kind(kind)
      if k.isEmpty then errors += s"node `$id`: the notation has no node kind `$kind`"
      val parts = k.filter(_.parts.nonEmpty).fold(Vector.empty[Part]): kk =>
        vn.attributes.get(AttributeId("label")).fold(Vector.empty[Part])(l => liftParts(kk, id.value, l.toString, errors))
      id.value -> Thing(
        id.value,
        kind,
        typed(s"node `$id`", k.fold(Seq.empty[AttrSpec])(_.attrs), attrs),
        parts,
        e.memberships.get(id).map(_.value),
        look(attrs, Schema.reserved(k.getOrElse(dummy)), nodeDefaults)
      )
    val links = e.arrows.values.toVector.sortBy(a => (a.source.value, a.target.value, a.seq)).map: a =>
      val attrs = str(a.attributes)
      val kind  = attrs.getOrElse(KindKey, "")
      val k     = n.arrows.kind(kind)
      if k.isEmpty then errors += s"arrow `${a.id}`: the notation has no relation kind `$kind`"
      Link(
        kind,
        a.source.value,
        a.target.value,
        typed(s"arrow `${a.id}`", k.fold(Seq.empty[AttrSpec])(_.attrs), attrs),
        look(attrs, k.fold(Set(KindKey))(kk => Set(KindKey) ++ kk.attrs.map(_.dot)), Map.empty)
      )
    val result = SGraph(
      n.id,
      typed("the graph", n.diagramAttrs, graphAttrs),
      look(graphAttrs, diagramUsed, Map.empty),
      VectorMap.from(groups),
      VectorMap.from(things)
    ).withLinks(links)
    val es = errors.result()
    if es.isEmpty then Right(result) else Left(es)

  private val dummy = org.jpablo.graphexplorer.viewer.notation.Kind("", "", org.jpablo.graphexplorer.viewer.notation.Look.none)

  /** The values that the app keeps for itself on a graph that comes from Graphviz: the DOT writer does not write them. */
  private val internal = Set("_gvid", "name")

  /** `attrs` with the style parts of level D as one `style` attribute, as a DOT source writes it. */
  private def withStyle(attrs: Map[String, String]): Map[String, String] =
    val ids = StyleSubAttributes.subAttributeIds.map(_.value)
    if !attrs.keys.exists(ids) then attrs
    else
      val parts = StyleSubAttributes.fromExpandedAttributes(attributes(attrs))
      val rest  = attrs.filterNot((k, _) => ids(k))
      parts.toStyleStrings.fold(rest)(s => rest + (Style.attrId.value -> s))

  private val CellId = raw"^([^:]+):(\d+):(.*)$$".r

  /** The parts in the rows of the table `label`, in the order of their places. */
  private def liftParts(
      k:      Kind,
      thing:  String,
      label:  String,
      errors: scala.collection.mutable.Builder[String, Vector[String]]
  ): Vector[Part] =
    HtmlParser.parse(label) match
      case Some(HtmlLabel.Table(tbl)) =>
        val parts = for
          row  <- tbl.rows
          cell <- row
          id   <- cell.attrs.get("id").toList
          (kind, index) <- id match
            case CellId(kind, index, _) => List((kind, index.toInt))
            case _                      => Nil
        yield
          val ps = k.part(kind)
          if ps.isEmpty then errors += s"node `$thing`: `${k.name}` has no part kind `$kind`"
          val r = cell.content match
            case HtmlLabel.Text(block) =>
              val items = block.spans.flatMap(_.items)
              Row(items.map(_.str).mkString, items.nonEmpty && items.forall(_.font.underline), items.nonEmpty && items.forall(_.font.italic))
            case _ => Row("")
          val attrs = ps.flatMap(_.row.parse(r)).getOrElse:
            errors += s"node `$thing`: the row `${r.text}` is not a `$kind`"
            VectorMap.empty
          val look = VectorMap.from(cell.attrs.toSeq.filterNot((key, _) => Set("id", "align")(key)).sortBy(_._1))
          index -> Part(kind, attrs, look)
        parts.sortBy(_._1).map(_._2).toVector
      case _ =>
        errors += s"node `$thing`: the label is not an HTML-like table"
        Vector.empty
