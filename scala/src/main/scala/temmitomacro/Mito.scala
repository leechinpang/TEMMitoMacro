package temmitomacro

import java.io.File

/** Mitochondria on the INS-1E 4000x frames: size and shape from the outer contour, dark folds inside it, and a
  * written rule that says whether a body looks like a mitochondrion. The PDL version, pdl/lib/TEMMito/Mito.pm, does
  * the same arithmetic in the same order; scripts/compare-pdl-scala-mito.sh holds the two together. Cutoffs are in
  * the profile file; the bands around the contour are here, in pixels.
  *
  * A contour is a list of points in frame pixels, with 0,0 at the centre of the top left pixel. An ImageJ ROI has 0,0
  * at that pixel's corner, so its coordinates are 0.5 larger.
  */
object Mito {
  final case class Pt(x: Double, y: Double)

  private val Margin = 16
  private val FoldIn = 5.0
  private val CoreIn = 8.0
  private val RingFar = 12.0
  private val RingNear = 4.0

  private val Required = Seq("px_per_um", "black_q", "cyto_q", "fold_snr", "u_min", "u_max", "contrast_max")

  def loadProfile(file: File): Lamellar.Profile = Lamellar.loadProfile(file, Required)

  // --- geometry, from the vertices and not from a filled mask ---

  private def cross(p: Pt, q: Pt, r: Pt): Double = (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)

  /** The first pair of sides that cross. The area of a contour that crosses itself is not the area of anything. */
  def crossing(c: IndexedSeq[Pt]): Option[(Int, Int)] = {
    val n = c.length
    (for {
      i <- (0 until n).iterator
      j <- (i + 2 until n).iterator
      if !(i == 0 && j == n - 1)
      (a, b, d, e) = (c(i), c((i + 1) % n), c(j), c((j + 1) % n))
      if cross(a, b, d) * cross(a, b, e) < 0 && cross(d, e, a) * cross(d, e, b) < 0
    } yield (i, j)).nextOption()
  }

  final case class Shape(
      vertices: Int, x: Double, y: Double, areaUm2: Double, perimUm: Double, majorUm: Double, minorUm: Double,
      aspect: Double, formFactor: Double, feretUm: Double
  )

