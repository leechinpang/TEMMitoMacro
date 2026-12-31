package TEMMito::Granule;
# Insulin secretory granules on the INS-1E 4000x frames. Each candidate point is outlined twice,
# without being told a class: once from the pale rim or halo round a core ("rim"), once from a
# lucent lumen ("lumen"). A written rule then says which points have to be read by eye and which
# class they resemble. It is a screen and does not count granules.
# The Scala port, scala/src/main/scala/temmitomacro/Granule.scala, does the same arithmetic in
# the same order; scripts/compare-pdl-scala-granule.sh holds the two together. Cutoffs are in
# the profile file; the ray geometry is here, in pixels.
#
# The tracing follows data/ins1e-isg/scripts/outline_isg.pl, with which the census was outlined.
use v5.44;
use warnings;
use Exporter qw(import);
use PDL;
use TEMMito::Lamellar ();
use TEMMito::Mito ();

our @EXPORT_OK = qw(load_profile granule_context trace features classify @FEATURES);

use constant PI => 3.141592653589793;
use constant {
    NRAY  => 72,     # rays
    NR    => 125,    # samples along a ray, 1 px apart (341 nm)
    RMIN  => 10,     # nearest a rim peak may lie to the centre
    RMAX  => 95,     # farthest (259 nm)
    REACH => 40,     # how far beyond a peak the trough is sought
    GUARD => 83,     # nearer the frame edge than this a point is not looked at (half of 450 nm)
    SMOOTH => 3,     # half width of the box mean, about a Gaussian of sigma 2
};

# rim_*   the outline found from the pale rim or halo round a core; lum_* from a lucent lumen
# rays    share of the rays that found the outline and agree with it
# rough   mean distance of those rays from the smooth outline, over the radius
# halo    share of the rays with a halo; rise: how far the halo stands above the core
# halo_nm (vesicle diameter - core diameter) / 2, reported and not used by the rule
# core_dark  how much darker the core is than the cytoplasm round it (the darker fifth of the
#            rays, so that a core lying to one side still counts)
# weak    how much brighter the lumen is than its surroundings on its weakest fifth of rays
# score   0 to 1, from the weights in the profile; 0 when the diameter is outside the limits
# Grey differences are in robust SD of the frame's in-cell grey.
our @FEATURES = qw(edge rim_rays rim_diam_nm rim_aspect rim_rough rim_halo rim_rise rim_halo_nm core_dark rim_score
    lum_rays lum_diam_nm lum_aspect lum_rough lum_weak lum_score);
use constant RIM => qw(rim_rays rim_aspect rim_rough rim_halo rim_rise);
use constant LUM => qw(lum_rays lum_aspect lum_rough lum_weak);
use constant NEED => ('px_per_um', 'diam_min_nm', 'diam_max_nm', 'rim_base', (map { "${_}_w" } RIM), 'rim_min',
    'lum_base', (map { "${_}_w" } LUM), 'lum_min', 'mature_min');

sub load_profile ($file) { return TEMMito::Lamellar::load_profile($file, NEED) }

my @COS = map { cos(2 * PI * $_ / NRAY) } 0 .. NRAY - 1;
my @SIN = map { sin(2 * PI * $_ / NRAY) } 0 .. NRAY - 1;

