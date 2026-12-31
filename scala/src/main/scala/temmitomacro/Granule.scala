package temmitomacro

import java.io.File

/** Insulin secretory granules on the INS-1E 4000x frames. Each candidate point is outlined twice, without being told
  * a class: once from the pale rim or halo round a core ("rim"), once from a lucent lumen ("lumen"). A written rule
  * then says which points have to be read by eye and which class they resemble. It is a screen and does not count
  * granules. The PDL version, pdl/lib/TEMMito/Granule.pm, does the same arithmetic in the same order;
  * scripts/compare-pdl-scala-granule.sh holds the two together. Cutoffs are in the profile file; the ray geometry is
  * here, in pixels.
  *
  * The tracing follows data/ins1e-isg/scripts/outline_isg.pl, with which the census was outlined.
  */
object Granule {
  private val NRay = 72 // rays
  private val NR = 125 // samples along a ray, 1 px apart (341 nm)
  private val RMin = 10 // nearest a rim peak may lie to the centre
  private val RMax = 95 // farthest (259 nm)
  private val Reach = 40 // how far beyond a peak the trough is sought
  private val Guard = 83 // nearer the frame edge than this a point is not looked at (half of 450 nm)
  private val Smooth = 3 // half width of the box mean, about a Gaussian of sigma 2

  /** rim_*: the outline found from the pale rim or halo round a core; lum_*: from a lucent lumen.
    * rays: share of the rays that found the outline and agree with it.
    * rough: mean distance of those rays from the smooth outline, over the radius.
    * halo: share of the rays with a halo; rise: how far the halo stands above the core.
    * halo_nm: (vesicle diameter - core diameter) / 2, reported and not used by the rule.
    * core_dark: how much darker the core is than the cytoplasm round it (the darker fifth of the rays, so that a
    * core lying to one side still counts).
    * weak: how much brighter the lumen is than its surroundings on its weakest fifth of rays.
    * score: 0 to 1, from the weights in the profile; 0 when the diameter is outside the limits.
    * Grey differences are in robust SD of the frame's in-cell grey.
    */
  val FeatureNames: Seq[String] = Seq(
    "edge", "rim_rays", "rim_diam_nm", "rim_aspect", "rim_rough", "rim_halo", "rim_rise", "rim_halo_nm", "core_dark",
    "rim_score", "lum_rays", "lum_diam_nm", "lum_aspect", "lum_rough", "lum_weak", "lum_score"
  )
  private val Rim = Seq("rim_rays", "rim_aspect", "rim_rough", "rim_halo", "rim_rise")
  private val Lum = Seq("lum_rays", "lum_aspect", "lum_rough", "lum_weak")
  private val Required = Seq("px_per_um", "diam_min_nm", "diam_max_nm", "rim_base") ++ Rim.map(_ + "_w") ++
    Seq("rim_min", "lum_base") ++ Lum.map(_ + "_w") ++ Seq("lum_min", "mature_min")

  def loadProfile(file: File): Lamellar.Profile = Lamellar.loadProfile(file, Required)

  private val Cos = Array.tabulate(NRay)(k => math.cos(2 * math.Pi * k / NRay))
  private val Sin = Array.tabulate(NRay)(k => math.sin(2 * math.Pi * k / NRay))

  private def q(f: Double, v: Array[Double]): Double = {
    val s = v.clone(); java.util.Arrays.sort(s); s((f * (s.length - 1)).toInt)
  }
  private def med(v: Array[Double]): Double = q(0.5, v)
  private def minIn(p: Array[Double], a: Int, b: Int): Double = {
    var m = p(a); var i = a
    while (i <= b) { if (p(i) < m) m = p(i); i += 1 }
    m
  }

  /** Grey in robust SD of the in-cell grey of the smoothed frame, 0 at the in-cell median. */
  final class Context(val z: Lamellar.Plane, val sd: Double)

