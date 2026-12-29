package temmitomacro

import ij.ImagePlus
import ij.gui.{Overlay, PolygonRoi, Roi}
import ij.measure.ResultsTable
import java.io.File

/** Batch and Fiji entry points for [[Mito]]. The batch output has the same columns as pdl/bin/measure-mito.pl. */
object MitoRun {
  private val FeatureNames = Seq(
    "vertices", "area_um2", "perim_um", "major_um", "minor_um", "aspect", "form_factor", "feret_um", "edge", "u_mean",
    "contrast", "rim", "speckle", "fold_um", "fold_density", "fold_align"
  )

  private def values(f: Mito.Features): Seq[Double] = Seq(
    f.shape.vertices, f.shape.areaUm2, f.shape.perimUm, f.shape.majorUm, f.shape.minorUm, f.shape.aspect,
    f.shape.formFactor, f.shape.feretUm, if (f.edge) 1 else 0, f.uMean, f.contrast, f.rim, f.speckle, f.foldUm,
    f.foldDensity, f.foldAlign
  )

  private final case class Body(file: String, condition: String, id: String, contour: Either[Lamellar.Candidate, IndexedSeq[Mito.Pt]])

  private def columns(file: File, names: String*): (Seq[Seq[String]], Map[String, Int]) = {
    val (head, rows) = Frames.table(file)
    names.filterNot(head.contains).foreach(n => throw new IllegalArgumentException(s"$file has no column $n"))
    (rows, head.zipWithIndex.toMap)
  }

  private def readContours(file: File): Seq[Body] = {
    val (rows, at) = columns(file, "file", "body", "x", "y")
    def key(r: Seq[String]): (String, String) = (Frames.cell(r, at("file")), Frames.cell(r, at("body")))
    val order = rows.map(key).distinct
    val byBody = rows.groupBy(key)
    order.map { case key @ (name, id) =>
      val v = byBody(key)
      // every vertex has to hold numbers, by the same test as the Perl program
      def at2(r: Seq[String], column: String): Double =
        Lamellar.number(Frames.cell(r, at(column)), s"$file, body $id of $name: $column")
      Body(name, at.get("condition").fold("")(Frames.cell(v.head, _)), id, Right(v.map(r => Mito.Pt(at2(r, "x"), at2(r, "y"))).toIndexedSeq))
    }
  }

  private def readCandidates(file: File): Seq[Body] = {
    val (rows, at) = columns(file, "file", "cand_id", "x", "y", "diam_um")
    rows.map { r =>
      val (name, id) = (Frames.cell(r, at("file")), Frames.cell(r, at("cand_id")))
      def at2(column: String): Double = Lamellar.number(Frames.cell(r, at(column)), s"$file, body $id of $name: $column")
      val c = Lamellar.Candidate(id, at2("x"), at2("y"), at2("diam_um"))
      Body(name, at.get("condition").fold("")(Frames.cell(r, _)), c.id, Left(c))
    }
  }

  private def neighbour(c: Lamellar.Candidate, p: Lamellar.Profile): Lamellar.Neighbour =
    Lamellar.Neighbour(c.x, c.y, math.max(16.0, c.diamUm * p("px_per_um") / 2))

  private val Options = Seq("images", "contours", "candidates", "out", "profile", "cellmasks", "only", "bar")

  /** What is wrong with the input goes to the error stream as one line, as the Perl program prints it. */
  def runBatch(args: Array[String]): Boolean =
    try batch(args)
    catch {
      case e: IllegalArgumentException if !e.isInstanceOf[NumberFormatException] =>
        Console.err.println(e.getMessage)
        false
    }

  private[temmitomacro] def batch(args: Array[String]): Boolean = {
    val o = Frames.options(args, "mito-contours", Options)
    val missing = Seq("images", "out", "profile").filterNot(o.contains)
    if (missing.nonEmpty || o.contains("contours") == o.contains("candidates"))
      throw new IllegalArgumentException(
        "mito-contours needs --images --out --profile and one of --contours and --candidates"
      )
    val p = Mito.loadProfile(new File(o("profile")))
    val bar = Frames.bar(o)
    val bodies = o.get("contours").map(f => readContours(new File(f))).getOrElse(readCandidates(new File(o("candidates"))))
    val rows = bodies.groupBy(_.file).toSeq.sortBy(_._1).filter(b => Frames.wanted(b._1, o.get("only"))).flatMap {
      case (name, here) =>
        val ctx = Frames.context(name, new File(o("images")), o.get("cellmasks"), bar, p)
        val cands = here.flatMap(_.contour.left.toOption)
        val done = here.map { b =>
          val f =
            try b.contour.fold(
              c => Mito.outlineContour(ctx, c, cands.filter(_.id != c.id).map(neighbour(_, p)), p), Some(_)
            ).map(Mito.features(ctx, _, p))
            catch {
              case e: IllegalArgumentException =>
                throw new IllegalArgumentException(s"${Frames.stem(name)} ${b.id}: ${e.getMessage}")
            }
          Seq(b.file, b.condition, b.id) ++ f.fold(FeatureNames.map(_ => "0"))(values(_).map(Frames.num)) :+ Mito.classify(f, p)
        }
        Console.err.println(s"${Frames.stem(name)}: ${here.length} bodies")
        done
    }
    Csv.write(new File(o("out")), Seq("file", "condition", "body") ++ FeatureNames :+ "class", rows)
    true
  }

  /** Fiji: measure each body outlined by the selection, or by the ROI Manager when nothing is selected. The outline is
    * taken as drawn; points and lines have none and are refused.
    */
  def runOnImage(imp: ImagePlus, rois: Seq[Roi], bar: Int, p: Lamellar.Profile): ResultsTable = {
    Frames.checkScale(imp, p)
    rois.find(!_.isArea).foreach { r =>
      throw new IllegalArgumentException(s"${Option(r.getName).getOrElse("a selection")} is not an outline: draw round the body")
    }
    val ctx = Lamellar.context(Frames.plane(imp, Frames.rows(imp.getHeight, bar, imp.getTitle)), None, p)
    val table = new ResultsTable()
    val overlay = new Overlay()
    rois.zipWithIndex.foreach { case (roi, i) =>
      val name = Option(roi.getName).getOrElse((i + 1).toString)
      val drawn = roi.getFloatPolygon
      // an ImageJ outline runs along pixel corners; a contour here runs through pixel centres
      val contour = (0 until drawn.npoints).map(k => Mito.Pt(drawn.xpoints(k) - 0.5, drawn.ypoints(k) - 0.5))
      val f =
        try Mito.features(ctx, contour, p)
        catch { case e: IllegalArgumentException => throw new IllegalArgumentException(s"$name: ${e.getMessage}") }
      val label = Mito.classify(Some(f), p)
      table.incrementCounter()
      table.addValue("Image", imp.getTitle)
      table.addValue("Body", name)
      FeatureNames.zip(values(f)).foreach { case (k, v) => table.addValue(k, v) }
      table.addValue("class", label)
      val shown = new PolygonRoi(drawn.xpoints, drawn.ypoints, drawn.npoints, Roi.POLYGON)
      shown.setName(s"$name $label")
      overlay.add(shown)
    }
    overlay.drawLabels(true)
    overlay.drawNames(true)
    imp.setOverlay(overlay)
    table
  }
}
