package scholarchain.core.ids

import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.{Locale, UUID}

import scholarchain.core.json.Utf8Order
import scholarchain.core.model.{
  DocumentKind,
  EdgeType,
  EvidenceType,
  LinkKind,
  NodeType,
  WindowKind
}

/** Shapes of every stable identifier. `isValid` is the single malformed-ID check. */
enum IdKind(val label: String) {
  case Work extends IdKind("work ID")
  case Researcher extends IdKind("researcher ID")
  case Mention extends IdKind("author mention ID")
  case Venue extends IdKind("venue ID")
  case Institution extends IdKind("institution ID")
  case Topic extends IdKind("topic ID")
  case CoauthorEdge extends IdKind("coauthor edge ID")
  case GraphEdge extends IdKind("graph edge ID")
  case Evidence extends IdKind("evidence ID")
  case Chunk extends IdKind("chunk ID")
  case Profile extends IdKind("profile ID")
  case Bundle extends IdKind("evidence bundle ID")
  case Claim extends IdKind("claim ID")
  case Decision extends IdKind("match decision ID")
  case Candidate extends IdKind("match candidate ID")
  case Block extends IdKind("blocking block ID")
  case ReviewItem extends IdKind("review item ID")
  case Snapshot extends IdKind("dataset snapshot ID")
  case Assignment extends IdKind("cluster assignment ID")
  case Component extends IdKind("connected component ID")
  case Community extends IdKind("community ID")
  case Path extends IdKind("coauthor path ID")
  case Window extends IdKind("time window ID")
  case Run extends IdKind("run ID")
  case Query extends IdKind("query ID")
  case ContentHash extends IdKind("content hash")

  /** `job-` + a random version 4 UUID ([[RunIds.newJobId]]). Phase 10. */
  case Job extends IdKind("query job ID")

  /**
   * `idk:` + a keyed hash of an `Idempotency-Key` ([[StableIds.idempotencyKeyHash]]); the raw key
   * is never stored. Phase 10.
   */
  case IdempotencyKey extends IdKind("idempotency key hash")

  def isValid(s: String): Boolean = s != null && StableIds.isValid(this, s)
}

/**
 * Stable identifier functions. All are pure and deterministic, except `RunIds.newRunId`,
 * `RunIds.newQueryId` and `RunIds.newJobId`, which are random by design.
 *
 * Hash construction, used by every hashed ID:
 * {{{
 * enc(s)           = ascii(decimal byte length of utf8(s)) ++ ":" ++ utf8(s)
 * H(tag, f1..fn)   = lowercase hex( SHA-256( enc(tag) ++ enc(f1) ++ ... ++ enc(fn) ) )
 * int field        = decimal digits, '-' sign for negatives, no leading zeros
 * absent optional  = the empty string (no present value of such a field is empty)
 * list field       = enc(count) followed by enc(item) for each item
 * }}}
 * Length-prefixing makes the encoding injective, so no input character needs escaping. The tag
 * names the ID kind and its formula version, so IDs of different kinds never collide.
 *
 * Ordering rule wherever IDs are sorted or a pair is canonicalized: unsigned lexicographic order of
 * the UTF-8 bytes ([[scholarchain.core.json.Utf8Order]]). For ASCII IDs this equals
 * `String.compareTo`.
 */
object StableIds {

  // ---- Hashing ----------------------------------------------------------------------------------

  def sha256Hex(bytes: Array[Byte]): String = {
    val d = MessageDigest.getInstance("SHA-256").digest(bytes)
    d.map(b => f"${b & 0xff}%02x").mkString
  }

  def encodeFields(tag: String, fields: Seq[String]): Array[Byte] = {
    val out = new java.io.ByteArrayOutputStream()
    (tag +: fields).foreach { f =>
      val b = f.getBytes(UTF_8)
      out.write(s"${b.length}:".getBytes(UTF_8))
      out.write(b)
    }
    out.toByteArray
  }

  def hashFields(tag: String, fields: String*): String = sha256Hex(encodeFields(tag, fields))

  private def list(items: Seq[String]): Seq[String] = items.size.toString +: items

  /** `sha256:` + hex SHA-256 of the exact UTF-8 bytes of `text` (no normalization). */
  def textHash(text: String): String = "sha256:" + sha256Hex(text.getBytes(UTF_8))

  /** Content hash of a graph path: `sha256:` + H("scholarchain/graph-path/v1", list(nodeIds)). */
  def pathHash(nodeIds: Seq[String]): String =
    "sha256:" + hashFields("scholarchain/graph-path/v1", list(nodeIds)*)

  object Tags {
    val Researcher = "scholarchain/researcher/v1"
    val Mention = "scholarchain/author-mention/v1"
    val CoauthorEdge = "scholarchain/coauthor-edge/v1"
    val GraphEdge = "scholarchain/graph-edge/v1"