  def context(im: Lamellar.Plane, cell: Option[Array[Boolean]], p: Lamellar.Profile): Context = {
    val s = Lamellar.boxBlur(im, Smooth)
    val v = cell match {
      case Some(m) => s.data.indices.iterator.filter(m(_)).map(s.data(_)).toArray
      case None => s.data.clone()
    }
    if (v.isEmpty) throw new IllegalArgumentException("no in-cell pixel")
    java.util.Arrays.parallelSort(v)
    val mid = v((0.5 * (v.length - 1)).toInt)
    val dev = v.map(x => math.abs(x - mid))
    java.util.Arrays.parallelSort(dev)
    val sd = 1.4826 * dev((0.5 * (v.length - 1)).toInt)
    if (!(sd > 0)) throw new IllegalArgumentException("the frame has no spread of grey in the cell")
    new Context(new Lamellar.Plane(s.w, s.h, s.data.map(x => (x - mid) / sd)), sd)
  }

  /** One row of NR samples per ray, each averaged with its two neighbours. Beyond the frame the edge pixel is
    * repeated. Samples are rounded to 1e-6 SD, so that a stretch of saturated white is truly flat and its first
    * sample is the peak in both languages.
    */
  private def polar(ctx: Context, cx: Double, cy: Double): Array[Array[Double]] = {
    val im = ctx.z
    val raw = Array.tabulate(NRay, NR) { (k, r) =>
      val x = math.max(0.0, math.min(im.w - 1.0, cx + Cos(k) * r))
      val y = math.max(0.0, math.min(im.h - 1.0, cy + Sin(k) * r))
      val x0 = math.min(im.w - 2, math.floor(x).toInt)
      val y0 = math.min(im.h - 2, math.floor(y).toInt)
      val (fx, fy) = (x - x0, y - y0)
      (1 - fx) * (1 - fy) * im.at(x0, y0) + fx * (1 - fy) * im.at(x0 + 1, y0) +
        (1 - fx) * fy * im.at(x0, y0 + 1) + fx * fy * im.at(x0 + 1, y0 + 1)
    }
    Array.tabulate(NRay, NR)((k, r) =>
      math.floor((raw((k + NRay - 1) % NRay)(r) + raw(k)(r) + raw((k + 1) % NRay)(r)) / 3 * 1e6 + 0.5) / 1e6)
  }

  // crossings; NaN where there is none
  private def up(p: Array[Double], r: Int, lev: Double): Boolean = p(r) < lev && p(r + 1) >= lev
  private def upAt(p: Array[Double], r: Int, lev: Double): Double = r + (lev - p(r)) / (p(r + 1) - p(r))
  private def lastUp(p: Array[Double], from: Int, to: Int, lev: Double): Double = {
    var r = to - 1
    while (r >= from) { if (up(p, r, lev)) return upAt(p, r, lev); r -= 1 }
    Double.NaN
  }
  private def firstUp(p: Array[Double], from: Int, to: Int, lev: Double): Double = {
    var r = from
    while (r < to) { if (up(p, r, lev)) return upAt(p, r, lev); r += 1 }
    Double.NaN
  }
  private def firstDown(p: Array[Double], from: Int, to: Int, lev: Double): Double = {
    var r = from
    while (r < to) {
      if (p(r) >= lev && p(r + 1) < lev) return r + (p(r) - lev) / (p(r) - p(r + 1))
      r += 1
    }
    Double.NaN
  }

  /** Rim radius from the mean profile: of the peaks that stand out on both sides, the innermost whose weaker side is
    * at least half the best.
    */
  private def peak(mean: Array[Double], tau: Double): Option[(Int, Double, Double)] = {
    var inner = mean(0)
    val cand = scala.collection.mutable.ArrayBuffer.empty[(Int, Double, Double, Double)]
    for (r <- 1 to RMax) {
      if (mean(r) < inner) inner = mean(r)
      if (r >= RMin && !(-3 to 3).exists(d => mean(r + d) > mean(r))) {
        val u = mean(r) - inner
        val dn = mean(r) - minIn(mean, r, math.min(NR - 1, r + Reach))
        if (u >= tau && dn >= tau) cand += ((r, u, dn, math.min(u, dn)))
      }
    }
    if (cand.isEmpty) None
    else {
      val best = cand.map(_._4).max
      cand.find(_._4 >= 0.5 * best).map(c => (c._1, c._2, c._3))
    }
  }

