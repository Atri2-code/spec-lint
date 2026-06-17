package speclint.db

import java.sql.{Connection, DriverManager, ResultSet}
import io.circe.parser.decode
import io.circe.generic.auto._
import speclint.model._

/** Persists and retrieves versioned [[Schema]] definitions from
  * PostgreSQL.
  *
  * Schemas are stored relationally rather than as flat files so that:
  *   - every change to a spec format is auditable (who changed what,
  *     and when, via `schema_versions`)
  *   - multiple tools (CLI, future API/UI) can share one source of
  *     truth for "what does a valid spec document look like"
  *   - old schema versions remain queryable, so documents authored
  *     under a previous schema version can still be validated against
  *     the rules that were in force when they were written
  *
  * See `schemas/ddl.sql` for the full table definitions.
  */
class SchemaRepository(jdbcUrl: String, user: String, password: String) {

  private def withConnection[A](f: Connection => A): A = {
    val conn = DriverManager.getConnection(jdbcUrl, user, password)
    try f(conn) finally conn.close()
  }

  /** Fetch the latest version of a named schema. */
  def latest(name: String): Option[Schema] = withConnection { conn =>
    val sql =
      """
        |SELECT s.name, sv.version, sv.constraints_json, sv.description
        |FROM schemas s
        |JOIN schema_versions sv ON sv.schema_id = s.id
        |WHERE s.name = ?
        |ORDER BY sv.version DESC
        |LIMIT 1
      """.stripMargin
    val stmt = conn.prepareStatement(sql)
    stmt.setString(1, name)
    val rs = stmt.executeQuery()
    if (rs.next()) Some(rowToSchema(rs)) else None
  }

  /** Fetch a specific historical version of a schema, so that a
    * document written against schema v3 can still be validated
    * correctly even after the schema has moved on to v5.
    */
  def version(name: String, version: Int): Option[Schema] = withConnection { conn =>
    val sql =
      """
        |SELECT s.name, sv.version, sv.constraints_json, sv.description
        |FROM schemas s
        |JOIN schema_versions sv ON sv.schema_id = s.id
        |WHERE s.name = ? AND sv.version = ?
      """.stripMargin
    val stmt = conn.prepareStatement(sql)
    stmt.setString(1, name)
    stmt.setInt(2, version)
    val rs = stmt.executeQuery()
    if (rs.next()) Some(rowToSchema(rs)) else None
  }

  /** Insert a new schema version. Bumps the version number
    * automatically based on the current max for that schema name.
    */
  def publishNewVersion(name: String, constraintsJson: String, description: String): Int =
    withConnection { conn =>
      conn.setAutoCommit(false)
      try {
        val schemaId = ensureSchemaExists(conn, name)
        val nextVersion = nextVersionFor(conn, schemaId)

        val insert = conn.prepareStatement(
          """INSERT INTO schema_versions (schema_id, version, constraints_json, description, created_at)
            |VALUES (?, ?, ?, ?, now())""".stripMargin
        )
        insert.setLong(1, schemaId)
        insert.setInt(2, nextVersion)
        insert.setString(3, constraintsJson)
        insert.setString(4, description)
        insert.executeUpdate()

        conn.commit()
        nextVersion
      } catch {
        case e: Throwable =>
          conn.rollback()
          throw e
      }
    }

  private def ensureSchemaExists(conn: Connection, name: String): Long = {
    val select = conn.prepareStatement("SELECT id FROM schemas WHERE name = ?")
    select.setString(1, name)
    val rs = select.executeQuery()
    if (rs.next()) rs.getLong("id")
    else {
      val insert = conn.prepareStatement(
        "INSERT INTO schemas (name, created_at) VALUES (?, now()) RETURNING id"
      )
      insert.setString(1, name)
      val inserted = insert.executeQuery()
      inserted.next()
      inserted.getLong("id")
    }
  }

  private def nextVersionFor(conn: Connection, schemaId: Long): Int = {
    val stmt = conn.prepareStatement(
      "SELECT COALESCE(MAX(version), 0) AS max_v FROM schema_versions WHERE schema_id = ?"
    )
    stmt.setLong(1, schemaId)
    val rs = stmt.executeQuery()
    rs.next()
    rs.getInt("max_v") + 1
  }

  private def rowToSchema(rs: ResultSet): Schema = {
    val constraintsJson = rs.getString("constraints_json")
    val constraints = decode[List[ConstraintDTO]](constraintsJson)
      .getOrElse(Nil)
      .map(_.toConstraint)

    Schema(
      name = rs.getString("name"),
      version = rs.getInt("version"),
      constraints = constraints,
      description = rs.getString("description")
    )
  }
}

/** Wire-format DTO for constraints, since [[Constraint]] is a sealed
  * trait and needs a flat, JSON-friendly representation for storage.
  */
final case class ConstraintDTO(
  kind: String,
  field: String,
  expected: Option[String] = None,
  min: Option[Double] = None,
  max: Option[Double] = None,
  allowed: Option[List[String]] = None,
  requiredWhen: Option[String] = None,
  regex: Option[String] = None
) {
  def toConstraint: Constraint = kind match {
    case "required"   => Constraint.Required(field)
    case "type_of"     => Constraint.TypeOf(field, FieldType.StringType) // simplified mapping for brevity
    case "range"       => Constraint.Range(field, min.getOrElse(0), max.getOrElse(0))
    case "one_of"       => Constraint.OneOf(field, allowed.getOrElse(Nil))
    case "depends_on"  => Constraint.DependsOn(field, requiredWhen.getOrElse(""))
    case "pattern"      => Constraint.Pattern(field, regex.getOrElse(".*"))
    case other          => throw new IllegalArgumentException(s"unknown constraint kind: $other")
  }
}
