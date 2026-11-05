package scholarchain.datasets.validation

import java.nio.file.{Files, Path}

import javax.xml.parsers.SAXParserFactory

import scala.collection.mutable

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/** One DBLP record as parsed from the sample, with entities resolved through the local DTD. */
final case class DblpRecord(
    recordType: String,
    key: String,
    authors: Vector[(String, Option[String])],
    title: String,
    year: String,
    ees: Vector[String]
)

/** Parsed views of the real samples, shared by the specs. */
object Samples {

  lazy val dblpRecords: Vector[DblpRecord] = parseDblp(
    SampleDir("dblp").dir.resolve("dblp-2026-11-01-sample.xml")
  )

  def dblpKeys: Vector[String] = dblpRecords.map(_.key)

  /** Records of set L: those with at least one dblp-asserted ORCID. */
  def dblpLinked: Vector[DblpRecord] = dblpRecords.filter(_.authors.exists(_._2.isDefined))

  def dblpLinkedDois: Vector[String] =
    dblpLinked.map(_.ees.find(_.startsWith("https://doi.org/")).get.stripPrefix("https://doi.org/"))

  def dblpAssertedOrcids: Vector[String] = dblpLinked.flatMap(_.authors.flatMap(_._2))

  def json(p: Path): ujson.Value = ujson.read(Files.readString(p))

  def openAlexRecordCount: Int = {
    val sd = SampleDir("openalex")
    sd.checksums
      .map(_._1)
      .map { name =>
        json(sd.dir.resolve(name)) match {
          case a: ujson.Arr => a.value.size
          case _ => 1
        }
      }
      .sum
  }

  def parseDblp(file: Path): Vector[DblpRecord] = {
    val factory = SAXParserFactory.newInstance()
    val parser = factory.newSAXParser()
    val out = Vector.newBuilder[DblpRecord]
    val handler = new DefaultHandler {
      private var depth = 0
      private var recType = ""
      private var key = ""
      private val authors = mutable.ArrayBuffer.empty[(String, Option[String])]
      private val ees = mutable.ArrayBuffer.empty[String]
      private var title = ""
      private var year = ""
      private var field: Option[String] = None
      private var orcid: Option[String] = None
      private val text = new StringBuilder

      override def startElement(uri: String, local: String, qName: String, a: Attributes): Unit = {
        depth += 1
        if (depth == 2) {
          recType = qName
          key = a.getValue("key")
          authors.clear(); ees.clear(); title = ""; year = ""
        } else if (depth == 3) {
          field = Some(qName)
          orcid = Option(a.getValue("orcid"))
          text.clear()
        }
      }

      override def characters(ch: Array[Char], start: Int, length: Int): Unit =
        if (depth >= 3) text.appendAll(ch, start, length)

      override def endElement(uri: String, local: String, qName: String): Unit = {
        if (depth == 3) field match {
          case Some("author") => authors += (text.toString -> orcid)
          case Some("ee") => ees += text.toString
          case Some("title") => title = text.toString
          case Some("year") => year = text.toString
          case _ => ()
        }
        else if (depth == 2)
          out += DblpRecord(recType, key, authors.toVector, title, year, ees.toVector)
        depth -= 1
      }
    }
    parser.parse(file.toFile, handler)
    out.result()
  }
}

/** The fixed linked set, read from datasets/scripts/lib/linked-set.sh. */
object LinkedSet {
  private lazy val source = Repo.read("datasets/scripts/lib/linked-set.sh")

  private def block(name: String): Vector[String] = {
    val r = (name + "=\"([^\"]*)\"").r
    r.findFirstMatchIn(source)
      .getOrElse(sys.error(s"$name not found in linked-set.sh"))
      .group(1)
      .split("\n")
      .toVector
      .map(_.trim)
      .filter(_.nonEmpty)
  }

  lazy val dblpKeys: Vector[String] = block("DBLP_EXPECTED_KEYS")
  lazy val dois: Vector[String] = block("LINKED_DOIS")
  lazy val orcids: Vector[String] = block("LINKED_ORCIDS")

  def doiFile(doi: String): String = doi.replace('/', '_')
}
