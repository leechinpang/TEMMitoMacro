package temmitomacro

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/** Written rule for the INS-1E 4000x dark-body classes. It is a screen: it says which bodies have to be read by
  * eye, the same way in every frame. It does not count lamellar bodies. The PDL version,
  * pdl/lib/TEMMito/Lamellar.pm, does the same arithmetic in the same order;
  * scripts/compare-pdl-scala-lamellar.sh holds the two together. The cutoffs are in the profile file; the outline
  * and line-filter geometry is here, in pixels.
  */
object Lamellar {
  private val NRay = 72 // outline rays

  final case class Profile(values: Map[String, Double]) {
    def apply(key: String): Double = values(key)
    def getOrElse(key: String, default: Double): Double = values.getOrElse(key, default)
  }

  /** The outline tracer's three cutoffs, in the grey levels of the file and not on the frame's own scale. A profile
    * may give them; these are the values the 16-bit HT7800 frames were traced with.
    */
  final case class Edge(rise: Double, riseFar: Double, slack: Double)

  def edge(p: Profile): Edge =
    Edge(p.getOrElse("edge_rise", 1800), p.getOrElse("edge_rise_far", 2500), p.getOrElse("edge_slack", 800))

  private val Decimal = """[+-]?(?:[0-9]+\.?[0-9]*|\.[0-9]+)(?:[eE][+-]?[0-9]+)?""".r

  /** A plain decimal number, by the same test as pdl/lib/TEMMito/Lamellar.pm. toDouble alone also takes NaN, 1d and
    * hexadecimal, which the Perl version reads as something else.
    */
  def number(text: String, what: String): Double =
    if (text != null && Decimal.matches(text)) text.toDouble
    else throw new IllegalArgumentException(s"$what is not a number: ${Option(text).getOrElse("")}")

  private val Required = Seq(
    "px_per_um", "black_q", "cyto_q", "interior", "line_snr", "line_flank_u", "turns_min",
    "min_speckle", "sat_u", "dark_u"
  )

  def loadProfile(file: File): Profile = loadProfile(file, Required)

  def loadProfile(file: File, required: Seq[String]): Profile = {
    if (!file.isFile) throw new IllegalArgumentException(s"no profile $file")
    val text = new String(Files.readAllBytes(file.toPath), StandardCharsets.UTF_8)
    val pairs = text.split("\n").iterator.map(_.trim).filter(l => l.nonEmpty && !l.startsWith("#")).map { line =>
      val eq = line.indexOf('=')
      if (eq < 1) throw new IllegalArgumentException(s"bad profile line: $line")
      val key = line.substring(0, eq).trim
      key -> number(line.substring(eq + 1).trim, s"profile $file: $key")
    }.toMap
    val missing = required.filterNot(pairs.contains)
    if (missing.nonEmpty) throw new IllegalArgumentException(s"profile $file lacks: ${missing.mkString(" ")}")
    Profile(pairs)
  }

  /** Row-major grey values in double precision. */
  final class Plane(val w: Int, val h: Int, val data: Array[Double]) {
    def at(x: Int, y: Int): Double = data(y * w + x)
    def crop(x0: Int, y0: Int, cw: Int, ch: Int): Plane = {
      val out = new Array[Double](cw * ch)
      var y = 0
      while (y < ch) { System.arraycopy(data, (y0 + y) * w + x0, out, y * cw, cw); y += 1 }
      new Plane(cw, ch, out)
    }

    /** Bilinear sample; NaN outside the safe area. */
    def bilin(x: Double, y: Double): Double =
      if (x < 1 || y < 1 || x >= w - 2 || y >= h - 2) Double.NaN
      else {
        val x0 = x.toInt
        val y0 = y.toInt
        val fx = x - x0
        val fy = y - y0
        (1 - fx) * (1 - fy) * at(x0, y0) + fx * (1 - fy) * at(x0 + 1, y0) +
          (1 - fx) * fy * at(x0, y0 + 1) + fx * fy * at(x0 + 1, y0 + 1)
      }
  }

  private def reflect(i: Int, n: Int): Int = if (i < 0) -i - 1 else if (i >= n) 2 * n - 1 - i else i

