package TEMMito::Lamellar;
# Written rule for the INS-1E 4000x dark-body classes. It is a screen: it says which bodies
# have to be read by eye, the same way in every frame. It does not count lamellar bodies.
# The Scala port, scala/src/main/scala/temmitomacro/Lamellar.scala, does the same arithmetic
# in the same order; scripts/compare-pdl-scala-lamellar.sh holds the two together. The
# cutoffs are in the profile file; the outline and line-filter geometry is here, in pixels.
use v5.44;
use warnings;
use Exporter qw(import);
use Path::Tiny qw(path);
use PDL;
use PDL::Image2D qw(conv2d);

our @EXPORT_OK = qw(load_profile number box_blur frame_context trace_outline polar_mask speckle line_filter line_crest features classify);

use constant PI   => 3.141592653589793;
use constant NRAY => 72;      # outline rays

use constant NEED => qw(px_per_um black_q cyto_q interior line_snr line_flank_u turns_min min_speckle sat_u dark_u);

# The outline tracer's three cutoffs, in the grey levels of the file and not on the frame's own
# scale. A profile may give them; these are the values the 16-bit HT7800 frames were traced with.
use constant EDGE => { edge_rise => 1800, edge_rise_far => 2500, edge_slack => 800 };

# A plain decimal number, by the same test as Frames.scala. Perl would read "O.3" as 0 and go
# on, and then every body reaches turns_min.
sub number ($text, $what) {
    die "$what is not a number: " . ($text // '') . "\n"
        unless defined $text && $text =~ /^[+-]?(?:[0-9]+\.?[0-9]*|\.[0-9]+)(?:[eE][+-]?[0-9]+)?\z/;
    return $text + 0;
}

sub load_profile ($file, @need) {
    @need = NEED unless @need;
    die "no profile $file\n" unless -f $file;
    my %p;
    for my $line (path($file)->lines_utf8({ chomp => 1 })) {
        next if $line =~ /^\s*(?:#|$)/;
        my ($k, $v) = $line =~ /^\s*(\w+)\s*=\s*(\S+)\s*$/ or die "bad profile line: $line\n";
        $p{$k} = number($v, "profile $file: $k");
    }
    my @missing = grep { !defined $p{$_} } @need;
    die "profile $file lacks: @missing\n" if @missing;
    return \%p;
}

# Mean over a (2r+1) square. Sums stay whole numbers in double precision, so any order of
# addition gives the same value. Outside the image the image is mirrored about its border: the
# first pixel outside is the edge pixel again, the second is the one next to it.
sub box_blur ($im, $r) {
    my $k = 2 * $r + 1;
    my $s = conv2d($im->double, ones(double, $k, 1), { Boundary => 'Reflect' });
    return conv2d($s, ones(double, 1, $k), { Boundary => 'Reflect' }) / ($k * $k);
}

# Grey values are read on each frame's own scale: 0 is the blackest in-cell grey,
# 1 is the in-cell median, which is cytoplasm.
sub frame_context ($im, $cell, $p) {
    my $d = $im->double;
    my $v = (defined $cell ? $d->where($cell > 127) : $d->flat)->qsort;
    my $n = $v->nelem or die "no in-cell pixel\n";
    my ($black, $cyto) = map { $v->at(int($p->{$_} * ($n - 1))) } qw(black_q cyto_q);
    $cyto = $black + 1 if $cyto <= $black;
    return { w => $im->dim(0), h => $im->dim(1), black => $black, cyto => $cyto,
             fine => box_blur($d, 1), blur => box_blur($d, 2) };
}

# --- outline: the tracing used for the saved lamellar masks (segment_accepted.pl) ---

sub _otsu ($crop) {
    my $s = $crop->flat->qsort;
    my $n = $s->nelem;
    my ($best, $best_var) = ($s->at(int(0.5 * ($n - 1))), -1);
    for my $q (20 .. 80) {
        my $t  = $s->at(int(($q / 100) * ($n - 1)));
        my $lo = $crop->where($crop <= $t);
        my $n0 = $lo->nelem;
        next if $n0 < 8 || $n - $n0 < 8;
        my $w0 = $n0 / $n;
        my $d  = $lo->avg - $crop->where($crop > $t)->avg;
        my $var = $w0 * (1 - $w0) * $d * $d;
        ($best_var, $best) = ($var, $t) if $var > $best_var;
    }
    return $best;
}

# bilinear samples at coordinate ndarrays; samples outside the safe area are BAD
sub _bilin ($im, $x, $y) {
    my ($w, $h) = $im->dims;
    my $bad = ($x < 1) | ($y < 1) | ($x >= $w - 2) | ($y >= $h - 2);
    my $xs = $x->copy; $xs->where($bad) .= 1;
    my $ys = $y->copy; $ys->where($bad) .= 1;
    my ($x0, $y0) = ($xs->long, $ys->long);
    my ($fx, $fy) = ($xs - $x0, $ys - $y0);
    my $v = (1 - $fx) * (1 - $fy) * $im->index2d($x0, $y0) + $fx * (1 - $fy) * $im->index2d($x0 + 1, $y0)
          + (1 - $fx) * $fy * $im->index2d($x0, $y0 + 1) + $fx * $fy * $im->index2d($x0 + 1, $y0 + 1);
    return $v->setbadif($bad);
}

sub _rays ($crop, $cx, $cy, $rmax) {
    my $ang = -(PI) + (2 * PI) * sequence(double, NRAY) / NRAY;
    my $r   = sequence(double, $rmax + 1);
    my $v   = _bilin($crop, $cx + cos($ang)->dummy(0, $rmax + 1) * $r, $cy + sin($ang)->dummy(0, $rmax + 1) * $r);
    return map { my $row = $v->slice(":,($_)"); $row->nbad ? undef : [ $row->list ] } 0 .. NRAY - 1;
}

sub _rise_at ($p, $r) {
    return undef if $r < 5 || $r + 3 > $#$p;
    return ($p->[ $r + 1 ] + $p->[ $r + 2 ] + $p->[ $r + 3 ]) / 3 - ($p->[ $r - 3 ] + $p->[ $r - 2 ] + $p->[ $r - 1 ]) / 3;
}

sub _peak_radius ($p, $rlo, $rhi, $cut = undef, $slack = 0) {
    my ($best_r, $best) = (undef, -1e9);
    for my $r ($rlo .. $rhi) {
        my $rise = _rise_at($p, $r) // next;
        if (defined $cut) {
            next unless ($p->[ $r - 3 ] + $p->[ $r - 2 ] + $p->[ $r - 1 ]) / 3 < $cut
                     && ($p->[ $r + 1 ] + $p->[ $r + 2 ] + $p->[ $r + 3 ]) / 3 > $cut - $slack;
        }
        ($best, $best_r) = ($rise, $r) if $rise > $best;
    }
    return ($best_r, $best);
}

sub _median (@v) { return (sort { $a <=> $b } @v)[ int(@v / 2) ] }

sub _circ_median ($v, $half) {
    my $n = @$v;
    return [ map { my $i = $_;
        my @w = grep { defined } map { $v->[ ($i + $_) % $n ] } -$half .. $half;
        @w < 3 ? undef : _median(@w) } 0 .. $n - 1 ];
}

sub _fill_missing ($v) {
    my $n = @$v;
    my @out = @$v;
    for my $i (grep { !defined $v->[$_] } 0 .. $n - 1) {
        my ($dl) = grep { defined $v->[ ($i - $_) % $n ] } 1 .. $n - 1;
        my ($dr) = grep { defined $v->[ ($i + $_) % $n ] } 1 .. $n - 1;
        return undef unless defined $dl && defined $dr;
        $out[$i] = ($v->[ ($i - $dl) % $n ] * $dr + $v->[ ($i + $dr) % $n ] * $dl) / ($dl + $dr);
    }
    return \@out;
}

sub _ray_limit ($cx, $cy, $ang, $rhi, $req, $nbs) {
    my ($dx, $dy) = (cos $ang, sin $ang);
    for my $nb (@$nbs) {
        my ($vx, $vy) = ($nb->{x} - $cx, $nb->{y} - $cy);
        my $dist = sqrt($vx * $vx + $vy * $vy);
        next if $dist < 8 || ($vx * $dx + $vy * $dy) / $dist < cos(32 * PI / 180);
        my $cap = $dist - 1.20 * $nb->{req} - 3;
        next if $cap < 1.10 * $req;
        $rhi = $cap if $cap < $rhi;
    }
    return $rhi;
}

sub _trace_body ($crop, $cx, $cy, $req, $nbs, $cut, $e) {
    my ($cw, $ch) = $crop->dims;
    my $rmax = int(0.48 * ($cw < $ch ? $cw : $ch));
    my @prof = _rays($crop, $cx, $cy, $rmax);
    my $rlo  = int(0.72 * $req); $rlo = 12 if $rlo < 12;
    my (@peaks, @lim);
    for my $k (0 .. NRAY - 1) {
        my $ang = -(PI) + (2 * PI) * $k / NRAY;
        my $rhi = _ray_limit($cx, $cy, $ang, int(1.85 * $req), $req, $nbs);
        $rhi = $rmax - 4 if $rhi > $rmax - 4;
        push @lim, $rhi;
        my $p = $prof[$k];
        if (!$p || $rhi <= $rlo) { push @peaks, undef; next }
        my ($pr, $rise) = _peak_radius($p, $rlo, $rhi, $cut, $e->{edge_slack});
        ($pr, $rise) = _peak_radius($p, $rlo, $rhi) if !defined $pr || $rise < $e->{edge_rise};
        push @peaks, $rise > $e->{edge_rise} ? $pr : undef;
    }
    my @pv = grep { defined } @peaks;
    return (undef, scalar @pv) if @pv < 36;
    my $coarse = _median(@pv);
    my @raw;
    for my $k (0 .. NRAY - 1) {
        my ($p, $edge) = ($prof[$k], $peaks[$k]);
        if ($p && defined $edge && $edge < 0.84 * $coarse) {
            my $bhi = int(1.18 * $coarse); $bhi = $lim[$k] if $bhi > $lim[$k];
            if ($bhi > $edge + 6) {
                my ($pr, $rise) = _peak_radius($p, $edge + 6, $bhi, $cut, $e->{edge_slack});
                ($pr, $rise) = _peak_radius($p, $edge + 6, $bhi) if !defined $pr;
                my $here = _rise_at($p, $edge) // 0;
                $edge = $pr if defined $pr && $rise > $e->{edge_rise_far} && $rise > 0.70 * $here;
            }
        }
        push @raw, $edge;
    }
    my $found = grep { defined } @raw;
    return (undef, $found) if $found < 48;
    my $filled = _fill_missing(\@raw) // return (undef, $found);
    return (_circ_median(_circ_median($filled, 3), 2), $found);
}

sub _snap_in ($crop, $cx, $cy, $radii, $rmax) {
    my ($w, $h) = $crop->dims;
    my $at = sub ($x, $y) {
        return undef if $x < 1 || $y < 1 || $x >= $w - 2 || $y >= $h - 2;
        my ($x0, $y0) = (int $x, int $y);
        my ($fx, $fy) = ($x - $x0, $y - $y0);
        return (1 - $fx) * (1 - $fy) * $crop->at($x0, $y0) + $fx * (1 - $fy) * $crop->at($x0 + 1, $y0)
             + (1 - $fx) * $fy * $crop->at($x0, $y0 + 1) + $fx * $fy * $crop->at($x0 + 1, $y0 + 1);
    };
    my @out;
    for my $k (0 .. NRAY - 1) {
        my $r   = $radii->[$k];
        my $ang = -(PI) + (2 * PI) * $k / NRAY;
        my ($dx, $dy) = (cos $ang, sin $ang);
        my $w0 = int(0.42 * $r); $w0 = 6 if $w0 < 6;
        my @wall = grep { defined } map { $at->($cx + $dx * $_, $cy + $dy * $_) } $w0 .. int(0.72 * $r);
        my $cr   = $r + 8 > $rmax ? $rmax : $r + 8;
        my $cyto = $at->($cx + $dx * $cr, $cy + $dy * $cr);
        if (!@wall || !defined $cyto) { push @out, $r; next }
        my $cut = 0.5 * (_median(@wall) + $cyto);
        my $rr  = $r;
        while ($rr > 0.72 * $r) {
            my $v = $at->($cx + $dx * $rr, $cy + $dy * $rr);
            last unless defined $v && $v > $cut;
            $rr -= 1;
        }
        push @out, $rr;
    }
    my $smooth = _circ_median(\@out, 2);
    my @clip = map { my $i = $_;
        my $local = _median(map { $smooth->[ ($i + $_) % NRAY ] } -8 .. 8);
        $smooth->[$i] > $local + 4 ? $local : $smooth->[$i] } 0 .. NRAY - 1;
    return _circ_median(\@clip, 1);
}

# outline radius at each angle ndarray, linear between rays
sub _radius_at ($radii, $ang) {
    my $t  = ($ang + PI) / (2 * PI) * @$radii;
    my $i0 = $t->long;
    my $f  = $t - $i0;
    my $rv = pdl(double, $radii);
    return (1 - $f) * $rv->index($i0 % @$radii) + $f * $rv->index(($i0 + 1) % @$radii);
}

sub polar_mask ($cw, $ch, $cx, $cy, $radii, $scale = 1) {
    my $dx = xvals(double, $cw, $ch) - $cx;
    my $dy = yvals(double, $cw, $ch) - $cy;
    return sqrt($dx * $dx + $dy * $dy) <= $scale * _radius_at($radii, atan2($dy, $dx));
}

# c: { x, y, diam_um }. nbs: neighbouring candidates in frame coordinates, { x, y, req }.
sub trace_outline ($ctx, $c, $nbs, $p) {
    my %e = map { $_ => $p->{$_} // EDGE->{$_} } keys EDGE->%*;
    # An outline point is a rise of more than edge_rise grey levels. Where the whole frame spans
    # no more than that, as an 8-bit frame does, every body would come out untraced.
    $ctx->{span} //= $ctx->{blur}->max - $ctx->{blur}->min;
    die sprintf("the frame's greys span %.0f levels, no more than edge_rise (%.0f): no outline can be traced. "
        . "The tracer's cutoffs are for 16-bit frames.\n", $ctx->{span}, $e{edge_rise}) if $ctx->{span} <= $e{edge_rise};
    # A point that is not in the frame has nothing round it to trace. Pixel centres are whole
    # numbers, so the frame reaches half a pixel beyond the first and the last of them.
    return { traced => 0, found => 0 }
        if $c->{x} < -0.5 || $c->{y} < -0.5 || $c->{x} > $ctx->{w} - 0.5 || $c->{y} > $ctx->{h} - 0.5;
    my $req = $c->{diam_um} * $p->{px_per_um} / 2; $req = 30 if $req < 30;
    my $rad = int($req * 2.8 + 24);
    my ($x0, $y0) = map { my $v = int($_ - $rad); $v < 0 ? 0 : $v } $c->{x}, $c->{y};
    my $x1 = int($c->{x} + $rad); $x1 = $ctx->{w} - 1 if $x1 > $ctx->{w} - 1;
    my $y1 = int($c->{y} + $rad); $y1 = $ctx->{h} - 1 if $y1 > $ctx->{h} - 1;
    my $crop = $ctx->{blur}->slice("$x0:$x1,$y0:$y1")->sever;
    my ($cw, $ch) = $crop->dims;
    my $cut = _otsu($crop);
    my @nb  = map { +{ x => $_->{x} - $x0, y => $_->{y} - $y0, req => $_->{req} } }
        grep { sqrt(($_->{x} - $c->{x})**2 + ($_->{y} - $c->{y})**2) <= 280 } @$nbs;
    my ($cx, $cy) = ($c->{x} - $x0, $c->{y} - $y0);
    my %o = (x0 => $x0, y0 => $y0, cw => $cw, ch => $ch, traced => 0, blur => $crop);
    my ($radii, $found) = _trace_body($crop, $cx, $cy, $req, \@nb, $cut, \%e);
    return { %o, found => $found } unless $radii;
    my $idx = which(polar_mask($cw, $ch, $cx, $cy, $radii));
    if ($idx->nelem >= 20) {
        # whole pixels, as the saved masks were made
        my $nx = int(($idx % $cw)->daverage->sclr);
        my $ny = int(($idx / $cw)->daverage->sclr);
        if (sqrt(($nx - $cx)**2 + ($ny - $cy)**2) <= 6) {
            my ($r2, $f2) = _trace_body($crop, $nx, $ny, $req, \@nb, $cut, \%e);
            ($radii, $found, $cx, $cy) = ($r2, $f2, $nx, $ny) if $r2;
        }
    }
    $radii = _snap_in($crop, $cx, $cy, $radii, int(0.48 * ($cw < $ch ? $cw : $ch)));
    return { %o, traced => 1, found => $found, cx => $cx, cy => $cy, radii => $radii };
}

# --- lamellar evidence ---

sub _round ($v) { return $v < 0 ? -int(-$v + 0.5) : int($v + 0.5) }

# Thin bright lines with a darker flank on each side, followed along the line. At each pixel
# and each of 16 directions, 11 samples along 21 px are averaged on the line and on both
# flanks, 4 px away; the strength is line minus the brighter flank, so the edge of a pale
# core scores nothing. Pixels at the crest across the line, inside $LINE_IN of the outline,
# are returned: strength over the body's own speckle, with the grey of the brighter flank.
use constant { LINE_DIRS => 16, LINE_HALF => 10, LINE_GAP => 4, LINE_IN => 0.92, PAD => 20 };

sub line_crest ($ctx, $o, $p) {
    my ($cx, $cy, $radii) = $o->@{qw(cx cy radii)};
    my $m  = int((sort { $b <=> $a } @$radii)[0]) + 3;
    my ($x0, $y0) = map { my $v = int($_) - $m; $v < 0 ? 0 : $v } $cx, $cy;
    my $x1 = int($cx) + $m; $x1 = $o->{cw} - 1 if $x1 > $o->{cw} - 1;
    my $y1 = int($cy) + $m; $y1 = $o->{ch} - 1 if $y1 > $o->{ch} - 1;
    my ($w, $h) = ($x1 - $x0 + 1, $y1 - $y0 + 1);
    my $fine = $ctx->{fine}->slice(($o->{x0} + $x0) . ':' . ($o->{x0} + $x1) . ',' . ($o->{y0} + $y0) . ':' . ($o->{y0} + $y1))->sever;
    my $span = $ctx->{cyto} - $ctx->{black};
    my $u    = ($fine - $ctx->{black}) / $span;
    my $speckle = speckle($u, polar_mask($w, $h, $cx - $x0, $cy - $y0, $radii, $p->{interior})) // return ([], [], 1);
    my ($best, $side, $dir, $keep) = line_filter($u);
    my $sel = which($keep & polar_mask($w, $h, $cx - $x0, $cy - $y0, $radii, LINE_IN));
    return ([ ($best->flat->index($sel) / $speckle)->list ], [ $side->flat->index($sel)->list ], $speckle);
}

# Speckle of a grey map from the mixed second difference at 2 px, which smooth lines leave
# near zero. Fine minus blur would count the lamellae as speckle, and a 1 px difference misses
# the noise that neighbouring pixels of these frames share. 0.3 is for white noise after 3x3.
sub speckle ($u, $mask) {
    my $dx  = $u->slice('4:-1,:') - 2 * $u->slice('2:-3,:') + $u->slice('0:-5,:');
    my $dxy = $dx->slice(':,4:-1') - 2 * $dx->slice(':,2:-3') + $dx->slice(':,0:-5');
    my $rough = abs($dxy)->where($mask->slice('2:-3,2:-3'));
    return undef if $rough->nelem < 50;
    my $speckle = 0.3 * 1.4826 * _median($rough->list);
    return $speckle < 1e-6 ? 1e-6 : $speckle;
}

# The line filter over a whole grey map on the cytoplasm = 1 scale. Returns, per pixel, the
# strength and the brighter flank at the best of the 16 directions, that direction, and
# whether the pixel is at the crest across the line; strength and flank are 0 off the crest.
# For dark lines pass 2 - u.
sub line_filter ($u) {
    my ($w, $h) = $u->dims;
    # a cytoplasm-grey margin, so that every shifted view is the same size
    my $view = sub ($im, $dx, $dy) { $im->slice((PAD + $dx) . ':' . (PAD + $dx + $w - 1) . ',' . (PAD + $dy) . ':' . (PAD + $dy + $h - 1)) };
    my $wide = ones(double, $w + 2 * PAD, $h + 2 * PAD);
    (my $mid = $view->($wide, 0, 0)) .= $u;
    my (@resp, @flank);
    my $n = LINE_HALF + 1;
    for my $k (0 .. LINE_DIRS - 1) {
        my ($tx, $ty) = (cos(PI * $k / LINE_DIRS), sin(PI * $k / LINE_DIRS));
        my ($nx, $ny) = (_round(-$ty * LINE_GAP), _round($tx * LINE_GAP));
        my ($c, $l, $r) = map { zeroes(double, $w, $h) } 1 .. 3;
        for my $i (0 .. LINE_HALF) {
            my $s = 2 * $i - LINE_HALF;
            my ($sx, $sy) = (_round($s * $tx), _round($s * $ty));
            $c += $view->($wide, $sx, $sy);
            $l += $view->($wide, $sx + $nx, $sy + $ny);
            $r += $view->($wide, $sx - $nx, $sy - $ny);
        }
        my $side = $l * ($l > $r) + $r * ($l <= $r);
        push @resp, ($c - $side) / $n;
        push @flank, $side / $n;
    }
    my $all  = cat(@resp)->xchg(0, 2)->xchg(1, 2);                       # direction first
    my $dir  = $all->maximum_ind;
    my $keep = zeroes(byte, $w, $h);
    my ($best, $side) = map { zeroes(double, $w, $h) } 1 .. 2;
    for my $k (0 .. LINE_DIRS - 1) {
        my ($nx, $ny) = (_round(-sin(PI * $k / LINE_DIRS)), _round(cos(PI * $k / LINE_DIRS)));
        my $q = zeroes(double, $w + 2 * PAD, $h + 2 * PAD) - 9;
        (my $in = $view->($q, 0, 0)) .= $resp[$k];
        my $crest = ($dir == $k) & ($resp[$k] >= $view->($q, $nx, $ny)) & ($resp[$k] > $view->($q, -$nx, -$ny));
        $keep |= $crest;
        $best += $resp[$k] * $crest;
        $side += $flank[$k] * $crest;
    }
    return ($best, $side, $dir, $keep);
}

sub features ($ctx, $c, $nbs, $p) {
    my $o   = trace_outline($ctx, $c, $nbs, $p);
    my $req = $c->{diam_um} * $p->{px_per_um} / 2;
    my %f   = (found => $o->{found}, traced => 0, edge => 0, area_px => 0, diam_um => 0, aspect => 0,
               u_mean => 0, speckle => 0, turns => 0);
    my $outside = sub ($x0, $y0, $x1, $y1) { $x0 < 2 || $y0 < 2 || $x1 > $ctx->{w} - 3 || $y1 > $ctx->{h} - 3 ? 1 : 0 };
    unless ($o->{traced}) {
        $f{edge} = $outside->($c->{x} - $req, $c->{y} - $req, $c->{x} + $req, $c->{y} + $req);
        return \%f;
    }
    my ($cw, $ch) = $o->@{qw(cw ch)};
    my $idx  = which(polar_mask($cw, $ch, $o->@{qw(cx cy radii)}));
    my $area = $idx->nelem;
    return \%f if $area < 400;
    my $gx = ($idx % $cw)->double + $o->{x0};
    my $gy = ($idx / $cw)->double + $o->{y0};
    $f{edge} = $outside->($gx->min, $gy->min, $gx->max, $gy->max);
    return \%f if $f{edge};
    my ($mx, $my) = ($gx->daverage->sclr, $gy->daverage->sclr);
    my $sxx  = (($gx - $mx)**2)->daverage->sclr + 1 / 12;
    my $syy  = (($gy - $my)**2)->daverage->sclr + 1 / 12;
    my $sxy  = (($gx - $mx) * ($gy - $my))->daverage->sclr;
    my $root = sqrt(($sxx - $syy)**2 + 4 * $sxy**2);
    my ($snr, $flank, $speckle) = line_crest($ctx, $o, $p);
    my $on = grep { $snr->[$_] >= $p->{line_snr} && $flank->[$_] < $p->{line_flank_u} } keys @$snr;
    return { %f, traced => 1, area_px => $area, diam_um => 2 * sqrt($area / PI) / $p->{px_per_um},
             aspect  => sqrt(($sxx + $syy + $root) / ($sxx + $syy - $root)),
             u_mean  => ($o->{blur}->flat->index($idx)->daverage->sclr - $ctx->{black}) / ($ctx->{cyto} - $ctx->{black}),
             speckle => $speckle, turns => $on / (PI * _median($o->{radii}->@*) / 2) };
}

# The rule, first match wins. 'L?' means read it by eye; the rule never says lamellar.
# 'edge', 'untraced' and 'Dsat' mean the rule could not look: read them by eye too.
# Mitochondria are not separated; they come out as D, L? or O.
sub classify ($f, $p) {
    return 'edge'     if $f->{edge};
    return 'untraced' if !$f->{traced};
    return 'Dsat'     if $f->{speckle} < $p->{min_speckle};
    return 'L?'       if $f->{turns} >= $p->{turns_min};
    return 'O'        if $f->{u_mean} > $p->{dark_u};
    return 'Dsat'     if $f->{u_mean} < $p->{sat_u};
    return 'D';
}

1;
