package temmitomacro

import ij.IJ
import ij.ImagePlus
import java.io.File
import java.util.Locale

/** Opening 4000x frames for the written rules, shared by [[LamellarRun]], [[MitoRun]] and [[GranuleRun]].
  * pdl/lib/TEMMito/Frames.pm does the same for the Perl programs. The two have to accept and refuse the same
  * input, and say so in the same words.
  */
private[temmitomacro] object Frames {

  /** Whole numbers bare, others to 5 decimals, as the Perl programs print them. A value one rounding error from a
    * whole number prints with its decimals (1.00000), so compare two outputs as numbers, not as text.
    */
  def num(v: Double): String =
    if (v == v.toLong) v.toLong.toString else "%.5f".formatLocal(Locale.ROOT, v)

  /** One grey plane. A colour image holds three values in each pixel, which getf would hand over as one number. */
  def grey(imp: ImagePlus, name: String): ImagePlus =
    if (imp.getType == ImagePlus.COLOR_RGB) throw new IllegalArgumentException(s"$name is not a grey image") else imp

  /** Rows left when the info bar is cut off the bottom. */
  def rows(height: Int, bar: Int, name: String): Int =
    if (bar < 0 || bar >= height)
      throw new IllegalArgumentException(s"--bar $bar leaves no row of $name, which has $height")
    else height - bar

  /** The top `height` rows, with the grey values that are in the file. */
  def plane(imp: ImagePlus, height: Int): Lamellar.Plane = {
    val ip = grey(imp, imp.getTitle).getProcessor
    val w = ip.getWidth
    // ImageJ holds signed 16-bit pixels with 32768 added. Left in, every pixel of such a mask is over 127.
    val added = if (imp.getLocalCalibration.isSigned16Bit) 32768 else 0
    new Lamellar.Plane(w, height, Array.tabulate(w * height)(i => ip.getf(i).toDouble - added))
  }

  private def open(file: File): ImagePlus =
    grey(
      Option(IJ.openImage(file.getAbsolutePath)).getOrElse(throw new IllegalArgumentException(s"cannot read $file")),
      file.toString
    )

  def stem(name: String): String = name.replaceFirst("(?i)\\.tiff?$", "")

  /** --only NAME, matched against the end of the file stem. */
  def wanted(name: String, only: Option[String]): Boolean =
    only.forall(t => stem(name) == t || stem(name).endsWith(" " + t) || stem(name).endsWith("_" + t))

  /** The image may lie in the folder or one folder down. A name that is in several folders, and not in the folder
    * itself, is refused: which of them a directory listing gives first is chance, and the two programs do not list
    * alike.
    */
  def find(images: File, name: String): File = {
    val top = new File(images, name)
    if (top.isFile) top
    else {
      val in = Option(images.listFiles()).getOrElse(Array.empty[File]).filter(_.isDirectory).sortBy(_.getName)
        .map(new File(_, name)).filter(_.isFile)
      if (in.isEmpty) throw new IllegalArgumentException(s"no image $name under $images")
      if (in.length > 1)
        throw new IllegalArgumentException(
          s"$name is in more than one folder under $images: ${in.map(_.getParentFile.getName).mkString(", ")}"
        )
      in.head
    }
  }

  /** The frame without its info bar, on its own grey scale. */
  def context(name: String, images: File, cellmasks: Option[String], bar: Int, p: Lamellar.Profile): Lamellar.Context =
    context(name, images, cellmasks, bar, (im, cell) => Lamellar.context(im, cell, p))

  /** The same frame and mask, handed to `make` to build another context. */
  def context[C](name: String, images: File, cellmasks: Option[String], bar: Int,
      make: (Lamellar.Plane, Option[Array[Boolean]]) => C): C = {
    val imp = open(find(images, name))
    val im = plane(imp, rows(imp.getHeight, bar, name))
    imp.close()
    val cell = cellmasks.map { dir =>
      val file = new File(dir, s"${stem(name)}-cellmask.tif")
      if (!file.isFile) throw new IllegalArgumentException(s"no cell mask $file")
      val m = open(file)
      if (m.getWidth != im.w || m.getHeight != im.h)
        throw new IllegalArgumentException(s"$file is not the size of the cropped frame")
      val inCell = plane(m, im.h).data.map(_ > 127)
      m.close()
      inCell
    }
    make(im, cell)
  }

  /** Options of a batch tool. One that the tool does not know is refused: left alone, a misspelt --cellmasks would
    * give a full table of calls on another grey scale.
    */
  def options(args: Array[String], tool: String, known: Seq[String]): Map[String, String] = {
    val o = BatchConfig.parseArgs(args)
    val strange = o.keys.filterNot(known.contains).toSeq.sorted
    if (strange.nonEmpty)
      throw new IllegalArgumentException(
        s"$tool does not take ${strange.map("--" + _).mkString(" ")}; it takes ${known.map("--" + _).mkString(" ")}"
      )
    o
  }

  /** A whole number of rows for --bar. */
  def bar(o: Map[String, String]): Int = o.get("bar").fold(144) { text =>
    text.toIntOption.getOrElse(throw new IllegalArgumentException(s"--bar is not a whole number: $text"))
  }

  /** Header and rows of a table that has to be there. */
  def table(file: File): (Seq[String], Seq[Seq[String]]) =
    if (file.isFile) Csv.read(file) else throw new IllegalArgumentException(s"no table $file")

  /** A field of a table row; a short row has blanks at its end. */
  def cell(row: Seq[String], i: Int): String = if (i < row.length) row(i) else ""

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
