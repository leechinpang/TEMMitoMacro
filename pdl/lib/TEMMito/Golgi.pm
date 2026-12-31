package TEMMito::Golgi;
# Golgi stacks measured from cisternae traced by hand: how many, how long, how wide, how far apart
# and how parallel. Nothing here finds a stack or decides that one is Golgi.
# The Scala port, scala/src/main/scala/temmitomacro/Golgi.scala, does the same arithmetic in the
# same order; scripts/compare-pdl-scala-golgi.sh holds the two together. Cutoffs are in the profile.
#
# A stack is { lines => [ { id, p => [[x,y],...], w => [[x,y],[x,y]] or absent } ], outline => [...] }.
# Points are frame pixels, 0,0 at the centre of the top left pixel.
use v5.44;
use warnings;
use Exporter qw(import);
use PDL ();
use TEMMito::Lamellar ();
use TEMMito::Mito ();

our @EXPORT_OK = qw(load_profile golgi_context line_length beside measure classify @FEATURES @EACH);

use constant NEED => qw(px_per_um len_min_um aspect_min overlap_min reach_nm gap_max_nm stack_min wall_reach_nm wall_drop wall_rise);
use constant {
    STEP_NM  => 20,    # between stations along a line
    SNAP_NM  => 15,    # how far off the line the middle of the lumen is sought
    ALONG_NM => 15,    # each profile is the mean of three, this far apart along the line
    FOUND    => 0.5,   # a lumen width is given when at least this share of stations found both walls
    SMOOTH   => 2,     # half width of the box mean, px
};

# cisternae  lines traced; qualified: those long and slender enough; stacked: the most qualified
#            ones joined as neighbours
# width_nm   mean drawn width; lumen_nm: mean width between the walls found in the image
# lumen_found share of stations with both walls; contrast: lumen over walls, robust SD
# pitch_nm   centre to centre between neighbours; gap_nm: between their walls
# align      1 when neighbours run parallel, -1 at right angles
# straight   end-to-end distance over length, mean
# area_um2, feret_um  of the outline, when there is one
our @FEATURES = qw(x y cisternae qualified stacked total_um longest_um mean_um width_nm lumen_nm lumen_found contrast
    pitch_nm gap_nm align straight area_um2 feret_um edge);
our @EACH = qw(length_um straight width_nm lumen_nm lumen_found contrast qualifies);

sub load_profile ($file) { return TEMMito::Lamellar::load_profile($file, NEED) }

sub _dist ($a, $b) { my ($dx, $dy) = ($b->[0] - $a->[0], $b->[1] - $a->[1]); return sqrt($dx * $dx + $dy * $dy) }
sub _mean (@v) { return 0 unless @v; my $s = 0; $s += $_ for @v; return $s / @v }
sub _med (@v) { return 0 unless @v; @v = sort { $a <=> $b } @v; return ($v[ int((@v - 1) / 2) ] + $v[ int(@v / 2) ]) / 2 }
sub _snap ($v) { my $s = $v * 1e6 + 0.5; my $i = int $s; $i-- if $i > $s; return $i / 1e6 }

# Grey in robust SD of the in-cell grey of the smoothed frame, 0 at the in-cell median.
sub golgi_context ($im, $cell, $p) {
    my $s = TEMMito::Lamellar::box_blur($im, SMOOTH);
    my $v = (defined $cell ? $s->where($cell > 127) : $s->flat)->qsort;
    my $n = $v->nelem or die "no in-cell pixel\n";
    my $mid = $v->at(int(0.5 * ($n - 1)));
    my $sd  = 1.4826 * abs($v - $mid)->qsort->at(int(0.5 * ($n - 1)));
    die "the frame has no spread of grey in the cell\n" unless $sd > 0;
    return { w => $im->dim(0), h => $im->dim(1), z => (($s - $mid) / $sd)->sever };
}

