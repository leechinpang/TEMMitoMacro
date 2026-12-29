package TEMMito::Mito;
# Mitochondria on the INS-1E 4000x frames: size and shape from the outer contour, dark folds
# inside it, and a written rule that says whether a body looks like a mitochondrion.
# The Scala port, scala/src/main/scala/temmitomacro/Mito.scala, does the same arithmetic in
# the same order; scripts/compare-pdl-scala-mito.sh holds the two together. Cutoffs are in the
# profile file; the bands around the contour are here, in pixels.
#
# A contour is a list of [x, y] in frame pixels, with 0,0 at the centre of the top left pixel.
use v5.44;
use warnings;
use Exporter qw(import);
use PDL;
use TEMMito::Lamellar ();

our @EXPORT_OK = qw(load_profile contour crossing signed_distance outline_contour features classify @FEATURES);

use constant PI   => 3.141592653589793;
use constant NEED => qw(px_per_um black_q cyto_q fold_snr u_min u_max contrast_max);
use constant { MARGIN => 16, FOLD_IN => 5, CORE_IN => 8, RING_FAR => 12, RING_NEAR => 4 };

our @FEATURES = qw(vertices area_um2 perim_um major_um minor_um aspect form_factor feret_um
    edge u_mean contrast rim speckle fold_um fold_density fold_align);

sub load_profile ($file) { return TEMMito::Lamellar::load_profile($file, NEED) }

# --- geometry, from the vertices and not from a filled mask ---

sub _cross ($p, $q, $r) { return ($q->[0] - $p->[0]) * ($r->[1] - $p->[1]) - ($q->[1] - $p->[1]) * ($r->[0] - $p->[0]) }

# The first pair of sides that cross, or an empty list. The area of a contour that crosses
# itself is not the area of anything.
sub crossing ($c) {
    my $n = @$c;
    for my $i (0 .. $n - 1) {
        for my $j ($i + 2 .. $n - 1) {
            next if $i == 0 && $j == $n - 1;
            my ($a, $b, $d, $e) = ($c->[$i], $c->[ ($i + 1) % $n ], $c->[$j], $c->[ ($j + 1) % $n ]);
            return ($i, $j) if _cross($a, $b, $d) * _cross($a, $b, $e) < 0 && _cross($d, $e, $a) * _cross($d, $e, $b) < 0;
        }
    }
    return;
}

# Area, perimeter and second moments of the polygon itself. ImageJ measures the filled mask,
# whose stepped border makes the perimeter 5 to 7% longer and the form factor 11 to 14%
# larger on these contours. The axes are those of the ellipse with the same second moments,
# scaled to the same area, as ImageJ fits it.
sub contour ($c, $px_per_um) {
    my $n = @$c;
    die "a contour needs at least 3 vertices\n" if $n < 3;
    if (my ($i, $j) = crossing($c)) { die "sides $i and $j of the contour cross\n" }
    my ($ox, $oy) = $c->[0]->@*;
    my ($s, $len, $mx, $my, $xx, $yy, $xy) = (0) x 7;
    for my $i (0 .. $n - 1) {
        my ($x0, $y0) = ($c->[$i][0] - $ox, $c->[$i][1] - $oy);
        my ($x1, $y1) = ($c->[ ($i + 1) % $n ][0] - $ox, $c->[ ($i + 1) % $n ][1] - $oy);
        my $k = $x0 * $y1 - $x1 * $y0;
        $s   += $k;
        $len += sqrt(($x1 - $x0) * ($x1 - $x0) + ($y1 - $y0) * ($y1 - $y0));
        $mx  += ($x0 + $x1) * $k;
        $my  += ($y0 + $y1) * $k;
        $xx  += ($x0 * $x0 + $x0 * $x1 + $x1 * $x1) * $k;
        $yy  += ($y0 * $y0 + $y0 * $y1 + $y1 * $y1) * $k;
        $xy  += ($x0 * $y1 + 2 * $x0 * $y0 + 2 * $x1 * $y1 + $x1 * $y0) * $k;
    }
    die "the contour encloses nothing\n" if abs($s) < 1e-9;
    ($mx, $my) = ($mx / (3 * $s), $my / (3 * $s));
    my ($sxx, $syy, $sxy) = ($xx / (6 * $s) - $mx * $mx, $yy / (6 * $s) - $my * $my, $xy / (12 * $s) - $mx * $my);
    my $root   = sqrt(($sxx - $syy) * ($sxx - $syy) + 4 * $sxy * $sxy);
    my $aspect = sqrt(($sxx + $syy + $root) / ($sxx + $syy - $root));
    my $feret  = 0;
    for my $i (0 .. $n - 1) {
        for my $j ($i + 1 .. $n - 1) {
            my $d = sqrt(($c->[$i][0] - $c->[$j][0])**2 + ($c->[$i][1] - $c->[$j][1])**2);
            $feret = $d if $d > $feret;
        }
    }
    my $area = abs($s) / 2;
    my $disc = 2 * sqrt($area / PI);
    return { vertices => $n, x => $mx + $ox, y => $my + $oy, area_px => $area,
             area_um2 => $area / ($px_per_um * $px_per_um), perim_um => $len / $px_per_um,
             major_um => $disc * sqrt($aspect) / $px_per_um, minor_um => $disc / sqrt($aspect) / $px_per_um,
             aspect   => $aspect, form_factor => $len * $len / (4 * PI * $area), feret_um => $feret / $px_per_um };
}

