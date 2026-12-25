package mpbuilder.admin.views

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.admin.state.BackofficeState
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.kit.components.{Controls, Icons}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Staff Backoffice login screen with quick-fill demo staff cards for Admin, Manager, and Prepress roles. */
object AdminLoginView:

  private final case class DemoStaff(
      label: String,
      email: String,
      roles: List[String],
      roleKey: String,
      tone: BadgeTone
  )

  private val demoStaff: List[DemoStaff] = List(
    DemoStaff(
      "Admin Operator",
      "admin@printshop.cz",
      List("Admin", "Manager", "Operator"),
      "adm-login-role-admin",
      BadgeTone.Brand
    ),
    DemoStaff(
      "Operations Manager",
      "manager@printshop.cz",
      List("Manager", "Operator"),
      "adm-login-role-manager",
      BadgeTone.Emerald
    ),
    DemoStaff(
      "Prepress Specialist",
      "prepress@printshop.cz",
      List("Prepress"),
      "adm-login-role-prepress",
      BadgeTone.Amber
    )
  )

  def render(
      state: BackofficeState,
      onBackToStorefront: Option[() => UIO[Unit]] = None
  ): Node = {
    val emailRef               = VarRef("admin@printshop.cz")
    val passwordRef            = VarRef("staff1234")
    val errorRef               = VarRef[Option[String]](None)
    def submitLogin: UIO[Unit] =
      for
        _   <- errorRef.set(None)
        em  <- emailRef.get
        pw  <- passwordRef.get
        res <- state.login(em, pw)
        _   <- res match
          case Left(msg) => errorRef.set(Some(msg))
          case Right(_)  => errorRef.set(None)
      yield ()

    div(
      cls := "mp-admin-login-shell", // Top utility bar (Storefront link + EN/CS)
      div(
        flexDirection.row,
        width          := "500px",
        maxWidth       := "100%",
        justifyContent := "space-between",
        alignItems     := "center",
        margin         := "0 0 14px 0",
        onBackToStorefront match
          case Some(goBack) =>
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm",
              onClick.run(goBack()),
              Icons(Icon.ArrowLeft, 15),
              span(child.text <-- state.i18n.t("adm-back-to-storefront"))
            )
          case None => div(),
        div(
          rowSm,
          Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l)),
          Controls.themeToggle(state.theme, state.i18n, outlined = true)
        )
      ),

      div(
        cls := "mp-admin-login-card", // Header
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "14px",
          div(
            cls          := "mp-logo-mark",
            width        := "46px",
            height       := "46px",
            borderRadius := "14px",
            Icons(Icon.Printer, 24)
          ),
          div(
            flexDirection.column,
            gap := "2px",
            h1(
              margin        := "0",
              fontSize      := "21px",
              fontWeight    := "800",
              letterSpacing := "-0.3px",
              color         := ink,
              child.text <-- state.i18n.t("adm-login-title")
            ),
            span(smallText, child.text <-- state.i18n.t("brand-name"))
          )
        ),

        p(mutedText, margin := "0", child.text <-- state.i18n.t("adm-login-subtitle")),

        // Error Banner
        child <-- errorRef.map({
          case Some(err) =>
            div(
              display.contents,
              child <-- state.i18n.language.map({ lang =>
                alertBanner(
                  BadgeTone.Rose,
                  span(if lang == Language.Cs then "Přihlášení se nezdařilo" else "Sign-in failed"),
                  List(err)
                )
              })
            ): Node
          case None => emptyNode: Node
        }),

        // Credentials Form
        div(
          stackSm,
          div(
            cls := "mp-field",
            label(labelStyle, child.text <-- state.i18n.t("adm-login-email")),
            input(
              typ := "email",
              cls := "mp-input",
              value <-- emailRef.signal,
              onInput.mapToValue --> emailRef.writer,
              onInput.mapToValue.runWith(v => emailRef.set(v))
            )
          ),
          div(
            cls := "mp-field",
            label(labelStyle, child.text <-- state.i18n.t("adm-login-password")),
            input(
              typ := "password",
              cls := "mp-input",
              value <-- passwordRef.signal,
              onInput.mapToValue --> passwordRef.writer,
              onInput.mapToValue.runWith(v => passwordRef.set(v))
            )
          )
        ),

        child <-- state.busy.map({ isBusy =>
          button(
            cls      := "mp-btn mp-btn-primary mp-btn-lg mp-btn-full",
            disabled := isBusy,
            onClick.run(submitLogin),
            if isBusy then span(child.text <-- state.i18n.t("adm-login-signing-in"))
            else div(display.contents, Icons(Icon.Lock, 16), span(child.text <-- state.i18n.t("adm-login-submit")))
          )
        }),

        hr(dividerStyle),

        // Quick-fill Demo Staff
        div(
          stackSm,
          div(
            fontSize   := "13px",
            fontWeight := "700",
            color      := ink,
            child.text <-- state.i18n.t("adm-login-demo-title")
          ),
          div(smallText, child.text <-- state.i18n.t("adm-login-demo-hint")),
          div(
            stackSm,
            demoStaff.map { staff =>
              button(
                cls       := "mp-option-card",
                flexBasis := "auto",
                width     := "100%",
                padding   := "10px 12px",
                onClick.run(
                  (emailRef
                    .set(staff.email) *> passwordRef.set("staff1234")) *> errorRef.set(None)
                ),
                div(
                  flexDirection.row,
                  alignItems := "flex-start",
                  gap        := "12px",
                  width      := "100%",
                  Controls.avatar(staff.label),
                  div(
                    flexDirection.column,
                    gap      := "3px",
                    flexGrow := 1.0,
                    minWidth := "0",
                    div(
                      rowBetween,
                      width    := "100%",
                      flexWrap := "wrap",
                      gap      := "6px",
                      span(fontWeight := "700", fontSize := "13px", color := ink, staff.label),
                      div(
                        flexDirection.row,
                        gap      := "4px",
                        flexWrap := "wrap",
                        staff.roles.map(r => badge(r, staff.tone))
                      )
                    ),
                    span(smallText, staff.email),
                    span(fontSize := "12px", color := inkSecondary, child.text <-- state.i18n.t(staff.roleKey))
                  )
                )
              )
            }
          )
        )
      )
    )
  }
