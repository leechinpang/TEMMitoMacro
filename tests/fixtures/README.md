Synthetic fixtures for the Scala pipeline are generated at test time by
`scala/src/test/scala/temmitomacro/SyntheticFixtures.scala`: a 512×512 8-bit image with three dark
ellipses and one oval ROI zip. Real TEM images are not stored in this repository.

The ellipses are not a closed-form area check. Bandpass, threshold, and the
dilate/erode sequence change the mask. `scripts/compare-ijm-scala.sh` is the
check that the Scala particle measurements still match the macro.
