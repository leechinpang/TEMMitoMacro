package temmitomacro

import ij.gui.{Line, PointRoi, PolygonRoi, Roi}
import java.io.File
import temmitomacro.Mito.Pt
import SyntheticBodies.{golgi, golgiLines}

/** Traced stacks with known answers; the same cases as pdl/t/golgi_measure.t. */
class GolgiSuite extends munit.FunSuite {
  private val base = Golgi.loadProfile(new File("../profiles/golgi-20000x.profile"))
  private val p = Lamellar.Profile(base.values + ("px_per_um" -> 400.0)) // 2.5 nm a pixel
  private lazy val ctx = Golgi.context(golgi(), None, p)

  private def pts(v: (Double, Double)*): IndexedSeq[Pt] = v.map { case (x, y) => Pt(x, y) }.toIndexedSeq
  private def line(id: Int, v: (Double, Double)*): Golgi.Line = Golgi.Line(id.toString, pts(v*))
  private def m(l: IndexedSeq[Golgi.Line], c: Golgi.Context = ctx) = Golgi.measure(c, Golgi.Stack(l), p)
  private def near(a: Double, b: Double, tol: Double = 1e-9) = assertEqualsDouble(a, b, tol)
  private def fails(body: => Any) = intercept[IllegalArgumentException](body).getMessage

  test("length of a line") {
    near(Golgi.lineLength(pts((0, 0), (3, 4), (3, 14))), 15)
    assertEquals(fails(m(IndexedSeq(line(1, (5, 5))))), "line 1 needs at least 2 points")
    assertEquals(fails(m(IndexedSeq(line(1, (5, 5), (5, 5))))), "line 1 has no length")
  }

  test("how far two lines run side by side") {
    val a = pts((0, 0), (200, 0))
    val b = Golgi.beside(a, pts((50, 30), (150, 30)), 100)
    near(b.share, 1, 0.03); near(b.pitch, 30); near(b.align, 1)
    near(Golgi.beside(pts((150, 30), (50, 30)), a, 100).pitch, 30)
    near(Golgi.beside(a, pts((150, 30), (250, 30)), 100).share, 0.5, 0.05)
    assertEquals(Golgi.beside(a, pts((260, 0), (360, 0)), 100).share, 0.0)
    assertEquals(Golgi.beside(a, pts((50, 130), (150, 130)), 100).share, 0.0)
    assert(Golgi.beside(a, pts((100, 10), (100, 90)), 100).align < -0.9)
  }

  test("a drawn stack gives back what was drawn") {
    for (t <- Seq(0.0, 35.0, 90.0)) {
      val f = m(golgiLines(tilt = t), Golgi.context(golgi(tilt = t), None, p))
      assertEquals(Seq("cisternae", "qualified", "stacked").map(f(_)), Seq(4.0, 4.0, 4.0))
      near(f("total_um"), 2.4); near(f("longest_um"), 0.6); near(f("mean_um"), 0.6); near(f("width_nm"), 40)
      near(f("pitch_nm"), 80, 1e-6); near(f("gap_nm"), 40, 1e-6); near(f("align"), 1, 1e-6); near(f("straight"), 1)
      near(f("x"), 250, 1e-6); near(f("y"), 250, 1e-6)
      near(f("lumen_nm"), 30, 5)
      assert(f("lumen_found") > 0.9 && f("contrast") > 1)
      assertEquals(Golgi.classify(f, p), "stack")
    }
  }

  test("a line drawn a few px off still finds its lumen") {
    val l = golgiLines()
    val off = l.updated(1, l(1).copy(p = l(1).p.map(q => Pt(q.x, q.y + 4))))
    near(m(off).each(1)("lumen_nm"), 30, 5)
  }

  test("a lone pale lumen with nothing bright beyond its walls") {
    val im = golgi(n = 0)
    val rng = new java.util.Random(2)
    for (y <- 200 to 300; x <- 130 to 370)
      im.data(y * 500 + x) = if (y >= 242 && y <= 258) 48000 else math.rint(30000 + 800 * rng.nextGaussian())
    near(m(IndexedSeq(line(1, (140, 250), (360, 250))), Golgi.context(im, None, p))("lumen_nm"), 42.5, 5)
  }

