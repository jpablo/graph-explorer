package org.jpablo.graphexplorer.gx

import org.jpablo.graphexplorer.gxcore.fs.{AccessPolicy, Audit}
import org.jpablo.graphexplorer.gxcore.model.LibraryEntry

import java.nio.file.{Files, Path}

/** One run of the CLI for the specs of one command (`ExtractCliSpec`, `ExportCliSpec`). The library and the folder
  * for new diagrams are in `dir`, so no run can reach the real `~/.graph-explorer`. `CliSpec` keeps its own, larger
  * harness.
  */
final class TestRun(dir: Path, cwd: Path, configure: CliEnv => CliEnv = identity):
  private val out = StringBuilder()
  private val err = StringBuilder()

  val env: CliEnv = configure(CliEnv(
    gxHome = dir.resolve("gx-home"),
    diagramsDir = dir.resolve("diagrams"),
    policy = AccessPolicy(Nil, Nil),
    audit = Audit(dir.resolve("audit.jsonl"), () => 1000L),
    cwd = cwd,
    out = s => out.append(s).append('\n'),
    err = s => err.append(s).append('\n'),
    stdin = () => "",
    now = () => 1000L
  ))

  def apply(args: String*): Int                = Cli.run(args.toVector, env)
  def stdout: String                           = out.toString
  def stderr: String                           = err.toString
  def entry(file: Path): Option[LibraryEntry] = env.library.get(file.toRealPath().toString).toOption

object TestRun:
  def apply(dir: Path): TestRun            = new TestRun(dir, dir)
  def apply(dir: Path, cwd: Path): TestRun = new TestRun(dir, cwd)

  /** A run with a change to the environment, for example a fake inspector of TASTy files. */
  def apply(dir: Path, configure: CliEnv => CliEnv): TestRun = new TestRun(dir, dir, configure)

  def deleteTree(dir: Path): Unit =
    Files.walk(dir).sorted(java.util.Comparator.reverseOrder()).forEach(Files.deleteIfExists(_))
