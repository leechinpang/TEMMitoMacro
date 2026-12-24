package temmitomacro

import ij.gui.GenericDialog
import java.awt.GraphicsEnvironment
import java.io.File

final case class BatchConfig(
    inputDir: File,
    condition: String,
    suffix: String,
    interactive: Boolean,
    segment: Option[MitoSegment.Params]
) {
  def inputPath: String = {
    val path = inputDir.getAbsolutePath
    if (path.endsWith(File.separator)) path else path + File.separator
  }
}

object BatchConfig {
  def parseArgs(args: Array[String]): Map[String, String] = {
    val parsed = Map.newBuilder[String, String]
    var i = 0
    while (i < args.length) {
      val token = args(i)
      if (token.startsWith("--") && i + 1 < args.length && !args(i + 1).startsWith("--")) {
        parsed += token.drop(2) -> args(i + 1)
        i += 2
      } else if (token.startsWith("--")) {
        parsed += token.drop(2) -> "true"
        i += 1
      } else if (token.contains("=")) {
        val eq = token.indexOf('=')
        parsed += token.substring(0, eq).stripPrefix("--") -> token.substring(eq + 1)
        i += 1
      } else {
        i += 1
      }
    }
    parsed.result()
  }

  def fromArgsOrDialog(
      args: Array[String],
      askCondition: Boolean,
      dialogTitle: String
  ): Option[BatchConfig] = {
    val parsed = parseArgs(args)
    val interactive = !GraphicsEnvironment.isHeadless && !parsed.contains("input")
    val inputDir = parsed.get("input") match {
      case Some(path) => new File(path)
      case None =>
        val chosen = ij.IJ.getDirectory(dialogTitle)
        if (chosen == null) return None
        new File(chosen)
    }
    if (!inputDir.isDirectory) {
      ij.IJ.error("TEMMitoMacro", s"Input folder not found: ${inputDir.getAbsolutePath}")
      return None
    }

    val suffix = parsed.get("suffix") match {
      case Some(value) => value
      case None if interactive =>
        promptString("File type", "File suffix: ", ".tif").getOrElse(return None)
      case None => ".tif"
    }

    val condition = parsed.get("condition") match {
      case Some(value) => value
      case None if askCondition && interactive =>
        promptString(
          "Indicate Condition",
          "Experimental condition in this folder",
          "control or treatment?"
        ).getOrElse(return None)
      case None if askCondition =>
        ij.IJ.error("TEMMitoMacro", "Headless runs need --condition")
        return None
      case None =>
        parsed.getOrElse("condition", "unspecified")
    }

    val segment = parsed.get("profile").map { path =>
      val file = new File(path)
      if (!file.isFile) {
        ij.IJ.error("TEMMitoMacro", s"Profile not found: ${file.getAbsolutePath}")
        return None
      }
      try MitoSegment.load(file)
      catch {
        case err: IllegalArgumentException =>
          ij.IJ.error("TEMMitoMacro", err.getMessage)
          return None
      }
    }

    Some(BatchConfig(inputDir, condition, suffix, interactive, segment))
  }

  private def promptString(title: String, label: String, default: String): Option[String] = {
    val dialog = new GenericDialog(title)
    dialog.addStringField(label, default, 20)
    dialog.showDialog()
    if (dialog.wasCanceled()) None
    else Some(dialog.getNextString)
  }
}
