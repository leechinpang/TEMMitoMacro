# Mitochondria on HT7800 frames at 4000x only (2.7269 nm/px).
# Read by pdl/lib/TEMMito/Mito.pm and scala/.../Mito.scala. Grey values are on each frame's
# own scale: 0 = blackest in-cell grey, 1 = in-cell median (cytoplasm).
px_per_um=366.72
black_q=0.001
cyto_q=0.5
# Used only with --candidates, where each point is outlined first.
# The outline tracer reads grey levels as they are in the file, not on the frame's own scale:
# these three hold for 16-bit HT7800 frames. An outline point is a rise of more than edge_rise
# from inside to outside along a ray; a second rise further out replaces it only above
# edge_rise_far; and the outer side of a point found with the crop's Otsu cut may lie up to
# edge_slack below that cut. A frame whose greys span no more than edge_rise is refused: no
# body in it could be traced. Left out, the three take these values.
edge_rise=1800
edge_rise_far=2500
edge_slack=800
# a fold pixel is darker than both flanks by this many times the body's speckle
fold_snr=8
# M? : a body in the grey band of a mitochondrial matrix that does not stand out from the
# cytoplasm round it. Fitted 2026-12-29 on 101 blind-read bodies in 13 frames.
u_min=0.68
u_max=1.00
contrast_max=0.28
