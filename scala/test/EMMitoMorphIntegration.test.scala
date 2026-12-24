package temmitomacro

import ij.measure.ResultsTable
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class EMMitoMorphIntegrationSuite extends munit.FunSuite {
  test("headless Scala pipeline writes traceable particle rows and summary metrics") {
    val dir = Files.createTempDirectory("temmito-scala-").toFile
    dir.deleteOnExit()
    SyntheticFixtures.writeConditionFolder(dir)

    EMMitoMorph.run(Array("--input", dir.getAbsolutePath, "--condition", "control", "--suffix", ".tif"))

    val results = new File(dir, "control-Results with FF.csv")
    assert(results.isFile, s"missing ${results.getAbsolutePath}")
    val table = ResultsTable.open(results.getAbsolutePath)
    assertEquals(table.size(), 3) // three ellipses, all inside the ROI and above 600 px

    val header = table.getHeadings
    Seq("Condition", "Image", "ROI", "ROIName", "Area", "Perim.", "FormFactor").foreach { column =>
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
      assert(area >= 600.0, s"particle $i area $area is below the 600 pixel filter")
      // Set Measurements uses decimal=5, so FormFactor is rounded in the table.
      assertEqualsDouble(ff, MorphologyMetrics.formFactor(perim, area), 1e-5)
      i += 1
    }

    val summary = new File(dir, "control-Summary.csv")
    assert(summary.isFile, "summary CSV should be written")
    val summaryText = new String(Files.readAllBytes(summary.toPath), StandardCharsets.UTF_8)
    assert(summaryText.contains("control"), summaryText)

    val countMask = new File(new File(dir, "Count Masks"), "cell-01-CountMask-1.tif")
    assert(countMask.isFile, s"missing ${countMask.getAbsolutePath}")
  }

  test("missing ROI zip skips the image") {
    val dir = Files.createTempDirectory("temmito-scala-skip-").toFile
    dir.deleteOnExit()
    SyntheticFixtures.writeConditionFolder(dir)
    val zip = new File(new File(dir, "ROIs"), "ROIs-cell-01.zip")
    assert(zip.delete())

    EMMitoMorph.run(Array("--input", dir.getAbsolutePath, "--condition", "skip", "--suffix", ".tif"))
    val results = new File(dir, "skip-Results with FF.csv")
    if (results.isFile) {
      val table = ResultsTable.open(results.getAbsolutePath)
      assertEquals(table.size(), 0)
    }
  }
}
