package temmitomacro

import ij.ImagePlus
import ij.gui.{OvalRoi, PointRoi}
import ij.process.ShortProcessor
import java.io.File

/** Bodies whose class is known by construction; the same cases as pdl/t/lamellar_classify.t. */
class LamellarSuite extends munit.FunSuite {
  private val profile = Lamellar.loadProfile(new File("../profiles/lamellar-4000x.profile"))
  private val ppu = profile("px_per_um")

  private def frame(kind: String, a: Double = 60, b: Double = 60, cx: Double = 100): Lamellar.Plane = {
    val rng = new java.util.Random(7)
    val n = 200
    val data = Array.tabulate(n * n) { i =>
      val (x, y) = (i % n - cx, i / n - 100.0)
      val rho = math.sqrt(x * x / (a * a) + y * y / (b * b))
      val depth = (1 - rho) * math.min(a, b)
      val body = kind match {
        case _ if rho > 1 => 30000.0
        case "onion" => 9000 + 12000 * (0.5 + 0.5 * math.cos(2 * math.Pi * depth / 14 + math.Pi))
        case "solid" => 9000.0
        case "hollow" => if (rho < 0.62) 27000.0 else 9000.0
        case "saturated" => 300 + 300 * math.cos(depth / 2) // clipped to black, with a faint ripple
        case "none" => 30000.0
      }
      val sd = if (kind == "saturated" && rho <= 1) 40 else 800
      if (i % n < 10 && i / n < 10) 300.0 // a frame's blackest grey is darker than the body
      else math.rint(math.max(0, math.min(65535, body + sd * rng.nextGaussian())))
    }
    new Lamellar.Plane(n, n, data)
  }

  private def measure(im: Lamellar.Plane, x: Double = 100): Lamellar.Features =
    Lamellar.features(Lamellar.context(im, None, profile), Lamellar.Candidate("1", x, 100, 120 / ppu), Nil, profile)

  private def classOf(im: Lamellar.Plane, x: Double = 100): String = Lamellar.classify(measure(im, x), profile)

  test("box blur repeats the edge pixel, as conv2d Reflect does") {
    val im = new Lamellar.Plane(5, 5, Array.tabulate(25)(i => math.pow(i % 5, 2)))
    val row = Lamellar.boxBlur(im, 1).data.slice(10, 15)
    Seq(1, 5, 14, 29, 41).map(_ / 3.0).zip(row).foreach { case (want, got) => assertEqualsDouble(got, want, 1e-12) }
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

  test("a profile without a needed number is refused") {
    val f = File.createTempFile("lamellar", ".profile")
    java.nio.file.Files.writeString(f.toPath, "px_per_um=366.72\n")
    val e = intercept[IllegalArgumentException](Lamellar.loadProfile(f))
    assert(e.getMessage.contains("turns_min"))
    f.delete()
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

  test("Fiji entry refuses an image calibrated for another magnification") {
    val imp = image(frame("onion"))
    imp.getCalibration.setUnit("um")
    imp.getCalibration.pixelWidth = 1 / 183.36
    intercept[IllegalArgumentException](LamellarRun.runOnImage(imp, Seq(new PointRoi(100.0, 100.0)), 0.3, 0, profile))
  }
}
