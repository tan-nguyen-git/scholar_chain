package scholarchain.spark

import org.apache.spark.sql.Row
import org.apache.spark.sql.types.*

import scholarchain.core.json.Json
import scholarchain.core.model.*
import upickle.default.writeJs

/**
 * Spark schemas of the core records that Phase 6 reads and writes, and the bridge between a core
 * record and a Spark `Row`.
 *
 * Operational notes:
 *   - Every column name is the core wire field name, so a Parquet row converts back to the record
 *     with [[JsonRows.toJson]] and the core codec (`Json.decode`). The sampled provenance audit of
 *     [[AnalyticsRun]] does exactly that.
 *   - Every field is nullable in Spark. The core validators, not the Spark schema, decide validity.
 *     Option fields are written as null when absent, like the core wire format.
 *   - Nothing here collects data. The conversions run inside `mapPartitions` on the executors.
 *   - Spark 4.1 derives encoders by Scala 2 reflection, which Scala 3 does not offer. The jobs
 *     therefore use `Row` plus an explicit `StructType`, never case-class encoders or UDFs.
 */
object Schemas {
  private def f(name: String, t: DataType): StructField = StructField(name, t, nullable = true)
  private val S: DataType = StringType
  private val I: DataType = IntegerType
  private val L: DataType = LongType
  private val D: DataType = DoubleType
  private val B: DataType = BooleanType
  private def arr(t: DataType): DataType = ArrayType(t)
  private val strMap: DataType = MapType(StringType, StringType)

  val sourceRef: StructType = StructType(
    Seq(f("source", S), f("datasetId", S), f("datasetVersion", S), f("recordId", S))
  )

