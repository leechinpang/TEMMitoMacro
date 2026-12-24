package temmitomacro

import ij.IJ
import ij.ImagePlus
import ij.WindowManager
import ij.measure.ResultsTable
import java.io.File

object EMMitoMorph {
  def run(args: Array[String]): Unit = {
    ImageJSupport.ensureImageJ()
    val config = BatchConfig.fromArgsOrDialog(
      args,
      askCondition = true,
      dialogTitle = "Input directory"
    ).getOrElse(return)

    IJ.log("Input folder = " + config.inputPath)
    new File(config.inputDir, "Count Masks").mkdirs()
    ResultsTable.getResultsTable.reset()
    IJ.run("Clear Results")
    ImageJSupport.roiManager().reset()

    val origBlackBackground = ImageJSupport.blackBackground
    try {
      ImageJSupport.listImages(config.inputDir, config.suffix).foreach { file =>
        processFile(config, file)
      }
      writeSummaries(config)
    } finally {
      ImageJSupport.blackBackground = origBlackBackground
    }

    Option(ResultsTable.getResultsTable).foreach(_.reset())
    ImageJSupport.closeAllImages()
    val rm = ImageJSupport.roiManager()
    rm.reset()
    if (config.interactive) {
      rm.close()
      IJ.showMessage(
        "Folder processing finished!",
        s"All the images in the folder for <${config.condition}> have been processed and analysed."
      )
    }
  }

  private def processFile(config: BatchConfig, file: File): Unit = {
    val image = ImageJSupport.imageStem(file, config.suffix)
    val roiFile = new File(new File(config.inputDir, "ROIs"), s"ROIs-$image.zip")
    if (!roiFile.isFile) {
      IJ.log(s"${file.getName} skipped: no ROI file found (${roiFile.getAbsolutePath}).")
      return
    }

    val opened = IJ.openImage(file.getAbsolutePath)
    if (opened == null) {
      IJ.log(s"${file.getName} skipped: could not open image.")
      return
    }
    opened.show()
    val sourceId = opened.getID
    IJ.log(opened.getTitle + " is being processed.")
    logCalibration(opened)

    preprocessToMask(opened)
    val mask = IJ.getImage
    mask.setTitle("Mask")
    val maskId = mask.getID

    val rm = ImageJSupport.roiManager()
    rm.reset()
    rm.runCommand("Open", roiFile.getAbsolutePath)
    IJ.run("Set Measurements...", "area perimeter fit shape feret's add redirect=None decimal=5")

    val n = rm.getCount
    val duplicates = Vector.newBuilder[ImagePlus]
    val countMasks = Vector.newBuilder[ImagePlus]
    var i = 0
    while (i < n) {
      val roiIndex = i + 1
      val maskImp = ImageJSupport.imageById(maskId)
      maskImp.show()
      IJ.selectWindow(maskId)
      // Same sequence as the macro: select the ROI on the mask, then Duplicate.
      // Duplicate copies the selection so Analyze Particles stays inside the cell ROI.
      rm.select(i)
      val roiName = Option(rm.getName(i)).getOrElse(s"ROI-$roiIndex")

      IJ.run(maskImp, "Duplicate...", " ")
      val duplicate = IJ.getImage
      duplicate.setTitle(s"Mask-$roiIndex")
      duplicate.show()
      duplicates += duplicate

      val firstRow = ResultsTable.getResultsTable.size()
      IJ.run(
        duplicate,
        "Analyze Particles...",
        "size=600-Infinity pixel show=[Count Masks] display exclude"
      )
      val table = ResultsTable.getResultsTable
      var r = firstRow
      while (r < table.size()) {
        table.setValue("Condition", r, config.condition)
        table.setValue("Image", r, image)
        table.setValue("ROI", r, roiIndex.toDouble)
        table.setValue("ROIName", r, roiName)
        r += 1
      }
      table.show("Results")

      val countMaskTitle = "Count Masks of " + duplicate.getTitle
      val countMask = WindowManager.getImage(countMaskTitle)
      if (countMask != null) countMasks += countMask
      i += 1
    }

    val resultsCsv = new File(config.inputDir, s"${config.condition}-Results.csv")
    IJ.saveAs("Results", resultsCsv.getAbsolutePath)

    duplicates.result().foreach(ImageJSupport.closeImage)
    val savedMasks = countMasks.result()
    var m = 1
    savedMasks.foreach { countMask =>
      IJ.run(countMask, "3-3-2 RGB", "")
      val out = new File(new File(config.inputDir, "Count Masks"), s"$image-CountMask-$m")
      ImageJSupport.saveTiff(countMask, out.getAbsolutePath)
      ImageJSupport.closeImage(countMask)
      m += 1
    }

    rm.reset()
    ImageJSupport.closeImage(ImageJSupport.imageById(sourceId))
    ImageJSupport.closeAllImages()
  }

