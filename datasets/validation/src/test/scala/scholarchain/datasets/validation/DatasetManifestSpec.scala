package scholarchain.datasets.validation

import java.nio.file.Files
import java.time.LocalDate

import org.scalatest.funsuite.AnyFunSuite

import scholarchain.core.ids.IdKind
import scholarchain.core.model.{SnapshotRef, SourceRef, SourceType}
import scholarchain.core.validation.Validation

import Manifest.*

class DatasetManifestSpec extends AnyFunSuite {

  /** Fields the spec ("Dataset manifest") and the S03 work order require in every entry. */
  val RequiredFields: Vector[String] = Vector(
    "name",
    "purpose",
    "required",
    "source_type",
    "owning_agent",
    "official_source_url",
    "documentation_urls",
    "license.name",
    "license.terms_url",
    "license.evidence_urls",
    "license.read_on",
    "license.summary",
    "snapshot.dataset_version",
    "snapshot.snapshot_date",
    "snapshot.observed_on",
    "retrieval.sample_script",
    "retrieval.sample_command",
    "retrieval.full_snapshot_command",
    "format.format",
    "format.compression",
    "size.expected_bytes",
    "size.expected_source",
    "size.observed_bytes",
    "raw_prefix",
    "sample_raw_prefix",
    "integrity.method",
    "schema_version",
    "subset_rule",
    "incremental_update",
    "linkage_fields",
    "privacy",
    "limitations",
    "validation_commands",
    "sample.dir",
    "sample.dataset_version",
    "sample.retrieved_on",
    "sample.record_count",
    "sample.record_id_field",
    "sample.files",
    "sample.observed_bytes",
    "sample.classification",
    "unresolved"
  )

  val Placeholders: Set[String] = Set("UNVERIFIED", "NOT_YET_OBSERVED")

  val ExpectedSourceTypes: Map[String, SourceType] = Map(
    "dblp" -> SourceType.Dblp,
    "openalex" -> SourceType.OpenAlex,
    "orcid" -> SourceType.Orcid,
    "crossref" -> SourceType.Crossref
  )

  private def isIsoDate(s: String): Boolean = scala.util.Try(LocalDate.parse(s)).isSuccess

  private def nonEmptyValue(v: Any): Boolean = v match {
    case s: String => s.trim.nonEmpty
    case l: Vector[?] => l.nonEmpty && l.forall(nonEmptyValue)
    case m: Map[?, ?] => m.nonEmpty
    case _: java.lang.Boolean => true
    case n: java.lang.Number => n.longValue >= 0
    case _ => false
  }

  test("manifest has schema version 1 and exactly the four selected datasets") {
    assert(root.get("manifest_schema_version").contains(1))
    assert(datasets.keySet == Repo.DatasetIds.toSet)
  }

  test("every dataset entry has every required field, present and non-empty") {
    val missing = for {
      (id, d) <- datasets.toVector
      f <- RequiredFields
      if !get(d, f).exists(nonEmptyValue)
    } yield s"$id.$f"
    assert(missing.isEmpty, s"missing or empty: ${missing.mkString(", ")}")
  }

  test("required is a boolean, DBLP is required, and the owning agent is dataset-engineer") {
    datasets.foreach { (id, d) =>
      assert(get(d, "required").exists(_.isInstanceOf[java.lang.Boolean]), id)
      assert(str(d, "owning_agent") == "dataset-engineer", id)
    }
    assert(get(datasets("dblp"), "required").contains(true))
  }

  test("every URL in the manifest is https and no http URL appears anywhere") {
    val urlLeaves = leaves(root).collect {
      case (path, s: String) if path.matches(""".*(_url|_urls(\[\d+\])?|\.url)$""") => path -> s
    }
    assert(urlLeaves.size >= 40, s"expected many URL fields, found ${urlLeaves.size}")
    val bad = urlLeaves.filterNot((_, s) => s.startsWith("https://"))
    assert(bad.isEmpty, s"non-https URL fields: $bad")
    assert(!text.contains("http://"), "the manifest contains an http:// URL")
  }

