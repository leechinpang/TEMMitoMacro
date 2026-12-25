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

On a synthetic 8-bit fixture, particle Area, Perim., Major, Minor, and FormFactor matched the current `.ijm` pipeline.

### Build

Requires [scala-cli](https://scala-cli.virtuslab.org/) and a JDK:

```bash
./scripts/build-scala.sh
```

Copy `dist/TEMMitoMacro-scala.jar` into `Fiji/plugins` and restart Fiji. The commands appear under **Plugins ▸ TEMMitoMacro**.

### Headless batch measurement

ROI drawing still needs the Fiji GUI. After `ROIs/ROIs-<image>.zip` files exist:

```bash
./scripts/run-scala-headless.sh /path/to/condition/folder control .tif
```

ImageJ ROI Manager cannot start in true `--headless` mode, so this runner uses `xvfb-run` when no display is available. The batch run closes only the images it opened.

Outputs, matching the macros:

- `<condition>-Results.csv`
- `<condition>-Results with FF.csv`
- `Count Masks/<image>-CountMask-<n>.tif`

The Scala run also writes `<condition>-Summary.csv` with the pooled summary that the macro prints to the Log. Pooling mitochondria across cells is still not the final statistic; aggregate per cell/animal downstream.

### Tests

```bash
./scripts/test-scala.sh
FIJI=/path/to/fiji ./scripts/compare-ijm-scala.sh
```
