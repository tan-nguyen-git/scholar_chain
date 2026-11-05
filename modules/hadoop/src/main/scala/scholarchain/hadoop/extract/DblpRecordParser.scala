package scholarchain.hadoop.extract

import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

import org.w3c.dom.{Element, Node}
import org.xml.sax.{EntityResolver, InputSource}
import scholarchain.core.ids.StableIds
import scholarchain.core.model.RejectReason
import scholarchain.core.validation.Rules
import scholarchain.hadoop.common.Names

final case class DblpAuthor(
    name: String,
    assertedOrcid: Option[String],
    invalidOrcidAssertion: Option[String]
)

final case class DblpWork(
    key: String,
    entryType: String,
    title: String,
    year: Option[Int],
    venueName: Option[String],
    doi: Option[String],
    authors: Vector[DblpAuthor],
    doiAlternatesDropped: Int = 0,
    invalidYear: Option[String] = None
)

final case class DblpReject(recordKey: Option[String], reason: RejectReason, detail: String)

final case class DblpParse(works: Vector[DblpWork], rejects: Vector[DblpReject])

/**
 * Parses DBLP XML with the packaged DBLP DTD (no network). One instance holds one DOM builder, so
 * it is not thread safe; a mapper owns its own instance.
 */
final class DblpRecordParser {
  import DblpRecordParser.*

  private val builder = {
    val factory = DocumentBuilderFactory.newInstance()
    factory.setNamespaceAware(false)
    factory.setXIncludeAware(false)
    factory.setExpandEntityReferences(true)
    factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
    factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
    factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
    val b = factory.newDocumentBuilder()
    b.setEntityResolver(new EntityResolver {
      override def resolveEntity(publicId: String, systemId: String): InputSource =
        new InputSource(
          Option(getClass.getResourceAsStream(DtdResource))
            .getOrElse(throw new IllegalStateException("packaged DBLP DTD is missing"))
        )
    })
    b
  }

  /** Parses a whole DBLP document (root element `dblp`). */
  def parseDocument(xml: String): DblpParse = {
    val input = new InputSource(new StringReader(xml))
    input.setEncoding("UTF-8")
    val root = builder.parse(input).getDocumentElement
    val kids = root.getChildNodes
    val out = Vector.newBuilder[Either[DblpReject, DblpWork]]
    var i = 0
    while (i < kids.getLength) {
      kids.item(i) match {
        case e: Element => out += classify(e)
        case _ => ()
      }
      i += 1
    }
    val all = out.result()
    DblpParse(all.collect { case Right(w) => w }, all.collect { case Left(r) => r })
  }

  /** Parses one record element (as cut out by the input format). */
  def parseRecord(recordXml: String): DblpParse = {
    checkEntityReferences(recordXml)
    parseDocument(Header + recordXml + Footer)
  }
}

object DblpRecordParser {
  val DtdResource = "/scholarchain/hadoop/dblp/dblp-2023-06-28.dtd"
  private val Header =
    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE dblp SYSTEM \"dblp-2023-06-28.dtd\">\n<dblp>\n"
  private val Footer = "\n</dblp>\n"

  /** Top-level element names allowed by the DBLP DTD (`<!ELEMENT dblp (...)*>`). */
  val RecordTags: Vector[String] = Vector(
    "article",
    "inproceedings",
    "proceedings",
    "book",
    "incollection",
    "phdthesis",
    "mastersthesis",
    "www",
    "person",
    "data"
  )

  /** Record types that become works. `inbook` is not in this DTD but is kept for older releases. */
  val WorkTypes: Set[String] =
    Set("article", "inproceedings", "incollection", "inbook", "book", "phdthesis", "mastersthesis")

  /** `dblpvenue:<a>/<b>` for keys with at least three segments, for example `journals/tse/X`. */
  def venueIdOf(dblpKey: String): Option[String] = {
    val parts = dblpKey.split('/')
    if (parts.length >= 3) Some(s"dblpvenue:${parts(0)}/${parts(1)}").filter(StableIds.isVenueId)
    else None
  }

  /** Entity names the packaged DBLP DTD declares, plus the five predefined XML entities. */
  lazy val DeclaredEntities: Set[String] = {
    val dtd = new String(
      Option(getClass.getResourceAsStream(DtdResource))
        .getOrElse(throw new IllegalStateException("packaged DBLP DTD is missing"))
        .readAllBytes(),
      java.nio.charset.StandardCharsets.ISO_8859_1
    )
    val declared = "<!ENTITY\\s+([A-Za-z_][A-Za-z0-9._:-]*)\\s".r
      .findAllMatchIn(dtd)
      .map(_.group(1))
      .toSet
    declared ++ Set("amp", "lt", "gt", "quot", "apos")
  }