  /** Mean over a (2r+1) square. Outside the image the image is mirrored about its border, as PDL's conv2d Reflect
    * does: the first pixel outside is the edge pixel again, the second is the one next to it.
    */
  def boxBlur(im: Plane, r: Int): Plane = {
    val (w, h) = (im.w, im.h)
    val k = 2 * r + 1
    val rows = new Array[Double](w * h)
    var y = 0
    while (y < h) {
      var x = 0
      while (x < w) {
        var s = 0.0
        var d = -r
        while (d <= r) { s += im.at(reflect(x + d, w), y); d += 1 }
        rows(y * w + x) = s
        x += 1
      }
      y += 1
    }
    val out = new Array[Double](w * h)
    y = 0
    while (y < h) {
      var x = 0
      while (x < w) {
        var s = 0.0
        var d = -r
        while (d <= r) { s += rows(reflect(y + d, h) * w + x); d += 1 }
        out(y * w + x) = s / (k * k)
        x += 1
      }
      y += 1
    }
    new Plane(w, h, out)
  }

  /** Grey values are read on each frame's own scale: 0 is the blackest in-cell grey, 1 is the in-cell median. */
  final case class Context(black: Double, cyto: Double, fine: Plane, blur: Plane) {
    def w: Int = blur.w
    def h: Int = blur.h

    /** Brightest less darkest grey of the blurred frame, in the grey levels of the file. */
    lazy val span: Double = blur.data.max - blur.data.min
  }

  def context(im: Plane, cell: Option[Array[Boolean]], p: Profile): Context = {
    val v = cell match {
      case Some(m) => im.data.indices.iterator.filter(m(_)).map(im.data(_)).toArray
      case None => im.data.clone()
    }
    if (v.isEmpty) throw new IllegalArgumentException("no in-cell pixel")
    java.util.Arrays.parallelSort(v)
    val black = v((p("black_q") * (v.length - 1)).toInt)
    val cyto = v((p("cyto_q") * (v.length - 1)).toInt)
    Context(black, if (cyto <= black) black + 1 else cyto, boxBlur(im, 1), boxBlur(im, 2))
  }

  // --- outline: the tracing used for the saved lamellar masks (segment_accepted.pl) ---

  private def otsu(crop: Plane): Double = {
    val s = crop.data.clone()
    java.util.Arrays.sort(s)
    val n = s.length
    var best = s((0.5 * (n - 1)).toInt)
    var bestVar = -1.0
    for (q <- 20 to 80) {
      val t = s(((q / 100.0) * (n - 1)).toInt)
      var sumLo = 0.0
      var sumHi = 0.0
      var n0 = 0
      crop.data.foreach { v => if (v <= t) { sumLo += v; n0 += 1 } else sumHi += v }
      if (n0 >= 8 && n - n0 >= 8) {
        val w0 = n0.toDouble / n
        val d = sumLo / n0 - sumHi / (n - n0)
        val variance = w0 * (1 - w0) * d * d
        if (variance > bestVar) { bestVar = variance; best = t }
      }
    }
    best
  }

  private def rayAngle(k: Int): Double = -math.Pi + (2 * math.Pi) * k / NRay

  private def ray(crop: Plane, cx: Double, cy: Double, k: Int, rmax: Int): Option[Array[Double]] = {
    val (dx, dy) = (math.cos(rayAngle(k)), math.sin(rayAngle(k)))
    val v = Array.tabulate(rmax + 1)(r => crop.bilin(cx + dx * r, cy + dy * r))
    if (v.exists(_.isNaN)) None else Some(v)
  }

  private def inner(p: Array[Double], r: Int): Double = (p(r - 3) + p(r - 2) + p(r - 1)) / 3
  private def outer(p: Array[Double], r: Int): Double = (p(r + 1) + p(r + 2) + p(r + 3)) / 3
  private def riseAt(p: Array[Double], r: Int): Option[Double] =
    if (r < 5 || r + 3 > p.length - 1) None else Some(outer(p, r) - inner(p, r))

  private def peakRadius(
      p: Array[Double], rlo: Int, rhi: Int, cut: Option[Double], slack: Double = 0
  ): Option[(Int, Double)] = {
    var best: Option[(Int, Double)] = None
    for (r <- rlo to rhi; rise <- riseAt(p, r)) {
      val allowed = cut.forall(c => inner(p, r) < c && outer(p, r) > c - slack)
      if (allowed && best.forall(rise > _._2)) best = Some((r, rise))
    }
    best
  }

  private def median(v: Seq[Double]): Double = v.sorted.apply(v.length / 2)

  private def circMedian(v: Array[Double], half: Int): Array[Double] = {
    val n = v.length
    Array.tabulate(n)(i => median((-half to half).map(k => v(((i + k) % n + n) % n))))
  }