    /**
     * Windowed graph edges (COAUTHORED_WITH): a domain of its own, never equal to a v1 ID.
     *
     * Deliberate breaking change within schemaVersion 1, made before anything was persisted or
     * loaded: COAUTHORED_WITH `ge:` IDs used to be computed with the v1 tag and no window. Any
     * earlier output holding such IDs must be regenerated. The human approved the change in session
     * ("all recommended").
     */
    val GraphEdgeWindowed = "scholarchain/graph-edge-windowed/v1"
    val Chunk = "scholarchain/chunk/v1"
    val Profile = "scholarchain/profile/v1"
    val Evidence = "scholarchain/evidence/v1"
    val Bundle = "scholarchain/evidence-bundle/v1"
    val Claim = "scholarchain/claim/v1"
    val Decision = "scholarchain/match-decision/v1"
    val Candidate = "scholarchain/match-candidate/v1"
    val Block = "scholarchain/blocking-block/v1"
    val ReviewItem = "scholarchain/review-item/v1"
    val AdjudicationInput = "scholarchain/adjudication-input/v1"
    val AdjudicationCache = "scholarchain/adjudication-cache/v1"
    val Snapshot = "scholarchain/dataset-snapshot/v1"
    val RunManifest = "scholarchain/run-manifest/v1"
    val Assignment = "scholarchain/cluster-assignment/v1"
    val Component = "scholarchain/component/v1"
    val Community = "scholarchain/community/v1"
    val Path = "scholarchain/coauthor-path/v1"
    val SparkRun = "scholarchain/spark-run/v1"
    val IdempotencyKey = "scholarchain/idempotency-key/v1"
  }

  /**
   * Shape of a raw `Idempotency-Key` value as a client sends it: 8 to 128 characters of ASCII
   * letters, digits, '.', '_', ':' and '-' (a UUID fits). The raw value is untrusted data; it is
   * only ever an input of [[idempotencyKeyHash]], never stored, logged or echoed.
   */
  val RawIdempotencyKey = "[A-Za-z0-9._:-]{8,128}".r

  /** Longest caller scope accepted by [[idempotencyKeyHash]]. */
  val MaxCallerScopeChars = 256

  /**
   * `idk:` + H("scholarchain/idempotency-key/v1", operation, callerScope, rawKey).
   *
   * @param operation
   *   the wire name of the idempotent operation, for example `SUBMIT_QUERY`, so one key used on two
   *   operations names two records
   * @param callerScope
   *   a stable, NON-SECRET name of the authenticated caller (for example the principal label the
   *   authentication layer assigns); never a token or credential. It scopes keys per caller, so two
   *   callers that choose the same key never see each other's result.
   * @param rawKey
   *   the client's key ([[RawIdempotencyKey]]); hashed, never kept
   */
  def idempotencyKeyHash(
      operation: String,
      callerScope: String,
      rawKey: String
  ): Either[String, String] =
    if (operation == null || !"[A-Z][A-Z0-9_]*".r.matches(operation))
      Left("operation must be an UPPER_SNAKE_CASE wire name")
    else if (
      callerScope == null || callerScope.trim.isEmpty ||
      callerScope.length > MaxCallerScopeChars || callerScope.exists(_.isControl)
    )
      Left(
        s"caller scope must be non-blank, at most $MaxCallerScopeChars characters, without " +
          "control characters"
      )
    else if (rawKey == null || !RawIdempotencyKey.matches(rawKey))
      // The raw key is never echoed back, not even in an error message.
      Left("the idempotency key must be 8 to 128 characters of [A-Za-z0-9._:-]")
    else Right("idk:" + hashFields(Tags.IdempotencyKey, operation, callerScope, rawKey))

  // ---- Shapes -----------------------------------------------------------------------------------

  private val Hex64 = "[0-9a-f]{64}"
  private val Uuid4 = "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"

  /** Printable ASCII except '/' (0x21-0x2E and 0x30-0x7E). */
  private val SegChar = "[!-.0-~]"
  val DblpKey = s"[A-Za-z0-9]$SegChar*(/$SegChar+)+".r
  val NormalizedDoi = "10\\.[0-9]+(\\.[0-9]+)*/[!-~]+".r
  val ArxivNew = "[0-9]{4}\\.[0-9]{4,5}".r
  val ArxivOld = "[a-z]+(-[a-z]+)*(\\.[A-Z]{2})?/[0-9]{7}".r
  val OrcidShape = "[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9X]".r
  val IssnShape = "[0-9]{4}-[0-9]{3}[0-9X]".r
  val RorShape = "0[0-9a-hjkmnp-tv-z]{6}[0-9]{2}".r
  val TopicSlug = "[a-z0-9]+(-[a-z0-9]+)*".r
  private val OpenAlexWork = "openalex:W[1-9][0-9]*".r
  private val OpenAlexSource = "openalex:S[1-9][0-9]*".r
  private val OpenAlexInstitution = "openalex:I[1-9][0-9]*".r
  private val OpenAlexTopic = "openalex:[TC][1-9][0-9]*".r
  private val Scr = s"scr:v1:$Hex64".r
  private def hashed(prefix: String) = s"$prefix:$Hex64".r
  private val ContentHashShape = s"sha256:$Hex64".r
  private val WindowShape = "(yearly-[0-9]{4}|range-[0-9]{4}-[0-9]{4})".r
  private val RunShape = s"run-$Uuid4".r
  private val QueryShape = s"qry-$Uuid4".r
  private val JobShape = s"job-$Uuid4".r

