package scholarchain.hadoop.blocking

import java.text.Normalizer
import java.util.Locale

/**
 * A personal name split into given-name tokens and a surname, after folding. This is the Hadoop
 * side's own implementation of the blocking-key name definitions of stage S05; it must agree with
 * the entity-resolution reference on every input. The agreement is asserted by the golden vectors
 * in `src/test/resources/golden/er-blocking-vectors-v2.jsonl` (generated from the reference).
 */
final case class ParsedName(
    raw: String,
    givenNames: Vector[String],
    surname: String,
    dblpSuffix: Option[String]
) {

  /** Surname without spaces: the blocking key of the surname. */
  def surnameKey: String = surname.replace(" ", "")

  /** One letter per given-name token. */
  def initials: String = givenNames.map(_.head).mkString

  def firstInitial: String = givenNames.headOption.map(_.head.toString).getOrElse("")

  /** Folded `given... surname`, without the DBLP suffix. */
  def full: String = (givenNames :+ surname).filter(_.nonEmpty).mkString(" ")
}

/**
 * Name normalization for blocking keys: NFKD fold with combining marks removed, a fixed table for
 * letters NFKD does not decompose, optional German umlaut expansion, name-order repair (`Surname,
 * Given`), particles that stay with the surname, generational suffixes dropped, and the DBLP
 * homonym suffix split off. Pure and deterministic.
 */
object NameKeys {

  private val Particles: Set[String] = Set(
    "van",
    "von",
    "de",
    "der",
    "den",
    "del",
    "della",
    "di",
    "da",
    "dos",
    "das",
    "du",
    "le",
    "la",
    "bin",
    "ibn",
    "al",
    "el",
    "ter",
    "ten"
  )
  private val Generational: Set[String] = Set("jr", "sr", "ii", "iii", "iv")
  private val DblpSuffix = "^(.*\\S)\\s+([0-9]{4})$".r

  private val Translit: Map[Char, String] = Map(
    'ß' -> "ss",
    'ø' -> "o",
    'Ø' -> "o",
    'æ' -> "ae",
    'Æ' -> "ae",
    'œ' -> "oe",
    'Œ' -> "oe",
    'đ' -> "d",
    'Đ' -> "d",
    'ð' -> "d",
    'Ð' -> "d",
    'ł' -> "l",
    'Ł' -> "l",
    'ı' -> "i",
    'þ' -> "th",
    'Þ' -> "th"
  )

  private val German: Map[Char, String] = Map(
    'ä' -> "ae",
    'Ä' -> "ae",
    'ö' -> "oe",
    'Ö' -> "oe",
    'ü' -> "ue",
    'Ü' -> "ue"
  )

  def fold(s: String, germanExpand: Boolean = false): String = {
    val pre = if (germanExpand) s.flatMap(c => German.getOrElse(c, c.toString)) else s
    val decomposed = Normalizer.normalize(pre, Normalizer.Form.NFKD).replaceAll("\\p{M}+", "")
    decomposed.flatMap(c => Translit.getOrElse(c, c.toString)).toLowerCase(Locale.ROOT)
  }

  def tokens(folded: String): Vector[String] =
    folded.split("[^\\p{L}\\p{N}]+").toVector.filter(_.nonEmpty)

  def cleanDisplay(s: String): String =
    Normalizer
      .normalize(Option(s).getOrElse(""), Normalizer.Form.NFC)
      .replaceAll("[\\p{Z}\\s]+", " ")
      .trim

  def parseName(raw: String, germanExpand: Boolean = false): ParsedName = {
    val cleaned = cleanDisplay(raw)
    val (base, suffix) = cleaned match {
      case DblpSuffix(b, n) => (b, Some(n))
      case _ => (cleaned, None)
    }
    val (ordered, surnameFirst) = base.indexOf(',') match {
      case -1 => (base, false)
      case i => (base.substring(0, i) + " , " + base.substring(i + 1), true)
    }
    val parts =
      if (surnameFirst) ordered.split(" , ", 2).toVector else Vector(ordered)
    val result =
      if (surnameFirst) {
        val sur = tokens(fold(parts(0), germanExpand)).filterNot(Generational.contains)
        val giv = tokens(fold(parts.lift(1).getOrElse(""), germanExpand))
          .filterNot(Generational.contains)
        // A trailing particle of the given part belongs to the surname ("Beethoven, Ludwig van"
        // is "Ludwig van Beethoven"), as in splitGivenSurname. At least one given token stays.
        var keep = giv.size
        while (keep > 1 && sur.nonEmpty && Particles.contains(giv(keep - 1))) keep -= 1
        (giv.take(keep), (giv.drop(keep) ++ sur).mkString(" "))
      } else {
        val ts = tokens(fold(parts.head, germanExpand)).filterNot(Generational.contains)
        splitGivenSurname(ts)
      }
    ParsedName(cleaned, result._1, result._2, suffix)
  }

  private def splitGivenSurname(ts: Vector[String]): (Vector[String], String) =
    if (ts.isEmpty) (Vector.empty, "")
    else if (ts.size == 1) (Vector.empty, ts.head)
    else {
      var start = ts.size - 1
      while (start > 1 && Particles.contains(ts(start - 1))) start -= 1
      (ts.take(start), ts.drop(start).mkString(" "))
    }

  /** DBLP venue key: the record key without its last segment, None with fewer than two segments. */
  def dblpVenueKey(dblpKey: String): Option[String] = {
    val segs = dblpKey.split("/").toVector
    if (segs.size >= 2) Some(segs.dropRight(1).mkString("/")) else None
  }

  /** `surnameKey|firstInitial` of a name: the coauthor comparison key. */
  def coauthorKey(rawName: String): String = {
    val n = parseName(rawName)
    s"${n.surnameKey}|${n.firstInitial}"
  }
}
