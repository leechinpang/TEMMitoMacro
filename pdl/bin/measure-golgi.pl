#!/usr/bin/env perl
# Measure Golgi stacks from cisternae traced by hand. It finds nothing and identifies nothing.
use v5.44;
use warnings;
use FindBin qw($Bin);
use lib "$Bin/../lib";
use Getopt::Long qw(GetOptions);
use TEMMito::Lamellar qw(number);
use TEMMito::Golgi qw(load_profile golgi_context measure classify @FEATURES @EACH);
use TEMMito::Frames qw(read_table write_table context stem wanted num);

my $HELP = <<'TXT';
usage: measure-golgi.pl --images DIR --traces CSV --out CSV [options]

  --images DIR       folder holding the TIFFs, directly or one level down
  --traces CSV       columns file,stack,line,kind,x,y, one row per point in drawing order; frame
                     pixels, 0,0 = centre of the top left pixel. kind is cisterna (a centre line),
                     width (2 points across the cisterna of the same line) or outline (one closed
                     outline per stack). A condition column is carried over.
  --out CSV          one row per stack
  --each CSV         also one row per cisterna
  --cellmasks DIR    <stem>-cellmask.tif; without it the whole frame sets the grey scale
  --profile FILE     default profiles/golgi-20000x.profile
  --only NAME        one frame, matched against the end of the file stem
  --bar N            info-bar rows cropped from the bottom, default 0
TXT
my %o = (profile => "$Bin/../../profiles/golgi-20000x.profile", bar => 0);
Getopt::Long::Configure(qw(no_auto_abbrev no_ignore_case));
GetOptions(\%o, 'images=s', 'traces=s', 'out=s', 'each=s', 'cellmasks=s', 'profile=s', 'only=s', 'bar=i', 'help')
    or die $HELP;
if ($o{help}) { print $HELP; exit 0 }
defined $o{$_} or die "--$_ is needed\n$HELP" for qw(images traces out);

my $p = load_profile($o{profile});
my (%by, %stack);
for my $r (read_table($o{traces}, qw(file stack line kind x y))->@*) {
    my ($file, $id, $line, $kind) = map { $_ // '' } $r->@{qw(file stack line kind)};
    my $where = "$o{traces}, stack $id of $file";
    my @pt = map { number($r->{$_}, "$where: $_") } qw(x y);
    die "$where: kind is not cisterna, width or outline: $kind\n" unless $kind =~ /^(?:cisterna|width|outline)\z/;
    my $s = $stack{$file}{$id};
    push $by{$file}->@*, $s = $stack{$file}{$id} = { id => $id, condition => $r->{condition} // '', lines => [] } unless $s;
    if ($kind eq 'outline') { push $s->{outline}->@*, \@pt; $s->{outlines}{$line} = 1; next }
    if ($kind eq 'width')   { push $s->{wid}{$line}->@*, \@pt; push $s->{worder}->@*, $line if $s->{wid}{$line}->@* == 1; next }
    push $s->{lines}->@*, $s->{at}{$line} = { id => $line, p => [] } unless $s->{at}{$line};
    push $s->{at}{$line}{p}->@*, \@pt;
}

my @rows = ([ qw(file condition stack), @FEATURES, 'class' ]);
my @each = ([ qw(file condition stack line), @EACH ]);
for my $file (sort keys %by) {
    next unless wanted($file, $o{only});
    my $stem = stem($file);
    my $ctx  = context($o{images}, $file, $o{cellmasks}, $o{bar}, $p, \&golgi_context);
    for my $s ($by{$file}->@*) {
        for my $line (($s->{worder} // [])->@*) {
            my $l = $s->{at}{$line} or die "$stem $s->{id}: a width for line $line, which has no cisterna\n";
            $l->{w} = $s->{wid}{$line};
        }
        die "$stem $s->{id}: more than one outline\n" if keys %{ $s->{outlines} // {} } > 1;
        my $f = eval { measure($ctx, $s, $p) } // die "$stem $s->{id}: $@";
        push @rows, [ $file, $s->{condition}, $s->{id}, (map { num($f->{$_}) } @FEATURES), classify($f, $p) ];
        for my $e ($f->{each}->@*) { push @each, [ $file, $s->{condition}, $s->{id}, $e->{id}, map { num($e->{$_}) } @EACH ] }
    }
    say STDERR "$stem: ", scalar $by{$file}->@*, ' stacks';
}
write_table($o{out}, \@rows);
write_table($o{each}, \@each) if defined $o{each};
