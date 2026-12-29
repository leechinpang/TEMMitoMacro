package temmitomacro

class BatchConfigSuite extends munit.FunSuite {
  test("CLI argv keeps a path that contains spaces") {
    val parsed = BatchConfig.parseArgs(Array("--input", "/data/TEM run", "--condition", "control"))
    assertEquals(parsed.get("input"), Some("/data/TEM run"))
    assertEquals(parsed.get("condition"), Some("control"))
  }

  test("--key=value is the same as --key value") {
    val parsed = BatchConfig.parseArgs(Array("--input=/data/TEM run", "--bar=0", "--condition", "a=b", "--only", "DMSO-29"))
    assertEquals(parsed, Map("input" -> "/data/TEM run", "bar" -> "0", "condition" -> "a=b", "only" -> "DMSO-29"))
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

  test("a profile value that is not an integer fails without throwing") {
    val dir = java.nio.file.Files.createTempDirectory("temmito-profile-").toFile
    dir.deleteOnExit()
    val profile = new java.io.File(dir, "bad.profile")
    java.nio.file.Files.write(
      profile.toPath,
      "rollingBall=abc\nsubtract=100\nbandpassLarge=60\nbandpassSmall=8\nthreshold=MaxEntropy dark\nminAreaPx=600\n"
        .getBytes(java.nio.charset.StandardCharsets.UTF_8)
    )
    val config = BatchConfig.fromArgsOrDialog(
      Array("--input", dir.getAbsolutePath, "--condition", "control", "--profile", profile.getAbsolutePath),
      askCondition = true,
      dialogTitle = "Input directory"
    )
    assertEquals(config, None)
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