  private def after(s: String, prefix: String): Option[String] =
    if (s.startsWith(prefix)) Some(s.substring(prefix.length)) else None

  def isWorkId(s: String): Boolean =
    after(s, "dblp:").exists(DblpKey.matches) ||
      after(s, "doi:").exists(d => NormalizedDoi.matches(d) && d == d.toLowerCase(Locale.ROOT)) ||
      after(s, "arxiv:").exists(a => ArxivNew.matches(a) || ArxivOld.matches(a)) ||
      OpenAlexWork.matches(s)

  def isResearcherId(s: String): Boolean =
    after(s, "orcid:").exists(isValidOrcid) || Scr.matches(s)

  def isVenueId(s: String): Boolean =
    after(s, "dblpvenue:").exists(DblpKey.matches) || OpenAlexSource.matches(s) ||
      after(s, "issn:").exists(isValidIssn)

  def isInstitutionId(s: String): Boolean =
    after(s, "ror:").exists(RorShape.matches) || OpenAlexInstitution.matches(s)

  def isTopicId(s: String): Boolean =
    OpenAlexTopic.matches(s) || after(s, "topic:").exists(TopicSlug.matches)

  def isValid(kind: IdKind, s: String): Boolean = kind match {
    case IdKind.Work => isWorkId(s)
    case IdKind.Researcher => isResearcherId(s)
    case IdKind.Mention => hashed("mnt").matches(s)
    case IdKind.Venue => isVenueId(s)
    case IdKind.Institution => isInstitutionId(s)
    case IdKind.Topic => isTopicId(s)
    case IdKind.CoauthorEdge => hashed("cae").matches(s)
    case IdKind.GraphEdge => hashed("ge").matches(s)
    case IdKind.Evidence => hashed("ev").matches(s)
    case IdKind.Chunk => hashed("chk").matches(s)
    case IdKind.Profile => hashed("prf").matches(s)
    case IdKind.Bundle => hashed("evb").matches(s)
    case IdKind.Claim => hashed("clm").matches(s)
    case IdKind.Decision => hashed("md").matches(s)
    case IdKind.Candidate => hashed("mc").matches(s)
    case IdKind.Block => hashed("blk").matches(s)
    case IdKind.ReviewItem => hashed("ri").matches(s)
    case IdKind.Snapshot => hashed("snap").matches(s)
    case IdKind.Assignment => hashed("asg").matches(s)
    case IdKind.Component => hashed("cc").matches(s)
    case IdKind.Community => hashed("cm").matches(s)
    case IdKind.Path => hashed("pth").matches(s)
    case IdKind.Window => WindowShape.matches(s)
    case IdKind.Run => RunShape.matches(s)
    case IdKind.Query => QueryShape.matches(s)
    case IdKind.ContentHash => ContentHashShape.matches(s)
    case IdKind.Job => JobShape.matches(s)
    case IdKind.IdempotencyKey => hashed("idk").matches(s)
  }

  /** The node class an ID belongs to, from its shape. Graph node IDs are entity IDs. */
  def nodeTypeOf(id: String): Option[NodeType] =
    if (id == null) None
    else if (isResearcherId(id)) Some(NodeType.Researcher)
    else if (isValid(IdKind.Mention, id)) Some(NodeType.AuthorMention)
    else if (isWorkId(id)) Some(NodeType.Work)
    else if (isVenueId(id)) Some(NodeType.Venue)
    else if (isInstitutionId(id)) Some(NodeType.Institution)
    else if (isTopicId(id)) Some(NodeType.Topic)
    else if (isValid(IdKind.Chunk, id)) Some(NodeType.TextChunk)
    else if (isValid(IdKind.Snapshot, id)) Some(NodeType.DatasetSnapshot)
    else None

  // ---- Checksums --------------------------------------------------------------------------------

  /** ISO 7064 MOD 11-2 check character over the first 15 digits of an ORCID iD. */
  def orcidCheckChar(base15: String): Char = {
    val total = base15.foldLeft(0)((t, c) => (t + (c - '0')) * 2)
    val result = (12 - total % 11) % 11
    if (result == 10) 'X' else ('0' + result).toChar
  }

  /** True for `dddd-dddd-dddd-dddC` with a correct MOD 11-2 check character. */
  def isValidOrcid(s: String): Boolean =
    OrcidShape.matches(s) && {
      val digits = s.filter(_ != '-')
      orcidCheckChar(digits.take(15)) == digits.last
    }

  /** True for `dddd-dddC` with a correct ISSN MOD 11 check character. */
  def isValidIssn(s: String): Boolean =
    IssnShape.matches(s) && {
      val d = s.filter(_ != '-')
      val sum = d.take(7).zipWithIndex.map((c, i) => (c - '0') * (8 - i)).sum
      val r = (11 - sum % 11) % 11
      val expected = if (r == 10) 'X' else ('0' + r).toChar
      expected == d.last
    }

