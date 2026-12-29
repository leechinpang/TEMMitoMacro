package temmitomacro

import ij.{IJ, ImagePlus}
import ij.gui.{GenericDialog, Roi}
import ij.measure.ResultsTable
import ij.plugin.PlugIn
import ij.plugin.frame.RoiManager
import java.io.File

class ROIBatchGenPlugin extends PlugIn {
  override def run(arg: String): Unit = {
    ROIBatchGen.run(Main.pluginArgs(arg))
  }
}

class EMMitoMorphPlugin extends PlugIn {
  override def run(arg: String): Unit = {
    EMMitoMorph.run(Main.pluginArgs(arg))
  }
}

/** Classify the bodies marked on the open image. A dialog asks for the profile, so the numbers in use are visible. */
class LamellarPlugin extends PlugIn {
  override def run(arg: String): Unit = {
    val imp = IJ.getImage
    val dialog = new GenericDialog("Lamellar bodies")
    dialog.addFileField("Profile", "", 40)
    dialog.addNumericField("Diameter for a point (um)", 0.30, 2)
    dialog.addNumericField("Info bar rows at the bottom", 144, 0)
    dialog.addMessage("Bodies: the selection on the image, or the ROI Manager when nothing is selected.")
    dialog.showDialog()
    if (dialog.wasCanceled()) return
    val profile = dialog.getNextString
    val diam = dialog.getNextNumber
    val bar = dialog.getNextNumber.toInt
    MarkedBodies.measure(imp, "Lamellar bodies", "Mark at least one body with a point or a shape.") { rois =>
      LamellarRun.runOnImage(imp, rois, diam, bar, Lamellar.loadProfile(new File(profile)))
    }
  }
}

/** Measure the mitochondria outlined on the open image and screen them by the written rule. */
class MitoContourPlugin extends PlugIn {
  override def run(arg: String): Unit = {
    val imp = IJ.getImage
    val dialog = new GenericDialog("Mitochondria")
    dialog.addFileField("Profile", "", 40)
    dialog.addNumericField("Info bar rows at the bottom", 144, 0)
    dialog.addMessage("Bodies: the outline on the image, or the ROI Manager when nothing is selected.")
    dialog.showDialog()
    if (dialog.wasCanceled()) return
    val profile = dialog.getNextString
    val bar = dialog.getNextNumber.toInt
    MarkedBodies.measure(imp, "Mitochondria", "Draw round at least one body.") { rois =>
      MitoRun.runOnImage(imp, rois, bar, Mito.loadProfile(new File(profile)))
    }
  }
}

private object MarkedBodies {

  /** Hand the selection, or the ROI Manager when nothing is selected, to `use`, and show its table. */
  def measure(imp: ImagePlus, title: String, none: String)(use: Seq[Roi] => ResultsTable): Unit = {
    val rois = Option(imp.getRoi).map(Seq(_))
      .orElse(Option(RoiManager.getInstance()).map(_.getRoisAsArray.toSeq)).getOrElse(Seq.empty)
    if (rois.isEmpty) IJ.error(title, none)
    else
      try use(rois).show(title)
      catch {
        case e: IllegalArgumentException => IJ.error(title, e.getMessage)
        case e: java.io.IOException => IJ.error(title, s"Cannot read the profile: ${e.getMessage}")
      }
  }
}

object Main {
  def main(args: Array[String]): Unit = {
    if (args.isEmpty) {
      printUsage()
      sys.exit(1)
    }
    val ok =
      try {
        args(0) match {
          case "roi" | "ROIBatchGen" =>
            ROIBatchGen.run(args.drop(1))
          case "mito" | "EMMitoMorph" =>
            EMMitoMorph.run(args.drop(1))
          case "lamellar" =>
            LamellarRun.runBatch(args.drop(1))
          case "mito-contours" =>
            MitoRun.runBatch(args.drop(1))
          case "train-empiar" =>
            EmpiarTrain.main(args.drop(1))
            true
          case other =>
            Console.err.println(s"Unknown tool: $other")
            printUsage()
            false
        }
      } catch {
        case e: Throwable =>
          e.printStackTrace()
          false
      }
    // ImageJ starts non-daemon threads; exit so headless Fiji/CLI runs finish.
    sys.exit(if (ok) 0 else 1)
  }

  private[temmitomacro] def pluginArgs(arg: String): Array[String] = {
    if (arg == null || arg.trim.isEmpty) Array.empty[String]
    else Array(arg)
  }

  private def printUsage(): Unit = {
    Console.err.println(
      """Usage:
        |  temmitomacro.Main roi  --input DIR [--suffix .tif] [--condition NAME]
        |  temmitomacro.Main mito --input DIR --condition NAME [--suffix .tif] [--profile FILE]
        |  temmitomacro.Main lamellar --images DIR --candidates CSV --profile FILE --out CSV [--cellmasks DIR]
        |                             [--neighbours CSV] [--only FRAME] [--bar 144]
        |  temmitomacro.Main mito-contours --images DIR (--contours CSV | --candidates CSV) --profile FILE --out CSV
        |                             [--cellmasks DIR] [--only FRAME] [--bar 144]
        |  temmitomacro.Main train-empiar DATA_DIR [OUT_DIR]
        |""".stripMargin
    )
  }
}
