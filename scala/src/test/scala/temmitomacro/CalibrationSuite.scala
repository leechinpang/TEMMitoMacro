package temmitomacro

class CalibrationSuite extends munit.FunSuite {
  test("one pixel size is not a mixed folder") {
    val samples = Seq(
      Calibration.Sample("a", "nm", 2.5, 2.5),
      Calibration.Sample("b", "nm", 2.5, 2.5)
    )
    assertEquals(Calibration.describeMixed(samples), None)
    assertEquals(Calibration.describeMixed(Seq.empty), None)
  }

  test("different pixel width or unit is mixed") {
    val samples = Seq(
      Calibration.Sample("a", "nm", 2.5, 2.5),
      Calibration.Sample("b", "nm", 5.0, 2.5),
      Calibration.Sample("c", "um", 2.5, 2.5)
    )
    val message = Calibration.describeMixed(samples).get
    assert(message.contains("a:"))
    assert(message.contains("b:"))
    assert(message.contains("c:"))
    assert(message.contains("pixelWidth=5.0"))
    assert(message.contains("unit=um"))
  }
}