package org.jpablo.graphexplorer.gxcore.extract

/** A member that the TASTy files define: a def, a val, a lazy val or a var of a class, a trait, an object or a file.
  *
  * @param name  the full name that the compiler gives, for example `p.Notation$.merge` for a member of an object, or
  *   `p.Util$package$.run` for a top-level definition of `Util.scala`.
  * @param kind  `def`, `val`, `lazy val` or `var`.
  * @param owner the full name of the class, the trait, the object or the file that holds the member.
  * @param ownerKind `class`, `trait`, `object`, `enum`, `file` or `anonymous`.
  * @param site  the file and the line of the definition, or an empty text.
  */
final case class MemberFact(name: String, kind: String, owner: String, ownerKind: String, packageName: String, site: String)
    derives CanEqual:
  def isFunction: Boolean = kind == "def"

/** The body of `caller` refers to `callee` `count` times. `site` is the place of the first reference. */
final case class ReferenceFact(caller: String, callee: String, count: Int, site: String) derives CanEqual

/** `impl` overrides `base`, so a call of `base` can run `impl`. `site` is the place of `impl`. */
final case class OverrideFact(base: String, impl: String, site: String) derives CanEqual

/** The facts that the call graph inspector writes ([[CallGraphInspectorScript]]). */
final case class CallGraphFacts(members: Vector[MemberFact], references: Vector[ReferenceFact], overrides: Vector[OverrideFact])
    derives CanEqual

object CallGraphFacts:

  /** The facts of the text of the inspector: one fact on each line, with tabs between the fields.
    *
    * The overloads of a member have one full name, so they are one member: the first definition gives its kind and
    * its place. The references of two overloads add their counts. A line that is not a fact is an error, because the
    * text then comes from an other version of the inspector.
    */
  def parse(text: String): Either[String, CallGraphFacts] =
    val members    = Vector.newBuilder[MemberFact]
    val references = Vector.newBuilder[ReferenceFact]
    val overrides  = Vector.newBuilder[OverrideFact]
    val bad = text.linesIterator.zipWithIndex.filter(_._1.nonEmpty).collectFirst(Function.unlift { (line, i) =>
      // The limit -1 keeps the empty fields at the end, for example a site that the inspector did not find.
      line.split("\t", -1).toList match
        case List("N", name, kind, owner, ownerKind, pkg, site) if name.nonEmpty =>
          members += MemberFact(name, kind, owner, ownerKind, pkg, site)
          None
        case List("E", caller, callee, count, site) if caller.nonEmpty && callee.nonEmpty && count.toIntOption.exists(_ > 0) =>
          references += ReferenceFact(caller, callee, count.toInt, site)
          None
        case List("O", base, impl, site) if base.nonEmpty && impl.nonEmpty =>
          overrides += OverrideFact(base, impl, site)
          None
        case _ => Some(s"line ${i + 1} of the inspector output is not a fact: ${line.take(200)}")
    })
    // The first place of a member or of a reference is the smallest place, so the order of the lines changes nothing.
    bad.toLeft:
      CallGraphFacts(
        members.result().groupBy(_.name).values.map(_.minBy(m => siteKey(m.site))).toVector.sortBy(_.name),
        references
          .result()
          .groupBy(r => (r.caller, r.callee))
          .values
          .map(same => same.minBy(r => siteKey(r.site)).copy(count = same.map(_.count).sum))
          .toVector
          .sortBy(r => (r.caller, r.callee)),
        overrides.result().groupBy(o => (o.base, o.impl)).values.map(_.minBy(o => siteKey(o.site))).toVector.sortBy(o => (o.base, o.impl))
      )

  /** The file and the line of a place `file:line`. An empty place comes last. */
  private def siteKey(site: String): (Boolean, String, Int) =
    val colon = site.lastIndexOf(':')
    val line  = if colon < 0 then None else site.substring(colon + 1).toIntOption
    line.fold((site.isEmpty, site, 0))(n => (false, site.substring(0, colon), n))
