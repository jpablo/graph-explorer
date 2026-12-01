package org.jpablo.graphexplorer.gxcore.extract

import munit.FunSuite

/** The protobuf reader and a corrupt length.
  *
  * Before the fix, a length near `Long.MaxValue` made `dataStart + length` overflow, so the bounds check passed, the
  * position went back to the start, and the reader looped until the JVM ran out of memory. Do not run this spec on a
  * build without the fix: it stops the test JVM.
  */
class ProtobufSpec extends FunSuite:

  test("a length that ends after the message is an error, also when the end overflows a Long"):
    // Field 1, wire type 2, and the length 2^63 - 10: 10 + length is Long.MinValue.
    val bytes = Array(0x0a, 0xf6, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0x7f).map(_.toByte)
    assert(Protobuf.fields(Slice(bytes)).isLeft)

  test("a length that ends one byte after the message is an error"):
    val bytes = Array(0x0a, 0x03, 'a', 'b').map(_.toByte)
    assert(Protobuf.fields(Slice(bytes)).isLeft)
