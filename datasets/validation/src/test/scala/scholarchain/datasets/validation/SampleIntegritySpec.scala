package scholarchain.datasets.validation

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.time.Instant

import scala.jdk.CollectionConverters.*

import org.scalatest.funsuite.AnyFunSuite

class SampleIntegritySpec extends AnyFunSuite {

  val dirs: Vector[SampleDir] = Repo.DatasetIds.map(SampleDir(_))

  val SourcesHeader = "file\tsource_url\tretrieved_utc\tlicense_or_terms\tclassification"

  test("every file in each checksum manifest exists and its SHA-256 matches") {
    dirs.filter(sd => IgnoredOrcid.checkable(Repo.DatasetIds).contains(sd.dataset)).foreach { sd =>
      assert(sd.checksums.nonEmpty, sd.dataset)
      sd.checksums.foreach { (name, sha) =>
        val p = sd.dir.resolve(name)
        assert(Files.isRegularFile(p), s"${sd.dataset}/$name is missing")
        assert(Hash.sha256(p) == sha, s"${sd.dataset}/$name SHA-256 differs from checksums.sha256")
      }
      assert(sd.checksums.map(_._1).distinct.size == sd.checksums.size, sd.dataset)
    }
    IgnoredOrcid.assumePresent()
  }

  test("every sample file is listed in the checksum manifest (no unrecorded file)") {
    dirs.filter(sd => IgnoredOrcid.checkable(Repo.DatasetIds).contains(sd.dataset)).foreach { sd =>
      val listed = sd.checksums.map(_._1).toSet
      val present = sd.sampleFiles.map(_.getFileName.toString).toSet
      assert(present == listed, s"${sd.dataset}: unrecorded ${present -- listed}")
    }
    IgnoredOrcid.assumePresent()
  }

  test("no sample file exceeds the per-file cap, and all samples stay under the total cap") {
    val sizes = dirs.flatMap(sd => sd.sampleFiles.map(p => p -> Files.size(p)))
    val over = sizes.filter(_._2 > Repo.MaxSampleFileBytes)
    assert(over.isEmpty, s"over ${Repo.MaxSampleFileBytes} bytes: $over")
    val total = dirs.flatMap(_.files).map(Files.size(_)).sum
    assert(total < Repo.MaxTotalSampleBytes, s"total sample bytes $total")
  }

  test("sources.tsv has one REAL_SOURCE_SAMPLE row per file with an https URL and a UTC time") {
    dirs.foreach { sd =>
      assert(sd.sourcesHeader == SourcesHeader, sd.dataset)
      assert(sd.sources.map(_.head).sorted == sd.checksums.map(_._1).sorted, sd.dataset)
      sd.sources.foreach { row =>
        assert(row.size == 5, s"${sd.dataset}: $row")
        val Vector(_, url, retrieved, licenseOrTerms, classification) = row: @unchecked
        assert(url.startsWith("https://"), s"${sd.dataset}: $url")
        assert(!url.contains("mailto="), s"${sd.dataset}: contact address recorded in $url")
        assert(scala.util.Try(Instant.parse(retrieved)).isSuccess, s"${sd.dataset}: $retrieved")
        assert(licenseOrTerms.trim.nonEmpty)
        assert(classification == "REAL_SOURCE_SAMPLE")
      }
    }
  }

  test("SAMPLES.md marks the samples as REAL SOURCE SAMPLE and names every file and its license") {
    dirs.foreach { sd =>
      val md = Files.readString(sd.dir.resolve("SAMPLES.md"))
      assert(md.contains("REAL SOURCE SAMPLE"), sd.dataset)
      assert(md.contains("License") || md.contains("license"), sd.dataset)
      sd.checksums.foreach((name, _) => assert(md.contains(s"`$name`"), s"${sd.dataset}: $name"))
      assert(
        !md.contains("SYNTHETIC"),
        s"${sd.dataset}: real samples must not be labelled synthetic"
      )
    }
  }

  test("no sample contains an email-like string") {
    val email = "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}".r
    val hits = dirs.flatMap(_.sampleFiles).flatMap { p =>
      email.findAllIn(new String(Files.readAllBytes(p), UTF_8)).map(p.getFileName.toString -> _)
    }
    assert(hits.isEmpty, s"email-like strings: $hits")
  }

  test(
    "synthetic fixtures, if any, live only in datasets/fixtures/synthetic and are marked SYNTHETIC"
  ) {
    val samplesTree = Files.walk(Repo.path("datasets/samples")).iterator.asScala.toVector
    assert(!samplesTree.exists(_.toString.toLowerCase.contains("synthetic")))
    val fixtures = Repo.path("datasets/fixtures/synthetic")
    if (Files.isDirectory(fixtures)) {
      val files = Files.walk(fixtures).iterator.asScala.filter(Files.isRegularFile(_)).toVector
      files.foreach(f => assert(Files.readString(f).contains("SYNTHETIC"), f.toString))
    }
  }

