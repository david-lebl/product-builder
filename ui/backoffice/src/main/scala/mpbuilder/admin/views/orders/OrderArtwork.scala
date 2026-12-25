package mpbuilder.admin.views.orders

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.{BackofficeState, StaffArtworkSlot}
import mpbuilder.artwork.*
import mpbuilder.design.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, ConfirmDialog, Icons, SelectField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.components.ArtworkComponents
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import zio.*

/** The artwork of an order: preview, preflight, review, revisions, staff uploads and the manufacturing PDFs. A card
  * belongs to its artwork, so refreshes keep an open drop zone and the picked press profile.
  */
private[views] final class OrderArtwork(
    state: BackofficeState,
    dialog: ConfirmDialog.Handle,
    order: Signal[OrderView],
    canIntake: Signal[Boolean]
):
  import OrderArtwork.*

  private given i18n: AppI18n[Language] = state.i18n

  private val artworks: Signal[List[ArtworkSubmissionView]] = state.selectedOrderArtwork.signal.distinct

  /** Printable components without artwork; an order line without any printable one needs a single file. */
  private val missing: Signal[List[MissingSlot]] = order
    .combineWithFn(artworks) { (ord, arts) =>
      ord.lines.toList.zipWithIndex.flatMap { (line, index) =>
        val printable = line.product.components.toList.filter(_.printingMethodId.isDefined)
        (if printable.nonEmpty then printable else line.product.components.toList.take(1))
          .filterNot(component =>
            arts.exists(a => a.componentKey == component.key && a.owner == ArtworkOwner.OrderLineRef(ord.id, index))
          )
          .map(MissingSlot(ord.id, index, line.product.categoryName, _))
      }
    }
    .distinct

  val ui: HtmlElement =
    div(
      stackSm,
      div(
        rowBetween,
        h2(sectionTitle, margin := "0", child.text <-- i18n.t("adm-od-artwork-card")),
        div(
          rowXs,
          child <-- artworks.map(arts => badge(arts.size.toString, BadgeTone.Neutral)),
          child.maybe <-- missing.map(slots =>
            Option.when(slots.nonEmpty)(
              reactiveBadge(i18n.t("adm-od-artwork-missing-count", Map("count" -> slots.size)), BadgeTone.Rose)
            )
          )
        )
      ),
      p(
        mutedText,
        margin := "0",
        hidden <-- artworks.map(_.nonEmpty),
        child.text <-- i18n.t("adm-od-artwork-empty")
      ),
      div(
        stackSm,
        hidden <-- artworks.map(_.isEmpty),
        children <-- artworks.split(_.id)((id, _, art) => card(id, art.distinct))
      ),
      div(
        stackSm,
        padding   := "10px 0 0 0",
        borderTop := s"1px solid ${Palette.edge}",
        hidden <-- missing.combineWithFn(canIntake)((slots, intake) => slots.isEmpty || !intake),
        children <-- missing.split(slot => (slot.lineIndex, slot.component.key))((_, _, slot) =>
          missingCard(slot.distinct)
        )
      )
    )

  private def card(id: ArtworkId, art: Signal[ArtworkSubmissionView]): HtmlElement =
    val showRevisions = VarRef(false)
    val uploading     = VarRef(false)
    val zoneOpen      = uploading.signal.combineWithFn(canIntake)(_ && _).distinct

    div(
      flexDirection.column,
      gap             := "10px",
      padding         := "14px",
      borderRadius    := "12px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.edge}",
      child <-- art.combineWithFn(order, i18n.language)(summary),
      PdfPanel(id, art).ui,
      div(
        cls := "mp-action-bar",
        div(display.contents, child <-- art.combineWithFn(order, i18n.language)(reviewActions)),
        Button(
          i18n.t("adm-od-artwork-rerun-preflight"),
          order.current.flatMap(ord => state.rerunArtworkPreflight(ord.id, id))
        ).ghost.small
          .mods(hidden <-- canIntake.map(!_))
          .ui,
        Button(i18n.t("adm-od-artwork-upload-fix"), uploading.update(!_)).ghost.small
          .mods(hidden <-- canIntake.map(!_), aria.expanded <-- uploading)
          .ui,
        button(
          typ := "button",
          cls := "mp-btn mp-btn-ghost mp-btn-sm",
          aria.expanded <-- showRevisions,
          onClick.run(showRevisions.update(!_)),
          child <-- showRevisions.map(open => Icons(if open then Icon.ChevronDown else Icon.ChevronRight, 15)),
          span(
            child.text <-- art
              .map(_.allRevisions.size)
              .distinct
              .flatMapSwitch(count => i18n.t("adm-od-artwork-revisions", Map("count" -> count.toString)))
          )
        )
      ),
      child.maybe <-- zoneOpen
        .combineWithFn(
          order.map(_.id).distinct,
          art.map(a => (a.componentKey, a.latestRevision.extractedSpecs.trimSize)).distinct,
          i18n.language
        ) { case (open, orderId, (component, trim), lang) =>
          Option.when(open)(
            div(
              padding         := "10px",
              borderRadius    := "10px",
              backgroundColor := surface,
              border          := s"1px solid ${brandBorder}",
              ArtworkComponents.dropZone(
                zoneId = s"staff-fix-${orderId.value}-${id.value}",
                expectedTrim = trim,
                componentKey = component,
                lang = lang,
                i18n = i18n,
                upload = state.staffUploads.zone(StaffArtworkSlot.Revision(orderId, id, trim)),
                titleOpt = Some(
                  if lang == Language.Cs then "Přetáhněte opravený tiskový soubor (nová revize)"
                  else "Drop prepress-fixed artwork file (uploads as new revision)"
                ),
                compact = true,
                showDemoQuickAttach = true
              )
            )
          )
        },
      child.maybe <-- showRevisions.signal.combineWithFn(art, order, i18n.language)((open, a, ord, lang) =>
        Option.when(open)(revisions(a, ord, lang))
      )
    )

  private def missingCard(slot: Signal[MissingSlot]): HtmlElement =
    div(
      stackXs,
      padding         := "12px",
      borderRadius    := "10px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.edge}",
      child <-- slot.combineWithFn(i18n.language) { (s, lang) =>
        val name = s"#${s.lineIndex + 1} ${s.product(lang)}"
        div(
          stackXs,
          div(
            rowBetween,
            flexWrap := "wrap",
            span(fontSize := "13px", fontWeight := "700", color := ink, s"$name · ${s.component.key.value}"),
            reactiveBadge(i18n.t("adm-od-artwork-missing-badge"), BadgeTone.Rose)
          ),
          ArtworkComponents.dropZone(
            zoneId = s"staff-missing-${s.orderId.value}-${s.lineIndex}-${s.component.key.value}",
            expectedTrim = s.component.finishedSize,
            componentKey = s.component.key,
            lang = lang,
            i18n = i18n,
            upload = state.staffUploads.zone(
              StaffArtworkSlot.Line(s.orderId, s.lineIndex, s.component.key, s.component.finishedSize)
            ),
            titleOpt = Some(
              if lang == Language.Cs then s"Nahrát data pro $name (${s.component.key.value})"
              else s"Upload artwork for $name (${s.component.key.value})"
            ),
            compact = true,
            showDemoQuickAttach = true
          )
        )
      }
    )

  private def lineOf(art: ArtworkSubmissionView, ord: OrderView, lang: Language): String = art.owner match
    case ArtworkOwner.OrderLineRef(_, index) if index >= 0 && index < ord.lines.size =>
      s"#${index + 1} ${ord.lines(index).product.categoryName(lang)}"
    case _ => ord.orderNumber.value

  private def previewTitle(art: ArtworkSubmissionView, ord: OrderView, lang: Language): Option[String] =
    Some(s"${ord.orderNumber.value} · ${lineOf(art, ord, lang)}")

  /** The file, its specs, preflight and review status. */
  private def summary(art: ArtworkSubmissionView, ord: OrderView, lang: Language): HtmlElement =
    val isCs        = lang == Language.Cs
    val rev         = art.latestRevision
    val lineContext = lineOf(art, ord, lang)
    val ctxTitle    = previewTitle(art, ord, lang)
    div(
      flexDirection.column,
      gap := "10px",
      div(
        rowBetween,
        flexWrap := "wrap",
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "12px",
          minWidth   := "0",
          flexGrow   := 1.0,
          ArtworkComponents.renderThumbnail(
            rev,
            state.blobLinks,
            sizePx = 56,
            onClick = Some(() => state.artworkPreview.open(art, contextTitle = ctxTitle))
          ),
          div(
            stackXs,
            minWidth := "0",
            div(
              rowXs,
              flexWrap := "wrap",
              span(
                fontWeight := "700",
                fontSize   := "14px",
                color      := ink,
                s"${rev.file.fileName.value} (v${rev.revisionNumber})"
              ),
              artworkStatusBadge(art.status, lang),
              art.source match
                case _: ArtworkSource.DesignStudio =>
                  reactiveBadge(i18n.t("adm-od-design-badge"), BadgeTone.Brand)
                case ArtworkSource.CustomerUpload => emptyNode
            ),
            span(
              smallText,
              s"$lineContext · ${art.componentKey.value} · ${ArtworkComponents.formatFileSize(rev.file.original.size)} · ${formatInstant(rev.uploadedAt)}"
            ),
            div(
              rowXs,
              flexWrap := "wrap",
              badge(s"${rev.extractedSpecs.resolutionDpi} DPI", BadgeTone.Neutral),
              badge(formatDimension(rev.extractedSpecs.trimSize), BadgeTone.Neutral),
              badge(rev.extractedSpecs.colorSpace.toString, BadgeTone.Brand),
              badge(
                s"${rev.extractedSpecs.bleed.value} mm ${if isCs then "spad." else "bleed"}",
                BadgeTone.Neutral
              ),
              badge(s"${rev.extractedSpecs.pageCount}p", BadgeTone.Neutral)
            )
          )
        ),
        div(
          rowXs,
          flexWrap := "wrap",
          Button(i18n.t("adm-od-artwork-preview"), state.artworkPreview.open(art, contextTitle = ctxTitle)).small.ui,
          ArtworkComponents.downloadButton(rev, state.blobLinks, lang),
          ArtworkComponents.copyLinkButton(
            rev,
            state.blobLinks,
            lang,
            onCopied = state.notifyLinkCopied
          )
        )
      ),
      rev.preflight match {
        case Some(rep) =>
          div(
            stackXs,
            rep.checks.map { ch =>
              val (tone, detail) = ch.outcome match
                case CheckOutcome.Passed       => (BadgeTone.Emerald, "OK")
                case CheckOutcome.Warning(msg) => (BadgeTone.Amber, msg)
                case CheckOutcome.Failed(msg)  => (BadgeTone.Rose, msg)
              div(
                rowSm,
                flexWrap := "wrap",
                badge(ch.kind.toString, tone),
                span(fontSize := "12px", color := inkSecondary, detail)
              )
            }
          )
        case None => emptyNode
      },

      art.status match {
        case ArtworkStatus.ChangesRequested(notes) =>
          alertBanner(
            BadgeTone.Amber,
            span(if isCs then "Požadavek na opravu" else "Re-upload Feedback"),
            List(notes.value)
          )
        case ArtworkStatus.Rejected(reason) =>
          alertBanner(
            BadgeTone.Rose,
            span(if isCs then "Důvod zamítnutí" else "Rejection Reason"),
            List(reason.value)
          )
        case _ => emptyNode
      }
    )

  private def reviewActions(art: ArtworkSubmissionView, ord: OrderView, lang: Language): HtmlElement =
    val isCs      = lang == Language.Cs
    val rev       = art.latestRevision
    val hasIssues = rev.preflight.exists(_.checks.exists(_.outcome != CheckOutcome.Passed))
    div(
      display.contents,
      if !hasIssues then
        Button(
          i18n.t("adm-od-artwork-approve"),
          dialog.open(
            ConfirmDialog.Config(
              title = if isCs then "Schválit tisková data" else "Approve Artwork",
              message =
                if isCs then s"Schválit soubor „${rev.file.fileName.value}“ pro výrobu?"
                else s"Approve “${rev.file.fileName.value}” for production?",
              confirmLabel = if isCs then "Schválit" else "Approve",
              cancelLabel = if isCs then "Zrušit" else "Cancel",
              tone = ConfirmDialog.DialogTone.Primary,
              onConfirm = _ => state.approveArtwork(ord.id, art.id, overrideFailures = false)
            )
          )
        ).primary.small.ui
      else emptyNode,
      Button(
        i18n.t("adm-od-artwork-override"),
        dialog.open(
          ConfirmDialog.Config(
            title = if isCs then "Schválit s upozorněním (výjimka)"
            else "Approve with Warning Confirmation",
            message =
              if isCs then
                s"Soubor „${rev.file.fileName.value}“ má preflight upozornění/chyby. Potvrďte, že přesto schvalujete data pro tisk."
              else
                s"“${rev.file.fileName.value}” has preflight warnings or failures. Confirm that you want to override and approve it for press anyway."
            ,
            confirmLabel = if isCs then "Potvrdit a schválit" else "Confirm & Approve",
            cancelLabel = if isCs then "Zrušit" else "Cancel",
            tone = ConfirmDialog.DialogTone.Amber,
            onConfirm = _ => state.approveArtwork(ord.id, art.id, overrideFailures = true)
          )
        )
      ).small
        .mods(if hasIssues then
          Seq(
            backgroundColor := amberSoft,
            color           := amberInk,
            border          := s"1px solid ${amberBorder}"
          )
        else emptyMod)
        .ui,
      Button(
        i18n.t("adm-od-artwork-request-changes"),
        dialog.open(
          ConfirmDialog.Config(
            title = if isCs then "Vyžádat nové nahrání dat" else "Request Artwork Re-upload",
            message = if isCs then s"Zákazník uvidí tuto zprávu u objednávky a bude moci nahrát opravený soubor."
            else s"The customer will see this feedback on their order and be prompted to re-upload a corrected file.",
            confirmLabel = if isCs then "Odeslat požadavek" else "Request Re-upload",
            cancelLabel = if isCs then "Zrušit" else "Cancel",
            tone = ConfirmDialog.DialogTone.Amber,
            reasonLabel = Some(if isCs then "Instrukce pro zákazníka" else "Feedback for customer"),
            reasonPlaceholder = Some(if isCs then "Např. nahrajte prosím PDF 300 DPI CMYK se spadávkou 3 mm..."
            else "e.g. Please re-upload at 300 DPI CMYK with 3mm bleed..."),
            reasonRequired = true,
            reasonErrorText = if isCs then "Popište prosím požadované úpravy."
            else "Please describe the required fixes.",
            onConfirm = msgOpt => state.requestArtworkChanges(ord.id, art.id, msgOpt.getOrElse(""))
          )
        )
      ).small.ui,
      Button(
        i18n.t("adm-od-artwork-reject"),
        dialog.open(
          ConfirmDialog.Config(
            title = if isCs then "Zamítnout tisková data" else "Reject Artwork",
            message = if isCs then s"Zamítnout soubor „${rev.file.fileName.value}“ jako nepoužitelný pro výrobu?"
            else s"Reject “${rev.file.fileName.value}” as unsuitable for production?",
            confirmLabel = if isCs then "Zamítnout" else "Reject",
            cancelLabel = if isCs then "Zrušit" else "Cancel",
            tone = ConfirmDialog.DialogTone.Danger,
            reasonLabel = Some(if isCs then "Důvod zamítnutí" else "Rejection reason"),
            reasonPlaceholder = Some(if isCs then "Např. poškozený soubor / nekompatibilní formát..."
            else "e.g. Corrupted file / incompatible format..."),
            reasonRequired = true,
            reasonErrorText =
              if isCs then "Zadejte důvod zamítnutí." else "Please enter a rejection reason.",
            onConfirm = rOpt => state.rejectArtwork(ord.id, art.id, rOpt.getOrElse(""))
          )
        )
      ).danger.small.ui
    )

  private def revisions(art: ArtworkSubmissionView, ord: OrderView, lang: Language): HtmlElement =
    val rev      = art.latestRevision
    val ctxTitle = previewTitle(art, ord, lang)
    div(
      flexDirection.column,
      gap             := "6px",
      padding         := "10px",
      borderRadius    := "10px",
      backgroundColor := surface,
      border          := s"1px solid ${Palette.edge}",
      art.allRevisions.reverse.map { r =>
        div(
          rowBetween,
          flexWrap        := "wrap",
          padding         := "6px 8px",
          borderRadius    := "8px",
          backgroundColor := surfaceAlt,
          div(
            rowXs,
            flexWrap := "wrap",
            badge(
              s"v${r.revisionNumber}",
              if r.revisionNumber == rev.revisionNumber then BadgeTone.Brand
              else BadgeTone.Neutral
            ),
            span(fontSize := "12px", fontWeight := "600", color := ink, r.file.fileName.value),
            span(
              smallText,
              s"${ArtworkComponents.formatFileSize(r.file.original.size)} · ${formatInstant(r.uploadedAt)}"
            )
          ),
          div(
            rowXs,
            Button(
              i18n.t("adm-od-artwork-preview"),
              state.artworkPreview
                .open(art, revisionNumber = Some(r.revisionNumber), contextTitle = ctxTitle)
            ).ghost.small.ui,
            ArtworkComponents.downloadButton(r, state.blobLinks, lang)
          )
        )
      }
    )

  /** Manufacturing PDFs of an artwork made in the Design Studio: pick a press profile, generate, download. */
  private final class PdfPanel(artworkId: ArtworkId, art: Signal[ArtworkSubmissionView]):
    private val snapshot: Signal[Option[DesignSnapshot]] = art
      .combineWithFn(state.selectedOrderSnapshots.signal)((a, snapshots) =>
        a.source match
          case ArtworkSource.DesignStudio(_, id) =>
            snapshots.find(s => id.contains(s.id)).orElse(snapshots.find(_.artworkId == artworkId))
          case ArtworkSource.CustomerUpload => None
      )
      .distinct

    private val outputs: Signal[List[ProductionOutput]] = snapshot
      .combineWithFn(state.selectedOrderProductionOutputs.signal)((snap, all) =>
        all.filter(output => snap.exists(_.id == output.snapshotId))
      )
      .distinct

    private val profiles: Signal[List[ProductionProfile]] =
      state.productionProfiles.mapDistinct(all => if all.nonEmpty then all else ProductionProfiles.all)

    private val pick: VarRef[Option[ProductionProfileId]] = VarRef(None)

    private def chosen(snap: Signal[DesignSnapshot]): Signal[ProductionProfileId] =
      snap.combineWithFn(pick.signal)((s, picked) => picked.getOrElse(ProductionProfiles.recommendFor(s.document).id))

    private def refresh: UIO[Unit] = order.current.flatMap(ord => state.refreshOrderDetail(ord.id))

    private def generate(snap: Signal[DesignSnapshot]): UIO[Unit] =
      for
        ord     <- order.current
        s       <- snap.current
        profile <- chosen(snap).current
        _       <- state.generateProductionPdf(ord.id, s.id, profile)
      yield ()

    val ui: HtmlElement =
      div(display.contents, child.maybe <-- snapshot.splitOption((_, snap) => panel(snap)))

    private def panel(snap: Signal[DesignSnapshot]): HtmlElement =
      val generating =
        snap.combineWithFn(state.generatingProductionFor.signal)((s, busy) => busy.contains(s.id)).distinct
      div(
        flexDirection.column,
        gap             := "8px",
        padding         := "10px",
        borderRadius    := "10px",
        backgroundColor := surface,
        border          := s"1px solid ${Palette.edge}",
        div(
          rowBetween,
          flexWrap := "wrap",
          div(
            rowXs,
            Icons(Icon.FileText, 14),
            span(fontWeight := "700", fontSize := "13px", color := ink, child.text <-- i18n.t("adm-od-pdf-title")),
            child <-- snap.map(s => badge(s"${s.name} · r${s.sourceRevision}", BadgeTone.Neutral))
          ),
          Button(i18n.t("adm-od-pdf-refresh"), refresh).small
            .mods(hidden <-- outputs.map(!_.exists(isPending)))
            .ui
        ),
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "8px",
          flexWrap   := "wrap",
          SelectField
            .controlled[ProductionProfileId](
              chosen(snap).map(Some(_)),
              pick.set,
              s"pdf-profile-${artworkId.value}",
              profiles.map(_.map(_.id))
            )(id => profiles.map(_.find(_.id == id).fold(id.value)(_.name)))
            .ariaLabel(i18n.t("adm-od-pdf-profile-label"))
            .small
            .ui,
          Button(
            generating.flatMapSwitch(busy => i18n.t(if busy then "adm-od-pdf-generating" else "adm-od-pdf-generate")),
            generate(snap)
          ).primary.small.loading(generating).ui
        ),
        child <-- outputs.map(outputList)
      )

    private def outputList(snapOutputs: List[ProductionOutput]): HtmlElement =
      if snapOutputs.isEmpty then p(smallText, margin := "0", child.text <-- i18n.t("adm-od-pdf-empty"))
      else
        div(
          stackXs,
          snapOutputs.map { out =>
            val (stKey, stTone) = out.status match
              case ProductionOutputStatus.Ready      => ("adm-od-pdf-status-ready", BadgeTone.Emerald)
              case ProductionOutputStatus.Generating => ("adm-od-pdf-status-generating", BadgeTone.Amber)
              case ProductionOutputStatus.Queued     => ("adm-od-pdf-status-queued", BadgeTone.Neutral)
              case ProductionOutputStatus.Failed(_)  => ("adm-od-pdf-status-failed", BadgeTone.Rose)

            div(
              flexDirection.column,
              gap             := "6px",
              padding         := "8px",
              borderRadius    := "8px",
              backgroundColor := surfaceAlt,
              border          := s"1px solid ${Palette.edge}",
              div(
                rowBetween,
                flexWrap := "wrap",
                div(
                  rowXs,
                  flexWrap := "wrap",
                  span(fontWeight := "600", fontSize := "12px", color := ink, out.profileName),
                  badge(out.ripProvider.toString, BadgeTone.Brand),
                  reactiveBadge(i18n.t(stKey), stTone),
                  span(smallText, formatInstant(out.createdAt))
                ),
                if out.files.nonEmpty then
                  div(
                    rowXs,
                    flexWrap := "wrap",
                    out.files.map { f =>
                      val dlKey = f.role match
                        case ProductionFileRole.Combined => "adm-od-pdf-download-combined"
                        case ProductionFileRole.Print    =>
                          if out.files.size == 1 then "adm-od-pdf-download-combined"
                          else "adm-od-pdf-download-print"
                        case ProductionFileRole.Cut => "adm-od-pdf-download-cut"
                      Button(i18n.t(dlKey), state.downloadProductionPdf(out.id, f.role)).small.icon(Icon.Download).ui
                    }
                  )
                else emptyNode
              ),
              out.status match
                case ProductionOutputStatus.Failed(reason) =>
                  span(fontSize := "12px", color := Palette.roseInk, reason)
                case _ => emptyNode
            )
          }
        )

private[views] object OrderArtwork:

  private final case class MissingSlot(
      orderId: OrderId,
      lineIndex: Int,
      product: LocalizedString,
      component: ComponentSnapshot
  )

  private def isPending(output: ProductionOutput): Boolean = output.status match
    case ProductionOutputStatus.Queued | ProductionOutputStatus.Generating => true
    case ProductionOutputStatus.Ready | ProductionOutputStatus.Failed(_)   => false
