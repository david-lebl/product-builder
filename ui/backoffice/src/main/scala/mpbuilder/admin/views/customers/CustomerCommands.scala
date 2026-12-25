package mpbuilder.admin.views.customers

import mpbuilder.customers.*
import mpbuilder.shared.*

/** Commands derived from a customer's current record, and the generated customer ids. */
private[views] object CustomerCommands:

  /** Current customer state as an update command (the base of every edit and quick action). */
  def currentCmd(c: CustomerView): UpdateCustomerProfileCmd = UpdateCustomerProfileCmd(
    id = c.id,
    company = c.company,
    contact = c.contact,
    billingAddress = c.billingAddress,
    tags = c.tags,
    additionalContacts = Option.when(c.segment.isB2b)(c.additionalContacts),
    shippingAddresses = Some(c.shippingAddresses),
    defaultShippingIndex = c.defaultShippingIndex
  )

  def companyCmd(c: CustomerView, company: CompanyIdentity): UpdateCustomerProfileCmd =
    currentCmd(c).copy(company = Some(company.profile(c.contact)))

  def contactsCmd(c: CustomerView, primary: ContactPerson, extras: List[ContactPerson]): UpdateCustomerProfileCmd =
    currentCmd(c).copy(
      contact = primary,
      additionalContacts = Option.when(c.segment.isB2b)(extras),
      company = c.company.map(_.copy(contactPerson = signatoryName(primary)))
    )

  def addressesCmd(
      c: CustomerView,
      billing: Address,
      shipping: List[Address],
      defaultShipping: Int
  ): UpdateCustomerProfileCmd =
    currentCmd(c).copy(
      billingAddress = billing,
      shippingAddresses = Some(shipping),
      defaultShippingIndex = Option.when(shipping.nonEmpty)(defaultShipping.max(0).min(shipping.size - 1))
    )

  /** Promotes additional contact `idx` to primary; the former primary becomes an additional contact. */
  def promoteContactCmd(c: CustomerView, idx: Int): Option[UpdateCustomerProfileCmd] =
    c.additionalContacts.lift(idx).map { promoted =>
      contactsCmd(c, promoted, c.contact :: c.additionalContacts.patch(idx, Nil, 1))
    }

  def removeContactCmd(c: CustomerView, idx: Int): UpdateCustomerProfileCmd =
    currentCmd(c).copy(additionalContacts = Some(c.additionalContacts.patch(idx, Nil, 1)))

  def setDefaultShippingCmd(c: CustomerView, idx: Int): UpdateCustomerProfileCmd =
    currentCmd(c).copy(defaultShippingIndex = Some(idx))

  def removeShippingCmd(c: CustomerView, idx: Int): UpdateCustomerProfileCmd =
    val next    = c.shippingAddresses.patch(idx, Nil, 1)
    val curDef  = c.defaultShippingIndex.getOrElse(0)
    val nextDef =
      if next.isEmpty then None
      else if idx < curDef then Some(curDef - 1)
      else if idx == curDef then Some(0)
      else Some(curDef)
    currentCmd(c).copy(shippingAddresses = Some(next), defaultShippingIndex = nextDef)

  def parseTags(raw: String): Set[String] = raw.split(",").map(_.trim).filter(_.nonEmpty).toSet

  def signatoryName(contact: ContactPerson): NonEmptyString = NonEmptyString.unsafe(CustomerUi.personName(contact))

  // ── Customer ids ───────────────────────────────────────────────────────────

  /** Customer IDs: lowercase letters, digits and dashes, starting with a letter or digit.
    *
    * Deliberately regex-free: this code runs in the browser, where Scala.js (targeting ES2015) cannot compile
    * Unicode property classes such as `\p{M}`, and a pattern error thrown while rendering freezes the UI.
    */
  private def isIdChar(c: Char): Boolean = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')

  def isValidId(id: String): Boolean = id.nonEmpty && isIdChar(id.head) && id.forall(c => isIdChar(c) || c == '-')

  /** `"Ateliér Nová s.r.o."` → `"atelier-nova-s-r-o"`: strip diacritics (NFD + drop combining marks), lowercase,
    * collapse every other run of characters into a single dash, max 40 characters.
    */
  private def slug(raw: String): String =
    val decomposed = java.text.Normalizer.normalize(raw.toLowerCase, java.text.Normalizer.Form.NFD)
    val sb         = new StringBuilder
    decomposed.foreach { c =>
      if c >= '\u0300' && c <= '\u036f' then () // combining diacritical mark
      else if isIdChar(c) then sb.append(c)
      else if sb.nonEmpty && sb.last != '-' then sb.append('-')
    }
    val trimmed = sb.result().take(40)
    trimmed.reverse.dropWhile(_ == '-').reverse

  /** Readable, collision-free id (`cust-atelier-nova`, `cust-atelier-nova-2`, ...) from the first of `names` (company,
    * person, email account) with anything usable in it.
    */
  def suggestedId(names: List[String], existing: Set[String]): String =
    val base = s"cust-${names.map(slug).find(_.nonEmpty).getOrElse("new")}"
    if !existing.contains(base) then base
    else Iterator.from(2).map(n => s"$base-$n").find(id => !existing.contains(id)).getOrElse(base)

end CustomerCommands
