package temmitomacro

import ij.ImagePlus
import ij.gui.{OvalRoi, PointRoi}
import ij.process.ShortProcessor
import java.io.File

/** Bodies whose class is known by construction; the same cases as pdl/t/lamellar_classify.t. */
class LamellarSuite extends munit.FunSuite {
  private val profile = Lamellar.loadProfile(new File("../profiles/lamellar-4000x.profile"))
  private val ppu = profile("px_per_um")

  private def frame(kind: String, a: Double = 60, b: Double = 60, cx: Double = 100): Lamellar.Plane =
    SyntheticBodies.lamellar(kind, a, b, cx)

  private def measure(im: Lamellar.Plane, x: Double = 100): Lamellar.Features =
    Lamellar.features(Lamellar.context(im, None, profile), Lamellar.Candidate("1", x, 100, 120 / ppu), Nil, profile)

  private def classOf(im: Lamellar.Plane, x: Double = 100): String = Lamellar.classify(measure(im, x), profile)

  test("box blur mirrors the image about its border, as conv2d Reflect does") {
    val im = new Lamellar.Plane(5, 5, Array.tabulate(25)(i => math.pow(i % 5, 2)))
    val row = Lamellar.boxBlur(im, 1).data.slice(10, 15)
    Seq(1, 5, 14, 29, 41).map(_ / 3.0).zip(row).foreach { case (want, got) => assertEqualsDouble(got, want, 1e-12) }
    // At 2 px the first pixel outside is the edge pixel and the second is the one next to it: 1 + 0 + 0 + 1 + 4.
    // Repeating the edge pixel would give 0 + 0 + 0 + 1 + 4.
    val wide = new Lamellar.Plane(6, 6, Array.tabulate(36)(i => math.pow(i % 6, 2)))
    val far = Lamellar.boxBlur(wide, 2).data.slice(18, 24)
    Seq(6, 14, 30, 55, 79, 91).map(_ / 5.0).zip(far).foreach { case (want, got) => assertEqualsDouble(got, want, 1e-12) }
  }

  test("outline recovers a known radius and aspect ratio") {
    val round = measure(frame("solid"))
    assertEqualsDouble(round.diamUm * ppu / 2, 60, 2)
    assertEqualsDouble(round.aspect, 1, 0.05)
    assertEqualsDouble(measure(frame("onion", 75, 50)).aspect, 1.5, 0.12)
  }

  test("bright lines are followed; one wall, a pale core and speckle are not lines") {
    val (onion, solid, hollow) = (measure(frame("onion")), measure(frame("solid")), measure(frame("hollow")))
    // three bright rings under 60 px: 2 pi (53 + 39 + 25) px of line over a 94 px quarter turn
    assertEqualsDouble(onion.turns, 7.8, 2.5)
    assertEquals(solid.turns, 0.0)
    assertEquals(hollow.turns, 0.0)
    assertEqualsDouble(onion.speckle, solid.speckle, 0.004)
  }

  test("classes") {
    assertEquals(classOf(frame("onion")), "L?")
    assertEquals(classOf(frame("onion", 70, 50)), "L?")
    assertEquals(classOf(frame("solid")), "D")
    assertEquals(classOf(frame("hollow")), "D")
    assertEquals(classOf(frame("saturated")), "Dsat")
    assertEquals(classOf(frame("none")), "untraced")
  }

  test("a clipped interior is unreadable, not lamellar") {
    val f = measure(frame("saturated"))
    assert(f.turns >= profile("turns_min")) // the ripple alone would pass as lines
    assert(f.speckle < profile("min_speckle"))
    assertEquals(Lamellar.classify(f, profile), "Dsat")
  }

  test("a body cut by the frame edge is not classified as if it were whole") {
    assertEquals(classOf(frame("onion", cx = 20), 20), "edge")
  }

  test("a profile has to hold every needed number, as a number") {
    val f = File.createTempFile("lamellar", ".profile")
    java.nio.file.Files.writeString(f.toPath, "px_per_um=366.72\n")
    val e = intercept[IllegalArgumentException](Lamellar.loadProfile(f))
    assert(e.getMessage.contains("turns_min"))
    val shipped = java.nio.file.Files.readString(new File("../profiles/lamellar-4000x.profile").toPath)
    java.nio.file.Files.writeString(f.toPath, shipped.replaceFirst("(?m)^turns_min=.*$", "turns_min=O.3"))
    val word = intercept[IllegalArgumentException](Lamellar.loadProfile(f))
    assert(word.getMessage.contains("turns_min is not a number: O.3"), word.getMessage)
    // toDouble alone takes these; the Perl version reads them as 0 or as something else
    Seq("NaN", "1d", "0x10", "Infinity", " 1").foreach(t => intercept[IllegalArgumentException](Lamellar.number(t, "x")))
    assertEquals(Seq("1", "-1.5", ".5", "2.", "1e3", "+3E-2").map(Lamellar.number(_, "x")), Seq(1.0, -1.5, 0.5, 2.0, 1000.0, 0.03))
    assertEquals(profile("edge_rise"), 1800.0) // the shipped profile states the outline cutoffs
    f.delete()
  }

