package scholarchain.hadoop.blocking

import org.scalatest.funsuite.AnyFunSuite

/**
 * The comma form "Surname, Given particle" keeps a trailing given-part particle with the surname,
 * like the "Given particle Surname" form. Expected values equal what the entity-resolution
 * reference produced for the same inputs (see er-blocking-vectors-v2.jsonl).
 */
final class NameKeysCommaParticleSpec extends AnyFunSuite {

  private def parsed(raw: String) = {
    val n = NameKeys.parseName(raw)
    (n.givenNames, n.surnameKey)
  }

  test("a trailing particle of the given part moves to the front of the surname") {
    assert(parsed("Beethoven, Ludwig van") == (Vector("ludwig"), "vanbeethoven"))
    assert(parsed("Gogh, Vincent van") == (Vector("vincent"), "vangogh"))
    assert(parsed("Neumann, Johann von der") == (Vector("johann"), "vonderneumann"))
  }

  test("a multi-token surname keeps its tokens after the moved particles") {
    assert(parsed("de la Cruz, Maria") == (Vector("maria"), "delacruz"))
  }

  test("at least one given token stays, even when it is a particle") {
    assert(parsed("Rossi, van") == (Vector("van"), "rossi"))
  }

  test("generational suffixes are dropped before the particle step") {
    assert(parsed("Smith, John van Jr") == (Vector("john"), "vansmith"))
  }

  test("the comma and the plain form agree on the particle name") {
    assert(parsed("Beethoven, Ludwig van") == parsed("Ludwig van Beethoven"))
    assert(NameKeys.coauthorKey("Beethoven, Ludwig van") == "vanbeethoven|l")
  }

  test("forms without a trailing particle are unchanged") {
    assert(parsed("Müller, Jörg") == (Vector("jorg"), "muller"))
    assert(parsed("Smith, John Jr") == (Vector("john"), "smith"))
  }

  test("German expansion applies to the moved particle form too") {
    val n = NameKeys.parseName("Müller, Jörg von", germanExpand = true)
    assert(n.givenNames == Vector("joerg") && n.surnameKey == "vonmueller")
  }
}