  /** Solve a small linear system by elimination with partial pivoting. */
  private def solve(a: Array[Array[Double]], b: Array[Double]): Array[Double] = {
    val n = b.length
    val m = Array.tabulate(n)(i => a(i) :+ b(i))
    for (i <- 0 until n) {
      var k = i
      for (j <- i + 1 until n) if (math.abs(m(j)(i)) > math.abs(m(k)(i))) k = j
      val t = m(i); m(i) = m(k); m(k) = t
      for (j <- i + 1 until n) {
        val f = m(j)(i) / m(i)(i)
        for (c <- i to n) m(j)(c) -= f * m(i)(c)
      }
    }
    val x = new Array[Double](n)
    for (i <- n - 1 to 0 by -1) {
      var s = m(i)(n)
      for (c <- i + 1 until n) s -= m(i)(c) * x(c)
      x(i) = s / m(i)(i)
    }
    x
  }

  private def makeBasis(order: Int): Array[Array[Double]] = Array.tabulate(NRay) { i =>
    val t = 2 * math.Pi * i / NRay
    1.0 +: (1 to order).flatMap(k => Seq(math.cos(k * t), math.sin(k * t))).toArray
  }
  private val Basis = Map(2 -> makeBasis(2), 3 -> makeBasis(3))
  private def dot(a: Array[Double], b: Array[Double]): Double = {
    var s = 0.0; var i = 0
    while (i < a.length) { s += a(i) * b(i); i += 1 }
    s
  }

  private final case class Fit(radii: Array[Double], kept: Double, rough: Double)

  /** A smooth closed outline from ray radii that may be missing: outliers against the running median go, then a
    * Fourier series is fitted with Huber weights. rough is the mean distance of the kept radii from the fit over the
    * median radius.
    */
  private def tidy(rad: Array[Double], order: Int): Option[Fit] = {
    var r = rad.clone()
    if (r.count(!_.isNaN) < 0.4 * NRay) return None
    for (_ <- 1 to 2) {
      val keep = r.clone()
      for (i <- 0 until NRay if !r(i).isNaN) {
        val m = med((-6 to 6).map(d => r((i + d + NRay) % NRay)).filter(!_.isNaN).toArray)
        if (math.abs(r(i) - m) > 0.30 * m + 2) keep(i) = Double.NaN
      }
      r = keep
    }
    val idx = (0 until NRay).filter(i => !r(i).isNaN).toArray
    if (idx.length < 0.4 * NRay) return None
    val basis = Basis(order)
    val k = 2 * order + 1
    val middle = med(idx.map(r(_)))
    val c = 1.5 + 0.03 * middle
    var w = Array.fill(idx.length)(1.0)
    var coef = new Array[Double](k)
    for (_ <- 1 to 5) {
      val a = Array.ofDim[Double](k, k)
      val b = new Array[Double](k)
      var j = 0
      while (j < idx.length) {
        val row = basis(idx(j)); val y = r(idx(j))
        var u = 0
        while (u < k) {
          val wu = w(j) * row(u)
          b(u) += wu * y
          var v = u
          while (v < k) { a(u)(v) += wu * row(v); v += 1 }
          u += 1
        }
        j += 1
      }
      for (u <- 0 until k) {
        for (v <- u + 1 until k) a(v)(u) = a(u)(v)
        val h = (u + 1) / 2
        a(u)(u) += 0.1 * (h * h)
      }
      coef = solve(a, b)
      w = idx.map { i => val e = math.abs(dot(basis(i), coef) - r(i)); if (e <= c) 1.0 else c / e }
    }
    val fit = basis.map(row => math.min(1.6 * middle, math.max(0.5 * middle, dot(row, coef))))
    var s = 0.0
    idx.foreach(i => s += math.abs(fit(i) - r(i)))
    Some(Fit(fit, idx.length.toDouble / NRay, s / idx.length / middle))
  }

  private def contour(cx: Double, cy: Double, rad: Array[Double]): IndexedSeq[Mito.Pt] =
    (0 until NRay).map(i => Mito.Pt(cx + rad(i) * Cos(i), cy + rad(i) * Sin(i)))