  // ---- Work IDs ---------------------------------------------------------------------------------

  /** Lowercases a DOI and strips `https://doi.org/`, `http://dx.doi.org/`, `doi:` prefixes. */
  def normalizeDoi(raw: String): Either[String, String] = {
    val t = Option(raw).map(_.trim).getOrElse("")
    val lower = t.toLowerCase(Locale.ROOT)
    val prefixes =
      Seq(
        "https://doi.org/",
        "http://doi.org/",
        "https://dx.doi.org/",
        "http://dx.doi.org/",
        "doi:"
      )
    val stripped =
      prefixes.find(lower.startsWith).map(p => lower.substring(p.length)).getOrElse(lower)
    if (NormalizedDoi.matches(stripped)) Right(stripped) else Left(s"malformed DOI: '$raw'")
  }

  /** `dblp:<key>` for a DBLP record key such as `conf/osdi/DeanG04`. */
  def dblpWorkId(key: String): Either[String, String] =
    if (key != null && DblpKey.matches(key)) Right(s"dblp:$key")
    else Left(s"malformed DBLP key: '$key'")

  /** `doi:<normalized lowercase DOI>`. */
  def doiWorkId(doi: String): Either[String, String] = normalizeDoi(doi).map(d => s"doi:$d")

  /** `openalex:W<digits>`; accepts `W123` or `https://openalex.org/W123`. */
  def openAlexWorkId(raw: String): Either[String, String] = {
    val local = Option(raw).map(_.trim.stripPrefix("https://openalex.org/")).getOrElse("")
    val id = s"openalex:$local"
    if (OpenAlexWork.matches(id)) Right(id) else Left(s"malformed OpenAlex work ID: '$raw'")
  }

  /** `arxiv:<id>` without version suffix; accepts `arXiv:2101.00001v2`. */
  def arxivWorkId(raw: String): Either[String, String] = {
    val t = Option(raw).map(_.trim).getOrElse("")
    val noPrefix = if (t.toLowerCase(Locale.ROOT).startsWith("arxiv:")) t.substring(6) else t
    val noVersion = noPrefix.replaceFirst("v[0-9]+$", "")
    if (ArxivNew.matches(noVersion) || ArxivOld.matches(noVersion)) Right(s"arxiv:$noVersion")
    else Left(s"malformed arXiv ID: '$raw'")
  }

  /**
   * Work ID precedence: DBLP key > DOI > OpenAlex work ID > arXiv ID. The first present identifier
   * decides; a present but malformed identifier is an error, never skipped. DBLP is first because
   * it is the curated backbone: a DBLP work's ID never changes when a DOI is added later. Non-DBLP
   * records are linked to DBLP works by WORK_TO_WORK match decisions, not by ID equality.
   */
  def workId(
      dblpKey: Option[String],
      doi: Option[String],
      openAlexId: Option[String],
      arxivId: Option[String]
  ): Either[String, String] =
    dblpKey
      .map(dblpWorkId)
      .orElse(doi.map(doiWorkId))
      .orElse(openAlexId.map(openAlexWorkId))
      .orElse(arxivId.map(arxivWorkId))
      .getOrElse(Left("no authoritative work identifier present"))

  // ---- Researcher IDs ---------------------------------------------------------------------------

  /** `orcid:<dddd-dddd-dddd-dddC>`; accepts `https://orcid.org/...`; checks MOD 11-2. */
  def orcidResearcherId(raw: String): Either[String, String] = {
    val t = Option(raw).map(_.trim).getOrElse("")
    val local = Seq("https://orcid.org/", "http://orcid.org/", "orcid.org/", "orcid:")
      .find(t.startsWith)
      .map(p => t.substring(p.length))
      .getOrElse(t)
      .toUpperCase(Locale.ROOT)
    if (isValidOrcid(local)) Right(s"orcid:$local") else Left(s"invalid ORCID iD: '$raw'")
  }

  /**
   * `scr:v1:` + H("scholarchain/researcher/v1", identityPolicyVersion, clusterKey). The cluster key
   * and its derivation belong to the entity-resolution policy; core only fixes the ID shape.
   */
  def scholarChainResearcherId(
      identityPolicyVersion: String,
      clusterKey: String
  ): Either[String, String] =
    if (identityPolicyVersion == null || identityPolicyVersion.trim.isEmpty)
      Left("identity policy version is blank")
    else if (clusterKey == null || clusterKey.trim.isEmpty) Left("cluster key is blank")
    else Right("scr:v1:" + hashFields(Tags.Researcher, identityPolicyVersion, clusterKey))

  /**
   * A validated ORCID iD wins; otherwise the versioned ScholarChain identity ID. "Validated" means
   * entity resolution accepted the ORCID for this identity; a malformed ORCID is an error.
   */
  def researcherId(
      validatedOrcid: Option[String],
      identityPolicyVersion: String,
      clusterKey: String
  ): Either[String, String] =
    validatedOrcid match {
      case Some(o) => orcidResearcherId(o)
      case None => scholarChainResearcherId(identityPolicyVersion, clusterKey)
    }

