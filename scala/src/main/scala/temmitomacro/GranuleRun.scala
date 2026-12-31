package temmitomacro

import ij.ImagePlus
import ij.gui.{Overlay, PolygonRoi, Roi}
import ij.measure.ResultsTable
import java.io.File

/** Batch and Fiji entry points for [[Granule]]. The batch output has the same columns as
  * pdl/bin/classify-granule.pl. A call says which positions have to be read by eye. It is not a count.
  */
object GranuleRun {
  private final case class Row(file: String, condition: String, id: String, x: String, y: String)

  private def readRows(file: File): Seq[Row] = {
    val (head, rows) = Frames.table(file)
    Seq("file", "cand_id", "x", "y").filterNot(head.contains).foreach(n => throw new IllegalArgumentException(s"$file has no column $n"))
    val at = head.zipWithIndex.toMap
    rows.map { r =>
      def get(n: String): String = at.get(n).fold("")(Frames.cell(r, _))
      val row = Row(get("file"), get("condition"), get("cand_id"), get("x"), get("y"))
      // every row has to hold numbers, by the same test as the Perl program
      Seq("x" -> row.x, "y" -> row.y).foreach { case (n, text) => Lamellar.number(text, s"$file, body ${row.id} of ${row.file}: $n") }
      row
    }
  }

  private val Options = Seq("images", "candidates", "out", "profile", "cellmasks", "only", "bar")

  /** What is wrong with the input goes to the error stream as one line, as the Perl program prints it. */
  def runBatch(args: Array[String]): Boolean =
    try batch(args)
    catch {
      case e: IllegalArgumentException if !e.isInstanceOf[NumberFormatException] =>
        Console.err.println(e.getMessage)
        false
    }

  private[temmitomacro] def batch(args: Array[String]): Boolean = {
    val o = Frames.options(args, "granule", Options)
    val missing = Seq("images", "candidates", "out", "profile").filterNot(o.contains)
    if (missing.nonEmpty) throw new IllegalArgumentException(s"granule needs ${missing.map("--" + _).mkString(" ")}")
    val p = Granule.loadProfile(new File(o("profile")))
    val bar = Frames.bar(o)
    val rows = readRows(new File(o("candidates")))
    val images = new File(o("images"))
    val out = rows.groupBy(_.file).toSeq.sortBy(_._1).filter(g => Frames.wanted(g._1, o.get("only"))).flatMap {
      case (name, cands) =>
        val ctx = Frames.context(name, images, o.get("cellmasks"), bar, (im, cell) => Granule.context(im, cell, p))
        val done = cands.map { c =>
          val f = Granule.features(ctx, c.x.toDouble, c.y.toDouble, p)
          Seq(c.file, c.condition, c.id, c.x, c.y) ++ f.all.map(Frames.num) :+ Granule.classify(f, p)
        }
        Console.err.println(s"${Frames.stem(name)}: ${cands.length} candidates")
        done
    }
    Csv.write(new File(o("out")), Seq("file", "condition", "cand_id", "x", "y") ++ Granule.FeatureNames :+ "class", out)
    true
  }

  /** Fiji: screen each position marked by the selection, or by the ROI Manager when nothing is selected. A drawn
    * shape gives its centre; a point is used as it is.
    */
  def runOnImage(imp: ImagePlus, rois: Seq[Roi], bar: Int, p: Lamellar.Profile): ResultsTable = {
    Frames.checkScale(imp, p)
    val ctx = Granule.context(Frames.plane(imp, Frames.rows(imp.getHeight, bar, imp.getTitle)), None, p)
    val points = rois.zipWithIndex.flatMap { case (roi, i) =>
      val name = Option(roi.getName).getOrElse((i + 1).toString)
      if (roi.getType == Roi.POINT) {
        val pts = roi.getFloatPolygon
        (0 until pts.npoints).map(k =>
          (if (pts.npoints == 1) name else s"$name.${k + 1}", pts.xpoints(k).toDouble, pts.ypoints(k).toDouble))
      } else {
        val b = roi.getFloatBounds
        // a shape is bounded by pixel corners; a candidate is in pixel centres, half a pixel less
        Seq((name, b.getCenterX - 0.5, b.getCenterY - 0.5))
      }
    }
    val table = new ResultsTable()
    val overlay = new Overlay()
    points.foreach { case (id, x, y) =>
      val f = Granule.features(ctx, x, y, p)
      val label = Granule.classify(f, p)
      table.incrementCounter()
      table.addValue("Image", imp.getTitle)
      table.addValue("Body", id)
      Granule.FeatureNames.zip(f.all).foreach { case (k, v) => table.addValue(k, v) }
      table.addValue("class", label)
      val shown = if (label == "empty?") f.lum else if (label.endsWith("?")) f.rim else None
      shown.foreach { o =>
        val roi = new PolygonRoi(o.contour.map(c => (c.x + 0.5).toFloat).toArray, o.contour.map(c => (c.y + 0.5).toFloat).toArray, Roi.POLYGON)
        roi.setName(s"$id $label")
        overlay.add(roi)
      }
    }
    overlay.drawLabels(true)
    overlay.drawNames(true)
    imp.setOverlay(overlay)
    table
  }
}
