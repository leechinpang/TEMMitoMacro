package temmitomacro

import java.io.File
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import temmitomacro.Mito.Pt

/** Golgi stacks measured from cisternae traced by hand: how many, how long, how wide, how far apart and how
  * parallel. Nothing here finds a stack or decides that one is Golgi. The PDL version, pdl/lib/TEMMito/Golgi.pm,
  * does the same arithmetic in the same order; scripts/compare-pdl-scala-golgi.sh holds the two together. Cutoffs
  * are in the profile. Points are frame pixels, 0,0 at the centre of the top left pixel.
  */
object Golgi {
  private val Required = Seq("px_per_um", "len_min_um", "aspect_min", "overlap_min", "reach_nm", "gap_max_nm",
    "stack_min", "wall_reach_nm", "wall_drop", "wall_rise")
  private val StepNm = 20.0 // between stations along a line
  private val SnapNm = 15.0 // how far off the line the middle of the lumen is sought
  private val AlongNm = 15.0 // each profile is the mean of three, this far apart along the line
  private val Found = 0.5 // a lumen width is given when at least this share of stations found both walls
  private val Smooth = 2 // half width of the box mean, px

  /** cisternae: lines traced; qualified: those long and slender enough; stacked: the most qualified ones joined as
    * neighbours. width_nm: mean drawn width; lumen_nm: mean width between the walls found in the image.
    * lumen_found: share of stations with both walls; contrast: lumen over walls, robust SD.
    * pitch_nm: centre to centre between neighbours; gap_nm: between their walls.
    * align: 1 when neighbours run parallel, -1 at right angles. straight: end-to-end distance over length, mean.
    * area_um2, feret_um: of the outline, when there is one.
    */
  val FeatureNames: Seq[String] = Seq("x", "y", "cisternae", "qualified", "stacked", "total_um", "longest_um",
    "mean_um", "width_nm", "lumen_nm", "lumen_found", "contrast", "pitch_nm", "gap_nm", "align", "straight",
    "area_um2", "feret_um", "edge")
  val EachNames: Seq[String] = Seq("length_um", "straight", "width_nm", "lumen_nm", "lumen_found", "contrast", "qualifies")

  def loadProfile(file: File): Lamellar.Profile = Lamellar.loadProfile(file, Required)

  final case class Line(id: String, p: IndexedSeq[Pt], w: Option[IndexedSeq[Pt]] = None)
  final case class Stack(lines: IndexedSeq[Line] = IndexedSeq.empty, outline: Option[IndexedSeq[Pt]] = None)
  final case class Each(id: String, values: Map[String, Double]) {
    def apply(k: String): Double = values(k)
    def all: Seq[Double] = EachNames.map(apply)
  }
  final case class Features(values: Map[String, Double], each: Seq[Each]) {
    def apply(k: String): Double = values.getOrElse(k, 0.0)
    def all: Seq[Double] = FeatureNames.map(apply)
  }

  private def dist(a: Pt, b: Pt): Double = { val (dx, dy) = (b.x - a.x, b.y - a.y); math.sqrt(dx * dx + dy * dy) }
  private def mean(v: Seq[Double]): Double = if (v.isEmpty) 0 else v.foldLeft(0.0)(_ + _) / v.length
  private def med(v: Seq[Double]): Double =
    if (v.isEmpty) 0 else { val s = v.sorted; (s((s.length - 1) / 2) + s(s.length / 2)) / 2 }
  private def snap(v: Double): Double = math.floor(v * 1e6 + 0.5) / 1e6

