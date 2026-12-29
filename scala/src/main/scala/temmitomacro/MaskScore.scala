package temmitomacro

/** Pixel scores for a mitochondria mask. Foreground is any non-zero byte.
  * Components are 8-connected, matching ImageJ particle connectivity.
  */
object MaskScore {
  def dice(pred: Array[Byte], gt: Array[Byte]): Double = {
    require(pred.length == gt.length, "prediction and label differ in length")
    var inter = 0L
    var predSum = 0L
    var gtSum = 0L
    var i = 0
    while (i < pred.length) {
      val p = (pred(i) & 0xff) != 0
      val g = (gt(i) & 0xff) != 0
      if (p) predSum += 1
      if (g) gtSum += 1
      if (p && g) inter += 1
      i += 1
    }
    if (predSum + gtSum == 0) 1.0 else (2.0 * inter) / (predSum + gtSum)
  }

  def foregroundCount(mask: Array[Byte]): Long = {
    var n = 0L
    var i = 0
    while (i < mask.length) {
      if ((mask(i) & 0xff) != 0) n += 1
      i += 1
    }
    n
  }

  /** Zero foreground components smaller than minArea. minArea <= 1 leaves the mask unchanged. */
  def keepMinArea(mask: Array[Byte], width: Int, height: Int, minArea: Int): Unit = {
    require(mask.length == width * height)
    if (minArea <= 1) return
    val n = mask.length
    val parent = new Array[Int](n)
    var i = 0
    while (i < n) {
      parent(i) = i
      i += 1
    }
    def find(start: Int): Int = {
      var root = start
      while (parent(root) != root) root = parent(root)
      var cursor = start
      while (parent(cursor) != root) {
        val next = parent(cursor)
        parent(cursor) = root
        cursor = next
      }
      root
    }
    def union(a: Int, b: Int): Unit = {
      val ra = find(a)
      val rb = find(b)
      if (ra != rb) parent(rb) = ra
    }
    def fg(idx: Int): Boolean = (mask(idx) & 0xff) != 0

    var y = 0
    while (y < height) {
      var x = 0
      while (x < width) {
        val idx = y * width + x
        if (fg(idx)) {
          if (x > 0 && fg(idx - 1)) union(idx, idx - 1)
          if (y > 0) {
            if (fg(idx - width)) union(idx, idx - width)
            if (x > 0 && fg(idx - width - 1)) union(idx, idx - width - 1)
            if (x + 1 < width && fg(idx - width + 1)) union(idx, idx - width + 1)
          }
        }
        x += 1
      }
      y += 1
    }

    val area = scala.collection.mutable.HashMap.empty[Int, Int]
    i = 0
    while (i < n) {
      if (fg(i)) {
        val root = find(i)
        area.update(root, area.getOrElse(root, 0) + 1)
      }
      i += 1
    }
    i = 0
    while (i < n) {
      if (fg(i) && area(find(i)) < minArea) mask(i) = 0
      i += 1
    }
  }
}
