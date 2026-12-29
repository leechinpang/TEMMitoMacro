package temmitomacro

import java.io.File
import java.io.PrintWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import scala.collection.mutable.ListBuffer

/** CSV for the summary files this port writes itself.
  * Particle tables still go through ImageJ's ResultsTable, matching the macro.
  */
object Csv {
  def field(value: String): String = {
    val mustQuote =
      value.indexOf(',') >= 0 || value.indexOf('"') >= 0 ||
        value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0
    if (mustQuote) "\"" + value.replace("\"", "\"\"") + "\"" else value
  }

  def line(fields: Seq[String]): String =
    fields.map(field).mkString(",") + "\n"

  def write(file: File, header: Seq[String], rows: Seq[Seq[String]]): Unit = {
    val writer = new PrintWriter(file, StandardCharsets.UTF_8.name())
    try {
      writer.write(line(header))
      rows.foreach(row => writer.write(line(row)))
    } finally {
      writer.close()
    }
  }

  def read(file: File): (Seq[String], Seq[Seq[String]]) = {
    val text = new String(Files.readAllBytes(file.toPath), StandardCharsets.UTF_8)
    parse(text)
  }

  /** Header and rows. A quoted field may hold a line break, as `field` writes one; empty lines are skipped. */
  def parse(whole: String): (Seq[String], Seq[Seq[String]]) = {
    // the byte-order mark Excel puts before "CSV UTF-8" is not part of the first column's name
    val text = whole.stripPrefix("\uFEFF")
    val parsed = ListBuffer.empty[Seq[String]]
    val row = ListBuffer.empty[String]
    val sb = new StringBuilder
    var quoted = false
    var any = false // something stands on this line, even an empty quoted field
    def endRow(): Unit = {
      if (any) {
        row += sb.result()
        parsed += row.toList
      }
      row.clear()
      sb.clear()
      any = false
    }
    var i = 0
    while (i < text.length) {
      val c = text.charAt(i)
      val next = if (i + 1 < text.length) text.charAt(i + 1) else '\n'
      if (quoted) {
        if (c == '"' && next == '"' && i + 1 < text.length) {
          sb.append('"')
          i += 1
        } else if (c == '"') quoted = false
        else sb.append(c)
      } else if (c == '"') {
        quoted = true
        any = true
      } else if (c == ',') {
        row += sb.result()
        sb.clear()
        any = true
      } else if (c == '\n') endRow()
      else if (c == '\r' && next == '\n') () // the line end follows, or the text ends
      else {
        sb.append(c)
        any = true
      }
      i += 1
    }
    endRow()
    if (parsed.isEmpty) (Seq.empty, Seq.empty)
    else (parsed.head, parsed.tail.toSeq)
  }

  def parseLine(line: String): Seq[String] = {
    val out = ListBuffer.empty[String]
    val sb = new StringBuilder
    var i = 0
    var quoted = false
    while (i < line.length) {
      val c = line.charAt(i)
      if (quoted) {
        if (c == '"') {
          val escaped = i + 1 < line.length && line.charAt(i + 1) == '"'
          if (escaped) {
            sb.append('"')
            i += 2
          } else {
            quoted = false
            i += 1
          }
        } else {
          sb.append(c)
          i += 1
        }
      } else if (c == '"') {
        quoted = true
        i += 1
      } else if (c == ',') {
        out += sb.result()
        sb.clear()
        i += 1
      } else {
        sb.append(c)
        i += 1
      }
    }
    out += sb.result()
    out.toSeq
  }
}
