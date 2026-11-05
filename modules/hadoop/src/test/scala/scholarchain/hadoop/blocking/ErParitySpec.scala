package scholarchain.hadoop.blocking

import org.scalatest.funsuite.AnyFunSuite
import scholarchain.core.ids.ExactIdentifiers
import scholarchain.core.model.*

/**
 * Golden vectors: the Hadoop blocking keys and the six raw features equal the entity-resolution
 * reference (`Blocking.keysFor`, `Features.rawFeatures`) on shared inputs. The vectors were
 * produced by running the reference once (generator source beside the file) and are checked in,
 * because the hadoop module may not depend on the entity-resolution module.
 */
final class ErParitySpec extends AnyFunSuite {

  private val lines =
    BlockFx.resourceText(BlockFx.VectorResource).linesIterator.filter(_.nonEmpty).toVector
  private val rows = lines.map(ujson.read(_).obj)
  private val mentions = rows.filter(_("type").str == "mention")
  private val pairs = rows.filter(_("type").str == "pair")

  private val allKinds = Vector(
    BlockingKeyKind.SurnameInitial,
    BlockingKeyKind.SurnameInitials,
    BlockingKeyKind.FullNameNormalized,
    BlockingKeyKind.SurnameCoauthor,
    BlockingKeyKind.SurnameVenueYear,
    BlockingKeyKind.SurnameAffiliation
  )

  private def sourceOf(wire: String): SourceType = SourceType.values.find(_.wire == wire).get

  /** Rebuilds the work of a vector (all its mentions) as a validated record. */
  private val members: Map[String, Member] = {
    val byWork = mentions.groupBy(_("work").str)
    byWork.flatMap { (workId, ms) =>
      val first = ms.head
      val names = first("names").arr.map(_.str).toVector
      def perPos[A](f: ujson.Obj => Option[A]): Map[Int, A] =
        ms.flatMap(m => f(m).map(v => m("position").num.toInt -> v)).toMap
      // An invalid ORCID cannot be part of a core work record: J01 omits it, so the reference sees
      // none either (its `ids(Orcid)` is empty after normalization).
      val orcids = perPos(m =>
        m("orcid") match {
          case ujson.Str(o) if ExactIdentifiers.normalize(IdentifierScheme.Orcid, o).isRight =>
            Some(o)
          case _ => None
        }
      )
      val affs = perPos(m => Some(m("affiliations").arr.map(_.str).toVector))
      val w = BlockFx.work(
        workId,
        sourceOf(first("source").str),
        first("dataset").str,
        first("version").str,
        first("record").str,
        names,
        first("year") match {
          case ujson.Num(y) => Some(y.toInt)
          case _ => None
        },
        orcids,
        affs,
        first("venue") match {
          case ujson.Str(v) if sourceOf(first("source").str) != SourceType.Dblp => Some(v)
          case _ => None
        }
      )
      Member.fromWork(w, "t").map(m => s"$workId#${m.pos}" -> m)
    }
  }

  test("the vectors cover every key kind, every raw feature and the awkward names") {
    assert(mentions.size >= 29 && pairs.size >= 300)
    assert(members.size == mentions.size)
    allKinds.foreach { k =>
      assert(
        mentions.exists(_("keys")(k.wire).arr.nonEmpty),
        s"no vector gives a non-empty ${k.wire} key"
      )
    }
    val featureNames = pairs.flatMap(_("rawFeatures").obj.keys).toSet
    assert(
      featureNames == Set(
        "year_distance",
        "same_venue",
        "same_orcid",
        "relative_position_distance",
        "shared_affiliation_count",
        "same_dataset"
      )
    )
    val names = mentions.flatMap(_("names").arr.map(_.str)).toSet
    assert(
      names.exists(_.contains("ü")) && names.exists(_.contains("ø")) && names.exists(
        _.contains(",")
      )
    )
    assert(names.exists(_.matches(".* [0-9]{4}$")) && names.exists(_.contains("von der")))
    // comma-form names whose given part ends in a particle (added in v2)
    assert(
      Set("Beethoven, Ludwig van", "de la Cruz, Maria", "Gogh, Vincent van", "Rossi, van")
        .subsetOf(names)
    )
  }

  test("blocking keys equal the entity-resolution reference for all six kinds") {
    mentions.foreach { m =>
      val member = members(m("id").str)
      allKinds.foreach { k =>
        val expected = m("keys")(k.wire).arr.map(_.str).toVector
        assert(member.keysFor(k) == expected, s"${m("id").str} ${k.wire}")
      }
    }
  }

  test("title kinds give no researcher blocking keys, as in the reference") {
    members.values.foreach { m =>
      assert(m.keysFor(BlockingKeyKind.TitleSignature).isEmpty)
      assert(m.keysFor(BlockingKeyKind.TitleYear).isEmpty)
    }
  }

  test("the six raw features equal the entity-resolution reference, including omitted ones") {
    pairs.foreach { p =>
      val a = members(p("a").str)
      val b = members(p("b").str)
      val expected = p("rawFeatures").obj.map((k, v) => k -> v.num).toMap
      assert(a.rawFeatures(b) == expected, s"${p("a").str} ${p("b").str}")
      assert(b.rawFeatures(a) == expected, s"symmetry ${p("a").str} ${p("b").str}")
    }
  }

  test("the feature names are exactly the policy-free list and avoid the reserved names") {
    val names = pairs.flatMap(_("rawFeatures").obj.keys).toSet
    val reserved =
      Set(
        "score",
        "confidence",
        "probability",
        "decision",
        "verdict",
        "match",
        "weight",
        "threshold"
      )
    assert(names.intersect(reserved).isEmpty)
  }
}