  test("every license has a terms URL, https evidence URLs and an ISO read date") {
    datasets.foreach { (id, d) =>
      val terms = str(d, "license.terms_url")
      val evidence = strings(d, "license.evidence_urls")
      assert(terms.startsWith("https://"), id)
      assert(evidence.nonEmpty && evidence.forall(_.startsWith("https://")), id)
      assert(evidence.contains(terms), s"$id: terms_url is not among the evidence URLs")
      assert(isIsoDate(str(d, "license.read_on")), id)
    }

    datasets.filter(_._1 != "crossref").foreach { (id, d) =>
      assert(get(d, "license.identifier").contains("CC0-1.0"), s"$id: formal SPDX identifier")
      assert(get(d, "license.identifier_scheme").contains("SPDX"), s"$id: identifier scheme")
    }

    val crossref = datasets("crossref")
    assert(
      get(crossref, "license.identifier").contains(null),
      "Crossref publishes a metadata rights statement, not a named license identifier"
    )
    assert(str(crossref, "license.rights_basis").contains("not a named license"))

    val orcidTerms = datasets("orcid")
    assert(
      str(orcidTerms, "sample_access_terms.name") == "ORCID Public APIs Terms of Service"
    )
    assert(
      str(orcidTerms, "sample_access_terms.status").contains("not the Public Data File's CC0")
    )
  }

  test("raw prefixes use the ${RAW_BUCKET} placeholder and contain no real bucket name") {
    datasets.foreach { (id, d) =>
      val snapDate = str(d, "snapshot.snapshot_date")
      val datePart = if (snapDate == "NOT_YET_OBSERVED") "YYYY-MM-DD" else snapDate
      assert(isIsoDate(datePart) || datePart == "YYYY-MM-DD", id)
      assert(str(d, "raw_prefix") == s"s3://$${RAW_BUCKET}/$id/snapshot_date=$datePart/", id)
      val retrieved = str(d, "sample.retrieved_on")
      assert(str(d, "sample_raw_prefix") == s"s3://$${RAW_BUCKET}/$id/sample/retrieved=$retrieved/")
    }
    val placeholders = """s3://\$\{([A-Za-z0-9_]+)\}""".r.findAllMatchIn(text).map(_.group(1)).toSet
    assert(placeholders == Set("RAW_BUCKET"))
    assert(
      !text.toLowerCase.contains("s3://scholarchain"),
      "a ScholarChain bucket name is hardcoded"
    )
    val prefixes =
      datasets.values.flatMap(d => Vector("raw_prefix", "sample_raw_prefix").map(str(d, _)))
    assert(prefixes.forall(_.startsWith("s3://${RAW_BUCKET}/")))
  }

  test("each dataset maps to a core SourceType and yields valid SourceRef and SnapshotRef values") {
    val snapshotIds = datasets.toVector.flatMap { (id, d) =>
      val wire = str(d, "source_type")
      val st = SourceType.values.find(_.wire == wire)
      assert(st.contains(ExpectedSourceTypes(id)), s"$id: source_type $wire")
      val versions = Vector(str(d, "snapshot.dataset_version"), str(d, "sample.dataset_version"))
      versions.distinct.map { v =>
        val ref = SnapshotRef(st.get, id, v)
        assert(Validation.validate(ref).isRight, s"$id/$v: ${Validation.validate(ref)}")
        val src = SourceRef(st.get, id, v, "record-under-test")
        assert(Validation.validate(src).isRight, s"$id/$v: ${Validation.validate(src)}")
        assert(IdKind.Snapshot.isValid(ref.snapshotId), ref.snapshotId)
        ref.snapshotId
      }
    }
    // DBLP's sample is cut from the pinned release itself, so its sample and snapshot versions are
    // the same (one snapshot ID). The three API samples have their own version: 7 distinct pairs.
    assert(snapshotIds.size == 7, snapshotIds)
    assert(snapshotIds.distinct.size == snapshotIds.size, "snapshot IDs collide")
    assert(
      str(datasets("dblp"), "sample.dataset_version") ==
        str(datasets("dblp"), "snapshot.dataset_version")
    )
    assert(get(root, "provenance_mapping.source_ref_dataset_id").contains("dataset key"))
  }

