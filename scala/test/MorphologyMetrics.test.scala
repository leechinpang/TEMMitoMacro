package temmitomacro

class MorphologyMetricsSuite extends munit.FunSuite {
  test("form factor of a circle is 1") {
    val radius = 10.0
    val area = math.Pi * radius * radius
    val perimeter = 2.0 * math.Pi * radius
    assertEqualsDouble(MorphologyMetrics.formFactor(perimeter, area), 1.0, 1e-12)
  }

  test("aspect ratio is major divided by minor") {
    assertEqualsDouble(MorphologyMetrics.aspectRatio(20.0, 5.0), 4.0, 1e-12)
  }

  test("summary uses totals, not a mean of ratios, for area-weighted FF") {
    val particles = Seq(
      MorphologyMetrics.Particle(area = 10.0, perimeter = 12.0, major = 6.0, minor = 3.0),
      MorphologyMetrics.Particle(area = 30.0, perimeter = 22.0, major = 10.0, minor = 4.0)
    )
    val summary = MorphologyMetrics.summarize(particles).get
    val expectedAwff =
      ((12.0 * 12.0) / (4.0 * math.Pi) + (22.0 * 22.0) / (4.0 * math.Pi)) / 40.0
    val meanA = 20.0
    val expectedArea2 = ((100.0 + 900.0) / 2.0) / (meanA * meanA)
    assertEquals(summary.nParticles, 2)
    assertEqualsDouble(summary.meanArea, 20.0, 1e-12)
    assertEqualsDouble(summary.areaWeightedFormFactor, expectedAwff, 1e-12)
    assertEqualsDouble(summary.area2, expectedArea2, 1e-12)
    assertEqualsDouble(summary.meanAspectRatio, (2.0 + 2.5) / 2.0, 1e-12)
  }

  test("empty particle list has no summary") {
    assertEquals(MorphologyMetrics.summarize(Seq.empty), None)
  }
}
