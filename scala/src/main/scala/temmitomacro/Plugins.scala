package temmitomacro

import ij.plugin.PlugIn

class ROIBatchGenPlugin extends PlugIn {
  override def run(arg: String): Unit = {
    val args =
      if (arg == null || arg.trim.isEmpty) Array.empty[String]
      else arg.trim.split("\\s+")
    ROIBatchGen.run(args)
  }
}

class EMMitoMorphPlugin extends PlugIn {
  override def run(arg: String): Unit = {
    val args =
      if (arg == null || arg.trim.isEmpty) Array.empty[String]
      else arg.trim.split("\\s+")
    EMMitoMorph.run(args)
  }
}

object Main {
  def main(args: Array[String]): Unit = {
    if (args.isEmpty) {
      printUsage()
      sys.exit(1)
    }
    args(0) match {
      case "roi" | "ROIBatchGen" =>
        ROIBatchGen.run(args.drop(1))
      case "mito" | "EMMitoMorph" =>
        EMMitoMorph.run(args.drop(1))
      case "train-empiar" =>
        EmpiarTrain.main(args.drop(1))
      case other =>
        Console.err.println(s"Unknown tool: $other")
        printUsage()
        sys.exit(1)
    }
    // ImageJ starts non-daemon threads; exit so headless Fiji/CLI runs finish.
    sys.exit(0)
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
