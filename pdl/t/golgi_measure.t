# Golgi stacks traced by hand. In the MIN-6 cristae tracing two tracers' totals differed by a third,
# so the arithmetic that turns lines into stack measures has to be exact and the same in both
# languages. These tests hold it to shapes with known answers.
use v5.44;
use warnings;
use FindBin qw($Bin);
use lib "$Bin/../lib", "$Bin/lib";
use Test2::V0 '!float';
use Test2::Plugin::NoWarnings;
use PDL;
use TEMMito::Golgi qw(load_profile golgi_context line_length beside measure classify);
use SyntheticBodies qw(golgi_frame golgi_lines);

# 400 px/um: 2.5 nm a pixel
my $P = { load_profile("$Bin/../../profiles/golgi-20000x.profile")->%*, px_per_um => 400 };
my $ctx = golgi_context(golgi_frame(), undef, $P);
sub line ($id, @p) { return { id => $id, p => \@p } }
sub near ($v, $tol = 1e-9) { return within($v, $tol) }

subtest 'length of a line' => sub {
    is line_length([ [ 0, 0 ], [ 3, 4 ], [ 3, 14 ] ]), near(15);
    like dies { measure($ctx, { lines => [ line(1, [ 5, 5 ]) ] }, $P) }, qr/line 1 needs at least 2 points/;
    like dies { measure($ctx, { lines => [ line(1, [ 5, 5 ], [ 5, 5 ]) ] }, $P) }, qr/line 1 has no length/;
};

subtest 'how far two lines run side by side' => sub {
    my $a = [ [ 0, 0 ], [ 200, 0 ] ];
    my $b = beside($a, [ [ 50, 30 ], [ 150, 30 ] ], 100);
    is $b->{share}, near(1, 0.03), 'wholly beside';
    is $b->{pitch}, near(30), 'centre distance';
    is $b->{align}, near(1), 'parallel';
    is beside([ [ 150, 30 ], [ 50, 30 ] ], $a, 100)->{pitch}, near(30), 'order and direction do not matter';
    is beside($a, [ [ 150, 30 ], [ 250, 30 ] ], 100)->{share}, near(0.5, 0.05), 'half beside';
    is beside($a, [ [ 260, 0 ], [ 360, 0 ] ], 100)->{share}, 0, 'end to end is not beside';
    is beside($a, [ [ 50, 130 ], [ 150, 130 ] ], 100)->{share}, 0, 'too far';
    ok beside($a, [ [ 100, 10 ], [ 100, 90 ] ], 100)->{align} < -0.9, 'at right angles';
};

subtest 'a drawn stack gives back what was drawn' => sub {
    for my $t (0, 35, 90) {
        my $c = golgi_context(golgi_frame(tilt => $t), undef, $P);
        my $f = measure($c, { lines => golgi_lines(tilt => $t) }, $P);
        is [ $f->@{qw(cisternae qualified stacked)} ], [ 4, 4, 4 ], "four cisternae at $t degrees";
        is $f->{total_um}, near(2.4);
        is $f->{longest_um}, near(0.6);
        is $f->{mean_um}, near(0.6);
        is $f->{width_nm}, near(40);
        is $f->{pitch_nm}, near(80, 1e-6);
        is $f->{gap_nm}, near(40, 1e-6);
        is $f->{align}, near(1, 1e-6);
        is $f->{straight}, near(1, 1e-9);
        is [ $f->@{qw(x y)} ], [ near(250, 1e-6), near(250, 1e-6) ], 'centre';
        is $f->{lumen_nm}, near(30, 5), 'lumen from the image, between the inner faces of the walls';
        ok $f->{lumen_found} > 0.9;
        ok $f->{contrast} > 1;
        is classify($f, $P), 'stack';
    }
};

subtest 'a line drawn a few px off still finds its lumen' => sub {
    my $l = golgi_lines();
    $_->[1] += 4 for $l->[1]{p}->@*;
    my $f = measure($ctx, { lines => $l }, $P);
    is $f->{each}[1]{lumen_nm}, near(30, 5);
};

