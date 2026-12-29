#!/usr/bin/env perl
# Screen candidate dark bodies on 4000x frames by the written lamellar rule. A call says
# which bodies have to be read by eye. It is not a count and not a measurement.
use v5.44;
use warnings;
use FindBin qw($Bin);
use lib "$Bin/../lib";
use Getopt::Long qw(GetOptions);
use TEMMito::Lamellar qw(load_profile number features classify);
use TEMMito::Frames qw(read_table write_table context stem wanted num);

my $HELP = <<'TXT';
usage: classify-lamellar.pl --images DIR --candidates CSV --out CSV [options]

  --images DIR       folder holding the TIFFs, directly or one level down. Grey, and 16-bit
                     unless the profile gives edge_rise, edge_rise_far, edge_slack for them
  --candidates CSV   columns file,cand_id,x,y,diam_um (detector output, info bar cropped)
  --out CSV          one row per candidate: features, class
  --cellmasks DIR    <stem>-cellmask.tif; without it the whole frame sets the grey scale
  --neighbours CSV   bodies that stop an outline ray; default is the candidates file
  --profile FILE     default profiles/lamellar-4000x.profile
  --only NAME        one frame, matched against the end of the file stem (DMSO-52)
  --bar N            info-bar rows cropped from the bottom, default 144
TXT
my %o = (profile => "$Bin/../../profiles/lamellar-4000x.profile", bar => 144);
# the plugin takes neither a shortened option nor another case, so neither does this
Getopt::Long::Configure(qw(no_auto_abbrev no_ignore_case));
GetOptions(\%o, 'images=s', 'candidates=s', 'out=s', 'cellmasks=s', 'neighbours=s', 'profile=s', 'only=s', 'bar=i', 'help')
    or die $HELP;
if ($o{help}) { print $HELP; exit 0 }
defined $o{$_} or die "--$_ is needed\n$HELP" for qw(images candidates out);

my $p = load_profile($o{profile});
# Every row has to hold numbers: Perl would take a blank or a word for 0 and go on.
sub bodies ($file) {
    my %by;
    for my $r (read_table($file, qw(file cand_id x y diam_um))->@*) {
        number($r->{$_}, "$file, body $r->{cand_id} of $r->{file}: $_") for qw(x y diam_um);
        push $by{ $r->{file} }->@*, $r;
    }
    return %by;
}
my %by = bodies($o{candidates});
my %nb = $o{neighbours} ? bodies($o{neighbours}) : %by;

my @feat = qw(found traced edge area_px diam_um aspect u_mean speckle turns);
my @rows = ([ qw(file cand_id x y det_diam_um), @feat, 'class' ]);
for my $file (sort keys %by) {
    next unless wanted($file, $o{only});
    my $stem = stem($file);
    my $ctx  = context($o{images}, $file, $o{cellmasks}, $o{bar}, $p);
    my @all = map { my $q = $_->{diam_um} * $p->{px_per_um} / 2;
        +{ id => $_->{cand_id}, x => $_->{x}, y => $_->{y}, req => $q < 16 ? 16 : $q } } ($nb{$file} // [])->@*;
    for my $c ($by{$file}->@*) {
        # ids are names, not numbers: compared as numbers, g1-a and g1-b are both 0
        my $f = eval { features($ctx, $c, [ $o{neighbours} ? @all : grep { $_->{id} ne $c->{cand_id} } @all ], $p) }
            // die "$stem $c->{cand_id}: $@";
        push @rows, [ $file, $c->@{qw(cand_id x y diam_um)}, (map { num($f->{$_}) } @feat), classify($f, $p) ];
    }
    say STDERR "$stem: ", scalar $by{$file}->@*, ' candidates';
}
write_table($o{out}, \@rows);