  test("the class does not depend on brightness or gain") {
    val im = frame("onion")
    val seen = Seq((1.0, 0.0), (0.6, 4000.0)).map { case (gain, offset) =>
      val f = measure(new Lamellar.Plane(im.w, im.h, im.data.map(v => math.rint(v * gain + offset))))
      ("%.1f".formatLocal(java.util.Locale.ROOT, f.turns), "%.2f".formatLocal(java.util.Locale.ROOT, f.uMean))
    }
    assertEquals(seen(1), seen(0))
  }

  // The outline is found from rises of more than 1800 grey levels, so it depends on how the file counts grey.
  // Before this was said anywhere, an 8-bit frame gave a full table of "untraced".
  test("the outline cutoffs are grey levels of the file") {
    val im8 = SyntheticBodies.eighth(frame("onion"))
    val e = intercept[IllegalArgumentException](measure(im8))
    assert(e.getMessage.matches("the frame's greys span \\d+ levels.*no outline can be traced.*"), e.getMessage)
    val p8 = Lamellar.Profile(profile.values ++ Seq("edge_rise", "edge_rise_far", "edge_slack").map(k => k -> profile(k) / 256))
    val c = Lamellar.Candidate("1", 100, 100, 120 / ppu)
    assertEquals(Lamellar.classify(Lamellar.features(Lamellar.context(im8, None, p8), c, Nil, p8), p8), "L?")
    val none = Lamellar.Profile(profile.values + ("edge_rise" -> 25000.0)) // the body stands 21000 above its inside
    assertEquals(Lamellar.classify(Lamellar.features(Lamellar.context(frame("onion"), None, none), c, Nil, none), none), "untraced")
  }

  test("a point outside the frame is at the edge, however far") {
    val ctx = Lamellar.context(frame("onion"), None, profile)
    Seq((5000.0, 100.0), (-5000.0, 100.0), (100.0, 5000.0), (199.6, 100.0)).foreach { case (x, y) =>
      val f = Lamellar.features(ctx, Lamellar.Candidate("1", x, y, 120 / ppu), Nil, profile)
      assertEquals((Lamellar.classify(f, profile), f.found), ("edge", 0), s"at $x, $y")
    }
    // 199.4 is in the last pixel: looked at, and still at the edge
    val in = Lamellar.features(ctx, Lamellar.Candidate("1", 199.4, 100, 120 / ppu), Nil, profile)
    assertEquals(Lamellar.classify(in, profile), "edge")
  }

  private def image(im: Lamellar.Plane): ImagePlus =
    new ImagePlus("t", new ShortProcessor(im.w, im.h, im.data.map(_.toInt.toShort), null))

  test("Fiji entry: a drawn shape and a point give the batch class, with an outline each") {
    val imp = image(frame("onion"))
    val table = LamellarRun.runOnImage(imp, Seq(new OvalRoi(40, 40, 120, 120), new PointRoi(100.0, 100.0)), 120 / ppu, 0, profile)
    assertEquals(table.size, 2)
    assertEquals(table.getStringValue("class", 0), "L?")
    assertEquals(imp.getOverlay.size, 2)
  }

  // A drawn shape is bounded by pixel corners and a candidate is in pixel centres: the oval over pixels 48 to 168
  // has pixel 108 at its centre. Half a pixel is not nothing to this rule: moved by it, 18 of 447 candidates on six
  // INS-1E frames changed class (2026-12-30). The oval is drawn 8 px off the body, so that the tracer keeps the
  // centre it is given and the half pixel shows.
  test("Fiji entry: a drawn shape is traced from the pixel at its centre, as the batch traces it") {
    val im = frame("onion")
    val ctx = Lamellar.context(im, None, profile)
    def from(x: Double, y: Double): Lamellar.Features =
      Lamellar.features(ctx, Lamellar.Candidate("1", x, y, 121 / ppu), Nil, profile)
    val (centre, corner) = (from(108, 100), from(108.5, 100.5))
    assert(centre.traced && (centre.areaPx, centre.turns) != (corner.areaPx, corner.turns), s"$centre $corner")
    val table = LamellarRun.runOnImage(image(im), Seq(new OvalRoi(48, 40, 121, 121)), 0.3, 0, profile)
    assertEquals(table.getValue("area_px", 0), centre.areaPx.toDouble)
    assertEquals(table.getValue("turns", 0), centre.turns)
  }

  test("Fiji entry refuses a colour image and a bar as tall as the image") {
    val colour = new ImagePlus("c", new ij.process.ColorProcessor(200, 200))
    val e = intercept[IllegalArgumentException](LamellarRun.runOnImage(colour, Seq(new PointRoi(100.0, 100.0)), 0.3, 0, profile))
    assert(e.getMessage.contains("is not a grey image"), e.getMessage)
    val tall = intercept[IllegalArgumentException](
      LamellarRun.runOnImage(image(frame("onion")), Seq(new PointRoi(100.0, 100.0)), 0.3, 200, profile)
    )
    assert(tall.getMessage.contains("--bar 200 leaves no row"), tall.getMessage)
  }

  test("Fiji entry refuses an image calibrated for another magnification") {
    val imp = image(frame("onion"))
    imp.getCalibration.setUnit("um")
    imp.getCalibration.pixelWidth = 1 / 183.36
    intercept[IllegalArgumentException](LamellarRun.runOnImage(imp, Seq(new PointRoi(100.0, 100.0)), 0.3, 0, profile))
  }
}
