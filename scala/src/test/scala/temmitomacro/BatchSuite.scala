package temmitomacro

import java.io.File
import java.nio.file.Files

/** The three batch tools, on synthetic frames; the same cases as pdl/t/command_lines.t. Until 2026-12-29 nothing
  * tested them, and they were where the Perl and the Scala version parted: an option the plugin did not know was
  * passed over, the same file name in two folders went to whichever came first, a colour image was read as grey.
  */
class BatchSuite extends munit.FunSuite {
  private val dir = Files.createTempDirectory("batch").toFile
  private val frames = new File(dir, "frames")
  private val out = new File(dir, "out.csv")
  private val Head = "file,cand_id,x,y,diam_um"

  override def beforeAll(): Unit = {
    frames.mkdirs()
    SyntheticBodies.save16(SyntheticBodies.lamellar("onion"), new File(frames, "onion 1.tif"))
    SyntheticBodies.save16(SyntheticBodies.mito(3), new File(frames, "mito 1.tif"))
    SyntheticBodies.save8(SyntheticBodies.eighth(SyntheticBodies.lamellar("onion")), new File(frames, "eight.tif"))
    SyntheticBodies.saveColour(40, 30, new File(frames, "colour.tif"))
  }

  private def table(name: String, lines: String*): String = {
    val f = new File(dir, name)
    Files.writeString(f.toPath, lines.map(_ + "\n").mkString)
    f.getPath
  }

  private def lines: Seq[String] = Files.readString(out.toPath).split("(?<=\n)").toSeq

  private def lam(images: File, more: String*): Array[String] =
    Array("--images", images.getPath, "--bar", "0", "--out", out.getPath, "--profile", "../profiles/lamellar-4000x.profile") ++ more

  private def mito(more: String*): Array[String] =
    Array("--images", frames.getPath, "--bar", "0", "--out", out.getPath, "--profile", "../profiles/mito-4000x.profile") ++ more

  private def body(file: String, id: String, c: Seq[Mito.Pt]): Seq[String] = c.map(p => s"$file,$id,${p.x},${p.y}")

  test("a call on a synthetic body, written as the Perl program writes it") {
    assert(LamellarRun.runBatch(lam(frames, "--candidates", table("names.csv", Head, "onion 1.tif,a-1,100,100,0.327", "onion 1.tif,a-2,150,40,0.1"))))
    val named = lines
    assertEquals(named.head, "file,cand_id,x,y,det_diam_um,found,traced,edge,area_px,diam_um,aspect,u_mean,speckle,turns,class\n")
    assert(named(1).matches("onion 1\\.tif,a-1,100,100,0\\.327,\\d+,1,0,\\d+,.*,L\\?\n"), named(1))
    LamellarRun.batch(lam(frames, "--candidates", table("numbers.csv", Head, "onion 1.tif,1,100,100,0.327", "onion 1.tif,2,150,40,0.1")))
    assertEquals(named.map(_.replaceFirst("^onion 1\\.tif,a-", "onion 1.tif,")), lines)
    // as Excel on Windows saves "CSV UTF-8": a byte-order mark, CR LF, a blank last line
    val excel = new File(dir, "excel.csv")
    Files.writeString(
      excel.toPath,
      "\uFEFF" + Seq(Head, "onion 1.tif,a-1,100,100,0.327", "onion 1.tif,a-2,150,40,0.1", "").map(_ + "\r\n").mkString
    )
    assert(LamellarRun.batch(lam(frames, "--candidates", excel.getPath)))
    assertEquals(lines, named)
  }

