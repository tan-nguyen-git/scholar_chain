package scholarchain.hadoop.dblp

import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.{EntityResolver, InputSource}
import org.w3c.dom.{Element, Node}

import scholarchain.core.ids.StableIds

final case class ParsedAuthor(
    name: String,
    assertedOrcid: Option[String],
    hadInvalidOrcidAssertion: Boolean
)
final case class ParsedWork(
    dblpKey: String,
    entryType: String,
    title: String,
    year: Option[Int],
    venue: Option[String],
    doi: String,
    authors: Vector[ParsedAuthor]
)
final case class RejectedWork(recordKey: Option[String], reason: String)
final case class ParseResult(works: Vector[ParsedWork], rejected: Vector[RejectedWork])

/**
 * Parses the pinned DBLP XML sample using its packaged, local DTD; no network entity resolution.
 */
object DblpXmlParser {
  private val AcceptedTypes = Set("article", "inproceedings", "incollection")

  def parse(xml: String): ParseResult = {
    val factory = DocumentBuilderFactory.newInstance()
    factory.setNamespaceAware(false)
    factory.setXIncludeAware(false)
    factory.setExpandEntityReferences(true)
    factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
    factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
    factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")

    val builder = factory.newDocumentBuilder()
    builder.setEntityResolver(new EntityResolver {
      override def resolveEntity(publicId: String, systemId: String): InputSource = {
        val local = Option(
          getClass.getResourceAsStream("/scholarchain/hadoop/dblp/dblp-2023-06-28.dtd")
        ).getOrElse(throw new IllegalStateException("packaged DBLP DTD is missing"))
        new InputSource(local)
      }
    })

    val input = new InputSource(new StringReader(xml))
    input.setEncoding("UTF-8")
    val document = builder.parse(input)
    val records = document.getDocumentElement.getChildNodes
    val works = Vector.newBuilder[ParsedWork]
    val rejected = Vector.newBuilder[RejectedWork]

    var index = 0
    while (index < records.getLength) {
      val node = records.item(index)
      if (node.getNodeType == Node.ELEMENT_NODE) {
        val element = node.asInstanceOf[Element]
        val entryType = element.getTagName
        val key = Option(element.getAttribute("key")).filter(_.nonEmpty)
        val authors = directChildren(element, "author")
          .map { author =>
            val name = text(author).trim
            val asserted = Option(author.getAttribute("orcid")).filter(_.nonEmpty)
            ParsedAuthor(
              name,
              asserted.filter(StableIds.isValidOrcid),
              asserted.exists(value => !StableIds.isValidOrcid(value))
            )
          }
          .filter(_.name.nonEmpty)
        val rawDoi = directChildren(element, "ee").iterator
          .map(e => text(e).trim)
          .flatMap(s => StableIds.normalizeDoi(s).toOption)
          .take(1)
          .toVector
          .headOption
        val title = directChildren(element, "title").headOption.map(text).getOrElse("").trim
        val year = directChildren(element, "year").headOption.flatMap(e =>
          scholarchain.hadoop.extract.DblpRecordParser.asciiYear(text(e))
        )
        val venue = directChildren(element, "booktitle").headOption
          .orElse(directChildren(element, "journal").headOption)
          .map(e => text(e).trim)
          .filter(_.nonEmpty)

        if (!AcceptedTypes.contains(entryType))
          rejected += RejectedWork(key, "UNSUPPORTED_ENTRY_TYPE")
        else if (key.isEmpty) rejected += RejectedWork(None, "MISSING_DBLP_KEY")
        else if (title.isEmpty) rejected += RejectedWork(key, "MISSING_TITLE")
        else if (rawDoi.isEmpty) rejected += RejectedWork(key, "MISSING_OR_INVALID_DOI")
        else if (authors.size < 2) rejected += RejectedWork(key, "FEWER_THAN_TWO_AUTHORS")
        else
          works += ParsedWork(key.get, entryType, title, year, venue, rawDoi.get, authors)
      }
      index += 1
    }
    ParseResult(works.result(), rejected.result())
  }

  private def directChildren(parent: Element, name: String): Vector[Element] = {
    val nodes = parent.getChildNodes
    (0 until nodes.getLength).iterator
      .map(nodes.item)
      .filter(n => n.getNodeType == Node.ELEMENT_NODE && n.getNodeName == name)
      .map(_.asInstanceOf[Element])
      .toVector
  }

  private def text(element: Element): String = element.getTextContent
}