  /**
   * Fails when the record refers to an entity that is neither predefined nor declared by the
   * packaged DTD. Such a reference would otherwise be deleted from the text without a trace.
   * References inside CDATA sections and comments are literal text and are not checked. The message
   * names the entity; nothing is resolved (no XXE).
   */
  def checkEntityReferences(xml: String): Unit = {
    var i = 0
    val n = xml.length
    while (i < n) {
      val c = xml.charAt(i)
      if (c == '<' && xml.startsWith("<![CDATA[", i)) {
        val e = xml.indexOf("]]>", i + 9)
        i = if (e < 0) n else e + 3
      } else if (c == '<' && xml.startsWith("<!--", i)) {
        val e = xml.indexOf("-->", i + 4)
        i = if (e < 0) n else e + 3
      } else if (c == '&' && i + 1 < n && xml.charAt(i + 1) != '#') {
        val semi = xml.indexOf(';', i + 1)
        val name = if (semi < 0) "" else xml.substring(i + 1, semi)
        if (
          semi >= 0 && name.length <= 64 && name.forall(ch => ch > ' ' && ch != '<' && ch != '&')
        ) {
          if (!DeclaredEntities.contains(name))
            throw new IllegalArgumentException(s"undeclared entity reference &${name.take(40)};")
          i = semi + 1
        } else i += 1
      } else i += 1
    }
  }

  /**
   * A year text to (valid year, offending text). `None` (no year element) is no year and no
   * problem. A text that is not an integer in the core range [1000, 9999] ("abc", "", "2020.5",
   * "20201") yields no year and the text, so the caller can report it.
   */
  def parseYear(text: Option[String]): (Option[Int], Option[String]) =
    text match {
      case None => (None, None)
      case Some(t) =>
        asciiYear(t) match {
          case Some(y) => (Some(y), None)
          case None => (None, Some(t))
        }
    }

  /** Plain year only: ASCII digits [0-9] after trimming, within the core range. */
  def asciiYear(text: String): Option[Int] = {
    val t = text.trim
    if (t.nonEmpty && t.length <= 9 && t.forall(c => c >= '0' && c <= '9'))
      Some(t.toInt).filter(y => y >= Rules.MinYear && y <= Rules.MaxYear)
    else None
  }

  private def classify(e: Element): Either[DblpReject, DblpWork] = {
    val tag = e.getTagName
    val key = Option(e.getAttribute("key")).map(_.trim).filter(_.nonEmpty)
    if (!WorkTypes.contains(tag))
      Left(DblpReject(key, RejectReason.UnsupportedRecordType, s"DBLP record type '$tag'"))
    else if (key.isEmpty) Left(DblpReject(None, RejectReason.MissingKey, s"<$tag> without key"))
    else if (StableIds.dblpWorkId(key.get).isLeft)
      Left(DblpReject(key, RejectReason.MalformedIdentifier, s"malformed DBLP key '${key.get}'"))
    else {
      val title = children(e, "title").headOption.map(t => Names.clean(t.getTextContent))
      val authors = children(e, "author").map { a =>
        val asserted = Option(a.getAttribute("orcid")).map(_.trim).filter(_.nonEmpty)
        DblpAuthor(
          Names.clean(a.getTextContent),
          asserted.filter(StableIds.isValidOrcid),
          asserted.filterNot(StableIds.isValidOrcid)
        )
      }
      val dois = children(e, "ee").iterator
        .map(_.getTextContent.trim)
        .filter(s => s.toLowerCase.contains("doi.org/") || s.toLowerCase.startsWith("doi:"))
        .flatMap(s => StableIds.normalizeDoi(s).toOption)
        .toVector
      val doi = dois.headOption
      val alternates = dois.distinct.size - (if (doi.isDefined) 1 else 0)
      val (year, invalidYear) =
        parseYear(children(e, "year").headOption.map(_.getTextContent.trim))
      val venue = children(e, "booktitle").headOption
        .orElse(children(e, "journal").headOption)
        .map(v => Names.clean(v.getTextContent))
        .filter(_.nonEmpty)
      title.filter(_.nonEmpty) match {
        case None =>
          Left(DblpReject(key, RejectReason.MissingRequiredField, s"<$tag> without title"))
        case Some(t) =>
          val named = authors.filter(_.name.nonEmpty)
          Right(DblpWork(key.get, tag, t, year, venue, doi, named, alternates, invalidYear))
      }
    }
  }

  private def children(parent: Element, name: String): Vector[Element] = {
    val nodes = parent.getChildNodes
    (0 until nodes.getLength).iterator
      .map(nodes.item)
      .collect {
        case e: Element if e.getNodeType == Node.ELEMENT_NODE && e.getTagName == name => e
      }
      .toVector
  }

}
