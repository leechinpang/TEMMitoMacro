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