  // ---- Derived IDs ------------------------------------------------------------------------------

  /** `mnt:` + H("scholarchain/author-mention/v1", workId, position). Position is 1-based. */
  def mentionId(workId: String, position: Int): Either[String, String] =
    if (!isWorkId(workId)) Left(s"malformed work ID: '$workId'")
    else if (position < 1) Left(s"author position must be >= 1, got $position")
    else Right("mnt:" + hashFields(Tags.Mention, workId, position.toString))

  /**
   * `cae:` + H("scholarchain/coauthor-edge/v1", a, b, windowStartYear, windowEndYear,
   * policyVersion), where (a, b) is the canonical pair.
   */
  def coauthorEdgeId(
      pair: CanonicalPair,
      windowStartYear: Int,
      windowEndYear: Int,
      policyVersion: String
  ): Either[String, String] =
    if (windowStartYear > windowEndYear)
      Left(s"window start $windowStartYear is after end $windowEndYear")
    else if (policyVersion == null || policyVersion.trim.isEmpty) Left("policy version is blank")
    else
      Right(
        "cae:" + hashFields(
          Tags.CoauthorEdge,
          pair.a,
          pair.b,
          windowStartYear.toString,
          windowEndYear.toString,
          policyVersion
        )
      )

  /**
   * `ge:` + H(tag, edgeType.wire, from, to, policyVersion, [windowStartYear, windowEndYear,]
   * list(sortedDistinct(supportingRecordIds))). For undirected edge types (from, to) are put in
   * canonical order first, so both directions yield one ID.
   *
   * Edge types that are [[EdgeType.windowed]] (COAUTHORED_WITH) are one edge PER WINDOW: their ID
   * takes the tag `scholarchain/graph-edge-windowed/v1` and includes the window's start and end
   * year, so the same pair in a yearly snapshot and in a range has two IDs. All other types take
   * the tag `scholarchain/graph-edge/v1` and no window. `window` must be given exactly for windowed
   * types. Before this change COAUTHORED_WITH IDs were computed with the v1 tag and no window; such
   * an ID is never equal to a windowed one (different domain tag) and fails GraphEdge validation.
   */
  def graphEdgeId(
      edgeType: EdgeType,
      fromId: String,
      toId: String,
      policyVersion: String,
      supportingRecordIds: Seq[String],
      window: Option[(Int, Int)] = None
  ): Either[String, String] = {
    if (edgeType == null) Left("edge type is missing")
    else if (edgeType.windowed != window.isDefined)
      Left(
        if (edgeType.windowed) s"${edgeType.wire} needs a window (start and end year)"
        else s"${edgeType.wire} is not windowed but a window was given"
      )
    else if (window.exists((s, e) => s > e || s < 1 || e < 1))
      Left(s"invalid window ${window.get._1}-${window.get._2}")
    else if (fromId == null || fromId.isEmpty || toId == null || toId.isEmpty)
      Left("blank endpoint")
    else if (fromId == toId) Left(s"self-loop on '$fromId'")
    else if (policyVersion == null || policyVersion.trim.isEmpty) Left("policy version is blank")
    else if (
      supportingRecordIds == null || supportingRecordIds.isEmpty ||
      supportingRecordIds.exists(s => s == null || s.trim.isEmpty)
    )
      Left("supporting record IDs must be non-empty and non-blank")
    else {
      val support = supportingRecordIds.distinct.sorted(using Utf8Order.ordering)
      val (f, t) =
        if (edgeType.undirected && Utf8Order.compare(fromId, toId) > 0) (toId, fromId)
        else (fromId, toId)
      Right(
        "ge:" + hashFields(
          if (window.isDefined) Tags.GraphEdgeWindowed else Tags.GraphEdge,
          (Seq(edgeType.wire, f, t, policyVersion) ++
            window.toSeq.flatMap((s, e) => Seq(s.toString, e.toString)) ++ list(support))*
        )
      )
    }
  }

  /**
   * `chk:` or `prf:` + H(tag, entityId, sourceVersion, documentType, ordinal-or-empty, textHash).
   * Tags: "scholarchain/chunk/v1" and "scholarchain/profile/v1".
   */
  def documentId(
      kind: DocumentKind,
      entityId: String,
      sourceVersion: String,
      documentType: String,
      ordinal: Option[Int],
      textHash: String
  ): Either[String, String] = {
    val tag = kind match {
      case DocumentKind.Chunk => Tags.Chunk
      case DocumentKind.Profile => Tags.Profile
    }
    hashedDoc(tag, kind.prefix, entityId, sourceVersion, documentType, ordinal, textHash)
  }

  def chunkId(
      entityId: String,
      sourceVersion: String,
      documentType: String,
      ordinal: Option[Int],
      textHash: String
  ): Either[String, String] =
    documentId(DocumentKind.Chunk, entityId, sourceVersion, documentType, ordinal, textHash)