  val provenance: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("sources", arr(sourceRef)),
      f("pipelineRunId", S),
      f("transformationId", S),
      f("transformationVersion", S),
      f("codeVersion", S)
    )
  )

  val authorMention: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("mentionId", S),
      f("workId", S),
      f("position", I),
      f("rawName", S),
      f("normalizedName", S),
      f("orcid", S),
      f("sourceAuthorId", S),
      f("affiliationIds", arr(S)),
      f("provenance", provenance)
    )
  )

  val work: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("workId", S),
      f("source", S),
      f("sourceRecordId", S),
      f("title", S),
      f("normalizedTitle", S),
      f("year", I),
      f("venueId", S),
      f("doi", S),
      f("arxivId", S),
      f("authors", arr(authorMention)),
      f("abstractTextRef", S),
      f("provenance", provenance)
    )
  )

  val team: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("workId", S),
      f("year", I),
      f("researcherIds", arr(S)),
      f("teamSize", I),
      f("mentionCount", I),
      f("identityPolicyVersion", S),
      f("provenance", provenance)
    )
  )

  val pairCandidate: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("researcherA", S),
      f("researcherB", S),
      f("positionA", I),
      f("positionB", I),
      f("workId", S),
      f("year", I),
      f("teamSize", I),
      f("identityPolicyVersion", S),
      f("provenance", provenance)
    )
  )

  val topic: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("topicId", S),
      f("name", S),
      f("taxonomy", S),
      f("taxonomyVersion", S),
      f("parentTopicId", S),
      f("provenance", provenance)
    )
  )

  val institution: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("institutionId", S),
      f("name", S),
      f("countryCode", S),
      f("rorId", S),
      f("externalIds", strMap),
      f("provenance", provenance)
    )
  )

  val clusterAssignment: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("assignmentId", S),
      f("mentionId", S),
      f("researcherId", S),
      f("clusterSize", L),
      f("decisionId", S),
      f("confidence", D),
      f("identityPolicyVersion", S),
      f("provenance", provenance)
    )
  )

  val canonicalResearcher: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("researcherId", S),
      f("displayName", S),
      f("nameVariants", arr(S)),
      f("orcid", S),
      f("externalIds", strMap),
      f("identityPolicyVersion", S),
      f("resolutionConfidence", D),
      f("mentionCount", L),
      f("provenance", provenance)
    )
  )

  val authorship: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("workId", S),
      f("mentionId", S),
      f("researcherId", S),
      f("position", I),
      f("year", I),
      f("institutionIds", arr(S)),
      f("matchDecisionId", S),
      f("matchConfidence", D),
      f("identityPolicyVersion", S),
      f("provenance", provenance)
    )
  )

  val coauthorEdge: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("edgeId", S),
      f("researcherA", S),
      f("researcherB", S),
      f("windowStartYear", I),
      f("windowEndYear", I),
      f("policyVersion", S),
      f("jointPublicationCount", L),
      f("firstCollaborationYear", I),
      f("lastCollaborationYear", I),
      f("representativeWorkIds", arr(S)),
      f("supportingWorksRef", S),
      f("provenance", provenance)
    )
  )

  val researcherMetrics: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("researcherId", S),
      f("windowStartYear", I),
      f("windowEndYear", I),
      f("graphPolicyVersion", S),
      f("publicationCount", L),
      f("distinctCoauthorCount", L),
      f("totalCoauthorOccurrences", L),
      f("averageCoauthorsPerPaper", D),
      f("maximumCoauthorsOnOnePaper", L),
      f("maximumTeamWorkIds", arr(S)),
      f("weightedDegree", D),
      f("componentId", S),
      f("communityId", S),
      f("bridge", StructType(Seq(f("algorithm", S), f("algorithmVersion", S), f("value", D)))),
      f("coreness", I),
      f("provenance", provenance)
    )
  )

  val connectedComponent: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("componentId", S),
      f("windowId", S),
      f("windowStartYear", I),
      f("windowEndYear", I),
      f("identityPolicyVersion", S),
      f("graphPolicyVersion", S),
      f("size", L),
      f("smallestMemberId", S),
      f("edgeCount", L),
      f("isLargest", B),
      f("provenance", provenance)
    )
  )

  val componentSummary: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("windowId", S),
      f("windowStartYear", I),
      f("windowEndYear", I),
      f("identityPolicyVersion", S),
      f("graphPolicyVersion", S),
      f("researcherCount", L),
      f("componentCount", L),
      f("largestComponentId", S),
      f("largestComponentSize", L),
      f("largestComponentFraction", D),
      f("singletonCount", L),
      f("provenance", provenance)
    )
  )

  val algorithmSpec: StructType = StructType(
    Seq(
      f("algorithm", S),
      f("algorithmVersion", S),
      f("parameters", strMap),
      f("seed", L),
      f("deterministic", B),
      f("approximation", S),
      f("limitations", arr(S))
    )
  )

  val kCoreSummary: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("windowId", S),
      f("windowStartYear", I),
      f("windowEndYear", I),
      f("identityPolicyVersion", S),
      f("graphPolicyVersion", S),
      f("maxCoreness", I),
      f("coreSizes", MapType(StringType, LongType)),
      f("researcherCount", L),
      f("algorithm", algorithmSpec),
      f("provenance", provenance)
    )
  )

  private val windowFields: Seq[StructField] =
    Seq(f("windowId", S), f("windowStartYear", I), f("windowEndYear", I))
  private val policyFields: Seq[StructField] =
    Seq(f("identityPolicyVersion", S), f("graphPolicyVersion", S))

  val communityMembership: StructType = StructType(
    Seq(f("schemaVersion", I), f("researcherId", S), f("communityId", S)) ++ windowFields ++
      policyFields ++ Seq(f("algorithm", S), f("algorithmVersion", S), f("provenance", provenance))
  )

  val communitySummary: StructType = StructType(
    Seq(f("schemaVersion", I), f("communityId", S)) ++ windowFields ++ policyFields ++
      Seq(
        f("size", L),
        f("smallestMemberId", S),
        f("internalEdgeCount", L),
        f("internalWeight", L),
        f("crossCommunityEdgeCount", L),
        f("crossCommunityWeight", L),
        f("algorithm", algorithmSpec),
        f("provenance", provenance)
      )
  )

  val crossCommunityEdge: StructType = StructType(
    Seq(f("schemaVersion", I), f("communityA", S), f("communityB", S)) ++ windowFields ++
      policyFields ++
      Seq(
        f("coauthorEdgeCount", L),
        f("totalJointPublications", L),
        f("boundaryResearchersA", L),
        f("boundaryResearchersB", L),
        f("representativeCoauthorEdgeIds", arr(S)),
        f("supportingEdgesRef", S),
        f("provenance", provenance)
      )
  )

  val bridgeMeasure: StructType = StructType(
    Seq(f("schemaVersion", I), f("researcherId", S), f("communityId", S)) ++ windowFields ++
      policyFields ++
      Seq(
        f("degree", L),
        f("crossCommunityDegree", L),
        f("distinctCommunitiesConnected", L),
        f("participationCoefficient", D),
        f("approximateBetweenness", D),
        f("algorithm", algorithmSpec),
        f("provenance", provenance)
      )
  )

  val pathHop: StructType = StructType(
    Seq(
      f("fromId", S),
      f("toId", S),
      f("coauthorEdgeId", S),
      f("jointPublicationCount", L),
      f("workIds", arr(S))
    )
  )

  val pathEvidence: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("pathId", S),
      f("researcherA", S),
      f("researcherB", S)
    ) ++ windowFields ++ policyFields ++
      Seq(
        f("status", S),
        f("maxHops", I),
        f("hopCount", I),
        f("nodeIds", arr(S)),
        f("hops", arr(pathHop)),
        f("pathHash", S),
        f("algorithm", algorithmSpec),
        f("provenance", provenance)
      )
  )

  val pathLengthEstimate: StructType = StructType(
    Seq(f("schemaVersion", I), f("componentId", S)) ++ windowFields ++ policyFields ++
      Seq(
        f("componentSize", L),
        f("sampledSources", L),
        f("sampledPairs", L),
        f("averagePathLength", D),
        f("effectiveDiameter", D),
        f("percentile", D),
        f("maxObservedDistance", I),
        f("algorithm", algorithmSpec),
        f("provenance", provenance)
      )
  )

  val timeWindow: StructType = StructType(
    Seq(f("kind", S), f("startYear", I), f("endYear", I), f("label", S), f("inclusionRule", S))
  )

  val semanticSummary: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("summaryId", S),
      f("kind", S),
      f("subjectId", S),
      f("window", timeWindow),
      f("identityPolicyVersion", S),
      f("graphPolicyVersion", S),
      f("text", S),
      f("textHash", S),
      f("facts", strMap),
      f("sourceRecordIds", arr(S)),
      f("generatorVersion", S),
      f("provenance", provenance)
    )
  )

  val graphNode: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("nodeId", S),
      f("nodeType", S),
      f("label", S),
      f("properties", strMap),
      f("provenance", provenance)
    )
  )

  val graphEdge: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("edgeId", S),
      f("edgeType", S),
      f("fromId", S),
      f("toId", S),
      f("policyVersion", S),
      f("supportingRecordIds", arr(S)),
      f("properties", strMap),
      f("provenance", provenance)
    )
  )

  val windowDelta: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("researcherId", S),
      f("previousWindowId", S),
      f("previousWindowStartYear", I),
      f("previousWindowEndYear", I),
      f("nextWindowId", S),
      f("nextWindowStartYear", I),
      f("nextWindowEndYear", I)
    ) ++ policyFields ++ Seq(
      f("presence", S),
      f("distinctCoauthorsDelta", L),
      f("averageCoauthorsPerPaperDelta", D),
      f("maxCoauthorsPerPaperDelta", L),
      f("participationCoefficientDelta", D),
      f("crossCommunityDegreeDelta", L),
      f("componentSizePrevious", L),
      f("componentSizeNext", L),
      f("componentOverlap", D),
      f("communityOverlap", D),
      f("inclusionRule", S),
      f("limitations", arr(S)),
      f("provenance", provenance)
    )
  )

  val windowPairSummary: StructType = StructType(
    Seq(
      f("schemaVersion", I),
      f("previousWindowId", S),
      f("previousWindowStartYear", I),
      f("previousWindowEndYear", I),
      f("nextWindowId", S),
      f("nextWindowStartYear", I),
      f("nextWindowEndYear", I)
    ) ++ policyFields ++ Seq(
      f("bothCount", L),
      f("prevOnlyCount", L),
      f("nextOnlyCount", L),
      f("meanDistinctCoauthorsDelta", D),
      f("meanAverageCoauthorsPerPaperDelta", D),
      f("meanMaxCoauthorsPerPaperDelta", D),
      f("meanParticipationCoefficientDelta", D),
      f("meanCrossCommunityDegreeDelta", D),
      f("meanComponentOverlap", D),
      f("meanCommunityOverlap", D),
      f("inclusionRule", S),
      f("limitations", arr(S)),
      f("provenance", provenance)
    )
  )

  /** `schema` plus the internal, never-written `_err` and `_w` columns. */
  def withInternal(schema: StructType): StructType =
    StructType(
      schema.fields ++ Seq(f(JsonRows.ErrCol, StringType), f(JsonRows.WindowCol, StringType))
    )
}

