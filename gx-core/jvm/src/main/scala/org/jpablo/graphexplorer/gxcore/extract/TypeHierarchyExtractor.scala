package org.jpablo.graphexplorer.gxcore.extract

import org.jpablo.graphexplorer.gxcore.extract.SemanticDb.{Kind, Property}

/** One type of the source, as the type hierarchy notation sees it (ADR 0006).
  *
  * @param name        the full name with dots, for example `a.b.Outer.Inner`. It is the stable id of the type.
  * @param packageName the package of the type, with dots
  * @param kind        a node kind of the type hierarchy notation, for example `trait`
  * @param parents     the full names of the direct parents, in the order of the source
  * @param selfTypes   the full names in the self type of a trait, with no name of the type itself
  * @param aliasOf     the full name of the type that an alias names. An opaque type hides it.
  */
final case class TypeEntry(
    name:        String,
    packageName: String,
    kind:        String,
    isSealed:    Boolean,
    parents:     Vector[String],
    selfTypes:   Vector[String] = Vector.empty,
    aliasOf:     Option[String] = None
) derives CanEqual:

  /** The id of the node. An object and its companion class have one name, so the id of an object ends with `.type`,
    * as its type does in Scala.
    */
  def id: String = if kind == TypeEntry.ObjectKind then s"$name.type" else name

  def simpleName: String = name.substring(name.lastIndexOf('.') + 1)

object TypeEntry:
  val ObjectKind = "object"

/** A given (or an implicit object) that gives an instance of `typeClass` for the type `of`. */
final case class Instance(of: String, typeClass: String) derives CanEqual

/** The types and the instances of the source, in the order of their names. */
final case class Extracted(types: Vector[TypeEntry], instances: Vector[Instance]) derives CanEqual

/** The type hierarchy of a project, from its SemanticDB (D8 in `docs/plan-notations.md`).
  *
  * The extractor reads what the compiler recorded. It drops what the source does not contain:
  *
  *   - a symbol that the compiler made, for example the companion object of a case class. SemanticDB marks no such
  *     object, but the text has no definition of it.
  *   - a given: it is an instance of a type class, not a type.
  *   - a package object, a local type, and an abstract type member.
  */
object TypeHierarchyExtractor:

  def extract(documents: Vector[SdbDocument]): Extracted =
    val ordered   = documents.sortBy(_.uri)
    val types     = ordered.flatMap(doc => doc.symbols.flatMap(typeOf(_, doc)))
    val instances = ordered.flatMap(_.symbols.filter(isInstance).flatMap(instancesOf))
    Extracted(types.distinctBy(_.id).sortBy(_.id), instances.distinct.sortBy(i => (i.of, i.typeClass)))

  /** A given object, class or value, or an implicit object. A `using` parameter also has the given property, but it
    * asks for an instance and gives none.
    */
  private def isInstance(s: SdbSymbol): Boolean =
    val definition = s.kind == Kind.Object || s.kind == Kind.Class || s.kind == Kind.Method
    definition && (s.has(Property.Given) || (s.has(Property.Implicit) && s.kind == Kind.Object))

  private def typeOf(s: SdbSymbol, doc: SdbDocument): Option[TypeEntry] =
    if SemanticDb.isLocal(s.symbol) || isInstance(s) || s.has(Property.Synthetic) then None
    else
      lazy val name = SemanticDb.fullName(s.symbol)
      lazy val pkg  = SemanticDb.packageOf(s.symbol)
      s.signature match
        case SdbSignature.Class(parents, self) if isClassLike(s.kind) =>
          // The test is for objects only: Scala 3.7.1 writes no definition for an enum value with a backtick name.
          if s.kind == Kind.Object && !doc.definitions.contains(s.symbol) then None
          else
            val selfTypes = if s.kind == Kind.Object then Vector.empty else names(self).filterNot(_ == name)
            Some(TypeEntry(name, pkg, kindOf(s), s.has(Property.Sealed), parents.flatMap(names), selfTypes))
        case SdbSignature.Alias(lower, upper) if s.kind == Kind.Type =>
          if s.has(Property.Opaque) then Some(TypeEntry(name, pkg, "alias", false, Vector.empty))
          else if lower == upper then Some(TypeEntry(name, pkg, "alias", false, Vector.empty, aliasOf = names(lower).headOption))
          else None // an abstract type member
        case SdbSignature.Value(tpe) if s.has(Property.Enum) && s.has(Property.Case) =>
          Some(TypeEntry(name, pkg, "enum-value", false, names(tpe)))
        case _ => None

  private def isClassLike(kind: Int): Boolean =
    kind == Kind.Class || kind == Kind.Trait || kind == Kind.Interface || kind == Kind.Object

  private def kindOf(s: SdbSymbol): String =
    if s.kind == Kind.Object then TypeEntry.ObjectKind
    else if s.kind == Kind.Trait || s.kind == Kind.Interface then "trait"
    else if s.has(Property.Enum) && s.has(Property.Case) then "enum-case"
    else if s.has(Property.Enum) then "enum"
    else if s.has(Property.Abstract) then "abstract"
    else "class"

  /** The full names of the types that `t` names: one for a reference, each part for `A & B`. */
  private def names(t: SdbType): Vector[String] = t match
    case SdbType.Ref(symbol, _) if !SemanticDb.isLocal(symbol) => Vector(SemanticDb.fullName(symbol))
    case SdbType.And(types)                                    => types.flatMap(names)
    case _                                                     => Vector.empty

  /** A given of `TC[A]` gives an instance of `TC` for `A`, and for each other type argument. */
  private def instancesOf(s: SdbSymbol): Vector[Instance] =
    val provided = s.signature match
      case SdbSignature.Class(parents, _) => parents
      case SdbSignature.Value(tpe)        => Vector(tpe)
      case SdbSignature.Method(tpe)       => Vector(tpe)
      case _                              => Vector.empty
    for
      case SdbType.Ref(typeClass, args) <- provided
      case SdbType.Ref(arg, _)          <- args
      if !SemanticDb.isLocal(arg)
    yield Instance(SemanticDb.fullName(arg), SemanticDb.fullName(typeClass))
