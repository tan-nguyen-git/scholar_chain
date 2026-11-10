package scholarchain.storage.fakes

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.parquet.example.data.Group
import org.apache.parquet.example.data.simple.SimpleGroup
import org.apache.parquet.hadoop.ParquetWriter
import org.apache.parquet.hadoop.example.ExampleParquetWriter
import org.apache.parquet.hadoop.metadata.CompressionCodecName
import org.apache.parquet.schema.{
  GroupType,
  LogicalTypeAnnotation,
  MessageType,
  PrimitiveType,
  Type,
  Types
}

/**
 * Writes real Parquet files for the tests, from the canonical JSON of real core records.
 *
 * WHY IT INFERS THE SCHEMA FROM THE ROWS. The Phase 6 tables are written by Spark with one column
 * per core wire field and every field nullable, and the storage module may not depend on the Spark
 * module to learn those schemas (CLAUDE.md module boundaries). So the fixtures derive the schema
 * from the ROWS: the type of a field is the first non-null type seen across every row, a field that
 * is null in every row becomes an optional string, a Scala collection becomes a three-level Parquet
 * LIST and a string map becomes a Parquet MAP. That is the same shape Spark writes, so a reader
 * that passes here reads the real export, and the real-export test proves it on the observed
 * output.
 */
object ParquetFixtures {

  /** Writes one Parquet part file holding `rows`, and returns the file it wrote. */
  def writeTable(
      directory: java.io.File,
      partIndex: Int,
      rows: Vector[ujson.Obj],
      configuration: Configuration = new Configuration(false)
  ): java.io.File = {
    directory.mkdirs()
    val file = new java.io.File(directory, f"part-$partIndex%05d-fixture-c000.snappy.parquet")
    if (file.exists()) {
      val _ = file.delete()
    }
    val schema = messageTypeOf(rows)
    val writer: ParquetWriter[Group] = ExampleParquetWriter
      .builder(new Path(file.getAbsolutePath))
      .withType(schema)
      .withConf(configuration)
      .withCompressionCodec(CompressionCodecName.SNAPPY)
      .build()
    try rows.foreach(row => writer.write(groupOf(schema, row)))
    finally writer.close()
    // A Spark output directory also holds a _SUCCESS marker and a .crc checksum; both are written
    // here so the reader's part-file filter is exercised against the real shape of the directory.
    java.nio.file.Files.write(new java.io.File(directory, "_SUCCESS").toPath, Array.emptyByteArray)
    java.nio.file.Files.write(
      new java.io.File(directory, s".${file.getName}.crc").toPath,
      Array[Byte](1, 2, 3)
    )
    file
  }

  // ---- schema inference -------------------------------------------------------------------------

  private sealed trait Shape
  private case object TextShape extends Shape
  private case object IntegerShape extends Shape
  private case object DecimalShape extends Shape
  private case object FlagShape extends Shape
  private final case class ListShape(element: Shape) extends Shape
  private final case class MapShape(value: Shape) extends Shape
  private final case class RecordShape(fields: Vector[(String, Shape)]) extends Shape

  private def shapeOf(value: ujson.Value): Option[Shape] = value match {
    case ujson.Null => None
    case ujson.Str(_) => Some(TextShape)
    case ujson.Bool(_) => Some(FlagShape)
    case ujson.Num(n) => Some(if (n == n.floor && !n.isInfinite) IntegerShape else DecimalShape)
    case arr: ujson.Arr =>
      Some(ListShape(arr.value.toVector.flatMap(shapeOf).reduceOption(merge).getOrElse(TextShape)))
    case obj: ujson.Obj =>
      // A string map and a record are both JSON objects. A map is recognized by its values being
      // scalars under keys that are not a fixed record shape, which the fixtures decide by looking
      // at the key set across rows; here the simpler rule is used: an object whose values are all
      // strings and which carries no `schemaVersion` is a map.
      val entries = obj.value.toVector
      if (
        entries.nonEmpty && entries.forall((_, v) => v.isInstanceOf[ujson.Str]) &&
        !obj.value.contains("schemaVersion")
      )
        Some(MapShape(TextShape))
      else if (entries.isEmpty) Some(MapShape(TextShape))
      else Some(RecordShape(entries.map((k, v) => k -> shapeOf(v).getOrElse(TextShape))))
  }

