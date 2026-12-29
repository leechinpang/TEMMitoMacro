package temmitomacro

import ij.ImagePlus
import ij.gui.{PointRoi, PolygonRoi, Roi}
import ij.process.ShortProcessor
import java.io.File
import java.nio.{ByteBuffer, ByteOrder}
import java.nio.file.Files
import temmitomacro.Mito.Pt

/** Shapes with known answers; the same cases as pdl/t/mito_measure.t. */
class MitoSuite extends munit.FunSuite {
  private val real = Mito.loadProfile(new File("../profiles/mito-4000x.profile"))
  private val profile = Lamellar.Profile(real.values + ("px_per_um" -> 100.0))

  private def ellipse(cx: Double, cy: Double, a: Double, b: Double, n: Int = 40): IndexedSeq[Pt] =
    SyntheticBodies.ellipse(cx, cy, a, b, n)

  private def frame(folds: Int, foldLen: Double = 80, tilt: Double = 0): Lamellar.Plane =
    SyntheticBodies.mito(folds, foldLen, tilt)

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

  /** A grey TIFF as other programs write one; format 1 is unsigned, 2 signed. */
  private def tiff(file: File, w: Int, h: Int, bits: Int, format: Int, v: Int => Int): Unit = {
    val size = w * h * bits / 8
    val tags = Seq(256 -> w, 257 -> h, 258 -> bits, 259 -> 1, 262 -> 1, 273 -> 8, 277 -> 1, 278 -> h, 279 -> size, 339 -> format)
    val b = ByteBuffer.allocate(8 + size + 2 + 12 * tags.length + 4).order(ByteOrder.LITTLE_ENDIAN)
    b.put("II".getBytes).putShort(42).putInt(8 + size)
    (0 until w * h).foreach(i => if (bits == 8) b.put(v(i).toByte) else b.putShort(v(i).toShort))
    b.putShort(tags.length.toShort)
    tags.foreach { case (tag, value) => b.putShort(tag.toShort).putShort(4).putInt(1).putInt(value) }
    Files.write(file.toPath, b.putInt(0).array)
  }

  test("a cell mask counts the same as 8-bit, unsigned or signed 16-bit TIFF, and so does the frame") {
    val dir = Files.createTempDirectory("masks").toFile
    val im = frame(0)
    def grey(i: Int) = im.data(i).toInt.min(32767)
    // in-cell is the body and a little around it, so a mask that is ignored gives another grey scale
    def inCell(i: Int) = if (math.hypot(i % im.w - 150.0, i / im.w - 150.0) < 60) 255 else 0
    def scale(frameFormat: Int, mask: Option[(Int, Int)]) = {
      tiff(new File(dir, "f.tif"), im.w, im.h, 16, frameFormat, grey)
      mask.foreach { case (bits, format) => tiff(new File(dir, "f-cellmask.tif"), im.w, im.h, bits, format, inCell) }
      val c = Frames.context("f.tif", dir, mask.map(_ => dir.getPath), 0, profile)
      (c.black, c.cyto)
    }
    val want = scale(1, Some(8 -> 1))
    assertNotEquals(scale(1, None), want)
    for (frameFormat <- Seq(1, 2); mask <- Seq(8 -> 1, 16 -> 1, 16 -> 2))
      assertEquals(scale(frameFormat, Some(mask)), want, s"frame format $frameFormat, mask $mask")
  }
}
