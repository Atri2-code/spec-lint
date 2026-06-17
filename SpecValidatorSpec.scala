package speclint.validator

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import io.circe.parser.parse
import speclint.model._
import speclint.model.Constraint._
import speclint.model.FieldType._

class SpecValidatorSpec extends AnyFlatSpec with Matchers {

  private val schema = Schema(
    name = "pin-mapping",
    version = 1,
    description = "test schema",
    constraints = List(
      Required("component_name"),
      Required("pin_count"),
      TypeOf("pin_count", IntType),
      Range("pin_count", 1, 4096),
      OneOf("voltage_domain", List("VDD_1V8", "VDD_3V3", "VDD_5V0")),
      DependsOn("differential_pair_partner", requiredWhen = "is_differential"),
      Pattern("component_name", "^[A-Z][A-Z0-9_]{2,31}$")
    )
  )

  "SpecValidator" should "pass a fully valid document with no errors or warnings" in {
    val doc = parse(
      """{"component_name": "GPIO_BANK_A", "pin_count": 32, "voltage_domain": "VDD_1V8"}"""
    ).getOrElse(fail("test fixture failed to parse"))

    val result = SpecValidator.validate("test.json", doc, schema)
    result.isValid shouldBe true
    result.errors shouldBe empty
  }

  it should "fail when a required field is missing" in {
    val doc = parse("""{"pin_count": 32, "voltage_domain": "VDD_1V8"}""")
      .getOrElse(fail("test fixture failed to parse"))

    val result = SpecValidator.validate("test.json", doc, schema)
    result.isValid shouldBe false
    result.errors.map(_.field) should contain("component_name")
  }

  it should "fail when a numeric field is outside its allowed range" in {
    val doc = parse(
      """{"component_name": "GPIO_BANK_A", "pin_count": 9000, "voltage_domain": "VDD_1V8"}"""
    ).getOrElse(fail("test fixture failed to parse"))

    val result = SpecValidator.validate("test.json", doc, schema)
    result.isValid shouldBe false
    result.errors.exists(_.field == "pin_count") shouldBe true
  }

  it should "fail when a field value is not in the allowed enum set" in {
    val doc = parse(
      """{"component_name": "GPIO_BANK_A", "pin_count": 32, "voltage_domain": "VDD_12V"}"""
    ).getOrElse(fail("test fixture failed to parse"))

    val result = SpecValidator.validate("test.json", doc, schema)
    result.errors.exists(_.field == "voltage_domain") shouldBe true
  }

  it should "warn, not error, when a dependent field is missing" in {
    val doc = parse(
      """{"component_name": "GPIO_BANK_A", "pin_count": 32, "voltage_domain": "VDD_1V8", "is_differential": true}"""
    ).getOrElse(fail("test fixture failed to parse"))

    val result = SpecValidator.validate("test.json", doc, schema)
    result.warnings.exists(_.field == "differential_pair_partner") shouldBe true
    result.isValid shouldBe true // warnings alone don't fail validation
  }

  it should "fail when a field doesn't match its required regex pattern" in {
    val doc = parse(
      """{"component_name": "gpio_bank_a", "pin_count": 32, "voltage_domain": "VDD_1V8"}"""
    ).getOrElse(fail("test fixture failed to parse"))

    val result = SpecValidator.validate("test.json", doc, schema)
    result.errors.exists(_.field == "component_name") shouldBe true
  }

  it should "accumulate multiple independent errors in a single run" in {
    val doc = parse(
      """{"pin_count": 9000, "voltage_domain": "VDD_12V"}"""
    ).getOrElse(fail("test fixture failed to parse"))

    val result = SpecValidator.validate("test.json", doc, schema)
    result.errors.length should be >= 3
  }
}
