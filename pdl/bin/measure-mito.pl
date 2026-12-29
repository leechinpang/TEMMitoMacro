#!/usr/bin/env perl
# Measure mitochondria on 4000x frames from their outer contours, or trace candidate points
# first, and screen each body by the written rule. A call is not an identification.
use v5.44;
use warnings;
use FindBin qw($Bin);
use lib "$Bin/../lib";
use Getopt::Long qw(GetOptions);
use Path::Tiny qw(path);
use Text::CSV_XS qw(csv);
use PDL;
use PDL::IO::Image;
use TEMMito::Lamellar qw(frame_context);
use TEMMito::Mito qw(load_profile outline_contour features classify @FEATURES);

my $HELP = <<'TXT';
usage: measure-mito.pl --images DIR (--contours CSV | --candidates CSV) --out CSV [options]

  --images DIR       folder holding the TIFFs, directly or one level down
  --contours CSV     columns file,body,x,y, one row per vertex in drawing order; frame pixels,
                     0,0 = centre of the top left pixel. A condition column is carried over.
  --candidates CSV   columns file,cand_id,x,y,diam_um; each point is outlined by the tracer
  --out CSV          one row per body: size, shape, folds, call
  --cellmasks DIR    <stem>-cellmask.tif; without it the whole frame sets the grey scale
  --profile FILE     default profiles/mito-4000x.profile
  --only NAME        one frame, matched against the end of the file stem (DMSO-52)
  --bar N            info-bar rows cropped from the bottom, default 144
TXT
my %o = (profile => "$Bin/../../profiles/mito-4000x.profile", bar => 144);
GetOptions(\%o, 'images=s', 'contours=s', 'candidates=s', 'out=s', 'cellmasks=s', 'profile=s', 'only=s', 'bar=i', 'help')
    or die $HELP;
if ($o{help}) { print $HELP; exit 0 }
defined $o{$_} or die "--$_ is needed\n$HELP" for qw(images out);
die "give --contours or --candidates, not both\n$HELP" unless defined $o{contours} xor defined $o{candidates};

my $p = load_profile($o{profile});
my (%by, %body);
for my $r (csv(in => $o{contours} // $o{candidates}, headers => 'auto')->@*) {
    if ($o{candidates}) { push $by{ $r->{file} }->@*, { %$r, body => $r->{cand_id} }; next }
    my $one = $body{ $r->{file} }{ $r->{body} };
    push $by{ $r->{file} }->@*, $one = $body{ $r->{file} }{ $r->{body} } = { %$r, contour => [] } unless $one;
    push $one->{contour}->@*, [ $r->{x}, $r->{y} ];
}

my @rows = ([ qw(file condition body), @FEATURES, 'class' ]);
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
    my @all = $o{candidates} ? map { my $q = $_->{diam_um} * $p->{px_per_um} / 2;
        +{ id => $_->{body}, x => $_->{x}, y => $_->{y}, req => $q < 16 ? 16 : $q } } $by{$file}->@* : ();
    for my $b ($by{$file}->@*) {
        my $c = $b->{contour} // outline_contour($ctx, $b, [ grep { $_->{id} ne $b->{body} } @all ], $p);
        my $f = $c ? eval { features($ctx, $c, $p) } // die "$stem $b->{body}: $@" : { map { $_ => 0 } @FEATURES };
        push @rows, [ $file, $b->{condition} // '', $b->{body}, (map { $f->{$_} == int $f->{$_} ? $f->{$_} : sprintf '%.5f', $f->{$_} } @FEATURES), classify($f, $p) ];
    }
    say STDERR "$stem: ", scalar $by{$file}->@*, ' bodies';
}
csv(in => \@rows, out => $o{out});
