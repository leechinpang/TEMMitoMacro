package temmitomacro

import ij.IJ
import ij.ImagePlus
import ij.`macro`.Interpreter
import ij.measure.ResultsTable
import java.io.File
import scala.collection.mutable.ListBuffer

object EMMitoMorph {
  private val ParticleOptions =
    "size=600-Infinity pixel show=[Count Masks] display exclude"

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
    val origBatch = Interpreter.isBatchMode
    // Off-screen when arguments were supplied. WindowManager.getIDList still
    // includes Interpreter batch-mode images, so masks are tracked by id.
    if (!config.interactive) Interpreter.batchMode = true
    val calibrations = ListBuffer.empty[Calibration.Sample]
    try {
      ImageJSupport.listImages(config.inputDir, config.suffix).foreach { file =>
        processFile(config, file).foreach(calibrations += _)
      }
      writeSummaries(config, calibrations.toSeq)
      Option(ResultsTable.getResultsTable).foreach(_.reset())
      if (config.interactive) {
        IJ.showMessage(
          "Folder processing finished!",
          s"All the images in the folder for <${config.condition}> have been processed and analysed."
        )
      }
    } finally {
      try {
        ImageJSupport.closeAllImages()
      } finally {
        ImageJSupport.blackBackground = origBlackBackground
        Interpreter.batchMode = origBatch
        ImageJSupport.roiManager().reset()
      }
    }
  }

  private def processFile(config: BatchConfig, file: File): Option[Calibration.Sample] = {
    val image = ImageJSupport.imageStem(file, config.suffix)
    val roiFile = new File(new File(config.inputDir, "ROIs"), s"ROIs-$image.zip")
    if (!roiFile.isFile) {
      IJ.log(s"${file.getName} skipped: no ROI file found (${roiFile.getAbsolutePath}).")
      return None
    }

    val opened = IJ.openImage(file.getAbsolutePath)
    if (opened == null) {
      IJ.log(s"${file.getName} skipped: could not open image.")
      return None
    }
    opened.show()
    IJ.log(opened.getTitle + " is being processed.")
    val cal = opened.getCalibration
    val calibration = Calibration.Sample(
      image = image,
      unit = Option(cal.getUnit).getOrElse(""),
      pixelWidth = cal.pixelWidth,
      pixelHeight = cal.pixelHeight
    )
    logCalibration(opened.getTitle, calibration)

    preprocessToMask(opened)
    val mask = IJ.getImage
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
      ImageJSupport.imagesCreatedSince(beforeDup).lastOption match {
        case None =>
          IJ.log(s"$image ROI $roiIndex skipped: Duplicate did not create an image.")
        case Some(duplicate) =>
          duplicate.setTitle(s"Mask-$roiIndex")
          duplicates += duplicate

          val table = ResultsTable.getResultsTable
          val firstRow = table.size()
          val beforeParticles = ImageJSupport.openImageIds()
          IJ.run(duplicate, "Analyze Particles...", ParticleOptions)
          labelNewRows(table, firstRow, config, image, roiIndex, roiName, calibration)
          table.show("Results")

          val created = ImageJSupport.imagesCreatedSince(beforeParticles)
          created.lastOption match {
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

    val resultsCsv = new File(config.inputDir, s"${config.condition}-Results.csv")
    IJ.saveAs("Results", resultsCsv.getAbsolutePath)

    duplicates.result().foreach(ImageJSupport.closeImage)
    countMasks.result().foreach { case (roiIndex, countMask) =>
      val beforeRgb = ImageJSupport.openImageIds()
      IJ.run(countMask, "3-3-2 RGB", "")
      val toSave = ImageJSupport.imagesCreatedSince(beforeRgb).lastOption.getOrElse(countMask)
      val out = new File(new File(config.inputDir, "Count Masks"), s"$image-CountMask-$roiIndex")
      ImageJSupport.saveTiff(toSave, out.getAbsolutePath)
      ImageJSupport.closeImage(toSave)
      if (toSave.getID != countMask.getID) ImageJSupport.closeImage(countMask)
    }

    rm.reset()
    ImageJSupport.closeAllImages()
    Some(calibration)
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

  private def writeSummaries(config: BatchConfig, calibrations: Seq[Calibration.Sample]): Unit = {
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

    writePerCellCsv(config, MorphologyMetrics.summarizeByCell(labeled), measured, mixed)

    val withFf = new File(config.inputDir, s"${config.condition}-Results with FF.csv")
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
      cells: Seq[MorphologyMetrics.CellSummary],
      measured: Seq[MeasuredRow],
      mixed: Option[String]
  ): Unit = {
    val file = new File(config.inputDir, s"${config.condition}-PerCell.csv")
    val note = mixed.map(msg => "MIXED CALIBRATION: " + msg).getOrElse("")
    val rows = cells.map { cell =>
      val example = measured.find { row =>
        row.labeled.image == cell.image && row.labeled.roi == cell.roi
      }
      Seq(
        config.condition,
        cell.image,
        cell.roi.toString,
        cell.roiName,
        example.map(_.unit).getOrElse(""),
        example.map(row => num(row.pixelWidth)).getOrElse(""),
        example.map(row => num(row.pixelHeight)).getOrElse(""),
        cell.summary.nParticles.toString,
        num(cell.summary.meanArea),
        num(cell.summary.area2),
        num(cell.summary.areaWeightedFormFactor),
        num(cell.summary.meanFormFactor),
        num(cell.summary.meanAspectRatio),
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

  private def writeSummaryCsv(
      config: BatchConfig,
      summary: MorphologyMetrics.Summary,
      mixed: Option[String]
  ): Unit = {
    val file = new File(config.inputDir, s"${config.condition}-Summary.csv")
    val note = mixed match {
      case Some(msg) =>
        "pooled across mitochondria; not the unit of analysis. Use PerCell.csv, then aggregate per animal. MIXED CALIBRATION: " + msg
      case None =>
        "pooled across mitochondria; not the unit of analysis. Use PerCell.csv, then aggregate per animal."
    }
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
          note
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
