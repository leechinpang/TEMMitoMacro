package temmitomacro

import ij.IJ
import ij.ImagePlus
import ij.process.ImageProcessor
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/** Preprocessing shared by the measurement macro and the EMPIAR fit.
  *
  * `Macro` is the command sequence in EM-MitoMorphMacr-windows.ijm. Any other
  * profile changes the mask and therefore form factor.
  */
object MitoSegment {
  final case class Params(
      rollingBall: Int,
      subtract: Int,
      bandpassLarge: Int,
      bandpassSmall: Int,
      threshold: String,
      morphology: Boolean,
      minAreaPx: Int
  )

  val Macro: Params = Params(
    rollingBall = 60,
    subtract = 100,
    bandpassLarge = 60,
    bandpassSmall = 8,
    threshold = "MaxEntropy dark",
    morphology = true,
    minAreaPx = 600
  )

  def particleOptions(params: Params): String =
    s"size=${params.minAreaPx}-Infinity pixel show=[Count Masks] display exclude"

  def preprocess(imp: ImagePlus, params: Params): Unit = {
    IJ.run(imp, "Invert", "")
    IJ.run(imp, "Subtract Background...", s"rolling=${params.rollingBall}")
    IJ.run(imp, "Subtract...", s"value=${params.subtract}")
    IJ.run(
      imp,
      "Bandpass Filter...",
      s"filter_large=${params.bandpassLarge} filter_small=${params.bandpassSmall} suppress=Vertical tolerance=5 autoscale saturate"
    )
    IJ.setAutoThreshold(imp, params.threshold)
    ImageJSupport.blackBackground = false
    IJ.run(imp, "Convert to Mask", "")
    if (params.morphology) macroMorphology(imp)
  }

  /** Dilate / fill / close / erode / open, in the macro's order. */
  def macroMorphology(imp: ImagePlus): Unit = {
    IJ.run(imp, "Dilate", "")
    IJ.run(imp, "Fill Holes", "")
    IJ.run(imp, "Dilate", "")
    IJ.run(imp, "Dilate", "")
    IJ.run(imp, "Dilate", "")
    IJ.run(imp, "Close-", "")
    IJ.run(imp, "Erode", "")
    IJ.run(imp, "Erode", "")
    IJ.run(imp, "Erode", "")
    IJ.run(imp, "Erode", "")
    IJ.run(imp, "Open", "")
  }

  def keepLarge(ip: ImageProcessor, minArea: Int): Unit = {
    val width = ip.getWidth
    val height = ip.getHeight
    val bytes = bytesOf(ip)
    MaskScore.keepMinArea(bytes, width, height, minArea)
    var i = 0
    while (i < bytes.length) {
      ip.set(i, bytes(i) & 0xff)
      i += 1
    }
  }

  def bytesOf(ip: ImageProcessor): Array[Byte] = {
    val bytes = new Array[Byte](ip.getWidth * ip.getHeight)
    var i = 0
    while (i < bytes.length) {
      bytes(i) = if (ip.get(i) != 0) 255.toByte else 0.toByte
      i += 1
    }
    bytes
  }

  def load(file: File): Params = {
    val text = new String(Files.readAllBytes(file.toPath), StandardCharsets.UTF_8)
    val values = text.linesIterator
      .map(_.trim)
      .filter(line => line.nonEmpty && !line.startsWith("#"))
      .map { line =>
        val eq = line.indexOf('=')
        if (eq <= 0) throw new IllegalArgumentException(s"Bad profile line: $line")
        line.substring(0, eq).trim -> line.substring(eq + 1).trim
      }
      .toMap
    def int(key: String): Int = {
      val raw = values.getOrElse(key, throw new IllegalArgumentException(s"Profile missing $key"))
      try raw.toInt
      catch {
        case _: NumberFormatException =>
          throw new IllegalArgumentException(s"Profile $key is not an integer: $raw")
      }
    }
    Params(
      rollingBall = int("rollingBall"),
      subtract = int("subtract"),
      bandpassLarge = int("bandpassLarge"),
      bandpassSmall = int("bandpassSmall"),
      threshold = values.getOrElse("threshold", throw new IllegalArgumentException("Profile missing threshold")),
      morphology = values.getOrElse("morphology", "true").toBoolean,
      minAreaPx = int("minAreaPx")
    )
  }

  def save(file: File, params: Params): Unit = {
    file.getParentFile.mkdirs()
    val text =
      s"""# Optional mask profile. This is not the beta-cell macro.
         |# Using it changes area, perimeter, and form factor.
         |rollingBall=${params.rollingBall}
         |subtract=${params.subtract}
         |bandpassLarge=${params.bandpassLarge}
         |bandpassSmall=${params.bandpassSmall}
         |threshold=${params.threshold}
         |morphology=${params.morphology}
         |minAreaPx=${params.minAreaPx}
         |""".stripMargin
    Files.write(file.toPath, text.getBytes(StandardCharsets.UTF_8))
  }
}
