package mpbuilder.admin.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.admin.pricing.{AgreementDraft, AgreementJson}
import mpbuilder.admin.pricing.AgreementDraft.{DiscountRow, FixedRateRow, Issue, RateKind, Section, TargetKind}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.catalog.ProductCatalog
import mpbuilder.customers.CustomerView
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.Controls
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Full B2B price agreement editor: a structured form (target, global terms, category / material /
  * finish discounts, fixed material rates) and a JSON mode covering every field of the aggregate,
  * including custom volume curves and advanced rate models the form only displays.
  */
object AgreementEditorView:

  enum Mode:
    case Form, Json

  /** Mutable editor state; one session per editor instance (create panel, detail panel). */
  final class Session(
      val draft: Ref[AgreementDraft],
      val mode: Ref[Mode],
      val json: Ref[String],
      val issues: Ref[List[Issue]]
  ):
    def load(d: AgreementDraft): IO[Unit] =
      draft.set(d).flatMap(_ => mode.set(Mode.Form)).flatMap(_ => json.set("")).flatMap(_ => issues.set(Nil))

  object Session:
    def make(initial: AgreementDraft): IO[Session] =
      for
        d <- Ref.init(initial)
        m <- Ref.init[Mode](Mode.Form)
        j <- Ref.init("")
        i <- Ref.init[List[Issue]](Nil)
      yield Session(d, m, j, i)

  private final case class Choice(id: String, label: String)

  // Every `<select>` marks its current `<option>` as `selected`: a re-rendered region builds fresh
  // `<select>`s, which start on their first option unless one is marked (i.e. right after a pick).

  private def customerName(c: CustomerView): String =
    c.company.map(_.legalName.value).getOrElse(s"${c.contact.firstName.value} ${c.contact.lastName.value}")

  /** Resolves the draft (form or JSON mode) into an agreement, or the issues preventing it. */
  def resolve(session: Session, defaultCustomerId: Option[String]): IO[Either[List[Issue], CustomerPriceAgreement]] =
    for
      mode  <- session.mode.get
      draft <- session.draft.get
      json  <- session.json.get
    yield mode match
      case Mode.Form =>
        val d =
          if draft.targetKind == TargetKind.Customer && draft.customerId.trim.isEmpty then
            draft.copy(customerId = defaultCustomerId.getOrElse(""))
          else draft
        d.toAgreement
      case Mode.Json =>
        AgreementJson.decode(json).left.map(e => List(Issue(s"Invalid JSON: $e", s"Neplatný JSON: $e")))

  def render(
      state: BackofficeState,
      session: Session,
      catalog: Option[ProductCatalog],
      customers: List[CustomerView],
      existing: List[CustomerPriceAgreement],
      original: Option[CustomerPriceAgreement],
      defaultCustomerId: Option[String],
      lang: Language,
      onDone: () => IO[Unit]
  ): UI =
    val isCs = lang == Language.Cs

    val categoryChoices =
      catalog.toList.flatMap(_.categories.values).map(c => Choice(c.id.value, c.name(lang))).sortBy(_.label)
    val materialChoices =
      catalog.toList.flatMap(_.materials.values).map(m => Choice(m.id.value, m.name(lang))).sortBy(_.label)
    val finishChoices =
      catalog.toList.flatMap(_.finishes.values).map(f => Choice(f.id.value, f.name(lang))).sortBy(_.label)
    def choicesFor(s: Section) = s match
      case Section.Category => categoryChoices
      case Section.Material => materialChoices
      case Section.Finish   => finishChoices

    val customerDefault = defaultCustomerId.orElse(customers.headOption.map(_.id.value))

    def switchMode(target: Mode): IO[Unit] =
      session.mode.get.flatMap { current =>
        if current == target then IO.unit
        else
          resolve(session, customerDefault).flatMap {
            case Left(is)   => session.issues.set(is)
            case Right(agr) =>
              val sync: IO[Unit] = target match
                case Mode.Json => session.json.set(AgreementJson.encode(agr))
                case Mode.Form => session.draft.set(AgreementDraft.from(agr))
              sync.flatMap(_ => session.issues.set(Nil)).flatMap(_ => session.mode.set(target))
          }
      }

    def save: IO[Unit] =
      resolve(session, customerDefault).flatMap {
        case Left(is)   => session.issues.set(is)
        case Right(agr) =>
          val newKey          = AgreementDraft.keyOf(agr)
          val origKey         = original.map(AgreementDraft.keyOf)
          val unknownCustomer = agr.target match
            case AgreementTarget.SpecificCustomer(cid) => !customers.exists(_.id == cid)
            case _                                     => false
          if !origKey.contains(newKey) && existing.exists(x => AgreementDraft.keyOf(x) == newKey) then
            session.issues.set(
              List(
                Issue(
                  "An agreement for this target and currency already exists — edit that one instead.",
                  "Smlouva pro tento cíl a měnu už existuje — upravte raději ji."
                )
              )
            )
          else if unknownCustomer then
            session.issues.set(
              List(Issue("The agreement targets an unknown customer.", "Smlouva odkazuje na neznámého zákazníka."))
            )
          else
            state.replaceAgreement(original.map(o => (o.target, o.currency)), agr).flatMap { ok =>
              if ok then session.issues.set(Nil).flatMap(_ => onDone()) else IO.unit
            }
      }

    // ── Small building blocks ────────────────────────────────────────────────

    def decimalInput(value: String, placeholder: String)(onInput: String => IO[Unit]): UI =
      input(
        cls := "mp-input",
        inputFilter(InputFilter.Decimal),
        L.placeholder.bind(placeholder),
        bindValue(value),
        L.onInput.mapToValue.runWith(onInput),
        L.onChange.mapToValue.runWith(onInput)
      )

    def choiceSelect(current: String, choices: List[Choice], placeholder: String)(
        onChange: String => IO[Unit]
    ): UI =
      val known = choices.exists(_.id == current)
      val extra = if current.nonEmpty && !known then
        List(Choice(current, s"$current (${if isCs then "není v katalogu" else "not in catalog"})"))
      else Nil
      select(
        cls := "mp-input",
        bindValue(current),
        L.onChange.mapToValue.runWith(onChange),
        option(bindValue(""), selected.bind(current.isEmpty), placeholder),
        UI.fragment(
          (extra ++ choices).map(c => option(bindValue(c.id), selected.bind(c.id == current), s"${c.label} · ${c.id}"))*
        )
      )

    def removeButton(onClick: IO[Unit]): UI =
      button(
        cls        := "mp-btn mp-btn-ghost mp-btn-sm",
        aria.label := (if isCs then "Odebrat" else "Remove"),
        L.onClick.run(onClick),
        "✕"
      )

    def sectionBox(title: String, hint: String)(body: UI*): UI =
      div(
        flexDirection.column,
        gap             := "10px",
        padding         := "14px",
        borderRadius    := "12px",
        backgroundColor := surface,
        border          := s"1px solid ${Palette.borderDefault}",
        div(
          cls := "mp-stack-xs",
          span(fontSize := "14px", fontWeight := ("700"), color := ink, title),
          if hint.nonEmpty then span(cls := "mp-small", hint) else UI.empty
        ),
        UI.fragment(body*)
      )

    val rowStyle = UI.fragment(flexDirection.row, gap := "8px", alignItems := "center", flexWrap := "wrap")

    def update(f: AgreementDraft => AgreementDraft): IO[Unit] = session.draft.updateAndGet(f).void

    // ── Form sections ────────────────────────────────────────────────────────

    def targetSection(d: AgreementDraft): UI =
      val currencies = Currency.values.toList
      sectionBox(
        if isCs then "Cíl smlouvy" else "Agreement target",
        if isCs then "Smlouva pro konkrétního zákazníka má přednost před výchozí smlouvou jeho hladiny."
        else "A customer-specific agreement takes precedence over the default for the customer's tier."
      )(
        div(
          cls := "mp-field-row",
          div(
            cls := "mp-field",
            label(cls := "mp-label", if isCs then "Typ cíle" else "Target kind"),
            select(
              cls := "mp-input",
              bindValue(d.targetKind.toString),
              L.onChange.mapToValue.runWith(v => update(_.copy(targetKind = TargetKind.valueOf(v)))),
              option(
                bindValue(TargetKind.Tier.toString),
                selected.bind(d.targetKind == TargetKind.Tier),
                if isCs then "Cenová hladina (Tier)" else "Customer tier"
              ),
              option(
                bindValue(TargetKind.Customer.toString),
                selected.bind(d.targetKind == TargetKind.Customer),
                if isCs then "Konkrétní zákazník"
                else "Specific customer"
              )
            )
          ),
          (d.targetKind match
            case TargetKind.Customer =>
              val current = if d.customerId.nonEmpty then d.customerId else customerDefault.getOrElse("")
              div(
                cls := "mp-field",
                label(cls := "mp-label", if isCs then "Zákazník" else "Customer"),
                select(
                  cls := "mp-input",
                  bindValue(current),
                  L.onChange.mapToValue.runWith(v => update(_.copy(customerId = v))),
                  customers
                    .sortBy(customerName)
                    .map(c =>
                      option(
                        bindValue(c.id.value),
                        selected.bind(c.id.value == current),
                        s"${customerName(c)} (${c.id.value})"
                      )
                    )
                )
              )
            case TargetKind.Tier =>
              div(
                cls := "mp-field",
                label(cls := "mp-label", if isCs then "Cenová hladina" else "Tier"),
                select(
                  cls := "mp-input",
                  bindValue(d.tier.toString),
                  L.onChange.mapToValue.runWith(v => update(_.copy(tier = CustomerTier.valueOf(v)))),
                  CustomerTier.values.toList
                    .map(t => option(bindValue(t.toString), selected.bind(t == d.tier), t.toString))
                )
              )
          ),
          div(
            cls := "mp-field",
            label(cls := "mp-label", if isCs then "Měna" else "Currency"),
            select(
              cls := "mp-input",
              bindValue(d.currency.toString),
              L.onChange.mapToValue.runWith(v => update(_.copy(currency = Currency.valueOf(v)))),
              currencies.map(c => option(bindValue(c.toString), selected.bind(c == d.currency), c.toString))
            )
          )
        )
      )

    def globalSection(d: AgreementDraft): UI =
      sectionBox(
        if isCs then "Globální podmínky" else "Global terms",
        if isCs then
          "Globální sleva platí pro všechny proměnné položky, pokud ji nepřebije specifičtější sleva. Jednorázové přípravné poplatky se nezlevňují."
        else
          "The global discount applies to every variable charge unless a more specific discount overrides it. One-time setup fees are never discounted."
      )(
        div(
          cls := "mp-field-row",
          div(
            cls := "mp-field",
            label(cls := "mp-label", if isCs then "Globální sleva (%)" else "Global discount (%)"),
            decimalInput(d.globalDiscount, "—")(v => update(_.copy(globalDiscount = v)))
          ),
          div(
            cls := "mp-field",
            label(
              cls := "mp-label",
              if isCs then s"Min. objednávka bez DPH (${d.currency})" else s"Minimum order net (${d.currency})"
            ),
            decimalInput(d.minimumOrder, if isCs then "dle ceníku" else "pricelist default")(v =>
              update(_.copy(minimumOrder = v))
            )
          )
        )
      )

    def discountSection(d: AgreementDraft, s: Section): UI =
      val (title, hint, addLabel, pick) = s match
        case Section.Category =>
          (
            if isCs then "Slevy na kategorie produktů" else "Product category discounts",
            if isCs then "Přebíjí globální slevu pro všechny položky produktu v dané kategorii."
            else "Overrides the global discount for every charge of products in that category.",
            if isCs then "+ Přidat kategorii" else "+ Add category",
            if isCs then "Vyberte kategorii…" else "Select category…"
          )
        case Section.Material =>
          (
            if isCs then "Slevy na materiály" else "Material discounts",
            if isCs then "Přebíjí slevu kategorie i globální slevu u ceny materiálu."
            else "Overrides category and global discounts on the material charge.",
            if isCs then "+ Přidat materiál" else "+ Add material",
            if isCs then "Vyberte materiál…" else "Select material…"
          )
        case Section.Finish =>
          (
            if isCs then "Slevy na zušlechtění" else "Finish discounts",
            if isCs then "Přebíjí slevu kategorie i globální slevu u ceny zušlechtění."
            else "Overrides category and global discounts on the finish charge.",
            if isCs then "+ Přidat zušlechtění" else "+ Add finish",
            if isCs then "Vyberte zušlechtění…" else "Select finish…"
          )
      val rows = d.section(s)
      sectionBox(title, hint)(
        (rows.zipWithIndex.map { case (row, i) =>
          div(
            rowStyle,
            div(
              flexGrow := "1",
              minWidth := "200px",
              choiceSelect(row.key, choicesFor(s), pick)(v =>
                update(_.updateSection(s)(_.updated(i, row.copy(key = v))))
              )
            ),
            div(
              flexDirection.row,
              gap        := "6px",
              alignItems := "center",
              width      := "130px",
              decimalInput(row.percent, "%")(v => update(_.updateSection(s)(_.updated(i, row.copy(percent = v))))),
              span(cls := "mp-small", "%")
            ),
            removeButton(update(_.updateSection(s)(rs => rs.patch(i, Nil, 1))))
          )
        } :+
          div(
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm",
              L.onClick.run(update(_.updateSection(s)(_ :+ DiscountRow()))),
              addLabel
            )
          ))*
      )

    def fixedRatesSection(d: AgreementDraft): UI =
      sectionBox(
        if isCs then "Fixní sazby materiálů" else "Fixed material rates",
        if isCs then
          s"Nahrazuje ceníkovou sazbu materiálu (v ${d.currency}); má přednost před všemi procentními slevami."
        else
          s"Replaces the pricelist material rate (in ${d.currency}); takes precedence over every percentage discount."
      )(
        (d.fixedMaterialRates.zipWithIndex.map { case (row, i) =>
          def set(r: FixedRateRow) = update(x => x.copy(fixedMaterialRates = x.fixedMaterialRates.updated(i, r)))
          div(
            rowStyle,
            div(
              flexGrow := "1",
              minWidth := "200px",
              choiceSelect(row.materialId, materialChoices, if isCs then "Vyberte materiál…" else "Select material…")(
                v => set(row.copy(materialId = v))
              )
            ),
            (row.kind match
              case RateKind.Advanced =>
                span(
                  cls        := "mp-small",
                  fontWeight := ("600"),
                  s"${row.advanced.map(_.productPrefix).getOrElse("?")} — ${
                      if isCs then "upravte v režimu JSON" else "edit in JSON mode"
                    }"
                )
              case kind =>
                UI.fragment(
                  div(
                    width := "160px",
                    select(
                      cls := "mp-input",
                      bindValue(kind.toString),
                      L.onChange.mapToValue.runWith(v => set(row.copy(kind = RateKind.valueOf(v)))),
                      RateKind.editable
                        .map(k => option(bindValue(k.toString), selected.bind(k == kind), RateKind.label(k, isCs)))
                    )
                  ),
                  div(
                    flexDirection.row,
                    gap        := "6px",
                    alignItems := "center",
                    width      := "150px",
                    decimalInput(row.amount, "0.00")(v => set(row.copy(amount = v))),
                    span(cls := "mp-small", d.currency.toString)
                  )
                )
            ),
            removeButton(update(x => x.copy(fixedMaterialRates = x.fixedMaterialRates.patch(i, Nil, 1))))
          )
        } :+
          div(
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm",
              L.onClick.run(update(x => x.copy(fixedMaterialRates = x.fixedMaterialRates :+ FixedRateRow()))),
              if isCs then "+ Přidat fixní sazbu" else "+ Add fixed rate"
            )
          ))*
      )

    def volumeSection(d: AgreementDraft): UI =
      sectionBox(
        if isCs then "Vlastní množstevní křivky" else "Custom volume curves",
        if isCs then "Pokud jsou nastaveny, zcela nahrazují množstevní slevy ceníku. Upravují se v režimu JSON."
        else "When set, they fully replace the pricelist volume discounts. Edit them in JSON mode."
      )(
        d.customVolumeCurves match
          case None =>
            span(
              cls := "mp-small",
              if isCs then "Používají se množstevní křivky ceníku." else "Uses the pricelist volume curves."
            )
          case Some(curves) =>
            div(
              cls := "mp-stack-sm",
              UI.fragment(curves.map(c => volumeCurveSummary(c, catalog, lang))*),
              div(
                button(
                  cls := "mp-btn mp-btn-ghost mp-btn-sm",
                  L.onClick.run(update(_.copy(customVolumeCurves = None))),
                  if isCs then "Vrátit na křivky ceníku" else "Revert to pricelist curves"
                )
              )
            )
      )

    // ── Assembly ─────────────────────────────────────────────────────────────

    session.mode.combineLatest(session.issues).render { case (mode, issues) =>
      div(
        cls := "mp-stack-md",
        div(
          cls      := "mp-row-between",
          flexWrap := "wrap",
          Controls.segmented[Mode](
            Seq(Mode.Form -> span(if isCs then "Formulář" else "Form"), Mode.Json -> span("JSON")),
            mode,
            m => switchMode(m),
            ariaLabel = if isCs then "Režim editoru" else "Editor mode"
          ),
          span(
            cls := "mp-small",
            if isCs then "Priorita: fixní sazba > materiál / zušlechtění > kategorie > globální"
            else "Precedence: fixed rate > material / finish > category > global"
          )
        ),
        if issues.nonEmpty then
          alertBanner(
            BadgeTone.Rose,
            span(if isCs then "Smlouvu nelze uložit" else "Cannot save agreement"),
            issues.map(_.text(isCs))
          )
        else UI.empty,
        (mode match
          case Mode.Form =>
            session.draft.render { d =>
              div(
                cls := "mp-stack-md",
                targetSection(d),
                globalSection(d),
                discountSection(d, Section.Category),
                discountSection(d, Section.Material),
                discountSection(d, Section.Finish),
                fixedRatesSection(d),
                volumeSection(d)
              )
            }
          case Mode.Json =>
            div(
              cls := "mp-stack-sm",
              span(
                cls := "mp-small",
                if isCs then
                  "Celá smlouva ve formátu API (/api/v1/backoffice/pricing/agreements). Hodnoty se ověřují stejně jako na serveru."
                else
                  "The whole agreement in its API wire format (/api/v1/backoffice/pricing/agreements). Values are validated exactly like on the server."
              ),
              textArea(
                cls := "mp-input",
                bindValue(session.json),
                aria.label := "JSON",
                minHeight  := "420px",
                fontFamily := monoStack,
                fontSize   := "12px",
                lineHeight := "1.5"
              ),
              div(
                cls := "mp-stack-xs",
                span(
                  cls        := "mp-small",
                  fontWeight := ("700"),
                  if isCs then "Referenční tvary hodnot" else "Value shapes"
                ),
                UI.fragment(
                  List(
                    """"currency": {"CZK": {}}  ·  "target": {"TierDefault": {"tier": {"Gold": {}}}}""",
                    """"categoryDiscounts": {"<category-id>": "12.5"}  (0–100 %)""",
                    """"fixedMaterialRates": {"<material-id>": {"PerSheet": {"rate": "10"}}}  ·  PerUnit, PerSqMeter, PerLinearMeter, PerPerimeterMeter, FlatFee {"amount"}, TieredArea, ByDiscreteParam""",
                    """"customVolumeCurves": [{"scope": {"categoryId": "<id>"}, "basis": {"FinishedUnits": {}}, "tiers": [{"minThreshold": "1", "maxThreshold": "99", "multiplier": "0.95"}]}]  ·  TotalPressSheets, TotalAreaSqM""",
                    """"customVolumeCurves": null  (= pricelist curves)"""
                  ).map(t => code(fontSize := "11px", color := inkSecondary, fontFamily := monoStack, t))*
                )
              )
            )
        ),
        div(
          cls := "mp-row-sm",
          button(cls := "mp-btn mp-btn-primary mp-btn-sm", L.onClick.run(save), state.i18n.t("adm-pri-agr-create")),
          button(
            cls := "mp-btn mp-btn-ghost mp-btn-sm",
            L.onClick.run(session.issues.set(Nil).flatMap(_ => onDone())),
            state.i18n.t("adm-cat-cancel")
          )
        )
      )
    }

  // ── Read-only presentation ─────────────────────────────────────────────────

  def describeRate(rm: RateModel, currency: Currency, lang: Language): String =
    val isCs        = lang == Language.Cs
    def m(x: Money) = formatMoney(x, currency, lang)
    rm match
      case RateModel.PerUnit(r)              => s"${m(r)} / ${if isCs then "ks" else "unit"}"
      case RateModel.PerSheet(r)             => s"${m(r)} / ${if isCs then "arch" else "sheet"}"
      case RateModel.PerSqMeter(r, minA)     => s"${m(r)} / m²" + minA.map(a => s" (min ${a.value} m²)").getOrElse("")
      case RateModel.PerLinearMeter(r)       => s"${m(r)} / ${if isCs then "bm" else "lin. m"}"
      case RateModel.PerPerimeterMeter(r)    => s"${m(r)} / ${if isCs then "m obvodu" else "perimeter m"}"
      case RateModel.FlatFee(a)              => s"${m(a)} ${if isCs then "paušál" else "flat"}"
      case RateModel.TieredArea(tiers, _)    => s"${if isCs then "Pásma plochy" else "Area tiers"} (${tiers.size})"
      case RateModel.ByDiscreteParam(map, _) => s"${if isCs then "Tabulka" else "Lookup table"} (${map.size})"

  def volumeCurveSummary(c: VolumeCurve, catalog: Option[ProductCatalog], lang: Language): UI =
    val isCs  = lang == Language.Cs
    val scope = List(
      c.scope.categoryId.map(id => catalog.flatMap(_.categories.get(id)).map(_.name(lang)).getOrElse(id.value)),
      c.scope.printingMethodId.map(id =>
        catalog.flatMap(_.printingMethods.get(id)).map(_.name(lang)).getOrElse(id.value)
      )
    ).flatten match
      case Nil => if isCs then "Vše" else "All products"
      case xs  => xs.mkString(" · ")
    val basis = c.basis match
      case VolumeBasis.FinishedUnits    => if isCs then "kusy" else "units"
      case VolumeBasis.TotalPressSheets => if isCs then "archy" else "sheets"
      case VolumeBasis.TotalAreaSqM     => "m²"
    div(
      cls := "mp-row-wrap",
      span(cls := "mp-small", fontWeight := ("700"), s"$scope ($basis):"),
      UI.fragment(c.tiers.toList.map { t =>
        val range = s"${t.minThreshold}${t.maxThreshold.map(x => s"–$x").getOrElse("+")}"
        badge(s"$range × ${t.multiplier}", BadgeTone.Neutral)
      }*)
    )

  /** Read-only overview of every agreement rule, with catalog names resolved. */
  def renderSummary(a: CustomerPriceAgreement, catalog: Option[ProductCatalog], lang: Language): UI =
    val isCs                    = lang == Language.Cs
    def catName(id: CategoryId) = catalog.flatMap(_.categories.get(id)).map(_.name(lang)).getOrElse(id.value)
    def matName(id: MaterialId) = catalog.flatMap(_.materials.get(id)).map(_.name(lang)).getOrElse(id.value)
    def finName(id: FinishId)   = catalog.flatMap(_.finishes.get(id)).map(_.name(lang)).getOrElse(id.value)

    def group(title: String, items: List[UI]): UI =
      if items.isEmpty then UI.empty
      else
        div(
          cls := "mp-stack-xs",
          span(cls := "mp-small", fontWeight := ("700"), title),
          div(cls  := "mp-row-wrap", UI.fragment(items*))
        )

    val nothing =
      a.globalDiscount.isEmpty && a.minimumOrderOverride.isEmpty && a.categoryDiscounts.isEmpty && a.materialDiscounts.isEmpty &&
        a.finishDiscounts.isEmpty && a.fixedMaterialRates.isEmpty && a.customVolumeCurves.isEmpty

    div(
      cls := "mp-stack-sm",
      if nothing then
        span(
          cls := "mp-small",
          if isCs then "Smlouva zatím nemá žádná pravidla." else "This agreement has no rules yet."
        )
      else UI.empty,
      group(
        if isCs then "Kategorie" else "Categories",
        a.categoryDiscounts.toList
          .sortBy((k, _) => catName(k))
          .map((k, p) => badge(s"${catName(k)}: −${p.value}%", BadgeTone.Brand))
      ),
      group(
        if isCs then "Materiály" else "Materials",
        a.materialDiscounts.toList
          .sortBy((k, _) => matName(k))
          .map((k, p) => badge(s"${matName(k)}: −${p.value}%", BadgeTone.Emerald))
      ),
      group(
        if isCs then "Zušlechtění" else "Finishes",
        a.finishDiscounts.toList
          .sortBy((k, _) => finName(k))
          .map((k, p) => badge(s"${finName(k)}: −${p.value}%", BadgeTone.Amber))
      ),
      group(
        if isCs then "Fixní sazby materiálů" else "Fixed material rates",
        a.fixedMaterialRates.toList
          .sortBy((k, _) => matName(k))
          .map((k, rm) => badge(s"${matName(k)}: ${describeRate(rm, a.currency, lang)}", BadgeTone.Neutral))
      ),
      (a.customVolumeCurves match
        case Some(curves) =>
          div(
            cls := "mp-stack-xs",
            span(
              cls        := "mp-small",
              fontWeight := ("700"),
              if isCs then "Vlastní množstevní křivky" else "Custom volume curves"
            ),
            UI.fragment(curves.map(c => volumeCurveSummary(c, catalog, lang))*)
          )
        case None => UI.empty
      )
    )
