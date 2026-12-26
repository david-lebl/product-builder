package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.BadgeTone
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.KitLabels
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.kit.validation.*
import zio.*

object FormValidationSection:

  private enum AccountPlan derives CanEqual:
    case Starter, Studio, Enterprise

  def render(env: CatalogEnv): Node =
    val fullNameField = FieldModel(
      initial = "",
      validator = env.locale.map { loc =>
        val l = KitLabels.of(loc)
        Validator.required(l) & Validator.minLength(2, l)
      },
      mode = ValidateMode.OnBlurThenLive
    )

    val emailField = FieldModel(
      initial = "",
      validator = env.locale.map { loc =>
        val l = KitLabels.of(loc)
        Validator.required(l) & Validator.email(l)
      },
      mode = ValidateMode.OnBlurThenLive
    )

    val passwordField = FieldModel(
      initial = "",
      validator = env.locale.map { loc =>
        val l = KitLabels.of(loc)
        Validator.required(l) & Validator.minLength(8, l)
      },
      mode = ValidateMode.OnBlurThenLive
    )

    val companyField = FieldModel(
      initial = "",
      validator = env.locale.map { loc =>
        val l = KitLabels.of(loc)
        Validator.minLength(2, l)
      },
      mode = ValidateMode.OnBlurThenLive
    )

    val planField = FieldModel[AccountPlan](
      initial = AccountPlan.Studio,
      mode = ValidateMode.OnBlurThenLive
    )

    val notesField = FieldModel(
      initial = "",
      validator = env.locale.map { loc =>
        val l = KitLabels.of(loc)
        Validator.maxLength(200, l)
      },
      mode = ValidateMode.OnBlurThenLive
    )

    val form = FormModel(fullNameField, emailField, passwordField, companyField, planField, notesField)
    val submitCount = VarRef(0)

    val onSubmit: UIO[Unit] =
      for
        ok  <- form.validateAll
        loc <- env.locale.current
        _   <-
          if ok then
            for
              name <- fullNameField.get
              _    <- submitCount.update(_ + 1)
              _    <- env.toast.show(
                env.tr(s"Account registered for $name!", s"Účet pro $name byl úspěšně zaregistrován!")(loc)
              )
            yield ()
          else
            form.focusFirstInvalid() *> env.toast.show(
              env.tr("Please fix the validation errors below.", "Opravte prosím chyby ve formuláři.")(loc)
            )
      yield ()

    val onReset: UIO[Unit] =
      for
        _   <- form.resetAll
        loc <- env.locale.current
        _   <- env.toast.show(env.tr("Form reset to initial values.", "Formulář byl resetován do výchozího stavu.")(loc))
      yield ()

    div(
      stackLg,
      CatalogUi.demoCard(
        title = env.trNode("Live Registration Form (FieldModel + FormModel + FormLayout)", "Živý registrační formulář (FieldModel + FormModel + FormLayout)"),
        description = Some(
          env.trNode(
            "Uses ValidateMode.OnBlurThenLive: fields stay quiet while typing the first time, validate on blur or submit, then clear errors immediately on every keystroke.",
            "Používá ValidateMode.OnBlurThenLive: pole neruší při prvním psaní, zvalidují se při opuštění nebo odeslání a poté chyby mizí okamžitě při úpravě."
          )
        )
      )(
        // Status strip showing isDirty, errors count, and submit count
        div(
          rowWrap,
          padding         := "10px 14px",
          borderRadius    := "12px",
          backgroundColor := surfaceAlt,
          border          := s"1px solid $edge",
          div(
            display.contents,
            child <-- form.isDirty.combineWithFn(env.locale) { (dirty, loc) =>
              Badges.badge(
                if dirty then env.tr("isDirty: true", "isDirty: ano")(loc)
                else env.tr("isDirty: false", "isDirty: ne")(loc),
                if dirty then BadgeTone.Amber else BadgeTone.Neutral
              )
            }
          ),
          div(
            display.contents,
            child <-- form.errors.combineWithFn(env.locale) { (errs, loc) =>
              Badges.badge(
                if errs.isEmpty then env.tr("Visible errors: 0", "Viditelné chyby: 0")(loc)
                else env.tr(s"Visible errors: ${errs.size}", s"Viditelné chyby: ${errs.size}")(loc),
                if errs.isEmpty then BadgeTone.Emerald else BadgeTone.Rose
              )
            }
          ),
          div(
            display.contents,
            child <-- submitCount.signal.combineWithFn(env.locale) { (n, loc) =>
              Badges.badge(
                env.tr(s"Valid submits: $n", s"Úspěšná odeslání: $n")(loc),
                BadgeTone.Brand
              )
            }
          )
        ),

        // Error summary
        FormLayout.errorSummary(form.errors, env.locale),

        // Form sections & grid
        div(
          display.contents,
          child <-- env.density.signal.combineWithFn(env.locale) { (size, loc) =>
            val planOptions = Seq(
              SelectField.OptionItem(AccountPlan.Starter, env.tr("Starter — Self-service", "Starter — Samoobslužný")(loc)),
              SelectField.OptionItem(AccountPlan.Studio, env.tr("Studio — Team & Approvals", "Studio — Tým a schvalování")(loc)),
              SelectField.OptionItem(AccountPlan.Enterprise, env.tr("Enterprise — Custom SLA", "Enterprise — Vlastní SLA")(loc))
            )

            div(
              stackMd,
              FormLayout.section(
                title = span(env.tr("Account credentials", "Přihlašovací údaje")(loc)),
                description = Some(span(env.tr("Try focusing and leaving a required field empty, or click Submit right away.", "Zkuste pole opustit prázdné nebo rovnou klikněte na Odeslat.")(loc))),
                first = true
              )(
                FormLayout.grid(columns = 2)(
                  TextField.bound(
                    model = fullNameField,
                    label = Some(span(env.tr("Full name", "Celé jméno")(loc))),
                    placeholder = Val("Jana Nováková"),
                    required = true,
                    leadingIcon = Some(Icon.User),
                    clearable = true,
                    size = size,
                    locale = env.locale
                  ),
                  EmailField.bound(
                    model = emailField,
                    label = Some(span(env.tr("Work email", "Pracovní e-mail")(loc))),
                    required = true,
                    clearable = true,
                    size = size,
                    locale = env.locale
                  ),
                  PasswordField.bound(
                    model = passwordField,
                    label = Some(span(env.tr("Password", "Heslo")(loc))),
                    placeholder = Val(env.tr("At least 8 characters", "Alespoň 8 znaků")(loc)),
                    required = true,
                    helperText = Some(span(env.tr("Use at least 8 characters.", "Zadejte alespoň 8 znaků.")(loc))),
                    size = size,
                    locale = env.locale
                  ),
                  SelectField.bound(
                    model = planField,
                    options = planOptions,
                    label = Some(span(env.tr("Workspace plan", "Tarif")(loc))),
                    leadingIcon = Some(Icon.Layers),
                    size = size,
                    locale = env.locale
                  )
                )
              ),
              FormLayout.section(
                title = span(env.tr("Organization (optional)", "Organizace (volitelné)")(loc))
              )(
                FormLayout.grid(columns = 2)(
                  TextField.bound(
                    model = companyField,
                    label = Some(span(env.tr("Company name", "Název firmy")(loc))),
                    placeholder = Val("PrintCraft s.r.o."),
                    leadingIcon = Some(Icon.Building),
                    clearable = true,
                    helperText = Some(span(env.tr("Optional; if filled, at least 2 characters.", "Volitelné; při vyplnění alespoň 2 znaky.")(loc))),
                    size = size,
                    locale = env.locale
                  ),
                  FormLayout.spanFull(
                    TextArea.bound(
                      model = notesField,
                      label = Some(span(env.tr("Onboarding notes", "Poznámka k registraci")(loc))),
                      placeholder = Val(env.tr("Tell us about your typical print volumes…", "Napište nám o vašich obvyklých zakázkách…")(loc)),
                      rows = 3,
                      maxLength = Some(200),
                      showCounter = true,
                      clearable = true,
                      size = size,
                      locale = env.locale
                    )
                  )
                )
              ),
              FormLayout.actions(
                button(
                  typ := "button",
                  cls := "mp-btn mp-btn-secondary",
                  onClick.run(onReset),
                  Icons(Icon.Refresh, 15),
                  span(env.tr("Reset", "Resetovat")(loc))
                ),
                button(
                  typ := "button",
                  cls := "mp-btn mp-btn-primary",
                  onClick.run(onSubmit),
                  Icons(Icon.Check, 15),
                  span(env.tr("Validate & Submit", "Ověřit a odeslat")(loc))
                )
              )
            )
          }
        )
      )
    )