  private def fillMissing(v: Array[Option[Double]]): Option[Array[Double]] = {
    val n = v.length
    if (v.count(_.isDefined) < 1) None
    else Some(Array.tabulate(n) { i =>
      v(i).getOrElse {
        val dl = (1 until n).find(k => v((i - k + n) % n).isDefined).get
        val dr = (1 until n).find(k => v((i + k) % n).isDefined).get
        (v((i - dl + n) % n).get * dr + v((i + dr) % n).get * dl) / (dl + dr)
      }
    })
  }

  /** A neighbouring candidate, whose radius stops an outline ray at the gap. */
  final case class Neighbour(x: Double, y: Double, req: Double)

  private def rayLimit(cx: Double, cy: Double, ang: Double, start: Double, req: Double, nbs: Seq[Neighbour]): Double = {
    val (dx, dy) = (math.cos(ang), math.sin(ang))
    nbs.foldLeft(start) { (rhi, nb) =>
      val (vx, vy) = (nb.x - cx, nb.y - cy)
      val dist = math.sqrt(vx * vx + vy * vy)
      if (dist < 8 || (vx * dx + vy * dy) / dist < math.cos(32 * math.Pi / 180)) rhi
      else {
        val cap = dist - 1.20 * nb.req - 3
        if (cap < 1.10 * req || cap >= rhi) rhi else cap
      }
    }
  }

  private def traceBody(
      crop: Plane, cx: Double, cy: Double, req: Double, nbs: Seq[Neighbour], cut: Double, e: Edge
  ): (Option[Array[Double]], Int) = {
    val rmax = (0.48 * math.min(crop.w, crop.h)).toInt
    val rlo = math.max(12, (0.72 * req).toInt)
    val prof = Array.tabulate(NRay)(ray(crop, cx, cy, _, rmax))
    val lim = Array.tabulate(NRay) { k =>
      math.min(rayLimit(cx, cy, rayAngle(k), (1.85 * req).toInt.toDouble, req, nbs), rmax - 4.0)
    }
    val peaks: Array[Option[Double]] = Array.tabulate(NRay) { k =>
      prof(k).filter(_ => lim(k) > rlo).flatMap { p =>
        val first = peakRadius(p, rlo, lim(k).toInt, Some(cut), e.slack).filter(_._2 >= e.rise)
        first.orElse(peakRadius(p, rlo, lim(k).toInt, None)).filter(_._2 > e.rise).map(_._1.toDouble)
      }
    }
    val pv = peaks.flatten.toSeq
    if (pv.length < 36) return (None, pv.length)
    val coarse = median(pv)
    val raw: Array[Option[Double]] = Array.tabulate(NRay) { k =>
      (prof(k), peaks(k)) match {
        case (Some(p), Some(edge)) if edge < 0.84 * coarse =>
          val blo = edge.toInt + 6
          val bhi = math.min((1.18 * coarse).toInt.toDouble, lim(k))
          val later =
            if (bhi > blo) peakRadius(p, blo, bhi.toInt, Some(cut), e.slack).orElse(peakRadius(p, blo, bhi.toInt, None))
            else None
          val here = riseAt(p, edge.toInt).getOrElse(0.0)
          later.filter { case (_, rise) => rise > e.riseFar && rise > 0.70 * here }.map(_._1.toDouble).orElse(Some(edge))
        case (_, edge) => edge
      }
    }
    val found = raw.count(_.isDefined)
    if (found < 48) (None, found)
    else (fillMissing(raw).map(f => circMedian(circMedian(f, 3), 2)), found)
  }

  private def snapIn(crop: Plane, cx: Double, cy: Double, radii: Array[Double], rmax: Int): Array[Double] = {
    val pulled = Array.tabulate(NRay) { k =>
      val r = radii(k)
      val (dx, dy) = (math.cos(rayAngle(k)), math.sin(rayAngle(k)))
      def at(d: Double): Double = crop.bilin(cx + dx * d, cy + dy * d)
      val wall = (math.max(6, (0.42 * r).toInt) to (0.72 * r).toInt).map(d => at(d.toDouble)).filterNot(_.isNaN)
      val cyto = at(math.min(r + 8, rmax.toDouble))
      if (wall.isEmpty || cyto.isNaN) r
      else {
        val cut = 0.5 * (median(wall) + cyto)
        var rr = r
        while (rr > 0.72 * r && at(rr) > cut) rr -= 1 // NaN > cut is false
        rr
      }
    }
    val smooth = circMedian(pulled, 2)
    val clipped = Array.tabulate(NRay) { i =>
      val local = median((-8 to 8).map(k => smooth((i + k + NRay) % NRay)))
      if (smooth(i) > local + 4) local else smooth(i)
    }
    circMedian(clipped, 1)
  }

