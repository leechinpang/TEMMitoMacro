package temmitomacro

import java.io.File

object WriteFixtures {
  def main(args: Array[String]): Unit = {
    if (args.length != 1) {
      Console.err.println("Usage: WriteFixtures DIR")
      sys.exit(1)
    }
    SyntheticFixtures.writeConditionFolder(new File(args(0)))
    sys.exit(0)
  }
}