  final case class Outline(
      cx: Double, cy: Double, rays: Array[Array[Double]], rv: Array[Double], rc: Array[Double], kept: Double,
      rough: Double, halo: Double, contour: IndexedSeq[Mito.Pt], shape: Mito.Shape
  )

  private def cast(ctx: Context, cx: Double, cy: Double, lumen: Boolean, p: Lamellar.Profile): Option[Outline] = {
    val rays = polar(ctx, cx, cy)
    val back = q(0.35, rays.flatMap(row => (0 to 9).map(i => row(85 + 4 * i))))
    val centre = med(rays.map(_(2)))
    val rv = Array.fill(NRay)(Double.NaN)
    val rc = Array.fill(NRay)(Double.NaN)
    var halo = 0
    if (lumen) {
      if (centre - back < 1) return None
      val half = (centre + back) / 2
      for (i <- 0 until NRay if rays(i)(0) >= half) rv(i) = firstDown(rays(i), 0, NR - 2, half)
    } else {
      val mean = new Array[Double](NR)
      rays.foreach(row => for (r <- 0 until NR) mean(r) += row(r))
      for (r <- 0 until NR) mean(r) /= NRay
      val found = peak(mean, 0.25)
      val dark = back - centre >= 1
      if (found.isEmpty && !dark) return None
      for (i <- 0 until NRay) {
        val row = rays(i)
        found.foreach { case (rh, u, dn) =>
          val lo = math.max(RMin, (0.6 * rh).toInt - 3)
          val hi = math.min(NR - 3, (1.5 * rh).toInt + 3)
          val reach = math.min(Reach, math.max(12, (0.8 * rh).toInt))
          var pk = lo
          for (r <- lo to hi) if (row(r) > row(pk)) pk = r
          val c = med(row.slice(0, math.max(2, pk / 3) + 1))
          val inside = !(pk == hi && row(hi + 1) > row(hi))
          if (inside && row(pk) - c >= 0.35 * u && row(pk) - minIn(row, pk, math.min(NR - 1, pk + Reach)) >= 0.35 * dn) {
            val trough = minIn(row, pk, math.min(NR - 1, pk + reach))
            val a = lastUp(row, 0, pk, (c + row(pk)) / 2)
            val b = firstDown(row, pk, math.min(NR - 2, pk + reach), (row(pk) + trough) / 2)
            if (!a.isNaN && !b.isNaN) { rc(i) = a; rv(i) = b; halo += 1 }
          }
        }
        if (rv(i).isNaN && dark) { // no halo on this ray: the edge of the dark body
          val half = (centre + back) / 2
          val e = if (row(0) < half) firstUp(row, 0, RMax, half) else Double.NaN
          if (!e.isNaN) { rc(i) = e; rv(i) = e }
        }
      }
    }
    tidy(rv, if (lumen) 3 else 2).map { v =>
      val core = (if (lumen) None else tidy(rc, 2)).fold(v.radii.clone())(_.radii)
      val c = contour(cx, cy, v.radii)
      Outline(cx, cy, rays, v.radii, core.indices.map(i => math.min(core(i), v.radii(i))).toArray, v.kept, v.rough,
        halo.toDouble / NRay, c, Mito.shape(c, p("px_per_um")))
    }
  }

  private def dist(ax: Double, ay: Double, bx: Double, by: Double): Double =
    math.sqrt((ax - bx) * (ax - bx) + (ay - by) * (ay - by))

  /** Outline in one mode, moving to the middle of the outline up to three times. */
  def trace(ctx: Context, x: Double, y: Double, lumen: Boolean, p: Lamellar.Profile): Option[Outline] = {
    var (cx, cy) = (x, y)
    var best: Option[Outline] = None
    var it = 0
    while (it <= 3) {
      cast(ctx, cx, cy, lumen, p) match {
        case None => return best
        case some @ Some(o) =>
          best = some
          val (nx, ny) = (o.shape.x, o.shape.y)
          if (dist(nx, ny, x, y) > 0.8 * med(o.rv) + 10) return best
          val step = dist(nx, ny, cx, cy)
          cx = nx; cy = ny
          if (step < 0.5) return best
      }
      it += 1
    }
    best
  }

