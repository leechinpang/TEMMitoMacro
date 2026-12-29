package temmitomacro

import ij.IJ
import ij.ImagePlus
import ij.`macro`.Interpreter
import ij.measure.ResultsTable
import ij.plugin.filter.Analyzer
import java.io.File
import scala.collection.mutable.ListBuffer

object EMMitoMorph {

  /** One analysed cell ROI. Kept even when the size filter leaves no particles. */
  private final case class RoiVisit(
      image: String,
      roi: Int,
      roiName: String,
      calibration: Calibration.Sample
  )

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

    IJ.log("Input folder = " + config.inputPath)
    new File(config.inputDir, "Count Masks").mkdirs()
    clearPreviousOutputs(config)
    ResultsTable.getResultsTable.reset()
    IJ.run("Clear Results")
    ImageJSupport.roiManager().reset()

    val origBlackBackground = ImageJSupport.blackBackground
    val origBatch = Interpreter.isBatchMode
    // Set Measurements is the user's own choice of columns and decimals; processFile changes both
    val origMeasurements = Analyzer.getMeasurements
    val origPrecision = Analyzer.getPrecision
    val openedAtStart = ImageJSupport.currentImageIds
    // Off-screen when arguments were supplied. WindowManager.getIDList still
    // includes Interpreter batch-mode images, so masks are tracked by id.
    val interactive = config.guiAvailable && !config.fromCli
    if (!interactive) Interpreter.batchMode = true
    val params = config.segment.getOrElse(MitoSegment.Macro)
    if (config.segment.isDefined) {
      IJ.log(
        "Using a fitted mask profile. Area, perimeter, and form factor will differ from the macro. " + params
      )
    }
    val calibrations = ListBuffer.empty[Calibration.Sample]
    val visits = ListBuffer.empty[RoiVisit]
    try {
      ImageJSupport.listImages(config.inputDir, config.suffix).foreach { file =>
        processFile(config, file, params, visits).foreach(calibrations += _)
      }
      writeSummaries(config, calibrations.toSeq, visits.toSeq)
      Option(ResultsTable.getResultsTable).foreach(_.reset())
      if (interactive) {
        IJ.showMessage(
          "Folder processing finished!",
          s"All the images in the folder for <${config.condition}> have been processed and analysed."
        )
      }
      true
    } finally {
      try {
        ImageJSupport.closeImages(ImageJSupport.currentImageIds.diff(openedAtStart))
      } finally {
        ImageJSupport.blackBackground = origBlackBackground
        Interpreter.batchMode = origBatch
        Analyzer.setMeasurements(origMeasurements)
        Analyzer.setPrecision(origPrecision)
        ImageJSupport.roiManager().reset()
      }
    }
  }

  /** Drop this condition's previous tables and count masks so a re-run cannot
    * leave rows or TIFFs from an earlier folder state.
    */
  private def clearPreviousOutputs(config: BatchConfig): Unit = {
    Seq(
      s"${config.safeCondition}-Results.csv",
      s"${config.safeCondition}-Results with FF.csv",
      s"${config.safeCondition}-PerCell.csv",
      s"${config.safeCondition}-Summary.csv"
    ).foreach { name =>
      val file = new File(config.inputDir, name)
      if (file.isFile) file.delete()
    }
    val masks = new File(config.inputDir, "Count Masks")
    Option(masks.listFiles()).getOrElse(Array.empty[File]).foreach { file =>
      val name = file.getName.toLowerCase
      if (file.isFile && name.contains("-countmask-") && (name.endsWith(".tif") || name.endsWith(".tiff"))) {
        file.delete()
      }
    }
  }

  private def processFile(
      config: BatchConfig,
      file: File,
      params: MitoSegment.Params,
      visits: ListBuffer[RoiVisit]
  ): Option[Calibration.Sample] = {
    val image = ImageJSupport.imageStem(file, config.suffix)
    val roiFile = new File(new File(config.inputDir, "ROIs"), s"ROIs-$image.zip")
    if (!roiFile.isFile) {
      IJ.log(s"${file.getName} skipped: no ROI file found (${roiFile.getAbsolutePath}).")
      return None
    }

    val openedIds = ImageJSupport.currentImageIds
    val opened = IJ.openImage(file.getAbsolutePath)
    if (opened == null) {
      IJ.log(s"${file.getName} skipped: could not open image.")
      return None
    }
    opened.show()
    try {
      IJ.log(opened.getTitle + " is being processed.")
      val cal = opened.getCalibration
      val calibration = Calibration.Sample(
        image = image,
        unit = Option(cal.getUnit).getOrElse(""),
        pixelWidth = cal.pixelWidth,
        pixelHeight = cal.pixelHeight
      )
      logCalibration(opened.getTitle, calibration)

      // Preprocess mutates this image in place. Do not re-read IJ.getImage:
      // another window can be current if the user clicked away.
      MitoSegment.preprocess(opened, params)
      val mask = opened
      mask.setTitle("Mask")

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
        // Sets the ROI on this mask. Duplicate then copies that selection only,
        // which is what makes `exclude` mean "touches the cell ROI".
        rm.select(mask, i)
        val roiName = Option(rm.getName(i)).getOrElse(s"ROI-$roiIndex")

        val beforeDup = ImageJSupport.openImageIds()
        IJ.run(mask, "Duplicate...", " ")
        ImageJSupport.imageCreatedSince(beforeDup) match {
          case None =>
            IJ.log(s"$image ROI $roiIndex skipped: Duplicate did not create an image.")
          case Some(duplicate) =>
            duplicate.setTitle(s"Mask-$roiIndex")
            duplicates += duplicate

            val table = ResultsTable.getResultsTable
            val firstRow = table.size()
            val beforeParticles = ImageJSupport.openImageIds()
            IJ.run(duplicate, "Analyze Particles...", MitoSegment.particleOptions(params))
            labelNewRows(table, firstRow, config, image, roiIndex, roiName, calibration)
            table.show("Results")
            visits += RoiVisit(image, roiIndex, roiName, calibration)

            ImageJSupport.imageCreatedSince(beforeParticles, "Count Masks of") match {
              case Some(countMask) =>
                countMasks += ((roiIndex, countMask))
              case None =>
                val newRows = table.size() - firstRow
                if (newRows > 0) {
                  IJ.log(
                    s"$image ROI $roiIndex: measured $newRows particles but no Count Mask image was opened."
                  )
                }
            }
        }
        i += 1
      }

      val resultsCsv = new File(config.inputDir, s"${config.safeCondition}-Results.csv")
      IJ.saveAs("Results", resultsCsv.getAbsolutePath)

      duplicates.result().foreach(ImageJSupport.closeImage)
      countMasks.result().foreach { case (roiIndex, countMask) =>
        val beforeRgb = ImageJSupport.openImageIds()
        IJ.run(countMask, "3-3-2 RGB", "")
        val toSave = ImageJSupport.imageCreatedSince(beforeRgb).getOrElse(countMask)
        val out = new File(new File(config.inputDir, "Count Masks"), s"$image-CountMask-$roiIndex")
        ImageJSupport.saveTiff(toSave, out.getAbsolutePath)
        ImageJSupport.closeImage(toSave)
        if (toSave.getID != countMask.getID) ImageJSupport.closeImage(countMask)
      }

      rm.reset()
      Some(calibration)
    } finally {
      ImageJSupport.closeImages(ImageJSupport.currentImageIds.diff(openedIds))
    }
  }

  private def labelNewRows(
      table: ResultsTable,
      firstRow: Int,
      config: BatchConfig,
      image: String,
      roiIndex: Int,
      roiName: String,
      calibration: Calibration.Sample
  ): Unit = {
    var r = firstRow
    while (r < table.size()) {
      table.setValue("Condition", r, config.condition)
      table.setValue("Image", r, image)
      table.setValue("ROI", r, roiIndex.toDouble)
      table.setValue("ROIName", r, roiName)
      table.setValue("Unit", r, calibration.unit)
      table.setValue("PixelWidth", r, calibration.pixelWidth)
      table.setValue("PixelHeight", r, calibration.pixelHeight)
      r += 1
    }
  }

  private def writeSummaries(
      config: BatchConfig,
      calibrations: Seq[Calibration.Sample],
      visits: Seq[RoiVisit]
  ): Unit = {
    val mixed = Calibration.describeMixed(calibrations)
    mixed.foreach { msg =>
      IJ.log(
        "WARNING: this folder mixes image calibrations. Rolling ball 60, bandpass 8-60, " +
          "subtract 100, and size>=600 are in pixels. Do not treat these images as one batch. " +
          msg
      )
    }

    val table = ResultsTable.getResultsTable
    val nParticles = table.size()
    val measured =
      if (nParticles == 0) Seq.empty
      else readMeasured(table)
    val labeled = measured.map(_.labeled)

    if (nParticles == 0) {
      IJ.log(config.condition + ": no particles measured - summary not calculated.")
      writeEmptySummaryCsv(config, mixed)
    } else {
      labeled.zipWithIndex.foreach { case (row, i) =>
        table.setValue("FormFactor", i, row.particle.formFactor)
        table.setValue("AspectRatio", i, row.particle.aspectRatio)
      }
      table.show("Results")

      MorphologyMetrics.summarize(labeled.map(_.particle)).foreach { summary =>
        IJ.log(
          config.condition + " average measurements:\t" + "nParticles" + "\t" + "Area" + "\t" +
            "Area2" + "\t" + "Area-WeightedFormFactor" + "\t" + "FormFactor" + "\t" + "AspectRatio"
        )
        IJ.log(
          config.condition + " average measurements:\t" + summary.nParticles + "\t" +
            summary.meanArea + "\t" + summary.area2 + "\t" + summary.areaWeightedFormFactor +
            "\t" + summary.meanFormFactor + "\t" + summary.meanAspectRatio
        )
        writeSummaryCsv(config, summary, mixed)
      }
    }

    writePerCellCsv(config, visits, labeled, mixed)

    val resultsCsv = new File(config.inputDir, s"${config.safeCondition}-Results.csv")
    if (!resultsCsv.isFile) IJ.saveAs("Results", resultsCsv.getAbsolutePath)
    val withFf = new File(config.inputDir, s"${config.safeCondition}-Results with FF.csv")
    IJ.saveAs("Results", withFf.getAbsolutePath)
  }

  private final case class MeasuredRow(
      unit: String,
      pixelWidth: Double,
      pixelHeight: Double,
      labeled: MorphologyMetrics.LabeledParticle
  )

  private def cellText(table: ResultsTable, column: String, row: Int): String =
    Option(table.getStringValue(column, row)).getOrElse("")

  private def readMeasured(table: ResultsTable): Seq[MeasuredRow] = {
    (0 until table.size()).map { i =>
      val labeled = MorphologyMetrics.LabeledParticle(
        image = cellText(table, "Image", i),
        roi = Math.round(table.getValue("ROI", i)).toInt,
        roiName = cellText(table, "ROIName", i),
        particle = MorphologyMetrics.Particle(
          area = table.getValue("Area", i),
          perimeter = table.getValue("Perim.", i),
          major = table.getValue("Major", i),
          minor = table.getValue("Minor", i)
        )
      )
      MeasuredRow(
        unit = cellText(table, "Unit", i),
        pixelWidth = table.getValue("PixelWidth", i),
        pixelHeight = table.getValue("PixelHeight", i),
        labeled = labeled
      )
    }
  }

  private def writePerCellCsv(
      config: BatchConfig,
      visits: Seq[RoiVisit],
      labeled: Seq[MorphologyMetrics.LabeledParticle],
      mixed: Option[String]
  ): Unit = {
    val file = new File(config.inputDir, s"${config.safeCondition}-PerCell.csv")
    val note = mixed.map(msg => "MIXED CALIBRATION: " + msg).getOrElse("")
    val rows = visits.map { visit =>
      val particles = labeled.filter(row => row.image == visit.image && row.roi == visit.roi)
      val summary = MorphologyMetrics.summarize(particles.map(_.particle))
      Seq(
        config.condition,
        visit.image,
        visit.roi.toString,
        visit.roiName,
        visit.calibration.unit,
        num(visit.calibration.pixelWidth),
        num(visit.calibration.pixelHeight),
        summary.map(_.nParticles.toString).getOrElse("0"),
        summary.map(s => num(s.meanArea)).getOrElse(""),
        summary.map(s => num(s.area2)).getOrElse(""),
        summary.map(s => num(s.areaWeightedFormFactor)).getOrElse(""),
        summary.map(s => num(s.meanFormFactor)).getOrElse(""),
        summary.map(s => num(s.meanAspectRatio)).getOrElse(""),
        note
      )
    }
    Csv.write(
      file,
      Seq(
        "Condition",
        "Image",
        "ROI",
        "ROIName",
        "Unit",
        "PixelWidth",
        "PixelHeight",
        "nParticles",
        "Area",
        "Area2",
        "AreaWeightedFormFactor",
        "FormFactor",
        "AspectRatio",
        "CalibrationNote"
      ),
      rows
    )
  }

  private def summaryNote(mixed: Option[String], empty: Boolean): String = {
    val base =
      if (empty) "no particles measured; not the unit of analysis. Use PerCell.csv, then aggregate per animal."
      else "pooled across mitochondria; not the unit of analysis. Use PerCell.csv, then aggregate per animal."
    mixed match {
      case Some(msg) => base + " MIXED CALIBRATION: " + msg
      case None      => base
    }
  }

  private def writeEmptySummaryCsv(config: BatchConfig, mixed: Option[String]): Unit = {
    val file = new File(config.inputDir, s"${config.safeCondition}-Summary.csv")
    Csv.write(
      file,
      Seq(
        "Condition",
        "nParticles",
        "Area",
        "Area2",
        "AreaWeightedFormFactor",
        "FormFactor",
        "AspectRatio",
        "Note"
      ),
      Seq(
        Seq(
          config.condition,
          "0",
          "",
          "",
          "",
          "",
          "",
          summaryNote(mixed, empty = true)
        )
      )
    )
  }

  private def writeSummaryCsv(
      config: BatchConfig,
      summary: MorphologyMetrics.Summary,
      mixed: Option[String]
  ): Unit = {
    val file = new File(config.inputDir, s"${config.safeCondition}-Summary.csv")
    Csv.write(
      file,
      Seq(
        "Condition",
        "nParticles",
        "Area",
        "Area2",
        "AreaWeightedFormFactor",
        "FormFactor",
        "AspectRatio",
        "Note"
      ),
      Seq(
        Seq(
          config.condition,
          summary.nParticles.toString,
          num(summary.meanArea),
          num(summary.area2),
          num(summary.areaWeightedFormFactor),
          num(summary.meanFormFactor),
          num(summary.meanAspectRatio),
          summaryNote(mixed, empty = false)
        )
      )
    )
  }

  private def num(v: Double): String =
    if (v.isNaN || v.isInfinite) v.toString
    else java.math.BigDecimal.valueOf(v).stripTrailingZeros.toPlainString

  private def logCalibration(title: String, sample: Calibration.Sample): Unit = {
    IJ.log(
      s"Calibration for $title: unit=${sample.unit} pixelWidth=${sample.pixelWidth} pixelHeight=${sample.pixelHeight}"
    )
    val uncalibrated =
      sample.pixelWidth == 1.0 && sample.pixelHeight == 1.0 &&
        (sample.unit.isEmpty || sample.unit == "pixel" || sample.unit == "pixels")
    if (uncalibrated) {
      IJ.log("Warning: image is uncalibrated; size filter still uses pixels, matching the original macro.")
    }
  }
}
