// D8 spike: the type hierarchy from SemanticDB.
//
// Usage: scala-cli run semanticdb common -- --meta <dir> [--text <out.txt>] [--dot <out.dot> --scope <prefix>]
//
//   --meta  a folder with .semanticdb files (sbt: semanticdbEnabled := true writes `meta/META-INF/semanticdb`).
//
// semanticdb-shared depends on scalap, and thus on scala-compiler 2.13, only for its metap tool. The bindings need
// only scalapb-runtime, so the spike takes the jar with no transitive dependencies.
//
//> using scala 3.7.1
//> using dep org.scalameta:semanticdb-shared_3:4.17.4,intransitive
//> using dep com.thesamet.scalapb::scalapb-runtime:0.11.20
//> using dep org.scalameta:io_2.13:4.17.4,intransitive

package d8

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.meta.internal.semanticdb.*
import scala.meta.internal.semanticdb.SymbolInformation.{Kind, Property}

object SemanticdbMain:

  def main(args: Array[String]): Unit =
    val opts = Args(args)
    val meta = Path.of(opts("--meta"))
    val files = Model.timed("list the files"):
      Files.walk(meta).iterator.asScala.filter(_.toString.endsWith(".semanticdb")).toList
    val symbols = Model.timed("read the files"):
      files.flatMap(f => TextDocuments.parseFrom(Files.readAllBytes(f)).documents.flatMap(written))
    val types = Model.timed("extract the types"):
      symbols.flatMap(info).distinctBy(t => (t.name, t.kind))

    System.err.println(s"${files.size} files, ${symbols.size} symbols, ${types.size} types")
    opts.get("--text").foreach(f => Model.writeText(types, Path.of(f)))
    opts.get("--dot").foreach: f =>
      val scope = opts("--scope")
      Model.writeDot(types, scope, s"$scope (SemanticDB)", Path.of(f))

  /** The symbols that the source defines. SemanticDB has no `synthetic` property, but an object that the compiler
    * made (the companion object of a case class or of an enum) has no definition in the text. The test is for objects
    * only: Scala 3.7.1 writes no definition for an enum value with a backtick name, for example `` case `true` ``.
    */
  private def written(doc: TextDocument): Seq[SymbolInformation] =
    val defined = doc.occurrences.collect { case o if o.role == SymbolOccurrence.Role.DEFINITION => o.symbol }.toSet
    doc.symbols.filter(si => si.kind != Kind.OBJECT || defined(si.symbol))

  private def has(si: SymbolInformation, p: Property): Boolean = (si.properties & p.value) != 0

  private def info(si: SymbolInformation): Option[TypeInfo] =
    if si.symbol.startsWith("local") || si.symbol.contains("$package.") && si.kind == Kind.PACKAGE_OBJECT then None
    else
      si.signature match
        case cs: ClassSignature if si.kind == Kind.CLASS || si.kind == Kind.TRAIT || si.kind == Kind.OBJECT || si.kind == Kind.INTERFACE =>
          val kind =
            if si.kind == Kind.OBJECT then "object"
            else if has(si, Property.ENUM) && has(si, Property.CASE) then "enum-case"
            else if has(si, Property.ENUM) then "enum"
            else if si.kind == Kind.TRAIT || si.kind == Kind.INTERFACE then "trait"
            else if has(si, Property.ABSTRACT) then "abstract"
            else "class"
          val name = Symbols.fullName(si.symbol)
          // With no self type in the source, SemanticDB gives the type itself as the self type.
          val self = if si.kind == Kind.OBJECT then Nil else conjuncts(cs.self).flatMap(nameOf).filterNot(_ == name)
          Some(TypeInfo(name, kind, has(si, Property.SEALED), cs.parents.toList.flatMap(nameOf), self))
        case ts: TypeSignature if si.kind == Kind.TYPE && (ts.lowerBound == ts.upperBound || has(si, Property.OPAQUE)) =>
          // An alias has equal bounds. An opaque type keeps its right side in the lower bound.
          val rhs = if ts.lowerBound.isEmpty then ts.upperBound else ts.lowerBound
          Some(TypeInfo(Symbols.fullName(si.symbol), "alias", false, Nil, aliasOf = nameOf(rhs).headOption))
        case vs: ValueSignature if has(si, Property.ENUM) && has(si, Property.CASE) =>
          Some(TypeInfo(Symbols.fullName(si.symbol), "enum-value", false, nameOf(vs.tpe).toList))
        case _ => None

  private def conjuncts(t: Type): List[Type] = t match
    case i: IntersectionType => i.types.toList.flatMap(conjuncts)
    case w: WithType         => w.types.toList.flatMap(conjuncts)
    case Type.Empty          => Nil
    case other               => List(other)

  private def nameOf(t: Type): Option[String] = t match
    case r: TypeRef       => Some(Symbols.fullName(r.symbol))
    case a: AnnotatedType => nameOf(a.tpe)
    case Type.Empty       => None
    case other            => Some("?" + other.getClass.getSimpleName)

/** Global SemanticDB symbols (`a/b/Outer#Inner#`, `a/b/Obj.`) as full names with dots. */
object Symbols:

  def fullName(symbol: String): String =
    val parts = List.newBuilder[String]
    var i     = 0
    val b     = StringBuilder()
    while i < symbol.length do
      symbol.charAt(i) match
        case '`' =>
          val end = symbol.indexOf('`', i + 1)
          b ++= symbol.substring(i + 1, end)
          i = end + 1
        case '/' | '#' | '.' =>
          parts += b.toString
          b.clear()
          i += 1
        case '(' | '[' =>
          // A method or a type parameter: the spike reads only types and objects, so the rest is not a type.
          val close = if symbol.charAt(i) == '(' then ')' else ']'
          i = symbol.indexOf(close, i) + 1
        case c =>
          b += c
          i += 1
    if b.nonEmpty then parts += b.toString
    // A top-level definition sits in the package object of its file (`File$package.`). It adds nothing to the name.
    parts.result().filter(p => p.nonEmpty && !p.endsWith("$package")).mkString(".")
