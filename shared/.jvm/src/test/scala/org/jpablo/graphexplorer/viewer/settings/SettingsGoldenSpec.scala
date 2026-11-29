package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite

/** The golden file of the settings (ADR 0005, "Verification"): the whole table of the effects, as text.
  *
  * A change of a rule changes the table, and the test fails. To accept the change: run the test, copy the file that
  * the failure names over the golden file, and review the diff. The header of the golden file repeats this.
  */
class SettingsGoldenSpec extends FunSuite:

  test("the table of the effects is the golden file"):
    val actual = SettingsTable.render()
    SettingsTable.read(SettingsTable.goldenPath) match
      case Some(golden) if golden == actual => ()
      case golden =>
        SettingsTable.write(SettingsTable.actualPath, actual)
        val firstDiff =
          golden.fold("the golden file does not exist"): g =>
            val (gl, al) = (g.linesIterator.toVector, actual.linesIterator.toVector)
            val i        = gl.indices.find(i => al.lift(i) != Some(gl(i))).getOrElse(gl.size)
            s"line ${i + 1}:\n  golden: ${gl.lift(i).getOrElse("<end>")}\n  actual: ${al.lift(i).getOrElse("<end>")}"
        fail(
          s"""The table of the effects differs from ${SettingsTable.goldenPath} ($firstDiff).
             |To accept the new table, run:
             |  cp ${SettingsTable.actualPath} ${SettingsTable.goldenPath}""".stripMargin
        )
