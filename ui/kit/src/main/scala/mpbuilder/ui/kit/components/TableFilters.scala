package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Button as _, *, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*

/** The filters of a [[DataTable]]: pills for a short group, a [[MultiSelect]] for a longer one. */
private[components] object TableFilters:

  private val MaxPills = 5

  def apply[K](domId: String, groups: Seq[DataTable.FilterGroup[?]], state: VarRef[TableState[K]])(using
      i18n: AppI18n[?]
  ): UI =
    def label(text: KitLabels => String): Signal[String] = i18n.locale.map(l => text(KitLabels.of(l)))

    def filter(group: DataTable.FilterGroup[?]): HtmlElement =
      val names  = group.options.map(o => o.id -> o.label).toMap
      val chosen = FieldPort.of(
        s"$domId-filter-${group.id}",
        state.signal.map(_.activeFilters.getOrElse(group.id, Set.empty)).distinct
      )(options => state.update(_.filteredBy(group.id, options)))
      val control =
        if group.options.size <= MaxPills then
          CheckboxGroup(chosen, group.label)(group.options.map(_.id), names)(
            _.pills,
            _.small,
            _.hideLabel,
            _.compact
          )
        else
          MultiSelect(chosen, group.label)(group.options.map(_.id), names)(
            _.small,
            _.hideLabel,
            _.compact,
            _.placeholder <-- label(_.filterGroup(group.label))
          ).amend(cls := "mp-dt-filter-select")
      div(cls := "mp-dt-filter-group", span(cls := "mp-dt-filter-label", aria.hidden := true, group.label), control)

    if groups.isEmpty then UI.empty
    else
      div(
        cls := "mp-dt-header-filters",
        groups.map(filter),
        child.maybe <-- state.signal
          .map(_.activeFilters.nonEmpty)
          .distinct
          .map(Option.when(_) {
            Button(label(_.clearFilters))(_.ghost, _.extraSmall, onClick.run(state.update(_.unfiltered)))
          })
      )
  end apply
end TableFilters
