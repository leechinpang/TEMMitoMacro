package temmitomacro

import ij.ImagePlus
import ij.io.FileSaver
import ij.process.{ByteProcessor, ColorProcessor, ImageProcessor, ShortProcessor}
import java.io.File
import temmitomacro.Mito.Pt

/** Synthetic frames holding one body whose class or size is known by construction: the shapes of
  * pdl/t/lib/SyntheticBodies.pm, from another random stream. Nothing here comes from a micrograph.
  */
object SyntheticBodies {

  /** A dark body on cytoplasm, 200 px square: onion, solid, hollow, saturated or none. */
  def lamellar(kind: String, a: Double = 60, b: Double = 60, cx: Double = 100): Lamellar.Plane = {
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

  /** A grey elliptic matrix, 300 px square, with a dark membrane and straight dark folds 14 px apart. */
  def mito(folds: Int, foldLen: Double = 80, tilt: Double = 0): Lamellar.Plane = {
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

  /** One vesicle in the middle of a 320 px frame of mottled cytoplasm (spread about 4000 grey): mature (dark core,
    * halo), immature (grey core, halo), empty (lucent lumen), white (lumen clipped to white), dense (dark body, no
    * halo) or none. r is the radius, core the core's share of it.
    */
  def granule(kind: String, r: Double = 44, core: Double = 0.62, stretch: Double = 1): Lamellar.Plane = {
    val rng = new java.util.Random(5)
    val n = 320
    val (outer, inner) = kind match {
      case "mature" => (44000.0, 16000.0)
      case "immature" => (44000.0, 29000.0)
      case "empty" => (50000.0, 50000.0)
      case "white" => (70000.0, 70000.0)
      case "dense" => (16000.0, 16000.0)
      case _ => (0.0, 0.0)
    }
    val data = Array.tabulate(n * n) { i =>
      val (x, y) = ((i % n).toDouble, (i / n).toDouble)
      val d = math.hypot((x - n / 2) / stretch, y - n / 2)
      val grey =
        if (kind == "none" || d > r) 30000 + 8000 * math.sin(x / 9 + math.sin(y / 13)) * math.cos(y / 11)
        else if (d <= core * r) inner else outer
      math.rint(math.max(0, math.min(65535, grey + 800 * rng.nextGaussian())))
    }
    new Lamellar.Plane(n, n, data)
  }

  /** A stack of n straight cisternae in the middle of a 500 px frame of mottled cytoplasm: pale lumens between dark
    * walls `width` px apart (wall middle to wall middle), `pitch` px between centre lines.
    */
  def golgi(n: Int = 4, len: Double = 240, width: Double = 16, pitch: Double = 32, tilt: Double = 0): Lamellar.Plane = {
    val rng = new java.util.Random(3)
    val size = 500
    val r = math.toRadians(tilt)
    val data = Array.tabulate(size * size) { i =>
      val (gx, gy) = ((i % size).toDouble, (i / size).toDouble)
      val (x, y) = (gx - 250, gy - 250)
      val (along, across) = (x * math.cos(r) + y * math.sin(r), -x * math.sin(r) + y * math.cos(r))
      var grey = 30000 + 8000 * math.sin(gx / 9 + math.sin(gy / 13)) * math.cos(gy / 11)
      if (math.abs(along) <= len / 2) for (k <- 0 until n) {
        val d = math.abs(across - pitch * (k - (n - 1) / 2.0))
        if (d < width / 2) grey = 44000
        if (math.abs(d - width / 2) < 2) grey = 14000
      }
      math.rint(math.max(0, math.min(65535, grey + 800 * rng.nextGaussian())))
    }
    new Lamellar.Plane(size, size, data)
  }

  /** The centre lines and widths of that stack. */
  def golgiLines(n: Int = 4, len: Double = 240, width: Double = 16, pitch: Double = 32, tilt: Double = 0): IndexedSeq[Golgi.Line] = {
    val r = math.toRadians(tilt)
    def at(u: Double, v: Double) = Pt(250 + u * math.cos(r) - v * math.sin(r), 250 + u * math.sin(r) + v * math.cos(r))
    (0 until n).map { k =>
      val v = pitch * (k - (n - 1) / 2.0)
      Golgi.Line((k + 1).toString, IndexedSeq(at(-len / 2, v), at(0, v), at(len / 2, v)),
        Some(IndexedSeq(at(0, v - width / 2), at(0, v + width / 2))))
    }
  }

  def ellipse(cx: Double, cy: Double, a: Double, b: Double, n: Int = 40): IndexedSeq[Pt] =
    (0 until n).map { k => val t = 2 * math.Pi * k / n; Pt(cx + a * math.cos(t), cy + b * math.sin(t)) }

  /** The same picture at a 256th of the grey levels, as an 8-bit file holds it. */
  def eighth(im: Lamellar.Plane): Lamellar.Plane = new Lamellar.Plane(im.w, im.h, im.data.map(v => math.rint(v / 256)))

  def image(im: Lamellar.Plane): ImagePlus =
    new ImagePlus("t", new ShortProcessor(im.w, im.h, im.data.map(_.toInt.toShort), null))

  private def save(ip: ImageProcessor, file: File): Unit =
    if (!new FileSaver(new ImagePlus(file.getName, ip)).saveAsTiff(file.getPath)) throw new RuntimeException(s"cannot write $file")

  def save16(im: Lamellar.Plane, file: File): Unit = save(image(im).getProcessor, file)

  def save8(im: Lamellar.Plane, file: File): Unit =
    save(new ByteProcessor(im.w, im.h, im.data.map(_.toInt.toByte)), file)

  def saveColour(w: Int, h: Int, file: File): Unit = save(new ColorProcessor(w, h), file)
}
