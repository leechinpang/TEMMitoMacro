package temmitomacro

import ij.IJ
import ij.ImagePlus
import ij.WindowManager
import ij.measure.ResultsTable
import java.io.File

object EMMitoMorph {
  def run(args: Array[String]): Boolean = {
    ImageJSupport.ensureImageJ()
    val config = BatchConfig.fromArgsOrDialog(
      args,
      askCondition = true,
      dialogTitle = "Input directory"
    ).getOrElse(return false)

    IJ.log("Input folder = " + config.inputPath)
    new File(config.inputDir, "Count Masks").mkdirs()
    clearResults()
    ImageJSupport.roiManager().reset()

    val origBlackBackground = ImageJSupport.blackBackground
    try {
      ImageJSupport.listImages(config.inputDir, config.suffix).foreach { file =>
        processFile(config, file)
      }
      writeSummaries(config)
      true
    } finally {
      ImageJSupport.blackBackground = origBlackBackground
      clearResults()
      ImageJSupport.roiManager().reset()
      if (config.guiAvailable && !config.fromCli) {
        ImageJSupport.roiManager().close()
        IJ.showMessage(
          "Folder processing finished!",
          s"All the images in the folder for <${config.condition}> have been processed and analysed."
        )
      }
    }
  }

  private def processFile(config: BatchConfig, file: File): Unit = {
    val image = ImageJSupport.imageStem(file, config.suffix)
    val roiFile = new File(new File(config.inputDir, "ROIs"), s"ROIs-$image.zip")
    if (!roiFile.isFile) {
      IJ.log(s"${file.getName} skipped: no ROI file found (${roiFile.getAbsolutePath}).")
      return
    }

    val openedIds = ImageJSupport.currentImageIds
    val opened = IJ.openImage(file.getAbsolutePath)
    if (opened == null) {
      IJ.log(s"${file.getName} skipped: could not open image.")
      return
    }
    opened.show()
    val sourceId = opened.getID
    IJ.log(opened.getTitle + " is being processed.")
    logCalibration(opened)

    try {
      preprocessToMask(opened)
      val mask = ImageJSupport.imageById(sourceId)
      mask.setTitle("Mask")
      val maskId = mask.getID

      val rm = ImageJSupport.roiManager()
      rm.reset()
      rm.runCommand("Open", roiFile.getAbsolutePath)
      IJ.run("Set Measurements...", "area perimeter fit shape feret's add redirect=None decimal=5")

      val n = rm.getCount
      val duplicates = Vector.newBuilder[ImagePlus]
      val countMasks = Vector.newBuilder[(Int, ImagePlus)]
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

        val beforeDuplicate = ImageJSupport.currentImageIds
        IJ.run(maskImp, "Duplicate...", " ")
        val duplicate = newestImage(beforeDuplicate, maskId).getOrElse {
          throw new IllegalStateException(s"Duplicate failed for ROI $roiIndex in ${file.getName}")
        }
        duplicate.setTitle(s"Mask-$roiIndex")
        duplicate.show()
        duplicates += duplicate

        val table = resultsTable()
        val firstRow = table.size()
        val beforeAnalyze = ImageJSupport.currentImageIds
        IJ.run(
          duplicate,
          "Analyze Particles...",
          "size=600-Infinity pixel show=[Count Masks] display exclude"
        )
        val updated = resultsTable()
        var r = firstRow
        while (r < updated.size()) {
          updated.setValue("Condition", r, config.condition)
          updated.setValue("Image", r, image)
          updated.setValue("ROI", r, roiIndex.toDouble)
          updated.setValue("ROIName", r, roiName)
          r += 1
        }
        updated.show("Results")

        findCountMask(beforeAnalyze) match {
          case Some(countMask) => countMasks += ((roiIndex, countMask))
          case None => IJ.log(s"${file.getName} ROI $roiIndex: no count mask window.")
        }
        i += 1
      }

      val resultsCsv = new File(config.inputDir, s"${config.safeCondition}-Results.csv")
      IJ.saveAs("Results", resultsCsv.getAbsolutePath)

      duplicates.result().foreach(ImageJSupport.closeImage)
      countMasks.result().foreach { case (roiIndex, countMask) =>
        IJ.run(countMask, "3-3-2 RGB", "")
        val out = new File(new File(config.inputDir, "Count Masks"), s"$image-CountMask-$roiIndex")
        ImageJSupport.saveTiff(countMask, out.getAbsolutePath)
        ImageJSupport.closeImage(countMask)
      }

      rm.reset()
    } finally {
      val created = ImageJSupport.currentImageIds.diff(openedIds)
      ImageJSupport.closeImages(created)
    }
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
    val table = resultsTable()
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

    val withFf = new File(config.inputDir, s"${config.safeCondition}-Results with FF.csv")
    IJ.saveAs("Results", withFf.getAbsolutePath)
  }

  private def writeSummaryCsv(config: BatchConfig, summary: MorphologyMetrics.Summary): Unit = {
    val file = new File(config.inputDir, s"${config.safeCondition}-Summary.csv")
    val header =
      "Condition,nParticles,Area,Area2,AreaWeightedFormFactor,FormFactor,AspectRatio\n"
    val row = Seq(
      csv(config.condition),
      summary.nParticles.toString,
      summary.meanArea.toString,
      summary.area2.toString,
      summary.areaWeightedFormFactor.toString,
      summary.meanFormFactor.toString,
      summary.meanAspectRatio.toString
    ).mkString(",") + "\n"
    val writer = new java.io.PrintWriter(file, "UTF-8")
    try {
      writer.write(header)
      writer.write(row)
    } finally {
      writer.close()
    }
  }

  private def csv(value: String): String = {
    if (value.exists(ch => ch == ',' || ch == '"' || ch == '\n'))
      "\"" + value.replace("\"", "\"\"") + "\""
    else value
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

  private def newestImage(before: Set[Int], excludeId: Int): Option[ImagePlus] = {
    ImageJSupport.currentImageIds
      .diff(before)
      .iterator
      .map(WindowManager.getImage)
      .find(imp => imp != null && imp.getID != excludeId)
  }

  private def findCountMask(before: Set[Int]): Option[ImagePlus] = {
    val created = ImageJSupport.currentImageIds
      .diff(before)
      .toSeq
      .flatMap(id => Option(WindowManager.getImage(id)))
    created
      .find(imp => Option(imp.getTitle).exists(_.startsWith("Count Masks")))
      .orElse(created.headOption)
  }

  private def resultsTable(): ResultsTable = {
    Option(ResultsTable.getResultsTable).getOrElse {
      IJ.run("Clear Results")
      Option(ResultsTable.getResultsTable).getOrElse {
        throw new IllegalStateException("ImageJ Results table is not available")
      }
    }
  }

  private def clearResults(): Unit = {
    IJ.run("Clear Results")
    Option(ResultsTable.getResultsTable).foreach(_.reset())
  }
}
