package temmitomacro

class CsvSuite extends munit.FunSuite {
  test("quotes commas and doubled quotes, and round-trips") {
    val header = Seq("Condition", "Note")
    val rows = Seq(Seq("control, a", "say \"pooled\""))
    val text = Csv.line(header) + rows.map(Csv.line).mkString
    val (readHeader, readRows) = Csv.parse(text)
    assertEquals(readHeader, header)
    assertEquals(readRows, rows)
  }

  test("a trailing empty field is kept") {
    val (_, rows) = Csv.parse("A,B\ncontrol,\n")
    assertEquals(rows, Seq(Seq("control", "")))
  }
}