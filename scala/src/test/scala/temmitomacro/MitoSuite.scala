package temmitomacro

import ij.ImagePlus
import ij.gui.{PointRoi, PolygonRoi, Roi}
import ij.process.ShortProcessor
import java.io.File
import temmitomacro.Mito.Pt

/** Shapes with known answers; the same cases as pdl/t/mito_measure.t. */
class MitoSuite extends munit.FunSuite {
  private val real = Mito.loadProfile(new File("../profiles/mito-4000x.profile"))
  private val profile = Lamellar.Profile(real.values + ("px_per_um" -> 100.0))

  private def ellipse(cx: Double, cy: Double, a: Double, b: Double, n: Int = 40): IndexedSeq[Pt] =
    (0 until n).map { k => val t = 2 * math.Pi * k / n; Pt(cx + a * math.cos(t), cy + b * math.sin(t)) }

  /** A grey elliptic matrix with a dark membrane and straight dark folds 14 px apart. */
  private def frame(folds: Int, foldLen: Double = 80, tilt: Double = 0): Lamellar.Plane = {
    val rng = new java.util.Random(11)
    val n = 300
    val r = math.toRadians(tilt)
    val data = Array.tabulate(n * n) { i =>
      val (x, y) = (i % n - 150.0, i / n - 150.0)
      val depth = (1 - math.sqrt(x * x / 8100 + y * y / 2025)) * 45
      val (along, across) = (x * math.cos(r) + y * math.sin(r), -x * math.sin(r) + y * math.cos(r))
      val onFold = (1 to folds).exists { k =>
        math.abs(across - 14 * (k - (folds + 1) / 2.0)) < 1.5 && math.abs(along) <= foldLen / 2
      }
      val grey = if (onFold || math.abs(depth) < 2) 11000.0 else if (depth >= 0) 21000.0 else 30000.0
      if (i % n < 10 && i / n < 10) 300.0 else math.rint(math.max(0, math.min(65535, grey + 800 * rng.nextGaussian())))
    }
    new Lamellar.Plane(n, n, data)
  }

  private val body = ellipse(150, 150, 90, 45)
  private def look(im: Lamellar.Plane, c: IndexedSeq[Pt] = body): Mito.Features =
    Mito.features(Lamellar.context(im, None, profile), c, profile)

  test("a rectangle has the size and shape it was drawn with") {
    val f = Mito.shape(Vector(Pt(10, 20), Pt(210, 20), Pt(210, 70), Pt(10, 70)), 100)
    assertEqualsDouble(f.areaUm2, 1, 1e-12)
    assertEqualsDouble(f.perimUm, 5, 1e-12)
    assertEqualsDouble(f.aspect, 4, 1e-9)
    assertEqualsDouble(f.majorUm * f.minorUm * math.Pi / 4, 1, 1e-9)
    assertEqualsDouble(f.feretUm, math.sqrt(200.0 * 200 + 50 * 50) / 100, 1e-12)
    assertEqualsDouble(f.x, 110, 1e-9)
    assertEqualsDouble(f.y, 45, 1e-9)
  }

  test("direction and starting vertex do not matter") {
    val c = Vector(Pt(0, 0), Pt(60, 5), Pt(80, 40), Pt(30, 55), Pt(-5, 30))
    val ref = Mito.shape(c, 100)
    Seq(c.reverse, c.drop(2) ++ c.take(2)).map(Mito.shape(_, 100)).foreach { f =>
      assertEqualsDouble(f.areaUm2, ref.areaUm2, 1e-9)
      assertEqualsDouble(f.majorUm, ref.majorUm, 1e-9)
      assertEqualsDouble(f.formFactor, ref.formFactor, 1e-9)
    }
  }

  test("a finely drawn circle has form factor 1") {
    assertEqualsDouble(Mito.shape(ellipse(0, 0, 40, 40, 360), 100).formFactor, 1, 1e-4)
  }

