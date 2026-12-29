package temmitomacro

import ij.measure.ResultsTable
import java.io.File
import java.nio.file.Files

class EMMitoMorphIntegrationSuite extends munit.FunSuite {
  test("headless Scala pipeline writes traceable particle rows and summary metrics") {
    val dir = Files.createTempDirectory("temmito-scala-").toFile
    dir.deleteOnExit()
    SyntheticFixtures.writeConditionFolder(dir)

    assert(EMMitoMorph.run(Array("--input", dir.getAbsolutePath, "--condition", "control", "--suffix", ".tif")))

    val results = new File(dir, "control-Results with FF.csv")
    assert(results.isFile, s"missing ${results.getAbsolutePath}")
    val table = ResultsTable.open(results.getAbsolutePath)
    assertEquals(table.size(), 3) // three ellipses, all inside the ROI and above 600 px

    val header = table.getHeadings
    Seq(
      "Condition",
      "Image",
      "ROI",
      "ROIName",
      "Area",
      "Perim.",
      "Major",
      "Minor",
      "FormFactor",
      "AspectRatio",
      "Unit",
      "PixelWidth",
      "PixelHeight"
    ).foreach { column =>
      assert(header.contains(column), s"missing column $column in ${header.mkString(",")}")
    }

    var i = 0
    while (i < table.size()) {
      assertEquals(table.getStringValue("Condition", i), "control")
      assertEquals(table.getStringValue("Image", i), "cell-01")
      assertEqualsDouble(table.getValue("ROI", i), 1.0, 0.0)
      val area = table.getValue("Area", i)
      val perim = table.getValue("Perim.", i)
      val ff = table.getValue("FormFactor", i)
      val ar = table.getValue("AspectRatio", i)
      assert(area >= 600.0, s"particle $i area $area is below the 600 pixel filter")
      // Set Measurements uses decimal=5, so derived columns are rounded in the table.
      assertEqualsDouble(ff, MorphologyMetrics.formFactor(perim, area), 1e-5)
      assertEqualsDouble(ar, table.getValue("Major", i) / table.getValue("Minor", i), 1e-5)
      assertEqualsDouble(table.getValue("PixelWidth", i), 1.0, 0.0)
      assertEqualsDouble(table.getValue("PixelHeight", i), 1.0, 0.0)
      i += 1
    }

    val summary = new File(dir, "control-Summary.csv")
    val (summaryHeader, summaryRows) = Csv.read(summary)
    assertEquals(summaryRows.length, 1)
    assertEquals(summaryRows.head(summaryHeader.indexOf("Condition")), "control")
    assertEquals(summaryRows.head(summaryHeader.indexOf("nParticles")), "3")
    assert(summaryRows.head(summaryHeader.indexOf("Note")).contains("not the unit of analysis"))

    val perCell = new File(dir, "control-PerCell.csv")
    val (cellHeader, cellRows) = Csv.read(perCell)
    assertEquals(cellRows.length, 1)
    assertEquals(cellRows.head(cellHeader.indexOf("Image")), "cell-01")
    assertEquals(cellRows.head(cellHeader.indexOf("ROI")), "1")
    assertEquals(cellRows.head(cellHeader.indexOf("ROIName")), "cell-01")
    assertEquals(cellRows.head(cellHeader.indexOf("nParticles")), "3")
    assertEquals(cellRows.head(cellHeader.indexOf("CalibrationNote")), "")

    val countMask = new File(new File(dir, "Count Masks"), "cell-01-CountMask-1.tif")
    assert(countMask.isFile, s"missing ${countMask.getAbsolutePath}")
  }

  test("the user's Set Measurements choice is there again after a run") {
    val dir = Files.createTempDirectory("temmito-scala-settings-").toFile
    dir.deleteOnExit()
    SyntheticFixtures.writeConditionFolder(dir)
    val (measurements, precision) = (ij.plugin.filter.Analyzer.getMeasurements, ij.plugin.filter.Analyzer.getPrecision)
    try {
      ij.plugin.filter.Analyzer.setMeasurements(ij.measure.Measurements.MEAN)
      ij.plugin.filter.Analyzer.setPrecision(2)
      assert(EMMitoMorph.run(Array("--input", dir.getAbsolutePath, "--condition", "control", "--suffix", ".tif")))
      assertEquals(ij.plugin.filter.Analyzer.getMeasurements, ij.measure.Measurements.MEAN)
      assertEquals(ij.plugin.filter.Analyzer.getPrecision, 2)
    } finally {
      ij.plugin.filter.Analyzer.setMeasurements(measurements)
      ij.plugin.filter.Analyzer.setPrecision(precision)
    }
  }

  test("a re-run with no ROI zip does not keep the previous summary") {
    val dir = Files.createTempDirectory("temmito-scala-stale-").toFile
    dir.deleteOnExit()
    SyntheticFixtures.writeConditionFolder(dir)
    assert(EMMitoMorph.run(Array("--input", dir.getAbsolutePath, "--condition", "control", "--suffix", ".tif")))
    val summary = new File(dir, "control-Summary.csv")
    val (_, firstRows) = Csv.read(summary)
    assertEquals(firstRows.head(1), "3")

    val zip = new File(new File(dir, "ROIs"), "ROIs-cell-01.zip")
    assert(zip.delete())
    assert(EMMitoMorph.run(Array("--input", dir.getAbsolutePath, "--condition", "control", "--suffix", ".tif")))
    val (_, secondRows) = Csv.read(summary)
    assertEquals(secondRows.length, 1)
    assertEquals(secondRows.head(1), "0")
    assert(secondRows.head.last.contains("no particles measured"))
    val table = ResultsTable.open(new File(dir, "control-Results with FF.csv").getAbsolutePath)
    assertEquals(table.size(), 0)
  }