  private def at(p: Array[Double], r: Double): Double = p(math.max(0, math.min(NR - 1, (r + 0.5).toInt)))
  private def band(p: Array[Double], a: Double, b: Double): Double = {
    var s = 0.0
    for (i <- 0 to 4) s += at(p, a + (b - a) * i / 4)
    s / 5
  }
  private def top(p: Array[Double], a: Double, b: Double): Double = {
    var m = at(p, a)
    for (i <- 1 to 6) { val v = at(p, a + (b - a) * i / 6); if (v > m) m = v }
    m
  }
  private def diamNm(s: Mito.Shape): Double = 2000 * math.sqrt(s.areaUm2 / math.Pi)

  final case class Features(values: Map[String, Double], rim: Option[Outline], lum: Option[Outline]) {
    def apply(k: String): Double = values.getOrElse(k, 0.0)
    def all: Seq[Double] = FeatureNames.map(apply)
  }

  /** Features at the point x, y in frame pixels. An outline that was not found leaves its features 0. */
  def features(ctx: Context, x: Double, y: Double, p: Lamellar.Profile): Features = {
    if (x < Guard || y < Guard || x > ctx.z.w - 1 - Guard || y > ctx.z.h - 1 - Guard)
      return Features(Map("edge" -> 1.0), None, None)
    val f = scala.collection.mutable.Map.empty[String, Double]
    def common(pre: String, o: Outline): Unit = {
      f(pre + "_rays") = o.kept
      f(pre + "_diam_nm") = diamNm(o.shape)
      f(pre + "_aspect") = o.shape.aspect
      f(pre + "_rough") = o.rough
    }
    def score(pre: String, use: Seq[String]): Double = {
      val d = f(pre + "_diam_nm")
      if (d >= p("diam_min_nm") && d <= p("diam_max_nm")) {
        var s = p(pre + "_base")
        use.foreach(u => s += p(u + "_w") * f(u))
        1 / (1 + math.exp(-s))
      } else 0.0
    }
    val rim = trace(ctx, x, y, lumen = false, p)
    rim.foreach { o =>
      common("rim", o)
      val core = Array.tabulate(NRay)(i => band(o.rays(i), 0, 0.7 * o.rc(i)))
      val tops = Array.tabulate(NRay)(i => top(o.rays(i), o.rc(i), o.rv(i)))
      val out = Array.tabulate(NRay)(i => band(o.rays(i), o.rv(i) + 8, o.rv(i) + 30))
      val c = med(core)
      val inner = Mito.shape(contour(o.cx, o.cy, o.rc), p("px_per_um"))
      f("rim_halo") = o.halo
      f("rim_rise") = med(tops.map(_ - c))
      f("rim_halo_nm") = (f("rim_diam_nm") - diamNm(inner)) / 2
      f("core_dark") = med(out) - q(0.2, core)
      f("rim_score") = score("rim", Rim)
    }
    val lum = trace(ctx, x, y, lumen = true, p)
    lum.foreach { o =>
      common("lum", o)
      val in = med(Array.tabulate(NRay)(i => band(o.rays(i), 0, 0.7 * o.rv(i))))
      val out = Array.tabulate(NRay)(i => band(o.rays(i), o.rv(i) + 8, o.rv(i) + 30))
      f("lum_weak") = q(0.2, out.map(in - _))
      f("lum_score") = score("lum", Lum)
    }
    Features(f.toMap, rim, lum)
  }

  /** The rule. A call ending in '?' says "read this one by eye"; it is not an identification. Where both outlines
    * pass, the one further above its cutoff decides.
    */
  def classify(f: Features, p: Lamellar.Profile): String = {
    val (r, l) = (f("rim_score"), f("lum_score"))
    val rim = r > 0 && r >= p("rim_min")
    val lum = l > 0 && l >= p("lum_min")
    if (f("edge") != 0) "edge"
    else if (!rim && !lum) "not"
    else if (lum && (!rim || l - p("lum_min") > r - p("rim_min"))) "empty?"
    else if (f("core_dark") >= p("mature_min")) "mature?"
    else "immature?"
  }
}
