package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.BadgeTone
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import org.scalajs.dom
import zio.*

object DataDisplaySection:

  private enum JobStatus derives CanEqual:
    case Queued, Printing, OnHold, Ready

  private final case class SampleJob(
      id: String,
      customer: String,
      product: String,
      quantity: Int,
      totalCzk: BigDecimal,
      status: JobStatus,
      substrate: String
  )

  private val sampleJobs: List[SampleJob] = List(
    SampleJob("JOB-1041", "Studio Květy s.r.o.", "Business Cards 90×50", 500, BigDecimal(890), JobStatus.Printing, "Matt Coated 350 g/m²"),
    SampleJob("JOB-1042", "Káva Nordica", "A5 Flyers (4/4)", 2000, BigDecimal(2450), JobStatus.Queued, "Silk Coated 170 g/m²"),
    SampleJob("JOB-1043", "Městská galerie Brno", "Exhibition Catalog A4", 300, BigDecimal(14800), JobStatus.Ready, "Uncoated Offset 120 g/m²"),
    SampleJob("JOB-1044", "BikeLab Praha", "Die-cut Vinyl Stickers", 1000, BigDecimal(1920), JobStatus.OnHold, "Gloss Vinyl Outdoor"),
    SampleJob("JOB-1045", "Architektura Sever", "A1 CAD Posters", 25, BigDecimal(1350), JobStatus.Ready, "Blueback Poster 150 g/m²"),
    SampleJob("JOB-1046", "Pekárna Zrno", "Kraft Paper Labels", 3000, BigDecimal(3180), JobStatus.Printing, "Brown Kraft 300 g/m²"),
    SampleJob("JOB-1047", "Hotel Vltava", "Folded Menu Cards", 150, BigDecimal(2740), JobStatus.Queued, "Cotton Letterpress 350 g/m²"),
    SampleJob("JOB-1048", "TechConf CZ", "Event Badges + Lanyards", 600, BigDecimal(6400), JobStatus.Printing, "Matt Coated 350 g/m²"),
    SampleJob("JOB-1049", "Vinařství Pálava", "Embossed Wine Labels", 1500, BigDecimal(5290), JobStatus.OnHold, "Textured Wine Stock"),
    SampleJob("JOB-1050", "Botanica Lab", "Product Box Sleeves", 800, BigDecimal(4120), JobStatus.Ready, "Recycled Cyclus 250 g/m²"),
    SampleJob("JOB-1051", "Divadlo Máj", "B2 Theater Posters", 200, BigDecimal(3600), JobStatus.Queued, "Gloss Coated 170 g/m²"),
    SampleJob("JOB-1052", "Designblok Studio", "Lookbook Saddle-Stitch", 400, BigDecimal(11900), JobStatus.Ready, "Silk Coated 300 g/m²")
  )

  private def copyText(text: String): UIO[Unit] =
    ZIO.succeed {
      val nav = dom.window.navigator.asInstanceOf[scala.scalajs.js.Dynamic]
      val clip = nav.clipboard
      if !scala.scalajs.js.isUndefined(clip) && clip != null then
        val _ = clip.writeText(text)
    }

  def render(env: CatalogEnv): Node =
    val tableState = DataTable.makeState[String](
      defaultSort = Some(DataTable.SortSpec("id", ascending = true)),
      pageSize = 10
    )
    val iconQuery = VarRef("")

    div(
      stackLg,
      // 1. Master-Detail DataTable
      CatalogUi.demoCard(
        title = env.trNode("DataTable (Master-Detail)", "DataTable (Master-Detail tabulka)"),
        description = Some(
          env.trNode(
            "Click any row to open the resizable Master-Detail side pane, sort columns, filter by status, or paginate.",
            "Kliknutím na řádek otevřete detailní panel s posuvníkem, řaďte sloupce, filtrujte podle stavu nebo stránkujte."
          )
        )
      )(
        div(
          display.contents,
          child <-- env.locale.map { loc =>
            def statusBadge(st: JobStatus): Node = st match
              case JobStatus.Queued   => Badges.badge(env.tr("Queued", "Ve frontě")(loc), BadgeTone.Neutral)
              case JobStatus.Printing => Badges.badge(env.tr("Printing", "Tiskne se")(loc), BadgeTone.Brand)
              case JobStatus.OnHold   => Badges.badge(env.tr("On Hold", "Pozastaveno")(loc), BadgeTone.Amber)
              case JobStatus.Ready    => Badges.badge(env.tr("Ready", "Připraveno")(loc), BadgeTone.Emerald)

            DataTable.render[SampleJob, String](
              tableId = "kit-catalog.jobs",
              rows = sampleJobs,
              rowKey = _.id,
              columns = List(
                DataTable.Column(
                  id = "id",
                  header = env.tr("Job ID", "Zakázka")(loc),
                  cell = j => span(fontWeight := "700", fontFamily := monoStack, fontSize := "12px", j.id),
                  sortKey = Some(_.id)
                ),
                DataTable.Column(
                  id = "customer",
                  header = env.tr("Customer", "Zákazník")(loc),
                  cell = j =>
                    div(
                      stackXs,
                      span(fontWeight := "600", color := ink, j.customer),
                      span(smallText, j.product)
                    ),
                  sortKey = Some(_.customer)
                ),
                DataTable.Column(
                  id = "status",
                  header = env.tr("Status", "Stav")(loc),
                  cell = j => statusBadge(j.status),
                  sortKey = Some(_.status.toString)
                ),
                DataTable.Column(
                  id = "qty",
                  header = env.tr("Qty", "Ks")(loc),
                  cell = j => span(s"${j.quantity} pcs"),
                  numericSortKey = Some(j => BigDecimal(j.quantity)),
                  alignRight = true
                ),
                DataTable.Column(
                  id = "total",
                  header = env.tr("Total", "Celkem")(loc),
                  cell = j => span(fontWeight := "700", s"${j.totalCzk} CZK"),
                  numericSortKey = Some(_.totalCzk),
                  alignRight = true
                )
              ),
              state = tableState,
              searchPlaceholder = env.tr("Search jobs, customer, product…", "Hledat zakázku, zákazníka, produkt…")(loc),
              matchesSearch = (j, q) =>
                j.id.toLowerCase.contains(q) ||
                  j.customer.toLowerCase.contains(q) ||
                  j.product.toLowerCase.contains(q) ||
                  j.substrate.toLowerCase.contains(q),
              title = Some(span(env.tr("Production Queue", "Výrobní fronta")(loc))),
              subtitle = Some(
                span(env.tr("12 sample print jobs demonstrating search, filters, sorting, and Master-Detail.", "12 ukázkových zakázek s vyhledáváním, filtry, řazením a Master-Detail panelem.")(loc))
              ),
              filterGroups = List(
                DataTable.FilterGroup(
                  id = "status",
                  label = env.tr("Status", "Stav")(loc),
                  options = List(
                    DataTable.FilterOption("queued", env.tr("Queued", "Ve frontě")(loc), _.status == JobStatus.Queued),
                    DataTable.FilterOption("printing", env.tr("Printing", "Tiskne se")(loc), _.status == JobStatus.Printing),
                    DataTable.FilterOption("onhold", env.tr("On Hold", "Pozastaveno")(loc), _.status == JobStatus.OnHold),
                    DataTable.FilterOption("ready", env.tr("Ready", "Připraveno")(loc), _.status == JobStatus.Ready)
                  )
                )
              ),
              renderDetail = Some { job =>
                div(
                  stackMd,
                  div(
                    rowBetween,
                    span(fontSize := "18px", fontWeight := "800", color := ink, job.id),
                    statusBadge(job.status)
                  ),
                  div(
                    stackSm,
                    div(stackXs, span(smallText, env.tr("Customer", "Zákazník")(loc)), span(fontWeight := "600", job.customer)),
                    div(stackXs, span(smallText, env.tr("Product", "Produkt")(loc)), span(fontWeight := "600", job.product)),
                    div(stackXs, span(smallText, env.tr("Substrate", "Materiál")(loc)), span(job.substrate)),
                    div(stackXs, span(smallText, env.tr("Quantity", "Náklad")(loc)), span(s"${job.quantity} pcs")),
                    div(stackXs, span(smallText, env.tr("Total", "Cena celkem")(loc)), span(fontWeight := "700", s"${job.totalCzk} CZK"))
                  ),
                  button(
                    typ := "button",
                    cls := "mp-btn mp-btn-primary mp-btn-sm",
                    onClick.run(
                      env.toast.show(
                        env.tr(s"Opened job ticket for ${job.id}", s"Otevřen zakázkový list pro ${job.id}")(loc)
                      )
                    ),
                    Icons(Icon.Printer, 15),
                    span(env.tr("Print Job Ticket", "Tisknout zakázkový list")(loc))
                  )
                )
              },
              detailTitle = Some(j => s"${j.id} · ${j.customer}"),
              emptyMessage = env.tr("No matching print jobs", "Žádné odpovídající zakázky")(loc),
              locale = loc
            )
          }
        )
      ),

      // 2. Icons Gallery
      CatalogUi.demoCard(
        title = env.trNode(
          s"Icons Gallery (${Icon.values.length} icons)",
          s"Galerie ikon (${Icon.values.length} ikon)"
        ),
        description = Some(
          env.trNode(
            "All Icons.Icon.values rendered as theme-aware inline SVG. Click any tile to copy its Scala snippet.",
            "Všechny ikony Icons.Icon.values jako vektorové SVG. Kliknutím na dlaždici zkopírujete Scala volání."
          )
        )
      )(
        div(
          stackMd,
          div(
            maxWidth := "360px",
            SearchField.of(
              ref = iconQuery,
              placeholder = env.trSig("Filter icons by name…", "Filtrovat ikony podle názvu…"),
              size = FieldSize.Sm,
              locale = env.locale
            )
          ),
          div(
            display.contents,
            child <-- iconQuery.signal.combineWithFn(env.locale) { (q, loc) =>
              val needle = q.trim.toLowerCase
              val icons  = Icon.values.toList.filter(ic => needle.isEmpty || ic.toString.toLowerCase.contains(needle))
              if icons.isEmpty then
                span(mutedText, env.tr("No icons match that filter.", "Žádná ikona neodpovídá filtru.")(loc))
              else
                div(
                  cls := "kit-icon-grid",
                  icons.map { ic =>
                    val snippet = s"Icons(Icon.${ic.toString}, 18)"
                    button(
                      typ        := "button",
                      cls        := "kit-icon-tile",
                      aria.label := s"Copy $snippet",
                      onClick.run(
                        copyText(snippet) *> env.toast.show(
                          env.tr(s"Copied: $snippet", s"Zkopírováno: $snippet")(loc)
                        )
                      ),
                      span(color := ink, Icons(ic, 20)),
                      span(cls := "kit-icon-name", ic.toString)
                    )
                  }
                )
            }
          )
        )
      )
    )
