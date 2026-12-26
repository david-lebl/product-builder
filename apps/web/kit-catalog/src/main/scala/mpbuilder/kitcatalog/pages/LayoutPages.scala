package mpbuilder.kitcatalog.pages

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, Locale}
import mpbuilder.ui.kit.state.Ref

/** Cards and what stands in them, navigation inside a page. */
object LayoutPages:

  val all: Seq[CatalogPage] = Seq(
    CatalogPage("card", "Card and facts", Icon.Box, "Blocks of a page and the data that is only read.", cards(using _)),
    CatalogPage(
      "badge",
      "Badges and KPIs",
      Icon.Tag,
      "Statuses, counts, people and important numbers.",
      badges(using _)
    ),
    CatalogPage(
      "tabs",
      "Tabs and folds",
      Icon.Layers,
      "One of several views, and text that can be hidden.",
      tabs(using _)
    ),
    CatalogPage(
      "stepper",
      "Steps and path",
      Icon.TrendingUp,
      "How far a process is, and where this page is.",
      steps(using _)
    )
  )

  private def cards(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val editing = Ref.make(false)
    val facts   = Seq(
      Fact(t("name"))("Jana Nováková"),
      Fact(t("email"))("jana.novakova@velmi-dlouha-domena.example.com"),
      Fact(t("phone"))("+420 601 234 567"),
      Fact(t("paper"))(Badge(t("paper-recycled"))(_.tone := Tone.Success))
    )
    UI.fragment(
      block("Card", "A section of the page named by its title.")(
        grid(
          Card(_.title(t("section-contact")), _.subtitle(t("email-help")), _.actions(Button(t("reset"))(_.small)))(
            Facts(_.columns := 2)(facts*)
          ),
          Card(
            _.title(t("section-address")),
            _.icon := Icon.Truck,
            _.footer(Button(t("save"))(_.primary, _.small))
          )(p(cls := "kit-note", child.text <-- t("section-address-note"))),
          Card(_.tight, _.title(t("cart")))(Facts(_.inline)(Fact(t("quantity"))("250"), Fact(t("price"))("1 250 Kč")))
        )
      ),
      block("Card inside a card", "`_.active` marks the one the user works in.")(
        Card(_.title(t("name")))(
          Card(
            _.section,
            _.icon := Icon.User,
            _.title(t("section-contact")),
            _.active <-- editing.signal,
            _.actions(
              Button(editing.signal.flatMapSwitch(on => t(if on then "save" else "edit")))(
                _.small,
                onClick.run(editing.update(!_))
              )
            )
          )(Facts(_.columns := 2)(Fact(t("name"))("Jana Nováková"), Fact(t("phone"))("+420 601 234 567"))),
          Card(_.section, _.tight, _.title(t("section-address")))(Facts()(Fact(t("city"))("Praha")))
        )
      ),
      block("Empty state")(
        EmptyState(Icon.Cart, t("cart-empty"))(
          _.text <-- t("cart-empty-note"),
          _.action(Button(t("search"))(_.primary, _.icon := Icon.Search))
        ),
        stage(Card(_.title(t("cart")))(EmptyState(Icon.Inbox, t("cart-empty"))(_.compact)))
      ),
      block("Code")(
        snippet(
          """Card(_.title(t("contact")), _.actions(Button(t("edit"))(_.small)))(
            |  Facts(_.columns := 2)(
            |    Fact(t("email"))(customer.email),
            |    Fact(t("status"))(Badge(t("active"))(_.tone := Tone.Success))
            |  )
            |)
            |Card(_.section, _.icon := Icon.User, _.title(t("contact")), _.active <-- editing)(form)
            |
            |EmptyState(Icon.Cart, t("cart-empty"))(_.text <-- t("cart-empty-note"), _.action(shopButton))""".stripMargin
        )
      )
    )
  end cards

  private def badges(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val count = Ref.make(3)
    UI.fragment(
      block("Badge")(
        row(Tone.values.toSeq.map(tone => Badge(tone.toString)(_.tone := tone))*),
        row(Tone.values.toSeq.map(tone => Badge(tone.toString)(_.tone := tone, _.small, _.icon := tone.icon))*)
      ),
      block("Count", "Zero shows nothing, unless `_.showZero`.")(
        row(
          span("0"),
          CountBadge(0)(),
          CountBadge(0)(_.showZero),
          CountBadge(7)(_.tone := Tone.Info),
          CountBadge(count.signal)(_.tone := Tone.Warning, idAttr := "count"),
          CountBadge(1250)(_.tone := Tone.Danger, _.max := 99),
          Button("+1")(_.small, onClick.run(count.update(_ + 1)))
        )
      ),
      block("Avatar")(
        row(
          Avatar("Jana Nováková")(_.small),
          Avatar("Jana Nováková")(),
          Avatar("Petr Svoboda")(_.large, _.named),
          Avatar("Logo")(
            _.large,
            _.picture := "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 4 4'%3E%3Crect width='4' height='4' fill='%23059669'/%3E%3Ccircle cx='2' cy='2' r='1' fill='white'/%3E%3C/svg%3E"
          )
        )
      ),
      block("KPI", "A link when it leads somewhere.")(
        Kpi.row(
          Kpi(t("kpi-new"), count.signal.map(_.toString))(
            _.icon := Icon.Inbox,
            _.tone := Tone.Info,
            _.href := "#/badge",
            _.hint <-- t("kpi-hint")
          ),
          Kpi(t("kpi-late"), "2")(_.icon := Icon.Clock, _.tone := Tone.Danger, _.action(count.set(0))),
          Kpi(t("kpi-revenue"), "128 450 Kč")(_.icon := Icon.TrendingUp, _.tone := Tone.Success),
          Kpi(t("quantity"), "1 250")(_.icon := Icon.Package)
        )
      ),
      block("Code")(
        snippet(
          """Badge(t("paid"))(_.tone := Tone.Success, _.icon := Icon.Check)
            |Badge(order.map(statusText))(_.tone <-- order.map(statusTone))
            |CountBadge(waiting)(_.tone := Tone.Warning)
            |Avatar(user.name)(_.small)
            |
            |Kpi.row(
            |  Kpi(t("new-orders"), orders.map(_.size.toString))(_.icon := Icon.Inbox, _.href := "#/orders"),
            |  Kpi(t("late"), "2")(_.tone := Tone.Danger, _.action(showLate))
            |)""".stripMargin
        )
      )
    )
  end badges

  private def tabs(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val parts  = Seq("section-contact", "section-address", "cart")
    val part   = Ref.make("section-contact")
    val small  = Ref.make("cart")
    val counts = Map("cart" -> 3, "section-address" -> 0)
    UI.fragment(
      block("Tabs", "One tab stop; the arrow keys, Home and End show another tab.")(
        Tabs(FieldPort.over("parts", part), t("more"))(parts, t(_))(
          _.count(counts.get),
          _.panels(key => p(cls := "kit-note", child.text <-- t(key)))
        )
      ),
      block("Compact, with content the page renders itself")(
        Tabs(FieldPort.over("small-parts", small), t("more"))(parts, t(_))(_.compact, _.count(counts.get)),
        div(Tabs.panel("small-parts"), Badge(small.signal.flatMapSwitch(t(_)))(_.tone := Tone.Info))
      ),
      block("Accordion", "Native `<details>`: the browser's page search opens a fold with the text it finds.")(
        Accordion(_.single, idAttr := "acc")(
          Fold(t("paper"))(_.icon := Icon.Layers, _.startsOpen)(Facts()(Fact(t("paper"))("Matte 300 g"))),
          Fold(t("price"))(_.icon := Icon.Wallet, _.badge(Badge("1 250 Kč")(_.small)))("1 250 Kč"),
          Fold(t("note"))()(child.text <-- t("note-help"))
        ),
        stage(Fold(t("more"))()(child.text <-- t("email-tooltip")))
      ),
      block("Code")(
        snippet(
          """Tabs(FieldPort.over("order-tab", tab), t("order-parts"))(OrderTab.values.toSeq, x => t(x.key))(
            |  _.compact,
            |  _.count(x => counts.map(_.get(x))),
            |  _.panels { case OrderTab.Items => items; case OrderTab.Files => files }
            |)
            |
            |Accordion(_.single)(
            |  Fold(t("paper"))(_.icon := Icon.Layers, _.startsOpen)(paper),
            |  Fold(t("finish"))(_.badge(CountBadge(finishes)()))(finish)
            |)""".stripMargin
        )
      )
    )
  end tabs

  private def steps(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val names                             = Seq("cart", "paper", "price", "save")
    val at                                = Ref.make(2)
    def upTo(current: Int, as: StepState) = names.zipWithIndex.map { (key, i) =>
      Step(t(key), if i < current then StepState.Done else if i == current then as else StepState.Upcoming)
    }
    UI.fragment(
      block("Stepper", "On phones the steps are below each other.")(
        Stepper(t("cart"), at.signal.map(upTo(_, StepState.Current)))(idAttr := "steps"),
        row(
          Button("−")(_.small, _.disabled <-- at.signal.map(_ <= 0), onClick.run(at.update(_ - 1))),
          Button("+")(_.small, _.disabled <-- at.signal.map(_ >= names.size), onClick.run(at.update(_ + 1)))
        ),
        Stepper(t("cart"), upTo(1, StepState.Waiting))(),
        Stepper(t("cart"), upTo(2, StepState.Failed))()
      ),
      block("Vertical, with notes")(
        stage(
          Stepper(
            t("cart"),
            Seq(
              Step(t("cart"), StepState.Done, Some("12. 3. 2026 10:15")),
              Step(t("paper"), StepState.Waiting, Some(t("ico-inactive"))),
              Step(t("save"), StepState.Upcoming)
            )
          )(_.vertical)
        )
      ),
      block("Breadcrumbs")(
        Breadcrumbs(Crumb(t("search"))(_.href := "#/stepper"), Crumb(t("paper"))(), Crumb(t("paper-matte"))()),
        Breadcrumbs(Crumb(t("cart"))(onClick.run(at.set(0))), Crumb(t("price"))())
      ),
      block("Code")(
        snippet(
          """Stepper(t("order-progress"), order.map(stepsOf))()
            |Stepper(t("history"), Seq(Step(t("placed"), StepState.Done, Some("12. 3."))))(_.vertical)
            |
            |Breadcrumbs(Crumb(t("catalog"))(_.href := "#/"), Crumb(group)(), Crumb(product)())""".stripMargin
        )
      )
    )
  end steps
end LayoutPages
