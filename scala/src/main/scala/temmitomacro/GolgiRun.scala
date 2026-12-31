package temmitomacro

import ij.ImagePlus
import ij.gui.{Overlay, PolygonRoi, Roi}
import ij.measure.ResultsTable
import java.io.File
import scala.collection.mutable.ArrayBuffer
import temmitomacro.Mito.Pt

/** Batch and Fiji entry points for [[Golgi]]. The batch output has the same columns as pdl/bin/measure-golgi.pl. */
object GolgiRun {
  private final case class Row(file: String, condition: String, stack: String, line: String, kind: String, at: Pt)

  private def readRows(file: File): Seq[Row] = {
    val (head, rows) = Frames.table(file)
    Seq("file", "stack", "line", "kind", "x", "y").filterNot(head.contains)
      .foreach(n => throw new IllegalArgumentException(s"$file has no column $n"))
    val at = head.zipWithIndex.toMap
    rows.map { r =>
      def get(n: String): String = at.get(n).fold("")(Frames.cell(r, _))
      val where = s"$file, stack ${get("stack")} of ${get("file")}"
      val pt = Pt(Lamellar.number(get("x"), s"$where: x"), Lamellar.number(get("y"), s"$where: y"))
      val kind = get("kind")
      if (!Set("cisterna", "width", "outline").contains(kind))
        throw new IllegalArgumentException(s"$where: kind is not cisterna, width or outline: $kind")
      Row(get("file"), get("condition"), get("stack"), get("line"), kind, pt)
    }
  }

  private def grouped[A, K](rows: Seq[A])(key: A => K): IndexedSeq[(K, IndexedSeq[A])] = {
    val by = rows.groupBy(key)
    rows.map(key).distinct.map(k => k -> by(k).toIndexedSeq).toIndexedSeq
  }

  private def stackOf(rows: Seq[Row]): Golgi.Stack = {
    val lines = grouped(rows.filter(_.kind == "cisterna"))(_.line)
    val widths = grouped(rows.filter(_.kind == "width"))(_.line)
    val known = lines.map(_._1).toSet
    widths.find(w => !known(w._1)).foreach(w => throw new IllegalArgumentException(s"a width for line ${w._1}, which has no cisterna"))
    val width = widths.map { case (k, v) => k -> v.map(_.at) }.toMap
    if (rows.filter(_.kind == "outline").map(_.line).distinct.length > 1)
      throw new IllegalArgumentException("more than one outline")
    val outline = rows.filter(_.kind == "outline").map(_.at).toIndexedSeq
    Golgi.Stack(lines.map { case (k, v) => Golgi.Line(k, v.map(_.at), width.get(k)) }, Option.when(outline.nonEmpty)(outline))
  }

  private val Options = Seq("images", "traces", "out", "each", "profile", "cellmasks", "only", "bar")

  /** What is wrong with the input goes to the error stream as one line, as the Perl program prints it. */
  def runBatch(args: Array[String]): Boolean =
    try batch(args)
    catch {
      case e: IllegalArgumentException if !e.isInstanceOf[NumberFormatException] =>
        Console.err.println(e.getMessage)
        false
    }

  private[temmitomacro] def batch(args: Array[String]): Boolean = {
    val o = Frames.options(args, "golgi", Options)
    val missing = Seq("images", "traces", "out", "profile").filterNot(o.contains)
    if (missing.nonEmpty) throw new IllegalArgumentException(s"golgi needs ${missing.map("--" + _).mkString(" ")}")
    val p = Golgi.loadProfile(new File(o("profile")))
    val bar = Frames.bar(o.updated("bar", o.getOrElse("bar", "0")))
    val rows = readRows(new File(o("traces")))
    val each = ArrayBuffer.empty[Seq[String]]
    val out = rows.groupBy(_.file).toSeq.sortBy(_._1).filter(g => Frames.wanted(g._1, o.get("only"))).flatMap {
      case (name, here) =>
        val ctx = Frames.context(name, new File(o("images")), o.get("cellmasks"), bar, (im, cell) => Golgi.context(im, cell, p))
        val stacks = grouped(here)(_.stack)
        val done = stacks.map { case (id, v) =>
          val f =
            try Golgi.measure(ctx, stackOf(v), p)
            catch { case e: IllegalArgumentException => throw new IllegalArgumentException(s"${Frames.stem(name)} $id: ${e.getMessage}") }
          val lead = Seq(name, v.head.condition, id)
          f.each.foreach(e => each += (lead :+ e.id) ++ e.all.map(Frames.num))
          (lead ++ f.all.map(Frames.num)) :+ Golgi.classify(f, p)
        }
        Console.err.println(s"${Frames.stem(name)}: ${stacks.length} stacks")
        done
    }
    Csv.write(new File(o("out")), Seq("file", "condition", "stack") ++ Golgi.FeatureNames :+ "class", out)
    o.get("each").foreach(file => Csv.write(new File(file), Seq("file", "condition", "stack", "line") ++ Golgi.EachNames, each.toSeq))
    true
  }

