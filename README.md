# TEMMitoMacro - an ImageJ/Fiji Macro #


**TEMMitoMacro** is a pair of open-source ImageJ and Fiji macros that, together, allow for the semi-automated batch analysis of mitchondrial morphology in TEM images.

Parameters analysed are based on previously implemented measures in the literature: area, area^2, form factor, aspect ratio, perimeter, circularity, Feret’s diameter and roundness (ie as per [Merrill, Flippo & Strack, 2017](https://link.springer.com/protocol/10.1007/978-1-4939-6890-9_2)).

TEMMitoMacro consistes of 2 Macro files: (1) ROIBatchGen, which allows for the selection of ROIs to be used by the second macro, (2)EM-MitoMorphMacro, which automatically analyses mitochondrial morphology in the generated ROI files and generates population statistics.
This macro pair was developed in collaboration with Erin Buchanan from the [O'Ryan Lab](https://geneticskidslab.wixsite.com/oryanlab) at the University of Cape Town.



**TEMMitoMacro** is available for download The .ijm files can be opened and run directly in Fiji/ImageJ.

## Scala version

This branch also contains a Scala port of the same two tools. Fiji's built-in Scala **scripts** currently fail (`ClassNotFoundException: rs$line$0`), so the port is a compiled ImageJ plugin JAR rather than `.scala` scripts.

The Scala build keeps the original preprocessing, threshold, morphology, size filter (`size=600-Infinity pixel`), `exclude` option, ROI zip layout, and metric definitions:

- FF = P²/(4πA)
- area-weighted FF = Σ(P²/4π) / ΣA
- AR = major/minor
- Area2 = mean(A²) / mean(A)²

`exclude` is unchanged from the macro. Analyze Particles drops any object that touches the ROI border, so a ROI drawn tightly around one mitochondrion can miss it. Draw each ROI around the cell.

Particle Area, Perim., Major, Minor, and FormFactor are the same columns the macro writes. The Scala results also store AspectRatio, Unit, PixelWidth, and PixelHeight on each particle. AspectRatio was already computed for the macro's Log line; it was not a Results column there. Adding these columns does not change the other measurements. The size filter is still in pixels. If a folder mixes magnifications, the run logs a warning and records it on the summary files; it still measures every image, as the macro does.

### Build

The Scala project uses [sbt](https://www.scala-sbt.org/) and [sbt-imagej](https://github.com/jpsacha/sbt-imagej) 2.2.1. It compiles with Scala 3.3.6 on JDK 17, 21, or 25. The plugin JAR does not bundle Scala or ImageJ. Fiji runs it with the Scala 3.3.0 library Fiji already ships.

```bash
./scripts/build-scala.sh
```

Without sbt, the script compiles with `scalac` 3.3.6 against the `ij.jar` in `/Applications/Fiji/jars` (or `FIJI_JARS`).

Copy `dist/TEMMitoMacro-scala.jar` into `Fiji/plugins` and restart Fiji. The commands appear under **Plugins ▸ TEMMitoMacro**.

To launch a sandbox ImageJ with the plugin installed:

```bash
cd scala && sbt ijRun
```

That writes `scala/sandbox/plugins/TEMMitoMacro/` and starts ImageJ. `sbt ijPrepareRun` only copies the jars.

### Headless batch measurement

ROI drawing still needs the Fiji GUI. After `ROIs/ROIs-<image>.zip` files exist:

```bash
./scripts/run-scala-headless.sh /path/to/condition/folder control .tif
```

ImageJ ROI Manager cannot start in true `--headless` mode, so this runner uses `xvfb-run` when no display is available. The batch run closes only the images it opened.

Outputs, matching the macros:

- `<condition>-Results.csv`
- `<condition>-Results with FF.csv`
- `Count Masks/<image>-CountMask-<roi>.tif` (the number is the ROI index)

The Scala run also writes:

- `<condition>-PerCell.csv` — the same formulae, one row per image and ROI (the cell), including a ROI that has no particle above the size filter. This is the table to aggregate per animal.
- `<condition>-Summary.csv` — the pooled mitochondrion mean the macro prints to the Log. The `Note` column says this is not the unit of analysis. A re-run replaces these tables, so an empty folder does not keep the previous summary.

Count masks are taken from the image id created by Analyze Particles, not from the window title.

### Lamellar-body screen

**Plugins ▸ TEMMitoMacro ▸ Lamellar Bodies** checks each body you have marked, with a point or a shape, on a 4000x frame (366.72 px/µm). It traces the outline, measures how much thin bright line lies inside, and labels the body `L?` (possibly lamellar), `D` (dark), `Dsat` (too dark to read), `O` (not dark), `edge` or `untraced`. The dialog asks for the profile file, `profiles/lamellar-4000x.profile`, which holds every cutoff.

The label tells you which bodies to look at. It is not a count of lamellar bodies: of 79 new bodies it flagged, 4 were lamellar. Read `L?`, `Dsat`, `edge` and `untraced` bodies by eye, without knowing the treatment group.

The same rule runs from the command line on a table of candidate positions (`file,cand_id,x,y,diam_um`), in Perl/PDL or in Scala:

```bash
perl pdl/bin/classify-lamellar.pl --images DIR --candidates candidates.csv --out calls.csv
./scripts/compare-pdl-scala-lamellar.sh --images DIR --candidates candidates.csv
./scripts/compare-pdl-scala-synthetic.sh      # both versions of both tools, on synthetic frames
```

The two versions take the same options (`perl pdl/bin/classify-lamellar.pl --help` lists them) and give the same table. Both stop, and say why, at a table without a needed column, a cell or profile value that is not a number, an option they do not know, a colour image, `--bar` taller than the frame, or a file name found in two subfolders.

The outline is traced from differences in grey level as the file counts them. The three cutoffs (`edge_rise`, `edge_rise_far`, `edge_slack` in the profile) hold for 16-bit frames. An 8-bit frame is refused until the profile gives values for it, and those need checking on bodies they were not chosen on.

### Mitochondria from outlines

**Plugins ▸ TEMMitoMacro ▸ Mitochondria (outlined)** measures each body you have drawn round on a 4000x frame (366.72 px/µm): area, perimeter, fitted-ellipse axes, aspect ratio, form factor and Feret diameter, taken from the outline itself. It also gives the length of dark lines inside. That length is not a cristae length. The dialog asks for the profile file, `profiles/mito-4000x.profile`.

Each body gets a label: `M?` (grey like a mitochondrion), `dark`, `pale`, `sharp` (stands out from the cytoplasm), `edge` or `untraced`. The label tells you which bodies to look at. On frames it was not fitted to, 14 of 22 `M?` bodies were mitochondria, and it missed 7 of 21.

From the command line, on a table of outlines (`file,body,x,y`, one row per vertex) or of candidate positions (`file,cand_id,x,y,diam_um`):

```bash
perl pdl/bin/measure-mito.pl --images DIR --contours contours.csv --out measures.csv
./scripts/compare-pdl-scala-mito.sh --images DIR --contours contours.csv
```

A drawn outline is measured on a frame of any bit depth. Only `--candidates`, which traces each point first, needs the 16-bit cutoffs above.

### Insulin granule screen

**Plugins ▸ TEMMitoMacro ▸ Insulin Granules** checks each position you have marked on a 4000x frame (366.72 px/µm). It outlines the body there from its halo and from a bright lumen, and labels it `mature?`, `immature?`, `empty?`, `not` or `edge`. The dialog asks for the profile file, `profiles/granule-4000x.profile`. Mature and immature are told apart by how dark the core is. Halo width is reported only, since the halo is largely a fixation artefact.

The labels tell you which positions to look at. On frames the rule was not fitted to, it kept 98 of 121 granules and 98 of its 297 labels were granules. Do not count the labels: counted that way they reversed the direction of the difference in mature granules. The labels it learned from came from AI readers.

```bash
perl pdl/bin/classify-granule.pl --images DIR --candidates candidates.csv --out calls.csv   # file,cand_id,x,y
./scripts/compare-pdl-scala-granule.sh --images DIR --candidates candidates.csv
```

### Golgi stacks from traced cisternae

**Plugins ▸ TEMMitoMacro ▸ Golgi Stacks (traced)** measures Golgi stacks whose cisternae you have traced. Draw a line along the middle of each cisterna and add it to the ROI Manager. To give a cisterna's width, draw a line across it and name it after the cisterna with `/w` added (`c1/w` for `c1`). For several stacks on one image, put each in its own ROI group or start the names with the stack (`A:c1`). An outline gives its area. The dialog asks for `profiles/golgi-20000x.profile` (395 px/µm).

For each stack it reports the number of cisternae, their total, longest and mean length, the drawn width, the lumen width found in the image, the spacing between neighbours and how parallel they run. The label (`stack`, `loose`, `single`, `outline`, `edge`) describes the drawing against the cutoffs in the profile. The tool finds no Golgi and does not judge whether what was traced is Golgi.

```bash
perl pdl/bin/measure-golgi.pl --images DIR --traces traces.csv --out stacks.csv --each cisternae.csv   # file,stack,line,kind,x,y
./scripts/compare-pdl-scala-golgi.sh --images DIR --traces traces.csv
```

`kind` is `cisterna`, `width` (two points, same `line` as its cisterna) or `outline`. `--bar` defaults to 0 here.

### EMPIAR-10982

The 100-image TEM half of [EMPIAR-10982](https://www.ebi.ac.uk/empiar/EMPIAR-10982/) (Conrad and Narayan) can fit an optional mask profile. Pancreas rows are held out. The fit does not replace the beta-cell macro: area, perimeter, and form factor change only when you pass the profile.

```bash
./scripts/fetch-empiar-10982.sh
./scripts/train-empiar-10982.sh
```

Measurement stays on the macro profile unless you pass the file:

```bash
./scripts/run-scala-headless.sh /path/to/folder control .tif scala/trained/empiar10982-tem.profile
```

The images stay in `data/` and are not committed.

### Tests

```bash
./scripts/test-scala.sh
FIJI=/path/to/fiji ./scripts/compare-ijm-scala.sh
```
