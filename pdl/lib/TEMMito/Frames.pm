package TEMMito::Frames;
# What the command lines share: finding and opening a frame and its cell mask, reading and
# writing tables. scala/src/main/scala/temmitomacro/Frames.scala does the same for the plugin.
# The two have to accept and refuse the same input, and say so in the same words.
use v5.44;
use warnings;
use Exporter qw(import);
use Path::Tiny qw(path);
use Text::CSV_XS qw(csv);
use PDL;
use PDL::IO::Image;
use TEMMito::Lamellar qw(frame_context);

our @EXPORT_OK = qw(read_table write_table find_image read_grey context stem wanted num);

# Rows of a CSV as hashes. A missing column is refused: without diam_um every body would be
# traced at the smallest radius, with a warning and a full table of calls. As in the plugin, a
# blank line is not a row, and the byte-order mark Excel puts before "CSV UTF-8" is not part of
# the first column's name.
sub read_table ($file, @need) {
    die "no table $file\n" unless -f $file;
    my (@head, $rows);
    my $text = path($file)->slurp_raw =~ s/^\xEF\xBB\xBF//r;
    $rows = csv(in => \$text, headers => 'auto', keep_headers => \@head, skip_empty_rows => 1) if length $text;
    for my $name (@need) { die "$file has no column $name\n" unless grep { $_ eq $name } @head }
    return $rows // [];
}

# Line ends and quoting as the plugin writes them, so that the two outputs are the same bytes
# wherever the numbers are.
sub write_table ($file, $rows) {
    csv(in => $rows, out => "$file", eol => "\n", quote_space => 0, quote_binary => 0);
    return;
}

# The image may lie in the folder or one folder down. A name that is in several folders, and
# not in the folder itself, is refused: which of them a directory listing gives first is chance,
# and the two programs do not list alike.
sub find_image ($dir, $file) {
    my $top = path($dir)->child($file);
    return $top if $top->is_file;
    my @in = grep { $_->is_file } map { $_->child($file) } sort grep { $_->is_dir } (-d $dir ? path($dir)->children : ());
    die "no image $file under $dir\n" unless @in;
    die "$file is in more than one folder under $dir: " . join(', ', map { $_->parent->basename } @in) . "\n" if @in > 1;
    return $in[0];
}

# One grey plane, with the values that are in the file. A colour image has three planes.
sub read_grey ($file) {
    my $im = rimage("$file");
    die "$file is not a grey image\n" unless $im->ndims == 2;
    return $im;
}

sub stem ($file) { return $file =~ s/\.tiff?$//ir }

# --only NAME, matched against the end of the file stem.
sub wanted ($file, $only) { return !defined $only || stem($file) =~ /(?:^|[ _])\Q$only\E$/ }

# The frame without its info bar, on its own grey scale. $make, when given, builds another
# context from the same frame and mask.
sub context ($images, $file, $cellmasks, $bar, $p, $make = \&frame_context) {
    my $raw = read_grey(find_image($images, $file));
    my $h   = $raw->dim(1);
    # a negative slice end counts from the bottom: --bar 104 on 100 rows would keep 96 of them
    die "--bar $bar leaves no row of $file, which has $h\n" unless $bar >= 0 && $bar < $h;
    my $im = $raw->slice(':,0:' . ($h - 1 - $bar))->sever;
    my $cell;
    if (defined $cellmasks) {
        my $m = path($cellmasks)->child(stem($file) . '-cellmask.tif');
        die "no cell mask $m\n" unless $m->is_file;
        $cell = read_grey($m);
        die "$m is not the size of the cropped frame\n" unless $cell->dim(0) == $im->dim(0) && $cell->dim(1) == $im->dim(1);
    }
    return $make->($im, $cell, $p);
}

# Whole numbers bare, others to 5 decimals. A value one rounding error from a whole number
# prints with its decimals (1.00000), so compare two outputs as numbers, not as text.
sub num ($v) { return $v == int $v ? $v : sprintf '%.5f', $v }

1;
