# The first INS-1E mitochondria comparison (2026-12-28) measured filled masks, so the stepped
# border inflated perimeter and form factor. It followed folds only along the long side of
# each body, and its two batch detectors were never scored: they found 0 of 48 and 2 of 35 of
# the hand-traced mitochondria. These tests hold the code to shapes with known answers.
use v5.44;
use warnings;
use FindBin qw($Bin);
use lib "$Bin/../lib", "$Bin/lib";
use Test2::V0 '!float';
use Test2::Plugin::NoWarnings;
use PDL;
use TEMMito::Lamellar qw(frame_context);
use TEMMito::Mito qw(load_profile contour crossing signed_distance features classify);
use SyntheticBodies qw(mito_frame ellipse);

my $P = { load_profile("$Bin/../../profiles/mito-4000x.profile")->%*, px_per_um => 100 };

sub look (%o) {
    my $im = mito_frame(%o);
    return features(frame_context($im, undef, $P), ellipse(150, 150, $o{a} // 90, $o{b} // 45, $o{tilt} // 0), $P);
}

subtest 'a rectangle has the size and shape it was drawn with' => sub {
    my $f = contour([ [ 10, 20 ], [ 210, 20 ], [ 210, 70 ], [ 10, 70 ] ], 100);
    is $f->{area_um2}, within(1, 1e-12);
    is $f->{perim_um}, within(5, 1e-12);
    is $f->{aspect}, within(4, 1e-9), 'moments of a 4:1 rectangle';
    is $f->{major_um} * $f->{minor_um} * 3.141592653589793 / 4, within(1, 1e-9), 'the ellipse has the same area';
    is $f->{feret_um}, within(sqrt(200**2 + 50**2) / 100, 1e-12);
    is [ $f->@{qw(x y)} ], [ within(110, 1e-9), within(45, 1e-9) ], 'centroid';
};

subtest 'direction, starting vertex and position do not matter' => sub {
    my @c = ([ 0, 0 ], [ 60, 5 ], [ 80, 40 ], [ 30, 55 ], [ -5, 30 ]);
    my $ref = contour(\@c, 100);
    for my $alt ([ reverse @c ], [ @c[ 2, 3, 4, 0, 1 ] ], [ map { [ $_->[0] + 3000, $_->[1] + 2000 ] } @c ]) {
        my $f = contour($alt, 100);
        is $f->{$_}, within($ref->{$_}, 1e-9), $_ for qw(area_um2 perim_um major_um minor_um form_factor feret_um);
    }
};

subtest 'a finely drawn circle has form factor 1' => sub {
    is contour(ellipse(0, 0, 40, 40, 0, 360), 100)->{form_factor}, within(1, 1e-4);
};

subtest 'a contour that crosses itself is refused' => sub {
    my $bow = [ [ 0, 0 ], [ 50, 50 ], [ 50, 0 ], [ 0, 50 ] ];
    is [ crossing($bow) ], [ 0, 2 ];
    like dies { contour($bow, 100) }, qr/cross/;
    is [ crossing(ellipse(0, 0, 40, 20, 0, 30)) ], [], 'an ordinary contour does not';
    like dies { contour([ [ 0, 0 ], [ 1, 1 ] ], 100) }, qr/3 vertices/;
};

subtest 'signed distance is positive inside and measured to the nearest side' => sub {
    my $d = signed_distance([ [ 10, 10 ], [ 30, 10 ], [ 30, 30 ], [ 10, 30 ] ], 0, 0, 41, 41);
    is $d->at(20, 20), within(10, 1e-9);
    is $d->at(12, 20), within(2, 1e-9);
    is $d->at(5, 20),  within(-5, 1e-9);
    is $d->at(7, 6),   within(-5, 1e-9), 'to a corner';
};

subtest 'folds are measured in every direction' => sub {
    # three straight lines of 80 px each, drawn along, across and at an angle to the long axis
    for my $t (0, 30, 45, 90) {
        my $f = look(folds => 3, fold_len => $t == 90 ? 50 : 80, fold_tilt => $t);
        my $want = 3 * ($t == 90 ? 50 : 80) / 100;
        is $f->{fold_um}, within($want, 0.25 * $want), "length at $t degrees";
        is $f->{fold_align}, within(1, 0.1), "parallel at $t degrees";
    }
};

subtest 'speckle and the membrane are not folds' => sub {
    my $f = look(folds => 0);
    is $f->{fold_um}, within(0, 0.1), 'a plain matrix with a dark membrane';
    ok $f->{rim} > 0.05, 'the membrane shows as a dark rim';
    ok $f->{contrast} > 0.1, 'the matrix is darker than the cytoplasm';
};

subtest 'a body at the frame edge is measured for shape but not looked into' => sub {
    my $im = mito_frame(folds => 3, fold_len => 80);
    my $f = features(frame_context($im, undef, $P), ellipse(60, 150, 59.5, 45, 0), $P);
    is $f->{edge}, 1;
    is $f->{fold_um}, 0;
};

subtest 'the rule asks in order: outlined, off the edge, grey, contrast' => sub {
    my $call = sub (%f) { classify({ vertices => 12, edge => 0, u_mean => 0.8, contrast => 0.1, %f }, $P) };
    is $call->(), 'M?';
    is $call->(vertices => 0, edge => 1), 'untraced';
    is $call->(edge => 1, u_mean => 0.1), 'edge';
    is $call->(u_mean => 0.3, contrast => 0.9), 'dark';
    is $call->(u_mean => 1.2, contrast => 0.9), 'pale';
    is $call->(contrast => 0.5), 'sharp';
};

done_testing;