  test("a dataset that uses UNVERIFIED or NOT_YET_OBSERVED explains it in unresolved") {
    datasets.foreach { (id, d) =>
      val uses = leaves(d).exists {
        case (_, s: String) => Placeholders.exists(s.contains)
        case _ => false
      }
      val unresolved = strings(d, "unresolved")
      assert(!uses || unresolved.nonEmpty, s"$id uses a placeholder but has no unresolved entry")
      unresolved.foreach(u => assert(u.trim.length > 20, s"$id: unresolved entry too short: $u"))
    }
  }

  test("observed full-snapshot sizes are placeholders, never invented numbers") {
    datasets.foreach { (id, d) =>
      assert(get(d, "size.observed_bytes").contains("NOT_YET_OBSERVED"), id)
      assert(get(d, "integrity.sha256").contains("NOT_YET_OBSERVED"), id)
      get(d, "size.expected_bytes") match {
        case Some(n: java.lang.Number) => assert(n.longValue > 1000000000L, id)
        case Some("UNVERIFIED") => ()
        case other => fail(s"$id: expected_bytes $other")
      }
    }
  }

  test("published MD5 values are 32 hex digits") {
    val md5s = leaves(root).collect {
      case (path, s: String) if path.endsWith("published_md5") => s
    }
    assert(md5s.size == 13, s"expected 1 DBLP + 12 ORCID MD5 values, found ${md5s.size}")
    assert(md5s.forall(_.matches("[0-9a-f]{32}")))
  }

  test("sample scripts and sample directories named in the manifest exist") {
    datasets.foreach { (id, d) =>
      val script = str(d, "retrieval.sample_script")
      assert(script == s"datasets/scripts/fetch-$id-sample.sh")
      assert(Files.isRegularFile(Repo.path(script)), script)
      assert(str(d, "retrieval.sample_command").contains(script))
      assert(strings(d, "validation_commands").contains(s"bash $script --offline-check"), id)
      assert(str(d, "sample.dir") == s"datasets/samples/$id")
      assert(Files.isDirectory(Repo.path(str(d, "sample.dir"))), id)
      assert(str(d, "sample.classification") == "REAL_SOURCE_SAMPLE")
    }
  }

  test("sample counts in the manifest equal the observed sample files") {
    datasets.filter((id, _) => IgnoredOrcid.checkable(Repo.DatasetIds).contains(id)).foreach {
      (id, d) =>
        val sd = SampleDir(id)
        assert(long(d, "sample.files") == sd.checksums.size.toLong, id)
        val bytes = sd.checksums.map((n, _) => Files.size(sd.dir.resolve(n))).sum
        assert(long(d, "sample.observed_bytes") == bytes, id)
    }
    assert(long(datasets("dblp"), "sample.record_count") == Samples.dblpKeys.size.toLong)
    assert(long(datasets("crossref"), "sample.record_count") == 5L)
    assert(long(datasets("orcid"), "sample.record_count") == 5L)
    assert(long(datasets("openalex"), "sample.record_count") == Samples.openAlexRecordCount.toLong)
    IgnoredOrcid.assumePresent()
  }

  test("the manifest linked set equals the script definition and the DBLP sample") {
    assert(strings(root, "linked_sample_set.dois") == LinkedSet.dois)
    assert(strings(root, "linked_sample_set.orcids") == LinkedSet.orcids)
    assert(Samples.dblpLinkedDois == LinkedSet.dois)
    assert(Samples.dblpAssertedOrcids == LinkedSet.orcids)
  }

  test("DBLP snapshot is pinned to a dated release with its published MD5 URL") {
    val d = datasets("dblp")
    val v = str(d, "snapshot.dataset_version")
    assert(isIsoDate(v))
    assert(str(d, "snapshot.url").endsWith(s"/dblp-$v.xml.gz"))
    assert(str(d, "integrity.published_md5_url") == str(d, "snapshot.url") + ".md5")
    assert(Files.isRegularFile(SampleDir("dblp").dir.resolve(s"dblp-$v-sample.xml")))
  }
}
