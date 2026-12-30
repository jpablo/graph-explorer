package org.jpablo.graphexplorer.graphviz.output

import munit.ScalaCheckSuite
import org.scalacheck.{Gen, Prop}

import java.math.{BigDecimal as JBigDecimal, MathContext, RoundingMode}

/** The number formats of the writers, against the C formats that Graphviz uses.
  * viz-js is emscripten, so its `printf` is the one of musl. The expected
  * strings come from C `printf`.
  */
class NumberFormatSpec extends ScalaCheckSuite:

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(2000)

  private def table(f: Double => String)(rows: (Double, String)*): Unit =
    rows.foreach((x, expected) => assertEquals(f(x), expected, s"value $x"))

  // ── g5: C `%.5g` ────────────────────────────────────────────────────────

  test("g5: a value from 0.0001 to 99999 has no exponent"):
    table(Output.g5)(
      0.0      -> "0",
      1.0      -> "1",
      27.0     -> "27",
      0.0001   -> "0.0001",
      0.088202 -> "0.088202",
      36.3208  -> "36.321",
      315.0    -> "315",
      12372.68 -> "12373",
      99999.0  -> "99999"
    )

  test("g5: a value less than 0.0001 has an exponent"):
    table(Output.g5)(
      9.9509e-05  -> "9.9509e-05",
      0.00001     -> "1e-05",
      1.23456e-7  -> "1.2346e-07",
      3.5527e-15  -> "3.5527e-15",
      1.5e-100    -> "1.5e-100"
    )

  test("g5: a value of 100000 or more has an exponent"):
    table(Output.g5)(
      100000.0  -> "1e+05",
      108000.0  -> "1.08e+05",
      123456.0  -> "1.2346e+05",
      1234567.0 -> "1.2346e+06",
      1.5e100   -> "1.5e+100"
    )

  test("g5: a negative value keeps its sign in both forms"):
    table(Output.g5)(
      -27.5       -> "-27.5",
      -9.9509e-05 -> "-9.9509e-05",
      -123456.0   -> "-1.2346e+05"
    )

  // C reads the exponent AFTER the rounding.
  test("g5: a value that rounds up to the next power of ten uses the new exponent"):
    table(Output.g5)(
      99999.4       -> "99999",
      99999.6       -> "1e+05",
      -99999.6      -> "-1e+05",
      999999.0      -> "1e+06",
      0.00009999949 -> "9.9999e-05",
      0.0000999996  -> "0.0001",
      0.00000999996 -> "1e-05",
      9.99996       -> "10"
    )

  test("g5: an exact tie goes to the even digit"):
    table(Output.g5)(
      10000.5  -> "10000",
      10001.5  -> "10002",
      100005.0 -> "1e+05",
      100015.0 -> "1.0002e+05"
    )

  property("g5: the text has the value with 5 digits, and an exponent only where C has one"):
    val values =
      for
        m <- Gen.choose(1.0, 10.0)
        e <- Gen.choose(-12, 9)
        s <- Gen.oneOf(1.0, -1.0)
      yield s * m * math.pow(10, e)
    Prop.forAll(values): x =>
      val text    = Output.g5(x)
      val rounded = JBigDecimal(x).round(MathContext(5, RoundingMode.HALF_EVEN))
      val size    = rounded.abs
      val plain   = size.compareTo(JBigDecimal("0.0001")) >= 0 && size.compareTo(JBigDecimal("100000")) < 0
      assertEquals(JBigDecimal(text).compareTo(rounded), 0, s"$x gave $text")
      assertEquals(text.contains('e'), !plain, s"$x gave $text")

  // ── g6: C `%g` ──────────────────────────────────────────────────────────

  test("g6: C %g, also for a value that rounds up to the next power of ten"):
    table(Svg.g6)(
      0.0           -> "0",
      1.0           -> "1",
      0.666667      -> "0.666667",
      -127.5        -> "-127.5",
      123456.0      -> "123456",
      1234567.0     -> "1.23457e+06",
      999999.6      -> "1e+06",
      0.000012345   -> "1.2345e-05",
      0.00009999999 -> "0.0001"
    )

  // ── stroke-width: `gvprintdouble` (C `%.02f` with no trailing zeros) ─────

  test("strokeWidth: two decimals, and no attribute for a width that prints as 1"):
    def attr(v: String) = s""" stroke-width="$v""""
    table(Svg.strokeWidth)(
      1.0      -> "",
      1.004    -> "",
      0.996    -> "",
      1.006    -> attr("1.01"),
      0.5      -> attr("0.5"),
      2.0      -> attr("2"),
      1.234    -> attr("1.23"),
      2.675    -> attr("2.67"),
      0.001    -> attr("0"),
      123456.0 -> attr("123456")
    )

end NumberFormatSpec
