package temmitomacro

import ij.IJ
import ij.ImagePlus
import ij.gui.{Overlay, PolygonRoi, Roi}
import ij.measure.ResultsTable
import java.io.File
import java.util.Locale

/** Batch and Fiji entry points for [[Lamellar]]. The batch output has the same columns as
  * pdl/bin/classify-lamellar.pl. A call says which
  * bodies have to be read by eye. It is not a count and not a measurement.
  */
object LamellarRun {
  private val FeatureNames = Seq(
    "found", "traced", "edge", "area_px", "diam_um", "aspect", "u_mean", "speckle", "turns"
  )

  private def num(v: Double): String =
    if (v == v.toLong) v.toLong.toString else "%.5f".formatLocal(Locale.ROOT, v)

  private def values(f: Lamellar.Features): Seq[Double] = Seq(
    f.found, if (f.traced) 1 else 0, if (f.edge) 1 else 0, f.areaPx, f.diamUm, f.aspect, f.uMean, f.speckle, f.turns
  )

  private def plane(imp: ImagePlus, height: Int): Lamellar.Plane = {
    val ip = imp.getProcessor
    val w = ip.getWidth
    new Lamellar.Plane(w, height, Array.tabulate(w * height)(i => ip.getf(i).toDouble))
  }

  private def open(file: File): ImagePlus =
    Option(IJ.openImage(file.getAbsolutePath)).getOrElse(throw new IllegalArgumentException(s"cannot read $file"))

  final case class Row(file: String, id: String, x: String, y: String, diam: String) {
    def candidate: Lamellar.Candidate = Lamellar.Candidate(id, x.toDouble, y.toDouble, diam.toDouble)
    def neighbour(p: Lamellar.Profile): Lamellar.Neighbour =
      Lamellar.Neighbour(x.toDouble, y.toDouble, math.max(16.0, diam.toDouble * p("px_per_um") / 2))
  }

  private def readRows(file: File): Seq[Row] = {
    val (head, rows) = Csv.read(file)
    val at = Seq("file", "cand_id", "x", "y", "diam_um").map { name =>
      val i = head.indexOf(name)
      if (i < 0) throw new IllegalArgumentException(s"$file has no column $name")
      i
    }
    rows.map(r => Row(r(at(0)), r(at(1)), r(at(2)), r(at(3)), r(at(4))))
  }

  def runBatch(args: Array[String]): Boolean = {
    val o = BatchConfig.parseArgs(args)
    val missing = Seq("images", "candidates", "out", "profile").filterNot(o.contains)
    if (missing.nonEmpty) {
      Console.err.println(s"lamellar needs ${missing.map("--" + _).mkString(" ")}")
      return false
    }
    val p = Lamellar.loadProfile(new File(o("profile")))
    val bar = o.get("bar").map(_.toInt).getOrElse(144)
    val rows = readRows(new File(o("candidates")))
    val separate = o.get("neighbours").map(f => readRows(new File(f)))
    val images = new File(o("images"))
    val places = images +: Option(images.listFiles()).getOrElse(Array.empty[File]).filter(_.isDirectory).toSeq
    val out = rows.groupBy(_.file).toSeq.sortBy(_._1).flatMap { case (name, cands) =>
      val stem = name.replaceFirst("(?i)\\.tiff?$", "")
      val wanted = o.get("only").forall(t => stem == t || stem.endsWith(" " + t) || stem.endsWith("_" + t))
      if (!wanted) Seq.empty
      else {
        val file = places.map(new File(_, name)).find(_.isFile)
          .getOrElse(throw new IllegalArgumentException(s"no image $name under $images"))
        val imp = open(file)
        val im = plane(imp, imp.getHeight - bar)
        imp.close()
        val cell = o.get("cellmasks").map { dir =>
          val m = open(new File(dir, s"$stem-cellmask.tif"))
          if (m.getWidth != im.w || m.getHeight != im.h)
            throw new IllegalArgumentException(s"cell mask of $stem is not the size of the cropped frame")
          val inCell = plane(m, im.h).data.map(_ > 127)
          m.close()
          inCell
        }
        val ctx = Lamellar.context(im, cell, p)
        val all = separate.getOrElse(cands.toSeq).filter(_.file == name)
        val done = cands.map { c =>
          val nbs = all.filter(n => separate.isDefined || n.id != c.id).map(_.neighbour(p))
          val f = Lamellar.features(ctx, c.candidate, nbs, p)
          Seq(c.file, c.id, c.x, c.y, c.diam) ++ values(f).map(num) :+ Lamellar.classify(f, p)
        }
        Console.err.println(s"$stem: ${cands.length} candidates")
        done
      }
    }
    Csv.write(new File(o("out")), Seq("file", "cand_id", "x", "y", "det_diam_um") ++ FeatureNames :+ "class", out)
    true
  }

  /** Fiji: classify each body marked by the selection, or by the ROI Manager when nothing is selected.
    * A drawn shape gives centre and size; a point takes the size asked for in the dialog.
    */
  def runOnImage(imp: ImagePlus, rois: Seq[Roi], pointDiamUm: Double, bar: Int, p: Lamellar.Profile): ResultsTable = {
    val cal = imp.getCalibration
    val unit = Option(cal.getUnit).getOrElse("")
    val microns = Set("um", "\u00b5m", "\u03bcm", "micron", "microns").contains(unit)
    if (microns && math.abs(1 / cal.pixelWidth / p("px_per_um") - 1) > 0.01)
      throw new IllegalArgumentException(
        f"image is ${1 / cal.pixelWidth}%.2f px/um; the profile is for ${p("px_per_um")}%.2f px/um"
      )
    val im = plane(imp, imp.getHeight - bar)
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
        Seq(Lamellar.Candidate(name, b.getCenterX, b.getCenterY, diam))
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
