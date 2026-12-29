package temmitomacro

import ij.IJ
import ij.ImagePlus
import java.io.File
import java.util.Locale

/** Opening 4000x frames for the written rules, shared by [[LamellarRun]] and [[MitoRun]]. */
private[temmitomacro] object Frames {

  /** Whole numbers bare, others to 5 decimals, as the Perl programs print them. */
  def num(v: Double): String =
    if (v == v.toLong) v.toLong.toString else "%.5f".formatLocal(Locale.ROOT, v)

  def plane(imp: ImagePlus, height: Int): Lamellar.Plane = {
    val ip = imp.getProcessor
    val w = ip.getWidth
    new Lamellar.Plane(w, height, Array.tabulate(w * height)(i => ip.getf(i).toDouble))
  }

  private def open(file: File): ImagePlus =
    Option(IJ.openImage(file.getAbsolutePath)).getOrElse(throw new IllegalArgumentException(s"cannot read $file"))

  def stem(name: String): String = name.replaceFirst("(?i)\\.tiff?$", "")

  /** --only NAME, matched against the end of the file stem. */
  def wanted(name: String, only: Option[String]): Boolean =
    only.forall(t => stem(name) == t || stem(name).endsWith(" " + t) || stem(name).endsWith("_" + t))

  /** The frame without its info bar, on its own grey scale. The image may lie one folder down. */
  def context(name: String, images: File, cellmasks: Option[String], bar: Int, p: Lamellar.Profile): Lamellar.Context = {
    val places = images +: Option(images.listFiles()).getOrElse(Array.empty[File]).filter(_.isDirectory).toSeq
    val file = places.map(new File(_, name)).find(_.isFile)
      .getOrElse(throw new IllegalArgumentException(s"no image $name under $images"))
    val imp = open(file)
    val im = plane(imp, imp.getHeight - bar)
    imp.close()
    val cell = cellmasks.map { dir =>
      val m = open(new File(dir, s"${stem(name)}-cellmask.tif"))
      if (m.getWidth != im.w || m.getHeight != im.h)
        throw new IllegalArgumentException(s"cell mask of ${stem(name)} is not the size of the cropped frame")
      val inCell = plane(m, im.h).data.map(_ > 127)
      m.close()
      inCell
    }
    Lamellar.context(im, cell, p)
  }

  /** Refuses an image whose own calibration says another magnification than the profile's. */
  def checkScale(imp: ImagePlus, p: Lamellar.Profile): Unit = {
    val cal = imp.getCalibration
    val unit = Option(cal.getUnit).getOrElse("")
    val microns = Set("um", "\u00b5m", "\u03bcm", "micron", "microns").contains(unit)
    if (microns && math.abs(1 / cal.pixelWidth / p("px_per_um") - 1) > 0.01)
      throw new IllegalArgumentException(
        f"image is ${1 / cal.pixelWidth}%.2f px/um; the profile is for ${p("px_per_um")}%.2f px/um"
      )
  }
}
