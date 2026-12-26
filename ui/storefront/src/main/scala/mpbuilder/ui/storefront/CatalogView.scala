package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*

import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Controls, Icons}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Responsive product catalog page with hero banner, live search, group filter pills & product cards. */
object CatalogView:

  def render(state: StorefrontState, designStudioHref: Option[String] = None): Node = {
    val searchRef = VarRef("")
    val groupRef  = VarRef[Option[CatalogGroup]](None)
    val combined  =
      searchRef
        .combineLatest(groupRef)
        .combineLatest(state.catalogRef)
        .combineLatest(state.listingsRef)
        .combineLatest(state.i18n.language)

    def filteredListings(
        catalog: ProductCatalog,
        listings: List[ShowcaseListing],
        query: String,
        groupOpt: Option[CatalogGroup],
        lang: Language
    ): List[ShowcaseListing] =
      val q = query.trim.toLowerCase
      listings.filter(l => groupOpt.forall(_ == l.group) && matches(catalog, l, q, lang))

    def heroFeature(icon: Icon, key: String): Node =
      span(
        flexDirection.row,
        alignItems      := "center",
        gap             := "7px",
        padding         := "6px 12px",
        borderRadius    := "999px",
        backgroundColor := "rgba(255, 255, 255, 0.12)",
        border          := "1px solid rgba(255, 255, 255, 0.22)",
        color           := "white",
        fontSize        := "13px",
        fontWeight      := "600",
        Icons(icon, 15),
        span(child.text <-- state.i18n.t(key))
      )

    div(
      flexDirection.column,
      gap   := "28px",
      width := "100%", // Hero Banner
      sectionTag(
        cls := "mp-hero",
        span(
          flexDirection.row,
          alignItems      := "center",
          alignSelf       := "flex-start",
          padding         := "5px 12px",
          borderRadius    := "999px",
          backgroundColor := "rgba(255, 255, 255, 0.16)",
          border          := "1px solid rgba(255, 255, 255, 0.24)",
          color           := "white",
          fontSize        := "12px",
          fontWeight      := "700",
          letterSpacing   := "0.4px",
          child.text <-- state.i18n.t("catalog-hero-badge")
        ),
        h1(
          cls      := "mp-hero-title",
          margin   := "0",
          maxWidth := "760px",
          child.text <-- state.i18n.t("catalog-hero-title")
        ),
        p(
          fontSize   := "16px",
          lineHeight := "1.65",
          color      := "rgba(255, 255, 255, 0.88)",
          maxWidth   := "660px",
          margin     := "0",
          child.text <-- state.i18n.t("catalog-hero-subtitle")
        ),
        div(
          flexDirection.row,
          flexWrap := "wrap",
          gap      := "10px",
          margin   := "8px 0 0 0",
          button(
            cls             := "mp-btn",
            backgroundColor := "white",
            color           := brandDeep,
            padding         := "12px 20px",
            borderRadius    := "12px",
            fontWeight      := "700",
            boxShadow       := "0 8px 20px -6px rgba(15, 23, 42, 0.35)",
            cls             := "mp-hero-cta-light",
            onClick.run(state.openBuilder()),
            Icons(Icon.Wand, 17),
            span(child.text <-- state.i18n.t("catalog-hero-cta")),
            Icons(Icon.ArrowRight, 16)
          ),
          designStudioHref match
            case Some(href) =>
              a(
                cls             := "mp-btn",
                backgroundColor := "rgba(255, 255, 255, 0.12)",
                color           := "white",
                padding         := "12px 20px",
                borderRadius    := "12px",
                fontWeight      := "700",
                border          := "1px solid rgba(255, 255, 255, 0.32)",
                cls             := "mp-hero-cta-glass",
                L.href          := href,
                Icons(Icon.Palette, 17),
                span(child.text <-- state.i18n.t("catalog-hero-studio-cta"))
              )
            case None => emptyNode
        ),
        div(
          flexDirection.row,
          flexWrap := "wrap",
          gap      := "8px",
          margin   := "6px 0 0 0",
          heroFeature(Icon.Zap, "catalog-hero-feat-pricing"),
          heroFeature(Icon.Layers, "catalog-hero-feat-imposition"),
          heroFeature(Icon.Percent, "catalog-hero-feat-b2b"),
          if designStudioHref.isDefined then heroFeature(Icon.Palette, "catalog-hero-feat-studio") else emptyNode
        )
      ),

      // Search & Group Filter Bar
      div(
        flexDirection.column,
        gap := "14px",
        div(
          flexDirection.row,
          flexWrap       := "wrap",
          gap            := "12px",
          alignItems     := "center",
          justifyContent := "space-between",
          div(
            cls       := "mp-search",
            maxWidth  := "440px",
            flexGrow  := 1.0,
            flexBasis := "300px",
            span(cls := "mp-search-icon", Icons(Icon.Search, 17)),
            child <-- state.i18n
              .t("catalog-search-placeholder")
              .map({ ph =>
                input(
                  typ        := "search",
                  cls        := "mp-input mp-search-input",
                  aria.label := ph,
                  value <-- searchRef.signal,
                  onInput.mapToValue --> searchRef.writer,
                  placeholder := ph
                )
              })
          ),
          child <-- combined.map({ case ((((query, groupOpt), catalog), listings), lang) =>
            val n = filteredListings(catalog, listings, query, groupOpt, lang).size
            span(
              smallText,
              fontWeight := "600",
              child.text <-- state.i18n.t("catalog-results-count", Map("count" -> n.toString))
            )
          })
        ),
        child <-- groupRef
          .combineLatest(state.listingsRef)
          .combineLatest(state.i18n.language)
          .map({ case ((activeGroup, listings), lang) =>
            def countFor(g: Option[CatalogGroup]): Int   = listings.count(l => g.forall(_ == l.group))
            def pillCount(n: Int, active: Boolean): Node =
              span(
                padding         := "1px 7px",
                borderRadius    := "999px",
                fontSize        := "11px",
                fontWeight      := "700",
                backgroundColor := (if active then "rgba(255, 255, 255, 0.22)" else surfaceAlt),
                color           := (if active then "white" else inkMuted),
                n.toString
              )
            div(
              flexDirection.row,
              flexWrap := "wrap",
              gap      := "8px",
              role     := "group",
              button(
                cls          := (if activeGroup.isEmpty then "mp-pill-active" else "mp-pill"),
                aria.pressed := activeGroup.isEmpty.toString,
                onClick.run(groupRef.set(None)),
                Icons(Icon.Grid, 14),
                span(child.text <-- state.i18n.t("catalog-filter-all")),
                pillCount(countFor(None), activeGroup.isEmpty)
              ),
              CatalogGroup.values.toList.map { grp =>
                val isSel = activeGroup.contains(grp)
                button(
                  cls          := (if isSel then "mp-pill-active" else "mp-pill"),
                  aria.pressed := isSel.toString,
                  onClick.run(groupRef.set(Some(grp))),
                  Icons(groupGlyph(grp), 14),
                  span(catalogGroupLabel(grp, lang)),
                  pillCount(countFor(Some(grp)), isSel)
                )
              }
            )
          })
      ),

      // Product Card Grid
      child <-- combined.map({ case ((((query, groupOpt), catalog), listings), lang) =>
        val filtered = filteredListings(catalog, listings, query, groupOpt, lang)

        if filtered.isEmpty then
          Controls.emptyState(
            Icon.Search,
            span(child.text <-- state.i18n.t("catalog-empty-title")),
            span(child.text <-- state.i18n.t("catalog-empty-desc")),
            button(
              cls := "mp-btn mp-btn-secondary",
              onClick.run(searchRef.set("") *> groupRef.set(None)),
              Icons(Icon.Refresh, 15),
              span(child.text <-- state.i18n.t("catalog-clear-filters"))
            )
          )
        else
          div(
            cls := "mp-card-grid",
            filtered.map { listing =>
              val catOpt         = catalog.categories.get(listing.categoryId)
              val title          = catOpt.map(_.name(lang)).getOrElse(listing.categoryId.value)
              val presetCount    = catOpt.map(_.presets.size).getOrElse(0)
              val compCount      = catOpt.map(_.components.size).getOrElse(1)
              val (accent, soft) = groupAccent(listing.group)

              val groupBadgeStyle =
                Seq(
                  padding         := "4px 10px",
                  borderRadius    := "999px",
                  backgroundColor := surface,
                  border          := s"1px solid ${Palette.edge}",
                  color           := accent,
                  fontSize        := "12px",
                  fontWeight      := "700",
                  zIndex          := 1
                )

              val visualHeader = listing.imageUrl match
                case Some(url) =>
                  div(
                    cls := "mp-product-visual mp-product-visual-img",
                    img(src := url, alt := title, cls := "mp-product-img"),
                    span(
                      groupBadgeStyle,
                      position  := "absolute",
                      top       := "12px",
                      right     := "12px",
                      boxShadow := s"0 2px 8px -2px ${shadowMedium}",
                      catalogGroupLabel(listing.group, lang)
                    )
                  )
                case None =>
                  div(
                    cls        := "mp-product-visual",
                    background := s"linear-gradient(to bottom right, ${soft} 0%, ${surface} 100%)",
                    color      := accent,
                    div(cls := "mp-product-glyph", color := accent, Icons(groupGlyph(listing.group), 26, 1.8)),
                    span(groupBadgeStyle, position := "relative", catalogGroupLabel(listing.group, lang))
                  )

              // Whole card opens the product detail page; the inner buttons stop propagation so
              // "Details" doesn't navigate twice and "Configure" isn't overridden by the card click.
              div(
                cls                         := "mp-card-product",
                dataAttr("mp-product-card") := listing.categoryId.value,
                onClick.run(state.openProductDetail(listing.categoryId)),
                visualHeader,
                div(
                  cls := "mp-product-body",
                  h3(
                    margin        := "0",
                    fontSize      := "17px",
                    fontWeight    := "700",
                    letterSpacing := "-0.2px",
                    color         := ink,
                    title
                  ),
                  p(mutedText, margin := "0", flexGrow := 1.0, listing.tagline(lang)),
                  div(
                    flexDirection.row,
                    flexWrap := "wrap",
                    gap      := "6px",
                    if presetCount > 0 then
                      span(
                        cls := "mp-chip",
                        Icons(Icon.Sparkles, 13),
                        span(
                          child.text <-- state.i18n.t(
                            pluralKey("catalog-presets", presetCount, lang),
                            Map("count" -> presetCount.toString)
                          )
                        )
                      )
                    else emptyNode,
                    if compCount > 1 then
                      span(
                        cls := "mp-chip",
                        Icons(Icon.Layers, 13),
                        span(
                          child.text <-- state.i18n
                            .t(pluralKey("catalog-parts", compCount, lang), Map("count" -> compCount.toString))
                        )
                      )
                    else emptyNode
                  ),
                  div(
                    flexDirection.row,
                    gap      := "8px",
                    flexWrap := "wrap",
                    padding  := "6px 0 0 0",
                    button(
                      cls      := "mp-btn mp-btn-secondary mp-btn-sm",
                      flexGrow := 1.0,
                      onClick.stopPropagation.run(state.openProductDetail(listing.categoryId)),
                      span(child.text <-- state.i18n.t("catalog-btn-details"))
                    ),
                    button(
                      cls      := "mp-btn mp-btn-primary mp-btn-sm",
                      flexGrow := 1.0,
                      onClick.stopPropagation.run(state.openBuilder(Some(listing.categoryId))),
                      span(child.text <-- state.i18n.t("catalog-btn-configure")),
                      Icons(Icon.ArrowRight, 15)
                    )
                  )
                )
              )
            }
          )
      }),

      // Design Studio promo
      designStudioHref match
        case Some(href) =>
          StudioPromo.render(
            state,
            a(
              cls    := "mp-btn mp-studio-cta",
              L.href := href,
              Icons(Icon.Palette, 17),
              span(child.text <-- state.i18n.t("studio-open")),
              Icons(Icon.ArrowRight, 16)
            )
          )
        case None => emptyNode
    )
  }

  private def matches(catalog: ProductCatalog, listing: ShowcaseListing, q: String, lang: Language): Boolean =
    if q.isEmpty then true
    else
      val catOpt  = catalog.categories.get(listing.categoryId)
      val nameHit =
        catOpt.exists(c => c.name(lang).toLowerCase.contains(q) || c.name(Language.En).toLowerCase.contains(q))
      val taglineHit =
        listing.tagline(lang).toLowerCase.contains(q) || listing.detailedDescription(lang).toLowerCase.contains(q)
      val groupHit = catalogGroupLabel(listing.group, lang).toLowerCase.contains(q)
      nameHit || taglineHit || groupHit
