package scholarchain.storage.directory

import java.text.Normalizer
import java.util.Locale

import scala.collection.mutable.ArrayBuffer

import scholarchain.core.json.Utf8Order

/**
 * The name similarity of the local researcher directory: a deterministic score in [0, 1] of how
 * well a typed name matches one name variant, by NORMALISED-NAME TOKEN MATCH.
 *
 * WHAT IT IS NOT. It is not an entity-resolution feature, a match decision or a probability. It
 * ranks directory candidates and is compared with a caller's similarity floor; it never selects a
 * candidate (choosing, and abstaining, is the resolver's rule in
 * [[scholarchain.core.model.ResearcherResolution]]). It knows nothing of the entity-match policy.
 *
 * DEFINITION (version [[Version]]).
 *   1. Normalise each name: Unicode NFKD, drop combining marks, lower-case (root locale), split on
 *      every run of characters that are not letters or digits, drop empty tokens. So "José Müller",
 *      "jose muller" and "Müller, José" all give the tokens {jose, muller}.
 *   2. Match tokens as multisets, order ignored. First every EXACT token pair is matched (weight
 *      1). Then each remaining one-character token (an initial) of one side is matched to the first
 *      remaining longer token of the other side, in unsigned UTF-8 order, that starts with it
 *      (weight [[InitialWeight]]); the term's initials are matched first, then the variant's.
 *   3. score = 2 * (sum of weights) / (term tokens + variant tokens), a Dice coefficient. It is 0
 *      when either side has no token, and 1 exactly when the two token multisets are equal.
 *
 * Examples: "Josiah Carberry" vs "Josiah Carberry" is 1.0; "J Carberry" vs "Josiah Carberry" is
 * 0.75; "Carberry" vs "Josiah Carberry" is 0.667; "Ada Lovelace" vs "Ada Example" is 0.5; "Zygmunt
 * Nobody" vs "Josiah Carberry" is 0.0.
 */
object NameSimilarity {

  /** The version label of this definition; a change of the definition changes it. */
  val Version = "name-token-dice-v1"

  /** Weight of an initial matched to a longer token. */
  val InitialWeight = 0.5

  private val Marks = "\\p{M}+".r
  private val Separators = "[^\\p{L}\\p{N}]+"

  /** The normalised tokens of a name, in input order. A null name has none. */
  def tokens(name: String): Vector[String] =
    if (name == null) Vector.empty
    else {
      val decomposed = Normalizer.normalize(name, Normalizer.Form.NFKD)
      Marks
        .replaceAllIn(decomposed, "")
        .toLowerCase(Locale.ROOT)
        .split(Separators)
        .toVector
        .filter(_.nonEmpty)
    }

  /** The score of two token lists, by the definition above. */
  def score(term: Vector[String], variant: Vector[String]): Double = {
    val t = Option(term).getOrElse(Vector.empty)
    val v = Option(variant).getOrElse(Vector.empty)
    if (t.isEmpty || v.isEmpty) 0.0
    else {
      val tRest = ArrayBuffer.from(t.sorted(using Utf8Order.ordering))
      val vRest = ArrayBuffer.from(v.sorted(using Utf8Order.ordering))
      var exact = 0
      t.sorted(using Utf8Order.ordering).foreach { token =>
        val at = vRest.indexOf(token)
        if (at >= 0) {
          vRest.remove(at)
          tRest.remove(tRest.indexOf(token))
          exact += 1
        }
      }
      var initials = 0
      def matchInitials(short: ArrayBuffer[String], long: ArrayBuffer[String]): Unit =
        short.toVector.filter(_.length == 1).foreach { initial =>
          val at = long.indexWhere(l => l.length > 1 && l.startsWith(initial))
          if (at >= 0) {
            long.remove(at)
            short.remove(short.indexOf(initial))
            initials += 1
          }
        }
      matchInitials(tRest, vRest)
      matchInitials(vRest, tRest)
      val raw = 2.0 * (exact.toDouble + InitialWeight * initials) / (t.size + v.size).toDouble
      math.max(0.0, math.min(1.0, raw))
    }
  }

  /** The score of two names. */
  def of(term: String, variant: String): Double = score(tokens(term), tokens(variant))
}
