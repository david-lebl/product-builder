package mpbuilder.admin.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.admin.state.BackofficeState
import mpbuilder.identity.{CreateStaffCmd, EmployeeRole}
import mpbuilder.ordering.{BankAccountConfig, CourierServiceOption, DeliveryOptionId, ShopPickupLocation}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.TabBar
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Staff Directory (Admin) & Store Delivery / Bank Transfer QR Settings (Manager | Admin). */
object StaffSettingsView:

  private enum Tab:
    case Staff, Delivery, Bank

  def render(state: BackofficeState): IO[UI] =
    for
      tabRef <- Ref.init[Tab](Tab.Staff)
      // New staff refs
      stNameRef  <- Ref.init("")
      stEmailRef <- Ref.init("")
      stPassRef  <- Ref.init("staff1234")
      stRoleRef  <- Ref.init[EmployeeRole](EmployeeRole.Operator)
      // Pickup location refs
      pkIdRef     <- Ref.init("")
      pkNameEnRef <- Ref.init("")
      pkNameCsRef <- Ref.init("")
      pkAddrRef   <- Ref.init("")
      // Courier refs
      crIdRef     <- Ref.init("")
      crNameEnRef <- Ref.init("")
      crNameCsRef <- Ref.init("")
      crCurRef    <- Ref.init[Currency](Currency.CZK)
      crFeeRef    <- Ref.init("149")
      crFreeRef   <- Ref.init("2500")
      // Bank account refs
      bkCurRef    <- Ref.init[Currency](Currency.CZK)
      bkIbanRef   <- Ref.init("")
      bkBicRef    <- Ref.init("")
      bkHolderRef <- Ref.init("")
    yield
      val combined =
        tabRef
          .combineLatest(state.staffMembers)
          .combineLatest(state.deliverySettings)
          .combineLatest(state.auth)
          .combineLatest(state.i18n.language)

      combined.render { case ((((activeTab, staffList), delivOpt), authOpt), lang) =>
        val isCs      = lang == Language.Cs
        val canManage = state.canManage(authOpt)
        val isAdmin   = state.isAdmin(authOpt)

        val tabs = List(
          TabBar.TabItem(Tab.Staff, if isCs then "Zaměstnanci" else "Staff Directory", Some(staffList.size)),
          TabBar.TabItem(
            Tab.Delivery,
            if isCs then "Odběr a dopravci" else "Pickup & Couriers",
            delivOpt.map(_.pickupLocations.size)
          ),
          TabBar.TabItem(
            Tab.Bank,
            if isCs then "Bankovní QR účty" else "Bank QR Accounts",
            delivOpt.map(_.bankAccounts.size)
          )
        )

        div(
          cls   := "mp-stack-md",
          width := "100%",
          div(
            cls := "mp-stack-xs",
            h1(margin := "0px", fontSize := "24px", fontWeight := ("800"), color := ink, state.i18n.t("adm-set-title")),
            p(cls := "mp-muted", margin := "0px", state.i18n.t("adm-set-subtitle"))
          ),
          TabBar.render[Tab](
            items = tabs,
            active = activeTab,
            onSelect = t => tabRef.set(t)
          ),
          (activeTab match
            case Tab.Staff =>
              div(
                cls := "mp-stack-md",
                if !isAdmin then
                  alertBanner(
                    BadgeTone.Amber,
                    span("Admin Role Required"),
                    List(if lang == Language.Cs then "Zakládání zaměstnanců a změna rolí vyžaduje roli Admin."
                    else "Staff creation and role management require the Admin role.")
                  )
                else
                  div(
                    cls := "mp-card",
                    h2(cls := "mp-section-title", margin := "0px", state.i18n.t("adm-set-staff-add")),
                    div(
                      cls := "mp-field-row",
                      div(
                        cls := "mp-field",
                        label(cls := "mp-label", "Display Name"),
                        input(
                          cls := "mp-input",
                          placeholder.bind("Lukáš Novotný"),
                          bindValue(stNameRef),
                          onInput.mapToValue.runWith(v => stNameRef.set(v))
                        )
                      ),
                      div(
                        cls := "mp-field",
                        label(cls := "mp-label", "Work Email"),
                        input(
                          tpe := "email",
                          cls := "mp-input",
                          placeholder.bind("lukas@printshop.cz"),
                          bindValue(stEmailRef),
                          onInput.mapToValue.runWith(v => stEmailRef.set(v))
                        )
                      ),
                      div(
                        cls := "mp-field",
                        label(cls := "mp-label", "Initial Password"),
                        input(
                          cls := "mp-input",
                          bindValue(stPassRef),
                          onInput.mapToValue.runWith(v => stPassRef.set(v))
                        )
                      ),
                      div(
                        cls := "mp-field",
                        label(cls := "mp-label", "Primary Role"),
                        stRoleRef.render { r =>
                          select(
                            cls := "mp-input",
                            bindValue(r.toString),
                            onChange.mapToValue.runWith(v =>
                              EmployeeRole.values.find(_.toString == v).map(stRoleRef.set).getOrElse(IO.unit)
                            ),
                            EmployeeRole.values.toList
                              .map(x => option(bindValue(x.toString), selected.bind(x == r), x.toString))
                          )
                        }
                      )
                    ),
                    div(
                      cls := "mp-row-sm",
                      button(
                        cls := "mp-btn mp-btn-primary mp-btn-sm",
                        onClick.run({
                          for
                            name <- stNameRef.get.map(_.trim)
                            em   <- stEmailRef.get.map(_.trim)
                            pw   <- stPassRef.get
                            role <- stRoleRef.get
                            _    <- (
                              EmailAddress(em).toEither,
                              NonEmptyString(name).toEither,
                              NonEmptyString(pw).toEither
                            ) match
                              case (Left(e), _, _) => state.errorBanner.set(Some(e.mkString(", ")))
                              case (_, Left(e), _) => state.errorBanner.set(Some(e.mkString(", ")))
                              case (_, _, Left(e)) => state.errorBanner.set(Some(e.mkString(", ")))
                              case (Right(email), Right(dn), Right(pass)) =>
                                val empId = EmployeeId.unsafe(s"emp-${em.takeWhile(_ != '@').toLowerCase}")
                                state
                                  .createStaffMember(CreateStaffCmd(empId, dn, email, Set(role), pass))
                                  .flatMap(_ => stNameRef.set(""))
                                  .flatMap(_ => stEmailRef.set(""))
                          yield ()
                        }),
                        state.i18n.t("adm-set-staff-add")
                      )
                    )
                  )
                ,
                div(
                  cls := "mp-card",
                  if staffList.isEmpty then
                    span(
                      cls := "mp-muted",
                      if lang == Language.Cs then "Seznam zaměstnanců je dostupný pro role Manager a Admin."
                      else "Staff directory is visible to Manager and Admin roles."
                    )
                  else
                    div(
                      cls := "mp-stack-sm",
                      staffList.sortBy(_.employeeId.value).map { emp =>
                        div(
                          cls             := "mp-row-between",
                          flexWrap        := "wrap",
                          padding         := "12px",
                          borderRadius    := "10px",
                          backgroundColor := surfaceAlt,
                          border          := s"1px solid ${Palette.borderDefault}",
                          div(
                            cls := "mp-stack-xs",
                            div(
                              cls      := "mp-row-sm",
                              flexWrap := "wrap",
                              span(fontWeight := ("700"), color := ink, emp.displayName.value),
                              badge(emp.employeeId.value, BadgeTone.Neutral),
                              badge(
                                if emp.isActive then "Active" else "Inactive",
                                if emp.isActive then BadgeTone.Emerald else BadgeTone.Rose
                              )
                            ),
                            span(cls := "mp-small", emp.email.value),
                            div(
                              cls := "mp-row-wrap",
                              EmployeeRole.values.toList.map { r =>
                                val has = emp.roles.contains(r)
                                if isAdmin then
                                  button(
                                    cls      := (if has then "mp-pill-active" else "mp-pill"),
                                    padding  := "3px 10px",
                                    fontSize := "11px",
                                    onClick.run({
                                      val next = if has then emp.roles - r else emp.roles + r
                                      state.updateStaffRoles(emp.employeeId, next)
                                    }),
                                    r.toString
                                  )
                                else if has then badge(r.toString, BadgeTone.Brand)
                                else UI.empty
                              }
                            )
                          ),
                          if isAdmin then
                            button(
                              cls := (if emp.isActive then "mp-btn mp-btn-danger mp-btn-sm"
                                      else "mp-btn mp-btn-primary mp-btn-sm"),
                              onClick.run(state.setStaffActive(emp.employeeId, !emp.isActive)),
                              if emp.isActive then state.i18n.t("adm-set-staff-deactivate")
                              else state.i18n.t("adm-set-staff-activate")
                            )
                          else UI.empty
                        )
                      }
                    )
                )
              )

            case Tab.Delivery =>
              delivOpt match
                case None     => div(cls := "mp-card", span(cls := "mp-muted", "Loading settings..."))
                case Some(ds) =>
                  div(
                    cls := "mp-stack-md", // Pickup Locations
                    div(
                      cls := "mp-card",
                      h2(
                        cls    := "mp-section-title",
                        margin := "0px",
                        if lang == Language.Cs then "Odběrná místa" else "Shop Pickup Locations"
                      ),
                      if canManage then
                        div(
                          cls := "mp-stack-sm",
                          div(
                            cls := "mp-field-row",
                            textField("Location ID", "shop-ostrava", pkIdRef),
                            textField("Name (EN)", "Ostrava Pick-Up Point", pkNameEnRef),
                            textField("Name (CS)", "Výdejna Ostrava", pkNameCsRef),
                            textField("Address", "Nádražní 15, Ostrava", pkAddrRef)
                          ),
                          div(
                            cls := "mp-row-sm",
                            button(
                              cls := "mp-btn mp-btn-primary mp-btn-sm",
                              onClick.run({
                                for
                                  id   <- pkIdRef.get.map(_.trim)
                                  en   <- pkNameEnRef.get.map(_.trim)
                                  cs   <- pkNameCsRef.get.map(_.trim)
                                  addr <- pkAddrRef.get.map(_.trim)
                                  _    <-
                                    if id.isEmpty || en.isEmpty || addr.isEmpty then
                                      state.errorBanner.set(Some("Location ID, Name, and Address are required."))
                                    else
                                      val loc = ShopPickupLocation(
                                        id = DeliveryOptionId.unsafe(id),
                                        name = LocalizedString(en, if cs.nonEmpty then cs else en),
                                        address = LocalizedString(addr, addr),
                                        openingHours = Some(LocalizedString("Mon–Fri 8:00–17:00", "Po–Pá 8:00–17:00")),
                                        isActive = true
                                      )
                                      state
                                        .upsertPickupLocation(loc)
                                        .flatMap(_ => pkIdRef.set(""))
                                        .flatMap(_ => pkNameEnRef.set(""))
                                        .flatMap(_ => pkNameCsRef.set(""))
                                        .flatMap(_ => pkAddrRef.set(""))
                                yield ()
                              }),
                              state.i18n.t("adm-set-pickup-add")
                            )
                          )
                        )
                      else UI.empty,
                      div(
                        cls := "mp-stack-sm",
                        ds.pickupLocations.map { loc =>
                          div(
                            cls             := "mp-row-between",
                            flexWrap        := "wrap",
                            padding         := "12px",
                            borderRadius    := "10px",
                            backgroundColor := surfaceAlt,
                            border          := s"1px solid ${Palette.borderDefault}",
                            div(
                              cls := "mp-stack-xs",
                              div(
                                cls := "mp-row-sm",
                                span(fontWeight := ("700"), color := ink, loc.name(lang)),
                                badge(loc.id.value, BadgeTone.Neutral)
                              ),
                              span(cls := "mp-small", loc.address(lang))
                            ),
                            if canManage then
                              button(
                                cls := "mp-btn mp-btn-danger mp-btn-sm",
                                onClick.run(state.deletePickupLocation(loc.id)),
                                state.i18n.t("adm-cat-delete")
                              )
                            else UI.empty
                          )
                        }
                      )
                    ), // Courier Options
                    div(
                      cls := "mp-card",
                      h2(
                        cls    := "mp-section-title",
                        margin := "0px",
                        if lang == Language.Cs then "Kurýrní dopravci" else "Courier Services"
                      ),
                      if canManage then
                        div(
                          cls := "mp-stack-sm",
                          div(
                            cls := "mp-field-row",
                            textField("Courier ID", "courier-ppl-czk", crIdRef),
                            textField("Name (EN)", "PPL Parcel CZ", crNameEnRef),
                            textField("Name (CS)", "PPL Balík ČR", crNameCsRef),
                            div(
                              cls := "mp-field",
                              label(cls := "mp-label", "Currency"),
                              crCurRef.render { c =>
                                select(
                                  cls := "mp-input",
                                  bindValue(c.toString),
                                  onChange.mapToValue.runWith(v =>
                                    Currency.values.find(_.toString == v).map(crCurRef.set).getOrElse(IO.unit)
                                  ),
                                  List(Currency.CZK, Currency.USD)
                                    .map(x => option(bindValue(x.toString), selected.bind(x == c), x.toString))
                                )
                              }
                            ),
                            textField("Fee Net", "149", crFeeRef),
                            textField("Free Over Net", "2500", crFreeRef)
                          ),
                          div(
                            cls := "mp-row-sm",
                            button(
                              cls := "mp-btn mp-btn-primary mp-btn-sm",
                              onClick.run({
                                for
                                  id    <- crIdRef.get.map(_.trim)
                                  en    <- crNameEnRef.get.map(_.trim)
                                  cs    <- crNameCsRef.get.map(_.trim)
                                  cur   <- crCurRef.get
                                  feeS  <- crFeeRef.get.map(_.trim)
                                  freeS <- crFreeRef.get.map(_.trim)
                                  _     <-
                                    if id.isEmpty || en.isEmpty then
                                      state.errorBanner.set(Some("Courier ID and Name are required."))
                                    else
                                      val fee  = scala.util.Try(BigDecimal(feeS)).getOrElse(BigDecimal(149))
                                      val free =
                                        scala.util.Try(BigDecimal(freeS)).toOption.filter(_ > 0).map(Money.apply)
                                      val opt = CourierServiceOption(
                                        id = DeliveryOptionId.unsafe(id),
                                        name = LocalizedString(en, if cs.nonEmpty then cs else en),
                                        estimatedDelivery = LocalizedString("1–2 business days", "1–2 pracovní dny"),
                                        feeNet = Money(fee),
                                        currency = cur,
                                        taxRate = TaxRate.czStandard,
                                        freeShippingThresholdNet = free
                                      )
                                      state
                                        .upsertCourierOption(opt)
                                        .flatMap(_ => crIdRef.set(""))
                                        .flatMap(_ => crNameEnRef.set(""))
                                        .flatMap(_ => crNameCsRef.set(""))
                                yield ()
                              }),
                              state.i18n.t("adm-set-courier-add")
                            )
                          )
                        )
                      else UI.empty,
                      div(
                        cls := "mp-stack-sm",
                        ds.couriersByCurrency.toList.sortBy(_._1.toString).flatMap { case (cur, opts) =>
                          opts.map { o =>
                            div(
                              cls             := "mp-row-between",
                              flexWrap        := "wrap",
                              padding         := "12px",
                              borderRadius    := "10px",
                              backgroundColor := surfaceAlt,
                              border          := s"1px solid ${Palette.borderDefault}",
                              div(
                                cls := "mp-stack-xs",
                                div(
                                  cls      := "mp-row-sm",
                                  flexWrap := "wrap",
                                  span(fontWeight := ("700"), color := ink, o.name(lang)),
                                  badge(cur.toString, BadgeTone.Brand),
                                  badge(formatMoney(o.feeNet, cur, lang), BadgeTone.Neutral),
                                  o.freeShippingThresholdNet
                                    .map(f => badge(s"Free > ${formatMoney(f, cur, lang)}", BadgeTone.Emerald))
                                    .getOrElse(UI.empty)
                                ),
                                span(cls := "mp-small", s"${o.id.value} · ${o.estimatedDelivery(lang)}")
                              ),
                              if canManage then
                                button(
                                  cls := "mp-btn mp-btn-danger mp-btn-sm",
                                  onClick.run(state.deleteCourierOption(cur, o.id)),
                                  state.i18n.t("adm-cat-delete")
                                )
                              else UI.empty
                            )
                          }
                        }
                      )
                    )
                  )

            case Tab.Bank =>
              delivOpt match
                case None     => div(cls := "mp-card", span(cls := "mp-muted", "Loading bank accounts..."))
                case Some(ds) =>
                  div(
                    cls := "mp-stack-md",
                    if canManage then
                      div(
                        cls := "mp-card",
                        h2(cls := "mp-section-title", margin := "0px", state.i18n.t("adm-set-bank-save")),
                        div(
                          cls := "mp-field-row",
                          div(
                            cls := "mp-field",
                            label(cls := "mp-label", "Currency"),
                            bkCurRef.render { c =>
                              select(
                                cls := "mp-input",
                                bindValue(c.toString),
                                onChange.mapToValue.runWith(v =>
                                  Currency.values.find(_.toString == v).map(bkCurRef.set).getOrElse(IO.unit)
                                ),
                                List(Currency.CZK, Currency.USD, Currency.EUR)
                                  .map(x => option(bindValue(x.toString), selected.bind(x == c), x.toString))
                              )
                            }
                          ),
                          textField("IBAN", "CZ6508000000192000145399", bkIbanRef),
                          textField("BIC / SWIFT", "GIBACZPX", bkBicRef),
                          textField("Account Holder", "PrintCraft Studio s.r.o.", bkHolderRef)
                        ),
                        div(
                          cls := "mp-row-sm",
                          button(
                            cls := "mp-btn mp-btn-primary mp-btn-sm",
                            onClick.run({
                              for
                                cur    <- bkCurRef.get
                                iban   <- bkIbanRef.get.map(_.trim)
                                bic    <- bkBicRef.get.map(_.trim)
                                holder <- bkHolderRef.get.map(_.trim)
                                _      <-
                                  if iban.isEmpty || holder.isEmpty then
                                    state.errorBanner.set(Some("IBAN and Account Holder are required."))
                                  else
                                    val acc = BankAccountConfig(
                                      iban = NonEmptyString.unsafe(iban),
                                      bic = NonEmptyString(bic).toOption,
                                      accountHolder = NonEmptyString.unsafe(holder)
                                    )
                                    state.upsertBankAccount(cur, acc)
                              yield ()
                            }),
                            state.i18n.t("adm-set-bank-save")
                          )
                        )
                      )
                    else UI.empty,
                    div(
                      cls := "mp-card",
                      div(
                        cls := "mp-stack-sm",
                        ds.bankAccounts.toList.sortBy(_._1.toString).map { case (cur, acc) =>
                          div(
                            cls             := "mp-row-between",
                            flexWrap        := "wrap",
                            padding         := "12px",
                            borderRadius    := "10px",
                            backgroundColor := surfaceAlt,
                            border          := s"1px solid ${Palette.borderDefault}",
                            div(
                              cls := "mp-stack-xs",
                              div(
                                cls := "mp-row-sm",
                                badge(cur.toString, BadgeTone.Brand),
                                span(fontWeight := ("700"), color := ink, acc.accountHolder.value)
                              ),
                              span(
                                cls := "mp-small",
                                s"IBAN: ${acc.iban.value}${acc.bic.map(b => s" · BIC: ${b.value}").getOrElse("")}"
                              )
                            ),
                            if canManage then
                              button(
                                cls := "mp-btn mp-btn-secondary mp-btn-sm",
                                onClick.run(
                                  bkCurRef
                                    .set(cur)
                                    .flatMap(_ => bkIbanRef.set(acc.iban.value))
                                    .flatMap(_ => bkBicRef.set(acc.bic.map(_.value).getOrElse("")))
                                    .flatMap(_ => bkHolderRef.set(acc.accountHolder.value))
                                ),
                                state.i18n.t("adm-cat-edit")
                              )
                            else UI.empty
                          )
                        }
                      )
                    )
                  )
          )
        )
      }

  private def textField(lbl: String, ph: String, ref: Ref[String]): UI =
    div(
      cls := "mp-field",
      label(cls := "mp-label", lbl),
      input(cls := "mp-input", placeholder.bind(ph), bindValue(ref), onInput.mapToValue.runWith(v => ref.set(v)))
    )
