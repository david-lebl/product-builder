package mpbuilder.admin.views.customers

import mpbuilder.customers.*
import mpbuilder.shared.*

/** Update commands of the profile's quick actions, and readable customer ids. */
private[views] object CustomerDrafts:

  /** The sections of a profile, edited one at a time. */
  enum Section derives CanEqual:
    case Company, Contacts, Addresses, Tags

  def parseTags(raw: String): Set[String] = raw.split(",").map(_.trim).filter(_.nonEmpty).toSet

  def contactPersonName(cp: ContactPerson): NonEmptyString = NonEmptyString.unsafe(CustomerUi.personName(cp))

  /** Current customer state as an update command (base for quick actions such as "Make primary"). */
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

  /** Promotes additional contact `idx` to primary; the former primary becomes an additional contact. */
  def promoteContactCmd(c: CustomerView, idx: Int): Option[UpdateCustomerProfileCmd] =
    c.additionalContacts.lift(idx).map { promoted =>
      val rest = c.contact :: c.additionalContacts.patch(idx, Nil, 1)
      currentCmd(c).copy(
        contact = promoted,
        additionalContacts = Some(rest),
        company = c.company.map(_.copy(contactPerson = contactPersonName(promoted)))
      )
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

  // ── Customer IDs ───────────────────────────────────────────────────────────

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
  private[customers] def slug(raw: String): String =
    val decomposed = java.text.Normalizer.normalize(raw.toLowerCase, java.text.Normalizer.Form.NFD)
    val sb         = new StringBuilder
    decomposed.foreach { c =>
      if c >= '\u0300' && c <= '\u036f' then () // combining diacritical mark
      else if isIdChar(c) then sb.append(c)
      else if sb.nonEmpty && sb.last != '-' then sb.append('-')
    }
    val trimmed = sb.result().take(40)
    trimmed.reverse.dropWhile(_ == '-').reverse

  /** Readable, collision-free id derived from company or person name (`cust-atelier-nova`, `cust-atelier-nova-2`, ...). */
  def suggestedId(
      segment: CustomerSegment,
      companyName: String,
      person: String,
      email: String,
      existing: Set[String]
  ): String =
    val source =
      if segment.isB2b && companyName.trim.nonEmpty then companyName
      else if person.trim.nonEmpty then person.trim
      else email.takeWhile(_ != '@')
    val base = s"cust-${Option(slug(source)).filter(_.nonEmpty).getOrElse("new")}"
    if !existing.contains(base) then base
    else Iterator.from(2).map(n => s"$base-$n").find(id => !existing.contains(id)).getOrElse(base)

end CustomerDrafts
