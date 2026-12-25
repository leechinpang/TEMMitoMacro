package temmitomacro

class BatchConfigSuite extends munit.FunSuite {
  test("CLI argv keeps a path that contains spaces") {
    val parsed = BatchConfig.parseArgs(Array("--input", "/data/TEM run", "--condition", "control"))
    assertEquals(parsed.get("input"), Some("/data/TEM run"))
    assertEquals(parsed.get("condition"), Some("control"))
  }

  test("plugin argument string accepts quoted paths") {
    val parsed = BatchConfig.parseArgs(Array("""--input "/data/TEM run" --condition treatment --suffix .tif"""))
    assertEquals(parsed.get("input"), Some("/data/TEM run"))
    assertEquals(parsed.get("condition"), Some("treatment"))
    assertEquals(parsed.get("suffix"), Some(".tif"))
  }

  test("condition labels cannot escape the input folder") {
    val config = BatchConfig(
      new java.io.File("/tmp"),
      "../outside",
      ".tif",
      guiAvailable = false,
      fromCli = true,
      segment = None
    )
    assertEquals(config.safeCondition, ".._outside")
  }

  test("CLI run without --condition fails instead of prompting") {
    val dir = java.nio.file.Files.createTempDirectory("temmito-cli-").toFile
    dir.deleteOnExit()
    val started = System.currentTimeMillis()
    val config = BatchConfig.fromArgsOrDialog(
      Array("--input", dir.getAbsolutePath, "--suffix", ".tif"),
      askCondition = true,
      dialogTitle = "Input directory"
    )
    assertEquals(config, None)
    assert(System.currentTimeMillis() - started < 5000, "missing --condition waited on a dialog")
  }
}
