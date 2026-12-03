package org.jpablo.graphexplorer.viewer.hub

import org.jpablo.graphexplorer.viewer.hub.mermaid.MermaidGenerics
import org.jpablo.graphexplorer.viewer.notation.UmlMember

/** The view of a class diagram that the hub reader and Mermaid 11.12 can both give: the comparison of the hub with
  * the oracle files that `scripts/hub-mermaid-oracle.mjs` writes.
  */
object MermaidOracle:

  final case class MemberView(
      memberType: String,
      visibility: String,
      id:         String,
      params:     String,
      returnType: String,
      classifier: String
  ) derives CanEqual

  final case class ClassView(
      label:      String,
      generic:    String,
      kind:       String,
      stereotype: Option[String],
      members:    Vector[MemberView],
      parent:     Option[String],
      css:        Set[String]
  ) derives CanEqual

  /** A relation with the end of its head marker as its target. Mermaid types: 0 aggregation, 1 extension, 2
    * composition, 3 dependency (the arrow). -1 is no marker.
    */
  final case class RelationView(
      source:     String,
      target:     String,
      head:       Int,
      tail:       Int,
      dashed:     Boolean,
      sourceCard: String,
      targetCard: String,
      label:      String
  ) derives CanEqual

  final case class View(
      direction:  String,
      title:      String,
      classes:    Map[String, ClassView],
      relations:  Vector[RelationView],
      notes:      Vector[(Option[String], String)],
      namespaces: Set[String]
  ) derives CanEqual

  private val typeOfMarker = Map("aggregation" -> 0, "inheritance" -> 1, "composition" -> 2, "arrow" -> 3)

  /** The view of the oracle file `json`, or the error of Mermaid. */
  def fromOracle(json: ujson.Value): Either[String, View] =
    json.obj.get("error") match
      case Some(e) => Left(e.str)
      case None    =>
        def str(v: ujson.Value, k: String) = v.obj.get(k).filterNot(_.isNull).map(_.str).getOrElse("")
        def member(v: ujson.Value)          =
          MemberView(
            str(v, "memberType"),
            str(v, "visibility"),
            MermaidGenerics.parse(str(v, "id")),
            MermaidGenerics.parse(str(v, "parameters")),
            MermaidGenerics.parse(UmlMember.returnTypeOf(str(v, "returnType"))),
            str(v, "classifier")
          )
        val classes = json("classes").arr.map: c =>
          val id     = c("id").str
          val folded = c("annotations").arr.map(_.str).foldLeft(Thing(id, "class"))((t, a) => ClassText.annotate(t, a)._1)
          id -> ClassView(
            str(c, "label"),
            str(c, "type"),
            folded.kind,
            ClassText.attrText(folded.attrs, "stereotype"),
            (c("members").arr ++ c("methods").arr).map(member).toVector,
            c.obj.get("parent").filterNot(_.isNull).map(_.str),
            str(c, "cssClasses").split(" ").toSet -- Set("", "default", "clickable")
          )
        def tpe(v: ujson.Value) = v.numOpt.map(_.toInt).getOrElse(-1)
        val relations           = json("relations").arr.toVector.flatMap: r =>
          val (t1, t2) = (tpe(r("type1")), tpe(r("type2")))
          val dashed   = r("lineType").num.toInt == 1
          val (a, b)   = (r("id1").str, r("id2").str)
          val (c1, c2) = (str(r, "title1").replace("none", ""), str(r, "title2").replace("none", ""))
          if t1 == 4 || t2 == 4 then None
          else if t2 >= 0 then Some(RelationView(a, b, t2, t1, dashed, c1, c2, str(r, "title")))
          else if t1 >= 0 then Some(RelationView(b, a, t1, -1, dashed, c2, c1, str(r, "title")))
          else Some(RelationView(a, b, -1, -1, dashed, c1, c2, str(r, "title")))
        val notes = json("notes").arr.toVector.map(n => (n.obj.get("class").filterNot(_.isNull).map(_.str), n("text").str))
        Right(
          View(
            str(json, "direction"),
            str(json, "title"),
            classes.toMap,
            relations.sortBy(_.toString),
            notes,
            json("namespaces").arr.map(_("id").str).toSet
          )
        )

  /** The view of a model of level S. */
  def fromModel(m: SGraph): View =
    def text(attrs: SAttrs, n: String) = ClassText.attrText(attrs, n)
    def member(p: Part)                =
      val classifier = text(p.attrs, "classifier").map { case "static" => "$"; case _ => "*" }.getOrElse("")
      val vis        = text(p.attrs, "visibility").map(UmlMember.symbolOf).getOrElse("")
      if p.kind == "method" then
        MemberView(
          "method",
          vis,
          text(p.attrs, "name").getOrElse(""),
          text(p.attrs, "params").getOrElse(""),
          text(p.attrs, "returnType").getOrElse(""),
          classifier
        )
      else MemberView("attribute", vis, text(p.attrs, "text").getOrElse(""), "", "", classifier)
    val classes = m.things.values.filter(ClassText.isClass).map: t =>
      t.id -> ClassView(
        text(t.attrs, "displayName").getOrElse(t.id),
        text(t.attrs, "generic").getOrElse(""),
        t.kind,
        text(t.attrs, "stereotype"),
        t.parts.filter(_.kind == "attribute").map(member) ++ t.parts.filter(_.kind == "method").map(member),
        t.group,
        t.look.get("class").toSet
      )
    val relations = m.links.values.toVector.filter(_.kind != "anchor").map: l =>
      val (head, dashed) = ClassText.markerOf(l.kind)
      RelationView(
        l.from,
        l.to,
        head.map(typeOfMarker).getOrElse(-1),
        text(l.attrs, "tailMarker").map(typeOfMarker).getOrElse(-1),
        dashed,
        text(l.attrs, "fromMultiplicity").getOrElse(""),
        text(l.attrs, "toMultiplicity").getOrElse(""),
        text(l.attrs, "label").getOrElse("")
      )
    val notes = m.things.values.toVector.filter(_.kind == "note").map: t =>
      (m.linksFrom(t.id).find(_._2.kind == "anchor").map(_._2.to), text(t.attrs, "text").getOrElse(""))
    View(
      text(m.attrs, "direction").getOrElse("TB"),
      text(m.attrs, "title").getOrElse(""),
      classes.toMap,
      relations.sortBy(_.toString),
      notes,
      m.groups.keySet
    )