  private def radiusAt(radii: Array[Double], ang: Double): Double = {
    val t = (ang + math.Pi) / (2 * math.Pi) * radii.length
    val i0 = t.toInt
    val f = t - i0
    (1 - f) * radii(i0 % radii.length) + f * radii((i0 + 1) % radii.length)
  }

  /** Indices of the crop pixels inside the outline, in row order. */
  private def inside(o: Outline, scale: Double = 1): Array[Int] = {
    val out = Array.newBuilder[Int]
    for (y <- 0 until o.blur.h; x <- 0 until o.blur.w) {
      val (dx, dy) = (x - o.cx, y - o.cy)
      if (math.sqrt(dx * dx + dy * dy) <= scale * radiusAt(o.radii, math.atan2(dy, dx))) out += y * o.blur.w + x
    }
    out.result()
  }

  /** Outline radii at 72 angles about (cx, cy), in the crop whose corner is (x0, y0). */
  final case class Outline(x0: Int, y0: Int, blur: Plane, cx: Double, cy: Double, radii: Array[Double], found: Int) {
    def polygon: (Array[Float], Array[Float]) = {
      val xs = Array.tabulate(NRay)(k => (x0 + cx + 0.5 + radii(k) * math.cos(rayAngle(k))).toFloat)
      val ys = Array.tabulate(NRay)(k => (y0 + cy + 0.5 + radii(k) * math.sin(rayAngle(k))).toFloat)
      (xs, ys)
    }
  }

  final case class Candidate(id: String, x: Double, y: Double, diamUm: Double)

  /** The outline, or the number of rays found when too few agree on one. */
  def traceOutline(ctx: Context, c: Candidate, nbs: Seq[Neighbour], p: Profile): Either[Int, Outline] = {
    val e = edge(p)
    // An outline point is a rise of more than edge_rise grey levels. Where the whole frame spans no more than that,
    // as an 8-bit frame does, every body would come out untraced.
    if (ctx.span <= e.rise)
      throw new IllegalArgumentException(
        "the frame's greys span %.0f levels, no more than edge_rise (%.0f): no outline can be traced. ".formatLocal(
          java.util.Locale.ROOT, ctx.span, e.rise
        ) + "The tracer's cutoffs are for 16-bit frames."
      )
    // A point that is not in the frame has nothing round it to trace. Pixel centres are whole numbers, so the frame
    // reaches half a pixel beyond the first and the last of them.
    if (c.x < -0.5 || c.y < -0.5 || c.x > ctx.w - 0.5 || c.y > ctx.h - 0.5) return Left(0)
    val req = math.max(30.0, c.diamUm * p("px_per_um") / 2)
    val rad = (req * 2.8 + 24).toInt
    val x0 = math.max(0, (c.x - rad).toInt)
    val y0 = math.max(0, (c.y - rad).toInt)
    val x1 = math.min(ctx.w - 1, (c.x + rad).toInt)
    val y1 = math.min(ctx.h - 1, (c.y + rad).toInt)
    val crop = ctx.blur.crop(x0, y0, x1 - x0 + 1, y1 - y0 + 1)
    val cut = otsu(crop)
    val near = nbs.filter(n => math.sqrt(math.pow(n.x - c.x, 2) + math.pow(n.y - c.y, 2)) <= 280)
      .map(n => Neighbour(n.x - x0, n.y - y0, n.req))
    val (cx, cy) = (c.x - x0, c.y - y0)
    traceBody(crop, cx, cy, req, near, cut, e) match {
      case (None, found) => Left(found)
      case (Some(radii), found) =>
        val rough = Outline(x0, y0, crop, cx, cy, radii, found)
        val idx = inside(rough)
        // whole pixels, as the saved masks were made
        val nx = (idx.map(i => (i % crop.w).toDouble).sum / math.max(1, idx.length)).toInt.toDouble
        val ny = (idx.map(i => (i / crop.w).toDouble).sum / math.max(1, idx.length)).toInt.toDouble
        val centred =
          if (idx.length >= 20 && math.sqrt(math.pow(nx - cx, 2) + math.pow(ny - cy, 2)) <= 6)
            traceBody(crop, nx, ny, req, near, cut, e) match {
              case (Some(r2), f2) => rough.copy(cx = nx, cy = ny, radii = r2, found = f2)
              case _ => rough
            }
          else rough
        val rmax = (0.48 * math.min(crop.w, crop.h)).toInt
        Right(centred.copy(radii = snapIn(crop, centred.cx, centred.cy, centred.radii, rmax)))
    }
  }

