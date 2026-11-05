package scholarchain.entityresolution

/*
 * LEGACY (Phase 3 draft, reviewed in Phase 5). Superseded by the Phase 5 pipeline in the
 * `normalize`, `features`, `matching`, `review`, `eval` and `io` packages: versioned policy as data
 * (`match-policy-researcher-v1.json`), exact rules reusing core `ExactIdentifiers`, scored features,
 * clustering and core `MatchDecision` output, reading the Phase 4 job outputs. This file is kept
 * only because `tests/integration/BoundedDoiEnrichmentIntegrationSpec` still depends on it; it reads
 * the legacy `{"type","record"}` line format that only the retained legacy `DblpMapReduce` writes.
 * Do not extend it. Remove it with that test once the test is migrated (route: test-engineer).
 */

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.time.Instant
import scala.jdk.CollectionConverters.*

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import upickle.default.{read, write}
import ujson.*

/** Counts and output location from one deterministic, bounded local linkage run. */
final case class LinkageRunSummary(
    workCount: Int,
    mentionCount: Int,
    outcomeCounts: Map[String, Int],
    identityMethodCounts: Map[String, Int],
    authorshipCount: Int,
    publicationTeamCount: Int,
    orcidWorkDoiCorroboratedCount: Int,
    orcidWorkDoiCorroborationMissingCount: Int,
    outputFile: String
)

/**
 * Local adapter for Hadoop's TextOutputFormat JSONL envelope and the checked-in linked sample set.
 * The PublicationTeam JSONL schema is `{"type":"publication-team","record":<core record>}`.
 */
