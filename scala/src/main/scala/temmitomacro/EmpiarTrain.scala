package temmitomacro

import ij.IJ
import ij.ImagePlus
import ij.`macro`.Interpreter
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/** Fit an optional mask profile on the TEM half of EMPIAR-10982.
  *
  * Pancreas images are held out. The macro profile is always scored and is
  * not replaced. The written profile is opt-in via `--profile`.
  *
  * The labels are whole-field instance masks, so the size filter here does
  * not use Analyze Particles `exclude` (that option is for a cell ROI).
  */
object EmpiarTrain {
  final case class Score(uid: String, dice: Double, predPx: Long, gtPx: Long)

  def main(args: Array[String]): Unit = {
    if (args.length < 1) {
      Console.err.println("Usage: EmpiarTrain DATA_DIR [OUT_DIR]")
      sys.exit(1)
    }
    val data = new File(args(0))
    val out = if (args.length > 1) new File(args(1)) else new File("trained")
    run(data, out)
    sys.exit(0)
  }

  def run(data: File, out: File): MitoSegment.Params = {
    ImageJSupport.ensureImageJ()
    val meta = new File(data, "tem_benchmark_metadata.csv")
    val imageDir = new File(new File(data, "tem_benchmark"), "images")
    val maskDir = new File(new File(data, "tem_benchmark"), "masks")
    if (!meta.isFile || !imageDir.isDirectory || !maskDir.isDirectory) {
      throw new IllegalArgumentException(
        s"Expected $meta, $imageDir, and $maskDir from EMPIAR-10982."
      )
    }
    val pairs = paired(meta, imageDir, maskDir)
    val (holdout, train) = pairs.partition(pair => pancreas(pair.fields))
    if (train.isEmpty || holdout.isEmpty) {
      throw new IllegalArgumentException(
        s"Need both train and pancreas holdout images, got train=${train.size} holdout=${holdout.size}."
      )
    }
    println(s"EMPIAR-10982 TEM: train=${train.size} pancreas-holdout=${holdout.size}")

    val origBlack = ImageJSupport.blackBackground
    val origBatch = Interpreter.isBatchMode
    val openedAtStart = ImageJSupport.currentImageIds
    Interpreter.batchMode = true
    try {
      val macroTrain = scoreSet("macro-train", train, MitoSegment.Macro)
      val macroHold = scoreSet("macro-pancreas", holdout, MitoSegment.Macro)
      val ranked = grid.iterator.zipWithIndex.map { case (params, index) =>
        val scores = scoreSet(s"grid-$index", train, params)
        val mean = meanDice(scores)
        println(f"grid $index%2d train Dice=$mean%.4f $params")
        (params, mean)
      }.toSeq
      val finite = ranked.filter { case (_, mean) => !mean.isNaN }
      if (finite.isEmpty) throw new IllegalStateException("Every training configuration failed.")
      val best = finite.maxBy { case (params, mean) =>
        (mean, -distanceFromMacro(params))
      }
      val bestTrain = scoreSet("fitted-train", train, best._1)
      val hold = scoreSet("fitted-pancreas", holdout, best._1)
      out.mkdirs()
      writeScores(
        new File(out, "empiar10982-tem-scores.tsv"),
        macroTrain ++ macroHold ++ bestTrain ++ hold
      )
      MitoSegment.save(new File(out, "empiar10982-tem.profile"), best._1)
      val summary =
        s"""EMPIAR-10982 TEM benchmark (Conrad and Narayan).
           |Train images exclude pancreas. Holdout is the pancreas rows in tem_benchmark_metadata.csv.
           |Dice is the whole-field mask against label pixels > 0.
           |Macro profile train Dice=${fmt(meanDice(macroTrain))} pancreas Dice=${fmt(meanDice(macroHold))}
           |Fitted profile train Dice=${fmt(best._2)} pancreas Dice=${fmt(meanDice(hold))}
           |Fitted ${best._1}
           |The fitted profile is opt-in: --profile ${new File(out, "empiar10982-tem.profile").getPath}
           |It is not a substitute for the beta-cell macro. Form factor changes when it is used.
           |""".stripMargin
      Files.write(
        new File(out, "empiar10982-tem-summary.txt").toPath,
        summary.getBytes(StandardCharsets.UTF_8)
      )
      println(summary)
      best._1
    } finally {
      ImageJSupport.blackBackground = origBlack
      Interpreter.batchMode = origBatch
      ImageJSupport.closeImages(ImageJSupport.currentImageIds.diff(openedAtStart))
    }
  }

