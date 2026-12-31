# Golgi stacks traced by hand on MIN-6 frames at 20000x (JEM-1230, 395 px/um from the burnt-in bar).
# Read by pdl/lib/TEMMito/Golgi.pm and scala/.../Golgi.scala. Every length here is in nm or um, so
# another magnification needs only its own px_per_um. These are working definitions written down
# before the main reading; none was fitted to tell treatments apart.
px_per_um=395
# A traced line qualifies as a cisterna when it is at least this long and this many times its width.
len_min_um=0.15
aspect_min=3
# Two cisternae are neighbours when the shorter runs beside the longer over at least overlap_min of
# its length, no further than reach_nm between centre lines, and the gap between their walls
# (centre distance less half of each width) is at most gap_max_nm.
overlap_min=0.5
reach_nm=250
gap_max_nm=100
# "stack": at least this many qualifying cisternae joined as neighbours.
stack_min=2
# Width from the image: walls are sought up to wall_reach_nm either side of the line. A wall lies at
# least wall_drop below the lumen, in robust SD of the in-cell grey; the first trough that deep after
# which the grey climbs wall_rise again is taken. Set 2026-12-30 on four hand-placed lines in one
# pilot stack against 32 copies of them moved onto other cytoplasm.
wall_reach_nm=90
wall_drop=2
wall_rise=0.5
