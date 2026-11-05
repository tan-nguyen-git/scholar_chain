package scholarchain.entityresolution.normalize

import java.text.Normalizer
import java.util.Locale

import scholarchain.core.ids.StableIds

/**
 * A personal name split into given-name tokens and a surname, after folding.
 *
 * @param givenNames
 *   folded given-name tokens in the order written (after name-order repair)
 * @param surname
 *   folded surname tokens joined by one space (particles such as `van der` stay with the surname)
 * @param dblpSuffix
 *   the four-digit homonym number that DBLP appends to a person label (`Wei Zhang 0003`), if any
 */
final case class ParsedName(
    raw: String,
    givenNames: Vector[String],
    surname: String,
    dblpSuffix: Option[String]
) {

  /** Surname without spaces: the blocking and comparison key of the surname. */
  def surnameKey: String = surname.replace(" ", "")

  /** One letter per given-name token. */
  def initials: String = givenNames.map(_.head).mkString

  def firstInitial: String = givenNames.headOption.map(_.head.toString).getOrElse("")

  /** Folded `given... surname`, without the DBLP suffix. */
  def full: String = (givenNames :+ surname).filter(_.nonEmpty).mkString(" ")

  /** Every folded token of the name, for containment tests (compound and swapped names). */
  def allTokens: Vector[String] = givenNames ++ surname.split(" ").toVector.filter(_.nonEmpty)
}

/**
 * Normalization shared by every feature, rule and blocking key (stage S05). Pure and deterministic.
 *
 * What is normalized: Unicode (NFKD, combining marks removed, a fixed transliteration table for
 * letters NFKD does not decompose), case, punctuation (every non-letter, non-digit becomes a
 * separator), white space, name order (`Surname, Given` is repaired to `Given Surname`), initials
 * (`J.K.` becomes the tokens `j k`), DBLP homonym suffixes (split off, never discarded), title
 * markup (XML/HTML tags and LaTeX commands), and DOI prefixes (delegated to core).
 */
object Normalize {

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

  /**
   * Folds `s`: optional German umlaut expansion (`ü` to `ue`), NFKD, removal of combining marks,
   * transliteration table, lower case. Punctuation is left alone.
   */
  def fold(s: String, germanExpand: Boolean = false): String = {
    val pre =
      if (germanExpand) s.flatMap(c => German.getOrElse(c, c.toString)) else s
    val decomposed = Normalizer.normalize(pre, Normalizer.Form.NFKD).replaceAll("\\p{M}+", "")
    decomposed.flatMap(c => Translit.getOrElse(c, c.toString)).toLowerCase(Locale.ROOT)
  }

  /** Splits folded text into tokens of letters and digits. */
  def tokens(folded: String): Vector[String] =
    folded.split("[^\\p{L}\\p{N}]+").toVector.filter(_.nonEmpty)

  /** Cleans a display name: NFC, collapsed white space, trimmed. Keeps case and punctuation. */
  def cleanDisplay(s: String): String =
    Normalizer
      .normalize(Option(s).getOrElse(""), Normalizer.Form.NFC)
      .replaceAll("[\\p{Z}\\s]+", " ")
      .trim

  /** Parses a person name. Never fails: an unparseable name has an empty surname. */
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

  /** Surname keys of a raw name: plain fold and German-expanded fold (`Müller` and `Mueller`). */
  def surnameKeys(raw: String): Set[String] =
    Set(parseName(raw).surnameKey, parseName(raw, germanExpand = true).surnameKey)
      .filter(_.nonEmpty)

  /** The DOI without resolver prefix, lower case, or None when it is not a valid DOI. */
  def doi(raw: String): Option[String] = StableIds.normalizeDoi(raw).toOption

  private val Tag = "<[^>]*>".r
  private val LatexCmd = "\\\\[a-zA-Z]+\\*?\\s*(\\{([^{}]*)\\})?".r

  /** Removes XML/HTML tags and LaTeX commands (keeping command arguments) and math delimiters. */
  def stripTitleMarkup(title: String): String = {
    val noTags = Tag.replaceAllIn(Option(title).getOrElse(""), " ")
    val noCmd = LatexCmd.replaceAllIn(
      noTags,
      m => java.util.regex.Matcher.quoteReplacement(Option(m.group(2)).getOrElse(" "))
    )
    noCmd.replace("$", " ").replace("{", " ").replace("}", " ")
  }

  /** Title key: markup removed, folded, punctuation and white space collapsed to single spaces. */
  def normalizeTitle(title: String): String =
    tokens(fold(stripTitleMarkup(title))).mkString(" ")

  /** Title tokens without stop words. */
  def titleTokens(title: String, stopwords: Set[String]): Set[String] =
    tokens(fold(stripTitleMarkup(title))).filterNot(stopwords.contains).toSet

  /**
   * DBLP venue key: the record key without its last segment (`conf/cvpr/Foo14` gives `conf/cvpr`).
   * None when the key has fewer than two segments.
   */
  def dblpVenueKey(dblpKey: String): Option[String] = {
    val segs = dblpKey.split("/").toVector
    if (segs.size >= 2) Some(segs.dropRight(1).mkString("/")) else None
  }
}
