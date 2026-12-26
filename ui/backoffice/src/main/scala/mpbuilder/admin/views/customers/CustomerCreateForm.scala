package mpbuilder.admin.views.customers

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{FieldIssue, FieldPort}
import mpbuilder.ui.kit.state.Ref
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Controls, Icons}
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Customer registration form (rendered in the DataTable create pane).
  *
  * Rendering model: the form tree is static, every input is bound to its own `Ref[String]` (`.value(ref)` +
  * `.onInput(ref.set)`), and only small regions are reactive — the segment-dependent blocks, per-field error
  * messages and the generated-ID preview. Typing therefore never re-renders the form. Validation (required fields,
  * email format, duplicate email / ID) runs on submit against the customers loaded at that moment; errors then show
  * inline and in a summary box.
  */
private[views] object CustomerCreateForm:

  final class Refs(
      val segment: Ref[CustomerSegment],
      val companyName: Ref[String],
      val regNo: Ref[String],
      val vatId: Ref[String],
      val firstName: Ref[String],
      val lastName: Ref[String],
      val email: Ref[String],
      val phone: Ref[String],
      val role: Ref[String],
      val street: Ref[String],
      val city: Ref[String],
      val postalCode: Ref[String],
      val countryCode: Ref[String],
      val customId: Ref[String],
      val errors: Ref[Errors],
      val busy: Ref[Boolean],
      /** ARES autofill over `regNo`: fills company name, VAT id and the billing address from the registered seat. */
      val companyLookup: CompanyLookup.Controller
  ):
    private def texts: List[Ref[String]] =
      List(companyName, regNo, vatId, firstName, lastName, email, phone, role, street, city, postalCode, customId)

    def draft: IO[RegisterDraft] =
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

    def reset: IO[Unit] =
      for
        _ <- texts.traverse_(_.set(""))
        _ <- companyLookup.reset
        _ <- segment.set(CustomerSegment.Business)
        _ <- countryCode.set("CZ")
        _ <- errors.set(Map.empty)
        _ <- busy.set(false)
      yield ()
  end Refs

  object Refs:
    def make(lookup: CompanyLookup.Lookup): IO[Refs] =
      for
        seg <- Ref.init[CustomerSegment](CustomerSegment.Business)
        co  <- Ref.init("")
        reg <- Ref.init("")
        vat <- Ref.init("")
        fn  <- Ref.init("")
        ln  <- Ref.init("")
        em  <- Ref.init("")
        ph  <- Ref.init("")
        rl  <- Ref.init("")
        st  <- Ref.init("")
        ci  <- Ref.init("")
        pc  <- Ref.init("")
        cc  <- Ref.init("CZ")
        id  <- Ref.init("")
        err <- Ref.init[Errors](Map.empty)
        bsy <- Ref.init(false)
        ctl = CompanyLookup.Controller.over(
          FieldPort.of("customer-ico", reg.signal, err.signal.map(_.get("regNo").map(FieldIssue.Message(_))))(reg.set)
        )(
          lookup,
          (c: RegisteredCompany) =>
            for
              _ <- co.set(c.legalName.value)
              _ <- vat.set(c.vatId.map(_.value).getOrElse(""))
              _ <- c.address.toList.traverse_ { a =>
                st.set(a.street.value)
                  .flatMap(_ => ci.set(a.city.value))
                  .flatMap(_ => pc.set(a.postalCode.value))
                  .flatMap(_ => cc.set(a.countryCode.value))
              }
            yield ()
        )
      yield Refs(seg, co, reg, vat, fn, ln, em, ph, rl, st, ci, pc, cc, id, err, bsy, ctl)
  end Refs

  def render(
      state: BackofficeState,
      refs: Refs,
      lang: Language,
      onCreated: CustomerId => IO[Unit],
      onCancel: IO[Unit]
  ): UI =
    val isCs             = lang == Language.Cs
    def t(k: String): UI = span(state.i18n.t(k))

    /** Input bound to `ref`, with required marker and a reactive inline error (or hint). */
    def boundField(
        lbl: UI,
        ref: Ref[String],
        key: String,
        required: Boolean = false,
        placeholder: String = "",
        kind: FieldKind = FieldKind.Text,
        hint: Option[String] = None
    ): UI =
      val control: UI = kind match
        case FieldKind.Email =>
          input(
            tpe := "email",
            cls := "mp-input",
            bindValue(ref),
            L.placeholder.bind(placeholder),
            onInput.mapToValue.runWith(v => ref.set(v))
          )
        case FieldKind.Phone =>
          input(
            tpe := "tel",
            cls := "mp-input",
            bindValue(ref),
            L.placeholder.bind(placeholder),
            onInput.mapToValue.runWith(v => ref.set(v))
          )
        case FieldKind.Number =>
          input(
            tpe := "number",
            cls := "mp-input",
            bindValue(ref),
            L.placeholder.bind(placeholder),
            onInput.mapToValue.runWith(v => ref.set(v))
          )
        case FieldKind.Text =>
          input(
            cls := "mp-input",
            bindValue(ref),
            L.placeholder.bind(placeholder),
            onInput.mapToValue.runWith(v => ref.set(v))
          )
      div(
        cls := "mp-field",
        label(
          cls        := "mp-small",
          fontWeight := ("600"),
          color      := inkSecondary,
          lbl,
          if required then span(cls := "mp-field-required", " *") else UI.empty
        ),
        control,
        refs.errors.render { errs =>
          errs.get(key) match
            case Some(msg) => span(cls := "mp-field-error", msg)
            case None      => hint.map(h => span(cls := "mp-small", h)).getOrElse(UI.empty)
        }
      )

    val submit: IO[Unit] =
      refs.busy.get.flatMap { busy =>
        if busy then IO.unit
        else
          for
            d   <- refs.draft
            all <- state.customers.get
            ids  = all.map(_.id.value).toSet
            errs = validateRegister(d, ids, emailOwners(all, except = None), isCs)
            _ <- refs.errors.set(errs)
            _ <-
              (
                if errs.nonEmpty then IO.unit
                else
                  for
                    _   <- refs.busy.set(true)
                    res <- state.registerCustomer(registerCmd(d, ids))
                    _   <- refs.busy.set(false)
                    _   <- (res match
                      case Some(id) => refs.reset.flatMap(_ => onCreated(id))
                      case None     => IO.unit
                    ): IO[Unit]
                  yield ()
              ): IO[Unit]
          yield ()
      }

    val segmentBlock: UI =
      refs.segment.render { seg =>
        val b2b = seg.isB2b
        div(
          cls := "mp-stack-sm",
          span(cls := "mp-label", t("adm-cust-f-segment")),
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
      }

    val companyBlock: UI =
      refs.segment.render { seg =>
        if !seg.isB2b then UI.empty
        else
          div(
            cls := "mp-cust-form-group",
            span(
              cls := "mp-cust-form-legend",
              t("adm-cust-sec-company")
            ), // IČO first: a registry hit fills the name, VAT id and billing address (all still editable).
            CompanyLookup.field(refs.companyLookup, state.i18n.t("adm-cust-f-regno"))(
              _.required,
              _.placeholder := "28991125"
            )(using state.i18n),
            div(
              cls := "mp-field-row",
              boundField(
                t("adm-cust-f-company"),
                refs.companyName,
                "companyName",
                required = true,
                placeholder = "Atelier Nova s.r.o."
              ),
              boundField(t("adm-cust-f-vat"), refs.vatId, "vatId", placeholder = "CZ28991125")
            )
          )
      }

    val roleField: UI =
      refs.segment.render { seg =>
        if seg.isB2b then
          boundField(
            t("adm-cust-f-role"),
            refs.role,
            "contact.roleTitle",
            placeholder = if isCs then "Např. nákup" else "e.g. Purchasing"
          )
        else UI.empty
      }

    // Live preview of the ID that an empty "Customer ID" field will produce.
    val idPreview: UI =
      refs.segment
        .combineLatest(refs.companyName)
        .combineLatest(refs.firstName)
        .combineLatest(refs.lastName)
        .combineLatest(refs.email)
        .combineLatest(state.customers)
        .render { case (((((seg, co), fn), ln), em), all) =>
          val d  = RegisterDraft(segment = seg, companyName = co, contact = ContactDraft(fn, ln, em, "", ""))
          val id = suggestedId(d, all.map(_.id.value).toSet)
          span(
            cls        := "mp-small",
            fontFamily := monoStack,
            if isCs then s"Nepovinné — při prázdném poli se použije $id"
            else s"Optional — leave empty to use $id"
          )
        }

    div(
      cls := "mp-stack-md", // 1. Customer type
      segmentBlock,
      refs.errors.render(errs =>
        if errs.isEmpty then UI.empty else errorSummary(errs.values, lang)
      ),            // 2. Company (Business / Agency only)
      companyBlock, // 3. Primary contact
      div(
        cls := "mp-cust-form-group",
        span(cls := "mp-cust-form-legend", if isCs then "Hlavní kontaktní osoba" else "Primary contact"),
        div(
          cls := "mp-field-row",
          boundField(
            t("adm-cust-f-first"),
            refs.firstName,
            "contact.firstName",
            required = true,
            placeholder = "Tereza"
          ),
          boundField(t("adm-cust-f-last"), refs.lastName, "contact.lastName", required = true, placeholder = "Králová")
        ),
        div(
          cls := "mp-field-row",
          boundField(
            t("adm-cust-f-email"),
            refs.email,
            "contact.email",
            required = true,
            kind = FieldKind.Email,
            placeholder = "tereza@ateliernova.cz"
          ),
          boundField(
            t("adm-cust-f-phone"),
            refs.phone,
            "contact.phone",
            kind = FieldKind.Phone,
            placeholder = "+420 601 234 567"
          ),
          roleField
        )
      ), // 4. Billing address
      div(
        cls := "mp-cust-form-group",
        span(cls := "mp-cust-form-legend", t("adm-cust-billing")),
        div(
          cls := "mp-field-row",
          boundField(
            t("adm-cust-f-street"),
            refs.street,
            "billing.street",
            required = true,
            placeholder = "Vinohradská 12"
          ),
          boundField(t("adm-cust-f-city"), refs.city, "billing.city", required = true, placeholder = "Praha")
        ),
        div(
          cls := "mp-field-row",
          boundField(
            t("adm-cust-f-postal"),
            refs.postalCode,
            "billing.postalCode",
            required = true,
            placeholder = "120 00"
          ),
          boundField(
            t("adm-cust-f-country"),
            refs.countryCode,
            "billing.countryCode",
            required = true,
            placeholder = "CZ"
          )
        )
      ), // 5. Customer ID (auto-generated unless overridden)
      div(
        cls := "mp-stack-sm",
        boundField(t("adm-cust-f-id"), refs.customId, "customId", placeholder = "cust-…"),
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
        button(
          cls := "mp-btn mp-btn-ghost mp-btn-sm",
          onClick.run(refs.reset.flatMap(_ => onCancel)),
          t("adm-cat-cancel")
        )
      )
    )
  end render

end CustomerCreateForm
