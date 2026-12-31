#!/usr/bin/env perl
# Screen candidate positions on 4000x frames by the written insulin granule rule. A call says
# which positions have to be read by eye. It is not a count.
use v5.44;
use warnings;
use FindBin qw($Bin);
use lib "$Bin/../lib";
use Getopt::Long qw(GetOptions);
use TEMMito::Lamellar qw(number);
use TEMMito::Granule qw(load_profile granule_context features classify @FEATURES);
use TEMMito::Frames qw(read_table write_table context stem wanted num);

my $HELP = <<'TXT';
usage: classify-granule.pl --images DIR --candidates CSV --out CSV [options]

  --images DIR       folder holding the TIFFs, directly or one level down
  --candidates CSV   columns file,cand_id,x,y; frame pixels, info bar cropped, 0,0 = centre of
                     the top left pixel. A condition column is carried over.
  --out CSV          one row per candidate: features of both outlines, scores, call
  --cellmasks DIR    <stem>-cellmask.tif; without it the whole frame sets the grey scale
  --profile FILE     default profiles/granule-4000x.profile
  --only NAME        one frame, matched against the end of the file stem (DMSO-52)
  --bar N            info-bar rows cropped from the bottom, default 144
TXT
my %o = (profile => "$Bin/../../profiles/granule-4000x.profile", bar => 144);
# the plugin takes neither a shortened option nor another case, so neither does this
Getopt::Long::Configure(qw(no_auto_abbrev no_ignore_case));
GetOptions(\%o, 'images=s', 'candidates=s', 'out=s', 'cellmasks=s', 'profile=s', 'only=s', 'bar=i', 'help')
    or die $HELP;
if ($o{help}) { print $HELP; exit 0 }
defined $o{$_} or die "--$_ is needed\n$HELP" for qw(images candidates out);

my $p = load_profile($o{profile});
my %by;
for my $r (read_table($o{candidates}, qw(file cand_id x y))->@*) {
    # Perl would take a blank or a word for 0 and go on
    number($r->{$_}, "$o{candidates}, body $r->{cand_id} of $r->{file}: $_") for qw(x y);
    push $by{ $r->{file} }->@*, $r;
}
my @rows = ([ qw(file condition cand_id x y), @FEATURES, 'class' ]);
for my $file (sort keys %by) {
    next unless wanted($file, $o{only});
    my $stem = stem($file);
    my $ctx  = context($o{images}, $file, $o{cellmasks}, $o{bar}, $p, \&granule_context);
    for my $c ($by{$file}->@*) {
        my $f = features($ctx, $c->{x}, $c->{y}, $p);
        push @rows, [ $file, $c->{condition} // '', $c->@{qw(cand_id x y)}, (map { num($f->{$_}) } @FEATURES), classify($f, $p) ];
    }
    say STDERR "$stem: ", scalar $by{$file}->@*, ' candidates';
}
write_table($o{out}, \@rows);