  // --- lines inside the body ---

  val LineDirs = 16
  private val LineHalf = 10
  private val LineGap = 4
  private val LineIn = 0.92
  private val Pad = 20

  private def round(v: Double): Int = if (v < 0) -(-v + 0.5).toInt else (v + 0.5).toInt

  /** Pixels on the crest of a thin bright line: strength over speckle, and the grey of the brighter flank. */
  final case class Crest(snr: Array[Double], flank: Array[Double], speckle: Double)

  /** Thin bright lines with a darker flank on each side, followed along the line. At each pixel and each of 16
    * directions, 11 samples along 21 px are averaged on the line and on both flanks, 4 px away; the strength is line
    * minus the brighter flank, so the edge of a pale core scores nothing.
    */
  def lineCrest(ctx: Context, o: Outline, p: Profile): Crest = {
    val m = o.radii.max.toInt + 3
    val (x0, y0) = (math.max(0, o.cx.toInt - m), math.max(0, o.cy.toInt - m))
    val w = math.min(o.blur.w - 1, o.cx.toInt + m) - x0 + 1
    val h = math.min(o.blur.h - 1, o.cy.toInt + m) - y0 + 1
    val u = ctx.fine.crop(o.x0 + x0, o.y0 + y0, w, h).data.map(v => (v - ctx.black) / (ctx.cyto - ctx.black))
    def mask(scale: Double): Array[Boolean] = {
      val in = new Array[Boolean](w * h)
      inside(o, scale).foreach { i =>
        val (x, y) = (i % o.blur.w - x0, i / o.blur.w - y0)
        if (x >= 0 && y >= 0 && x < w && y < h) in(y * w + x) = true
      }
      in
    }
    speckle(u, w, h, mask(p("interior"))) match {
      case None => Crest(Array.empty, Array.empty, 1)
      case Some(noise) =>
        val lines = lineFilter(u, w, h)
        val body = mask(LineIn)
        val on = (0 until w * h).filter(i => body(i) && lines.crest(i))
        Crest(on.map(i => lines.best(i) / noise).toArray, on.map(lines.side(_)).toArray, noise)
    }
  }

  /** Speckle of a grey map from the mixed second difference at 2 px, which smooth lines leave near zero.
    * 0.3 is for white noise after the 3x3 mean. None when fewer than 50 pixels are in the mask.
    */
  def speckle(u: Array[Double], w: Int, h: Int, in: Array[Boolean]): Option[Double] = {
    def across(x: Int, y: Int): Double = u(y * w + x + 2) - 2 * u(y * w + x) + u(y * w + x - 2)
    val rough =
      for (y <- 2 until h - 2; x <- 2 until w - 2 if in(y * w + x))
        yield math.abs(across(x, y + 2) - 2 * across(x, y) + across(x, y - 2))
    if (rough.length < 50) None else Some(math.max(1e-6, 0.3 * 1.4826 * median(rough)))
  }

  /** Per pixel: strength and brighter flank at the best of the 16 directions (0 off the crest), that direction, and
    * whether the pixel is at the crest across the line.
    */
  final case class LineField(best: Array[Double], side: Array[Double], dir: Array[Int], crest: Array[Boolean])

