# The two command lines, on synthetic frames. Until 2026-12-29 nothing tested them, and they
# were where the Perl and the Scala version parted: ids compared as numbers, the same file name
# in two folders, --bar larger than the frame, a colour image, a missing column, a shortened
# option. scala/src/test/scala/temmitomacro/BatchSuite.scala holds the plugin to the same cases.
use v5.44;
use warnings;
use FindBin qw($Bin);
use lib "$Bin/../lib", "$Bin/lib";
use Test2::V0 '!float';
use Test2::Plugin::NoWarnings;
use Path::Tiny qw(path);
use PDL;
use PDL::IO::Image;
use SyntheticBodies qw(frame mito_frame ellipse);

my $DIR = Path::Tiny->tempdir;

# exit status and what the program wrote to the error stream
sub run ($script, @args) {
    my $err = $DIR->child('stderr.txt');
    my $pid = fork // die "cannot fork: $!";
    if (!$pid) { open STDERR, '>', "$err" or die; exec $^X, "$Bin/../bin/$script", @args; die "cannot run $script: $!" }
    waitpid $pid, 0;
    return ($? >> 8, $err->slurp_utf8);
}

sub table ($name, @lines) { my $f = $DIR->child($name); $f->spew_utf8(map { "$_\n" } @lines); return "$f" }

my $frames = $DIR->child('frames'); $frames->mkpath;
wimage(frame(kind => 'onion'), $frames->child('onion 1.tif')->stringify);
wimage(mito_frame(folds => 3), $frames->child('mito 1.tif')->stringify);
wimage((frame(kind => 'onion')->double / 256)->rint->byte, $frames->child('eight.tif')->stringify);
wimage((random(40, 30, 3) * 255)->byte, $frames->child('colour.tif')->stringify);
my $out = $DIR->child('out.csv');
my @lam = ('classify-lamellar.pl', '--images', "$frames", '--bar', 0, '--out', "$out");

subtest 'a call on a synthetic body, written as the plugin writes it' => sub {
    my ($exit, $err) = run(@lam, '--candidates', table('names.csv', 'file,cand_id,x,y,diam_um', 'onion 1.tif,a-1,100,100,0.327', 'onion 1.tif,a-2,150,40,0.1'));
    is $exit, 0, 'ran' or diag $err;
    like $err, qr/^onion 1: 2 candidates$/m;
    unlike $err, qr/numeric/, 'ids are names: no warning that a-1 is not a number';
    my @named = $out->lines_raw;
    is $named[0], "file,cand_id,x,y,det_diam_um,found,traced,edge,area_px,diam_um,aspect,u_mean,speckle,turns,class\n", 'header, ending in a line feed';
    like $named[1], qr/^onion 1\.tif,a-1,100,100,0\.327,\d+,1,0,\d+,.*,L\?\n$/, 'a name with a space is not quoted';
    # compared as numbers, a-1 and a-2 are both 0 and each body lost every neighbour
    run(@lam, '--candidates', table('numbers.csv', 'file,cand_id,x,y,diam_um', 'onion 1.tif,1,100,100,0.327', 'onion 1.tif,2,150,40,0.1'));
    is [ map { s/^onion 1\.tif,a-/onion 1.tif,/r } @named ], [ $out->lines_raw ], 'the same rows under number ids';
    # as Excel on Windows saves "CSV UTF-8": a byte-order mark, CR LF, a blank last line
    $DIR->child('excel.csv')->spew_raw("\xEF\xBB\xBF" . join '', map { "$_\r\n" } 'file,cand_id,x,y,diam_um', 'onion 1.tif,a-1,100,100,0.327', 'onion 1.tif,a-2,150,40,0.1', '');
    ($exit, $err) = run(@lam, '--candidates', $DIR->child('excel.csv')->stringify);
    is [ $exit, $out->lines_raw ], [ 0, @named ], 'the same rows from a table saved by Excel' or diag $err;
};

