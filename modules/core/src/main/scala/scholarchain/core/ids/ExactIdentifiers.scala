package scholarchain.core.ids

import java.util.Locale

import scholarchain.core.model.{IdentifierOwnerKind, IdentifierScheme}

/**
 * Normalization and index-key functions for the exact-identifier schemes (jobs J03 and J04).
 *
 * Normalized value forms (all idempotent: normalizing a normalized value returns it unchanged):
 * {{{
 * DOI              lowercase DOI without resolver prefix              10.5555/example.2024.1
 * ARXIV            version-less arXiv ID without prefix               2101.00001, hep-th/9901001
 * ORCID            dddd-dddd-dddd-dddC, checksum valid, X uppercase   0000-0002-1825-0097
 * OPENALEX         W<digits> (work) or A<digits> (author), no URL     W2741809807
 * SEMANTIC_SCHOLAR paper:<40 lowercase hex> | corpus:<digits> | author:<digits>
 * }}}
 * Index key = scheme key prefix + ":" + normalized value, for example `doi:10.5555/example.2024.1`
 * or `s2:paper:<sha>`. The key is the J03 shuffle key; the J04 join groups by it.
 */
object ExactIdentifiers {

  private val OpenAlexLocal = "[WA][1-9][0-9]*".r
  private val S2Paper = "[0-9a-f]{40}".r
  private val S2Digits = "[1-9][0-9]*".r

  private def trimmed(raw: String): String = Option(raw).map(_.trim).getOrElse("")

  /** Normalizes a raw identifier of `scheme`, or explains why it is malformed. */
  def normalize(scheme: IdentifierScheme, raw: String): Either[String, String] = scheme match {
    case IdentifierScheme.Doi => StableIds.normalizeDoi(raw)
    case IdentifierScheme.Arxiv => StableIds.arxivWorkId(raw).map(_.stripPrefix("arxiv:"))
    case IdentifierScheme.Orcid => StableIds.orcidResearcherId(raw).map(_.stripPrefix("orcid:"))
    case IdentifierScheme.OpenAlex => normalizeOpenAlex(raw)
    case IdentifierScheme.SemanticScholar => normalizeS2(raw)
  }

  private def normalizeOpenAlex(raw: String): Either[String, String] = {
    val t = trimmed(raw)
    val local = Seq("https://openalex.org/", "http://openalex.org/", "openalex:")
      .find(p => t.toLowerCase(Locale.ROOT).startsWith(p))
      .map(p => t.substring(p.length))
      .getOrElse(t)
      .toUpperCase(Locale.ROOT)
    if (OpenAlexLocal.matches(local)) Right(local)
    else Left(s"malformed OpenAlex work or author ID: '$raw'")
  }

  private def normalizeS2(raw: String): Either[String, String] = {
    val t = trimmed(raw).toLowerCase(Locale.ROOT)
    val bad = Left(s"malformed Semantic Scholar ID: '$raw'")
    if (S2Paper.matches(t)) Right(s"paper:$t")
    else
      t.split(":", 2) match {
        case Array("paper", v) if S2Paper.matches(v) => Right(t)
        case Array("corpus" | "corpusid", v) if S2Digits.matches(v) => Right(s"corpus:$v")
        case Array("author", v) if S2Digits.matches(v) => Right(t)
        case _ => bad
      }
  }

  /** True when `value` is already in normalized form for `scheme`. */
  def isNormalized(scheme: IdentifierScheme, value: String): Boolean =
    value != null && normalize(scheme, value) == Right(value)

  /** The J03 index key of a raw identifier: normalizes first. */
  def indexKey(scheme: IdentifierScheme, raw: String): Either[String, String] =
    normalize(scheme, raw).map(v => s"${scheme.keyPrefix}:$v")

  /** The index key of an already-normalized value; fails if the value is not normalized. */
  def keyOfNormalized(scheme: IdentifierScheme, value: String): Either[String, String] =
    if (isNormalized(scheme, value)) Right(s"${scheme.keyPrefix}:$value")
    else Left(s"not a normalized ${scheme.wire} value: '$value'")

  /** Splits an index key back into scheme and normalized value. */
  def parseKey(key: String): Either[String, (IdentifierScheme, String)] =
    Option(key).toRight(s"index key is null").flatMap { k =>
      IdentifierScheme.values
        .find(s => k.startsWith(s.keyPrefix + ":"))
        .toRight(s"unknown identifier scheme in index key '$k'")
        .flatMap { s =>
          val v = k.substring(s.keyPrefix.length + 1)
          if (isNormalized(s, v)) Right((s, v)) else Left(s"malformed index key '$k'")
        }
    }

  /**
   * What an identifier can own. DOI and arXiv name works; ORCID names an author mention's asserted
   * identity; OpenAlex `W` is a work and `A` an author; S2 `paper:` and `corpus:` are works and
   * `author:` is an author.
   */
  def ownerKindOf(scheme: IdentifierScheme, value: String): Either[String, IdentifierOwnerKind] =
    if (!isNormalized(scheme, value)) Left(s"not a normalized ${scheme.wire} value: '$value'")
    else
      Right(scheme match {
        case IdentifierScheme.Doi | IdentifierScheme.Arxiv => IdentifierOwnerKind.Work
        case IdentifierScheme.Orcid => IdentifierOwnerKind.AuthorMention
        case IdentifierScheme.OpenAlex =>
          if (value.startsWith("W")) IdentifierOwnerKind.Work else IdentifierOwnerKind.AuthorMention
        case IdentifierScheme.SemanticScholar =>
          if (value.startsWith("author:")) IdentifierOwnerKind.AuthorMention
          else IdentifierOwnerKind.Work
      })
}
