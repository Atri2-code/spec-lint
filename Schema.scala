package speclint.model

/** A field constraint within a specification schema.
  * Mirrors the kind of structured rule a hardware spec author would
  * need enforced: required fields, type constraints, allowed ranges,
  * and cross-field dependencies.
  */
sealed trait Constraint
object Constraint {
  final case class Required(field: String) extends Constraint
  final case class TypeOf(field: String, expected: FieldType) extends Constraint
  final case class Range(field: String, min: Double, max: Double) extends Constraint
  final case class OneOf(field: String, allowed: List[String]) extends Constraint
  final case class DependsOn(field: String, requiredWhen: String) extends Constraint
  final case class Pattern(field: String, regex: String) extends Constraint
}

sealed trait FieldType
object FieldType {
  case object StringType extends FieldType
  case object IntType extends FieldType
  case object DoubleType extends FieldType
  case object BoolType extends FieldType
  case object ListType extends FieldType
}

/** A named, versioned schema: the contract a specification document
  * must satisfy. Schemas are themselves persisted and versioned in
  * Postgres (see [[speclint.db.SchemaRepository]]) so that changes to
  * a spec format are auditable over time, the same way schema
  * migrations are tracked in a relational database.
  */
final case class Schema(
  name: String,
  version: Int,
  constraints: List[Constraint],
  description: String
)

/** The result of validating a document against a schema. */
final case class ValidationResult(
  documentPath: String,
  schemaName: String,
  errors: List[ValidationError],
  warnings: List[ValidationError]
) {
  def isValid: Boolean = errors.isEmpty
}

final case class ValidationError(
  field: String,
  message: String,
  severity: Severity
)

sealed trait Severity
object Severity {
  case object Error extends Severity
  case object Warning extends Severity
}