  def profileId(
      entityId: String,
      sourceVersion: String,
      documentType: String,
      ordinal: Option[Int],
      textHash: String
  ): Either[String, String] =
    documentId(DocumentKind.Profile, entityId, sourceVersion, documentType, ordinal, textHash)

  /**
   * `ev:` + H("scholarchain/evidence/v1", anchorId, sourceVersion, evidenceType.wire,
   * ordinal-or-empty, contentHash). anchorId is the ID of the cited thing (chunk, edge, researcher,
   * decision, or first path node); contentHash is `textHash` of the text or `pathHash` of the path.
   */
  def evidenceId(
      evidenceType: EvidenceType,
      anchorId: String,
      sourceVersion: String,
      ordinal: Option[Int],
      contentHash: String
  ): Either[String, String] =
    hashedDoc(Tags.Evidence, "ev", anchorId, sourceVersion, evidenceType.wire, ordinal, contentHash)

  private def hashedDoc(
      tag: String,
      prefix: String,
      entityId: String,
      sourceVersion: String,
      documentType: String,
      ordinal: Option[Int],
      textHash: String
  ): Either[String, String] =
    if (entityId == null || entityId.trim.isEmpty) Left("entity ID is blank")
    else if (sourceVersion == null || sourceVersion.trim.isEmpty) Left("source version is blank")
    else if (documentType == null || documentType.trim.isEmpty) Left("document type is blank")
    else if (ordinal.exists(_ < 0)) Left(s"ordinal must be >= 0, got ${ordinal.getOrElse(0)}")
    else if (!isValid(IdKind.ContentHash, textHash)) Left(s"malformed content hash: '$textHash'")
    else
      Right(
        s"$prefix:" + hashFields(
          tag,
          entityId,
          sourceVersion,
          documentType,
          ordinal.fold("")(_.toString),
          textHash
        )
      )

  /**
   * `evb:` + H("scholarchain/evidence-bundle/v1", queryId, fusionPolicyVersion, list(evidenceIds)).
   */
  def bundleId(
      queryId: String,
      fusionPolicyVersion: String,
      evidenceIds: Seq[String]
  ): Either[String, String] =
    if (!isValid(IdKind.Query, queryId)) Left(s"malformed query ID: '$queryId'")
    else if (fusionPolicyVersion == null || fusionPolicyVersion.trim.isEmpty)
      Left("fusion policy version is blank")
    else
      Right(
        "evb:" + hashFields(Tags.Bundle, (Seq(queryId, fusionPolicyVersion) ++ list(evidenceIds))*)
      )

  /**
   * `clm:` + H("scholarchain/claim/v1", queryId, ordinal). Ordinal is 0-based within the answer.
   */
  def claimId(queryId: String, ordinal: Int): Either[String, String] =
    if (!isValid(IdKind.Query, queryId)) Left(s"malformed query ID: '$queryId'")
    else if (ordinal < 0) Left(s"claim ordinal must be >= 0, got $ordinal")
    else Right("clm:" + hashFields(Tags.Claim, queryId, ordinal.toString))

  /**
   * `md:` + H("scholarchain/match-decision/v1", linkKind.wire, sourceRecordId, targetId-or-empty,
   * policyVersion, runId). The decision timestamp is not an input, so a decision's ID is a pure
   * function of what was decided, under which policy, in which run.
   */
  def decisionId(
      linkKind: LinkKind,
      sourceRecordId: String,
      targetId: Option[String],
      policyVersion: String,
      runId: String
  ): Either[String, String] =
    if (sourceRecordId == null || sourceRecordId.trim.isEmpty) Left("source record ID is blank")
    else if (targetId.exists(t => t == null || t.trim.isEmpty)) Left("target ID is blank")
    else if (policyVersion == null || policyVersion.trim.isEmpty) Left("policy version is blank")
    else if (!isValid(IdKind.Run, runId)) Left(s"malformed run ID: '$runId'")
    else
      Right(
        "md:" + hashFields(
          Tags.Decision,
          linkKind.wire,
          sourceRecordId,
          targetId.getOrElse(""),
          policyVersion,
          runId
        )
      )

  /**
   * `mc:` + H("scholarchain/match-candidate/v1", linkKind.wire, sourceRecordId, targetId). No run
   * or policy input: the same pair is the same candidate in every run.
   */
  def candidateId(
      linkKind: LinkKind,
      sourceRecordId: String,
      targetId: String
  ): Either[String, String] =
    if (sourceRecordId == null || sourceRecordId.trim.isEmpty) Left("source record ID is blank")
    else if (targetId == null || targetId.trim.isEmpty) Left("target ID is blank")
    else Right("mc:" + hashFields(Tags.Candidate, linkKind.wire, sourceRecordId, targetId))

  /** `blk:` + H("scholarchain/blocking-block/v1", linkKind.wire, keyKind, keyValue). */
  def blockId(linkKind: LinkKind, keyKindWire: String, keyValue: String): Either[String, String] =
    if (keyKindWire == null || keyKindWire.trim.isEmpty) Left("key kind is blank")
    else if (keyValue == null || keyValue.trim.isEmpty) Left("key value is blank")
    else Right("blk:" + hashFields(Tags.Block, linkKind.wire, keyKindWire, keyValue))