sub line_length ($p) { my $s = 0; $s += _dist($p->[ $_ - 1 ], $p->[$_]) for 1 .. $#$p; return $s }

# Stations evenly along the line, about $step apart, each in the middle of its stretch: [x, y, tx, ty].
sub _walk ($p, $step) {
    my $len = line_length($p);
    my $n = int($len / $step + 0.5); $n = 2 if $n < 2;
    my @w; my ($i, $done) = (1, 0);
    for my $k (0 .. $n - 1) {
        my $at = ($k + 0.5) * $len / $n;
        my $l = _dist($p->[ $i - 1 ], $p->[$i]);
        while ($i < $#$p && ($l == 0 || $done + $l < $at)) { $done += $l; $i++; $l = _dist($p->[ $i - 1 ], $p->[$i]) }
        while ($l == 0 && $i > 1) { $i--; $l = _dist($p->[ $i - 1 ], $p->[$i]); $done -= $l }
        my ($a, $b) = ($p->[ $i - 1 ], $p->[$i]);
        my ($tx, $ty) = (($b->[0] - $a->[0]) / $l, ($b->[1] - $a->[1]) / $l);
        my $u = $at - $done;
        push @w, [ $a->[0] + $u * $tx, $a->[1] + $u * $ty, $tx, $ty ];
    }
    return \@w;
}

# The shorter line against the longer: share of its stations whose nearest point on the longer lies
# within $reach and not past an end; median distance there; mean cos of twice the angle between them.
sub beside ($p, $q, $reach, $step = 8) {
    ($p, $q) = ($q, $p) if line_length($q) > line_length($p);
    my ($first, $last) = (1, $#$p);
    $first++ while _dist($p->[ $first - 1 ], $p->[$first]) == 0;
    $last--  while _dist($p->[ $last - 1 ], $p->[$last]) == 0;
    my $w = _walk($q, $step);
    my (@d, @c);
    for my $s (@$w) {
        my ($best, $past, $cos) = (1e18, 0, 0);
        for my $i ($first .. $last) {
            my ($a, $b) = ($p->[ $i - 1 ], $p->[$i]);
            my ($ex, $ey) = ($b->[0] - $a->[0], $b->[1] - $a->[1]);
            my $e2 = $ex * $ex + $ey * $ey or next;
            my $t = (($s->[0] - $a->[0]) * $ex + ($s->[1] - $a->[1]) * $ey) / $e2;
            my $out = ($t < 0 && $i == $first) || ($t > 1 && $i == $last) ? 1 : 0;
            $t = 0 if $t < 0; $t = 1 if $t > 1;
            my ($qx, $qy) = ($s->[0] - $a->[0] - $t * $ex, $s->[1] - $a->[1] - $t * $ey);
            my $d2 = $qx * $qx + $qy * $qy;
            if ($d2 < $best) { ($best, $past, $cos) = ($d2, $out, ($s->[2] * $ex + $s->[3] * $ey) / sqrt($e2)) }
        }
        next if $past || $best > $reach * $reach;
        push @d, sqrt $best;
        push @c, 2 * $cos * $cos - 1;
    }
    return { share => @d / @$w, pitch => _med(@d), align => _mean(@c) };
}

# Bilinear samples of the frame at two flat ndarrays; beyond the frame the edge pixel is repeated.
sub _at ($ctx, $x, $y) {
    my ($w, $h, $z) = $ctx->@{qw(w h z)};
    ($x, $y) = ($x->clip(0, $w - 1), $y->clip(0, $h - 1));
    my ($x0, $y0) = ($x->floor->clip(0, $w - 2)->long, $y->floor->clip(0, $h - 2)->long);
    my ($fx, $fy) = ($x - $x0, $y - $y0);
    return (1 - $fx) * (1 - $fy) * $z->index2d($x0, $y0) + $fx * (1 - $fy) * $z->index2d($x0 + 1, $y0)
         + (1 - $fx) * $fy * $z->index2d($x0, $y0 + 1) + $fx * $fy * $z->index2d($x0 + 1, $y0 + 1);
}

# From the middle $c outwards in direction $dir: the first trough at least $drop below the middle
# after which the grey climbs $rise again, or else the lowest point reached, if that far down (the
# outer wall of an outer cisterna has nothing bright beyond it). Returns where the grey has fallen
# half way, and the fall.
sub _wall ($v, $c, $dir, $drop, $rise) {
    my $m = $c;
    for (my $k = $c + $dir; $k >= 0 && $k <= $#$v; $k += $dir) {
        if ($v->[$k] < $v->[$m]) { $m = $k; next }
        last if $v->[$k] - $v->[$m] >= $rise && $v->[$c] - $v->[$m] >= $drop;
    }
    return if $v->[$c] - $v->[$m] < $drop;
    my $half = ($v->[$c] + $v->[$m]) / 2;
    my $j = $c;
    $j += $dir while $v->[ $j + $dir ] > $half;
    my $f = ($v->[$j] - $half) / ($v->[$j] - $v->[ $j + $dir ]);
    return (abs($j - $c) + $f, $v->[$c] - $v->[$m]);
}

# Width of the lumen along a line, from the image: (median px, share of stations, median contrast).
sub _lumen ($ctx, $w, $p) {
    my $nm = 1000 / $p->{px_per_um};
    my ($r, $snap, $along) = (int($p->{wall_reach_nm} / $nm + 0.5), int(SNAP_NM / $nm + 0.5), ALONG_NM / $nm);
    my (@wid, @con);
    my $col = sub ($i) { PDL->pdl(PDL::double(), [ map { $_->[$i] } @$w ])->dummy(0, 2 * $r + 1) };
    my ($x, $y, $tx, $ty) = map { $col->($_) } 0 .. 3;
    my $k = PDL->sequence(PDL::double(), 2 * $r + 1) - $r;
    my $sum = 0;
    $sum = $sum + _at($ctx, $x + $_ * $along * $tx - $k * $ty, $y + $_ * $along * $ty + $k * $tx) for -1, 0, 1;
    for my $row (($sum / 3)->unpdl->@*) {
        my @v = map { _snap($_) } @$row;
        my $c = $r;
        for my $d (1 .. $snap) { for my $k ($r - $d, $r + $d) { $c = $k if $v[$k] > $v[$c] } }
        my ($a, $ca) = _wall(\@v, $c, -1, $p->{wall_drop}, $p->{wall_rise});
        next unless defined $a;
        my ($b, $cb) = _wall(\@v, $c, 1, $p->{wall_drop}, $p->{wall_rise});
        next unless defined $b;
        push @wid, $a + $b;
        push @con, ($ca + $cb) / 2;
    }
    my $found = @wid / @$w;
    return $found >= FOUND ? (_med(@wid), $found, _med(@con)) : (0, $found, 0);
}

sub measure ($ctx, $stack, $p) {
    my %f = map { $_ => 0 } @FEATURES;
    my $um = $p->{px_per_um};
    my $nm = 1000 / $um;
    my $step = STEP_NM / $nm;
    my @l = ($stack->{lines} // [])->@*;
    for my $l (@l) {
        die "line $l->{id} needs at least 2 points\n" if $l->{p}->@* < 2;
        die "line $l->{id} has no length\n" unless line_length($l->{p}) > 0;
        die "the width of line $l->{id} needs 2 points apart\n" if $l->{w} && ($l->{w}->@* != 2 || _dist($l->{w}->@*) == 0);
    }
    my @all = ((map { $_->{p}->@* } @l), ($stack->{outline} // [])->@*);
    $f{edge} = 1 if grep { $_->[0] < 0 || $_->[1] < 0 || $_->[0] > $ctx->{w} - 1 || $_->[1] > $ctx->{h} - 1 } @all;
    if ($stack->{outline}) {
        my $c = TEMMito::Mito::contour($stack->{outline}, $um);
        @f{qw(x y area_um2 feret_um)} = $c->@{qw(x y area_um2 feret_um)};
    }
    $f{each} = [];
    return \%f unless @l;

    my (@each, @walk);
    for my $l (@l) {
        my $len = line_length($l->{p});
        my $w = _walk($l->{p}, $step);
        my ($lum, $found, $con) = $f{edge} ? (0, 0, 0) : _lumen($ctx, $w, $p);
        my $wid = $l->{w} ? _dist($l->{w}->@*) : 0;
        my $use = $wid > 0 ? $wid : $lum;      # the drawn width first
        push @walk, $w;
        push @each, { id => $l->{id}, len => $len, use => $use, length_um => $len / $um,
            straight => _dist($l->{p}[0], $l->{p}[-1]) / $len, width_nm => $wid * $nm, lumen_nm => $lum * $nm,
            lumen_found => $found, contrast => $con,
            qualifies => ($len / $um >= $p->{len_min_um} && ($use == 0 || $len >= $p->{aspect_min} * $use)) ? 1 : 0 };
    }
    my $total = 0; $total += $_->{len} for @each;
    if (!$stack->{outline}) {
        my ($sx, $sy) = (0, 0);
        for my $i (0 .. $#each) { my $k = $each[$i]{len} / $walk[$i]->@*; for ($walk[$i]->@*) { $sx += $k * $_->[0]; $sy += $k * $_->[1] } }
        @f{qw(x y)} = ($sx / $total, $sy / $total);
    }
    $f{cisternae} = scalar @each;
    $f{qualified} = grep { $_->{qualifies} } @each;
    $f{total_um} = $total / $um;
    $f{longest_um} = (sort { $b <=> $a } map { $_->{length_um} } @each)[0];
    $f{mean_um} = $total / $um / @each;
    $f{width_nm} = _mean(grep { $_ > 0 } map { $_->{width_nm} } @each);
    $f{lumen_nm} = _mean(grep { $_ > 0 } map { $_->{lumen_nm} } @each);
    $f{lumen_found} = _mean(map { $_->{lumen_found} } @each);
    $f{contrast} = _mean(map { $_->{contrast} } grep { $_->{lumen_nm} > 0 } @each);
    $f{straight} = _mean(map { $_->{straight} } @each);

    # Neighbours: each line's nearest on either side, so that the next but one is not counted.
    my @pairs;
    for my $i (0 .. $#each) { for my $j ($i + 1 .. $#each) {
        my $b = beside($l[$i]{p}, $l[$j]{p}, $p->{reach_nm} / $nm, $step);
        next if $b->{share} < $p->{overlap_min};
        my $gap = $b->{pitch} - ($each[$i]{use} + $each[$j]{use}) / 2;
        push @pairs, { %$b, i => $i, j => $j, gap => $gap < 0 ? 0 : $gap };
    } }
    my @group = 0 .. $#each;
    my $root = sub ($i) { $i = $group[$i] while $group[$i] != $i; return $i };
    my @kept;
    for my $b (sort { $a->{pitch} <=> $b->{pitch} || $a->{i} <=> $b->{i} || $a->{j} <=> $b->{j} } @pairs) {
        my ($ri, $rj) = ($root->($b->{i}), $root->($b->{j}));
        next if $ri == $rj;
        $group[$rj] = $ri;
        push @kept, $b;
    }
    $f{pitch_nm} = _mean(map { $_->{pitch} * $nm } @kept);
    $f{gap_nm}   = _mean(map { $_->{gap} * $nm } @kept);
    $f{align}    = _mean(map { $_->{align} } @kept);
    @group = 0 .. $#each;
    for my $b (grep { $_->{gap} * $nm <= $p->{gap_max_nm} && $each[ $_->{i} ]{qualifies} && $each[ $_->{j} ]{qualifies} } @pairs) {
        my ($ri, $rj) = ($root->($b->{i}), $root->($b->{j}));
        $group[$rj] = $ri;
    }
    my %size;
    $size{ $root->($_) }++ for grep { $each[$_]{qualifies} } 0 .. $#each;
    $f{stacked} = (sort { $b <=> $a } values %size)[0] // 0;
    $f{each} = \@each;
    return \%f;
}

# What the traced lines amount to. It describes the drawing and identifies nothing.
sub classify ($f, $p) {
    return !$f->{cisternae}                     ? 'outline'
        : $f->{edge}                            ? 'edge'
        : $f->{cisternae} == 1                  ? 'single'
        : $f->{stacked} >= $p->{stack_min}      ? 'stack'
        :                                         'loose';
}

1;
