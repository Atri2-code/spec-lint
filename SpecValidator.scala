package speclint.validator

import io.circe.{Json, JsonNumber}
import speclint.model._
import speclint.model.Constraint._
import speclint.model.FieldType._

/** Applies a [[Schema]]'s constraints against a parsed specification
  * document (loaded from YAML or JSON) and produces a structured
  * [[ValidationResult]].
  *
  * This is the core "verification" step referenced in the job
  * description: turning an author's free-form technical specification
  * into something that can be automatically checked for completeness
  * and correctness before review.
  */
object SpecValidator {

  def validate(documentPath: String, doc: Json, schema: Schema): ValidationResult = {
    val errors = schema.constraints.flatMap(checkConstraint(doc, _))
    val (hardErrors, warnings) = errors.partition(_.severity == Severity.Error)
    ValidationResult(documentPath, schema.name, hardErrors, warnings)
  }

  private def checkConstraint(doc: Json, constraint: Constraint): List[ValidationError] =
    constraint match {

      case Required(field) =>
        fieldAt(doc, field) match {
          case None => List(ValidationError(field, s"required field '$field' is missing", Severity.Error))
          case Some(_) => Nil
        }

      case TypeOf(field, expected) =>
        fieldAt(doc, field) match {
          case None => Nil // absence is handled by Required, not TypeOf
          case Some(value) if matchesType(value, expected) => Nil
          case Some(value) =>
            List(ValidationError(
              field,
              s"expected type ${typeName(expected)} but found ${describeType(value)}",
              Severity.Error
            ))
        }

      case Range(field, min, max) =>
        fieldAt(doc, field).flatMap(_.asNumber) match {
          case Some(n: JsonNumber) =>
            val v = n.toDouble
            if (v < min || v > max)
              List(ValidationError(field, s"value $v outside allowed range [$min, $max]", Severity.Error))
            else Nil
          case _ => Nil
        }

      case OneOf(field, allowed) =>
        fieldAt(doc, field).flatMap(_.asString) match {
          case Some(v) if !allowed.contains(v) =>
            List(ValidationError(field, s"value '$v' not in allowed set [${allowed.mkString(", ")}]", Severity.Error))
          case _ => Nil
        }

      case DependsOn(field, requiredWhen) =>
        val dependentPresent = fieldAt(doc, requiredWhen).isDefined
        val fieldPresent = fieldAt(doc, field).isDefined
        if (dependentPresent && !fieldPresent)
          List(ValidationError(field, s"required when '$requiredWhen' is present", Severity.Warning))
        else Nil

      case Pattern(field, regex) =>
        fieldAt(doc, field).flatMap(_.asString) match {
          case Some(v) if !v.matches(regex) =>
            List(ValidationError(field, s"value '$v' does not match required pattern $regex", Severity.Error))
          case _ => Nil
        }
    }

  private def fieldAt(doc: Json, path: String): Option[Json] = {
    path.split('.').foldLeft(Option(doc)) { (acc, segment) =>
      acc.flatMap(_.asObject).flatMap(_.apply(segment))
    }
  }

  private def matchesType(value: Json, expected: FieldType): Boolean = expected match {
    case StringType => value.isString
    case IntType     => value.asNumber.exists(_.toInt.isDefined)
    case DoubleType  => value.isNumber
    case BoolType    => value.isBoolean
    case ListType    => value.isArray
  }

  private def typeName(t: FieldType): String = t match {
    case StringType => "string"
    case IntType     => "int"
    case DoubleType  => "double"
    case BoolType    => "bool"
    case ListType    => "list"
  }

  private def describeType(value: Json): String =
    if (value.isString) "string"
    else if (value.isNumber) "number"
    else if (value.isBoolean) "bool"
    else if (value.isArray) "list"
    else if (value.isObject) "object"
    else "null"
}
