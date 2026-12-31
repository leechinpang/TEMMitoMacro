package temmitomacro

import ij.gui.{PointRoi, Roi}
import java.io.File

/** Vesicles with known answers; the same cases as pdl/t/granule_classify.t. */
class GranuleSuite extends munit.FunSuite {
  private val p = Granule.loadProfile(new File("../profiles/granule-4000x.profile"))
  private val nm = 1000 / p("px_per_um")
  import SyntheticBodies.granule

  private def ctx(im: Lamellar.Plane): Granule.Context = Granule.context(im, None, p)
  // looked at from a point off the middle, as detector points are
  private def look(im: Lamellar.Plane): Granule.Features = Granule.features(ctx(im), 165, 157, p)
  private def call(im: Lamellar.Plane): String = Granule.classify(look(im), p)

  test("a dark core in a halo is mature?, with the size it was drawn with") {
    val f = look(granule("mature"))
    assertEquals(Granule.classify(f, p), "mature?")
    assertEqualsDouble(f("rim_diam_nm"), 88 * nm, 8)
    assertEqualsDouble(f("rim_halo_nm"), 0.38 * 44 * nm, 6)
    assertEqualsDouble(f("rim_aspect"), 1, 0.08)
    assertEqualsDouble(f("rim_halo"), 1, 0.05)
    assertEqualsDouble(look(granule("mature", stretch = 1.3))("rim_aspect"), 1.3, 0.1)
  }

  test("a grey core is immature?, however wide the halo") {
    assertEquals(call(granule("immature")), "immature?")
    val f = look(granule("immature", core = 0.45))
    assert(f("rim_halo_nm") > 55)
    assertEquals(Granule.classify(f, p), "immature?")
  }

  test("a lucent lumen is empty?, also when clipped to white") {
    val f = look(granule("empty"))
    assertEquals(Granule.classify(f, p), "empty?")
    assertEqualsDouble(f("lum_diam_nm"), 88 * nm, 8)
    assertEquals(call(granule("white")), "empty?")
  }

  test("what is no granule is not flagged") {
    assertEquals(call(granule("none")), "not")
    assertEquals(call(granule("dense")), "not")
    assertEquals(call(granule("empty", stretch = 2.2)), "not")
    val f = look(granule("mature", r = 20))
    assertEquals((f("rim_score"), Granule.classify(f, p)), (0.0, "not"))
    assertEquals(call(granule("empty", r = 18)), "not")
  }

  test("the grey levels of the file do not matter") {
    val im = granule("mature")
    val a = Granule.features(ctx(im), 160, 160, p)
    val b = Granule.features(ctx(new Lamellar.Plane(im.w, im.h, im.data.map(_ / 4 + 100))), 160, 160, p)
    Seq("rim_diam_nm", "core_dark", "rim_score").foreach(k => assertEqualsDouble(b(k), a(k), 0.01))
  }

  test("near the edge nothing is looked at, and a flat frame is refused") {
    val c = ctx(granule("none"))
    Seq((82.0, 160.0), (160.0, 237.0), (-5.0, 9000.0)).foreach { case (x, y) =>
      assertEquals(Granule.classify(Granule.features(c, x, y, p), p), "edge")
    }
    intercept[IllegalArgumentException](ctx(new Lamellar.Plane(200, 200, Array.fill(40000)(500.0))))
  }

  test("the rule") {
    def rule(v: (String, Double)*): String = Granule.classify(Granule.Features(v.toMap, None, None), p)
    assertEquals(rule(), "not")
    assertEquals(rule("edge" -> 1, "rim_score" -> 1), "edge")
    assertEquals(rule("rim_score" -> 0.5, "core_dark" -> 1.05), "mature?")
    assertEquals(rule("rim_score" -> 0.5, "core_dark" -> 1.0), "immature?")
    assertEquals(rule("lum_score" -> 0.5), "empty?")
    assertEquals(rule("rim_score" -> 0.05, "lum_score" -> 0.2), "not")
    assertEquals(rule("rim_score" -> 0.3, "lum_score" -> 0.9), "empty?")
    assertEquals(rule("rim_score" -> 0.9, "lum_score" -> 0.4), "immature?")
  }

  test("Fiji entry: a point and a shape give the batch numbers; another magnification is refused") {
    val im = granule("mature")
    val imp = SyntheticBodies.image(im)
    val table = GranuleRun.runOnImage(imp, Seq(new PointRoi(160.0, 160.0), new Roi(150, 150, 21, 21)), 0, p)
    val f = Granule.features(ctx(im), 160, 160, p)
    for (i <- 0 to 1) {
      assertEqualsDouble(table.getValue("rim_diam_nm", i), f("rim_diam_nm"), 1e-6)
      assertEquals(table.getStringValue("class", i), "mature?")
    }
    assertEquals(imp.getOverlay.size, 2)
    imp.getCalibration.setUnit("um")
    imp.getCalibration.pixelWidth = 1 / 183.36
    intercept[IllegalArgumentException](GranuleRun.runOnImage(imp, Seq(new PointRoi(160.0, 160.0)), 0, p))
  }
}
