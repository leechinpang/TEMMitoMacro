package temmitomacro

import ij.plugin.PlugIn

class ROIBatchGenPlugin extends PlugIn {
  override def run(arg: String): Unit = {
    ROIBatchGen.run(Main.pluginArgs(arg))
  }
}

class EMMitoMorphPlugin extends PlugIn {
  override def run(arg: String): Unit = {
    EMMitoMorph.run(Main.pluginArgs(arg))
  }
}

object Main {
  def main(args: Array[String]): Unit = {
    if (args.isEmpty) {
      printUsage()
      sys.exit(1)
    }
    val ok =
      try {
        args(0) match {
          case "roi" | "ROIBatchGen" =>
            ROIBatchGen.run(args.drop(1))
          case "mito" | "EMMitoMorph" =>
            EMMitoMorph.run(args.drop(1))
          case "train-empiar" =>
            EmpiarTrain.main(args.drop(1))
            true
          case other =>
            Console.err.println(s"Unknown tool: $other")
            printUsage()
            false
        }
      } catch {
        case e: Throwable =>
          e.printStackTrace()
          false
      }
    // ImageJ starts non-daemon threads; exit so headless Fiji/CLI runs finish.
    sys.exit(if (ok) 0 else 1)
  }

  private[temmitomacro] def pluginArgs(arg: String): Array[String] = {
    if (arg == null || arg.trim.isEmpty) Array.empty[String]
    else Array(arg)
  }

  private def printUsage(): Unit = {
    Console.err.println(
      """Usage:
        |  temmitomacro.Main roi  --input DIR [--suffix .tif] [--condition NAME]
        |  temmitomacro.Main mito --input DIR --condition NAME [--suffix .tif] [--profile FILE]
        |  temmitomacro.Main train-empiar DATA_DIR [OUT_DIR]
        |""".stripMargin
    )
  }
}
