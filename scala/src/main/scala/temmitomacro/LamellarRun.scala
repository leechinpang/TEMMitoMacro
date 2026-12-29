package temmitomacro

import ij.ImagePlus
import ij.gui.{Overlay, PolygonRoi, Roi}
import ij.measure.ResultsTable
import java.io.File

/** Batch and Fiji entry points for [[Lamellar]]. The batch output has the same columns as
  * pdl/bin/classify-lamellar.pl. A call says which
  * bodies have to be read by eye. It is not a count and not a measurement.
  */
object LamellarRun {
  private val FeatureNames = Seq(
    "found", "traced", "edge", "area_px", "diam_um", "aspect", "u_mean", "speckle", "turns"
  )

  private def values(f: Lamellar.Features): Seq[Double] = Seq(
    f.found, if (f.traced) 1 else 0, if (f.edge) 1 else 0, f.areaPx, f.diamUm, f.aspect, f.uMean, f.speckle, f.turns
  )

  final case class Row(file: String, id: String, x: String, y: String, diam: String) {
    def candidate: Lamellar.Candidate = Lamellar.Candidate(id, x.toDouble, y.toDouble, diam.toDouble)
    def neighbour(p: Lamellar.Profile): Lamellar.Neighbour =
      Lamellar.Neighbour(x.toDouble, y.toDouble, math.max(16.0, diam.toDouble * p("px_per_um") / 2))
  }

  private def readRows(file: File): Seq[Row] = {
    val (head, rows) = Frames.table(file)
    val at = Seq("file", "cand_id", "x", "y", "diam_um").map { name =>
      val i = head.indexOf(name)
      if (i < 0) throw new IllegalArgumentException(s"$file has no column $name")
      i
    }
    rows.map { r =>
      val row = Row(Frames.cell(r, at(0)), Frames.cell(r, at(1)), Frames.cell(r, at(2)), Frames.cell(r, at(3)), Frames.cell(r, at(4)))
      // every row has to hold numbers, by the same test as the Perl program
      Seq("x" -> row.x, "y" -> row.y, "diam_um" -> row.diam).foreach { case (name, text) =>
        Lamellar.number(text, s"$file, body ${row.id} of ${row.file}: $name")
      }
      row
    }
  }

  private val Options = Seq("images", "candidates", "out", "profile", "cellmasks", "neighbours", "only", "bar")

  /** What is wrong with the input goes to the error stream as one line, as the Perl program prints it. */
  def runBatch(args: Array[String]): Boolean =
    try batch(args)
    catch {
      case e: IllegalArgumentException if !e.isInstanceOf[NumberFormatException] =>
        Console.err.println(e.getMessage)
        false
    }

  private[temmitomacro] def batch(args: Array[String]): Boolean = {
    val o = Frames.options(args, "lamellar", Options)
    val missing = Seq("images", "candidates", "out", "profile").filterNot(o.contains)
    if (missing.nonEmpty) throw new IllegalArgumentException(s"lamellar needs ${missing.map("--" + _).mkString(" ")}")
    val p = Lamellar.loadProfile(new File(o("profile")))
    val bar = Frames.bar(o)
    val rows = readRows(new File(o("candidates")))
    val separate = o.get("neighbours").map(f => readRows(new File(f)))
    val images = new File(o("images"))
    val out = rows.groupBy(_.file).toSeq.sortBy(_._1).flatMap { case (name, cands) =>
      if (!Frames.wanted(name, o.get("only"))) Seq.empty
      else {
        val ctx = Frames.context(name, images, o.get("cellmasks"), bar, p)
        val all = separate.getOrElse(cands.toSeq).filter(_.file == name)
        val done = cands.map { c =>
          val nbs = all.filter(n => separate.isDefined || n.id != c.id).map(_.neighbour(p))
          val f =
            try Lamellar.features(ctx, c.candidate, nbs, p)
            catch {
              case e: IllegalArgumentException =>
                throw new IllegalArgumentException(s"${Frames.stem(name)} ${c.id}: ${e.getMessage}")
            }
          Seq(c.file, c.id, c.x, c.y, c.diam) ++ values(f).map(Frames.num) :+ Lamellar.classify(f, p)
        }
        Console.err.println(s"${Frames.stem(name)}: ${cands.length} candidates")
        done
      }
    }
    Csv.write(new File(o("out")), Seq("file", "cand_id", "x", "y", "det_diam_um") ++ FeatureNames :+ "class", out)
    true
  }

  /** Fiji: classify each body marked by the selection, or by the ROI Manager when nothing is selected.
    * A drawn shape gives centre and size; a point takes the size asked for in the dialog and is used as it is
    * (ImageJ gives a click the number of its pixel unless the view is zoomed in).
    */
  def runOnImage(imp: ImagePlus, rois: Seq[Roi], pointDiamUm: Double, bar: Int, p: Lamellar.Profile): ResultsTable = {
    Frames.checkScale(imp, p)
    val im = Frames.plane(imp, Frames.rows(imp.getHeight, bar, imp.getTitle))
    val ctx = Lamellar.context(im, None, p)
    val cands = rois.zipWithIndex.flatMap { case (roi, i) =>
      val name = Option(roi.getName).getOrElse((i + 1).toString)
      if (roi.getType == Roi.POINT) {
        val pts = roi.getFloatPolygon
        (0 until pts.npoints).map { k =>
          Lamellar.Candidate(if (pts.npoints == 1) name else s"$name.${k + 1}", pts.xpoints(k), pts.ypoints(k), pointDiamUm)
        }
      } else {
        val b = roi.getFloatBounds
        val diam = math.sqrt(b.getWidth * b.getHeight) / p("px_per_um")
        // a shape is bounded by pixel corners; a candidate is in pixel centres, half a pixel less
        Seq(Lamellar.Candidate(name, b.getCenterX - 0.5, b.getCenterY - 0.5, diam))
      }
    }
    val nbs = cands.map(c => c.id -> Lamellar.Neighbour(c.x, c.y, math.max(16.0, c.diamUm * p("px_per_um") / 2)))
    val table = new ResultsTable()
    val overlay = new Overlay()
    cands.foreach { c =>
      val near = nbs.filter(_._1 != c.id).map(_._2)
      val f = Lamellar.features(ctx, c, near, p)
      val label = Lamellar.classify(f, p)
      table.incrementCounter()
      table.addValue("Image", imp.getTitle)
      table.addValue("Body", c.id)
      FeatureNames.zip(values(f)).foreach { case (k, v) => table.addValue(k, v) }
      table.addValue("class", label)
      Lamellar.traceOutline(ctx, c, near, p).foreach { o =>
        val (xs, ys) = o.polygon
        val roi = new PolygonRoi(xs, ys, Roi.POLYGON)
        roi.setName(s"${c.id} $label")
        overlay.add(roi)
      }
    }
    overlay.drawLabels(true)
    overlay.drawNames(true)
    imp.setOverlay(overlay)
    table
  }
}
