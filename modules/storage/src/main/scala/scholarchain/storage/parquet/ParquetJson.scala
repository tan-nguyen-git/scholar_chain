package scholarchain.storage.parquet

import scala.jdk.CollectionConverters.*

import org.apache.parquet.example.data.GroupValueSource
import org.apache.parquet.schema.{GroupType, LogicalTypeAnnotation, PrimitiveType, Type}

/**
 * Converts one Parquet record into the neutral JSON shape [[scholarchain.core.ports.TableRow]]
 * carries, so a core record decodes from a Parquet row through its own codec.
 *
 * WHY THIS SHAPE. Spark wrote the Phase 6 tables with one column per core wire field, every field
 * nullable, and `Option` fields written as null (`modules/spark`, `Schemas`). Reading them back
 * therefore means: every column of the file's schema appears in the object, an absent optional is
 * JSON `null`, and nothing is renamed. That is exactly the form the core codecs accept, and it is
 * the reason the loaders need no Spark session and no schema of their own (Phase 7 human decision
 * 7: read the implemented layout as written).
 *
 * THE THREE NESTED SHAPES. Spark writes a Scala collection as a three-level Parquet LIST (`optional
 * group f (LIST) { repeated group list { optional element } }`), a `Map[String, String]` as a MAP
 * (`optional group f (MAP) { repeated group key_value { required key; optional value } }`), and a
 * case class as a plain group. All three are recognized by their logical type annotation, not by a
 * field name, so a differently named inner group still reads correctly.
 *
 * LARGE INTEGERS. A `Long` whose magnitude exceeds 2^53 cannot be represented exactly by
 * `ujson.Num`, which is backed by a `Double`, so it is produced as a `ujson.Str` holding its
 * decimal digits, exactly the form the project's wire convention writes and accepts
 * ([[scholarchain.core.json.Json]]). Every other integer is a `ujson.Num` without a fraction.
 */
object ParquetJson {

  /** Largest magnitude a `Long` may have and still be exact in a `ujson.Num`. */
  val ExactIntegerBound: Long = 1L << 53

  /** One Parquet record as a JSON object, with one key per column of its schema. */
  def recordToJson(group: GroupValueSource): ujson.Obj =
    ujson.Obj.from(
      group.getType.getFields.asScala.toVector.zipWithIndex.map { (field, index) =>
        field.getName -> valueOf(group, index, field)
      }
    )

  /** The value of one field: `null` when the optional field is absent, otherwise its shape. */
  private def valueOf(group: GroupValueSource, index: Int, field: Type): ujson.Value = {
    val count = group.getFieldRepetitionCount(index)
    if (count == 0) ujson.Null
    else if (isList(field)) listOf(group.getGroup(index, 0))
    else if (isMap(field)) mapOf(group.getGroup(index, 0))
    else if (!field.isPrimitive) recordToJson(group.getGroup(index, 0))
    else primitiveOf(group, index, field.asPrimitiveType)
  }

  private def isList(field: Type): Boolean =
    !field.isPrimitive &&
      field.getLogicalTypeAnnotation.isInstanceOf[LogicalTypeAnnotation.ListLogicalTypeAnnotation]

  private def isMap(field: Type): Boolean =
    !field.isPrimitive &&
      field.getLogicalTypeAnnotation.isInstanceOf[LogicalTypeAnnotation.MapLogicalTypeAnnotation]

  /**
   * The members of a three-level LIST. The outer group holds one repeated group (`list`), each
   * repetition of which holds one `element` field.
   */
  private def listOf(listGroup: GroupValueSource): ujson.Arr = {
    val listType: GroupType = listGroup.getType
    if (listType.getFieldCount == 0) ujson.Arr()
    else {
      val repeated = listType.getType(0)
      val repetitions = listGroup.getFieldRepetitionCount(0)
      if (repeated.isPrimitive)
        ujson.Arr.from(
          (0 until repetitions).map(i => primitiveOf(listGroup, 0, repeated.asPrimitiveType, i))
        )
      else {
        val elementType = repeated.asGroupType
        if (elementType.getFieldCount == 1 && isElementName(elementType.getFieldName(0)))
          ujson.Arr.from(
            (0 until repetitions)
              .map(i => valueOf(listGroup.getGroup(0, i), 0, elementType.getType(0)))
          )
        else
          ujson.Arr.from((0 until repetitions).map(i => recordToJson(listGroup.getGroup(0, i))))
      }
    }
  }

  /** The field name the three-level LIST encoding gives the element of a list. */
  private def isElementName(name: String): Boolean =
    name == "element" || name == "item" || name == "array_element"

  /** The entries of a MAP: one repeated `key_value` group with a `key` and a `value` field. */
  private def mapOf(mapGroup: GroupValueSource): ujson.Obj = {
    val mapType: GroupType = mapGroup.getType
    if (mapType.getFieldCount == 0) ujson.Obj()
    else {
      val entryType = mapType.getType(0).asGroupType
      val entries = mapGroup.getFieldRepetitionCount(0)
      ujson.Obj.from(
        (0 until entries).toVector.map { i =>
          val entry = mapGroup.getGroup(0, i)
          val key = valueOf(entry, 0, entryType.getType(0)) match {
            case ujson.Str(s) => s
            case other => ujson.write(other)
          }
          val value =
            if (entryType.getFieldCount < 2) ujson.Null
            else valueOf(entry, 1, entryType.getType(1))
          key -> value
        }
      )
    }
  }

  private def primitiveOf(
      group: GroupValueSource,
      index: Int,
      field: PrimitiveType,
      repetition: Int = 0
  ): ujson.Value =
    field.getPrimitiveTypeName match {
      case PrimitiveType.PrimitiveTypeName.BINARY |
          PrimitiveType.PrimitiveTypeName.FIXED_LEN_BYTE_ARRAY =>
        if (
          field.getLogicalTypeAnnotation
            .isInstanceOf[LogicalTypeAnnotation.StringLogicalTypeAnnotation] ||
          field.getLogicalTypeAnnotation == null
        ) ujson.Str(group.getBinary(index, repetition).toStringUsingUTF8)
        else ujson.Str(group.getBinary(index, repetition).toStringUsingUTF8)
      case PrimitiveType.PrimitiveTypeName.INT32 =>
        ujson.Num(group.getInteger(index, repetition).toDouble)
      case PrimitiveType.PrimitiveTypeName.INT64 => integerOf(group.getLong(index, repetition))
      case PrimitiveType.PrimitiveTypeName.DOUBLE => ujson.Num(group.getDouble(index, repetition))
      case PrimitiveType.PrimitiveTypeName.FLOAT =>
        ujson.Num(group.getFloat(index, repetition).toDouble)
      case PrimitiveType.PrimitiveTypeName.BOOLEAN =>
        ujson.Bool(group.getBoolean(index, repetition))
      case PrimitiveType.PrimitiveTypeName.INT96 =>
        ujson.Str(group.getInt96(index, repetition).toStringUsingUTF8)
    }

  /** A `Long` as JSON: a number when it is exact in a double, its decimal digits when it is not. */
  def integerOf(value: Long): ujson.Value =
    if (math.abs(value) > ExactIntegerBound) ujson.Str(value.toString)
    else ujson.Num(value.toDouble)
}
