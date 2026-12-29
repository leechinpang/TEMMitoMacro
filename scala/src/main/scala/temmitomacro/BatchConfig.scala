package temmitomacro

import ij.gui.GenericDialog
import java.awt.GraphicsEnvironment
import java.io.File

final case class BatchConfig(
    inputDir: File,
    condition: String,
    suffix: String,
    guiAvailable: Boolean,
    fromCli: Boolean,
    segment: Option[MitoSegment.Params]
) {
  def inputPath: String = {
    val path = inputDir.getAbsolutePath
    if (path.endsWith(File.separator)) path else path + File.separator
  }

  /** Condition labels become file names; keep them inside the input folder. */
  def safeCondition: String = {
    val cleaned = condition.replaceAll("[\\\\/]+", "_").trim
    if (cleaned.isEmpty) "condition" else cleaned
  }
}

object BatchConfig {
  def parseArgs(args: Array[String]): Map[String, String] = {
    val parsed = Map.newBuilder[String, String]
    // Fiji plugins receive one argument string; the CLI already splits argv.
    val tokens = if (args.length == 1) splitKeepingQuotes(args(0)) else args.toSeq
    var i = 0
    while (i < tokens.length) {
      val token = tokens(i)
      if (token.startsWith("--") && token.contains("=")) {
        // --key=value, as the Perl programs also take it; the value itself comes as its own word when it holds an =
        val eq = token.indexOf('=')
        parsed += token.substring(2, eq) -> unquote(token.substring(eq + 1))
        i += 1
      } else if (token.startsWith("--") && i + 1 < tokens.length && !tokens(i + 1).startsWith("--")) {
        parsed += token.drop(2) -> unquote(tokens(i + 1))
        i += 2
      } else if (token.startsWith("--")) {
        parsed += token.drop(2) -> "true"
        i += 1
      } else if (token.contains("=")) {
        val eq = token.indexOf('=')
        parsed += token.substring(0, eq).stripPrefix("--") -> unquote(token.substring(eq + 1))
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
    val fromCli = parsed.contains("input") || parsed.contains("condition") || parsed.contains("suffix")
    val guiAvailable = !GraphicsEnvironment.isHeadless

    val inputDir = parsed.get("input") match {
      case Some(path) => new File(path)
      case None if guiAvailable && !fromCli =>
        val chosen = ij.IJ.getDirectory(dialogTitle)
        if (chosen == null) return None
        new File(chosen)
      case None =>
        fail(cli = true, "TEMMitoMacro needs --input DIR")
        return None
    }
    if (!inputDir.isDirectory) {
      fail(fromCli || !guiAvailable, s"Input folder not found: ${inputDir.getAbsolutePath}")
      return None
    }

    val suffix = parsed.get("suffix") match {
      case Some(value) => Some(value)
      case None if guiAvailable && !fromCli =>
        promptString("File type", "File suffix: ", ".tif")
      case None => Some(".tif")
    }

    val condition = parsed.get("condition") match {
      case Some(value) => Some(value)
      case None if askCondition && guiAvailable && !fromCli =>
        promptString(
          "Indicate Condition",
          "Experimental condition in this folder",
          "control or treatment?"
        )
      case None if askCondition =>
        fail(cli = true, "This run needs --condition NAME")
        None
      case None =>
        Some(parsed.getOrElse("condition", "unspecified"))
    }

    val segment = parsed.get("profile") match {
      case None => Some(None)
      case Some(path) =>
        val file = new File(path)
        if (!file.isFile) {
          fail(fromCli || !guiAvailable, s"Profile not found: ${file.getAbsolutePath}")
          None
        } else {
          try Some(Some(MitoSegment.load(file)))
          catch {
            case err: IllegalArgumentException =>
              fail(fromCli || !guiAvailable, err.getMessage)
              None
          }
        }
    }

    for {
      suffixValue <- suffix
      conditionValue <- condition
      segmentValue <- segment
    } yield BatchConfig(inputDir, conditionValue, suffixValue, guiAvailable, fromCli, segmentValue)
  }

  private def promptString(title: String, label: String, default: String): Option[String] = {
    val dialog = new GenericDialog(title)
    dialog.addStringField(label, default, 20)
    dialog.showDialog()
    if (dialog.wasCanceled()) None
    else Some(dialog.getNextString)
  }

  private def fail(cli: Boolean, message: String): Unit = {
    if (cli || GraphicsEnvironment.isHeadless) Console.err.println(message)
    else ij.IJ.error("TEMMitoMacro", message)
  }

  private def unquote(value: String): String = {
    if (value.length >= 2 && ((value.startsWith("\"") && value.endsWith("\"")) || (value.startsWith("'") && value.endsWith("'"))))
      value.substring(1, value.length - 1)
    else value
  }

  private def splitKeepingQuotes(raw: String): Seq[String] = {
    val out = Vector.newBuilder[String]
    val current = new StringBuilder
    var quote: Option[Char] = None
    raw.foreach { ch =>
      quote match {
        case Some(q) if ch == q =>
          quote = None
        case Some(_) =>
          current.append(ch)
        case None if ch == '"' || ch == '\'' =>
          quote = Some(ch)
        case None if ch.isWhitespace =>
          if (current.nonEmpty) {
            out += current.toString
            current.clear()
          }
        case None =>
          current.append(ch)
      }
    }
    if (current.nonEmpty) out += current.toString
    out.result()
  }
}
