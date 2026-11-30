// D8 spike: the type hierarchy from TASTy, through tasty-query.
//
// Usage: scala-cli run tasty common -- --classes <dir> [--classpath <file>] [--jdk]
//          [--text <out.txt>] [--dot <out.dot> --scope <package prefix>]
//
//   --classes    the class folder of the scope. Its .tasty files give the types.
//   --classpath  a file with more entries (jars, folders), one for each line, or separated with ':'.
//   --jdk        also read the JDK classes (java.base, through jrt:/).
//
//> using scala 3.7.1
//> using dep ch.epfl.scala::tasty-query:1.6.1

package d8

import java.net.URI
import java.nio.file.{FileSystems, Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Try

import tastyquery.Contexts.*
import tastyquery.Names.nme
import tastyquery.Symbols.*
import tastyquery.Types.*
import tastyquery.jdk.ClasspathLoaders

object TastyMain:

  def main(args: Array[String]): Unit =
    val opts = Args(args)
    val classes = Path.of(opts("--classes"))
    val extra = opts.get("--classpath").toList.flatMap: f =>
      Files.readString(Path.of(f)).split("[:\n]").map(_.trim).filter(_.nonEmpty).map(Path.of(_)).toList
    val jdk =
      if opts.flag("--jdk") then
        val jrt = FileSystems.getFileSystem(URI.create("jrt:/"))
        List(jrt.getPath("modules", "java.base"))
      else Nil

    val classpath = Model.timed("read the classpath")(ClasspathLoaders.read(classes :: extra ::: jdk))
    given Context = Model.timed("make the context")(Context.initialize(classpath))
    val types = Model.timed("extract the types"):
      ctx.findSymbolsByClasspathEntry(classpath.head).iterator.flatMap(collect).flatMap(info).toList.distinctBy(t => (t.name, t.kind))

    val failures = types.count(_.parents.exists(_.startsWith("?")))
    System.err.println(s"${types.size} types; $failures with a parent that did not resolve")
    opts.get("--text").foreach(f => Model.writeText(types, Path.of(f)))
    opts.get("--dot").foreach: f =>
      val scope = opts("--scope")
      Model.writeDot(types, scope, s"$scope (tasty-query)", Path.of(f))

  /** The class symbols and the type members that the source defines, at each depth. */
  private def collect(sym: TermOrTypeSymbol)(using Context): Iterator[TermOrTypeSymbol] = sym match
    case cls: ClassSymbol =>
      Iterator(cls) ++ Try(cls.declarations).getOrElse(Nil).iterator.flatMap(collect)
    case tm: TypeMemberSymbol => Iterator(tm)
    case t: TermSymbol if t.isEnumCase => Iterator(t)
    case _ => Iterator.empty

  /** A package object: `package object p` (`package$`), or the object of the top-level definitions of a file. */
  private def isPackageObject(cls: ClassSymbol): Boolean =
    val n = cls.name.toString
    n == "package$" || n.endsWith("$package$")

  private def info(sym: TermOrTypeSymbol)(using Context): Option[TypeInfo] = sym match
    case cls: ClassSymbol if isPackageObject(cls) || cls.isSynthetic => None
    case cls: ClassSymbol =>
      val kind =
        if cls.isModuleClass then "object"
        else if cls.isEnum && cls.isCaseClass then "enum-case"
        else if cls.isEnum then "enum"
        else if cls.isTrait then "trait"
        else if cls.isAbstractClass then "abstract"
        else "class"
      // The compiler adds the Mirror parents to a companion object after the typer. They are not in the source.
      val parents = Try(cls.parents.map(nameOf)).getOrElse(List("?parents")).filterNot(_.startsWith("scala.deriving.Mirror."))
      // The self type of an object is its own singleton type: not a design fact.
      val self    = if cls.isModuleClass then Nil else cls.givenSelfType.toList.flatMap(conjuncts).map(nameOf)
      // tasty-query 1.6.1 has no public test for the Sealed flag. A sealed type with no subtypes reads as not sealed.
      val isSealed = Try(cls.sealedChildren.nonEmpty).getOrElse(false)
      Some(TypeInfo(fullName(cls), kind, isSealed, parents, self))
    case tm: TypeMemberSymbol =>
      tm.typeDef match
        case TypeMemberDefinition.TypeAlias(alias) =>
          Some(TypeInfo(fullName(tm), "alias", false, Nil, aliasOf = Some(nameOf(alias))))
        case TypeMemberDefinition.OpaqueTypeAlias(_, alias) =>
          Some(TypeInfo(fullName(tm), "alias", false, Nil, aliasOf = Some(nameOf(alias))))
        case _ => None
    case t: TermSymbol =>
      Some(TypeInfo(fullName(t), "enum-value", false, List(nameOf(t.declaredType.asInstanceOf[Type]))))

  private def conjuncts(t: Type): List[Type] = t match
    case a: AndType => conjuncts(a.first) ++ conjuncts(a.second)
    case other      => List(other)

  /** The full name of a symbol, with dots and with no `$`. A package object adds nothing to the name. */
  private def fullName(sym: Symbol): String = sym match
    case p: PackageSymbol =>
      if p.isRootPackage || p.name == nme.EmptyPackageName then "" else p.fullName.toString
    case cls: ClassSymbol if isPackageObject(cls) => fullName(cls.owner)
    case s: TermOrTypeSymbol =>
      val owner = fullName(s.owner)
      val name  = s.name.toString.stripSuffix("$")
      if owner.isEmpty then name else s"$owner.$name"

  /** The full name of the class that a parent type names. It follows an alias when the classpath has the alias.
    * With no symbol, the name comes from the path of the type, and an alias stays an alias.
    */
  private def nameOf(t: Type)(using Context): String = t match
    case a: AppliedType   => nameOf(a.tycon)
    case a: AnnotatedType => nameOf(a.typ)
    case l: TypeLambda    => nameOf(l.resultType)
    case r: TypeRef =>
      Try(r.optSymbol).toOption.flatten match
        case Some(cls: ClassSymbol) => fullName(cls)
        case Some(tm: TypeMemberSymbol) =>
          tm.typeDef match
            case TypeMemberDefinition.TypeAlias(alias) => nameOf(alias)
            case _                                     => fullName(tm)
        case _ => "?" + pathOf(r)
    case other => "?" + other.showBasic

  private def pathOf(p: Prefix): String = p match
    case r: TypeRef    => joined(pathOf(r.prefix), r.name.toString.stripSuffix("$"))
    case r: TermRef    => joined(pathOf(r.prefix), r.name.toString)
    case r: PackageRef => if r.symbol.isRootPackage then "" else r.symbol.fullName.toString
    case t: ThisType   => pathOf(t.tref)
    case _             => ""

  private def joined(a: String, b: String) = if a.isEmpty then b else s"$a.$b"
