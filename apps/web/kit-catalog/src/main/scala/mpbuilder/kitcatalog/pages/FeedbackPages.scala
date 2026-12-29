package mpbuilder.kitcatalog.pages

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, Locale}
import mpbuilder.ui.kit.reactive.*
import zio.*

/** What the page tells the user: outcomes, problems and waiting. */
object FeedbackPages:

  // ── Toast ──────────────────────────────────────────────────────────────────

  private val toast = CatalogPage(
    "toast",
    "Toast",
    Icon.Message,
    "The outcome of an action, for a moment. It stays while the pointer or the focus is on it; problems and offers stay longer.",
    toastContent(using _)
  )

  private def toastContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val toasts = UiRuntime.runNow(ToastState.init())
    val undone = VarRef(0)
    val open   = VarRef(false)
    UI.fragment(
      block(
        "Tones",
        "Up to four at once, the newest last. Danger is announced at once, the others when there is a pause."
      )(
        row(
          Tone.values.toSeq.map(tone =>
            Button(tone.toString)(idAttr := s"toast-$tone", onClick.run(toasts.show(t(s"toast-$tone"), tone)))
          )*
        )
      ),
      block("With an action")(
        row(
          Button(t("delete"))(
            idAttr := "toast-undo",
            onClick.run(
              toasts.show(t("toast-deleted"), action = Some(Toast.Action(t("undo"), undone.update(_ + 1))))
            )
          ),
          span(idAttr             := "toast-undone", child.text <-- undone.signal.map(n => s"Undone $n×")),
          Button("Dialog")(idAttr := "toast-dialog", onClick.run(open.set(true))),
          Dialog("toast-in", "Toasts show above dialogs", open)(
            _.small,
            _.body(Button("Toast")(idAttr := "toast-above", onClick.run(toasts.show(t("toast-Success")))))
          )
        )
      ),
      block("Code")(
        snippet(
          """val toasts = ToastState.init()                                        // in the state of the page
            |ToastStack(toasts)                                                    // once, at the end of the page
            |
            |toasts.show(t("saved"))                                               // success
            |toasts.show(t("save-failed"), Tone.Danger)
            |toasts.show(t("removed"), action = Some(Toast.Action(t("undo"), restore)))
            |toasts.show(t("offline"), Tone.Warning, timeout = Some(Duration.Inf))   // until dismissed""".stripMargin
        )
      ),
      ToastStack(toasts)
    )
  end toastContent

  // ── Alert ──────────────────────────────────────────────────────────────────

  private val alert = CatalogPage(
    "alert",
    "Alert",
    Icon.AlertTriangle,
    "A message inside the page that stays. Colour, icon and title say what kind it is.",
    alertContent(using _)
  )

  private def alertContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val shown = VarRef(true)
    UI.fragment(
      block("Tones")(Tone.values.toSeq.map(tone => Alert(tone, t(s"toast-$tone"))(_.text <-- t("alert-text")))),
      block("With everything")(
        Alert(Tone.Danger, t("alert-refused"))(
          _.lines(Seq("Width: 200–900 mm", "Paper: 300 g/m²")),
          _.action(Button(t("edit"))(_.small), Button(t("reset"))(_.small, _.ghost))
        ),
        UI.when(shown.signal)(
          Alert(Tone.Info, t("toast-Info"))(
            _.icon := Icon.Sparkles,
            _.text <-- t("alert-text"),
            _.action(Button(t("edit"))(_.small, _.primary)),
            _.onDismiss(shown.set(false))
          )
        ),
        row(Button("Show the dismissed one")(_.small, _.disabled <-- shown, onClick.run(shown.set(true))))
      ),
      block("Code")(
        snippet(
          """Alert(Tone.Warning, t("credit-title"))(
            |  _.text <-- t("credit-text"),
            |  _.action(Button(t("pay"))(_.small, onClick.run(pay))),
            |  _.onDismiss(hidden.set(true))
            |)
            |Alert(Tone.Danger, t("order-refused"))(_.lines(reasons), _.announced)   // appears after an action""".stripMargin
        )
      )
    )
  end alertContent

  // ── Progress ───────────────────────────────────────────────────────────────

  private val progress = CatalogPage(
    "progress",
    "Progress & loading",
    Icon.TrendingUp,
    "ProgressBar for something that comes to an end, Meter for a level, Skeleton and Spinner for content that is loading.",
    progressContent(using _)
  )

  private def progressContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val part    = VarRef(0.4)
    val waiting = VarRef(true)
    UI.fragment(
      block("Progress bar")(
        grid(
          sample("Percentage")(ProgressBar(part.signal, t("uploading"))(idAttr := "bar-part")),
          sample("In words")(ProgressBar(0.375, t("uploading"))(_.valueText := "3 / 8")),
          sample("Not known")(
            ProgressBar(part.signal, t("uploading"))(_.indeterminate <-- waiting, idAttr := "bar-wait")
          ),
          sample("Done")(ProgressBar(1.0, t("uploading"))(_.tone := Tone.Success)),
          sample("Failed, small")(ProgressBar(0.7, t("uploading"))(_.tone := Tone.Danger, _.small)),
          sample("Bar only")(ProgressBar(0.6, t("uploading"))(_.hideLabel, _.hideValue, _.small))
        ),
        row(
          Button("+ 20 %")(
            _.small,
            idAttr := "bar-more",
            onClick.run(part.update(p => if p >= 1 then 0.0 else p + 0.2))
          ),
          toggle("not known", waiting)
        )
      ),
      block("Meter", "It turns to a warning and to danger where you say.")(
        grid(
          Seq(0.3, 0.85, 1.2).map(used =>
            sample(s"${(used * 100).toInt} of 100")(
              Meter(used * 100, t("credit"))(
                _.max        := 100,
                _.valueText  := s"${(used * 100).toInt} / 100",
                _.warnFrom   := 0.8,
                _.dangerFrom := 1
              )
            )
          )*
        )
      ),
      block("Spinner")(
        row(
          Spinner(t("loading"))(_.small),
          Spinner(t("loading"))(),
          Spinner(t("loading"))(_.large),
          Spinner(t("loading"))(_.showLabel)
        )
      ),
      block("Skeleton")(
        grid(
          sample("Text")(Skeleton(t("loading"))(Skeleton.text(3))),
          sample("Shapes")(Skeleton(t("loading"))(Skeleton.circle(40), Skeleton.block("100%", 90))),
          sample("Price")(LoadingIndicators.priceBlock(t("loading"))),
          sample("Price in a line")(LoadingIndicators.inlinePrice(t("loading")))
        )
      ),
      block("Code")(
        snippet(
          """ProgressBar(upload.map(_.fraction), t("uploading"))(_.valueText <-- sent, _.indeterminate <-- isWaiting)
            |Meter(used, t("credit"))(_.max <-- limit, _.valueText <-- usedOfLimit, _.warnFrom := 0.8, _.dangerFrom := 1)
            |
            |Spinner(t("loading"))(_.showLabel)
            |Skeleton(t("loading"))(Skeleton.circle(40), Skeleton.text(3), Skeleton.block("100%", 90))""".stripMargin
        )
      )
    )
  end progressContent

  // ── Error state ────────────────────────────────────────────────────────────

  private val failed = CatalogPage(
    "error-state",
    "Error state",
    Icon.XCircle,
    "In place of content that could not be loaded. For a problem next to content that is there, use an alert.",
    failedContent(using _)
  )

  private def failedContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val busy  = VarRef(false)
    val tries = VarRef(1)
    val retry = tries.update(_ + 1) *> busy.set(true) *> ZIO.sleep(1.second) *> busy.set(false)
    UI.fragment(
      block("With everything", "While it loads again, the button ignores clicks and keeps the focus.")(
        ErrorState(t("orders-failed"))(
          _.text <-- t("orders-failed-note"),
          _.detail <-- tries.signal.map(n => s"HTTP 503 Service Unavailable, attempt $n"),
          _.onRetry(retry),
          _.busy <-- busy,
          idAttr := "error-full"
        )
      ),
      block("In a card")(
        stage(Card(_.title(t("orders")))(ErrorState(t("orders-failed"))(_.compact, _.onRetry(retry), _.busy <-- busy)))
      ),
      block("Code")(
        snippet(
          """ErrorState(t("orders-failed"))(
            |  _.text <-- t("orders-failed-note"),
            |  _.detail := error.message,
            |  _.onRetry(state.reload),
            |  _.busy <-- state.isLoading
            |)""".stripMargin
        )
      )
    )
  end failedContent

  val all: Seq[CatalogPage] = Seq(toast, alert, failed, progress)
end FeedbackPages
