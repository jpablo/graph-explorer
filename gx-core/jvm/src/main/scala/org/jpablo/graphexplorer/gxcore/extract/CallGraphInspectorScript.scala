package org.jpablo.graphexplorer.gxcore.extract

/** The source of the TASTy inspector that `gx extract --notation call-graph` runs with scala-cli ([[TastyInspector]]).
  * The source is a string and not a resource file, because the native `gx` has no resource settings. The comment at
  * the top of the source gives the arguments and the output.
  */
object CallGraphInspectorScript:

  /** The main method of the source. */
  val MainClass = "runCallGraphInspector"

  val source: String =
    """// The TASTy inspector of `gx extract --notation call-graph`. gx writes this file to its cache folder and runs it with
// scala-cli, with the scala3-tasty-inspector of the Scala version of the TASTy files: an inspector reads only the TASTy
// of its own Scala version or of an older one. It comes from scripts/callgraph/CallGraph.scala of dspy4s.
//
// Arguments: OUT CLASSPATH_FILE TASTY_LIST_FILE. The two files have one path on each line.
//
// The output has one line for each fact, with tabs between the fields:
//   N  member  kind  owner  owner-kind  package  file:line   a member that the TASTy files define
//   E  caller  callee  count  file:line                      the body of caller refers to callee, count times
//   O  base  impl  file:line                                 impl overrides base, so a call of base can run impl
//
// A member is a def, a val, a lazy val or a var of a class, a trait, an object or a file (a top-level definition).
// The kinds are `def`, `val`, `lazy val` and `var`. The owner kinds are `class`, `trait`, `object`, `enum`, `file` and
// `anonymous`. The facts name only the members of the TASTy files: a reference to a member of a dependency is not a
// fact. The caller of a reference in a lambda or in a local def is the member that holds it. The file:line of a
// reference is its first place. The inspector skips the members that the compiler makes and the constructor
// parameters, because they are not a part of the design. Scala keeps `$` for the names that the compiler makes, and
// some of them have no Synthetic flag, for example the default arguments `f$default$1` and the givens of a `derives`
// clause `derived$CanEqual`. Thus a member with a `$` in its name is skipped too.

import scala.quoted.*
import scala.tasty.inspector.*
import java.nio.file.*
import scala.jdk.CollectionConverters.*
import scala.collection.mutable

// The main method and the class have names that differ in more than the case, because a macOS file system does not
// keep two class files whose names differ only in the case.
@main def runCallGraphInspector(outFile: String, cpFile: String, listFile: String): Unit =
  def lines(file: String): List[String] = Files.readAllLines(Paths.get(file)).asScala.toList.filter(_.nonEmpty)
  val tastys = lines(listFile)
  val out    = new java.io.PrintWriter(outFile, "UTF-8")
  try TastyInspector.inspectAllTastyFiles(tastys, Nil, lines(cpFile))(new GxCallGraph(out))
  finally out.close()
  System.err.println(s"read ${tastys.size} TASTy files")

class GxCallGraph(out: java.io.PrintWriter) extends Inspector:
  def inspect(using Quotes)(tastys: List[Tasty[quotes.type]]): Unit =
    import quotes.reflect.*

    def isMember(s: Symbol): Boolean = !s.isNoSymbol && s.maybeOwner.isClassDef
    def isCandidate(s: Symbol): Boolean =
      (s.isDefDef || s.isValDef) && isMember(s) && !s.isClassConstructor && !s.name.contains('$') &&
        !s.flags.is(Flags.Module) && !s.flags.is(Flags.Synthetic) && !s.flags.is(Flags.ParamAccessor)

    def where(t: Tree): String =
      try
        val file = t.pos.sourceFile
        file.getJPath.map(_.toString).getOrElse(file.path) + ":" + (t.pos.startLine + 1)
      catch case _: Throwable => ""

    def kindOf(s: Symbol): String =
      if s.isDefDef then "def"
      else if s.flags.is(Flags.Lazy) then "lazy val"
      else if s.flags.is(Flags.Mutable) then "var"
      else "val"

    def ownerKind(o: Symbol): String =
      if o.name.startsWith("$anon") then "anonymous"
      else if o.flags.is(Flags.Module) then (if o.name.endsWith("$package$") then "file" else "object")
      else if o.flags.is(Flags.Trait) then "trait"
      else if o.flags.is(Flags.Enum) then "enum"
      else "class"

    def packageOf(s: Symbol): String =
      var p = s
      while !p.isNoSymbol && !p.isPackageDef do p = p.maybeOwner
      if p.isNoSymbol then "" else p.fullName

    def eachTasty(traverser: TreeTraverser): Unit =
      tastys.foreach: t =>
        try traverser.traverseTree(t.ast)(t.ast.symbol)
        catch case e: Throwable => System.err.println(s"skip ${t.path}: $e")

    // The first pass finds the members, so that the second pass knows each member before it reads a reference.
    val defined = mutable.LinkedHashMap[Symbol, String]()
    object Members extends TreeTraverser:
      override def traverseTree(tree: Tree)(owner: Symbol): Unit =
        tree match
          case d: Definition if isCandidate(d.symbol) && !defined.contains(d.symbol) => defined(d.symbol) = where(d)
          case _                                                                     => ()
        super.traverseTree(tree)(owner)
    eachTasty(Members)

    // The member that holds a reference: go out of the lambdas, the local defs and the local vals.
    def enclosing(s0: Symbol): Symbol =
      var s = s0
      while !s.isNoSymbol && !s.isPackageDef && !s.isClassDef && !defined.contains(s) do s = s.maybeOwner
      s

    val calls     = mutable.LinkedHashMap[(Symbol, Symbol), (Int, String)]()
    val overrides = mutable.LinkedHashMap[(Symbol, Symbol), String]()
    object References extends TreeTraverser:
      override def traverseTree(tree: Tree)(owner: Symbol): Unit =
        tree match
          case d: Definition if defined.contains(d.symbol) =>
            d.symbol.allOverriddenSymbols.filter(defined.contains).foreach: base =>
              if !overrides.contains((base, d.symbol)) then overrides((base, d.symbol)) = defined(d.symbol)
          // Not only the applied calls: a method alone (for example `foldLeft(z)(evolve)`) is also a reference.
          case r: Ref if defined.contains(r.symbol) =>
            val from = enclosing(owner)
            if defined.contains(from) then
              calls((from, r.symbol)) = calls.get((from, r.symbol)) match
                case Some((n, first)) => (n + 1, first)
                case None             => (1, where(r))
          case _ => ()
        super.traverseTree(tree)(owner)
    eachTasty(References)

    for (s, site) <- defined do
      val o = s.owner
      out.println(Seq("N", s.fullName, kindOf(s), o.fullName, ownerKind(o), packageOf(s), site).mkString("\t"))
    for ((caller, callee), (n, site)) <- calls do
      out.println(Seq("E", caller.fullName, callee.fullName, n.toString, site).mkString("\t"))
    for ((base, impl), site) <- overrides do out.println(Seq("O", base.fullName, impl.fullName, site).mkString("\t"))
"""
