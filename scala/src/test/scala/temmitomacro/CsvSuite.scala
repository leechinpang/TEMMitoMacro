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

  test("a line break inside quotes stays in its field, and line ends of either kind end a row") {
    val rows = Seq(Seq("a", "two\nlines", ""), Seq("b", "one", "x"))
    val text = Csv.line(Seq("Id", "Note", "End")) + rows.map(Csv.line).mkString
    assertEquals(Csv.parse(text)._2, rows)
    assertEquals(Csv.parse("A,B\r\n1,2\r\n\r\n3,4\r")._2, Seq(Seq("1", "2"), Seq("3", "4")))
    assertEquals(Csv.parse("A\n\"\"\n")._2, Seq(Seq("")))
  }

  test("a trailing empty field is kept") {
    val (_, rows) = Csv.parse("A,B\ncontrol,\n")
    assertEquals(rows, Seq(Seq("control", "")))
  }
}