# Distance in px from each pixel centre to the contour, positive inside.
sub signed_distance ($c, $x0, $y0, $w, $h) {
    my $x  = xvals(double, $w, $h) + $x0;
    my $y  = yvals(double, $w, $h) + $y0;
    my $d2 = zeroes(double, $w, $h) + 1e18;
    my $in = zeroes(byte, $w, $h);
    my $n  = @$c;
    for my $i (0 .. $n - 1) {
        my ($ax, $ay) = $c->[$i]->@*;
        my ($bx, $by) = $c->[ ($i + 1) % $n ]->@*;
        my ($ex, $ey) = ($bx - $ax, $by - $ay);
        my $e2 = $ex * $ex + $ey * $ey or next;
        my $t  = ((($x - $ax) * $ex + ($y - $ay) * $ey) / $e2)->clip(0, 1);
        my ($qx, $qy) = ($x - $ax - $t * $ex, $y - $ay - $t * $ey);
        my $q  = $qx * $qx + $qy * $qy;
        $d2 = $d2 * ($d2 <= $q) + $q * ($d2 > $q);
        next if $ay == $by;
        $in ^= (($ay > $y) != ($by > $y)) & ($x < $ex * ($y - $ay) / $ey + $ax);
    }
    return sqrt($d2) * (2 * $in->double - 1);
}

# The outline that the lamellar tracer finds round a candidate point, as a contour.
sub outline_contour ($ctx, $cand, $nbs, $p) {
    my $o = TEMMito::Lamellar::trace_outline($ctx, $cand, $nbs, $p);
    return undef unless $o->{traced};
    my $n = $o->{radii}->@*;
    return [ map { my $a = -(PI) + (2 * PI) * $_ / $n;
        [ $o->{x0} + $o->{cx} + $o->{radii}[$_] * cos $a, $o->{y0} + $o->{cy} + $o->{radii}[$_] * sin $a ] } 0 .. $n - 1 ];
}

# --- what the image shows inside the contour ---

# Pixel offsets for each filter direction, as [dx, dy]: across the line, and along it.
sub _offsets ($reach_across, $reach_along) {
    my @o;
    for my $k (0 .. TEMMito::Lamellar::LINE_DIRS - 1) {
        my ($tx, $ty) = (cos(PI * $k / TEMMito::Lamellar::LINE_DIRS), sin(PI * $k / TEMMito::Lamellar::LINE_DIRS));
        for my $dy (-10 .. 10) {
            for my $dx (-10 .. 10) {
                next unless $dx || $dy;
                push $o[$k]->@*, [ $dx, $dy ] if abs($dx * $tx + $dy * $ty) <= $reach_along && abs($dy * $tx - $dx * $ty) <= $reach_across;
            }
        }
    }
    return \@o;
}

# One pixel per step of line. Beside a strong line the filter also answers weakly in tilted
# directions, a diagonal crest is two pixels wide, and the 21 px filter runs on past each end.
# So pixels are taken strongest first, each one ruling out the rest within 4 px across its
# line, and the ones kept have to be at least half as strong as the line gets within 10 px
# along it: half is what the filter gives at a true end.
sub _fold_pixels ($strength, $dir, $inner, $cut) {
    state $across = _offsets(4, 0.71);
    state $along  = _offsets(2, 10);
    my ($w, $h) = $strength->dims;
    my @s = $strength->list;
    my @d = $dir->list;
    my (%thin, %out);
    for my $i (sort { $s[$b] <=> $s[$a] || $a <=> $b } which($inner & ($strength >= $cut))->list) {
        next if $out{$i};
        $thin{$i} = $s[$i];
        my ($x, $y) = ($i % $w, int($i / $w));
        for my $o ($across->[ $d[$i] ]->@*) {
            my ($u, $v) = ($x + $o->[0], $y + $o->[1]);
            $out{ $v * $w + $u } = 1 unless $u < 0 || $v < 0 || $u >= $w || $v >= $h;
        }
    }
    my @out;
    for my $i (sort { $a <=> $b } keys %thin) {
        my ($x, $y) = ($i % $w, int($i / $w));
        my $peak = $s[$i];
        for my $o ($along->[ $d[$i] ]->@*) {
            my ($u, $v) = ($x + $o->[0], $y + $o->[1]);
            next if $u < 0 || $v < 0 || $u >= $w || $v >= $h;
            my $q = $thin{ $v * $w + $u } // next;
            $peak = $q if $q > $peak;
        }
        push @out, $d[$i] if $s[$i] >= 0.5 * $peak;
    }
    return @out;
}

