package tries.sc3

// --- 1) Abstraktes Typ-Member mit unterer Schranke (lower bound) ---
// B1 muss ein Supertyp von B sein (B1 >: B).
trait LowerBoundExample:
  type B
  type B1 >: B

// --- 2) Varianz & Subtyp-Beziehung zwischen parametrisierten Typen ---
// F2 ist in beiden Typparametern kovariant deklariert (+A, +B).
// Dadurch gilt: F2[A, B] <: F2[A1, B1], sofern A <: A1 und B <: B1.
trait F2[+A, +B]

object C:
  class Animal
  class Dog extends Animal

  class Food
  class DogFood extends Food

  // A = Dog, B = DogFood; A1 = Animal, B1 = Food
  // Wegen Kovarianz von F2 gilt: F2[Dog, DogFood] <: F2[Animal, Food]
  val specific: F2[Dog, DogFood] = new F2[Dog, DogFood] {}
  val general: F2[Animal, Food] = specific // kompiliert nur dank Kovarianz

// --- 3) Abstrakter Typ-Konstruktor (higher-kinded type) mit oberer Schranke ---
// T[X] muss für jedes X ein Subtyp von (X => X) sein.
trait UpperBoundExample:
  type T[X] <: X => X

  // Konkrete Umsetzung: T[X] = X => X (Identitätsfunktionen)
  val identityImpl: UpperBoundExample = new UpperBoundExample:
    type T[X] = X => X

class Types