  test("BlackBackground is restored when the run finishes") {
    ImageJSupport.ensureImageJ()
    val original = ImageJSupport.blackBackground
    val dir = Files.createTempDirectory("temmito-scala-bb-").toFile
    dir.deleteOnExit()
    ImageJSupport.blackBackground = true
    try {
      SyntheticFixtures.writeConditionFolder(dir)
      EMMitoMorph.run(Array("--input", dir.getAbsolutePath, "--condition", "control", "--suffix", ".tif"))
      assertEquals(ImageJSupport.blackBackground, true)
    } finally {
      ImageJSupport.blackBackground = original
    }
  }

  test("missing ROI zip skips the image") {
    val dir = Files.createTempDirectory("temmito-scala-skip-").toFile
    dir.deleteOnExit()
    SyntheticFixtures.writeConditionFolder(dir)
    val zip = new File(new File(dir, "ROIs"), "ROIs-cell-01.zip")
    assert(zip.delete())

    assert(EMMitoMorph.run(Array("--input", dir.getAbsolutePath, "--condition", "skip", "--suffix", ".tif")))
    val results = new File(dir, "skip-Results with FF.csv")
    assert(results.isFile, "summary pass still writes the FF results file")
    val table = ResultsTable.open(results.getAbsolutePath)
    assertEquals(table.size(), 0)
  }

  test("count-mask names follow ROI index and unrelated images stay open") {
    val dir = Files.createTempDirectory("temmito-scala-rois-").toFile
    dir.deleteOnExit()
    SyntheticFixtures.writeConditionFolder(dir)

    val rm = ImageJSupport.roiManager()
    rm.reset()
    val empty = new ij.gui.OvalRoi(4, 4, 20, 20)
    empty.setName("empty-roi")
    val cell = new ij.gui.OvalRoi(2, 2, 508, 508)
    cell.setName("cell-01")
    rm.addRoi(empty)
    rm.addRoi(cell)
    rm.runCommand("Save", new File(new File(dir, "ROIs"), "ROIs-cell-01.zip").getAbsolutePath)
    rm.reset()

    val unrelated = new ij.ImagePlus("keep-me", new ij.process.ByteProcessor(8, 8))
    unrelated.show()
    val keepId = unrelated.getID
    try {
      assert(EMMitoMorph.run(Array("--input", dir.getAbsolutePath, "--condition", "control", "--suffix", ".tif")))
      assert(ij.WindowManager.getImage(keepId) != null, "batch run closed an unrelated image")

      val first = new File(new File(dir, "Count Masks"), "cell-01-CountMask-1.tif")
      val second = new File(new File(dir, "Count Masks"), "cell-01-CountMask-2.tif")
      assert(first.isFile, "missing count mask for ROI 1")
      assert(second.isFile, "missing count mask for ROI 2")

      val table = ResultsTable.open(new File(dir, "control-Results with FF.csv").getAbsolutePath)
      assert(table.size() > 0)
      var i = 0
      while (i < table.size()) {
        assertEqualsDouble(table.getValue("ROI", i), 2.0, 0.0)
        assertEquals(table.getStringValue("ROIName", i), "cell-01")
        i += 1
      }

      val (cellHeader, cellRows) = Csv.read(new File(dir, "control-PerCell.csv"))
      assertEquals(cellRows.length, 2)
      assertEquals(cellRows.head(cellHeader.indexOf("ROI")), "1")
      assertEquals(cellRows.head(cellHeader.indexOf("ROIName")), "empty-roi")
      assertEquals(cellRows.head(cellHeader.indexOf("nParticles")), "0")
      assertEquals(cellRows.head(cellHeader.indexOf("Area")), "")
      assertEquals(cellRows(1)(cellHeader.indexOf("ROI")), "2")
      assertEquals(cellRows(1)(cellHeader.indexOf("ROIName")), "cell-01")
      assert(cellRows(1)(cellHeader.indexOf("nParticles")).toInt > 0)
    } finally {
      ImageJSupport.closeImage(unrelated)
    }
  }

  test("restores the BlackBackground preference after a batch run") {
    val dir = Files.createTempDirectory("temmito-scala-bb-").toFile
    dir.deleteOnExit()
    SyntheticFixtures.writeConditionFolder(dir)
    ImageJSupport.ensureImageJ()
    val original = ImageJSupport.blackBackground
    try {
      ImageJSupport.blackBackground = true
      assert(EMMitoMorph.run(Array("--input", dir.getAbsolutePath, "--condition", "control", "--suffix", ".tif")))
      assert(ImageJSupport.blackBackground, "BlackBackground was not restored")
    } finally {
      ImageJSupport.blackBackground = original
    }
  }
}
