package mpbuilder.identity
package adapters

import kyo.*
import mpbuilder.customers.{CustomerIdentifier, CustomerService, CustomerStatus}
import mpbuilder.identity.core.{CustomerAccountLookupPort, ResolvedAccount}
import mpbuilder.shared.*

/** ACL adapter bridging `identity`'s `CustomerAccountLookupPort` to `customers`'s `CustomerService`. */
final class CustomerServiceLookupAdapter(
    customerService: CustomerService
) extends CustomerAccountLookupPort:

  override def resolveCustomer(identifier: LoginIdentifier): Option[ResolvedAccount] < Async =
    val custId = identifier match
      case LoginIdentifier.Email(e)        => CustomerIdentifier.Email(e)
      case LoginIdentifier.CompanyRegNo(r) => CustomerIdentifier.CompanyRegNo(r)
      case LoginIdentifier.VatId(v)        => CustomerIdentifier.VatId(v)

    customerService.findByIdentifier(custId).either.map {
      case Left(_)     => None
      case Right(view) =>
        val display = NonEmptyString.unsafe(
          view.company
            .map(_.legalName.value)
            .getOrElse(s"${view.contact.firstName.value} ${view.contact.lastName.value}")
        )
        val principal = Principal.Customer(view.id, display, view.contact.email)
        val isActive  = view.status == CustomerStatus.Active
        val reason    = if isActive then None else Some(s"Customer account is ${view.status}")
        Some(ResolvedAccount(principal, isActive, reason))
    }