  test("plain cytoplasm has no lumen to measure") {
    val im = golgi()
    val rng = new java.util.Random(1)
    for (i <- 300 * 500 until 500 * 500) im.data(i) = math.rint(30000 + 800 * rng.nextGaussian())
    val f = m(IndexedSeq(line(1, (100, 400), (400, 400))), Golgi.context(im, None, p))
    assert(f("lumen_found") < 0.2)
    assertEquals(f("lumen_nm"), 0.0)
  }

  test("what does not make a stack") {
    val one = m(golgiLines(n = 1))
    assertEquals((Golgi.classify(one, p), one("pitch_nm"), one("stacked")), ("single", 0.0, 1.0))
    val far = m(golgiLines(n = 2, pitch = 80))
    assertEquals((Golgi.classify(far, p), far("stacked")), ("loose", 1.0))
    val short = m(golgiLines(n = 3, len = 50))
    assertEquals((Golgi.classify(short, p), short("qualified"), short("cisternae")), ("loose", 0.0, 3.0))
    assertEquals(m(golgiLines(n = 2, len = 80, width = 30, pitch = 50))("qualified"), 0.0)
    val split = m(IndexedSeq(line(1, (100, 100), (300, 100)), line(2, (100, 130), (300, 130)), line(3, (100, 400), (300, 400))))
    assertEquals((Golgi.classify(split, p), split("stacked")), ("stack", 2.0))
  }

  test("an outline") {
    val f = Golgi.measure(ctx, Golgi.Stack(outline = Some(pts((100, 100), (300, 100), (300, 200), (100, 200)))), p)
    near(f("area_um2"), 0.125); near(f("feret_um"), math.sqrt(50000) / 400); near(f("x"), 200); near(f("y"), 150)
    assertEquals(Golgi.classify(f, p), "outline")
    assert(fails(Golgi.measure(ctx, Golgi.Stack(outline = Some(pts((0, 0), (9, 9), (9, 0), (0, 9)))), p)).contains("cross"))
  }

  test("off the frame the lines are measured and the image is not read") {
    val f = m(IndexedSeq(line(1, (-20, 100), (200, 100)), line(2, (-20, 130), (200, 130))))
    assertEquals(Seq("edge", "lumen_nm", "cisternae").map(f(_)), Seq(1.0, 0.0, 2.0))
    assertEquals(Golgi.classify(f, p), "edge")
  }

  test("the grey levels of the file do not matter") {
    val im = golgi()
    val b = m(golgiLines(), Golgi.context(new Lamellar.Plane(im.w, im.h, im.data.map(_ / 4 + 100)), None, p))
    near(b("lumen_nm"), m(golgiLines())("lumen_nm"), 0.01)
  }

  test("Fiji entry: lines and widths in the ROI Manager give the batch numbers") {
    val imp = SyntheticBodies.image(golgi())
    def named(r: Roi, n: String): Roi = { r.setName(n); r }
    val rois = golgiLines().flatMap { l =>
      val w = l.w.get
      Seq(named(new PolygonRoi(l.p.map(_.x.toFloat).toArray, l.p.map(_.y.toFloat).toArray, Roi.POLYLINE), s"A:${l.id}"),
        named(new Line(w(0).x, w(0).y, w(1).x, w(1).y), s"A:${l.id}/w"))
    } :+ named(new Roi(100, 100, 200, 100), "B:area")
    val t = GolgiRun.runOnImage(imp, rois, 0, p)
    val f = m(golgiLines())
    Golgi.FeatureNames.foreach(k => near(t.getValue(k, 0), f(k), 1e-6))
    assertEquals(t.getStringValue("class", 0), "stack")
    near(t.getValue("area_um2", 1), 0.125); near(t.getValue("x", 1), 199.5)
    assertEquals(imp.getOverlay.size, 5)
    intercept[IllegalArgumentException](GolgiRun.runOnImage(imp, Seq(new PointRoi(5.0, 5.0)), 0, p))
    imp.getCalibration.setUnit("um")
    imp.getCalibration.pixelWidth = 1 / 200.0
    intercept[IllegalArgumentException](GolgiRun.runOnImage(imp, rois, 0, p))
  }
}
