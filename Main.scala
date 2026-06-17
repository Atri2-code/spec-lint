package speclint

import io.circe.yaml.parser.{parse => parseYaml}
import io.circe.parser.{parse => parseJson}
import speclint.db.SchemaRepository
import speclint.validator.SpecValidator
import speclint.model._
import scala.io.Source
import scala.util.{Try, Success, Failure}

/** Command-line entry point.
  *
  * Usage:
  *   spec-lint validate --schema pin-mapping --file spec.yaml
  *   spec-lint validate --schema pin-mapping --version 3 --file spec.yaml
  *   spec-lint publish-schema --schema pin-mapping --file schema-def.json
  *
  * This is the "CLI" referenced in the job description: the same
  * validation logic is exposed here for local/offline use, and would
  * be exposed again behind a thin HTTP layer for the "API" surface
  * without duplicating any of the underlying domain logic.
  */
object Main {

  final case class Config(
    command: String = "",
    schema: String = "",
    version: Option[Int] = None,
    file: String = "",
    jdbcUrl: String = sys.env.getOrElse("SPECLINT_DB_URL", "jdbc:postgresql://localhost:5432/speclint"),
    dbUser: String = sys.env.getOrElse("SPECLINT_DB_USER", "speclint"),
    dbPassword: String = sys.env.getOrElse("SPECLINT_DB_PASSWORD", "")
  )

  private val parser = new scopt.OptionParser[Config]("spec-lint") {
    head("spec-lint", "0.1.0")

    cmd("validate")
      .action((_, c) => c.copy(command = "validate"))
      .text("Validate a specification document against a named schema")
      .children(
        opt[String]("schema").required().action((s, c) => c.copy(schema = s)),
        opt[Int]("version").optional().action((v, c) => c.copy(version = Some(v))),
        opt[String]("file").required().action((f, c) => c.copy(file = f))
      )

    cmd("publish-schema")
      .action((_, c) => c.copy(command = "publish-schema"))
      .text("Publish a new version of a schema definition")
      .children(
        opt[String]("schema").required().action((s, c) => c.copy(schema = s)),
        opt[String]("file").required().action((f, c) => c.copy(file = f))
      )
  }

  def main(args: Array[String]): Unit = {
    parser.parse(args, Config()) match {
      case Some(config) if config.command == "validate"       => runValidate(config)
      case Some(config) if config.command == "publish-schema" => runPublishSchema(config)
      case Some(_) =>
        System.err.println("No command specified. Use 'validate' or 'publish-schema'.")
        sys.exit(1)
      case None =>
        sys.exit(1) // scopt already printed usage
    }
  }

  private def runValidate(config: Config): Unit = {
    val repo = new SchemaRepository(config.jdbcUrl, config.dbUser, config.dbPassword)

    val schemaOpt = config.version match {
      case Some(v) => repo.version(config.schema, v)
      case None    => repo.latest(config.schema)
    }

    schemaOpt match {
      case None =>
        System.err.println(s"Schema '${config.schema}' (version: ${config.version.getOrElse("latest")}) not found.")
        sys.exit(1)

      case Some(schema) =>
        loadDocument(config.file) match {
          case Failure(err) =>
            System.err.println(s"Failed to parse ${config.file}: ${err.getMessage}")
            sys.exit(1)

          case Success(doc) =>
            val result = SpecValidator.validate(config.file, doc, schema)
            printResult(result)
            if (!result.isValid) sys.exit(1)
        }
    }
  }

  private def runPublishSchema(config: Config): Unit = {
    val repo = new SchemaRepository(config.jdbcUrl, config.dbUser, config.dbPassword)
    val contents = Source.fromFile(config.file).mkString
    val newVersion = repo.publishNewVersion(config.schema, contents, s"Published from ${config.file}")
    println(s"Published '${config.schema}' as version $newVersion")
  }

  private def loadDocument(path: String): Try[io.circe.Json] = {
    val contents = Try(Source.fromFile(path).mkString)
    contents.flatMap { raw =>
      if (path.endsWith(".json")) parseJson(raw).toTry
      else parseYaml(raw).toTry
    }
  }

  private def printResult(result: ValidationResult): Unit = {
    println(s"\nValidation report: ${result.documentPath}")
    println(s"Schema: ${result.schemaName}")
    println("-" * 50)

    if (result.errors.isEmpty && result.warnings.isEmpty) {
      println("PASSED — no issues found.")
    } else {
      result.errors.foreach(e => println(s"  [ERROR]   ${e.field}: ${e.message}"))
      result.warnings.foreach(w => println(s"  [WARNING] ${w.field}: ${w.message}"))
      println("-" * 50)
      println(s"${result.errors.length} error(s), ${result.warnings.length} warning(s)")
      if (result.isValid) println("PASSED with warnings.")
      else println("FAILED.")
    }
  }
}
