package mpbuilder.shared

/** Who owns storefront state (cart, draft artwork, designs): the subject of the caller's storefront session.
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