/**
 * A core record family that Spark can decode from one JSONL line into a Spark `Row`. Implemented by
 * case objects so that the decoding closure ships to executors without capturing a (non
 * serializable) uPickle codec: each `decode` resolves its codec statically.
 */
trait RecordKind extends Serializable {
  def name: String
  def schema: StructType

  /** Decodes and validates one line with the core codec, returning the record as JSON. */
  def decode(line: String): Either[String, ujson.Value]
}

object RecordKind {
  case object Work extends RecordKind {
    val name = "WorkRecord"
    def schema: StructType = Schemas.work
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[WorkRecord](line).left.map(_.message).map(a => writeJs(a))
  }
  case object Mention extends RecordKind {
    val name = "AuthorMention"
    def schema: StructType = Schemas.authorMention
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[AuthorMention](line).left.map(_.message).map(a => writeJs(a))
  }
  case object Team extends RecordKind {
    val name = "PublicationTeam"
    def schema: StructType = Schemas.team
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[PublicationTeam](line).left.map(_.message).map(a => writeJs(a))
  }
  case object Pair extends RecordKind {
    val name = "CoauthorPairCandidate"
    def schema: StructType = Schemas.pairCandidate
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[CoauthorPairCandidate](line).left.map(_.message).map(a => writeJs(a))
  }
  case object TopicK extends RecordKind {
    val name = "Topic"
    def schema: StructType = Schemas.topic
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[Topic](line).left.map(_.message).map(a => writeJs(a))
  }
  case object InstitutionK extends RecordKind {
    val name = "Institution"
    def schema: StructType = Schemas.institution
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[Institution](line).left.map(_.message).map(a => writeJs(a))
  }
  case object Assignment extends RecordKind {
    val name = "ClusterAssignment"
    def schema: StructType = Schemas.clusterAssignment
    def decode(line: String): Either[String, ujson.Value] =
      Json.decode[ClusterAssignment](line).left.map(_.message).map(a => writeJs(a))
  }
}