  /** `ri:` + H("scholarchain/review-item/v1", candidateId). */
  def reviewItemId(candidateId: String): Either[String, String] =
    if (!isValid(IdKind.Candidate, candidateId)) Left(s"malformed candidate ID: '$candidateId'")
    else Right("ri:" + hashFields(Tags.ReviewItem, candidateId))

  /** `snap:` + H("scholarchain/dataset-snapshot/v1", datasetId, datasetVersion). */
  def snapshotId(datasetId: String, datasetVersion: String): Either[String, String] =
    if (datasetId == null || datasetId.trim.isEmpty) Left("dataset ID is blank")
    else if (datasetVersion == null || datasetVersion.trim.isEmpty) Left("dataset version is blank")
    else Right("snap:" + hashFields(Tags.Snapshot, datasetId, datasetVersion))

  // ---- Phase 6 (Spark analytics) IDs --------------------------------------------------------------

  /**
   * `asg:` + H("scholarchain/cluster-assignment/v1", identityPolicyVersion, mentionId,
   * researcherId). The stable reference of "this mention belongs to this canonical researcher under
   * this identity policy". Defined for EVERY mention, including singletons and cluster anchors,
   * which have no MatchDecision. It names no decision and no run: the same assignment has the same
   * ID in every run of the same policy.
   */
  def clusterAssignmentId(
      identityPolicyVersion: String,
      mentionId: String,
      researcherId: String
  ): Either[String, String] =
    if (identityPolicyVersion == null || identityPolicyVersion.trim.isEmpty)
      Left("identity policy version is blank")
    else if (!isValid(IdKind.Mention, mentionId)) Left(s"malformed mention ID: '$mentionId'")
    else if (!isResearcherId(researcherId)) Left(s"malformed researcher ID: '$researcherId'")
    else Right("asg:" + hashFields(Tags.Assignment, identityPolicyVersion, mentionId, researcherId))

  /**
   * Time window ID: `yearly-<YYYY>` for a YEARLY_SNAPSHOT, `range-<YYYY>-<YYYY>` for a FIXED_RANGE.
   * Only characters that are safe in a path segment; the window is explicit in every output path.
   */
  def windowId(kind: WindowKind, startYear: Int, endYear: Int): Either[String, String] =
    if (kind == null) Left("window kind is missing")
    else if (startYear < 1000 || startYear > 9999 || endYear < 1000 || endYear > 9999)
      Left(s"window years must have four digits, got $startYear-$endYear")
    else if (startYear > endYear) Left(s"window start $startYear is after end $endYear")
    else
      kind match {
        case WindowKind.YearlySnapshot =>
          if (startYear == endYear) Right(s"yearly-$startYear")
          else Left(s"a yearly snapshot has one year, got $startYear-$endYear")
        case WindowKind.FixedRange => Right(s"range-$startYear-$endYear")
      }

  /** Inverse of [[windowId]]: kind, start year and end year of a well-formed window ID. */
  def parseWindowId(s: String): Option[(WindowKind, Int, Int)] =
    if (s == null || !WindowShape.matches(s)) None
    else if (s.startsWith("yearly-")) {
      val y = s.stripPrefix("yearly-").toInt
      Some((WindowKind.YearlySnapshot, y, y))
    } else {
      val Array(a, b) = s.stripPrefix("range-").split('-')
      Some((WindowKind.FixedRange, a.toInt, b.toInt))
    }

  /**
   * `cc:` + H("scholarchain/component/v1", windowId, graphPolicyVersion, smallestMemberId). The
   * component is named by its smallest member (unsigned UTF-8 order), so the ID is independent of
   * Spark's internal component labels.
   */
  def componentId(
      windowId: String,
      graphPolicyVersion: String,
      smallestMemberId: String
  ): Either[String, String] =
    scopedId("cc", Tags.Component, windowId, graphPolicyVersion, smallestMemberId, Seq.empty)

  /**
   * `cm:` + H("scholarchain/community/v1", windowId, graphPolicyVersion, algorithm,
   * algorithmVersion, seed-or-empty, smallestMemberId). The method, version and seed are inputs
   * because two methods (or seeds) can produce different communities with the same smallest member.
   */
  def communityId(
      windowId: String,
      graphPolicyVersion: String,
      algorithm: String,
      algorithmVersion: String,
      seed: Option[Long],
      smallestMemberId: String
  ): Either[String, String] =
    if (algorithm == null || algorithm.trim.isEmpty) Left("algorithm is blank")
    else if (algorithmVersion == null || algorithmVersion.trim.isEmpty)
      Left("algorithm version is blank")
    else
      scopedId(
        "cm",
        Tags.Community,
        windowId,
        graphPolicyVersion,
        smallestMemberId,
        Seq(algorithm, algorithmVersion, seed.fold("")(_.toString))
      )

