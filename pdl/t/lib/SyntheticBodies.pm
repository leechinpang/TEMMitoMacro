package SyntheticBodies;
# Synthetic 16-bit-range frames holding one dark body whose class is known by construction.
# Nothing here comes from a micrograph; the default noise gives the speckle the real frames
# have (0.012 of the black-to-cytoplasm span).
use v5.44;
use warnings;
use Exporter qw(import);
use PDL;

our @EXPORT_OK = qw(frame mito_frame ellipse);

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

1;
