# The first INS-1E lamellar census (2026-12-28) assigned every class by eye, one frame at a
# time, with the treatment group in the file name; the class table was typed into Perl
# scripts. The detector computed four ring features that nothing read. These tests hold the
# written rule to bodies whose class is known by construction.
use v5.44;
use warnings;
use FindBin qw($Bin);
use lib "$Bin/../lib", "$Bin/lib";
use Test2::V0 '!float';
use Test2::Plugin::NoWarnings;
use PDL;
use TEMMito::Lamellar qw(load_profile frame_context trace_outline polar_mask features classify box_blur);
use SyntheticBodies qw(frame);

my $P = load_profile("$Bin/../../profiles/lamellar-4000x.profile");

sub measure (%o) {
    my $im = frame(%o);
    my $ctx = frame_context($im, undef, $P);
    my ($w, $h) = $im->dims;
    my $r = ($o{a} // 60);
    return features($ctx, { x => $w / 2 + ($o{off} // 0), y => $h / 2, diam_um => 2 * $r / $P->{px_per_um} }, [], $P);
}

subtest 'box blur repeats the edge pixel, as conv2d Reflect does' => sub {
    my $im = (sequence(5)**2)->dummy(1, 5)->sever;
    is [ box_blur($im, 1)->slice(':,(2)')->list ], [ map { $_ / 3 } 1, 5, 14, 29, 41 ];
};

subtest 'outline recovers a known radius' => sub {
    my $f = measure(kind => 'solid', a => 60);
    ok $f->{traced}, 'traced';
    is $f->{diam_um} * $P->{px_per_um} / 2, within(60, 2), 'radius within 2 px';
    is $f->{aspect}, within(1, 0.05), 'round';
};

subtest 'elongated body keeps its aspect ratio' => sub {
    my $f = measure(kind => 'onion', a => 75, b => 50);
    is $f->{aspect}, within(1.5, 0.12);
};

subtest 'bright lines are followed; one wall, a pale core and speckle are not lines' => sub {
    my %f = map { $_ => measure(kind => $_) } qw(onion solid hollow);
    # three bright rings under 60 px: 2 pi (53 + 39 + 25) px of line over a 94 px quarter turn
    is $f{onion}{turns}, within(7.8, 2.5), 'length of line in quarter turns';
    is $f{solid}{turns},  0, 'speckled solid body';
    is $f{hollow}{turns}, 0, 'one wall around a pale centre';
    # Speckle taken as fine minus blur counted the lamellae as noise, so this body scored 0.
    is $f{onion}{speckle}, within($f{solid}{speckle}, 0.004), 'lamellae are not counted as speckle';
};

# There is no class for 'lamellar'. An earlier version called a body L from 3 quarter turns of
# line: 7 of 8 were right on the bodies it was fitted to, 0 of 9 on the next ones read blind.
subtest 'classes' => sub {
    is classify(measure(kind => 'onion'), $P),                   'L?',       'round onion';
    is classify(measure(kind => 'onion', a => 70, b => 50), $P), 'L?',       'oval onion';
    is classify(measure(kind => 'solid'), $P),                   'D',        'solid';
    is classify(measure(kind => 'hollow'), $P),                  'D',        'hollow ring';
    is classify(measure(kind => 'saturated'), $P),               'Dsat',     'saturated';
    is classify(measure(kind => 'none'), $P),                    'untraced', 'no body: the rule did not look, and says so';
};

# On the real frames 33 clipped bodies passed as the most lamellar of all: with no speckle, any ripple is many
# times the speckle. An interior without speckle was not seen, whatever the lines say.
subtest 'a clipped interior is unreadable, not lamellar' => sub {
    my $f = measure(kind => 'saturated');
    ok $f->{turns} >= $P->{turns_min}, 'the ripple alone would pass as lines';
    ok $f->{speckle} < $P->{min_speckle}, 'but the interior has no speckle';
    is classify($f, $P), 'Dsat';
};

subtest 'the class does not depend on brightness or gain' => sub {
    my $im = frame(kind => 'onion');
    my @c = map { my ($g, $o) = @$_; my $j = ($im->double * $g + $o)->rint;
        my $f = features(frame_context($j, undef, $P), { x => 160, y => 160, diam_um => 120 / $P->{px_per_um} }, [], $P);
        [ sprintf('%.1f', $f->{turns}), sprintf('%.2f', $f->{u_mean}) ] } [ 1, 0 ], [ 0.6, 4000 ];
    is $c[1], $c[0];
};

subtest 'a body cut by the frame edge is not classified as if it were whole' => sub {
    my $im = frame(kind => 'onion', cx => 20, size => 320);
    my $f = features(frame_context($im, undef, $P), { x => 20, y => 160, diam_um => 120 / $P->{px_per_um} }, [], $P);
    is classify($f, $P), 'edge';
};

done_testing;
