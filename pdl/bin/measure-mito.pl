#!/usr/bin/env perl
# Measure mitochondria on 4000x frames from their outer contours, or trace candidate points
# first, and screen each body by the written rule. A call is not an identification.
use v5.44;
use warnings;
use FindBin qw($Bin);
use lib "$Bin/../lib";
use Getopt::Long qw(GetOptions);
use TEMMito::Lamellar qw(number);
use TEMMito::Mito qw(load_profile outline_contour features classify @FEATURES);
use TEMMito::Frames qw(read_table write_table context stem wanted num);

my $HELP = <<'TXT';
usage: measure-mito.pl --images DIR (--contours CSV | --candidates CSV) --out CSV [options]

  --images DIR       folder holding the TIFFs, directly or one level down
  --contours CSV     columns file,body,x,y, one row per vertex in drawing order; frame pixels,
                     0,0 = centre of the top left pixel. A condition column is carried over.
  --candidates CSV   columns file,cand_id,x,y,diam_um; each point is outlined by the tracer,
                     whose cutoffs (edge_rise, ... in the profile) are for 16-bit frames
  --out CSV          one row per body: size, shape, folds, call
  --cellmasks DIR    <stem>-cellmask.tif; without it the whole frame sets the grey scale
  --profile FILE     default profiles/mito-4000x.profile
  --only NAME        one frame, matched against the end of the file stem (DMSO-52)
  --bar N            info-bar rows cropped from the bottom, default 144
TXT
my %o = (profile => "$Bin/../../profiles/mito-4000x.profile", bar => 144);
# the plugin takes neither a shortened option nor another case, so neither does this
Getopt::Long::Configure(qw(no_auto_abbrev no_ignore_case));
GetOptions(\%o, 'images=s', 'contours=s', 'candidates=s', 'out=s', 'cellmasks=s', 'profile=s', 'only=s', 'bar=i', 'help')
    or die $HELP;
if ($o{help}) { print $HELP; exit 0 }
defined $o{$_} or die "--$_ is needed\n$HELP" for qw(images out);
die "give --contours or --candidates, not both\n$HELP" unless defined $o{contours} xor defined $o{candidates};

my $p = load_profile($o{profile});
my (%by, %body);
my $table = $o{contours} // $o{candidates};
for my $r (read_table($table, $o{candidates} ? qw(file cand_id x y diam_um) : qw(file body x y))->@*) {
    my $id = $o{candidates} ? $r->{cand_id} : $r->{body};
    # Perl would take a blank or a word for 0 and go on
    number($r->{$_}, "$table, body $id of $r->{file}: $_") for qw(x y), $o{candidates} ? 'diam_um' : ();
    if ($o{candidates}) { push $by{ $r->{file} }->@*, { %$r, body => $r->{cand_id} }; next }
    my $one = $body{ $r->{file} }{ $r->{body} };
    push $by{ $r->{file} }->@*, $one = $body{ $r->{file} }{ $r->{body} } = { %$r, contour => [] } unless $one;
    push $one->{contour}->@*, [ $r->{x}, $r->{y} ];
}

my @rows = ([ qw(file condition body), @FEATURES, 'class' ]);
for my $file (sort keys %by) {
    next unless wanted($file, $o{only});
    my $stem = stem($file);
    my $ctx  = context($o{images}, $file, $o{cellmasks}, $o{bar}, $p);
    my @all = $o{candidates} ? map { my $q = $_->{diam_um} * $p->{px_per_um} / 2;
        +{ id => $_->{body}, x => $_->{x}, y => $_->{y}, req => $q < 16 ? 16 : $q } } $by{$file}->@* : ();
    for my $b ($by{$file}->@*) {
        # a point that cannot be outlined gives no contour; a frame that cannot be traced at all dies
        my $c = $b->{contour} // eval { outline_contour($ctx, $b, [ grep { $_->{id} ne $b->{body} } @all ], $p) };
        die "$stem $b->{body}: $@" if !$c && $@;
        my $f = $c ? eval { features($ctx, $c, $p) } // die "$stem $b->{body}: $@" : { map { $_ => 0 } @FEATURES };
        push @rows, [ $file, $b->{condition} // '', $b->{body}, (map { num($f->{$_}) } @FEATURES), classify($f, $p) ];
    }
    say STDERR "$stem: ", scalar $by{$file}->@*, ' bodies';
}
write_table($o{out}, \@rows);