  /** Fiji: measure the lines and outlines in the ROI Manager. A line is a cisterna; a line named `<name>/w` is the
    * width of cisterna `<name>`; an area is an outline. ROIs belong to one stack when they share an ROI group, or
    * the part of their name before ':'. Otherwise all lines make one stack and each outline stands alone.
    * ImageJ gives line coordinates in pixel centres and outline coordinates in pixel corners.
    */
  def runOnImage(imp: ImagePlus, rois: Seq[Roi], bar: Int, p: Lamellar.Profile): ResultsTable = {
    Frames.checkScale(imp, p)
    val rows = rois.zipWithIndex.flatMap { case (roi, i) =>
      val name = Option(roi.getName).getOrElse((i + 1).toString)
      val drawn = roi.getFloatPolygon
      def pts(shift: Double) = (0 until drawn.npoints).map(k => Pt(drawn.xpoints(k) - shift, drawn.ypoints(k) - shift))
      val colon = name.indexOf(':')
      val named = if (roi.getGroup > 0) Some(s"group ${roi.getGroup}") else if (colon > 0) Some(name.take(colon)) else None
      val own = if (colon > 0) name.drop(colon + 1) else name
      if (roi.isLine) {
        val width = own.endsWith("/w")
        val id = if (width) own.dropRight(2) else own
        pts(0).map(Row(imp.getTitle, "", named.getOrElse("1"), id, if (width) "width" else "cisterna", _))
      } else if (roi.isArea) pts(0.5).map(Row(imp.getTitle, "", named.getOrElse(name), own, "outline", _))
      else throw new IllegalArgumentException(s"$name is neither a line nor an outline")
    }
    val names = rois.zipWithIndex.map { case (roi, i) => (roi.getGroup, Option(roi.getName).getOrElse((i + 1).toString)) }
    if (names.distinct.length < names.length) throw new IllegalArgumentException("two ROIs have the same name")
    val ctx = Golgi.context(Frames.plane(imp, Frames.rows(imp.getHeight, bar, imp.getTitle)), None, p)
    val table = new ResultsTable()
    val overlay = new Overlay()
    grouped(rows)(_.stack).foreach { case (id, v) =>
      val (s, f) =
        try { val s = stackOf(v); (s, Golgi.measure(ctx, s, p)) }
        catch { case e: IllegalArgumentException => throw new IllegalArgumentException(s"$id: ${e.getMessage}") }
      val label = Golgi.classify(f, p)
      table.incrementCounter()
      table.addValue("Image", imp.getTitle)
      table.addValue("Stack", id)
      Golgi.FeatureNames.zip(f.all).foreach { case (k, x) => table.addValue(k, x) }
      table.addValue("class", label)
      def show(c: Seq[Pt], kind: Int, shift: Double, name: String): Unit = {
        val roi = new PolygonRoi(c.map(q => (q.x + shift).toFloat).toArray, c.map(q => (q.y + shift).toFloat).toArray, kind)
        roi.setName(name)
        overlay.add(roi)
      }
      s.lines.zipWithIndex.foreach { case (one, k) => show(one.p, Roi.POLYLINE, 0, if (k == 0) s"$id $label" else "") }
      s.outline.foreach(show(_, Roi.POLYGON, 0.5, s"$id $label"))
    }
    overlay.drawLabels(true)
    overlay.drawNames(true)
    imp.setOverlay(overlay)
    table
  }
}