sub _mean ($im, $where) { my $v = $im->where($where); return $v->nelem ? $v->daverage->sclr : 0 }

# Grey is on the frame's own scale: 0 is the blackest in-cell grey, 1 the in-cell median.
# contrast: the ring outside minus the body, so a body darker than its surroundings is > 0.
# rim: the body's core minus the band on the contour, so a dark membrane is > 0.
# fold_um: length of thin dark line at least FOLD_IN px inside the contour, in any direction.
# fold_align: 1 when all folds run the same way, near 0 when they run every way.
sub features ($ctx, $c, $p) {
    my %f = (map({ $_ => 0 } @FEATURES), contour($c, $p->{px_per_um})->%*);
    my @xs = sort { $a <=> $b } map { $_->[0] } @$c;
    my @ys = sort { $a <=> $b } map { $_->[1] } @$c;
    if ($xs[0] < 2 || $ys[0] < 2 || $xs[-1] > $ctx->{w} - 3 || $ys[-1] > $ctx->{h} - 3) { $f{edge} = 1; return \%f }
    my ($x0, $y0) = map { my $v = int($_) - MARGIN; $v < 0 ? 0 : $v } $xs[0], $ys[0];
    my $x1 = int($xs[-1]) + MARGIN; $x1 = $ctx->{w} - 1 if $x1 > $ctx->{w} - 1;
    my $y1 = int($ys[-1]) + MARGIN; $y1 = $ctx->{h} - 1 if $y1 > $ctx->{h} - 1;
    my $grey = sub ($im) { ($im->slice("$x0:$x1,$y0:$y1") - $ctx->{black}) / ($ctx->{cyto} - $ctx->{black}) };
    my ($blur, $fine) = ($grey->($ctx->{blur}), $grey->($ctx->{fine})->sever);
    my $d = signed_distance($c, $x0, $y0, $x1 - $x0 + 1, $y1 - $y0 + 1);
    $f{u_mean}   = _mean($blur, $d >= 0);
    $f{contrast} = _mean($blur, ($d >= -(RING_FAR)) & ($d < -(RING_NEAR))) - $f{u_mean};
    $f{rim}      = _mean($blur, $d >= CORE_IN) - _mean($blur, ($d >= -3) & ($d < 3));
    my $inner = $d >= FOLD_IN;
    $f{speckle} = TEMMito::Lamellar::speckle($fine, $inner) // return \%f;
    my ($best, undef, $dir, $crest) = TEMMito::Lamellar::line_filter(2 - $fine);
    my ($sum, $c2, $s2) = (0, 0, 0);
    for my $k (_fold_pixels($best * $crest, $dir, $inner, $p->{fold_snr} * $f{speckle})) {
        my $a = PI * $k / TEMMito::Lamellar::LINE_DIRS;
        my ($ca, $sa) = (abs(cos $a), abs(sin $a));
        my $step = 1 / ($ca > $sa ? $ca : $sa);      # length of line per crest pixel
        $sum += $step;
        $c2  += $step * cos(2 * $a);
        $s2  += $step * sin(2 * $a);
    }
    $f{fold_um}      = $sum / $p->{px_per_um};
    $f{fold_density} = $f{fold_um} / $f{area_um2};
    $f{fold_align}   = $sum > 0 ? sqrt($c2 * $c2 + $s2 * $s2) / $sum : 0;
    return \%f;
}

# The rule, in order. "M?" says "read this one by eye"; it is not an identification.
sub classify ($f, $p) {
    return !$f->{vertices}                      ? "untraced"
        : $f->{edge}                            ? "edge"
        : $f->{u_mean} < $p->{u_min}            ? "dark"
        : $f->{u_mean} > $p->{u_max}            ? "pale"
        : $f->{contrast} > $p->{contrast_max}   ? "sharp"
        :                                         "M?";
}

1;