  /** The line filter over a whole grey map on the cytoplasm = 1 scale. For dark lines pass 2 - u. */
  def lineFilter(u: Array[Double], w: Int, h: Int): LineField = {
    // a cytoplasm-grey margin, so that every shifted sample exists
    val ww = w + 2 * Pad
    val wide = Array.fill(ww * (h + 2 * Pad))(1.0)
    for (y <- 0 until h) System.arraycopy(u, y * w, wide, (y + Pad) * ww + Pad, w)
    val n = LineHalf + 1
    val resp = Array.ofDim[Double](LineDirs, w * h)
    val flank = Array.ofDim[Double](LineDirs, w * h)
    for (k <- 0 until LineDirs) {
      val (tx, ty) = (math.cos(math.Pi * k / LineDirs), math.sin(math.Pi * k / LineDirs))
      val side = round(tx * LineGap) * ww + round(-ty * LineGap)
      val along = Array.tabulate(n) { i => val s = 2 * i - LineHalf; round(s * ty) * ww + round(s * tx) }
      var i = 0
      while (i < w * h) {
        val at = (i / w + Pad) * ww + i % w + Pad
        var c, l, r = 0.0
        var j = 0
        while (j < n) {
          val q = at + along(j)
          c += wide(q); l += wide(q + side); r += wide(q - side)
          j += 1
        }
        val brighter = if (l > r) l else r
        resp(k)(i) = (c - brighter) / n
        flank(k)(i) = brighter / n
        i += 1
      }
    }
    val out = LineField(new Array(w * h), new Array(w * h), new Array(w * h), new Array(w * h))
    for (y <- 0 until h; x <- 0 until w) {
      val i = y * w + x
      val k = (1 until LineDirs).foldLeft(0)((b, d) => if (resp(d)(i) > resp(b)(i)) d else b)
      val nx = round(-math.sin(math.Pi * k / LineDirs))
      val ny = round(math.cos(math.Pi * k / LineDirs))
      def near(x1: Int, y1: Int): Double =
        if (x1 < 0 || y1 < 0 || x1 >= w || y1 >= h) -9.0 else resp(k)(y1 * w + x1)
      out.dir(i) = k
      if (resp(k)(i) >= near(x + nx, y + ny) && resp(k)(i) > near(x - nx, y - ny)) {
        out.crest(i) = true
        out.best(i) = resp(k)(i)
        out.side(i) = flank(k)(i)
      }
    }
    out
  }

  final case class Features(
      found: Int, traced: Boolean = false, edge: Boolean = false, areaPx: Int = 0, diamUm: Double = 0,
      aspect: Double = 0, uMean: Double = 0, speckle: Double = 0, turns: Double = 0
  )

  def features(ctx: Context, c: Candidate, nbs: Seq[Neighbour], p: Profile): Features = {
    def outside(x0: Double, y0: Double, x1: Double, y1: Double): Boolean =
      x0 < 2 || y0 < 2 || x1 > ctx.w - 3 || y1 > ctx.h - 3
    traceOutline(ctx, c, nbs, p) match {
      case Left(found) =>
        val req = c.diamUm * p("px_per_um") / 2
        Features(found, edge = outside(c.x - req, c.y - req, c.x + req, c.y + req))
      case Right(o) =>
        val w = o.blur.w
        val idx = inside(o)
        val n = idx.length
        if (n < 400) return Features(o.found)
        val gx = idx.map(i => (i % w + o.x0).toDouble)
        val gy = idx.map(i => (i / w + o.y0).toDouble)
        if (outside(gx.min, gy.min, gx.max, gy.max)) return Features(o.found, edge = true)
        val (mx, my) = (gx.sum / n, gy.sum / n)
        val sxx = gx.map(v => (v - mx) * (v - mx)).sum / n + 1.0 / 12
        val syy = gy.map(v => (v - my) * (v - my)).sum / n + 1.0 / 12
        val sxy = gx.indices.map(i => (gx(i) - mx) * (gy(i) - my)).sum / n
        val root = math.sqrt((sxx - syy) * (sxx - syy) + 4 * sxy * sxy)
        val crest = lineCrest(ctx, o, p)
        val on = crest.snr.indices.count(i => crest.snr(i) >= p("line_snr") && crest.flank(i) < p("line_flank_u"))
        Features(
          o.found, traced = true, areaPx = n, diamUm = 2 * math.sqrt(n / math.Pi) / p("px_per_um"),
          aspect = math.sqrt((sxx + syy + root) / (sxx + syy - root)),
          uMean = (idx.map(o.blur.data(_)).sum / n - ctx.black) / (ctx.cyto - ctx.black),
          speckle = crest.speckle, turns = on / (math.Pi * median(o.radii.toSeq) / 2)
        )
    }
  }

  /** The rule, first match wins. "L?" means read it by eye; the rule never says lamellar. "edge", "untraced" and
    * "Dsat" mean the rule could not look: read them by eye too. Mitochondria are not separated; they come out as
    * D, L? or O.
    */
  def classify(f: Features, p: Profile): String =
    if (f.edge) "edge"
    else if (!f.traced) "untraced"
    else if (f.speckle < p("min_speckle")) "Dsat"
    else if (f.turns >= p("turns_min")) "L?"
    else if (f.uMean > p("dark_u")) "O"
    else if (f.uMean < p("sat_u")) "Dsat"
    else "D"
}
