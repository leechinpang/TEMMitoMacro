# Mitochondria on HT7800 frames at 4000x only (2.7269 nm/px).
# Read by pdl/lib/TEMMito/Mito.pm and scala/.../Mito.scala. Grey values are on each frame's
# own scale: 0 = blackest in-cell grey, 1 = in-cell median (cytoplasm).
px_per_um=366.72
black_q=0.001
cyto_q=0.5
# a fold pixel is darker than both flanks by this many times the body's speckle
fold_snr=8
# M? : a body in the grey band of a mitochondrial matrix that does not stand out from the
# cytoplasm round it. Fitted 2026-12-29 on 101 blind-read bodies in 13 frames.
u_min=0.68
u_max=1.00
contrast_max=0.28