  /** Grey in robust SD of the in-cell grey of the smoothed frame, 0 at the in-cell median. */
  final class Context(val z: Lamellar.Plane)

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
    new Context(new Lamellar.Plane(s.w, s.h, s.data.map(x => (x - mid) / sd)))
  }

  def lineLength(p: IndexedSeq[Pt]): Double = (1 until p.length).foldLeft(0.0)((s, i) => s + dist(p(i - 1), p(i)))

  private final case class Station(x: Double, y: Double, tx: Double, ty: Double)

  /** Stations evenly along the line, about `step` apart, each in the middle of its stretch. */
  private def walk(p: IndexedSeq[Pt], step: Double): IndexedSeq[Station] = {
    val len = lineLength(p)
    val n = math.max(2, (len / step + 0.5).toInt)
    var i = 1
    var done = 0.0
    (0 until n).map { k =>
      val at = (k + 0.5) * len / n
      var l = dist(p(i - 1), p(i))
      while (i < p.length - 1 && (l == 0 || done + l < at)) { done += l; i += 1; l = dist(p(i - 1), p(i)) }
      while (l == 0 && i > 1) { i -= 1; l = dist(p(i - 1), p(i)); done -= l }
      val (a, b) = (p(i - 1), p(i))
      val (tx, ty) = ((b.x - a.x) / l, (b.y - a.y) / l)
      val u = at - done
      Station(a.x + u * tx, a.y + u * ty, tx, ty)
    }
  }

  final case class Beside(share: Double, pitch: Double, align: Double)

  /** The shorter line against the longer: share of its stations whose nearest point on the longer lies within
    * `reach` and not past an end; median distance there; mean cos of twice the angle between them.
    */
  def beside(one: IndexedSeq[Pt], two: IndexedSeq[Pt], reach: Double, step: Double = 8): Beside = {
    val (p, q) = if (lineLength(two) > lineLength(one)) (two, one) else (one, two)
    var (first, last) = (1, p.length - 1)
    while (dist(p(first - 1), p(first)) == 0) first += 1
    while (dist(p(last - 1), p(last)) == 0) last -= 1
    val w = walk(q, step)
    val (d, c) = (ArrayBuffer.empty[Double], ArrayBuffer.empty[Double])
    w.foreach { s =>
      var (best, past, cos) = (1e18, false, 0.0)
      for (i <- first to last) {
        val (a, b) = (p(i - 1), p(i))
        val (ex, ey) = (b.x - a.x, b.y - a.y)
        val e2 = ex * ex + ey * ey
        if (e2 != 0) {
          var t = ((s.x - a.x) * ex + (s.y - a.y) * ey) / e2
          val out = (t < 0 && i == first) || (t > 1 && i == last)
          if (t < 0) t = 0
          if (t > 1) t = 1
          val (qx, qy) = (s.x - a.x - t * ex, s.y - a.y - t * ey)
          val d2 = qx * qx + qy * qy
          if (d2 < best) { best = d2; past = out; cos = (s.tx * ex + s.ty * ey) / math.sqrt(e2) }
        }
      }
      if (!past && best <= reach * reach) { d += math.sqrt(best); c += 2 * cos * cos - 1 }
    }
    Beside(d.length.toDouble / w.length, med(d.toSeq), mean(c.toSeq))
  }

  private def at(im: Lamellar.Plane, px: Double, py: Double): Double = {
    val x = math.max(0.0, math.min(im.w - 1.0, px))
    val y = math.max(0.0, math.min(im.h - 1.0, py))
    val x0 = math.min(im.w - 2, math.floor(x).toInt)
    val y0 = math.min(im.h - 2, math.floor(y).toInt)
    val (fx, fy) = (x - x0, y - y0)
    (1 - fx) * (1 - fy) * im.at(x0, y0) + fx * (1 - fy) * im.at(x0 + 1, y0) +
      (1 - fx) * fy * im.at(x0, y0 + 1) + fx * fy * im.at(x0 + 1, y0 + 1)
  }

  /** From the middle `c` outwards: the first trough at least `drop` below the middle after which the grey climbs
    * `rise` again, or else the lowest point reached, if that far down (the outer wall of an outer cisterna has
    * nothing bright beyond it). Returns where the grey has fallen half way, and the fall.
    */
  private def wall(v: Array[Double], c: Int, dir: Int, drop: Double, rise: Double): Option[(Double, Double)] = {
    var m = c
    var k = c + dir
    var going = true
    while (going && k >= 0 && k < v.length) {
      if (v(k) < v(m)) m = k
      else if (v(k) - v(m) >= rise && v(c) - v(m) >= drop) going = false
      k += dir
    }
    if (v(c) - v(m) < drop) return None
    val half = (v(c) + v(m)) / 2
    var j = c
    while (v(j + dir) > half) j += dir
    val f = (v(j) - half) / (v(j) - v(j + dir))
    Some((math.abs(j - c) + f, v(c) - v(m)))
  }

  /** Width of the lumen along a line, from the image: median px, share of stations, median contrast. */
  private def lumen(ctx: Context, w: IndexedSeq[Station], p: Lamellar.Profile): (Double, Double, Double) = {
    val nm = 1000 / p("px_per_um")
    val r = (p("wall_reach_nm") / nm + 0.5).toInt
    val reach = (SnapNm / nm + 0.5).toInt
    val along = AlongNm / nm
    val (wid, con) = (ArrayBuffer.empty[Double], ArrayBuffer.empty[Double])
    w.foreach { s =>
      val v = Array.tabulate(2 * r + 1) { i =>
        val k = (i - r).toDouble
        var sum = 0.0
        for (o <- -1 to 1) sum += at(ctx.z, s.x + o * along * s.tx - k * s.ty, s.y + o * along * s.ty + k * s.tx)
        snap(sum / 3)
      }
      var c = r
      for (d <- 1 to reach; k <- Seq(r - d, r + d)) if (v(k) > v(c)) c = k
      for ((a, ca) <- wall(v, c, -1, p("wall_drop"), p("wall_rise")); (b, cb) <- wall(v, c, 1, p("wall_drop"), p("wall_rise"))) {
        wid += a + b
        con += (ca + cb) / 2
      }
    }
    val found = wid.length.toDouble / w.length
    if (found >= Found) (med(wid.toSeq), found, med(con.toSeq)) else (0, found, 0)
  }

  private final case class Pair(b: Beside, i: Int, j: Int, gap: Double)
  private final class Groups(n: Int) {
    private val g = Array.tabulate(n)(identity)
    def root(i: Int): Int = { var k = i; while (g(k) != k) k = g(k); k }
    def join(i: Int, j: Int): Boolean = { val (a, b) = (root(i), root(j)); g(b) = a; a != b }
  }

  def measure(ctx: Context, stack: Stack, p: Lamellar.Profile): Features = {
    val f = mutable.Map.empty[String, Double]
    val um = p("px_per_um")
    val nm = 1000 / um
    val step = StepNm / nm
    val l = stack.lines
    l.foreach { one =>
      if (one.p.length < 2) throw new IllegalArgumentException(s"line ${one.id} needs at least 2 points")
      if (!(lineLength(one.p) > 0)) throw new IllegalArgumentException(s"line ${one.id} has no length")
      one.w.foreach(w => if (w.length != 2 || dist(w(0), w(1)) == 0)
        throw new IllegalArgumentException(s"the width of line ${one.id} needs 2 points apart"))
    }
    val edge = (l.flatMap(_.p) ++ stack.outline.getOrElse(Seq.empty))
      .exists(q => q.x < 0 || q.y < 0 || q.x > ctx.z.w - 1 || q.y > ctx.z.h - 1)
    if (edge) f("edge") = 1
    stack.outline.foreach { o =>
      val c = Mito.shape(o, um)
      f ++= Seq("x" -> c.x, "y" -> c.y, "area_um2" -> c.areaUm2, "feret_um" -> c.feretUm)
    }
    if (l.isEmpty) return Features(f.toMap, Seq.empty)

    val len = l.map(one => lineLength(one.p))
    val walks = l.map(one => walk(one.p, step))
    val used = ArrayBuffer.empty[Double]
    val each = l.indices.map { i =>
      val (lum, found, con) = if (edge) (0.0, 0.0, 0.0) else lumen(ctx, walks(i), p)
      val wid = l(i).w.fold(0.0)(w => dist(w(0), w(1)))
      val use = if (wid > 0) wid else lum // the drawn width first
      used += use
      val ok = len(i) / um >= p("len_min_um") && (use == 0 || len(i) >= p("aspect_min") * use)
      Each(l(i).id, Map("length_um" -> len(i) / um, "straight" -> dist(l(i).p.head, l(i).p.last) / len(i),
        "width_nm" -> wid * nm, "lumen_nm" -> lum * nm, "lumen_found" -> found, "contrast" -> con,
        "qualifies" -> (if (ok) 1.0 else 0.0)))
    }
    def ok(i: Int): Boolean = each(i)("qualifies") > 0
    val total = len.foldLeft(0.0)(_ + _)
    if (stack.outline.isEmpty) {
      var (sx, sy) = (0.0, 0.0)
      for (i <- l.indices) { val k = len(i) / walks(i).length; walks(i).foreach { s => sx += k * s.x; sy += k * s.y } }
      f("x") = sx / total; f("y") = sy / total
    }
    f("cisternae") = each.length
    f("qualified") = l.indices.count(ok)
    f("total_um") = total / um
    f("longest_um") = each.map(_("length_um")).max
    f("mean_um") = total / um / each.length
    f("width_nm") = mean(each.map(_("width_nm")).filter(_ > 0))
    f("lumen_nm") = mean(each.map(_("lumen_nm")).filter(_ > 0))
    f("lumen_found") = mean(each.map(_("lumen_found")))
    f("contrast") = mean(each.filter(_("lumen_nm") > 0).map(_("contrast")))
    f("straight") = mean(each.map(_("straight")))

    // Neighbours: each line's nearest on either side, so that the next but one is not counted.
    val pairs = for {
      i <- l.indices; j <- i + 1 until l.length
      b = beside(l(i).p, l(j).p, p("reach_nm") / nm, step)
      if b.share >= p("overlap_min")
    } yield Pair(b, i, j, math.max(0, b.pitch - (used(i) + used(j)) / 2))
    val tree = new Groups(l.length)
    val kept = pairs.sortBy(q => (q.b.pitch, q.i, q.j)).filter(q => tree.join(q.i, q.j))
    f("pitch_nm") = mean(kept.map(_.b.pitch * nm))
    f("gap_nm") = mean(kept.map(_.gap * nm))
    f("align") = mean(kept.map(_.b.align))
    val joined = new Groups(l.length)
    pairs.filter(q => q.gap * nm <= p("gap_max_nm") && ok(q.i) && ok(q.j)).foreach(q => joined.join(q.i, q.j))
    f("stacked") = l.indices.filter(ok).groupBy(joined.root).values.map(_.length).maxOption.getOrElse(0)
    Features(f.toMap, each)
  }

  /** What the traced lines amount to. It describes the drawing and identifies nothing. */
  def classify(f: Features, p: Lamellar.Profile): String =
    if (f("cisternae") == 0) "outline"
    else if (f("edge") > 0) "edge"
    else if (f("cisternae") == 1) "single"
    else if (f("stacked") >= p("stack_min")) "stack"
    else "loose"
}
