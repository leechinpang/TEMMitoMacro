package temmitomacro

/** Pixel size recorded from each opened image. The size filter stays in pixels,
  * matching the macro, so a folder that mixes these samples is not one batch.
  */
object Calibration {
  final case class Sample(image: String, unit: String, pixelWidth: Double, pixelHeight: Double)

  def describeMixed(samples: Seq[Sample]): Option[String] = {
    val groups = samples.groupBy(s => (s.unit, s.pixelWidth, s.pixelHeight))
    if (groups.size <= 1) None
    else {
      val parts = groups.toSeq.sortBy { case ((unit, width, height), _) =>
        (unit, width, height)
      }.map { case ((unit, width, height), rows) =>
        val names = rows.map(_.image).sorted.mkString(", ")
        s"$names: unit=$unit pixelWidth=$width pixelHeight=$height"
      }
      Some(parts.mkString("; "))
    }
  }
}
