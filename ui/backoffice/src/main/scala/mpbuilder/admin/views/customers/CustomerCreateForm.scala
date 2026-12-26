package mpbuilder.admin.views.customers

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Controls, EmailField, Icons, PhoneField, TextField}
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Customer registration form (rendered in the DataTable create pane).
  *
  * Rendering model: the form tree is static, every input is bound to its own `SignalRef[String]` (`.value(ref)` +
  * `.onInput(ref.set)`), and only small regions are reactive — the segment-dependent blocks, per-field error
  * messages and the generated-ID preview. Typing therefore never re-renders the form. Validation (required fields,
  * email format, duplicate email / ID) runs on submit against the customers loaded at that moment; errors then show
  * inline and in a summary box.
  */
private[views] object CustomerCreateForm:

  final class Refs(
      val segment: VarRef[CustomerSegment],
      val companyName: VarRef[String],
      val regNo: VarRef[String],
      val vatId: VarRef[String],
      val firstName: VarRef[String],
      val lastName: VarRef[String],
      val email: VarRef[String],
      val phone: VarRef[String],
      val role: VarRef[String],
      val street: VarRef[String],
      val city: VarRef[String],
      val postalCode: VarRef[String],
      val countryCode: VarRef[String],
      val customId: VarRef[String],
      val errors: VarRef[Errors],
      val busy: VarRef[Boolean],
      /** ARES autofill over `regNo`: fills company name, VAT id and the billing address from the registered seat. */
      val companyLookup: CompanyLookup.Controller
  ):
    private def texts: List[VarRef[String]] =
      List(companyName, regNo, vatId, firstName, lastName, email, phone, role, street, city, postalCode, customId)

    def draft: UIO[RegisterDraft] =
      for
        seg <- segment.get
        co  <- companyName.get
        reg <- regNo.get
        vat <- vatId.get
        fn  <- firstName.get
        ln  <- lastName.get
        em  <- email.get
        ph  <- phone.get
        rl  <- role.get
        st  <- street.get
        ci  <- city.get
        pc  <- postalCode.get
        cc  <- countryCode.get
        id  <- customId.get
      yield RegisterDraft(
        segment = seg,
        companyName = co,
        regNo = reg,
        vatId = vat,
        contact = ContactDraft(fn, ln, em, ph, rl),
        billing = AddressDraft(st, ci, pc, cc),
        customId = id
      )

    def reset: UIO[Unit] =
      for
        _ <- ZIO.foreachDiscard(texts)(_.set(""))
        _ <- companyLookup.reset()
        _ <- segment.set(CustomerSegment.Business)
        _ <- countryCode.set("CZ")
        _ <- errors.set(Map.empty)
        _ <- busy.set(false)
      yield ()
  end Refs

  object Refs:
    def apply(lookup: CompanyLookup.Lookup): Refs =
      val seg = VarRef[CustomerSegment](CustomerSegment.Business)
      val co  = VarRef("")
      val reg = VarRef("")
      val vat = VarRef("")
      val fn  = VarRef("")
      val ln  = VarRef("")
      val em  = VarRef("")
      val ph  = VarRef("")
      val rl  = VarRef("")
      val st  = VarRef("")
      val ci  = VarRef("")
      val pc  = VarRef("")
      val cc  = VarRef("CZ")
      val id  = VarRef("")
      val err = VarRef[Errors](Map.empty)
      val bsy = VarRef(false)
      val ctl = CompanyLookup.Controller.over(
        reg,
        lookup,
        (c: RegisteredCompany) =>
          for
            _ <- co.set(c.legalName.value)
            _ <- vat.set(c.vatId.map(_.value).getOrElse(""))
            _ <- ZIO.foreachDiscard(c.address.toList) { a =>
              ((st.set(a.street.value) *> ci.set(a.city.value)) *> pc.set(a.postalCode.value)) *> cc.set(
                a.countryCode.value
              )
            }
          yield ()
      )
      new Refs(seg, co, reg, vat, fn, ln, em, ph, rl, st, ci, pc, cc, id, err, bsy, ctl)
  end Refs

  def render(
      state: BackofficeState,
      refs: Refs,
      lang: Language,
      onCreated: CustomerId => UIO[Unit],
      onCancel: UIO[Unit]
  ): Node =
    val isCs               = lang == Language.Cs
    def t(k: String): Node = span(child.text <-- state.i18n.t(k))
    val loc                = state.i18n.locale

    val submit: UIO[Unit] =
      refs.busy.get.flatMap { busy =>
        if busy then ZIO.unit
        else
          for
            d   <- refs.draft
            all <- state.customers.get
            ids  = all.map(_.id.value).toSet
            errs = validateRegister(d, ids, emailOwners(all, except = None), isCs)
            _ <- refs.errors.set(errs)
            _ <-
              (
                if errs.nonEmpty then ZIO.unit
                else
                  for
                    _   <- refs.busy.set(true)
                    res <- state.registerCustomer(registerCmd(d, ids))
                    _   <- refs.busy.set(false)
                    _   <- (res match
                      case Some(id) => refs.reset *> onCreated(id)
                      case None     => ZIO.unit
                    ): UIO[Unit]
                  yield ()
              ): UIO[Unit]
          yield ()
      }

    val segmentBlock: Node =
      div(
        display.contents,
        child <-- refs.segment.map({ seg =>
          val b2b = seg.isB2b
          div(
            stackSm,
            span(labelStyle, t("adm-cust-f-segment")),
            Controls.segmented[CustomerSegment](
              options = List(CustomerSegment.Business, CustomerSegment.Agency, CustomerSegment.Individual).map(s =>
                s -> span(segmentLabel(s, lang))
              ),
              current = seg,
              onSelect = s => refs.segment.set(s),
              fullWidth = true,
              ariaLabel = if isCs then "Typ zákazníka" else "Customer type"
            ),
            div(
              cls := "mp-cust-inline-note",
              Icons(Icon.Info, 14),
              span(if b2b then
                if isCs then
                  "Firemní účet začíná ve stavu „Čeká na schválení“. Po schválení lze nastavit fakturu se splatností."
                else "Business accounts start as Pending approval. Once approved you can grant invoice terms."
              else if isCs then "Účet jednotlivce je aktivní ihned, platí vždy předem."
              else "Individual accounts are active immediately and always pay upfront.")
            )
          )
        })
      )

    val companyBlock: Node =
      div(
        display.contents,
        child <-- refs.segment.map({ seg =>
          if !seg.isB2b then emptyNode
          else
            div(
              cls := "mp-cust-form-group",
              span(cls := "mp-cust-form-legend", t("adm-cust-sec-company")),
              // IČO first: a registry hit fills the name, VAT id and billing address (all still editable).
              CompanyLookup.field(
                state.i18n,
                refs.companyLookup,
                t("adm-cust-f-regno"),
                placeholder = "28991125",
                required = true,
                error = refs.errors.map(_.get("regNo"))
              ),
              div(
                cls := "mp-field-row",
                TextField.of(
                  ref = refs.companyName,
                  label = Some(t("adm-cust-f-company")),
                  placeholder = Val("Atelier Nova s.r.o."),
                  required = true,
                  error = refs.errors.map(_.get("companyName")),
                  clearable = true,
                  locale = loc
                ),
                TextField.of(
                  ref = refs.vatId,
                  label = Some(t("adm-cust-f-vat")),
                  placeholder = Val("CZ28991125"),
                  error = refs.errors.map(_.get("vatId")),
                  clearable = true,
                  locale = loc
                )
              )
            )
        })
      )

    val roleField: Node =
      div(
        display.contents,
        child <-- refs.segment.map({ seg =>
          if seg.isB2b then
            TextField.of(
              ref = refs.role,
              label = Some(t("adm-cust-f-role")),
              placeholder = Val(if isCs then "Např. nákup" else "e.g. Purchasing"),
              error = refs.errors.map(_.get("contact.roleTitle")),
              clearable = true,
              locale = loc
            )
          else emptyNode
        })
      )

    // Live preview of the ID that an empty "Customer ID" field will produce.
    val idPreview: Node =
      div(
        display.contents,
        child <-- refs.segment
          .combineLatest(refs.companyName)
          .combineLatest(refs.firstName)
          .combineLatest(refs.lastName)
          .combineLatest(refs.email)
          .combineLatest(state.customers)
          .map({ case (((((seg, co), fn), ln), em), all) =>
            val d  = RegisterDraft(segment = seg, companyName = co, contact = ContactDraft(fn, ln, em, "", ""))
            val id = suggestedId(d, all.map(_.id.value).toSet)
            span(
              smallText,
              fontFamily := "monospace",
              if isCs then s"Nepovinné — při prázdném poli se použije $id"
              else s"Optional — leave empty to use $id"
            )
          })
      )

    div(
      stackMd, // 1. Customer type
      segmentBlock,
      child <-- refs.errors.map(errs => if errs.isEmpty then emptyNode else errorSummary(errs.values, lang)),

      // 2. Company (Business / Agency only)
      companyBlock,

      // 3. Primary contact
      div(
        cls := "mp-cust-form-group",
        span(cls := "mp-cust-form-legend", if isCs then "Hlavní kontaktní osoba" else "Primary contact"),
        div(
          cls := "mp-field-row",
          TextField.of(
            ref = refs.firstName,
            label = Some(t("adm-cust-f-first")),
            placeholder = Val("Tereza"),
            required = true,
            error = refs.errors.map(_.get("contact.firstName")),
            clearable = true,
            locale = loc
          ),
          TextField.of(
            ref = refs.lastName,
            label = Some(t("adm-cust-f-last")),
            placeholder = Val("Králová"),
            required = true,
            error = refs.errors.map(_.get("contact.lastName")),
            clearable = true,
            locale = loc
          )
        ),
        div(
          cls := "mp-field-row",
          EmailField.of(
            ref = refs.email,
            label = Some(t("adm-cust-f-email")),
            placeholder = Val("tereza@ateliernova.cz"),
            required = true,
            error = refs.errors.map(_.get("contact.email")),
            clearable = true,
            locale = loc
          ),
          PhoneField.of(
            ref = refs.phone,
            label = Some(t("adm-cust-f-phone")),
            placeholder = Val("+420 601 234 567"),
            error = refs.errors.map(_.get("contact.phone")),
            clearable = true,
            locale = loc
          ),
          roleField
        )
      ),

      // 4. Billing address
      div(
        cls := "mp-cust-form-group",
        span(cls := "mp-cust-form-legend", t("adm-cust-billing")),
        div(
          cls := "mp-field-row",
          TextField.of(
            ref = refs.street,
            label = Some(t("adm-cust-f-street")),
            placeholder = Val("Vinohradská 12"),
            required = true,
            error = refs.errors.map(_.get("billing.street")),
            clearable = true,
            locale = loc
          ),
          TextField.of(
            ref = refs.city,
            label = Some(t("adm-cust-f-city")),
            placeholder = Val("Praha"),
            required = true,
            error = refs.errors.map(_.get("billing.city")),
            clearable = true,
            locale = loc
          )
        ),
        div(
          cls := "mp-field-row",
          TextField.of(
            ref = refs.postalCode,
            label = Some(t("adm-cust-f-postal")),
            placeholder = Val("120 00"),
            required = true,
            error = refs.errors.map(_.get("billing.postalCode")),
            clearable = true,
            locale = loc
          ),
          TextField.of(
            ref = refs.countryCode,
            label = Some(t("adm-cust-f-country")),
            placeholder = Val("CZ"),
            required = true,
            error = refs.errors.map(_.get("billing.countryCode")),
            locale = loc
          )
        )
      ),

      // 5. Customer ID (auto-generated unless overridden)
      div(
        stackSm,
        TextField.of(
          ref = refs.customId,
          label = Some(t("adm-cust-f-id")),
          placeholder = Val("cust-…"),
          error = refs.errors.map(_.get("customId")),
          clearable = true,
          locale = loc
        ),
        idPreview
      ),
      div(
        cls := "mp-cust-form-actions",
        button(
          cls := "mp-btn mp-btn-primary mp-btn-sm",
          onClick.run(submit),
          Icons(Icon.Check, 14),
          t("adm-cust-create-submit")
        ),
        button(cls := "mp-btn mp-btn-ghost mp-btn-sm", onClick.run(refs.reset *> onCancel), t("adm-cat-cancel"))
      )
    )
  end render

end CustomerCreateForm