  private def scopedId(
      prefix: String,
      tag: String,
      windowId: String,
      graphPolicyVersion: String,
      smallestMemberId: String,
      extra: Seq[String]
  ): Either[String, String] =
    if (!isValid(IdKind.Window, windowId)) Left(s"malformed window ID: '$windowId'")
    else if (graphPolicyVersion == null || graphPolicyVersion.trim.isEmpty)
      Left("graph policy version is blank")
    else if (!isResearcherId(smallestMemberId))
      Left(s"malformed researcher ID: '$smallestMemberId'")
    else if (extra.exists(_ == null)) Left("null id component")
    else {
      val fields = Seq(windowId, graphPolicyVersion) ++ extra ++ Seq(smallestMemberId)
      Right(s"$prefix:" + hashFields(tag, fields*))
    }

  /**
   * `pth:` + H("scholarchain/coauthor-path/v1", windowId, graphPolicyVersion, a, b, maxHops), where
   * (a, b) is the canonical researcher pair. One bounded path record per pair, window and bound.
   */
  def pathId(
      windowId: String,
      graphPolicyVersion: String,
      pair: CanonicalPair,
      maxHops: Int
  ): Either[String, String] =
    if (!isValid(IdKind.Window, windowId)) Left(s"malformed window ID: '$windowId'")
    else if (graphPolicyVersion == null || graphPolicyVersion.trim.isEmpty)
      Left("graph policy version is blank")
    else if (maxHops < 1) Left(s"maxHops must be >= 1, got $maxHops")
    else
      Right(
        "pth:" + hashFields(
          Tags.Path,
          windowId,
          graphPolicyVersion,
          pair.a,
          pair.b,
          maxHops.toString
        )
      )

  /** Unwraps a result whose inputs the caller has already validated. */
  def unsafe(r: Either[String, String]): String =
    r.fold(e => throw new IllegalArgumentException(e), identity)
}

/**
 * An undirected researcher pair in canonical order: `a < b` by unsigned UTF-8 byte order, both
 * valid researcher IDs, and `a != b` (self-pairs are rejected). The constructor is private; use
 * [[CanonicalPair.of]] (any order) or [[CanonicalPair.ordered]] (order must already be canonical).
 */
final case class CanonicalPair private (a: String, b: String)

object CanonicalPair {

  /** Orders `x` and `y` canonically. Swapping the arguments yields the same pair. */
  def of(x: String, y: String): Either[String, CanonicalPair] =
    check(x, y).map { _ =>
      if (Utf8Order.compare(x, y) < 0) new CanonicalPair(x, y) else new CanonicalPair(y, x)
    }

  /** Accepts only a pair already in canonical order (a < b). */
  def ordered(a: String, b: String): Either[String, CanonicalPair] =
    check(a, b).flatMap { _ =>
      if (Utf8Order.compare(a, b) < 0) Right(new CanonicalPair(a, b))
      else Left(s"pair is not in canonical order: '$a' must sort before '$b'")
    }

  private def check(x: String, y: String): Either[String, Unit] =
    if (!StableIds.isResearcherId(x)) Left(s"malformed researcher ID: '$x'")
    else if (!StableIds.isResearcherId(y)) Left(s"malformed researcher ID: '$y'")
    else if (x == y) Left(s"self-pair is not a coauthor pair: '$x'")
    else Right(())
}

/**
 * Run, query and job IDs: `run-`, `qry-` or `job-` + a random (version 4) UUID in lowercase hex. A
 * job ID is random rather than derived from the query, so that a job record never reveals more than
 * its own identity; the query a job runs is a field of the record. A version 4 UUID has 122 random
 * bits from `java.util.UUID.randomUUID` (a SecureRandom) and no time component, unlike versions 1
 * and 7. Uniqueness comes from randomness; comparability of two runs comes from the run manifest's
 * reproducibility key, which excludes the run ID. That key compares the values it was given (see
 * [[scholarchain.core.model.RunManifest]]); it is not a promise of equal code or equal output.
 */
object RunIds {
  def newRunId(): String =
    runIdFrom(UUID.randomUUID()).fold(e => throw new IllegalStateException(e), identity)

  def newQueryId(): String =
    queryIdFrom(UUID.randomUUID()).fold(e => throw new IllegalStateException(e), identity)

  /** `job-` + a random version 4 UUID: the id of one [[scholarchain.core.model.QueryJob]]. */
  def newJobId(): String =
    jobIdFrom(UUID.randomUUID()).fold(e => throw new IllegalStateException(e), identity)

  def runIdFrom(u: UUID): Either[String, String] = fromUuid("run-", u)
  def queryIdFrom(u: UUID): Either[String, String] = fromUuid("qry-", u)
  def jobIdFrom(u: UUID): Either[String, String] = fromUuid("job-", u)

  private def fromUuid(prefix: String, u: UUID): Either[String, String] =
    if (u == null) Left("UUID is null")
    else if (u.version != 4 || u.variant != 2)
      Left(s"only random (version 4, IETF variant) UUIDs are allowed, got version ${u.version}")
    else Right(prefix + u.toString.toLowerCase(Locale.ROOT))
}
