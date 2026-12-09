package mpbuilder.shared

/** Who owns storefront state (cart, draft artwork): the subject of the caller's storefront session.
  *
  * Every storefront session belongs to exactly one shopper. A guest becomes a customer by signing in, at which point
  * the guest's state is claimed by the customer.
  */
enum Shopper derives CanEqual:
  case Guest(guestId: GuestId)
  case Customer(customerId: CustomerId)

  def customerIdOpt: Option[CustomerId] = this match
    case Customer(id) => Some(id)
    case Guest(_)     => None

  /** `Guest` or `Customer`: with [[ref]], the key persistence adapters index owners by. */
  def kind: String = this match
    case Guest(_)    => "Guest"
    case Customer(_) => "Customer"

  def ref: String = this match
    case Guest(id)    => id.value
    case Customer(id) => id.value