subtest 'input that cannot be right is refused, in words' => sub {
    my $one = table('one.csv', 'file,cand_id,x,y,diam_um', 'onion 1.tif,1,100,100,0.327');
    my $refused = sub ($why, $want, @args) {
        my ($exit, $err) = run(@args);
        ok $exit != 0, "$why: stops";
        like $err, $want, "$why: says why";
    };
    $refused->('a bar as tall as the frame', qr/^--bar 200 leaves no row of onion 1\.tif, which has 200$/m, @lam, '--candidates', $one, '--bar', 200);
    $refused->('a colour image', qr/colour\.tif is not a grey image/, @lam, '--candidates', table('colour.csv', 'file,cand_id,x,y,diam_um', 'colour.tif,1,20,15,0.3'));
    $refused->('a shortened option', qr/Unknown option: cellmask/, @lam, '--candidates', $one, '--cellmask', "$frames");
    $refused->('a missing column', qr/has no column diam_um/, @lam, '--candidates', table('short.csv', 'file,cand_id,x,y', 'onion 1.tif,1,100,100'));
    $refused->('a word for a number', qr/body 1 of onion 1\.tif: x is not a number: abc/, @lam, '--candidates', table('word.csv', 'file,cand_id,x,y,diam_um', 'onion 1.tif,1,abc,100,0.327'));
    $refused->('an 8-bit frame', qr/^eight 1: .*no outline can be traced/m, @lam, '--candidates', table('eight.csv', 'file,cand_id,x,y,diam_um', 'eight.tif,1,100,100,0.327'));
    $refused->('a table that is not there', qr/^no table .*nowhere\.csv$/m, @lam, '--candidates', $DIR->child('nowhere.csv')->stringify);
    $refused->('a profile that is not there', qr/^no profile .*nowhere\.profile$/m, @lam, '--candidates', $one, '--profile', $DIR->child('nowhere.profile')->stringify);
};

subtest 'a file name in two folders is refused unless the folder itself has it' => sub {
    my $two = $DIR->child('two');
    $_->mkpath for $two->child('a'), $two->child('b');
    $frames->child('onion 1.tif')->copy($two->child($_, 'x.tif')) for qw(a b);
    my @args = ('classify-lamellar.pl', '--images', "$two", '--bar', 0, '--out', "$out", '--candidates', table('x.csv', 'file,cand_id,x,y,diam_um', 'x.tif,1,100,100,0.327'));
    my ($exit, $err) = run(@args);
    ok $exit != 0, 'stops';
    like $err, qr/x\.tif is in more than one folder under .*: a, b/;
    $frames->child('onion 1.tif')->copy($two->child('x.tif'));
    is [ (run(@args))[0] ], [0], 'the folder itself comes first';
};

subtest 'mitochondria from contours and from points' => sub {
    my @mito = ('measure-mito.pl', '--images', "$frames", '--bar', 0, '--out', "$out");
    my $n    = 0;
    my $body = sub ($file, $id, $c) { map { join ',', $file, $id, $_->@* } @$c };
    my ($exit, $err) = run(@mito, '--contours', table('c.csv', 'file,body,x,y', $body->('mito 1.tif', 'm 1', ellipse(150, 150, 90, 45))));
    is $exit, 0, 'ran' or diag $err;
    # pi 90 45 px at 366.72 px/um, less what 40 straight sides cut off; dark from its folds and membrane
    like [ $out->lines_raw ]->[1], qr/^mito 1\.tif,,m 1,40,0\.09422,.*,dark\n$/, 'one row for the 40 vertices';
    ($exit, $err) = run(@mito, '--contours', table('bow.csv', 'file,body,x,y', $body->('mito 1.tif', 'bow', [ [ 100, 100 ], [ 150, 150 ], [ 150, 100 ], [ 100, 150 ] ])));
    ok $exit != 0, 'a contour that crosses itself stops the run';
    like $err, qr/^mito 1 bow: sides 0 and 2 of the contour cross$/m, 'and is named';
    # a drawn contour needs no tracer, so the grey levels of the file do not matter
    is [ (run(@mito, '--contours', table('c8.csv', 'file,body,x,y', $body->('eight.tif', 'e', ellipse(100, 100, 60, 60)))))[0] ], [0], 'an 8-bit frame is measured from a contour';
    ($exit, $err) = run(@mito, '--candidates', table('p8.csv', 'file,cand_id,x,y,diam_um', 'eight.tif,1,100,100,0.327'));
    ok $exit != 0, 'but a point on it cannot be outlined';
    like $err, qr/^eight 1: .*no outline can be traced/m;
    ($exit, $err) = run(@mito, '--candidates', table('p.csv', 'file,cand_id,x,y,diam_um', 'mito 1.tif,p-1,150,150,0.5', 'mito 1.tif,p-2,20,280,0.2'));
    is $exit, 0, 'points are outlined first' or diag $err;
    like [ $out->lines_raw ]->[2], qr/^mito 1\.tif,,p-2,0,0,.*,untraced\n$/, 'a point on nothing is untraced';
};

done_testing;