  test("DBLP sample parses with its DTD and holds exactly the selected keys") {
    val recs = Samples.dblpRecords
    assert(recs.map(_.key) == LinkedSet.dblpKeys)
    assert(recs.size == 7)
    val first = recs.head
    assert(first.key == "reference/vision/X14bd" && first.authors.isEmpty)
    assert(recs(1).authors.map(_._1) == Vector("Manish Singh 0001"))
    val bertalmio = recs.find(_.key == "reference/vision/BertalmioCMS14").get
    // The &iacute; entity is resolved through dblp-2023-06-28.dtd.
    assert(bertalmio.authors.head == ("Marcelo Bertalmío" -> Some("0000-0002-1023-8325")))
    assert(bertalmio.title == "Inpainting." && bertalmio.year == "2014")
    assert(Samples.dblpLinked.size == 5)
    Samples.dblpLinked.foreach(r => assert(r.authors.size >= 2, r.key))
  }

  test("Crossref samples are the linked DOIs, one file per DOI, with abstracts removed") {
    val sd = SampleDir("crossref")
    assert(
      sd.checksums.map(_._1).sorted == LinkedSet.dois
        .map(d => s"${LinkedSet.doiFile(d)}.json")
        .sorted
    )
    LinkedSet.dois.foreach { doi =>
      val j = Samples.json(sd.dir.resolve(s"${LinkedSet.doiFile(doi)}.json"))
      assert(j("message-type").str == "work")
      assert(j("message")("DOI").str.toLowerCase == doi.toLowerCase)
      assert(!j("message").obj.contains("abstract"))
      assert(!j("message").obj.contains("reference"))
      assert(j("message")("author").arr.nonEmpty)
    }
  }

  test("OpenAlex samples: one work per linked DOI and one author array per linked ORCID") {
    val sd = SampleDir("openalex")
    LinkedSet.dois.foreach { doi =>
      val w = Samples.json(sd.dir.resolve(s"work-${LinkedSet.doiFile(doi)}.json"))
      assert(w("doi").str.toLowerCase == s"https://doi.org/${doi.toLowerCase}")
      assert(w("id").str.matches("https://openalex\\.org/W\\d+"))
      assert(!w.obj.contains("abstract_inverted_index"))
    }
    LinkedSet.orcids.foreach { orcid =>
      val arr = Samples.json(sd.dir.resolve(s"author-$orcid.json")).arr
      assert(arr.nonEmpty, orcid)
      arr.foreach(a => assert(a("orcid").str == s"https://orcid.org/$orcid"))
      assert(arr.map(_("id").str) == arr.map(_("id").str).sorted)
    }
    val split = Samples.json(sd.dir.resolve("author-0000-0001-8079-2797.json")).arr
    assert(split.size == 2, "the observed split profile is preserved")
  }

  test("ORCID samples are the linked iDs and keep no contact or biography fields") {
    IgnoredOrcid.assumePresent()
    val sd = SampleDir("orcid")
    assert(sd.checksums.map(_._1).sorted == LinkedSet.orcids.map(o => s"$o.json").sorted)
    LinkedSet.orcids.foreach { orcid =>
      val j = Samples.json(sd.dir.resolve(s"$orcid.json"))
      assert(j("orcid-identifier")("path").str == orcid)
      val person = j("person").obj
      Seq("emails", "addresses", "biography", "researcher-urls", "keywords").foreach { k =>
        assert(!person.contains(k), s"$orcid keeps person.$k")
      }
      assert(!j.obj.contains("history") && !j.obj.contains("preferences"))
      val sections = j("activities-summary").obj.keySet
      assert(sections == Set("educations", "employments", "last-modified-date", "path", "works"))
    }
  }

  test("linked-set enrichment coverage is measured and missing ORCID corroboration is retained") {
    val linked = Samples.dblpLinked
    assert(linked.size == 5)
    assert(linked.map(_.authors.size).sum == 13)
    assert(linked.map(r => r.authors.size * (r.authors.size - 1) / 2).sum == 12)

    val oa = SampleDir("openalex")
    val cr = SampleDir("crossref")
    val oaMatches = LinkedSet.dois.count { doi =>
      val work = Samples.json(oa.dir.resolve(s"work-${LinkedSet.doiFile(doi)}.json"))
      val assertedIds = linked.find(_.ees.exists(_.endsWith(doi))).get.authors.flatMap(_._2).toSet
      work("authorships").arr.exists { authorship =>
        authorship("author").obj.get("orcid").exists { value =>
          value != ujson.Null && assertedIds.contains(value.str.stripPrefix("https://orcid.org/"))
        }
      }
    }
    assert(oaMatches == 4, "one DOI-linked OpenAlex author ORCID remains in conflict")

    LinkedSet.dois.foreach { doi =>
      val sourceAuthors = linked.find(_.ees.exists(_.endsWith(doi))).get.authors.size
      val crossref = Samples.json(cr.dir.resolve(s"${LinkedSet.doiFile(doi)}.json"))("message")
      assert(crossref("author").arr.size == sourceAuthors, doi)
      assert(crossref("author").arr.forall(a => !a.obj.contains("ORCID")), doi)
    }
    val report = Repo.read("datasets/samples/linkage-coverage.md")
    assert(report.contains("| DBLP selected DOI publications | 5 |"))
    assert(report.contains("| Theoretical coauthor pairs from DBLP author lists | 12 |"))
    assert(report.contains("missing corroboration, not a direct contradiction"))
  }
}
