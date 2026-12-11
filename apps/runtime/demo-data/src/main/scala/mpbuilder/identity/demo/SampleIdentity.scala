package mpbuilder.identity.demo

import mpbuilder.identity.*
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

/** Demo staff & customer logins (seeded into every demo runtime: browser showcase, `MemoryMain`, dev Postgres). */
object SampleIdentity:

  val demoCustomerPassword: NonEmptyString = NonEmptyString.unsafe("demo1234")
  val demoEmployeePassword: NonEmptyString = NonEmptyString.unsafe("staff1234")

  val adminEmployeePrincipal: Principal.Employee = Principal.Employee(
    employeeId = EmployeeId.unsafe("emp-1"),
    displayName = NonEmptyString.unsafe("Admin Operator"),
    email = EmailAddress.unsafe("admin@printshop.cz"),
    roles = Set(EmployeeRole.Admin, EmployeeRole.Manager, EmployeeRole.Operator)
  )

  val prepressEmployeePrincipal: Principal.Employee = Principal.Employee(
    employeeId = EmployeeId.unsafe("emp-2"),
    displayName = NonEmptyString.unsafe("Prepress Specialist"),
    email = EmailAddress.unsafe("prepress@printshop.cz"),
    roles = Set(EmployeeRole.Prepress)
  )

  /** Demo customer logins (password: [[demoCustomerPassword]]). */
  val demoCustomerLogins: List[(CustomerId, String, EmailAddress)] = List(
    (CustomerId.unsafe("cust-print-shop-pro"), "Print Shop Pro s.r.o.", EmailAddress.unsafe("jan@printshoppro.cz")),
    (CustomerId.unsafe("cust-graphic-design-co"), "Graphic Design Co.", EmailAddress.unsafe("marie@graphicdesign.cz")),
    (CustomerId.unsafe("cust-mega-corp"), "MegaCorp a.s.", EmailAddress.unsafe("petr@megacorp.cz")),
    (CustomerId.unsafe("cust-local-print"), "Local Print", EmailAddress.unsafe("eva@localprint.cz"))
  )

  /** Demo staff accounts (password: [[demoEmployeePassword]]). */
  def demoStaff: List[Principal.Employee] =
    List(adminEmployeePrincipal, prepressEmployeePrincipal, managerEmployeePrincipal)

  val managerEmployeePrincipal: Principal.Employee = Principal.Employee(
    employeeId = EmployeeId.unsafe("emp-3"),
    displayName = NonEmptyString.unsafe("Operations Manager"),
    email = EmailAddress.unsafe("manager@printshop.cz"),
    roles = Set(EmployeeRole.Manager, EmployeeRole.Operator)
  )

  /** Registers the demo customer & staff password credentials (idempotent). Returns how many were new. */
  def registerDemoCredentials(identity: IdentityService): IO[Int] =
    val customers = demoCustomerLogins.map { case (cid, name, email) =>
      RegisterPasswordCmd(Principal.Customer(cid, NonEmptyString.unsafe(name), email), email, demoCustomerPassword)
    }
    val staff = demoStaff.map(emp => RegisterPasswordCmd(emp, emp.email, demoEmployeePassword))
    (customers ++ staff).foldLeftM(0)((n, cmd) =>
      identity.registerPasswordCredential(cmd).either.map(r => if r.isRight then n + 1 else n)
    )
