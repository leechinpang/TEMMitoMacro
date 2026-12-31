#!/usr/bin/env perl
# Write synthetic frames, cell masks, points and contours for scripts/compare-pdl-scala-synthetic.sh:
# every kind of body the tests know, a file name with a space, ids that are names, a point at
# the frame edge and one outside the frame. Nothing here comes from a micrograph.
use v5.44;
use warnings;
use FindBin qw($Bin);
use lib $Bin;
use Path::Tiny qw(path);
use PDL;
use PDL::IO::Image;
use SyntheticBodies qw(frame mito_frame granule_frame golgi_frame golgi_lines ellipse);

my $dir = path(shift // die "usage: write_frames.pl DIR\n");
my $frames = $dir->child('frames');
$frames->mkpath;

my @points   = ('file,cand_id,x,y,diam_um');
my @contours = ('file,condition,body,x,y');
my $mask = sub ($name, $n, $r) {      # in-cell: a disc round the middle, so that the mask matters
    my $in = sqrt((xvals($n, $n) - $n / 2)**2 + (yvals($n, $n) - $n / 2)**2) < $r;
    wimage(($in * 255)->byte, $frames->child("$name-cellmask.tif")->stringify);
};
for my $b ([ 'onion', kind => 'onion' ], [ 'onion oval', kind => 'onion', a => 70, b => 50 ], [ 'solid', kind => 'solid' ],
           [ 'hollow', kind => 'hollow' ], [ 'saturated', kind => 'saturated' ], [ 'none', kind => 'none' ]) {
    my ($name, %o) = @$b;
    wimage(frame(%o), $frames->child("$name.tif")->stringify);
    $mask->($name, 200, 95);
    push @points, "$name.tif,c-1,100,100,0.327", "$name.tif,c-2,131.5,82.25,0.12", "$name.tif,at edge,4,100,0.2", "$name.tif,outside,5000,100,0.2";
    push @contours, map { join ',', "$name.tif", 'none', 'drawn', $_->@* } ellipse(100, 100, 55, 40, 20)->@*;
}
for my $tilt (0, 45) {
    my $name = "mito-$tilt";
    wimage(mito_frame(folds => 3, fold_tilt => $tilt), $frames->child("$name.tif")->stringify);
    $mask->($name, 300, 140);
    push @points, "$name.tif,p-1,150,150,0.5", "$name.tif,p-2,20,280,0.2";
    push @contours, map { join ',', "$name.tif", "tilt $tilt", 'whole', $_->@* } ellipse(150, 150, 90, 45)->@*;
    push @contours, map { join ',', "$name.tif", "tilt $tilt", 'small', $_->@* } ellipse(150, 150, 30, 20, 10, 24)->@*;
    push @contours, map { join ',', "$name.tif", "tilt $tilt", 'at edge', $_->@* } ellipse(60, 150, 59.5, 45)->@*;
}
my @granules = ('file,condition,cand_id,x,y');
for my $g ([ 'mature', kind => 'mature' ], [ 'oval', kind => 'mature', stretch => 1.3 ], [ 'immature', kind => 'immature', core => 0.5 ],
           [ 'empty', kind => 'empty' ], [ 'white', kind => 'white' ], [ 'long', kind => 'empty', stretch => 2.2 ],
           [ 'dense', kind => 'dense' ], [ 'none', kind => 'none' ], [ 'small', kind => 'mature', r => 20 ]) {
    my ($name, %o) = @$g;
    $name = "granule $name";
    wimage(granule_frame(%o), $frames->child("$name.tif")->stringify);
    $mask->($name, 320, 150);
    push @granules, map { "$name.tif,none,$_" } 'g-1,160,160', 'g-2,167.5,154.25', 'g-3,100,220', 'at edge,20,160', 'outside,5000,100';
}
$dir->child('granules.csv')->spew_utf8(map { "$_\n" } @granules);
$dir->child('points.csv')->spew_utf8(map { "$_\n" } @points);
$dir->child('contours.csv')->spew_utf8(map { "$_\n" } @contours);
my @golgi = ('file,condition,stack,line,kind,x,y');
for my $g ([ 'flat', ], [ 'tilted', tilt => 35, n => 5, width => 20, pitch => 36 ], [ 'far', n => 2, pitch => 80 ], [ 'one', n => 1, tilt => 70 ]) {
    my ($name, %o) = @$g;
    $name = "golgi $name";
    wimage(golgi_frame(%o), $frames->child("$name.tif")->stringify);
    $mask->($name, 500, 240);
    my $put = sub ($s, $id, $kind, $pts) { push @golgi, map { join ',', "$name.tif", 'none', $s, $id, $kind, map { sprintf '%.2f', $_ } @$_ } @$pts };
    for my $l (golgi_lines(%o)->@*) {
        $put->('drawn', $l->{id}, 'cisterna', $l->{p});
        $put->('drawn', $l->{id}, 'width', $l->{w});
        # a wobbly trace with a repeated point and no width
        my @w = map { [ $l->{p}[$_][0] + 3 * $_, $l->{p}[$_][1] + 5 - 4 * $_ ] } 0 .. 2;
        $put->('wobbly', "c$l->{id}", 'cisterna', [ @w[ 0, 1, 1, 2 ] ]);
    }
    $put->('bent', 1, 'cisterna', [ map { [ 100 + 20 * $_, 380 + 0.8 * ($_ - 6)**2 ] } 0 .. 12 ]);
    $put->('bent', 2, 'cisterna', [ map { [ 130 + 20 * $_, 405 + 0.8 * ($_ - 4.5)**2 ] } 0 .. 9 ]);
    $put->('off', 1, 'cisterna', [ [ -10, 50 ], [ 200, 60 ] ]);
    $put->('area', 'o', 'outline', ellipse(250, 250, 150, 90, 20, 24));
}
$dir->child('golgi.csv')->spew_utf8(map { "$_\n" } @golgi);