  test("a contour that crosses itself, or has two points, is refused") {
    val bow = Vector(Pt(0, 0), Pt(50, 50), Pt(50, 0), Pt(0, 50))
    assertEquals(Mito.crossing(bow), Some((0, 2)))
    assertEquals(Mito.crossing(body), None)
    intercept[IllegalArgumentException](Mito.shape(bow, 100))
    intercept[IllegalArgumentException](Mito.shape(bow.take(2), 100))
  }

  test("signed distance is positive inside and measured to the nearest side") {
    val d = Mito.signedDistance(Vector(Pt(10, 10), Pt(30, 10), Pt(30, 30), Pt(10, 30)), 0, 0, 41, 41)
    def at(x: Int, y: Int): Double = d(y * 41 + x)
    assertEqualsDouble(at(20, 20), 10, 1e-9)
    assertEqualsDouble(at(5, 20), -5, 1e-9)
    assertEqualsDouble(at(7, 6), -5, 1e-9)
  }

  test("folds are measured in every direction") {
    Seq(0 -> 80, 30 -> 80, 45 -> 80, 90 -> 50).foreach { case (tilt, len) =>
      val f = look(frame(3, len, tilt))
      assertEqualsDouble(f.foldUm, 3 * len / 100.0, 0.25 * 3 * len / 100.0)
      assertEqualsDouble(f.foldAlign, 1, 0.1)
    }
  }

  test("speckle and the membrane are not folds") {
    val f = look(frame(0))
    assertEqualsDouble(f.foldUm, 0, 0.1)
    assert(f.rim > 0.05)
    assert(f.contrast > 0.1)
  }

  test("a body at the frame edge is measured for shape but not looked into") {
    val f = look(frame(3), ellipse(60, 150, 59.5, 45))
    assert(f.edge)
    assertEquals(f.foldUm, 0.0)
    assertEquals(Mito.classify(Some(f), profile), "edge")
  }

  test("the rule asks in order: outlined, off the edge, grey, contrast") {
    val f = look(frame(0)).copy(edge = false, uMean = 0.8, contrast = 0.1)
    def call(v: Mito.Features): String = Mito.classify(Some(v), profile)
    assertEquals(call(f), "M?")
    assertEquals(Mito.classify(None, profile), "untraced")
    assertEquals(call(f.copy(edge = true, uMean = 0.1)), "edge")
    assertEquals(call(f.copy(uMean = 0.3, contrast = 0.9)), "dark")
    assertEquals(call(f.copy(uMean = 1.2, contrast = 0.9)), "pale")
    assertEquals(call(f.copy(contrast = 0.5)), "sharp")
  }

  private def image(im: Lamellar.Plane): ImagePlus =
    new ImagePlus("t", new ShortProcessor(im.w, im.h, im.data.map(_.toInt.toShort), null))

  test("Fiji entry: a drawn outline gives the batch numbers, half a pixel apart in ImageJ coordinates") {
    val im = frame(3)
    val roi = new PolygonRoi(body.map(p => (p.x + 0.5).toFloat).toArray, body.map(p => (p.y + 0.5).toFloat).toArray, Roi.POLYGON)
    val imp = image(im)
    val table = MitoRun.runOnImage(imp, Seq(roi), 0, profile)
    val f = look(im)
    assertEqualsDouble(table.getValue("area_um2", 0), f.shape.areaUm2, 1e-4)
    assertEqualsDouble(table.getValue("fold_um", 0), f.foldUm, 0.05)
    assertEquals(imp.getOverlay.size, 1)
  }

  test("Fiji entry refuses a point, and an image of another magnification") {
    val imp = image(frame(0))
    intercept[IllegalArgumentException](MitoRun.runOnImage(imp, Seq(new PointRoi(100.0, 100.0)), 0, profile))
    imp.getCalibration.setUnit("um")
    imp.getCalibration.pixelWidth = 1 / 183.36
    intercept[IllegalArgumentException](MitoRun.runOnImage(imp, Seq(new Roi(100, 100, 50, 50)), 0, profile))
  }
}