  test("input that cannot be right is refused, in words") {
    val one = table("one.csv", Head, "onion 1.tif,1,100,100,0.327")
    def refused(want: String, args: Array[String]): Unit = {
      val e = intercept[IllegalArgumentException](LamellarRun.batch(args))
      assert(e.getMessage.matches(want), e.getMessage)
      assert(!LamellarRun.runBatch(args), "the tool reports failure")
    }
    refused("--bar 200 leaves no row of onion 1\\.tif, which has 200", lam(frames, "--candidates", one, "--bar", "200"))
    refused(".*colour\\.tif is not a grey image", lam(frames, "--candidates", table("colour.csv", Head, "colour.tif,1,20,15,0.3")))
    // the Perl program says "Unknown option: cellmask"
    refused("lamellar does not take --cellmask; it takes .*--cellmasks.*", lam(frames, "--candidates", one, "--cellmask", frames.getPath))
    refused(".*has no column diam_um", lam(frames, "--candidates", table("short.csv", "file,cand_id,x,y", "onion 1.tif,1,100,100")))
    refused(".*body 1 of onion 1\\.tif: x is not a number: abc", lam(frames, "--candidates", table("word.csv", Head, "onion 1.tif,1,abc,100,0.327")))
    refused("eight 1: .*no outline can be traced.*", lam(frames, "--candidates", table("eight.csv", Head, "eight.tif,1,100,100,0.327")))
    refused("--bar is not a whole number: 1\\.5", lam(frames, "--candidates", one, "--bar", "1.5"))
    refused("no table .*nowhere\\.csv", lam(frames, "--candidates", new File(dir, "nowhere.csv").getPath))
    refused("no profile .*nowhere\\.profile", lam(frames, "--candidates", one) ++ Array("--profile", new File(dir, "nowhere.profile").getPath))
  }

  test("a file name in two folders is refused unless the folder itself has it") {
    val two = new File(dir, "two")
    Seq("a", "b").foreach { sub =>
      new File(two, sub).mkdirs()
      Files.copy(new File(frames, "onion 1.tif").toPath, new File(new File(two, sub), "x.tif").toPath)
    }
    val args = lam(two, "--candidates", table("x.csv", Head, "x.tif,1,100,100,0.327"))
    val e = intercept[IllegalArgumentException](LamellarRun.batch(args))
    assert(e.getMessage.matches("x\\.tif is in more than one folder under .*: a, b"), e.getMessage)
    Files.copy(new File(frames, "onion 1.tif").toPath, new File(two, "x.tif").toPath)
    assert(LamellarRun.batch(args), "the folder itself comes first")
  }

  test("mitochondria from contours and from points") {
    assert(MitoRun.runBatch(mito("--contours", table("c.csv", ("file,body,x,y" +: body("mito 1.tif", "m 1", SyntheticBodies.ellipse(150, 150, 90, 45)))*))))
    // pi 90 45 px at 366.72 px/um, less what 40 straight sides cut off; dark from its folds and membrane
    assert(lines(1).matches("mito 1\\.tif,,m 1,40,0\\.09422,.*,dark\n"), lines(1))
    val bow = Seq(Mito.Pt(100, 100), Mito.Pt(150, 150), Mito.Pt(150, 100), Mito.Pt(100, 150))
    val crossed = intercept[IllegalArgumentException](MitoRun.batch(mito("--contours", table("bow.csv", ("file,body,x,y" +: body("mito 1.tif", "bow", bow))*))))
    assertEquals(crossed.getMessage, "mito 1 bow: sides 0 and 2 of the contour cross")
    // a drawn contour needs no tracer, so the grey levels of the file do not matter
    assert(MitoRun.batch(mito("--contours", table("c8.csv", ("file,body,x,y" +: body("eight.tif", "e", SyntheticBodies.ellipse(100, 100, 60, 60)))*))))
    val eight = intercept[IllegalArgumentException](MitoRun.batch(mito("--candidates", table("p8.csv", Head, "eight.tif,1,100,100,0.327"))))
    assert(eight.getMessage.matches("eight 1: .*no outline can be traced.*"), eight.getMessage)
    assert(MitoRun.batch(mito("--candidates", table("p.csv", Head, "mito 1.tif,p-1,150,150,0.5", "mito 1.tif,p-2,20,280,0.2"))))
    assert(lines(2).matches("mito 1\\.tif,,p-2,0,0,.*,untraced\n"), lines(2))
    val strange = intercept[IllegalArgumentException](MitoRun.batch(mito("--contour", "c.csv")))
    assert(strange.getMessage.startsWith("mito-contours does not take --contour;"), strange.getMessage)
  }

