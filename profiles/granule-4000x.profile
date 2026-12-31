# Insulin granule screen for HT7800 frames at 4000x only (2.7269 nm/px).
# Read by pdl/lib/TEMMito/Granule.pm and scala/.../Granule.scala. Grey differences are in robust
# SD of each frame's in-cell grey. Fitted 2026-12-30 on 2,609 candidates in 13 frames (155
# granules) read blind by AI readers (Claude Fable 5.2). Every call is a request to read by eye.
px_per_um=366.72
# An outline outside these diameters scores 0. The limits are those of the written criterion.
diam_min_nm=150
diam_max_nm=450
# Score of the outline found from the rim or halo: 1 / (1 + exp(-(rim_base + sum of weight x
# feature))). rim_min keeps three quarters of the dense-core granules of the fitting frames.
rim_base=-9.032
rim_rays_w=10.960
rim_aspect_w=-2.390
rim_rough_w=-53.395
rim_halo_w=3.896
rim_rise_w=0.296
rim_min=0.082
# The same for the outline found from a lucent lumen: empty?
lum_base=-9.721
lum_rays_w=13.408
lum_aspect_w=-3.442
lum_rough_w=-23.880
lum_weak_w=0.392
lum_min=0.218
# A core at least this much darker than the cytoplasm round it is mature?, otherwise immature?.
# Halo width does not enter: the readers called a grey core immature even with a wide halo, and
# the halo is largely a fixation artefact.
mature_min=1.05
