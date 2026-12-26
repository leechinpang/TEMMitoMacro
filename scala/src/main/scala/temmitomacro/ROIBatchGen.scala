package temmitomacro

import ij.IJ
import ij.WindowManager
import ij.gui.WaitForUserDialog
import java.io.File

object ROIBatchGen {
  def run(args: Array[String]): Boolean = {
    ImageJSupport.ensureImageJ()
    val config = BatchConfig.fromArgsOrDialog(
      args,
      askCondition = true,
      dialogTitle = "Input directory"
    ) match {
      case Some(value) => value
      case None        => return false
    }

    IJ.log("Input folder for ROI generation = " + config.inputPath)
    new File(config.inputDir, "ROIs").mkdirs()
    ImageJSupport.roiManager().reset()

    if (!config.guiAvailable) {
      Console.err.println(
        "ROI drawing needs the Fiji GUI. Run Plugins > TEMMitoMacro > ROI Batch Gen, or draw ROIs and save ROIs/ROIs-<image>.zip yourself."
      )
      return false
    }

    ImageJSupport.listImages(config.inputDir, config.suffix).foreach { file =>
      processFile(config, file)
    }

    IJ.showMessage(
      "Folder processing for ROIs finished!",
      s"ROIs from all the images in the folder for <${config.condition}> have been generated and saved."
    )
    true
  }

  private def processFile(config: BatchConfig, file: File): Unit = {
    IJ.log("Processing: " + file.getAbsolutePath)
    val imp = IJ.openImage(file.getAbsolutePath)
    if (imp == null) {
      IJ.log(s"${file.getName} skipped: could not open image.")
      return
    }
    imp.show()
    val id = imp.getID
    val title = imp.getTitle
    val image = ImageJSupport.imageStem(file, config.suffix)
    val rm = ImageJSupport.roiManager()
    try {
      rm.reset()

      new WaitForUserDialog(
        "Select ROIs",
        "Select ROIs around mitochondria. \n Press t to save each one to the ROI Manager before slecting the next one. \n \n Press OK when you're done."
      ).show()

      val n = rm.getCount
      if (n > 0) {
        rm.runCommand("Deselect")
        val zip = new File(new File(config.inputDir, "ROIs"), s"ROIs-$image.zip")
        rm.runCommand("Save", zip.getAbsolutePath)
        IJ.log(s"ROIs selected and saved for $title : $n.")
      } else {
        IJ.log(s"No ROIs selected for $title - skipped (no ROI file saved).")
      }
    } finally {
      rm.reset()
      ImageJSupport.closeImage(WindowManager.getImage(id))
    }
  }
}
