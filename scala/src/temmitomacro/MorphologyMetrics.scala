package temmitomacro

/** Morphology summaries matching EM-MitoMorphMacr-windows.ijm.
  *
  * FF = P²/(4πA)
  * area-weighted FF = Σ(P²/4π) / ΣA
  * AR = major/minor
  * Area2 = mean(A²) / mean(A)²
  */
object MorphologyMetrics {
  final case class Particle(
      area: Double,
      perimeter: Double,
      major: Double,
      minor: Double
  ) {
    def formFactor: Double = MorphologyMetrics.formFactor(perimeter, area)
    def aspectRatio: Double = MorphologyMetrics.aspectRatio(major, minor)
  }

  final case class Summary(
      nParticles: Int,
      meanArea: Double,
      area2: Double,
      areaWeightedFormFactor: Double,
      meanFormFactor: Double,
      meanAspectRatio: Double
  )

  def formFactor(perimeter: Double, area: Double): Double =
    (perimeter * perimeter) / (4.0 * math.Pi * area)

  def aspectRatio(major: Double, minor: Double): Double =
    major / minor

  def summarize(particles: Seq[Particle]): Option[Summary] = {
    if (particles.isEmpty) None
    else {
      val n = particles.size
      var sumA = 0.0
      var sumASq = 0.0
      var sumP2Over4Pi = 0.0
      var sumFf = 0.0
      var sumAr = 0.0
      particles.foreach { p =>
        sumA += p.area
        sumASq += p.area * p.area
        sumP2Over4Pi += (p.perimeter * p.perimeter) / (4.0 * math.Pi)
        sumFf += p.formFactor
        sumAr += p.aspectRatio
      }
      val meanA = sumA / n
      Some(
        Summary(
          nParticles = n,
          meanArea = meanA,
          area2 = (sumASq / n) / (meanA * meanA),
          areaWeightedFormFactor = sumP2Over4Pi / sumA,
          meanFormFactor = sumFf / n,
          meanAspectRatio = sumAr / n
        )
      )
    }
  }
}
