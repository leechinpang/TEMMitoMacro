package temmitomacro

import ij.IJ
import ij.ImagePlus
import ij.gui.OvalRoi
import ij.io.FileSaver
import ij.plugin.frame.RoiManager
import ij.process.ByteProcessor
import java.io.File

/** Builds a tiny 8-bit TEM-like image: dark ellipses on a light background. */
object SyntheticFixtures {
  final case class Ellipse(x: Int, y: Int, width: Int, height: Int)

  val DefaultEllipses: Seq[Ellipse] = Seq(
    Ellipse(40, 50, 70, 40),
    Ellipse(180, 90, 50, 80),
    Ellipse(120, 200, 90, 55)
  )

  def writeConditionFolder(dir: File, ellipses: Seq[Ellipse] = DefaultEllipses): File = {
    ImageJSupport.ensureImageJ()
    dir.mkdirs()
    new File(dir, "ROIs").mkdirs()

    val imageFile = new File(dir, "cell-01.tif")
    val imp = darkEllipsesImage(512, 512, ellipses)
    if (!new FileSaver(imp).saveAsTiff(imageFile.getAbsolutePath)) {
      throw new RuntimeException(s"Could not write ${imageFile.getAbsolutePath}")
    }

    val rm = ImageJSupport.roiManager()
    rm.reset()
    val roi = new OvalRoi(2, 2, 508, 508)
    roi.setName("cell-01")
    rm.addRoi(roi)
    val zip = new File(new File(dir, "ROIs"), "ROIs-cell-01.zip")
    rm.runCommand("Save", zip.getAbsolutePath)
    rm.reset()
    ImageJSupport.closeImage(imp)
    imageFile
  }

  def darkEllipsesImage(width: Int, height: Int, ellipses: Seq[Ellipse]): ImagePlus = {
    val ip = new ByteProcessor(width, height)
    ip.setValue(210)
    ip.fill()
    ip.setValue(35)
    ellipses.foreach { e =>
      ip.fill(new OvalRoi(e.x, e.y, e.width, e.height))
    }
    val imp = new ImagePlus("cell-01", ip)
    imp
  }
}