  private def merge(a: Shape, b: Shape): Shape = (a, b) match {
    case (x, y) if x == y => x
    case (IntegerShape, DecimalShape) | (DecimalShape, IntegerShape) => DecimalShape
    case (ListShape(x), ListShape(y)) => ListShape(merge(x, y))
    case (MapShape(x), MapShape(y)) => MapShape(merge(x, y))
    case (RecordShape(x), RecordShape(y)) =>
      val names = (x.map(_._1) ++ y.map(_._1)).distinct
      RecordShape(
        names.map(name =>
          name -> (x.toMap.get(name), y.toMap.get(name)).match {
            case (Some(l), Some(r)) => merge(l, r)
            case (Some(l), None) => l
            case (None, Some(r)) => r
            case (None, None) => TextShape
          }
        )
      )
    case _ => TextShape
  }

  /** The schema of a table: the merged shape of every row, with every field optional. */
  private def messageTypeOf(rows: Vector[ujson.Obj]): MessageType = {
    val names = rows.flatMap(_.value.keys).distinct
    val fields = names.map { name =>
      val shape = rows.flatMap(row => row.value.get(name)).flatMap(shapeOf).reduceOption(merge)
      typeOf(name, shape.getOrElse(TextShape))
    }
    new MessageType("scholarchain", fields.asJava)
  }

  private def typeOf(name: String, shape: Shape): Type = shape match {
    case TextShape =>
      Types
        .optional(PrimitiveType.PrimitiveTypeName.BINARY)
        .as(LogicalTypeAnnotation.stringType())
        .named(name)
    case IntegerShape => Types.optional(PrimitiveType.PrimitiveTypeName.INT64).named(name)
    case DecimalShape => Types.optional(PrimitiveType.PrimitiveTypeName.DOUBLE).named(name)
    case FlagShape => Types.optional(PrimitiveType.PrimitiveTypeName.BOOLEAN).named(name)
    case ListShape(element) =>
      Types
        .optionalGroup()
        .as(LogicalTypeAnnotation.listType())
        .addField(
          Types.repeatedGroup().addField(typeOf("element", element)).named("list")
        )
        .named(name)
    case MapShape(value) =>
      Types
        .optionalGroup()
        .as(LogicalTypeAnnotation.mapType())
        .addField(
          Types
            .repeatedGroup()
            .addField(
              Types
                .required(PrimitiveType.PrimitiveTypeName.BINARY)
                .as(LogicalTypeAnnotation.stringType())
                .named("key")
            )
            .addField(typeOf("value", value))
            .named("key_value")
        )
        .named(name)
    case RecordShape(fields) =>
      val builder = Types.optionalGroup()
      fields.foreach((childName, childShape) => builder.addField(typeOf(childName, childShape)))
      builder.named(name)
  }

  // ---- writing ----------------------------------------------------------------------------------

  private def groupOf(schema: GroupType, row: ujson.Obj): Group = {
    val group = new SimpleGroup(schema)
    schema.getFields.asScala.foreach { field =>
      row.value.get(field.getName).foreach(value => append(group, field, value))
    }
    group
  }

  private def append(group: Group, field: Type, value: ujson.Value): Unit = value match {
    case ujson.Null => ()
    case ujson.Str(s) => group.add(field.getName, s)
    case ujson.Bool(b) => group.add(field.getName, b)
    case ujson.Num(n) =>
      if (field.isPrimitive)
        field.asPrimitiveType.getPrimitiveTypeName match {
          case PrimitiveType.PrimitiveTypeName.INT64 => group.add(field.getName, n.toLong)
          case PrimitiveType.PrimitiveTypeName.INT32 => group.add(field.getName, n.toInt)
          case PrimitiveType.PrimitiveTypeName.BOOLEAN => group.add(field.getName, n != 0.0)
          case PrimitiveType.PrimitiveTypeName.BINARY => group.add(field.getName, n.toString)
          case _ => group.add(field.getName, n)
        }
      else ()
    case arr: ujson.Arr =>
      val listGroup = group.addGroup(field.getName)
      val repeated = field.asGroupType.getType(0)
      arr.value.foreach { element =>
        val entry = listGroup.addGroup(repeated.getName)
        append(entry, repeated.asGroupType.getType(0), element)
      }
    case obj: ujson.Obj =>
      val child = group.addGroup(field.getName)
      val childType = field.asGroupType
      if (
        childType.getLogicalTypeAnnotation
          .isInstanceOf[LogicalTypeAnnotation.MapLogicalTypeAnnotation]
      ) {
        val entryType = childType.getType(0).asGroupType
        obj.value.foreach { (key, entryValue) =>
          val entry = child.addGroup(entryType.getName)
          entry.add("key", key)
          append(entry, entryType.getType(1), entryValue)
        }
      } else
        childType.getFields.asScala.foreach(sub =>
          obj.value.get(sub.getName).foreach(subValue => append(child, sub, subValue))
        )
  }
}
