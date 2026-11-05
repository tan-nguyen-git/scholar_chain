package scholarchain.entityresolution.normalize

/** String and set similarity functions. Pure, deterministic, results in [0, 1]. */
object Similarity {

  /** Jaro-Winkler similarity with the standard prefix scale 0.1 and prefix length at most 4. */
  def jaroWinkler(a: String, b: String): Double =
    if (a.isEmpty && b.isEmpty) 1.0
    else if (a.isEmpty || b.isEmpty) 0.0
    else {
      val j = jaro(a, b)
      val prefix = a.zip(b).takeWhile((x, y) => x == y).size.min(4)
      j + prefix * 0.1 * (1.0 - j)
    }

  private def jaro(a: String, b: String): Double =
    if (a == b) 1.0
    else {
      val window = (math.max(a.length, b.length) / 2 - 1).max(0)
      val aMatched = Array.fill(a.length)(false)
      val bMatched = Array.fill(b.length)(false)
      var matches = 0
      for (i <- a.indices) {
        val from = (i - window).max(0)
        val to = (i + window + 1).min(b.length)
        var k = from
        var found = false
        while (!found && k < to) {
          if (!bMatched(k) && a(i) == b(k)) {
            aMatched(i) = true
            bMatched(k) = true
            matches += 1
            found = true
          }
          k += 1
        }
      }
      if (matches == 0) 0.0
      else {
        var transpositions = 0
        var p = 0
        for (i <- a.indices if aMatched(i)) {
          while (!bMatched(p)) p += 1
          if (a(i) != b(p)) transpositions += 1
          p += 1
        }
        val m = matches.toDouble
        (m / a.length + m / b.length + (m - transpositions / 2.0) / m) / 3.0
      }
    }

  /** |A intersect B| / |A union B|; 0 when both are empty. */
  def jaccard[A](a: Set[A], b: Set[A]): Double = {
    val union = a.union(b).size
    if (union == 0) 0.0 else a.intersect(b).size.toDouble / union
  }
}