sub _min ($a, $b) { return $a < $b ? $a : $b }
sub _max ($a, $b) { return $a > $b ? $a : $b }
sub _sum (@v) { my $s = 0; $s += $_ for @v; return $s }
sub _q ($q, @v) { return (sort { $a <=> $b } @v)[ int($q * $#v) ] }
sub _med (@v) { return _q(0.5, @v) }
sub _snap ($v) { my $s = $v * 1e6 + 0.5; my $i = int $s; $i-- if $i > $s; return $i / 1e6 }
sub _min_in ($p, $a, $b) { my $m = $p->[$a]; for my $i ($a .. $b) { $m = $p->[$i] if $p->[$i] < $m } return $m }

# Grey in robust SD of the in-cell grey of the smoothed frame, 0 at the in-cell median.
sub granule_context ($im, $cell, $p) {
    my $s = TEMMito::Lamellar::box_blur($im, SMOOTH);
    my $v = (defined $cell ? $s->where($cell > 127) : $s->flat)->qsort;
    my $n = $v->nelem or die "no in-cell pixel\n";
    my $mid = $v->at(int(0.5 * ($n - 1)));
    my $dev = abs($v - $mid)->qsort;
    my $sd  = 1.4826 * $dev->at(int(0.5 * ($n - 1)));
    die "the frame has no spread of grey in the cell\n" unless $sd > 0;
    return { w => $im->dim(0), h => $im->dim(1), sd => $sd, z => (($s - $mid) / $sd)->sever };
}

# One list of NR samples per ray, each averaged with its two neighbours. Beyond the frame the
# edge pixel is repeated. Samples are rounded to 1e-6 SD, so that a stretch of saturated white
# is truly flat and its first sample is the peak in both languages.
sub _polar ($ctx, $cx, $cy) {
    my ($w, $h) = $ctx->@{qw(w h)};
    my $r = sequence(double, NR);
    my $x = ($cx + pdl(double, \@COS)->dummy(0, NR) * $r)->clip(0, $w - 1);
    my $y = ($cy + pdl(double, \@SIN)->dummy(0, NR) * $r)->clip(0, $h - 1);
    my $x0 = $x->floor->clip(0, $w - 2)->long;
    my $y0 = $y->floor->clip(0, $h - 2)->long;
    my ($fx, $fy) = ($x - $x0, $y - $y0);
    my $im = $ctx->{z};
    my $v = (1 - $fx) * (1 - $fy) * $im->index2d($x0, $y0) + $fx * (1 - $fy) * $im->index2d($x0 + 1, $y0)
          + (1 - $fx) * $fy * $im->index2d($x0, $y0 + 1) + $fx * $fy * $im->index2d($x0 + 1, $y0 + 1);
    my $raw = $v->unpdl;
    return [ map { my ($l, $c, $n) = ($raw->[ ($_ - 1) % NRAY ], $raw->[$_], $raw->[ ($_ + 1) % NRAY ]);
        [ map { _snap(($l->[$_] + $c->[$_] + $n->[$_]) / 3) } 0 .. NR - 1 ] } 0 .. NRAY - 1 ];
}

sub _last_up ($p, $from, $to, $lev) {
    for (my $r = $to - 1; $r >= $from; $r--) {
        return $r + ($lev - $p->[$r]) / ($p->[ $r + 1 ] - $p->[$r]) if $p->[$r] < $lev && $p->[ $r + 1 ] >= $lev;
    }
    return undef;
}
sub _first_up ($p, $from, $to, $lev) {
    for my $r ($from .. $to - 1) {
        return $r + ($lev - $p->[$r]) / ($p->[ $r + 1 ] - $p->[$r]) if $p->[$r] < $lev && $p->[ $r + 1 ] >= $lev;
    }
    return undef;
}
sub _first_down ($p, $from, $to, $lev) {
    for my $r ($from .. $to - 1) {
        return $r + ($p->[$r] - $lev) / ($p->[$r] - $p->[ $r + 1 ]) if $p->[$r] >= $lev && $p->[ $r + 1 ] < $lev;
    }
    return undef;
}

# Rim radius from the mean profile: of the peaks that stand out on both sides, the innermost
# whose weaker side is at least half the best.
sub _peak ($mean, $tau) {
    my $inner = $mean->[0];
    my @cand;
    for my $r (1 .. RMAX) {
        $inner = $mean->[$r] if $mean->[$r] < $inner;
        next if $r < RMIN;
        my $top = 1;
        for my $d (-3 .. 3) { if ($mean->[ $r + $d ] > $mean->[$r]) { $top = 0; last } }
        next unless $top;
        my $up = $mean->[$r] - $inner;
        my $dn = $mean->[$r] - _min_in($mean, $r, _min(NR - 1, $r + REACH));
        push @cand, [ $r, $up, $dn, _min($up, $dn) ] if $up >= $tau && $dn >= $tau;
    }
    return unless @cand;
    my $best = 0;
    for (@cand) { $best = $_->[3] if $_->[3] > $best }
    for (@cand) { return @$_[ 0 .. 2 ] if $_->[3] >= 0.5 * $best }
    return;
}

# Solve a small linear system by elimination with partial pivoting.
sub _solve ($A, $b) {
    my $n = @$b;
    my @m = map { [ $A->[$_]->@*, $b->[$_] ] } 0 .. $n - 1;
    for my $i (0 .. $n - 1) {
        my $k = $i;
        for my $j ($i + 1 .. $n - 1) { $k = $j if abs($m[$j][$i]) > abs($m[$k][$i]) }
        @m[ $i, $k ] = @m[ $k, $i ];
        for my $j ($i + 1 .. $n - 1) {
            my $f = $m[$j][$i] / $m[$i][$i];
            $m[$j][$_] -= $f * $m[$i][$_] for $i .. $n;
        }
    }
    my @x = (0) x $n;
    for (my $i = $n - 1; $i >= 0; $i--) {
        my $s = $m[$i][$n];
        $s -= $m[$i][$_] * $x[$_] for $i + 1 .. $n - 1;
        $x[$i] = $s / $m[$i][$i];
    }
    return \@x;
}

my %BASIS;
sub _basis ($order) {
    return $BASIS{$order} //= [ map { my $t = 2 * PI * $_ / NRAY; [ 1, map { (cos($_ * $t), sin($_ * $t)) } 1 .. $order ] } 0 .. NRAY - 1 ];
}
sub _dot ($a, $b) { my $s = 0; $s += $a->[$_] * $b->[$_] for 0 .. $#$a; return $s }

# A smooth closed outline from ray radii that may be missing: outliers against the running
# median go, then a Fourier series is fitted with Huber weights. Returns radii, share of rays
# kept, and the mean distance of the kept radii from the fit over the median radius.
sub _tidy ($rad, $order) {
    my @r = @$rad;
    my $n0 = grep { defined } @r;
    return (undef, $n0 / NRAY, 0) if $n0 < 0.4 * NRAY;
    for (1 .. 2) {
        my @keep = @r;
        for my $i (grep { defined $r[$_] } 0 .. NRAY - 1) {
            my $m = _med(grep { defined } map { $r[ ($i + $_) % NRAY ] } -6 .. 6);
            $keep[$i] = undef if abs($r[$i] - $m) > 0.30 * $m + 2;
        }
        @r = @keep;
    }
    my @idx = grep { defined $r[$_] } 0 .. NRAY - 1;
    return (undef, @idx / NRAY, 0) if @idx < 0.4 * NRAY;
    my $B = _basis($order);
    my $k = 2 * $order + 1;
    my $med = _med(@r[@idx]);
    my $c = 1.5 + 0.03 * $med;
    my @w = (1) x @idx;
    my $coef;
    for (1 .. 5) {
        my @A = map { [ (0) x $k ] } 1 .. $k;
        my @b = (0) x $k;
        for my $j (0 .. $#idx) {
            my ($row, $y, $w) = ($B->[ $idx[$j] ], $r[ $idx[$j] ], $w[$j]);
            for my $u (0 .. $k - 1) {
                my $wu = $w * $row->[$u];
                $b[$u] += $wu * $y;
                $A[$u][$_] += $wu * $row->[$_] for $u .. $k - 1;
            }
        }
        for my $u (0 .. $k - 1) {
            $A[$_][$u] = $A[$u][$_] for $u + 1 .. $k - 1;
            $A[$u][$u] += 0.1 * int(($u + 1) / 2)**2;
        }
        $coef = _solve(\@A, \@b);
        @w = map { my $e = abs(_dot($B->[$_], $coef) - $r[$_]); $e <= $c ? 1 : $c / $e } @idx;
    }
    my @fit = map { _min(1.6 * $med, _max(0.5 * $med, _dot($_, $coef))) } @$B;
    return (\@fit, @idx / NRAY, _sum(map { abs($fit[$_] - $r[$_]) } @idx) / @idx / $med);
}

sub _contour ($cx, $cy, $rad) { return [ map { [ $cx + $rad->[$_] * $COS[$_], $cy + $rad->[$_] * $SIN[$_] ] } 0 .. NRAY - 1 ] }

sub _cast ($ctx, $cx, $cy, $mode) {
    my $P = _polar($ctx, $cx, $cy);
    my $back   = _q(0.35, map { my $p = $_; map { $p->[$_] } map { 85 + 4 * $_ } 0 .. 9 } @$P);
    my $centre = _med(map { $_->[2] } @$P);
    my (@rv, @rc);
    my $halo = 0;
    if ($mode eq 'lumen') {
        return undef if $centre - $back < 1;
        my $half = ($centre + $back) / 2;
        @rv = map { $_->[0] >= $half ? _first_down($_, 0, NR - 2, $half) : undef } @$P;
    }
    else {
        my @mean = (0) x NR;
        for my $p (@$P) { $mean[$_] += $p->[$_] for 0 .. NR - 1 }
        $_ /= NRAY for @mean;
        my ($rh, $up, $dn) = _peak(\@mean, 0.25);
        my $dark = $back - $centre >= 1;
        return undef unless defined $rh || $dark;
        my ($lo, $hi, $reach) = defined $rh ? (_max(RMIN, int(0.6 * $rh) - 3), _min(NR - 3, int(1.5 * $rh) + 3), _min(REACH, _max(12, int(0.8 * $rh)))) : ();
        for my $p (@$P) {
            my ($a, $b);
            if (defined $rh) {
                my $pk = $lo;
                for my $r ($lo .. $hi) { $pk = $r if $p->[$r] > $p->[$pk] }
                my $c = _med(@$p[ 0 .. _max(2, int($pk / 3)) ]);
                my $inside = !($pk == $hi && $p->[ $hi + 1 ] > $p->[$hi]);
                if ($inside && $p->[$pk] - $c >= 0.35 * $up && $p->[$pk] - _min_in($p, $pk, _min(NR - 1, $pk + REACH)) >= 0.35 * $dn) {
                    my $trough = _min_in($p, $pk, _min(NR - 1, $pk + $reach));
                    my $a1 = _last_up($p, 0, $pk, ($c + $p->[$pk]) / 2);
                    my $b1 = _first_down($p, $pk, _min(NR - 2, $pk + $reach), ($p->[$pk] + $trough) / 2);
                    if (defined $a1 && defined $b1) { ($a, $b) = ($a1, $b1); $halo++ }
                }
            }
            if (!defined $b && $dark) {      # no halo on this ray: the edge of the dark body
                my $half = ($centre + $back) / 2;
                my $e = $p->[0] < $half ? _first_up($p, 0, RMAX, $half) : undef;
                ($a, $b) = ($e, $e) if defined $e;
            }
            push @rc, $a;
            push @rv, $b;
        }
    }
    my ($tv, $fv, $rough) = _tidy(\@rv, $mode eq 'lumen' ? 3 : 2);
    return undef unless $tv;
    my ($tc) = $mode eq 'lumen' ? (undef) : _tidy(\@rc, 2);
    $tc //= [ @$tv ];
    $tc->[$_] = $tv->[$_] for grep { $tc->[$_] > $tv->[$_] } 0 .. NRAY - 1;
    return { cx => $cx, cy => $cy, P => $P, rv => $tv, rc => $tc, rays => $fv, rough => $rough, halo => $halo / NRAY };
}

# Outline in one mode, moving to the middle of the outline up to three times.
sub trace ($ctx, $x, $y, $mode, $p) {
    my ($cx, $cy, $best) = ($x, $y);
    for (0 .. 3) {
        my $o = _cast($ctx, $cx, $cy, $mode) // last;
        $o->{contour} = _contour($cx, $cy, $o->{rv});
        $o->{shape}   = TEMMito::Mito::contour($o->{contour}, $p->{px_per_um});
        $best = $o;
        my ($nx, $ny) = $o->{shape}->@{qw(x y)};
        last if sqrt(($nx - $x)**2 + ($ny - $y)**2) > 0.8 * _med($o->{rv}->@*) + 10;
        my $step = sqrt(($nx - $cx)**2 + ($ny - $cy)**2);
        ($cx, $cy) = ($nx, $ny);
        last if $step < 0.5;
    }
    return $best;
}

sub _at ($p, $r) { $r = _max(0, _min(NR - 1, int($r + 0.5))); return $p->[$r] }
sub _band ($p, $a, $b) {      # mean of 5 samples evenly over [a, b]
    my $s = 0; $s += _at($p, $a + ($b - $a) * $_ / 4) for 0 .. 4; return $s / 5;
}
sub _top ($p, $a, $b) { my $m = _at($p, $a); for (1 .. 6) { my $v = _at($p, $a + ($b - $a) * $_ / 6); $m = $v if $v > $m } return $m }

sub _common ($f, $pre, $o) {
    my $s = $o->{shape};
    $f->{"${pre}_rays"}    = $o->{rays};
    $f->{"${pre}_diam_nm"} = 2000 * sqrt($s->{area_um2} / PI);
    $f->{"${pre}_aspect"}  = $s->{aspect};
    $f->{"${pre}_rough"}   = $o->{rough};
}

# Features at the point x, y in frame pixels. An outline that was not found leaves its features 0.
sub features ($ctx, $x, $y, $p) {
    my %f = map { $_ => 0 } @FEATURES;
    if ($x < GUARD || $y < GUARD || $x > $ctx->{w} - 1 - GUARD || $y > $ctx->{h} - 1 - GUARD) { $f{edge} = 1; return \%f }
    my $fits = sub ($pre) { $f{"${pre}_diam_nm"} >= $p->{diam_min_nm} && $f{"${pre}_diam_nm"} <= $p->{diam_max_nm} };
    my $score = sub ($pre, @use) {
        return 0 unless $fits->($pre);
        my $s = $p->{"${pre}_base"};
        $s += $p->{"${_}_w"} * $f{$_} for @use;
        return 1 / (1 + exp(-$s));
    };
    if (my $o = trace($ctx, $x, $y, 'rim', $p)) {
        _common(\%f, 'rim', $o);
        my (@core, @top, @out);
        for my $i (0 .. NRAY - 1) {
            my ($q, $rc, $rv) = ($o->{P}[$i], $o->{rc}[$i], $o->{rv}[$i]);
            push @core, _band($q, 0, 0.7 * $rc);
            push @top,  _top($q, $rc, $rv);
            push @out,  _band($q, $rv + 8, $rv + 30);
        }
        my $core = _med(@core);
        my $inner = TEMMito::Mito::contour(_contour($o->{cx}, $o->{cy}, $o->{rc}), $p->{px_per_um});
        $f{rim_halo}    = $o->{halo};
        $f{rim_rise}    = _med(map { $_ - $core } @top);
        $f{rim_halo_nm} = ($f{rim_diam_nm} - 2000 * sqrt($inner->{area_um2} / PI)) / 2;
        $f{core_dark}   = _med(@out) - _q(0.2, @core);
        $f{rim_score}   = $score->('rim', RIM);
    }
    if (my $o = trace($ctx, $x, $y, 'lumen', $p)) {
        _common(\%f, 'lum', $o);
        my (@in, @out);
        for my $i (0 .. NRAY - 1) {
            my ($q, $rv) = ($o->{P}[$i], $o->{rv}[$i]);
            push @in,  _band($q, 0, 0.7 * $rv);
            push @out, _band($q, $rv + 8, $rv + 30);
        }
        my $in = _med(@in);
        $f{lum_weak}    = _q(0.2, map { $in - $_ } @out);
        $f{lum_score}   = $score->('lum', LUM);
    }
    return \%f;
}

# The rule. A call ending in '?' says "read this one by eye"; it is not an identification.
# Where both outlines pass, the one further above its cutoff decides.
sub classify ($f, $p) {
    return 'edge' if $f->{edge};
    my $rim = $f->{rim_score} > 0 && $f->{rim_score} >= $p->{rim_min};
    my $lum = $f->{lum_score} > 0 && $f->{lum_score} >= $p->{lum_min};
    return 'not' unless $rim || $lum;
    return 'empty?' if $lum && (!$rim || $f->{lum_score} - $p->{lum_min} > $f->{rim_score} - $p->{rim_min});
    return $f->{core_dark} >= $p->{mature_min} ? 'mature?' : 'immature?';
}

1;
