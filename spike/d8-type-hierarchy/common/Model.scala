// D8 spike: the model that both extractors fill (docs/plan-notations.md, step 5).
//
// Both extractors print the same text form, so a diff of the two outputs shows
// where the two data sources disagree.

package d8

import java.nio.file.{Files, Path}

/** One type that the source of the scope defines.
  *
  * @param name    the full name with dots, for example `a.b.Outer.Inner`. An object has no `$`.
  * @param kind    a kind of the type hierarchy notation: class, abstract, trait, object, enum, enum-case,
  *   enum-value, or alias
  * @param parents the full names of the direct parents, in the order of the source
  * @param selfType the full names in the self type of a trait
  * @param aliasOf the full name of the type that an alias names
  */
final case class TypeInfo(
    name:     String,
    kind:     String,
    isSealed: Boolean,
    parents:  List[String],
    selfType: List[String] = Nil,
    aliasOf:  Option[String] = None
):
  def line: String =
    val s     = if isSealed then " sealed" else ""
    val self  = if selfType.isEmpty then "" else selfType.mkString(" | self: ", ", ", "")
    val alias = aliasOf.fold("")(a => s" | alias-of: $a")
    s"$name [$kind$s] <: ${parents.mkString(", ")}$self$alias"

object Model:

  /** Parents that every type has, or that say nothing about the design. The DOT view drops them. */
  val Noise: Set[String] = Set(
    "java.lang.Object",
    "scala.Any",
    "scala.AnyRef",
    "scala.Product",
    "scala.Equals",
    "java.io.Serializable",
    "scala.Serializable",
    "scala.reflect.Enum",
    "scala.deriving.Mirror.Product",
    "scala.deriving.Mirror.Sum",
    "scala.deriving.Mirror.Singleton"
  )

  def writeText(types: Seq[TypeInfo], out: Path): Unit =
    Files.writeString(out, types.map(_.line).sorted.mkString("", "\n", "\n"))

  private def q(s: String) = "\"" + s.replace("\"", "\\\"") + "\""

  private def simple(name: String) = name.split('.').last

  /** An object and its companion class have one name, so the node of an object gets `.type`. */
  private def id(t: TypeInfo) = if t.kind == "object" then t.name + ".type" else t.name

  /** A DOT file in the type hierarchy notation: the types of `scope` (a package prefix), and their direct parents.
    * A parent outside the scope is `external`. The view drops the noise parents, and an object that has only noise
    * parents (for example a companion object), because it adds nothing to the hierarchy.
    */
  def writeDot(all: Seq[TypeInfo], scope: String, title: String, out: Path): Unit =
    // A name that did not resolve starts with `?`.
    val types = all.map(t =>
      t.copy(parents = t.parents.map(_.stripPrefix("?")), selfType = t.selfType.map(_.stripPrefix("?")),
        aliasOf = t.aliasOf.map(_.stripPrefix("?"))))
    val inScope = types
      .filter(_.name.startsWith(scope))
      .filterNot(t => t.kind == "object" && t.parents.forall(Noise))
      .sortBy(_.name)
    val names   = inScope.map(_.name).toSet
    val parents = inScope.flatMap(t => t.parents ++ t.selfType ++ t.aliasOf).filterNot(Model.Noise).distinct
    val external = parents.filterNot(names).sorted
    val b        = StringBuilder()
    b ++= s"digraph types {\n  notation=\"type-hierarchy\"\n  label=${q(title)}\n  labelloc=\"t\"\n"
    for t <- inScope do
      val sealedAttr = if t.isSealed then " sealed=\"true\"" else ""
      b ++= s"  ${q(id(t))} [label=${q(simple(t.name))} kind=${q(t.kind)}$sealedAttr]\n"
    for e <- external do b ++= s"  ${q(e)} [label=${q(simple(e))} kind=\"trait\" external=\"true\"]\n"
    for t <- inScope do
      for p <- t.parents if !Noise(p) do b ++= s"  ${q(id(t))} -> ${q(p)} [kind=\"extends\"]\n"
      for p <- t.selfType if !Noise(p) do b ++= s"  ${q(id(t))} -> ${q(p)} [kind=\"self-type\"]\n"
      for p <- t.aliasOf if !Noise(p) do b ++= s"  ${q(id(t))} -> ${q(p)} [kind=\"alias-of\"]\n"
    b ++= "}\n"
    Files.writeString(out, b.toString)

  /** Runs `f`, and prints its time in milliseconds with `label`. */
  def timed[A](label: String)(f: => A): A =
    val t0 = System.nanoTime()
    val a  = f
    System.err.println(f"$label%-28s ${(System.nanoTime() - t0) / 1e6}%8.1f ms")
    a

/** `--name value` pairs, and `--flag` flags. */
final class Args(args: Array[String]):
  private val pairs = args.sliding(2).collect { case Array(k, v) if k.startsWith("--") && !v.startsWith("--") => k -> v }.toMap
  def apply(k: String): String      = pairs.getOrElse(k, sys.error(s"missing $k"))
  def get(k: String): Option[String] = pairs.get(k)
  def flag(k: String): Boolean       = args.contains(k)
