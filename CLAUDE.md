# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this project is
Two Fiji/ImageJ macros (`.ijm`) for semi-automated measurement of mitochondrial
morphology in transmission electron microscopy (TEM) images, a Scala port of them
packaged as a Fiji plugin, and four tools written twice, in Perl/PDL and in the same plugin:
a lamellar-body screen, mitochondria measured from outlines, an insulin granule screen, and Golgi stacks measured from traced cisternae.

**Current goal:** use Fiji to read and analyse TEM images of pancreatic **beta cells**
(e.g. mitochondrial changes across experimental conditions), with results that hold
up in a paper: traceable to image/cell/animal, in calibrated units, and validated
against manual tracing.

## Files
| File | Role |
|---|---|
| `ROIBatchGen-windows.ijm` | Interactive. Opens each image in a folder; user draws ROIs (press `t` to add each to ROI Manager); saves `ROIs/ROIs-<image>.zip`. |
| `EM-MitoMorphMacr-windows.ijm` | Batch. Preprocesses each image, thresholds to a binary mask, loads the matching ROI zip, runs Analyze Particles per ROI, saves count masks and `<condition>-Results.csv`, then computes summary metrics (form factor, area-weighted FF, aspect ratio). |
| `scala/` | sbt project for the same two tools, compiled with Scala 3.3.6. [sbt-imagej](https://github.com/jpsacha/sbt-imagej) 2.2.1 packages the plugin and can start a sandbox ImageJ (`sbt ijRun`). The JAR does not bundle Scala; Fiji supplies scala3-library 3.3.0. |
| `pdl/` | The four tools in Perl/PDL: `lib/TEMMito/Lamellar.pm`, `Mito.pm`, `Granule.pm` and `Golgi.pm` (outline, features, rule), `Frames.pm` (tables, images and cell masks for the command lines), `bin/classify-lamellar.pl`, `measure-mito.pl`, `classify-granule.pl` and `measure-golgi.pl` (command lines), `t/` (tests on synthetic bodies). |
| `profiles/*-4000x.profile`, `golgi-20000x.profile` | Every cutoff and weight of the four rules, read by both versions, the outline tracer's three grey-level cutoffs included. The line-filter geometry is in the code. |
| `scripts/build-scala.sh` | Packages the plugin as `dist/TEMMitoMacro-scala.jar`, the JAR every script uses by default: with `sbt`, or with `scalac` 3.3.6 against Fiji's `ij.jar` where `sbt` is missing. Git ignores `dist/`, so rebuild after a change or a pull. |
| `README.md` | Short description; metrics follow Merrill, Flippo & Strack 2017. |
| `TEMMitoMacro-fixes.patch` | Already applied (commit #2); kept only for reference. Don't re-apply. |

Pipeline: images in one folder per condition → run ROIBatchGen → run EM-MitoMorph on
the same folder → per-particle CSV + summary printed to the Log window.

How the Scala side fits together: `Plugins.scala` holds the six Fiji menu commands
(also listed in `resources/plugins.config`) and `Main`, whose first argument (`roi`,
`mito`, `lamellar`, `mito-contours`, `granule`, `golgi`, `train-empiar`) picks the tool. `EMMitoMorph` mirrors
the macro and goes through ImageJ commands and the ROI Manager; `mito` runs it.
`Lamellar`, `Mito`, `Granule` and `Golgi` are plain arithmetic on arrays with no ImageJ state. `LamellarRun`,
`MitoRun`, `GranuleRun` and `GolgiRun` are their batch and Fiji shells, and `Frames` opens the images for all; `TEMMito::Frames` is
its Perl twin.
`Mito` uses the grey scale, tracer and line filter of `Lamellar`, in both languages, so a
change there moves both tools. `Granule` has its own grey scale and tracer and borrows the box blur
and the polygon geometry.

## Commands
```bash
cd pdl && prove -l t                      # Perl tests, about 12 s
cd pdl && prove -lv t/mito_measure.t      # one Perl file
./scripts/test-scala.sh                   # all Scala tests; needs sbt and a display
cd scala && sbt "testOnly temmitomacro.LamellarSuite"      # one Scala suite
./scripts/build-scala.sh                  # dist/TEMMitoMacro-scala.jar
./scripts/compare-ijm-scala.sh            # macro against Scala, synthetic image
./scripts/compare-pdl-scala-synthetic.sh  # PDL against Scala, all 4000x tools, synthetic frames, 40 s
./scripts/compare-pdl-scala-lamellar.sh --images DIR --candidates CSV --cellmasks DIR --only FRAME
./scripts/compare-pdl-scala-mito.sh --images DIR --contours CSV --cellmasks DIR --only FRAME
./scripts/compare-pdl-scala-granule.sh --images DIR --candidates CSV --cellmasks DIR --only FRAME
./scripts/compare-pdl-scala-golgi.sh --images DIR --traces CSV --cellmasks DIR --only FRAME
```
`sbt` is not installed on this Mac (checked 2026-12-29). `build-scala.sh` and `compare-ijm-scala.sh`
do without it (the second opens Fiji twice; on 2026-12-30 it matched 3 particles within 0.0001);
`test-scala.sh` does not. This runs the tests with `scalac` 3.3.6 and JUnit,
one suite at a time, in zsh:
```bash
cd scala; B=$(mktemp -d); J=/Applications/Fiji/jars
CP=$B:$J/ij-1.54p.jar:$(bfs ~/Library/Caches/Coursier -name "munit*_3-1.3.7.jar" -o -name "junit-interface-1.3.7.jar" -o -name "junit-4*.jar" -o -name "hamcrest-core-1.3.jar" | tr "\n" ":")
scalac -classpath $CP -d $B src/main/scala/temmitomacro/*.scala src/test/scala/temmitomacro/*.scala
java -Djava.awt.headless=true -cp "$CP$J/scala3-library_3-3.3.0.jar:$J/scala-library-2.13.10.jar" org.junit.runner.JUnitCore temmitomacro.MitoSuite
```
The PDL/Scala compare scripts take another build through `JAR=` (a jar or a class folder).
`-Djava.awt.headless=true` breaks `EMMitoMorphIntegrationSuite` (ROI Manager), not the rest.
That suite's first test opens the ImageJ window; on a busy Mac this alone can pass munit's
30 s limit and fail the test.

## How to run
- Fiji → Plugins ▸ Macros ▸ Run… → pick the `.ijm` file. Both macros prompt for the
  input folder, file suffix (default `.tif`) and a condition label.
- There is no headless entry point yet (macros use `getDirectory`/`Dialog`).
  Prefer converting inputs to script parameters (`#@ File (style="directory") input`,
  `#@ String condition`, …) so the batch macro can run headless:
  `ImageJ-<platform> --headless --console -macro EM-MitoMorphMacr-windows.ijm "input=…,condition=…"`.
- Recent Fiji (2.18+) names the launcher `fiji` rather than `ImageJ-<platform>`, e.g.
  `/Applications/Fiji/fiji --headless --console -macro file.ijm` on macOS. A small
  self-contained `.ijm` (no dialogs) runs this way, which is how to check a macro-language
  idiom before relying on it.
- Scala plugin: JDK 17, 21, or 25, then `./scripts/build-scala.sh`. Copy
  `dist/TEMMitoMacro-scala.jar` to `Fiji/plugins` and restart Fiji, or `cd scala && sbt ijRun`
  for a sandbox ImageJ. Headless measurement:
  `./scripts/run-scala-headless.sh INPUT CONDITION .tif`. ROI Manager needs a display.
  On Linux with no `DISPLAY`, the runner uses `xvfb-run`. On macOS it runs `fiji` directly.
- Keep the Scala port's preprocessing, threshold, morphology, size filter, and metric
  formulae identical to the `.ijm` files unless a measurement change is intentional
  and documented. Extra columns (AspectRatio, Unit, PixelWidth, PixelHeight) and
  `<condition>-PerCell.csv` do not replace the particle measurements. The size filter
  stays `size=600-Infinity pixel`.

## Language and coding conventions (ImageJ macro language)
- Build paths with `File.separator`; `getDirectory()` already returns a trailing
  separator, so don't add another.
- Track images by `getImageID()` / `selectImage(id)`, not by auto-generated window
  titles like `"Mask-"+m`.
- Initialise every accumulator before use; end statements with `;`.
- Call `run("Clear Results")` and reset the ROI Manager at the start of a run.
- Don't change global Fiji settings (e.g. `setOption("BlackBackground", …)`) without
  restoring the user's original value at the end. The macro language has no getter for
  BlackBackground; `blackBackgroundIsSet()` in EM-MitoMorph probes it (Convert to Mask
  gives an inverting LUT exactly when it is false).
- Use `setBatchMode(true)` in the non-interactive macro.
- Keep the two macros consistent: same folder layout, same recursion behaviour,
  same naming of ROI zips.

## Domain rules (don't break these)
- **Units:** check `getPixelSize(unit, pw, ph)` on every image. Size filters in
  `Analyze Particles` are in calibrated units unless `pixel` is given. Never mix
  images of different magnifications under pixel-based parameters
  (rolling ball 60, bandpass 8–60, size ≥600, subtract 100 all assume one
  magnification and bit depth).
- **Traceability:** every row in the results must carry image name, ROI index
  (= cell), and condition. Enable `display` (label) in Set Measurements and add
  explicit columns.
- **Unit of analysis:** mitochondria are nested in cells, cells in islets/animals.
  Don't report pooled per-mitochondrion means as the final statistic; export
  per-particle data and aggregate per cell/animal downstream (R).
- **Beta-cell specifics:** insulin secretory granules (dense core + halo), ER and
  lipid droplets can pass the threshold and size filter. Any change to
  preprocessing/threshold/morphology must be validated against manual tracing on a
  held-out set, ideally by an observer blinded to condition.
- Morphology ops (dilate/fill/close/erode/open) alter perimeter and therefore form
  factor; document any change and its validation result.
- Metric definitions: FF = P²/(4πA); area-weighted FF = Σ(P²/4π)/ΣA;
  AR = major/minor. Divide by totals, not by means.

## Lamellar-body screen
- **What it is.** Given candidate positions, it traces each body, measures the length of
  thin bright line inside it, and prints `L?`, `D`, `Dsat`, `O`, `edge` or `untraced`.
  `L?` says "read this one by eye", by the same criterion in every frame. **Do not report
  its counts as lamellar-body counts**: of 79 fresh bodies it flagged, 4 were lamellar.
- **There is no `L` class, on purpose.** A cutoff that was right for 7 of 8 bodies in the
  fitting set was right for 0 of 9 new ones. Test any new cutoff on bodies it was not
  fitted to, read blind.
- **`L?`, `Dsat`, `edge` and `untraced` are not negatives.** `Dsat` is clipped or too dark to
  read; the last two mean the rule could not look.
- **Give the batch a cell mask.** Without one the whole frame sets the grey scale, as it does
  in the Fiji menu command: on 168 candidates in 4 frames, 89% of calls stayed the same.
- **Masks and frames may be 8-bit, or signed or unsigned 16-bit.** ImageJ holds signed pixels with 32768
  added; `Frames.plane` takes it off. Read pixels through it, not through `getProcessor`.
- **Two versions, one rule.** Change `Lamellar.pm` and `Lamellar.scala` together, then run
  `compare-pdl-scala-lamellar.sh` on real frames. Cutoffs go in the profile, not in code.
- **Two shells, one behaviour.** `Frames.pm` and `Frames.scala` take and refuse the same input in the
  same words: a column that is missing, a cell or profile value that is not a number, an option
  neither knows (Perl takes no shortened one), `--bar` outside the frame, a colour image, a file name
  in two subfolders. Both write the same bytes wherever the numbers agree. Change them together;
  `t/command_lines.t` and `BatchSuite` hold the same cases.
- **The outline tracer counts grey levels of the file, not of the frame's own scale**: `edge_rise`,
  `edge_rise_far`, `edge_slack` (1800, 2500, 800) are for 16-bit frames. A frame whose greys span
  no more than `edge_rise` is refused, where it used to give a table of `untraced`. An 8-bit frame
  needs its own three values, and bodies it was not fitted to.
- **A call depends on where the candidate point sits.** With every point moved half a pixel in x and
  y, 18 of 447 bodies on six INS-1E frames changed class, 10 of them across `turns_min`
  (2026-12-30, no cell mask). Two candidate lists of the same bodies do not give the same calls,
  which is one more reason a call is not a count. The Fiji command takes a drawn shape's centre in
  pixel centres since that date, as the batch does.
- **Compare two outputs as numbers.** A value one rounding error from whole prints `1` in one
  language and `1.00000` in the other (1 field in 829 MIN-6 bodies). The compare scripts do.
- **One magnification.** The profile holds for HT7800 frames at 4000x (366.72 px/µm). Line
  widths and flank gaps are in pixels, so another magnification needs its own validation.
- **Read bodies blind.** Final classes come from readers who cannot see the treatment group:
  opaque file names, both groups shuffled together. The first INS-1E census was read frame by
  frame with the group in the file name, and only 7 of its 15 accepted bodies held up.
- **Neither census is complete.** The second blind sample found lamellar bodies in both groups
  that the first reading had called something else.
- **The frame is the unit here, and one passage is one biological replicate.** Exclude
  repeat exposures of a field (DMSO-30 repeats DMSO-29).
- The analysis scripts, the audit (`audit/AUDIT.md`) and all results are in
  `data/ins1e-lamellar/`, which git ignores: they exist only on this machine.

## Mitochondria from outlines (INS-1E, 4000x)
- **Outlines are drawn by hand.** No program here finds mitochondria in these frames. The 2026-12-28
  batch detectors (`data/ins1e-mito/pdl`, `scala`, `figures`) matched 0 of 48 and 2 of 35 traced
  bodies; do not use their counts or densities.
- **What it does.** `measure-mito.pl` and `Main mito-contours` measure size and shape from the polygon,
  not from a filled mask (a mask makes form factor 11-14% larger), then call each body `M?`, `dark`,
  `pale`, `sharp`, `edge` or `untraced`. Outlines are frame pixels with 0,0 at the centre of the
  top left pixel; ImageJ ROIs are half a pixel further on.
- **`M?` means "read by eye".** On 12 unseen frames it kept 14 of 21 mitochondria and 14 of 22 flags
  were right; among unselected bodies 2 of 9 were. Those frames are used up, so a new cutoff needs
  new ones. The labels came from two AI readers, not yet from a microscopist.
- **`fold_um` is dark line length, not cristae length.** It follows hand-reviewed fold traces
  loosely (rank correlation 0.59, 12 bodies).
- **The first DMSO/clozapine comparison rests on pooling.** Area and major axis differ only when each
  mitochondrion counts as independent; with bodies nested in frames nothing does. Neither blind
  reader called 7 of the 28 clozapine bodies a mitochondrion (DMSO 0 of 20). Show both tests.
- Audit: `data/ins1e-mito/audit/AUDIT.md`. Contours: `data/ins1e-mito/contours/`. The original scripts
  in `scripts/grok-original/` there overwrite saved results if run as they are. Git ignores all of it.

## Insulin granule screen (INS-1E, 4000x)
- **What it is.** Given candidate positions (`file,cand_id,x,y`), `classify-granule.pl` and `Main granule`
 outline each twice, from the halo and from a bright lumen, score both outlines, and print `mature?`,
 `immature?`, `empty?`, `not` or `edge`. It proposes no positions itself.
- **A `?` means "read by eye". Do not count the calls.** On 12 unseen frames it kept 98 of 121 granules
 and 98 of 297 flags were granules (15% of `mature?`). Counted as granules, the flags turned a
 clozapine/DMSO ratio of 0.79 for mature into 1.40. Those frames are used up.
- **The labels are AI calls** (Claude Fable 5.2), not a microscopist's. They agree poorly with the
 August 2026 labels (kappa 0.39) and keep 8 of the 27 hand marks on DMSO-27.
- **It does not transfer to another preparation.** Run unchanged (only `px_per_um` 395) against the
 2,374 granules a person marked on the MIN-6 20000x frames, it kept **15%** of them (81% on its own
 held-out INS-1E frames), named 53% of those as the person did (73%), and split mature from immature
 at AUC 0.695 (0.891). The size floor is not the cause: of the granules already inside 150-450 nm the
 scores kept 27%, and the median `rim_score` is 0.010 against a cutoff of 0.082. Those frames are
 within 8% of 4000x INS-1E in px/um, so **a profile belongs to a preparation, not just to a
 magnification**, and a cutoff fitted to keep 75% of a fitting set has no margin to travel on. It is
 not indiscriminate: 1% of random in-cell points were flagged. Do not refit on that set; it is the
 only human-labelled granule set here. `data/min6-isg/rule/` (PRESPEC, RESULTS, tables).
- **Both versions agree on 8-bit frames at 20000x**, the first check of this tool off INS-1E and off
 synthetic frames: 198 candidates on two MIN-6 frames, covering every call class and both tracers,
 `compare-pdl-scala-granule.sh` with `PROFILE=` and `--bar 0`, 0 differ. The Scala output also matches
 `data/min6-isg/rule/tables/calls.csv` row for row, so that folder's result does not depend on the language.
 `--only` cannot pick those frames: it anchors the name after a space or an underscore, and their stems
 separate the number with a hyphen. Rebuild first, since git ignores `dist/`.
- **Core darkness decides mature against immature.** Halo width did not (AUC 0.50 on test frames) and
 the halo is largely a fixation artefact; `rim_halo_nm` is reported only.
- Grey is in robust SD of the in-cell grey, so bit depth does not matter. Give the batch a cell mask.
- **The cell masks in `data/ins1e-lamellar/cellmask/` leave out cytoplasm** in 10 of 25 frames.
- Audit and the fit/test split: `data/ins1e-isg/audit/AUDIT.md`, `SPLIT.md`. The census is in
 `data/ins1e-isg/INS1E-ISG-methods-results.md`. Git ignores all of it.

## Golgi stacks from traced cisternae (MIN-6, 20000x)
- **Cisternae are traced by hand.** `measure-golgi.pl` and `Main golgi` take centre lines, optional widths and
 outlines (`file,stack,line,kind,x,y`) and report count, lengths, widths, spacing and parallelism per stack.
 Nothing here finds Golgi. `stack`, `loose` and `single` describe the drawing against the profile's cutoffs.
- Lengths in `profiles/golgi-20000x.profile` are in nm and um, so another magnification needs its `px_per_um`.
 `--bar` defaults to 0. In Fiji, line ROIs are in pixel centres already; outlines are shifted half a pixel.
- `lumen_nm` is read from the image and needs lines that lie in the lumen. Its threshold was set on four lines in one stack.
- **The main blind reading has not started.** In the pilot AI tracers drew schematic lines off the cisternae.
 A blinded survey of 18 test frames found 4.8 accepted stacks per 100 um2 of cytoplasm (AI readers, kappa 0.63),
 enough power only for a large effect. `data/min6-golgi/PLAN.md`, `PILOT.md`, `SURVEY.md`. Git ignores it.

## Lamellar bodies and mitochondria in MIN-6 (20000x)
- `data/min6-lamellar/`, `data/min6-mito/`, `data/min6-isg/` (gitignored). Each has its own CLAUDE.md.
- **The lamellar rule does not work on these frames**: 62% of lamellar bodies flagged against 64% of
  everything else. Counts come from blind readers, never from `L?`.
- **Image folders are not independent fields.** Four pairs show the same cells; `min6-lamellar` merges
  them into 20 regions, and `min6-mito` drops the 8 bodies outlined twice and tests by region
  (`key/regions.csv`). `min6-isg` still treats folders as fields.

## Known issues (code review, Nov 2026)
Fixed (commit #2, plus #8 on 2026-11-25). Checked by reading the code; none has been
run on real images yet:
1. Summary accumulators are now initialised.
2. Area-weighted FF divides by total area.
3. Area2 = mean(a²)/mean(a)², independent of particle count.
4. Size filter has the `pixel` keyword (still assumes one magnification; see Units).
6. A missing ROI zip skips the image; `roiManager("reset")` replaces `("delete")`.
   Untested: what ROIBatchGen saves when no ROI is drawn.
7. Neither macro recurses into subfolders; use one folder per condition.
8. The user's BlackBackground setting is saved at start and restored at the end
   (probe verified headless in Fiji 2.18: reports true/false correctly and restores).
10. Count-mask windows were tracked by title (`"Mask-"+m`). The macro now tracks
    duplicates and count masks by image id, and closes only the images that file opened.
    A re-run deletes the previous `<condition>-Results.csv` files first, because
    `saveAs("Results")` writes nothing when the table is empty.

Still open in the `.ijm` macros:
5. Results are cleared at start and rows carry Condition/Image/ROI/ROIName, but the
   summary metrics are only printed to the Log, not saved to a file.
   The Scala port writes `<condition>-Summary.csv` as well as printing the Log summary.
9. `exclude` drops particles touching the ROI border → bias if ROIs are drawn tightly.
   The Scala port keeps `exclude` so the numbers match the macro, and says so in
   `README.md`. Changing it would change the numbers.
11. If the macro aborts mid-run, BlackBackground stays false (restore is only at the end).
12. The macro leaves Set Measurements as it set it (its own columns, 5 decimals), whatever the
    user had chosen. Found 2026-12-29.

Scala port, relative to those items:
5. `<condition>-Summary.csv` is the pooled Log line. `<condition>-PerCell.csv` is one
   row per image and ROI, including a ROI with no particle above the size filter.
   A re-run replaces those tables. Pooled mitochondria are still not the unit of analysis.
10. Duplicates and count masks are taken from `WindowManager` ids (batch-mode ids
   included), and the TIFF name uses the ROI index.
11. `BlackBackground` and batch mode are restored in `finally`, including when the
   run throws. Non-interactive runs set batch mode on.
12. The Set Measurements columns and decimals are restored in the same `finally`
   (`EMMitoMorphIntegrationSuite` checks it).

## Testing
The lamellar tests in both languages use the same synthetic bodies (onion, solid, hollow,
saturated, none), and so do the mitochondria tests (ellipse with straight dark folds); change
them together. `pdl/t/lib/SyntheticBodies.pm` and `SyntheticBodies.scala` draw the same shapes from
different random streams, so the two test sets agree on classes, not on digits. For digits,
`compare-pdl-scala-synthetic.sh` writes the Perl frames to disk and runs both versions on them.
`t/command_lines.t` and `BatchSuite` run the two batch tools themselves, on input that is right
and on input each has to refuse.

The other Scala tests (`./scripts/test-scala.sh`): metric formulae, per-cell grouping, CSV
quoting, mixed-calibration detection, and a synthetic 8-bit ellipse fixture
generated at test time (`scala/src/test/scala/temmitomacro/SyntheticFixtures.scala`). The fixture is not
a committed image. `scripts/compare-ijm-scala.sh` runs the current macro steps
and the Scala port on that fixture and diffs Area, Perim., Major, Minor, and
FormFactor. `scripts/train-empiar-10982.sh` fits an optional mask profile on
the 100 TEM images in EMPIAR-10982. Pancreas rows are held out. The profile
does not replace the macro unless `--profile` is passed.

Still to add:
- `tests/expected/`: committed particle CSV for the fixture, once the numbers are
  confirmed against the macro on this machine.
- A small manually-traced validation set of real beta-cell TEM images
  (segmentation agreement, e.g. Dice/IoU; metric agreement, e.g. Bland–Altman).

## Data handling
- Don't commit raw TEM images, animal/patient identifiers, or result CSVs from real
  experiments. Keep only small synthetic fixtures in the repo.

## Working with Claude
- Make small, reviewable changes; explain any change to image-processing
  parameters and its expected effect on measurements.
- When unsure whether a change affects published numbers, flag it rather than
  silently changing behaviour.
