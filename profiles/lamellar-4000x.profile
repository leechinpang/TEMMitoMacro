# Lamellar-body screen for HT7800 frames at 4000x only (2.7269 nm/px).
# Read by pdl/lib/TEMMito/Lamellar.pm and scala/.../Lamellar.scala. Grey values are on each
# frame's own scale: 0 = blackest in-cell grey, 1 = in-cell median (cytoplasm).
px_per_um=366.72
black_q=0.001
cyto_q=0.5
# speckle is measured inside this share of the outline radius
interior=0.82
# a bright line counts where it stands this many times above the speckle ...
line_snr=12
# ... and the brighter of its two flanks is still darker than this
line_flank_u=0.80
# A body with at least this much line inside, in quarter turns of its outline, has to be read
# by eye. Chosen on 308 bodies read blind by two AI readers on 2026-12-29: 26 of the 28 that
# were lamellar to both reach it. In a second blind sample of 119 other bodies, 4 of the 79
# flagged were lamellar and none of the 40 not flagged. No length was enough to call a body
# lamellar without reading it, so there is no such cutoff.
turns_min=0.3
# Speckle below this share of the grey span means the interior is clipped to black and cannot
# be read. Set on the 2026-12-28 census: 42 of its 117 saturated bodies are below it, 8 of its
# others, and no body that both blind readers called lamellar.
min_speckle=0.005
# mean grey: below sat_u the interior cannot be read, above dark_u the body is not dark
sat_u=0.15
dark_u=0.75