/** Conversion between uPickle JSON values and Spark rows, driven by an explicit schema. */
object JsonRows {
  val ErrCol = "_err"
  val WindowCol = "_w"

  /** The JSON object `json` as a row of `schema`. Missing keys and JSON null become null. */
  def toRow(schema: StructType, json: ujson.Value): Row =
    convert(schema, json).asInstanceOf[Row]

  private def convert(dt: DataType, v: ujson.Value): Any =
    if (v == null || v == ujson.Null) null
    else
      dt match {
        case StringType => v.str
        case IntegerType =>
          v match {
            case ujson.Num(d) => d.toInt
            case ujson.Str(s) => s.toInt
            case other => other.num.toInt
          }
        case LongType =>
          v match {
            case ujson.Num(d) => d.toLong
            case ujson.Str(s) => s.toLong
            case other => other.num.toLong
          }
        case DoubleType => v.num
        case BooleanType => v.bool
        case ArrayType(et, _) => v.arr.toSeq.map(x => convert(et, x))
        case MapType(_, vt, _) => v.obj.toMap.map { case (k, x) => k -> convert(vt, x) }
        case st: StructType =>
          val obj = v.obj
          Row.fromSeq(st.fields.toSeq.map { fld =>
            obj.get(fld.name).map(x => convert(fld.dataType, x)).orNull
          })
        case other => throw new IllegalArgumentException(s"unsupported Spark type $other")
      }

  /** The row as a JSON value (the inverse of [[toRow]]). Internal `_`-prefixed columns are kept. */
  def toJson(schema: StructType, row: Row): ujson.Value = toJsonValue(schema, row)

  private def toJsonValue(dt: DataType, x: Any): ujson.Value =
    if (x == null) ujson.Null
    else
      dt match {
        case StringType => ujson.Str(x.toString)
        case IntegerType => ujson.Num(x.asInstanceOf[Number].intValue().toDouble)
        case LongType => ujson.Num(x.asInstanceOf[Number].longValue().toDouble)
        case DoubleType => ujson.Num(x.asInstanceOf[Number].doubleValue())
        case BooleanType => ujson.Bool(x.asInstanceOf[Boolean])
        case ArrayType(et, _) =>
          ujson.Arr.from(x.asInstanceOf[scala.collection.Seq[Any]].map(e => toJsonValue(et, e)))
        case MapType(_, vt, _) =>
          ujson.Obj.from(x.asInstanceOf[scala.collection.Map[String, Any]].toSeq.map {
            case (k, e) => k -> toJsonValue(vt, e)
          })
        case st: StructType =>
          val row = x.asInstanceOf[Row]
          ujson.Obj.from(st.fields.toSeq.zipWithIndex.map { case (fld, i) =>
            fld.name -> toJsonValue(fld.dataType, row.get(i))
          })
        case other => throw new IllegalArgumentException(s"unsupported Spark type $other")
      }
}
