package temmitomacro

import java.nio.file.Files

class MaskScoreSuite extends munit.FunSuite {
  test("identical masks have dice 1 and empty masks have dice 1") {
    val mask = Array[Byte](0, 255.toByte, 0, 255.toByte)
    assertEqualsDouble(MaskScore.dice(mask, mask.clone()), 1.0, 1e-12)
    assertEqualsDouble(MaskScore.dice(Array[Byte](0, 0), Array[Byte](0, 0)), 1.0, 1e-12)
  }

  test("no overlap has dice 0") {
    assertEqualsDouble(
      MaskScore.dice(Array[Byte](255.toByte, 0), Array[Byte](0, 255.toByte)),
      0.0,
      1e-12
    )
  }

  test("min area drops a single pixel and keeps a 2x2 block") {
    val width = 4
    val height = 2
    val mask = Array.fill[Byte](width * height)(0)
    // 2x2 at the left. Isolated pixel at x=3, not 8-connected to the block.
    mask(0) = 255.toByte
    mask(1) = 255.toByte
    mask(width) = 255.toByte
    mask(width + 1) = 255.toByte
    mask(3) = 255.toByte
    MaskScore.keepMinArea(mask, width, height, 4)
    assertEquals(mask(3), 0.toByte)
    assertEquals(mask(0) & 0xff, 255)
    assertEquals(mask(width + 1) & 0xff, 255)
  }

  test("macro particle options stay the ImageJ macro string") {
    assertEquals(
      MitoSegment.particleOptions(MitoSegment.Macro),
      "size=600-Infinity pixel show=[Count Masks] display exclude"
    )
  }

  test("profile file round-trips and pancreas rows are detected") {
    val dir = Files.createTempDirectory("mito-profile-").toFile
    val file = new java.io.File(dir, "profile.txt")
    val params = MitoSegment.Macro.copy(rollingBall = 30, morphology = false, minAreaPx = 0)
    MitoSegment.save(file, params)
    assertEquals(MitoSegment.load(file), params)
    assert(EmpiarTrain.pancreas(Seq("Guinea pig pancreas mitochondria")))
    assert(EmpiarTrain.pancreas(Seq("Panc1 cells")))
    assert(!EmpiarTrain.pancreas(Seq("Mouse heart")))
  }
}
