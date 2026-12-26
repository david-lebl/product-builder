package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.kit.theme.ThemeController
import zio.*

enum Lang derives CanEqual:
  case En, Cs

  def toLocale: Locale = this match
    case En => Locale("en")
    case Cs => Locale("cs")

enum Section(val id: String, val icon: Icon) derives CanEqual:
  case Inputs         extends Section("inputs", Icon.Pencil)
  case ChoiceControls extends Section("choices", Icon.Filter)
  case FormValidation extends Section("forms", Icon.CheckCircle)
  case Feedback       extends Section("feedback", Icon.Sparkles)
  case Selection      extends Section("selection", Icon.Sliders)
  case LayoutNav      extends Section("layout-nav", Icon.Layers)
  case DataDisplay    extends Section("data", Icon.Grid)

  def title(loc: Locale): String = this match
    case Inputs         => if loc.code == "cs" then "Vstupy a pole" else "Inputs & Fields"
    case ChoiceControls => if loc.code == "cs" then "Volby a přepínače" else "Choice Controls"
    case FormValidation => if loc.code == "cs" then "Formuláře a validace" else "Form Validation & Layout"
    case Feedback       => if loc.code == "cs" then "Zpětná vazba a překryvy" else "Feedback & Overlays"
    case Selection      => if loc.code == "cs" then "Výběr, tlačítka a navigace" else "Selection, Buttons & Nav"
    case LayoutNav      => if loc.code == "cs" then "Rozvržení a navigace" else "Layout & Navigation"
    case DataDisplay    => if loc.code == "cs" then "Data a ikony" else "Data Display & Icons"

  def subtitle(loc: Locale): String = this match
    case Inputs =>
      if loc.code == "cs" then
        "TextField, EmailField, PhoneField, PasswordField, SearchField, TextArea, NumberField, SelectField, DatePicker a DateRangePicker."
      else "TextField, EmailField, PhoneField, PasswordField, SearchField, TextArea, NumberField, SelectField, DatePicker, and DateRangePicker."
    case ChoiceControls =>
      if loc.code == "cs" then
        "Checkbox, CheckboxGroup, RadioGroup, OptionCardGroup, Switch a MultiSelectComboBox."
      else "Checkbox, CheckboxGroup, RadioGroup, OptionCardGroup, Switch, and MultiSelectComboBox."
    case FormValidation =>
      if loc.code == "cs" then "Reaktivní FieldModel, skládací Validator, FormModel a responzivní FormLayout."
      else "Reactive FieldModel, composable Validator, FormModel, and responsive FormLayout."
    case Feedback =>
      if loc.code == "cs" then
        "Tooltip, Popover, Alert, Badges, ProgressBar & Meter, víceúrovňový Toast, Dialog, Drawer, ConfirmDialog a LoadingIndicators."
      else
        "Tooltip, Popover, Alert, Badges, ProgressBar & Meter, stacked Toast, Dialog, Drawer, ConfirmDialog, and LoadingIndicators."
    case Selection =>
      if loc.code == "cs" then "ComboBox & ComboBox.field, Button & ButtonGroup, TabBar, Segmented, ActionMenu, IconButton, Avatar a EmptyState."
      else "ComboBox & ComboBox.field, Button & ButtonGroup, TabBar, Segmented, ActionMenu, IconButton, Avatar, and EmptyState."
    case LayoutNav =>
      if loc.code == "cs" then "Accordion, Details, Card, SectionCard, Stepper, SplitLayout, Breadcrumbs a KeyValueList."
      else "Accordion, Details, Card, SectionCard, Stepper, SplitLayout, Breadcrumbs, and KeyValueList."
    case DataDisplay =>
      if loc.code == "cs" then "Master-Detail DataTable a kompletní galerie vektorových ikon."
      else "Master-Detail DataTable and the complete vector Icons gallery."

final class CatalogEnv(
    val i18n: AppI18n[Lang],
    val theme: ThemeController,
    val density: VarRef[FieldSize],
    val section: VarRef[Section],
    val toast: ToastState,
    val confirmDialog: ConfirmDialog.Handle,
    val actionMenu: ActionMenu.Handle,
    val networkBusy: VarRef[Int]
):
  val locale: Signal[Locale] = i18n.locale

  def tr(en: String, cs: String)(loc: Locale): String =
    if loc.code == "cs" then cs else en

  def trSig(en: String, cs: String): Signal[String] =
    locale.map(l => if l.code == "cs" then cs else en)

  def trNode(en: String, cs: String): Node =
    span(child.text <-- trSig(en, cs))

  def labels(loc: Locale): KitLabels = KitLabels.of(loc)

object CatalogUi:

  def demoCard(title: Node, description: Option[Node] = None)(body: Mod[HtmlElement]*): Node =
    div(
      cls := "mp-card",
      div(
        stackXs,
        h3(margin := "0", fontSize := "16px", fontWeight := "700", color := ink, title),
        description.map(d => p(mutedText, d)).getOrElse(emptyNode)
      ),
      body
    )

  def pillToggle(label: Node, active: Boolean, onToggle: => UIO[Unit]): Node =
    button(
      typ          := "button",
      cls          := (if active then "mp-pill-active" else "mp-pill"),
      aria.pressed := active.toString,
      onClick.run(onToggle),
      if active then Icons(Icon.Check, 13) else emptyNode,
      label
    )

  def codeChip(text: String): Node =
    code(
      display         := "inline-flex",
      flexDirection.row,
      alignItems      := "center",
      padding         := "2px 7px",
      borderRadius    := "6px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid $edge",
      fontFamily      := monoStack,
      fontSize        := "12px",
      color           := inkSecondary,
      text
    )
