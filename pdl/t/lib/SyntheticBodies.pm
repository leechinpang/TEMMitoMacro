package SyntheticBodies;
# Synthetic 16-bit-range frames holding one dark body whose class is known by construction.
# Nothing here comes from a micrograph; the default noise gives the speckle the real frames
# have (0.012 of the black-to-cytoplasm span).
use v5.44;
use warnings;
use Exporter qw(import);
use PDL;

our @EXPORT_OK = qw(frame mito_frame granule_frame golgi_frame golgi_lines ellipse);

my ($CYTO, $DARK, $PALE) = (30000, 9000, 27000);

# frame(kind => onion|solid|hollow|saturated|none, a =>, b => semi-axes, period => px, noise => sd, seed =>)
sub frame (%o) {
    my ($w, $h) = ($o{size} // 200, $o{size} // 200);
    my ($cx, $cy) = ($o{cx} // $w / 2, $o{cy} // $h / 2);
    my $a = $o{a} // 60;
    my $b = $o{b} // $a;
    srandom($o{seed} // 7);
    my $x = xvals(double, $w, $h) - $cx;
    my $y = yvals(double, $w, $h) - $cy;
    my $rho   = sqrt(($x / $a)**2 + ($y / $b)**2);
    my $depth = (1 - $rho) * ($a < $b ? $a : $b);          # px beneath the outer contour
    my $im = $CYTO * ones(double, $w, $h);
    my $in = $rho <= 1;
    my %paint = (
        solid     => sub { $im->where($in) .= $DARK },
        # clipped to black: no speckle, and only a faint ripple left of whatever was there
        saturated => sub { $im->where($in) .= (300 + 300 * cos($depth / 2))->where($in) },
        hollow    => sub { $im->where($in) .= $DARK; $im->where($rho < 0.62) .= $PALE },
        onion     => sub {
            my $p = $o{period} // 14;
            my $wave = 0.5 + 0.5 * cos(2 * 3.141592653589793 * $depth / $p + 3.141592653589793);  # dark at the wall
            $im->where($in) .= ($DARK + 12000 * $wave)->where($in);
        },
        none => sub { },
    );
    ($paint{ $o{kind} } // die "unknown body $o{kind}\n")->();
    my $noise = grandom(double, $w, $h) * ($o{noise} // 800);
    $noise = $noise * 0.05 if $o{kind} eq 'saturated' && !defined $o{noise};
    my $out = $im + $noise;
    $out->where($in) .= $im->where($in) + 0.05 * $noise->where($in) if $o{kind} eq 'saturated';
    $out->slice('0:9,0:9') .= 300;     # a frame's blackest grey is darker than the body
    return $out->clip(0, 65535)->rint->ushort;
}

sub ellipse ($cx, $cy, $a, $b, $tilt = 0, $n = 40) {
    my $r = $tilt * 3.141592653589793 / 180;
    return [ map { my $t = 2 * 3.141592653589793 * $_ / $n;
        my ($x, $y) = ($a * cos $t, $b * sin $t);
        [ $cx + $x * cos($r) - $y * sin($r), $cy + $x * sin($r) + $y * cos($r) ] } 0 .. $n - 1 ];
}

# One mitochondrion, 300 px frame: a grey elliptic matrix, a dark membrane, and `folds`
# straight dark lines of fold_len px, 14 px apart, at fold_tilt degrees to the long axis.
sub mito_frame (%o) {
    my $n = 300;
    my ($a, $b) = ($o{a} // 90, $o{b} // 45);
    srandom($o{seed} // 11);
    my $x = xvals(double, $n, $n) - $n / 2;
    my $y = yvals(double, $n, $n) - $n / 2;
    my $rho   = sqrt(($x / $a)**2 + ($y / $b)**2);
    my $depth = (1 - $rho) * ($a < $b ? $a : $b);
    my $im = $CYTO * ones(double, $n, $n);
    $im->where($rho <= 1) .= 21000;
    $im->where(abs($depth) < 2) .= 11000;
    my $r = ($o{fold_tilt} // 0) * 3.141592653589793 / 180;
    my $along  = $x * cos($r) + $y * sin($r);
    my $across = -$x * sin($r) + $y * cos($r);
    for my $i (1 .. $o{folds} // 0) {
        my $at = 14 * ($i - (($o{folds} // 0) + 1) / 2);
        $im->where((abs($across - $at) < 1.5) & (abs($along) <= ($o{fold_len} // 80) / 2)) .= 11000;
    }
    $im += grandom(double, $n, $n) * ($o{noise} // 800);
    $im->slice('0:9,0:9') .= 300;
    return $im->clip(0, 65535)->rint->ushort;
}

# One vesicle in the middle of a 320 px frame of mottled cytoplasm (spread about 4000 grey).
# kind: mature (dark core, halo), immature (grey core, halo), empty (lucent lumen), white (lumen
# clipped to white), dense (dark body, no halo), none. r is the radius, core the core's share of it.
sub granule_frame (%o) {
    my $n = 320;
    my ($kind, $r, $core) = ($o{kind} // 'mature', $o{r} // 44, $o{core} // 0.62);
    srandom($o{seed} // 5);
    my ($gx, $gy) = (xvals(double, $n, $n), yvals(double, $n, $n));
    my $im = $CYTO + 4000 * sin($gx / 9 + sin($gy / 13)) * cos($gy / 11) * 2;
    my $d  = sqrt((($gx - $n / 2) / ($o{stretch} // 1))**2 + ($gy - $n / 2)**2);
    my $in = $d <= $r;
    my %fill = (mature => [ 44000, 16000 ], immature => [ 44000, 29000 ], empty => [ 50000, 50000 ],
                white => [ 70000, 70000 ], dense => [ 16000, 16000 ]);
    if ($kind ne 'none') {
        my ($outer, $inner) = ($fill{$kind} // die "unknown vesicle $kind\n")->@*;
        $im->where($in) .= $outer;
        $im->where($d <= $core * $r) .= $inner;
    }
    $im += grandom(double, $n, $n) * 800;
    return $im->clip(0, 65535)->rint->ushort;
}

# A stack of n straight cisternae in the middle of a 500 px frame of mottled cytoplasm: pale lumens
# between dark walls `width` px apart (wall middle to wall middle), `pitch` px between centre lines.
sub golgi_frame (%o) {
    my $n = 500;
    my ($k, $len, $wid, $pitch) = ($o{n} // 4, $o{len} // 240, $o{width} // 16, $o{pitch} // 32);
    srandom($o{seed} // 3);
    my ($gx, $gy) = (xvals(double, $n, $n), yvals(double, $n, $n));
    my $im = $CYTO + 8000 * sin($gx / 9 + sin($gy / 13)) * cos($gy / 11);
    my $r = ($o{tilt} // 0) * 3.141592653589793 / 180;
    my ($x, $y) = ($gx - $n / 2, $gy - $n / 2);
    my $along  = $x * cos($r) + $y * sin($r);
    my $across = -$x * sin($r) + $y * cos($r);
    for my $i (0 .. $k - 1) {
        my $d = abs($across - $pitch * ($i - ($k - 1) / 2));
        my $on = abs($along) <= $len / 2;
        $im->where($on & ($d < $wid / 2)) .= 44000;
        $im->where($on & (abs($d - $wid / 2) < 2)) .= 14000;
    }
    $im += grandom(double, $n, $n) * 800;
    return $im->clip(0, 65535)->rint->ushort;
}

# The centre lines and widths of that stack, as measure-golgi.pl reads them.
sub golgi_lines (%o) {
    my ($k, $len, $wid, $pitch) = ($o{n} // 4, $o{len} // 240, $o{width} // 16, $o{pitch} // 32);
    my $r = ($o{tilt} // 0) * 3.141592653589793 / 180;
    my $at = sub ($u, $v) { [ 250 + $u * cos($r) - $v * sin($r), 250 + $u * sin($r) + $v * cos($r) ] };
    return [ map { my $v = $pitch * ($_ - ($k - 1) / 2);
        { id => $_ + 1, p => [ map { $at->($_, $v) } -$len / 2, 0, $len / 2 ], w => [ $at->(0, $v - $wid / 2), $at->(0, $v + $wid / 2) ] } } 0 .. $k - 1 ];
}

1;
