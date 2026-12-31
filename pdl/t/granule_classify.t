# The 2026-12-29 granule census outlined each body only after a reader had named its class, and
# the one earlier classifier was fitted on another cell line and reversed the treatment effect
# there. These tests hold the granule screen to vesicles with known answers.
# scala/src/test/scala/temmitomacro/GranuleSuite.scala holds the plugin to the same cases.
use v5.44;
use warnings;
use FindBin qw($Bin);
use lib "$Bin/../lib", "$Bin/lib";
use Test2::V0 '!float';
use Test2::Plugin::NoWarnings;
use PDL;
use TEMMito::Granule qw(load_profile granule_context features classify @FEATURES);
use SyntheticBodies qw(granule_frame);

my $P = load_profile("$Bin/../../profiles/granule-4000x.profile");
my $NM = 1000 / $P->{px_per_um};

# looked at from a point off the middle, as detector points are
sub look (%o) { return features(granule_context(granule_frame(%o), undef, $P), 165, 157, $P) }
sub called (%o) { return classify(look(%o), $P) }

subtest 'a dark core in a halo is mature?, with the size it was drawn with' => sub {
    my $f = look(kind => 'mature');
    is classify($f, $P), 'mature?';
    is $f->{rim_diam_nm}, within(88 * $NM, 8), 'diameter';
    is $f->{rim_halo_nm}, within(0.38 * 44 * $NM, 6), 'halo width';
    is $f->{rim_aspect}, within(1, 0.08);
    is $f->{rim_halo}, within(1, 0.05), 'a halo on every ray';
    is look(kind => 'mature', stretch => 1.3)->{rim_aspect}, within(1.3, 0.1), 'an oval';
};

subtest 'a grey core is immature?, however wide the halo' => sub {
    is called(kind => 'immature'), 'immature?';
    my $f = look(kind => 'immature', core => 0.45);
    ok $f->{rim_halo_nm} > 55, 'the halo is wide';
    is classify($f, $P), 'immature?';
};

subtest 'a lucent lumen is empty?, also when clipped to white' => sub {
    my $f = look(kind => 'empty');
    is classify($f, $P), 'empty?';
    is $f->{lum_diam_nm}, within(88 * $NM, 8);
    is called(kind => 'white'), 'empty?';
};

subtest 'what is no granule is not flagged' => sub {
    is called(kind => 'none'), 'not', 'cytoplasm';
    is called(kind => 'dense'), 'not', 'a dark body without a halo';
    is called(kind => 'empty', stretch => 2.2), 'not', 'a long lumen';
    my $f = look(kind => 'mature', r => 20);
    is [ $f->{rim_score}, classify($f, $P) ], [ 0, 'not' ], 'too small';
    is called(kind => 'empty', r => 18), 'not', 'too small a lumen';
};

subtest 'the grey levels of the file do not matter' => sub {
    my $im = granule_frame(kind => 'mature');
    my $a = features(granule_context($im, undef, $P), 160, 160, $P);
    my $b = features(granule_context($im->double / 4 + 100, undef, $P), 160, 160, $P);
    is $b->{$_}, within($a->{$_}, 0.01), $_ for qw(rim_diam_nm core_dark rim_score);
};

subtest 'near the edge nothing is looked at, and a flat frame is refused' => sub {
    my $ctx = granule_context(granule_frame(kind => 'none'), undef, $P);
    is [ map { classify(features($ctx, @$_, $P), $P) } [ 82, 160 ], [ 160, 237 ], [ -5, 9000 ] ], [ ('edge') x 3 ];
    like dies { granule_context(ones(double, 200, 200) * 500, undef, $P) }, qr/no spread of grey/;
};

subtest 'the rule' => sub {
    my $rule = sub (%v) { classify({ (map { $_ => 0 } @FEATURES), %v }, $P) };
    is $rule->(), 'not';
    is $rule->(edge => 1, rim_score => 1), 'edge';
    is $rule->(rim_score => 0.5, core_dark => 1.05), 'mature?';
    is $rule->(rim_score => 0.5, core_dark => 1.0), 'immature?';
    is $rule->(lum_score => 0.5), 'empty?';
    is $rule->(rim_score => 0.05, lum_score => 0.2), 'not', 'below both cutoffs';
    is $rule->(rim_score => 0.3, lum_score => 0.9), 'empty?', 'the outline further above its cutoff decides';
    is $rule->(rim_score => 0.9, lum_score => 0.4), 'immature?';
};

done_testing;
