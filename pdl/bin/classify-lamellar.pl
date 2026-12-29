#!/usr/bin/env perl
# Screen candidate dark bodies on 4000x frames by the written lamellar rule. A call says
# which bodies have to be read by eye. It is not a count and not a measurement.
use v5.44;
use warnings;
use FindBin qw($Bin);
use lib "$Bin/../lib";
use Getopt::Long qw(GetOptions);
use Path::Tiny qw(path);
use Text::CSV_XS qw(csv);
use PDL;
use PDL::IO::Image;
use TEMMito::Lamellar qw(load_profile frame_context features classify);

my $HELP = <<'TXT';
usage: classify-lamellar.pl --images DIR --candidates CSV --out CSV [options]

  --images DIR       folder holding the TIFFs, directly or one level down
  --candidates CSV   columns file,cand_id,x,y,diam_um (detector output, info bar cropped)
  --out CSV          one row per candidate: features, class
  --cellmasks DIR    <stem>-cellmask.tif; without it the whole frame sets the grey scale
  --neighbours CSV   bodies that stop an outline ray; default is the candidates file
  --profile FILE     default profiles/lamellar-4000x.profile
  --only NAME        one frame, matched against the end of the file stem (DMSO-52)
  --bar N            info-bar rows cropped from the bottom, default 144
TXT
my %o = (profile => "$Bin/../../profiles/lamellar-4000x.profile", bar => 144);
GetOptions(\%o, 'images=s', 'candidates=s', 'out=s', 'cellmasks=s', 'neighbours=s', 'profile=s', 'only=s', 'bar=i', 'help')
    or die $HELP;
if ($o{help}) { print $HELP; exit 0 }
defined $o{$_} or die "--$_ is needed\n$HELP" for qw(images candidates out);

my $p = load_profile($o{profile});
my %by; push $by{ $_->{file} }->@*, $_ for csv(in => $o{candidates}, headers => 'auto')->@*;
my %nb = %by;
if ($o{neighbours}) { %nb = (); push $nb{ $_->{file} }->@*, $_ for csv(in => $o{neighbours}, headers => 'auto')->@* }

my @feat = qw(found traced edge area_px diam_um aspect u_mean speckle turns);
my @rows = ([ qw(file cand_id x y det_diam_um), @feat, 'class' ]);
for my $file (sort keys %by) {
    my $stem = $file =~ s/\.tiff?$//ir;
    next if defined $o{only} && $stem !~ /(?:^|[ _])\Q$o{only}\E$/;
    my ($img) = grep { $_->is_file } path($o{images})->child($file), map { $_->child($file) } grep { $_->is_dir } path($o{images})->children;
    die "no image $file under $o{images}\n" unless $img;
    my $raw = rimage("$img") // die "cannot read $img\n";
    my $im  = $raw->slice(':,0:' . ($raw->dim(1) - 1 - $o{bar}))->sever;
    my $cell;
    if ($o{cellmasks}) {
        my $m = path($o{cellmasks})->child("$stem-cellmask.tif");
        die "no cell mask $m\n" unless $m->is_file;
        $cell = rimage("$m") // die "cannot read $m\n";
        die "$m is not the size of the cropped frame\n" unless $cell->dim(0) == $im->dim(0) && $cell->dim(1) == $im->dim(1);
    }
    my $ctx = frame_context($im, $cell, $p);
    my @all = map { my $q = $_->{diam_um} * $p->{px_per_um} / 2;
        +{ id => $_->{cand_id}, x => $_->{x}, y => $_->{y}, req => $q < 16 ? 16 : $q } } ($nb{$file} // [])->@*;
    for my $c ($by{$file}->@*) {
        my $f = features($ctx, $c, [ $o{neighbours} ? @all : grep { $_->{id} != $c->{cand_id} } @all ], $p);
        push @rows, [ $file, $c->@{qw(cand_id x y diam_um)}, (map { $f->{$_} == int $f->{$_} ? $f->{$_} : sprintf '%.5f', $f->{$_} } @feat), classify($f, $p) ];
    }
    say STDERR "$stem: ", scalar $by{$file}->@*, ' candidates';
}
csv(in => \@rows, out => $o{out});