  /** Area, perimeter and second moments of the polygon itself. ImageJ measures the filled mask, whose stepped border
    * makes the perimeter 5 to 7% longer and the form factor 11 to 14% larger on these contours. The axes are those of
    * the ellipse with the same second moments, scaled to the same area, as ImageJ fits it.
    */
  def shape(c: IndexedSeq[Pt], pxPerUm: Double): Shape = {
    val n = c.length
    if (n < 3) throw new IllegalArgumentException("a contour needs at least 3 vertices")
    crossing(c).foreach { case (i, j) => throw new IllegalArgumentException(s"sides $i and $j of the contour cross") }
    val o = c(0)
    var s, len, mx, my, xx, yy, xy = 0.0
    for (i <- 0 until n) {
      val (x0, y0) = (c(i).x - o.x, c(i).y - o.y)
      val (x1, y1) = (c((i + 1) % n).x - o.x, c((i + 1) % n).y - o.y)
      val k = x0 * y1 - x1 * y0
      s += k
      len += math.sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0))
      mx += (x0 + x1) * k
      my += (y0 + y1) * k
      xx += (x0 * x0 + x0 * x1 + x1 * x1) * k
      yy += (y0 * y0 + y0 * y1 + y1 * y1) * k
      xy += (x0 * y1 + 2 * x0 * y0 + 2 * x1 * y1 + x1 * y0) * k
    }
    if (math.abs(s) < 1e-9) throw new IllegalArgumentException("the contour encloses nothing")
    mx /= 3 * s
    my /= 3 * s
    val (sxx, syy, sxy) = (xx / (6 * s) - mx * mx, yy / (6 * s) - my * my, xy / (12 * s) - mx * my)
    val root = math.sqrt((sxx - syy) * (sxx - syy) + 4 * sxy * sxy)
    val aspect = math.sqrt((sxx + syy + root) / (sxx + syy - root))
    val feret = (for (i <- 0 until n; j <- i + 1 until n)
      yield math.sqrt((c(i).x - c(j).x) * (c(i).x - c(j).x) + (c(i).y - c(j).y) * (c(i).y - c(j).y))).max
    val area = math.abs(s) / 2
    val disc = 2 * math.sqrt(area / math.Pi)
    Shape(
      n, mx + o.x, my + o.y, area / (pxPerUm * pxPerUm), len / pxPerUm, disc * math.sqrt(aspect) / pxPerUm,
      disc / math.sqrt(aspect) / pxPerUm, aspect, len * len / (4 * math.Pi * area), feret / pxPerUm
    )
  }

  /** Distance in px from each pixel centre to the contour, positive inside, row by row. */
  def signedDistance(c: IndexedSeq[Pt], x0: Int, y0: Int, w: Int, h: Int): Array[Double] = {
    val n = c.length
    Array.tabulate(w * h) { i =>
      val x = (i % w + x0).toDouble
      val y = (i / w + y0).toDouble
      var d2 = 1e18
      var in = false
      var k = 0
      while (k < n) {
        val a = c(k)
        val b = c(if (k + 1 == n) 0 else k + 1)
        val (ex, ey) = (b.x - a.x, b.y - a.y)
        val e2 = ex * ex + ey * ey
        if (e2 != 0) {
          val t = math.max(0, math.min(1, ((x - a.x) * ex + (y - a.y) * ey) / e2))
          val (qx, qy) = (x - a.x - t * ex, y - a.y - t * ey)
          val q = qx * qx + qy * qy
          if (q < d2) d2 = q
          if (a.y != b.y && (a.y > y) != (b.y > y) && x < ex * (y - a.y) / ey + a.x) in = !in
        }
        k += 1
      }
      if (in) math.sqrt(d2) else -math.sqrt(d2)
    }
  }

  /** The outline that the lamellar tracer finds round a candidate point, as a contour. */
  def outlineContour(
      ctx: Lamellar.Context, c: Lamellar.Candidate, nbs: Seq[Lamellar.Neighbour], p: Lamellar.Profile
  ): Option[IndexedSeq[Pt]] =
    Lamellar.traceOutline(ctx, c, nbs, p).toOption.map { o =>
      val n = o.radii.length
      (0 until n).map { k =>
        val a = -math.Pi + (2 * math.Pi) * k / n
        Pt(o.x0 + o.cx + o.radii(k) * math.cos(a), o.y0 + o.cy + o.radii(k) * math.sin(a))
      }
    }

  // --- what the image shows inside the contour ---

  /** Pixel offsets for each filter direction, across the line and along it. */
  private def offsets(across: Double, along: Double): IndexedSeq[Seq[(Int, Int)]] =
    (0 until Lamellar.LineDirs).map { k =>
      val (tx, ty) = (math.cos(math.Pi * k / Lamellar.LineDirs), math.sin(math.Pi * k / Lamellar.LineDirs))
      for {
        dy <- -10 to 10
        dx <- -10 to 10
        if dx != 0 || dy != 0
        if math.abs(dx * tx + dy * ty) <= along && math.abs(dy * tx - dx * ty) <= across
      } yield (dx, dy)
    }
  private lazy val AcrossLine = offsets(4, 0.71)
  private lazy val AlongLine = offsets(2, 10)

  /** One pixel per step of line, as its direction. Beside a strong line the filter also answers weakly in tilted
    * directions, a diagonal crest is two pixels wide, and the 21 px filter runs on past each end. So pixels are taken
    * strongest first, each one ruling out the rest within 4 px across its line, and the ones kept have to be at least
    * half as strong as the line gets within 10 px along it: half is what the filter gives at a true end.
    */
  private def foldPixels(f: Lamellar.LineField, inner: Array[Boolean], w: Int, h: Int, cut: Double): Seq[Int] = {
    val s = f.best
    val state = new Array[Byte](w * h) // 1 kept, 2 ruled out
    def around(i: Int, offs: Seq[(Int, Int)])(use: Int => Unit): Unit = offs.foreach { case (dx, dy) =>
      val (u, v) = (i % w + dx, i / w + dy)
      if (u >= 0 && v >= 0 && u < w && v < h) use(v * w + u)
    }
    val order = s.indices.filter(i => inner(i) && f.crest(i) && s(i) >= cut).sortBy(i => (-s(i), i))
    order.foreach { i =>
      if (state(i) == 0) {
        state(i) = 1
        around(i, AcrossLine(f.dir(i)))(j => if (state(j) == 0) state(j) = 2)
      }
    }
    order.filter(state(_) == 1).sorted.filter { i =>
      var peak = s(i)
      around(i, AlongLine(f.dir(i)))(j => if (state(j) == 1 && s(j) > peak) peak = s(j))
      s(i) >= 0.5 * peak
    }.map(f.dir(_))
  }

  /** Grey is on the frame's own scale: 0 is the blackest in-cell grey, 1 the in-cell median.
    * contrast: the ring outside minus the body, so a body darker than its surroundings is > 0.
    * rim: the body's core minus the band on the contour, so a dark membrane is > 0.
    * foldUm: length of thin dark line at least 5 px inside the contour, in any direction.
    * foldAlign: 1 when all folds run the same way, near 0 when they run every way.
    */
  final case class Features(
      shape: Shape, edge: Boolean = false, uMean: Double = 0, contrast: Double = 0, rim: Double = 0,
      speckle: Double = 0, foldUm: Double = 0, foldDensity: Double = 0, foldAlign: Double = 0
  )

  def features(ctx: Lamellar.Context, c: IndexedSeq[Pt], p: Lamellar.Profile): Features = {
    val f = Features(shape(c, p("px_per_um")))
    val (xs, ys) = (c.map(_.x), c.map(_.y))
    if (xs.min < 2 || ys.min < 2 || xs.max > ctx.w - 3 || ys.max > ctx.h - 3) return f.copy(edge = true)
    val x0 = math.max(0, xs.min.toInt - Margin)
    val y0 = math.max(0, ys.min.toInt - Margin)
    val w = math.min(ctx.w - 1, xs.max.toInt + Margin) - x0 + 1
    val h = math.min(ctx.h - 1, ys.max.toInt + Margin) - y0 + 1
    def grey(im: Lamellar.Plane): Array[Double] =
      im.crop(x0, y0, w, h).data.map(v => (v - ctx.black) / (ctx.cyto - ctx.black))
    val blur = grey(ctx.blur)
    val d = signedDistance(c, x0, y0, w, h)
    def mean(in: Double => Boolean): Double = {
      var sum = 0.0
      var n = 0
      var i = 0
      while (i < d.length) { if (in(d(i))) { sum += blur(i); n += 1 }; i += 1 }
      if (n > 0) sum / n else 0
    }
    val body = mean(_ >= 0)
    val seen = f.copy(
      uMean = body,
      contrast = mean(v => v >= -RingFar && v < -RingNear) - body,
      rim = mean(_ >= CoreIn) - mean(v => v >= -3 && v < 3)
    )
    val fine = grey(ctx.fine)
    val inner = d.map(_ >= FoldIn)
    Lamellar.speckle(fine, w, h, inner).fold(seen) { noise =>
      val lines = Lamellar.lineFilter(fine.map(2 - _), w, h)
      var sum, c2, s2 = 0.0
      foldPixels(lines, inner, w, h, p("fold_snr") * noise).foreach { k =>
        val a = math.Pi * k / Lamellar.LineDirs
        val step = 1 / math.max(math.abs(math.cos(a)), math.abs(math.sin(a))) // length of line per crest pixel
        sum += step
        c2 += step * math.cos(2 * a)
        s2 += step * math.sin(2 * a)
      }
      val um = sum / p("px_per_um")
      seen.copy(
        speckle = noise, foldUm = um, foldDensity = um / f.shape.areaUm2,
        foldAlign = if (sum > 0) math.sqrt(c2 * c2 + s2 * s2) / sum else 0
      )
    }
  }

  /** The rule, in order. "M?" says "read this one by eye"; it is not an identification. */
  def classify(f: Option[Features], p: Lamellar.Profile): String = f match {
    case None => "untraced"
    case Some(v) if v.edge => "edge"
    case Some(v) if v.uMean < p("u_min") => "dark"
    case Some(v) if v.uMean > p("u_max") => "pale"
    case Some(v) if v.contrast > p("contrast_max") => "sharp"
    case Some(_) => "M?"
  }
}