  test("granules from points") {
    SyntheticBodies.save16(SyntheticBodies.granule("mature"), new File(frames, "granule 1.tif"))
    SyntheticBodies.save16(new Lamellar.Plane(320, 320, Array.fill(320 * 320)(500.0)), new File(frames, "flat.tif"))
    def g(more: String*): Array[String] =
      Array("--images", frames.getPath, "--bar", "0", "--out", out.getPath, "--profile", "../profiles/granule-4000x.profile") ++ more
    def refused(args: Array[String]): String = intercept[IllegalArgumentException](GranuleRun.batch(args)).getMessage
    val good = table("g.csv", "file,condition,cand_id,x,y", "granule 1.tif,ctrl,g-1,160,160", "granule 1.tif,ctrl,g-2,10,160")
    assert(GranuleRun.runBatch(g("--candidates", good)))
    assertEquals(lines.head, "file,condition,cand_id,x,y,edge,rim_rays,rim_diam_nm,rim_aspect,rim_rough,rim_halo,rim_rise,rim_halo_nm,core_dark,rim_score,lum_rays,lum_diam_nm,lum_aspect,lum_rough,lum_weak,lum_score,class\n")
    assert(lines(1).matches("granule 1\\.tif,ctrl,g-1,160,160,0,.*,mature\\?\n"), lines(1))
    assertEquals(lines(2), "granule 1.tif,ctrl,g-2,10,160,1," + "0," * 15 + "edge\n")
    assert(refused(g("--candidates", table("g2.csv", "file,cand_id,x", "granule 1.tif,1,160"))).endsWith("has no column y"))
    assert(refused(g("--candidates", table("g3.csv", "file,cand_id,x,y", "granule 1.tif,1,abc,160"))).endsWith("body 1 of granule 1.tif: x is not a number: abc"))
    assert(refused(g("--candidates", table("g4.csv", "file,cand_id,x,y", "flat.tif,1,160,160"))).contains("no spread of grey"))
    assert(refused(g("--candidates", good, "--neighbours", "x.csv")).startsWith("granule does not take --neighbours;"))
  }

  test("Golgi stacks from traced lines") {
    SyntheticBodies.save16(SyntheticBodies.golgi(), new File(frames, "golgi 1.tif"))
    val each = new File(dir, "each.csv")
    val head = "file,condition,stack,line,kind,x,y"
    def g(more: String*): Array[String] =
      Array("--images", frames.getPath, "--out", out.getPath, "--profile", "../profiles/golgi-20000x.profile") ++ more
    def refused(name: String, rows: String*): String =
      intercept[IllegalArgumentException](GolgiRun.batch(g("--traces", table(name, rows*)))).getMessage
    val t = SyntheticBodies.golgiLines().flatMap(l =>
      l.p.map(q => s"golgi 1.tif,ctrl,s 1,${l.id},cisterna,${q.x},${q.y}") ++ l.w.get.map(q => s"golgi 1.tif,ctrl,s 1,${l.id},width,${q.x},${q.y}")) ++
      Seq("100,100", "300,100", "300,200").map("golgi 1.tif,ctrl,k,o,outline," + _)
    assert(GolgiRun.runBatch(g("--each", each.getPath, "--traces", table("t.csv", (head +: t)*))))
    assertEquals(lines.head, "file,condition,stack,x,y,cisternae,qualified,stacked,total_um,longest_um,mean_um,width_nm,lumen_nm,lumen_found,contrast,pitch_nm,gap_nm,align,straight,area_um2,feret_um,edge,class\n")
    assert(lines(1).matches("golgi 1\\.tif,ctrl,s 1,250,250,4,4,4,2\\.43038,.*,stack\n"), lines(1))
    assert(lines(2).endsWith(",outline\n"))
    assertEquals(Files.readAllLines(each.toPath).size, 5)
    assert(refused("t2.csv", "file,stack,line,x,y", "golgi 1.tif,s,1,1,1").endsWith("has no column kind"))
    assert(refused("t3.csv", head, "golgi 1.tif,,s,1,cisterna,abc,1").endsWith("stack s of golgi 1.tif: x is not a number: abc"))
    assert(refused("t4.csv", head, "golgi 1.tif,,s,1,fold,1,1").endsWith("kind is not cisterna, width or outline: fold"))
    assertEquals(refused("t5.csv", head, "golgi 1.tif,,s,1,cisterna,1,1"), "golgi 1 s: line 1 needs at least 2 points")
    assertEquals(refused("t6.csv", head, "golgi 1.tif,,s,2,width,1,1"), "golgi 1 s: a width for line 2, which has no cisterna")
    assertEquals(refused("t7.csv", head, "golgi 1.tif,,s,1,outline,1,1", "golgi 1.tif,,s,2,outline,1,1"), "golgi 1 s: more than one outline")
  }
}
