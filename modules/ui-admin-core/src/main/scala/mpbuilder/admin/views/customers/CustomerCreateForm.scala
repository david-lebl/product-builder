package mpbuilder.admin.views.customers

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.components.{AresAutofill, Controls, Icons}
import mpbuilder.ui.components.AresAutofill.AresStatus
import mpbuilder.ui.components.Icons.Icon
import mpbuilder.ui.theme.AppTheme.*
import mpbuilder.ui.theme.AppTheme.Palette.*

/** Customer registration form (rendered in the DataTable create pane).
  *
  * Rendering model: the form tree is static, every input is bound to its own `SignalRef[String]` (`.value(ref)` +
  * `.onInput(ref.set)`), and only small regions are reactive — the segment-dependent blocks, ARES lookup status,
  * per-field error messages and the generated-ID preview. Typing therefore never re-renders the form.
  *
  * For B2B segments (Business / Agency), IČO and DIČ appear first inside an ARES autofill strip so staff can enter
  * either identifier and populate the legal name, canonical IČO/DIČ and billing address in one click (or Enter).
  */
private[views] object CustomerCreateForm:

  final class Refs(
      val segment: SignalRef[CustomerSegment],
      val companyName: SignalRef[String],
      val regNo: SignalRef[String],
      val vatId: SignalRef[String],
      val firstName: SignalRef[String],
      val lastName: SignalRef[String],
      val email: SignalRef[String],
      val phone: SignalRef[String],
      val role: SignalRef[String],
      val street: SignalRef[String],
      val city: SignalRef[String],
      val postalCode: SignalRef[String],
      val countryCode: SignalRef[String],
      val customId: SignalRef[String],
      val errors: SignalRef[Errors],
      val busy: SignalRef[Boolean],
      val aresStatus: SignalRef[AresStatus],
      val lastEditedIsIco: SignalRef[Boolean],
  ):
    private def texts: List[SignalRef[String]] =
      List(companyName, regNo, vatId, firstName, lastName, email, phone, role, street, city, postalCode, customId)

    def draft: RegisterDraft < Sync =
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
        customId = id,
      )

    /** Looks up the company in ARES using the entered IČO or DIČ and fills company name, IČO, DIČ and billing address. */
    def autofillFromAres(state: BackofficeState, lang: Language, overrideId: Option[String] = None): Unit < Async =
      aresStatus.get.flatMap {
        case AresStatus.Loading => Kyo.unit
        case _ =>
          for
            ico       <- regNo.get
            dic       <- vatId.get
            preferIco <- lastEditedIsIco.get
            queryOpt   = overrideId.map(_.trim).filter(_.nonEmpty).orElse(AresAutofill.pickIdentifier(ico, dic, preferIco))
            _ <- (queryOpt match
                   case None =>
                     aresStatus.set(AresStatus.Error(AresAutofill.emptyIdentifierMessage(lang)))
                   case Some(query) =>
                     for
                       _   <- aresStatus.set(AresStatus.Loading)
                       res <- state.lookupCompanyByIdentifier(query)
                       _ <- (res match
                              case Right(entry) =>
                                for
                                  _ <- companyName.set(entry.legalName.value)
                                  _ <- regNo.set(entry.registrationNumber.value)
                                  _ <- vatId.set(entry.vatId.map(_.value).getOrElse(""))
                                  _ <- street.set(entry.billingAddress.street.value)
                                  _ <- city.set(entry.billingAddress.city.value)
                                  _ <- postalCode.set(entry.billingAddress.postalCode.value)
                                  _ <- countryCode.set(entry.billingAddress.countryCode.value)
                                  _ <- errors
                                         .updateAndGet(
                                           _ -- Set(
                                             "companyName",
                                             "regNo",
                                             "vatId",
                                             "billing.street",
                                             "billing.city",
                                             "billing.postalCode",
                                             "billing.countryCode",
                                           )
                                         )
                                         .unit
                                  _ <- aresStatus.set(AresStatus.Found(AresAutofill.foundSummary(entry, lang)))
                                yield ()
                              case Left(err) =>
                                aresStatus.set(AresStatus.Error(AresAutofill.errorMessage(err, lang)))
                            ): Unit < Async
                     yield ()
                 ): Unit < Async
          yield ()
      }

    def reset: Unit < Sync =
      for
        _ <- Kyo.foreachDiscard(texts)(_.set(""))
        _ <- segment.set(CustomerSegment.Business)
        _ <- countryCode.set("CZ")
        _ <- errors.set(Map.empty)
        _ <- busy.set(false)
        _ <- aresStatus.set(AresStatus.Idle)
        _ <- lastEditedIsIco.set(true)
      yield ()
  end Refs

  object Refs:
    def make: Refs < Sync =
      for
        seg  <- Signal.initRef[CustomerSegment](CustomerSegment.Business)
        co   <- Signal.initRef("")
        reg  <- Signal.initRef("")
        vat  <- Signal.initRef("")
        fn   <- Signal.initRef("")
        ln   <- Signal.initRef("")
        em   <- Signal.initRef("")
        ph   <- Signal.initRef("")
        rl   <- Signal.initRef("")
        st   <- Signal.initRef("")
        ci   <- Signal.initRef("")
        pc   <- Signal.initRef("")
        cc   <- Signal.initRef("CZ")
        id   <- Signal.initRef("")
        err  <- Signal.initRef[Errors](Map.empty)
        bsy  <- Signal.initRef(false)
        ares <- Signal.initRef[AresStatus](AresStatus.Idle)
        pref <- Signal.initRef(true)
      yield Refs(seg, co, reg, vat, fn, ln, em, ph, rl, st, ci, pc, cc, id, err, bsy, ares, pref)
  end Refs

  def render(
      state: BackofficeState,
      refs: Refs,
      lang: Language,
      onCreated: CustomerId => Unit < Async,
      onCancel: Unit < Async,
  ): UI =
    val isCs = lang == Language.Cs
    def t(k: String): UI = span(state.i18n.t(k))

    /** Input bound to `ref`, with required marker, optional input side-effect / Enter handler, and reactive error. */
    def boundField(
        lbl: UI,
        ref: SignalRef[String],
        key: String,
        required: Boolean = false,
        placeholder: String = "",
        kind: FieldKind = FieldKind.Text,
        hint: Option[String] = None,
        onInputAfter: String => Unit < Async = _ => Kyo.unit,
        onEnter: Option[Unit < Async] = None,
    ): UI =
      val handleInput: String => Unit < Async = v => ref.set(v).andThen(onInputAfter(v))
      val baseControl: UI = kind match
        case FieldKind.Email  => emailInput.cssClass("mp-input").value(ref).placeholder(placeholder).onInput(handleInput)
        case FieldKind.Phone  => telInput.cssClass("mp-input").value(ref).placeholder(placeholder).onInput(handleInput)
        case FieldKind.Number => numberInput.cssClass("mp-input").value(ref).placeholder(placeholder).onInput(handleInput)
        case FieldKind.Text =>
          val inp = input.cssClass("mp-input").value(ref).placeholder(placeholder).onInput(handleInput)
          onEnter match
            case Some(action) =>
              inp.onKeyDown(ev => (if ev.key == UI.Keyboard.Enter then action else Kyo.unit): Unit < Async)
            case None => inp
      div.cssClass("mp-field")(
        label(
          lbl,
          if required then span(" *").cssClass("mp-field-required") else UI.empty,
        ).style(smallText.fontWeight(FontWeight.w600).color(inkSecondary)),
        baseControl,
        refs.errors.render { errs =>
          errs.get(key) match
            case Some(msg) => span(msg).cssClass("mp-field-error")
            case None      => hint.map(h => span(h).style(smallText)).getOrElse(UI.empty)
        },
      )

    val submit: Unit < Async =
      refs.busy.get.flatMap { busy =>
        if busy then Kyo.unit
        else
          for
            d    <- refs.draft
            all  <- state.customers.get
            ids   = all.map(_.id.value).toSet
            errs  = validateRegister(d, ids, emailOwners(all, except = None), isCs)
            _    <- refs.errors.set(errs)
            _ <-
              (
                if errs.nonEmpty then Kyo.unit
                else
                  for
                    _   <- refs.busy.set(true)
                    res <- state.registerCustomer(registerCmd(d, ids))
                    _   <- refs.busy.set(false)
                    _ <- (res match
                           case Some(id) => refs.reset.andThen(onCreated(id))
                           case None     => Kyo.unit
                         ): Unit < Async
                  yield ()
              ): Unit < Async
          yield ()
      }

    val segmentBlock: UI =
      refs.segment.render { seg =>
        val b2b = isB2B(seg)
        div.style(stackSm)(
          span(t("adm-cust-f-segment")).style(labelStyle),
          Controls.segmented[CustomerSegment](
            options = List(CustomerSegment.Business, CustomerSegment.Agency, CustomerSegment.Individual).map(s => s -> span(segmentLabel(s, lang))),
            current = seg,
            onSelect = s => refs.segment.set(s),
            fullWidth = true,
            ariaLabel = if isCs then "Typ zákazníka" else "Customer type",
          ),
          div.cssClass("mp-cust-inline-note")(
            Icons(Icon.Info, 14),
            span(
              if b2b then
                if isCs then "Firemní účet začíná ve stavu „Čeká na schválení“. Po schválení lze nastavit fakturu se splatností."
                else "Business accounts start as Pending approval. Once approved you can grant invoice terms."
              else if isCs then "Účet jednotlivce je aktivní ihned, platí vždy předem."
              else "Individual accounts are active immediately and always pay upfront.",
            ),
          ),
        )
      }

    val companyBlock: UI =
      refs.segment.render { seg =>
        if !isB2B(seg) then UI.empty
        else
          div.cssClass("mp-cust-form-group")(
            span(t("adm-cust-sec-company")).cssClass("mp-cust-form-legend"),
            // ARES autofill strip first: enter IČO or DIČ to populate company name & billing address
            div.cssClass("mp-ares-box")(
              div.cssClass("mp-ares-head")(
                Icons(Icon.Sparkles, 14),
                span(t("adm-cust-ares-hint")),
              ),
              div.cssClass("mp-ares-row")(
                boundField(
                  t("adm-cust-f-regno"),
                  refs.regNo,
                  "regNo",
                  required = true,
                  placeholder = "27082440",
                  onInputAfter = _ => refs.lastEditedIsIco.set(true),
                  onEnter = Some(refs.regNo.get.flatMap(v => refs.autofillFromAres(state, lang, Some(v)))),
                ),
                boundField(
                  t("adm-cust-f-vat"),
                  refs.vatId,
                  "vatId",
                  placeholder = "CZ27082440",
                  onInputAfter = _ => refs.lastEditedIsIco.set(false),
                  onEnter = Some(refs.vatId.get.flatMap(v => refs.autofillFromAres(state, lang, Some(v)))),
                ),
                refs.aresStatus.render { st =>
                  val loading = st == AresStatus.Loading
                  button
                    .cssClass("mp-btn mp-btn-secondary mp-ares-action")
                    .disabled(loading)
                    .onClick(refs.autofillFromAres(state, lang))(
                      Icons(Icon.Search, 14),
                      if loading then t("adm-cust-ares-loading") else t("adm-cust-ares-btn"),
                    )
                },
              ),
              refs.aresStatus.render(AresAutofill.statusView(_, lang)),
            ),
            div.cssClass("mp-field-row")(
              boundField(t("adm-cust-f-company"), refs.companyName, "companyName", required = true, placeholder = "Atelier Nova s.r.o."),
            ),
          )
      }

    val roleField: UI =
      refs.segment.render { seg =>
        if isB2B(seg) then boundField(t("adm-cust-f-role"), refs.role, "contact.roleTitle", placeholder = if isCs then "Např. nákup" else "e.g. Purchasing")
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
            if isCs then s"Nepovinné — při prázdném poli se použije $id"
            else s"Optional — leave empty to use $id",
          ).style(smallText.fontFamily(FontFamily.Monospace))
        }

    div.style(stackMd)(
      // 1. Customer type
      segmentBlock,
      refs.errors.render(errs => if errs.isEmpty then UI.empty else errorSummary(errs.values, lang)),

      // 2. Company & ARES autofill (Business / Agency only — IČO/DIČ first so the rest autofills)
      companyBlock,

      // 3. Billing address (placed right below Company so ARES-populated fields are immediately visible)
      div.cssClass("mp-cust-form-group")(
        span(t("adm-cust-billing")).cssClass("mp-cust-form-legend"),
        div.cssClass("mp-field-row")(
          boundField(t("adm-cust-f-street"), refs.street, "billing.street", required = true, placeholder = "Vinohradská 12"),
          boundField(t("adm-cust-f-city"), refs.city, "billing.city", required = true, placeholder = "Praha"),
        ),
        div.cssClass("mp-field-row")(
          boundField(t("adm-cust-f-postal"), refs.postalCode, "billing.postalCode", required = true, placeholder = "120 00"),
          boundField(t("adm-cust-f-country"), refs.countryCode, "billing.countryCode", required = true, placeholder = "CZ"),
        ),
      ),

      // 4. Primary contact
      div.cssClass("mp-cust-form-group")(
        span(if isCs then "Hlavní kontaktní osoba" else "Primary contact").cssClass("mp-cust-form-legend"),
        div.cssClass("mp-field-row")(
          boundField(t("adm-cust-f-first"), refs.firstName, "contact.firstName", required = true, placeholder = "Tereza"),
          boundField(t("adm-cust-f-last"), refs.lastName, "contact.lastName", required = true, placeholder = "Králová"),
        ),
        div.cssClass("mp-field-row")(
          boundField(t("adm-cust-f-email"), refs.email, "contact.email", required = true, kind = FieldKind.Email, placeholder = "tereza@ateliernova.cz"),
          boundField(t("adm-cust-f-phone"), refs.phone, "contact.phone", kind = FieldKind.Phone, placeholder = "+420 601 234 567"),
          roleField,
        ),
      ),

      // 5. Customer ID (auto-generated unless overridden)
      div.style(stackSm)(
        boundField(t("adm-cust-f-id"), refs.customId, "customId", placeholder = "cust-…"),
        idPreview,
      ),
      div.cssClass("mp-cust-form-actions")(
        button.cssClass("mp-btn mp-btn-primary mp-btn-sm").onClick(submit)(Icons(Icon.Check, 14), t("adm-cust-create-submit")),
        button.cssClass("mp-btn mp-btn-ghost mp-btn-sm").onClick(refs.reset.andThen(onCancel))(t("adm-cat-cancel")),
      ),
    )
  end render

end CustomerCreateForm