subtest 'a lone pale lumen with nothing bright beyond its walls' => sub {
    my $im = golgi_frame(n => 0)->double;
    $im->slice('130:370,200:300') .= 30000 + grandom(double, 241, 101) * 800;
    $im->slice('130:370,242:258') .= 48000;
    my $f = measure(golgi_context($im->rint->ushort, undef, $P), { lines => [ line(1, [ 140, 250 ], [ 360, 250 ]) ] }, $P);
    is $f->{lumen_nm}, near(42.5, 5);
};

subtest 'plain cytoplasm has no lumen to measure' => sub {
    # noise alone, in a frame whose spread comes from real structure in its upper half
    my $im = golgi_frame()->double;
    $im->slice(':,300:499') .= grandom(double, 500, 200) * 800 + 30000;
    my $flat = golgi_context($im->rint->ushort, undef, $P);
    my $f = measure($flat, { lines => [ line(1, [ 100, 400 ], [ 400, 400 ]) ] }, $P);
    ok $f->{lumen_found} < 0.2, "found $f->{lumen_found}";
    is $f->{lumen_nm}, 0, 'no width is made up';
};

subtest 'what does not make a stack' => sub {
    my $one = measure($ctx, { lines => golgi_lines(n => 1) }, $P);
    is [ classify($one, $P), $one->{pitch_nm}, $one->{stacked} ], [ 'single', 0, 1 ];
    my $far = measure($ctx, { lines => golgi_lines(n => 2, pitch => 80) }, $P);
    is [ classify($far, $P), $far->{stacked} ], [ 'loose', 1 ], 'a gap of 160 nm';
    my $short = measure($ctx, { lines => golgi_lines(n => 3, len => 50) }, $P);
    is [ classify($short, $P), $short->{qualified}, $short->{cisternae} ], [ 'loose', 0, 3 ], 'too short, but still counted as traced';
    my $fat = measure($ctx, { lines => golgi_lines(n => 2, len => 80, width => 30, pitch => 50) }, $P);
    is $fat->{qualified}, 0, 'less than three times as long as wide';
    my $split = measure($ctx, { lines => [ line(1, [ 100, 100 ], [ 300, 100 ]), line(2, [ 100, 130 ], [ 300, 130 ]), line(3, [ 100, 400 ], [ 300, 400 ]) ] }, $P);
    is [ classify($split, $P), $split->{stacked} ], [ 'stack', 2 ], 'the largest joined group';
};

subtest 'an outline' => sub {
    my $f = measure($ctx, { outline => [ [ 100, 100 ], [ 300, 100 ], [ 300, 200 ], [ 100, 200 ] ] }, $P);
    is [ $f->@{qw(area_um2 feret_um x y cisternae)} ], [ near(0.125), near(sqrt(50000) / 400), near(200), near(150), 0 ];
    is classify($f, $P), 'outline';
    like dies { measure($ctx, { outline => [ [ 0, 0 ], [ 9, 9 ], [ 9, 0 ], [ 0, 9 ] ] }, $P) }, qr/cross/;
};

subtest 'off the frame the lines are measured and the image is not read' => sub {
    my $f = measure($ctx, { lines => [ line(1, [ -20, 100 ], [ 200, 100 ]), line(2, [ -20, 130 ], [ 200, 130 ]) ] }, $P);
    is [ $f->{edge}, $f->{lumen_nm}, $f->{cisternae} ], [ 1, 0, 2 ];
    is classify($f, $P), 'edge';
};

subtest 'the grey levels of the file do not matter' => sub {
    my $im = golgi_frame();
    my $a = measure($ctx, { lines => golgi_lines() }, $P);
    my $b = measure(golgi_context($im->double / 4 + 100, undef, $P), { lines => golgi_lines() }, $P);
    is $b->{lumen_nm}, near($a->{lumen_nm}, 0.01);
};

done_testing;
