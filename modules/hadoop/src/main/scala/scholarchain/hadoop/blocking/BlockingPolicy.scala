package scholarchain.hadoop.blocking

import org.apache.hadoop.conf.Configuration
import scholarchain.core.json.{Json, Utf8Order}
import scholarchain.core.model.{BlockingKeyKind, LinkKind, MatchPolicy, OversizePolicy}

/**
 * The part of a [[MatchPolicy]] that blocking needs: the maximum block size, the key kinds and the
 * oversize policy, all read from the policy data. Thresholds, weights and the adjudication band are
 * not read, and `MatchPolicy.classify` is never called: Hadoop emits candidates and decides
 * nothing.
 */
final case class BlockingPolicy(
    policyVersion: String,
    linkKind: LinkKind,
    maxBlockSize: Int,
    oversizePolicy: OversizePolicy,
    primaryKinds: Vector[BlockingKeyKind],
    fallbackKinds: Vector[BlockingKeyKind]
) {
  def reblock: Boolean = oversizePolicy == OversizePolicy.FallbackKeys
}

object BlockingPolicy {

  /** Job configuration key that carries the policy JSON text to every task. */
  val ConfKey = "scholarchain.matchPolicy.json"

  /** Decodes (and validates, through core) a MatchPolicy JSON text. */
  def fromJson(text: String): BlockingPolicy =
    Json.decode[MatchPolicy](text) match {
      case Left(e) => throw new IllegalArgumentException(s"invalid match policy: ${e.message}")
      case Right(p) =>
        require(
          p.linkKind == LinkKind.MentionToResearcher,
          s"blocking supports MENTION_TO_RESEARCHER policies only, got ${p.linkKind.wire}"
        )
        require(p.maxBlockSize <= Int.MaxValue, s"maxBlockSize ${p.maxBlockSize} is too large")
        BlockingPolicy(
          p.policyVersion,
          p.linkKind,
          p.maxBlockSize.toInt,
          p.oversizePolicy,
          p.primaryKeyKinds,
          p.fallbackKeyKinds
        )
    }

  def read(c: Configuration): BlockingPolicy =
    Option(c.get(ConfKey)).filter(_.trim.nonEmpty) match {
      case Some(text) => fromJson(text)
      case None =>
        throw new IllegalStateException(s"missing job configuration $ConfKey (matchPolicy=...)")
    }
}

/**
 * Shuffle key of a block member: `<kind>:<P|F>:<escaped value>` `\u0001` `<mention id>` `\u0001`
 * `<input tag>`. The part before the first `\u0001` (the block) is the partition key and the
 * grouping key; the rest sorts the members inside a block by mention id (secondary sort), so a
 * reducer sees each block as a sorted stream and never has to hold more than `maxBlockSize + 1`
 * members.
 */
object BlockKey {
  val Sep = '\u0001'

  /** Escapes a backslash and every control character, so a key value never holds a separator. */
  def esc(s: String): String = {
    val b = new java.lang.StringBuilder(s.length)
    s.foreach { c =>
      if (c == '\\') b.append("\\\\")
      else if (c < 0x20) b.append(f"\\u${c.toInt}%04x")
      else b.append(c)
    }
    b.toString
  }

  def unesc(s: String): String = {
    val b = new java.lang.StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
      val c = s.charAt(i)
      if (c == '\\' && i + 1 < s.length && s.charAt(i + 1) == '\\') { b.append('\\'); i += 2 }
      else if (c == '\\' && i + 5 < s.length + 0 && s.charAt(i + 1) == 'u') {
        b.append(Integer.parseInt(s.substring(i + 2, i + 6), 16).toChar); i += 6
      } else { b.append(c); i += 1 }
    }
    b.toString
  }

  def block(kind: BlockingKeyKind, primary: Boolean, value: String): String =
    kind.wire + ":" + (if (primary) "P" else "F") + ":" + esc(value)

  def shuffleKey(block: String, mentionId: String, tag: String): String =
    block + Sep + mentionId + Sep + tag

  /** (kind, primary, value) of a block string. */
  def parse(block: String): (BlockingKeyKind, Boolean, String) = {
    val i = block.indexOf(':')
    val j = block.indexOf(':', i + 1)
    require(i > 0 && j > i, s"malformed block key: $block")
    val kind = BlockingKeyKind.values
      .find(_.wire == block.substring(0, i))
      .getOrElse(throw new IllegalStateException(s"unknown key kind in $block"))
    (kind, block.substring(i + 1, j) == "P", unesc(block.substring(j + 1)))
  }

  /** Comparison of two blocks in the same unsigned UTF-8 order the shuffle sort uses. */
  def compareBlocks(a: String, b: String): Int = Utf8Order.compare(a, b)
}
