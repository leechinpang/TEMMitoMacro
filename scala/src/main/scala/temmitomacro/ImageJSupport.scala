package temmitomacro

import ij.IJ
import ij.ImageJ
import ij.ImagePlus
import ij.Prefs
import ij.WindowManager
import ij.io.FileSaver
import ij.plugin.frame.RoiManager
import java.awt.GraphicsEnvironment
import java.io.File

object ImageJSupport {
  def ensureImageJ(): Unit = {
    if (IJ.getInstance() == null) {
      if (GraphicsEnvironment.isHeadless) new ImageJ(ImageJ.NO_SHOW)
      else new ImageJ()
    }
  }

  def listImages(inputDir: File, suffix: String): Seq[File] = {
    val files = Option(inputDir.listFiles()).getOrElse(Array.empty[File])
    files
      .filter(f => f.isFile && f.getName.endsWith(suffix))
      .sortBy(_.getName)
      .toSeq
  }

  def imageStem(file: File, suffix: String): String = {
    val name = file.getName
    if (name.endsWith(suffix)) name.substring(0, name.length - suffix.length) else name
  }

  def roiManager(): RoiManager = {
    val existing = RoiManager.getInstance()
    if (existing != null) existing
    else new RoiManager()
  }

  def closeImage(imp: ImagePlus): Unit = {
    if (imp != null) {
      imp.changes = false
      imp.close()
    }
  }

  def closeImages(ids: Iterable[Int]): Unit = {
    ids.foreach { id =>
      closeImage(WindowManager.getImage(id))
    }
  }

  def currentImageIds: Set[Int] = {
    Option(WindowManager.getIDList).map(_.toSet).getOrElse(Set.empty)
  }

  def imageById(id: Int): ImagePlus = {
    val imp = WindowManager.getImage(id)
    if (imp == null) {
      throw new IllegalStateException(s"Image ID $id is no longer open")
    }
    imp
  }

  /** Window ids plus Interpreter batch-mode ids. ImageJ image ids are negative. */
  def openImageIds(): Set[Int] =
    Option(WindowManager.getIDList).map(_.toSet).getOrElse(Set.empty)

  def imagesCreatedSince(before: Set[Int]): Seq[ImagePlus] = {
    val ids = Option(WindowManager.getIDList).map(_.toSeq).getOrElse(Seq.empty)
    ids.filterNot(before.contains).flatMap(id => Option(WindowManager.getImage(id)))
  }

  /** ImageJ ids decrease as images are created, so the newest id is the minimum.
    * A title prefix wins when one command opens more than one image.
    */
  def imageCreatedSince(before: Set[Int], titlePrefix: String = ""): Option[ImagePlus] = {
    val created = imagesCreatedSince(before)
    val preferred =
      if (titlePrefix.isEmpty) Seq.empty
      else created.filter(imp => Option(imp.getTitle).exists(_.startsWith(titlePrefix)))
    val pool = if (preferred.nonEmpty) preferred else created
    if (pool.isEmpty) None else Some(pool.minBy(_.getID))
  }

  def saveTiff(imp: ImagePlus, path: String): Unit = {
    val withExt = if (path.toLowerCase.endsWith(".tif") || path.toLowerCase.endsWith(".tiff")) path else path + ".tif"
    val ok = new FileSaver(imp).saveAsTiff(withExt)
    if (!ok) {
      throw new RuntimeException(s"Could not save TIFF: $withExt")
    }
  }

  /** ImageJ 1.x exposes the preference that the macro language cannot read. */
  def blackBackground: Boolean = Prefs.blackBackground

  def blackBackground_=(value: Boolean): Unit = {
    Prefs.blackBackground = value
  }
}