  final case class Pair(uid: String, image: File, mask: File, fields: Seq[String])

  def pancreas(fields: Seq[String]): Boolean =
    fields.exists { field =>
      val text = field.toLowerCase
      text.contains("pancreas") || text.contains("panc1")
    }

  def paired(meta: File, imageDir: File, maskDir: File): Seq[Pair] = {
    val (header, rows) = Csv.read(meta)
    val uidCol = header.indexOf("Sample UID")
    if (uidCol < 0) throw new IllegalArgumentException(s"No Sample UID column in ${header.mkString(",")}")
    rows.flatMap { fields =>
      val uid = fields(uidCol)
      val image = new File(imageDir, uid + ".tiff")
      val mask = new File(maskDir, uid + ".tiff")
      if (image.isFile && mask.isFile) Some(Pair(uid, image, mask, fields))
      else {
        println(s"skip $uid: missing image or mask")
        None
      }
    }
  }

  val grid: Seq[MitoSegment.Params] = {
    val balls = Seq(30, 60, 120)
    val morph = Seq(false, true)
    val mins = Seq(0, 150)
    for {
      ball <- balls
      morphology <- morph
      minArea <- mins
    } yield MitoSegment.Macro.copy(rollingBall = ball, morphology = morphology, minAreaPx = minArea)
  }

  def scoreSet(split: String, pairs: Seq[Pair], params: MitoSegment.Params): Seq[(String, Score)] =
    pairs.zipWithIndex.map { case (pair, index) =>
      if (index % 20 == 0) println(s"$split ${index + 1}/${pairs.size}")
      (split, scoreOne(pair, params))
    }

  def scoreOne(pair: Pair, params: MitoSegment.Params): Score = {
    val image = IJ.openImage(pair.image.getAbsolutePath)
    val mask = IJ.openImage(pair.mask.getAbsolutePath)
    if (image == null || mask == null) {
      ImageJSupport.closeImage(image)
      ImageJSupport.closeImage(mask)
      return Score(pair.uid, Double.NaN, 0, 0)
    }
    try {
      if (image.getWidth != mask.getWidth || image.getHeight != mask.getHeight) {
        Score(pair.uid, Double.NaN, 0, 0)
      } else {
        if (image.getBitDepth != 8) IJ.run(image, "8-bit", "")
        MitoSegment.preprocess(image, params)
        if (params.minAreaPx > 1) MitoSegment.keepLarge(image.getProcessor, params.minAreaPx)
        val pred = MitoSegment.bytesOf(image.getProcessor)
        val gt = MitoSegment.bytesOf(mask.getProcessor)
        Score(pair.uid, MaskScore.dice(pred, gt), MaskScore.foregroundCount(pred), MaskScore.foregroundCount(gt))
      }
    } catch {
      case err: RuntimeException =>
        println(s"${pair.uid} failed: ${err.getMessage}")
        Score(pair.uid, Double.NaN, 0, 0)
    } finally {
      ImageJSupport.closeImage(image)
      ImageJSupport.closeImage(mask)
    }
  }

  def meanDice(scores: Seq[(String, Score)]): Double = {
    val finite = scores.map(_._2.dice).filterNot(_.isNaN)
    if (finite.isEmpty) Double.NaN else finite.sum / finite.size
  }

  def distanceFromMacro(params: MitoSegment.Params): Int = {
    var d = math.abs(params.rollingBall - MitoSegment.Macro.rollingBall)
    if (params.morphology != MitoSegment.Macro.morphology) d += 1000
    d += math.abs(params.minAreaPx - MitoSegment.Macro.minAreaPx) / 10
    d
  }

  def writeScores(file: File, rows: Seq[(String, Score)]): Unit = {
    val lines = new StringBuilder("split\tuid\tdice\tpredPx\tgtPx\n")
    rows.foreach { case (split, score) =>
      lines.append(s"$split\t${score.uid}\t${score.dice}\t${score.predPx}\t${score.gtPx}\n")
    }
    Files.write(file.toPath, lines.result().getBytes(StandardCharsets.UTF_8))
  }

  private def fmt(value: Double): String =
    if (value.isNaN) "nan" else f"$value%.4f"
}