  /** Same command sequence as EM-MitoMorphMacr-windows.ijm. Changing any step
    * changes perimeter and therefore form factor.
    */
  private def preprocessToMask(imp: ImagePlus): Unit = {
    IJ.run(imp, "Invert", "")
    IJ.run(imp, "Subtract Background...", "rolling=60")
    IJ.run(imp, "Subtract...", "value=100")
    IJ.run(
      imp,
      "Bandpass Filter...",
      "filter_large=60 filter_small=8 suppress=Vertical tolerance=5 autoscale saturate"
    )
    IJ.setAutoThreshold(imp, "MaxEntropy dark")
    ImageJSupport.blackBackground = false
    IJ.run(imp, "Convert to Mask", "")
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

  private def writeSummaries(config: BatchConfig): Unit = {
    val table = ResultsTable.getResultsTable
    val nParticles = table.size()
    if (nParticles == 0) {
      IJ.log(config.condition + ": no particles measured - summary not calculated.")
    } else {
      val particles = (0 until nParticles).map { i =>
        MorphologyMetrics.Particle(
          area = table.getValue("Area", i),
          perimeter = table.getValue("Perim.", i),
          major = table.getValue("Major", i),
          minor = table.getValue("Minor", i)
        )
      }
      particles.zipWithIndex.foreach { case (particle, i) =>
        table.setValue("FormFactor", i, particle.formFactor)
      }
      table.show("Results")

      MorphologyMetrics.summarize(particles).foreach { summary =>
        IJ.log(
          config.condition + " average measurements:\t" + "nParticles" + "\t" + "Area" + "\t" +
            "Area2" + "\t" + "Area-WeightedFormFactor" + "\t" + "FormFactor" + "\t" + "AspectRatio"
        )
        IJ.log(
          config.condition + " average measurements:\t" + summary.nParticles + "\t" +
            summary.meanArea + "\t" + summary.area2 + "\t" + summary.areaWeightedFormFactor +
            "\t" + summary.meanFormFactor + "\t" + summary.meanAspectRatio
        )
        writeSummaryCsv(config, summary)
      }
    }

    val withFf = new File(config.inputDir, s"${config.condition}-Results with FF.csv")
    IJ.saveAs("Results", withFf.getAbsolutePath)
  }

  private def writeSummaryCsv(config: BatchConfig, summary: MorphologyMetrics.Summary): Unit = {
    val file = new File(config.inputDir, s"${config.condition}-Summary.csv")
    val header =
      "Condition,nParticles,Area,Area2,AreaWeightedFormFactor,FormFactor,AspectRatio\n"
    val row =
      s"${config.condition},${summary.nParticles},${summary.meanArea},${summary.area2}," +
        s"${summary.areaWeightedFormFactor},${summary.meanFormFactor},${summary.meanAspectRatio}\n"
    val writer = new java.io.PrintWriter(file, "UTF-8")
    try {
      writer.write(header)
      writer.write(row)
    } finally {
      writer.close()
    }
  }

  private def logCalibration(imp: ImagePlus): Unit = {
    val cal = imp.getCalibration
    IJ.log(
      s"Calibration for ${imp.getTitle}: unit=${cal.getUnit} pixelWidth=${cal.pixelWidth} pixelHeight=${cal.pixelHeight}"
    )
    if (cal.pixelWidth == 1.0 && cal.pixelHeight == 1.0 && (cal.getUnit == null || cal.getUnit == "pixel" || cal.getUnit == "pixels")) {
      IJ.log("Warning: image is uncalibrated; size filter still uses pixels, matching the original macro.")
    }
  }
}