object BoundedLinkageRunner:
  private val OpenAlexVersion = "2026-10-14"
  private val CrossrefVersion = "api-2026-11-04"
  private val OrcidVersion = "api-2026-11-04"

  private final case class Samples(
      openAlexWorks: Map[String, Value],
      crossrefWorks: Map[String, Value],
      orcidRecords: Map[String, Value],
      orcidWorkDois: Map[String, Set[String]]
  )

  private final case class LinkageEnvelope(
      result: AuthorLinkResult,
      evidenceSources: Vector[SourceRef],
      profileNames: Vector[String],
      orcidWorkDoiCorroborated: Boolean,
      candidateEvidence: Vector[PersonEvidence]
  )

  /**
   * Read bounded Hadoop output, resolve each mention, and write JSONL decisions and accepted
   * records.
   */
  def run(
      hadoopOutput: Path,
      sampleRoot: Path,
      outputFile: Path,
      decisionTimestamp: String,
      maxWorks: Int = 1000
  ): LinkageRunSummary =
    require(maxWorks > 0, "maxWorks must be positive")
    require(
      decisionTimestamp != null && decisionTimestamp.endsWith("Z") &&
        scala.util.Try(Instant.parse(decisionTimestamp)).isSuccess,
      "decisionTimestamp must be an ISO-8601 UTC instant"
    )
    val samples = loadSamples(sampleRoot)
    val lines = jsonLines(hadoopOutput)
    val works = scala.collection.mutable.LinkedHashMap.empty[String, WorkRecord]
    val mentions = scala.collection.mutable.LinkedHashMap.empty[String, AuthorMention]
    val selectedWorkIds = scala.collection.mutable.LinkedHashSet.empty[String]
    lines.foreach { line =>
      val tab = line.indexOf('\t')
      val jsonText = if tab >= 0 then line.substring(tab + 1) else line
      val envelope = ujson.read(jsonText)
      val kind = envelope("type").str
      kind match
        case "work" =>
          val recordJson = envelope("record").toString
          val work = read[WorkRecord](recordJson)
          if selectedWorkIds.contains(work.workId) || selectedWorkIds.size < maxWorks then
            selectedWorkIds += work.workId
            val _ = works.getOrElseUpdate(work.workId, work)
        case "author-mention" =>
          val recordJson = envelope("record").toString
          val mention = read[AuthorMention](recordJson)
          if selectedWorkIds.contains(mention.workId) || selectedWorkIds.size < maxWorks then
            selectedWorkIds += mention.workId
            val _ = mentions.getOrElseUpdate(mention.mentionId, mention)
        case _ => () // Explicit rejection records are not linkage inputs.
    }

    val workRows = works.values.toVector
    val acceptedRows = Vector.newBuilder[AuthorshipRecord]
    val teamRows = Vector.newBuilder[PublicationTeam]
    val emitted = Vector.newBuilder[String]
    val outcomes = scala.collection.mutable.Map.empty[String, Int].withDefaultValue(0)
    val methods = scala.collection.mutable.Map.empty[String, Int].withDefaultValue(0)
    var orcidWorkDoiCorroborated = 0
    var orcidWorkDoiCorroborationMissing = 0

    workRows.foreach { work =>
      val workMentions = mentions.values.filter(_.workId == work.workId).toVector.sortBy(_.position)
      val resolved = workMentions.map { mention =>
        val linkage = resolveMention(work, mention, samples)
        outcomes(linkage.result.status.toString) += 1
        if linkage.result.status == LinkStatus.Accepted then
          methods(linkage.result.identityMethod) += 1
        if linkage.orcidWorkDoiCorroborated then orcidWorkDoiCorroborated += 1
        else if mention.orcid.isDefined then orcidWorkDoiCorroborationMissing += 1
        emitted += Obj(
          "type" -> Str("linkage-result"),
          "record" -> resultJson(work, mention, linkage)
        ).toString
        linkage.result.status match
          case LinkStatus.Accepted =>
            val authorship = makeAuthorship(work, mention, linkage)
            acceptedRows += authorship
            val decision = makeDecision(work, mention, linkage, decisionTimestamp)
            emitted += Obj(
              "type" -> Str("match-decision"),
              "record" -> ujson.read(write(decision))
            ).toString
            emitted += Obj(
              "type" -> Str("authorship"),
              "record" -> ujson.read(write(authorship))
            ).toString
          case _ => ()
        (mention, linkage)
      }

      val accepted = resolved.filter(_._2.result.status == LinkStatus.Accepted)
      emitted += Obj(
        "type" -> Str("publication-team-coverage"),
        "record" -> Obj(
          "workId" -> Str(work.workId),
          "inputMentionCount" -> Num(resolved.size),
          "acceptedMentionCount" -> Num(accepted.size),
          "unresolvedMentionCount" -> Num(resolved.size - accepted.size),
          "resolvedEmpty" -> Bool(resolved.isEmpty),
          "isPartial" -> Bool(accepted.size < resolved.size)
        )
      ).toString
      if work.year.isDefined && resolved.nonEmpty && accepted.size == resolved.size then
        val authors = accepted.map(_._1)
        val researchers = accepted.map(r => r._2.result.targetResearcherId.get).distinct
        val sources = teamSources(work, accepted.map(_._2))
        val runId = work.provenance.pipelineRunId
        val provenance = Provenance
          .create(
            sources,
            runId,
            "entity-resolution.build-publication-team",
            DoiAuthorLinkage.PolicyVersion,
            work.provenance.codeVersion
          )
          .fold(e => throw new IllegalArgumentException(e.toString), identity)
        val team = PublicationTeam(
          PublicationTeam.family.current,
          work.workId,
          work.year.get,
          researchers,
          researchers.size,
          authors.size,
          DoiAuthorLinkage.PolicyVersion,
          provenance
        )
        val valid = Validation
          .validate(team)
          .fold(e => throw new IllegalArgumentException(e.toString), identity)
        teamRows += valid
        emitted += Obj(
          "type" -> Str("publication-team"),
          "record" -> ujson.read(write(valid))
        ).toString
    }

    Files.createDirectories(outputFile.toAbsolutePath.getParent)
    Files.write(outputFile, emitted.result().asJava, UTF_8)
    LinkageRunSummary(
      workRows.size,
      mentions.values.count(m => works.contains(m.workId)),
      outcomes.toMap,
      methods.toMap,
      acceptedRows.result().size,
      teamRows.result().size,
      orcidWorkDoiCorroborated,
      orcidWorkDoiCorroborationMissing,
      outputFile.toString
    )

  private def resolveMention(
      work: WorkRecord,
      mention: AuthorMention,
      samples: Samples
  ): LinkageEnvelope =
    val doi = work.doi.map(DoiAuthorLinkage.normalizeDoi).getOrElse("")
    val oa = samples.openAlexWorks.getOrElse(doi, Null)
    val cr = samples.crossrefWorks.getOrElse(doi, Null)
    val doiConfirmed = oa != Null || cr != Null
    val oaCandidates = openAlexCandidates(oa, doi)
    val crCandidates = crossrefCandidates(cr, doi)
    val profile = mention.orcid.flatMap(samples.orcidRecords.get)
    val profileNames = profile.map(orcidNames).getOrElse(Vector.empty)
    val selectedProfileName = profileNames
      .find(DoiAuthorLinkage.compatibleName(mention.rawName, _))
      .orElse(profileNames.headOption)
    val profileCandidate = for
      id <- mention.orcid.filter(StableIds.isValidOrcid)
      name <- selectedProfileName
      if doiConfirmed
    yield PersonEvidence(
      s"orcid:$id",
      name,
      Some(id),
      samples.orcidWorkDois.getOrElse(id, Set.empty),
      identityOnly = true
    )
    val candidates =
      mergeCrossSourceEvidence(oaCandidates ++ crCandidates) ++ profileCandidate.toVector
    val initial = DoiAuthorLinkage.resolve(
      WorkAuthorEvidence(doi, mention.mentionId, mention.rawName, mention.orcid, mention.position),
      doiConfirmed,
      candidates
    )
    val finalResult = initial.status match
      case LinkStatus.Accepted
          if initial.identityMethod == "ORCID" && profileNames.nonEmpty && !profileNames.exists(
            DoiAuthorLinkage.compatibleName(mention.rawName, _)
          ) =>
        initial.copy(
          status = LinkStatus.Conflict,
          reason = "orcid_profile_name_conflicts_with_dblp"
        )
      case _ => initial
    val sources = Vector.newBuilder[SourceRef]
    if work.provenance.sources.nonEmpty then sources ++= work.provenance.sources
    if oa != Null then sources += SourceRef(SourceType.OpenAlex, "openalex", OpenAlexVersion, doi)
    if cr != Null then sources += SourceRef(SourceType.Crossref, "crossref", CrossrefVersion, doi)
    mention.orcid
      .filter(samples.orcidRecords.contains)
      .foreach(id => sources += SourceRef(SourceType.Orcid, "orcid", OrcidVersion, id))
    val profileOrcidWorkDois = mention.orcid.flatMap(samples.orcidWorkDois.get).getOrElse(Set.empty)
    LinkageEnvelope(
      finalResult,
      sources.result().distinct.sorted(using SourceRef.ordering),
      profileNames,
      profileOrcidWorkDois.contains(doi),
      candidates
    )

  private def makeAuthorship(
      work: WorkRecord,
      mention: AuthorMention,
      linkage: LinkageEnvelope
  ): AuthorshipRecord =
    val targetId = linkage.result.targetResearcherId.get
    val decisionId = StableIds.unsafe(
      StableIds.decisionId(
        LinkKind.MentionToResearcher,
        mention.mentionId,
        Some(targetId),
        DoiAuthorLinkage.PolicyVersion,
        work.provenance.pipelineRunId
      )
    )
    val provenance = provenanceFor(work, linkage, "entity-resolution.link-doi-author")
    val record = AuthorshipRecord(
      AuthorshipRecord.family.current,
      work.workId,
      mention.mentionId,
      targetId,
      mention.position,
      work.year,
      mention.affiliationIds,
      decisionId,
      if linkage.result.identityMethod == "ORCID" then 0.99 else 0.95,
      DoiAuthorLinkage.PolicyVersion,
      provenance
    )
    Validation.validate(record).fold(e => throw new IllegalArgumentException(e.toString), identity)

  private def makeDecision(
      work: WorkRecord,
      mention: AuthorMention,
      linkage: LinkageEnvelope,
      decisionTimestamp: String
  ): MatchDecision =
    val targetId = linkage.result.targetResearcherId.get
    val provenance = provenanceFor(work, linkage, "entity-resolution.link-doi-author")
    val rules =
      if linkage.result.identityMethod == "ORCID" then
        Vector("DOI_CONFIRMED", "ORCID_EQUAL", "NAME_COMPATIBLE") ++
          Option
            .when(linkage.evidenceSources.exists(_.source == SourceType.Orcid))(
              "ORCID_PROFILE_NAME_CORROBORATED"
            )
            .toVector
      else Vector("DOI_CONFIRMED", "OPENALEX_AUTHOR_ID", "NAME_COMPATIBLE", "AUTHOR_POSITION_MATCH")
    val confidence = if linkage.result.identityMethod == "ORCID" then 0.99 else 0.95
    val reasonCode =
      if linkage.result.identityMethod == "ORCID" then "DOI_ORCID_NAME_AGREE"
      else "DOI_OPENALEX_NAME_POSITION_AGREE"
    MatchDecision
      .create(
        LinkKind.MentionToResearcher,
        mention.mentionId,
        Some(targetId),
        Vector.empty,
        MatchMethod.ExactIdentifier,
        if linkage.result.identityMethod == "ORCID" then
          Map("doi_confirmed" -> 1.0, "orcid_equal" -> 1.0, "name_compatible" -> 1.0)
        else
          Map(
            "doi_confirmed" -> 1.0,
            "openalex_author_id" -> 1.0,
            "name_compatible" -> 1.0,
            "position_match" -> 1.0
          )
        ,
        rules,
        None,
        None,
        confidence,
        MatchOutcome.Accepted,
        Vector(reasonCode),
        decisionTimestamp,
        work.provenance.pipelineRunId,
        DoiAuthorLinkage.PolicyVersion,
        provenance
      )
      .fold(e => throw new IllegalArgumentException(e.toString), identity)

  private def provenanceFor(
      work: WorkRecord,
      linkage: LinkageEnvelope,
      transform: String
  ): Provenance =
    Provenance
      .create(
        linkage.evidenceSources,
        work.provenance.pipelineRunId,
        transform,
        DoiAuthorLinkage.PolicyVersion,
        work.provenance.codeVersion
      )
      .fold(e => throw new IllegalArgumentException(e.toString), identity)

  private def teamSources(work: WorkRecord, links: Vector[LinkageEnvelope]): Vector[SourceRef] =
    (work.provenance.sources ++ links.flatMap(_.evidenceSources)).distinct
      .sorted(using SourceRef.ordering)

  private def loadSamples(root: Path): Samples =
    // The sample directory also contains author-search snapshots (top-level arrays).
    // Linkage consumes DOI work responses only, so ignore those snapshots explicitly.
    val oa = allJson(root.resolve("openalex"))
      .collect { case value: Obj => value }
      .flatMap { value =>
        val doi = DoiAuthorLinkage.normalizeDoi(stringField(value.obj.get("doi")).getOrElse(""))
        Option.when(doi.nonEmpty)(doi -> value)
      }
      .toMap
    val cr = allJson(root.resolve("crossref")).flatMap { value =>
      val msg = fields(value.obj.get("message"))
      val doi = DoiAuthorLinkage.normalizeDoi(stringField(msg.get("DOI")).getOrElse(""))
      Option.when(doi.nonEmpty)(doi -> value)
    }.toMap
    val orcid = allJson(root.resolve("orcid")).flatMap { value =>
      val id = stringField(fields(value.obj.get("orcid-identifier")).get("path")).getOrElse("")
      Option.when(id.nonEmpty)(id -> value)
    }.toMap
    val orcidDois = orcid.map { case (id, value) => id -> extractOrcidWorkDois(value) }
    Samples(oa, cr, orcid, orcidDois)

  private def jsonLines(input: Path): Iterator[String] =
    val files =
      if Files.isDirectory(input) then
        val stream = Files.list(input)
        try
          stream
            .iterator()
            .asScala
            .filter(_.getFileName.toString.startsWith("part-"))
            .toVector
            .sortBy(_.toString)
        finally stream.close()
      else Vector(input)
    files.iterator
      .flatMap(path => Files.readAllLines(path, UTF_8).asScala.iterator)
      .filter(_.trim.nonEmpty)

  private def allJson(dir: Path): Vector[Value] =
    if !Files.isDirectory(dir) then Vector.empty
    else
      val stream = Files.list(dir)
      try
        stream
          .iterator()
          .asScala
          .filter(p => p.getFileName.toString.endsWith(".json"))
          .toVector
          .sortBy(_.getFileName.toString)
          .map(p => ujson.read(Files.readString(p, UTF_8)))
      finally stream.close()

  private def openAlexCandidates(work: Value, doi: String): Vector[PersonEvidence] =
    val authorships = fields(Some(work))
      .get("authorships")
      .collect { case Arr(values) => values.toVector }
      .getOrElse(Vector.empty)
    authorships.zipWithIndex.map { case (auth, i) =>
      val authFields = fields(Some(auth))
      val author = fields(authFields.get("author"))
      val name = stringField(authFields.get("raw_author_name"))
        .filter(_.nonEmpty)
        .orElse(stringField(author.get("display_name")))
        .getOrElse("")
      val observedOrcid = author
        .get("observed_orcids")
        .collect { case Arr(values) =>
          values.collectFirst { case Str(value) if value.nonEmpty => normalizeOrcid(value) }
        }
        .flatten
      val orcid = stringField(author.get("orcid"))
        .filter(_.nonEmpty)
        .map(normalizeOrcid)
        .orElse(observedOrcid)
      val id = stringField(author.get("id")).getOrElse(s"openalex-author-position:$i")
      PersonEvidence(id, name, orcid, Set(doi), Some(i + 1))
    }

  private def crossrefCandidates(work: Value, doi: String): Vector[PersonEvidence] =
    val authors = fields(fields(Some(work)).get("message"))
      .get("author")
      .collect { case Arr(values) => values.toVector }
      .getOrElse(Vector.empty)
    authors.zipWithIndex.map { case (author, i) =>
      val af = fields(Some(author))
      val givenName = stringField(af.get("given")).getOrElse("")
      val family = stringField(af.get("family")).getOrElse("")
      val orcid = stringField(af.get("ORCID")).filter(_.nonEmpty).map(normalizeOrcid)
      PersonEvidence(s"crossref:$doi:$i", s"$givenName $family".trim, orcid, Set(doi), Some(i + 1))
    }

  private def mergeCrossSourceEvidence(candidates: Vector[PersonEvidence]): Vector[PersonEvidence] =
    val validGroups = candidates.filter(_.orcid.exists(StableIds.isValidOrcid)).groupBy(_.orcid.get)
    val noOrcid = candidates
      .filter(c => c.orcid.isEmpty || !c.orcid.exists(StableIds.isValidOrcid))
      .groupBy(c => (c.sourceRecordId, c.rawName))
      .values
      .map(_.head)
      .toVector
    val merged = validGroups.toVector.flatMap { case (_, group) =>
      val openAlexCount = group.count(_.sourceRecordId.startsWith("https://openalex.org/"))
      val namesCompatible = group.indices.forall(i =>
        group.indices.forall(j =>
          DoiAuthorLinkage.compatibleName(group(i).rawName, group(j).rawName)
        )
      )
      if openAlexCount <= 1 && group.size > 1 && namesCompatible then
        val exemplar = group.maxBy(_.rawName.length)
        Vector(
          exemplar.copy(
            sourceRecordId = group.map(_.sourceRecordId).distinct.sorted.mkString("+"),
            workDois = group.flatMap(_.workDois).toSet
          )
        )
      else group
    }
    (noOrcid ++ merged).sortBy(_.sourceRecordId)

  private def extractOrcidWorkDois(value: Value): Set[String] =
    def walk(node: Value): Vector[String] = node match
      case obj: Obj =>
        val own =
          if stringField(obj.obj.get("external-id-type")).exists(_.equalsIgnoreCase("doi")) then
            stringField(obj.obj.get("external-id-value")).toVector
          else Vector.empty
        own ++ obj.obj.values.toVector.flatMap(walk)
      case arr: Arr => arr.arr.toVector.flatMap(walk)
      case _ => Vector.empty
    walk(value).map(DoiAuthorLinkage.normalizeDoi).filter(_.nonEmpty).toSet

  private def resultJson(
      work: WorkRecord,
      mention: AuthorMention,
      linkage: LinkageEnvelope
  ): Value =
    Obj(
      "workId" -> Str(work.workId),
      "mentionId" -> Str(mention.mentionId),
      "position" -> Num(mention.position),
      "dblpAuthorName" -> Str(mention.rawName),
      "status" -> Str(linkage.result.status.toString),
      "targetOrcid" -> linkage.result.targetOrcid.map(Str(_)).getOrElse(Null),
      "targetResearcherId" -> linkage.result.targetResearcherId.map(Str(_)).getOrElse(Null),
      "identityMethod" -> Str(linkage.result.identityMethod),
      "candidateRecordIds" -> Arr.from(linkage.result.candidateRecordIds.map(Str(_))),
      "matchedWorkDoi" -> Str(linkage.result.matchedWorkDoi),
      "reason" -> Str(linkage.result.reason),
      "policyVersion" -> Str(DoiAuthorLinkage.PolicyVersion),
      "evidenceMethod" -> Str(linkage.result.identityMethod),
      "evidenceSources" -> Arr.from(linkage.evidenceSources.map { s =>
        Obj(
          "source" -> Str(s.source.wire),
          "datasetId" -> Str(s.datasetId),
          "datasetVersion" -> Str(s.datasetVersion),
          "recordId" -> Str(s.recordId)
        )
      }),
      "orcidWorkDoiCorroborated" -> Bool(linkage.orcidWorkDoiCorroborated),
      "candidateEvidence" -> Arr.from(linkage.candidateEvidence.map { c =>
        Obj(
          "sourceRecordId" -> Str(c.sourceRecordId),
          "rawName" -> Str(c.rawName),
          "orcid" -> c.orcid.map(Str(_)).getOrElse(Null),
          "workDois" -> Arr.from(c.workDois.toVector.sorted.map(Str(_))),
          "position" -> c.position.map(p => Num(p)).getOrElse(Null),
          "identityOnly" -> Bool(c.identityOnly)
        )
      })
    )

  private def normalizeOrcid(value: String): String =
    value.replaceFirst("^https?://orcid\\.org/", "").trim.toUpperCase(java.util.Locale.ROOT)

  private def stringField(value: Option[Value]): Option[String] = value.collect { case Str(s) => s }

  private def fields(value: Option[Value]): Map[String, Value] =
    value.collect { case obj: Obj => obj.obj.toMap }.getOrElse(Map.empty)

  private def orcidNames(record: Value): Vector[String] =
    val person = fields(Some(record)).get("person")
    val pf = fields(person)
    val main = pf
      .get("name")
      .map { n =>
        val nf = fields(Some(n))
        val givenNames = stringField(fields(nf.get("given-names")).get("value")).getOrElse("")
        val family = stringField(fields(nf.get("family-name")).get("value")).getOrElse("")
        s"$givenNames $family".trim
      }
      .filter(_.nonEmpty)
      .toVector
    val others = fields(pf.get("other-names"))
      .get("other-name")
      .collect { case Arr(values) => values.toVector }
      .getOrElse(Vector.empty)
      .flatMap(value => stringField(fields(Some(value)).get("content")))
    (main ++ others).distinct
