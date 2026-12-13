package mpbuilder.notifications.templates

import mpbuilder.notifications.*
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

/** Store branding used when rendering e-mail templates. `storefrontUrl` (the storefront's public base URL) turns
  * on the links to the customer's order; without it mails carry no links.
  */
final case class BrandingSettings(
    shopName: String = "PrintCraft Studio",
    storefrontUrl: Option[String] = None
):
  /** The storefront page following the order: *My account*, or a guest order's own page (`#/order/<key>`). */
  def orderUrl(page: OrderPage): Option[String] =
    storefrontUrl.map(_.stripSuffix("/")).map { base =>
      page match
        case OrderPage.Account    => s"$base/#/account"
        case OrderPage.Guest(key) => s"$base/#/order/$key"
    }

/** [[NotificationRenderer]] adapter for [[NotificationChannel.Email]] in English and Czech. */
final class EmailNotificationRenderer(branding: BrandingSettings = BrandingSettings()) extends NotificationRenderer:
  override def render(
      content: NotificationContent,
      recipient: Recipient
  ): EitherT[IO, NotificationError, RenderedMessage] =
    if recipient.channel != NotificationChannel.Email then
      Effects.fail(NotificationError.UnsupportedChannel(recipient.channel))
    else Effects.pure(EmailTemplates.render(content, recipient, branding))

/** Customer e-mail templates in English and Czech.
  *
  * Each [[NotificationContent]] becomes a small [[EmailTemplates.Mail]] (subject + blocks), which is rendered twice:
  * as plain text and as simple, inline-styled HTML that survives mail clients. Plain Scala instead of a template
  * engine: placeholders are compile-checked, every kind must be handled, and the browser demo renders the same mails.
  */
object EmailTemplates:

  /** Content blocks a mail is made of. */
  enum Block:
    case Para(text: String)

    /** Highlighted quote of what staff wrote (hold reason, artwork notes, …). */
    case Callout(label: String, text: String)

    /** Label/value rows; `total` is rendered emphasised under them. */
    case Table(rows: List[(String, String)], total: Option[(String, String)] = None)
    case Button(label: String, url: String)

  final case class Mail(subject: String, heading: String, blocks: List[Block])

  def render(
      content: NotificationContent,
      recipient: Recipient,
      branding: BrandingSettings = BrandingSettings()
  ): RenderedMessage.Email =
    val lang     = recipient.language
    val mail     = compose(content, lang, branding)
    val L        = labels(lang)
    val greeting = lang match
      case Language.En => Option(recipient.name.trim).filter(_.nonEmpty).fold("Hello,")(n => s"Hello $n,")
      case Language.Cs => "Dobrý den,"
    val signOff = List(L.questions, s"${L.thanks}\n${L.team(branding.shopName)}")
    RenderedMessage.Email(
      subject = s"${mail.subject} | ${branding.shopName}",
      text = renderText(greeting, mail, signOff),
      html = renderHtml(greeting, mail, signOff, branding.shopName, lang)
    )

  // ── Content per kind ───────────────────────────────────────────────────────

  private def compose(content: NotificationContent, lang: Language, branding: BrandingSettings): Mail =
    val L                                  = labels(lang)
    def money(m: Money, c: Currency)       = MoneyFormat(m, c, lang)
    def link(order: OrderRef): List[Block] =
      branding.orderUrl(order.page).map(url => Block.Button(L.viewOrder, url)).toList
    // A guest's link is the only way back to the order: say so, and that it opens the order for anyone holding it.
    def keepLink(order: OrderRef): List[Block] = order.page match
      case _: OrderPage.Guest if branding.storefrontUrl.isDefined => List(Block.Para(L.keepLink))
      case _                                                      => Nil
    def isCs = lang == Language.Cs

    content match
      case NotificationContent.OrderReceived(order, lines, total, currency, delivery, payment) =>
        val rows = lines.map { l =>
          l.description -> (if l.copies > 1 then s"${l.copies} × ${l.quantity} ${L.pcs}" else s"${l.quantity} ${L.pcs}")
        }
        val deliveryBlock = delivery match
          case DeliveryInfo.Pickup(p) =>
            Block.Para(
              s"${L.pickupAt} ${p.name}, ${p.address}" + p.openingHours.fold("")(h => s" (${L.openingHours}: $h)") + "."
            )
          case DeliveryInfo.Courier(service, address) =>
            Block.Para(s"${L.deliveredBy} $service ${L.to} $address.")
        val paymentBlocks = payment match
          case PaymentInfo.BankTransfer(iban, bic, holder, vs) =>
            List(
              Block.Para(
                if isCs then "Objednávku prosím uhraďte bankovním převodem. Jakmile platbu přijmeme, dáme vám vědět."
                else "Please pay by bank transfer. We will let you know as soon as the payment arrives."
              ),
              Block.Table(
                List(
                  (if isCs then "Účet (IBAN)" else "Account (IBAN)") -> iban
                ) ++ bic.map(b => "BIC" -> b).toList ++ List(
                  (if isCs then "Majitel účtu" else "Account holder")       -> holder,
                  (if isCs then "Variabilní symbol" else "Variable symbol") -> vs
                ),
                total = Some((if isCs then "Částka" else "Amount") -> money(total, currency))
              )
            )
          case PaymentInfo.Card =>
            List(
              Block.Para(
                if isCs then "Platba kartou: potvrzení platby vám pošleme zvlášť."
                else "Card payment: we will confirm the payment separately."
              )
            )
          case PaymentInfo.OnAccount(dueDays) =>
            val due = dueDays.fold("")(d => if isCs then s" se splatností $d dní" else s", due in $d days")
            List(
              Block.Para(
                if isCs then s"Fakturu vystavíme na váš účet$due." else s"We will invoice your account$due."
              )
            )
        Mail(
          subject =
            if isCs then s"Přijali jsme vaši objednávku ${order.number}" else s"We received your order ${order.number}",
          heading =
            if isCs then s"Děkujeme za objednávku ${order.number}" else s"Thank you for your order ${order.number}",
          blocks = List(
            Block.Para(
              if isCs then
                "Vaši objednávku jsme přijali. Než ji pošleme do výroby, zkontrolujeme tiskové podklady — pokud bude něco potřeba upravit, ozveme se."
              else
                "We have received your order. Before it goes to production we check your print files — if anything needs fixing, we will get in touch."
            ),
            Block.Table(rows, total = Some(L.totalInclVat -> money(total, currency))),
            deliveryBlock
          ) ++ paymentBlocks ++ keepLink(order) ++ link(order)
        )

      case NotificationContent.PaymentReceived(order, amount, currency) =>
        Mail(
          subject =
            if isCs then s"Platba za objednávku ${order.number} přijata"
            else s"Payment received for order ${order.number}",
          heading = if isCs then "Platba přijata" else "Payment received",
          blocks = List(
            Block.Para(
              if isCs then s"Obdrželi jsme platbu ${money(amount, currency)} za objednávku ${order.number}. Děkujeme!"
              else s"We have received your payment of ${money(amount, currency)} for order ${order.number}. Thank you!"
            )
          ) ++ link(order)
        )

      case NotificationContent.OrderAccepted(order) =>
        Mail(
          subject =
            if isCs then s"Objednávka ${order.number} je přijata ke zpracování" else s"Order ${order.number} accepted",
          heading = if isCs then "Objednávku jsme přijali ke zpracování" else "Your order is accepted",
          blocks = List(
            Block.Para(
              if isCs then s"Podklady k objednávce ${order.number} jsou v pořádku a objednávka míří do výroby."
              else s"The print files for order ${order.number} are fine and the order is heading into production."
            )
          ) ++ link(order)
        )

      case NotificationContent.OrderOnHold(order, reason) =>
        Mail(
          subject =
            if isCs then s"Objednávka ${order.number} je pozastavena" else s"Order ${order.number} is on hold",
          heading = if isCs then "Objednávku jsme pozastavili" else "Your order is on hold",
          blocks = List(
            Block.Para(
              if isCs then
                s"Objednávku ${order.number} jsme museli pozastavit. Abychom mohli pokračovat, potřebujeme od vás reakci:"
              else s"We had to put order ${order.number} on hold. We need your input to continue:"
            ),
            Block.Callout(L.reason, reason),
            Block.Para(if isCs then "Stačí odpovědět na tento e-mail." else "Simply reply to this e-mail.")
          ) ++ link(order)
        )

      case NotificationContent.OrderResumed(order) =>
        Mail(
          subject = if isCs then s"Objednávka ${order.number} pokračuje" else s"Order ${order.number} resumed",
          heading = if isCs then "Pokračujeme ve zpracování" else "We are back on it",
          blocks = List(
            Block.Para(
              if isCs then s"Objednávka ${order.number} už není pozastavená a pokračujeme v jejím zpracování."
              else s"Order ${order.number} is no longer on hold and we are processing it again."
            )
          ) ++ link(order)
        )

      case NotificationContent.ReadyForPickup(order, place) =>
        val where = place.fold(
          if isCs then "na naší provozovně" else "at our shop"
        )(p => s"${p.name}, ${p.address}")
        Mail(
          subject =
            if isCs then s"Objednávka ${order.number} je připravena k vyzvednutí"
            else s"Order ${order.number} is ready for pickup",
          heading = if isCs then "Připraveno k vyzvednutí" else "Ready for pickup",
          blocks = List(
            Block.Para(
              if isCs then s"Objednávka ${order.number} je hotová a čeká na vás: $where."
              else s"Order ${order.number} is done and waiting for you: $where."
            )
          ) ++ place.flatMap(_.openingHours).map(h => Block.Table(List(L.openingHours -> h))).toList ++ link(order)
        )

      case NotificationContent.OrderDispatched(order, service) =>
        val via = service.fold("")(s => if isCs then s" přepravní službou $s" else s" with $s")
        Mail(
          subject = if isCs then s"Objednávka ${order.number} je na cestě" else s"Order ${order.number} is on its way",
          heading = if isCs then "Objednávka je na cestě" else "Your order is on its way",
          blocks = List(
            Block.Para(
              if isCs then s"Objednávku ${order.number} jsme odeslali$via."
              else s"We have dispatched order ${order.number}$via."
            )
          ) ++ link(order)
        )

      case NotificationContent.OrderCancelled(order, reason) =>
        Mail(
          subject = if isCs then s"Objednávka ${order.number} byla zrušena" else s"Order ${order.number} was cancelled",
          heading = if isCs then "Objednávka zrušena" else "Order cancelled",
          blocks = List(
            Block.Para(
              if isCs then s"Objednávka ${order.number} byla zrušena." else s"Order ${order.number} was cancelled."
            ),
            Block.Callout(L.reason, reason),
            Block.Para(
              if isCs then
                "Pokud jste již platili, peníze vám vrátíme. Pokud jde o omyl, odpovězte prosím na tento e-mail."
              else "If you have already paid, we will refund you. If this is a mistake, please reply to this e-mail."
            )
          ) ++ link(order)
        )

      case NotificationContent.ArtworkChangesRequested(order, item, notes) =>
        Mail(
          subject =
            if isCs then s"Objednávka ${order.number}: potřebujeme upravené podklady"
            else s"Order ${order.number}: please upload new artwork",
          heading = if isCs then "Potřebujeme upravené tiskové podklady" else "We need updated artwork",
          blocks = List(
            Block.Para(
              if isCs then
                s"Při kontrole podkladů k položce „$item“ objednávky ${order.number} jsme narazili na problém. Nahrajte prosím upravený soubor."
              else
                s"While checking the print file for “$item” in order ${order.number} we found a problem. Please upload a corrected file."
            ),
            Block.Callout(L.prepressNotes, notes)
          ) ++ branding
            .orderUrl(order.page)
            .fold(
              List(
                Block.Para(
                  if isCs then "Upravený soubor nám můžete poslat odpovědí na tento e-mail."
                  else "You can send the corrected file by replying to this e-mail."
                )
              )
            )(url => List(Block.Button(L.uploadArtwork, url)))
        )

      case NotificationContent.ArtworkRejected(order, item, reason) =>
        Mail(
          subject =
            if isCs then s"Objednávka ${order.number}: podklady nelze použít"
            else s"Order ${order.number}: artwork rejected",
          heading = if isCs then "Tiskové podklady nelze použít" else "We cannot print this artwork",
          blocks = List(
            Block.Para(
              if isCs then s"Soubor k položce „$item“ objednávky ${order.number} nemůžeme použít pro tisk."
              else s"We cannot use the file for “$item” in order ${order.number} for printing."
            ),
            Block.Callout(L.reason, reason),
            Block.Para(
              if isCs then "Odpovězte prosím na tento e-mail a domluvíme se, jak dál."
              else "Please reply to this e-mail so we can agree on how to proceed."
            )
          ) ++ link(order)
        )

      case NotificationContent.LoginOtp(code, expiresInMinutes) =>
        val expiryCs =
          if expiresInMinutes == 1 then "1 minutu"
          else if expiresInMinutes >= 2 && expiresInMinutes <= 4 then s"$expiresInMinutes minuty"
          else s"$expiresInMinutes minut"
        val expiryEn = if expiresInMinutes == 1 then "1 minute" else s"$expiresInMinutes minutes"
        Mail(
          subject =
            if isCs then s"Váš přihlašovací kód: $code"
            else s"Your sign-in code: $code",
          heading = if isCs then "Přihlašovací kód" else "Your sign-in code",
          blocks = List(
            Block.Para(
              if isCs then s"Pro přihlášení do svého účtu zadejte tento jednorázový kód. Kód je platný $expiryCs."
              else s"Use this one-time code to sign in to your account. It expires in $expiryEn."
            ),
            Block.Callout(if isCs then "Jednorázový kód" else "One-time code", code),
            Block.Para(
              if isCs then "Pokud jste o přihlášení nežádali, můžete tento e-mail bezpečně ignorovat."
              else "If you did not request this code, you can safely ignore this e-mail."
            )
          )
        )

  // ── Shared wording ─────────────────────────────────────────────────────────

  private final case class Labels(
      viewOrder: String,
      uploadArtwork: String,
      keepLink: String,
      totalInclVat: String,
      pcs: String,
      reason: String,
      prepressNotes: String,
      pickupAt: String,
      openingHours: String,
      deliveredBy: String,
      to: String,
      questions: String,
      thanks: String,
      team: String => String
  )

  private def labels(lang: Language): Labels = lang match
    case Language.En =>
      Labels(
        viewOrder = "View your order",
        uploadArtwork = "Upload a corrected file",
        keepLink =
          "Keep this e-mail: the button below opens your order, where you can follow its progress and upload print files. Anyone with the link can see the order, so do not share it.",
        totalInclVat = "Total incl. VAT & delivery",
        pcs = "pcs",
        reason = "Reason",
        prepressNotes = "Notes from our prepress team",
        pickupAt = "Pickup at",
        openingHours = "Opening hours",
        deliveredBy = "Delivery by",
        to = "to",
        questions = "Questions? Just reply to this e-mail.",
        thanks = "Thank you,",
        team = shop => s"the $shop team"
      )
    case Language.Cs =>
      Labels(
        viewOrder = "Zobrazit objednávku",
        uploadArtwork = "Nahrát upravený soubor",
        keepLink =
          "Tento e-mail si uschovejte: tlačítko níže otevře vaši objednávku, kde můžete sledovat její průběh a nahrávat tisková data. Objednávku uvidí každý, kdo má odkaz, proto jej nikomu nepřeposílejte.",
        totalInclVat = "Celkem vč. DPH a dopravy",
        pcs = "ks",
        reason = "Důvod",
        prepressNotes = "Poznámka z předtiskové přípravy",
        pickupAt = "Vyzvednutí:",
        openingHours = "Otevírací doba",
        deliveredBy = "Doručí",
        to = "na adresu",
        questions = "Máte dotaz? Stačí odpovědět na tento e-mail.",
        thanks = "Děkujeme,",
        team = shop => s"tým $shop"
      )

  // ── Renderers ──────────────────────────────────────────────────────────────

  private def renderText(greeting: String, mail: Mail, signOff: List[String]): String =
    val body = mail.blocks.map {
      case Block.Para(t)            => t
      case Block.Callout(label, t)  => s"$label:\n" + t.linesIterator.map(l => s"> $l").mkString("\n")
      case Block.Table(rows, total) =>
        val all   = rows ++ total.toList
        val width = all.map(_._1.length).maxOption.getOrElse(0)
        val lines = rows.map((k, v) => s"  ${k.padTo(width, ' ')}  $v")
        (lines ++ total.toList.map((k, v) => s"  ${k.padTo(width, ' ')}  $v")).mkString("\n")
      case Block.Button(label, url) => s"$label: $url"
    }
    (List(greeting, mail.heading) ++ body ++ signOff).mkString("\n\n") + "\n"

  private val ink    = "#1f2937"
  private val muted  = "#6b7280"
  private val accent = "#4f46e5"
  private val line   = "#e5e7eb"

  private def renderHtml(
      greeting: String,
      mail: Mail,
      signOff: List[String],
      shopName: String,
      lang: Language
  ): String =
    val p    = s"margin:0 0 16px;font-size:15px;line-height:1.55;color:$ink"
    val body = mail.blocks.map {
      case Block.Para(t)           => s"""<p style="$p">${esc(t)}</p>"""
      case Block.Callout(label, t) =>
        s"""<div style="margin:0 0 16px;padding:12px 16px;border-left:4px solid #f59e0b;background:#fffbeb;border-radius:4px">""" +
          s"""<div style="font-size:12px;font-weight:700;text-transform:uppercase;letter-spacing:.04em;color:#92400e;margin-bottom:4px">${esc(
              label
            )}</div>""" +
          s"""<div style="font-size:15px;line-height:1.5;color:$ink;white-space:pre-line">${esc(t)}</div></div>"""
      case Block.Table(rows, total) =>
        val cell = s"padding:8px 0;border-bottom:1px solid $line;font-size:14px;color:$ink"
        val trs  = rows.map((k, v) =>
          s"""<tr><td style="$cell">${esc(k)}</td><td style="$cell;text-align:right;white-space:nowrap">${esc(
              v
            )}</td></tr>"""
        )
        val tot = total.toList.map((k, v) =>
          s"""<tr><td style="padding:10px 0;font-size:15px;font-weight:700;color:$ink">${esc(k)}</td>""" +
            s"""<td style="padding:10px 0;font-size:15px;font-weight:700;color:$ink;text-align:right;white-space:nowrap">${esc(
                v
              )}</td></tr>"""
        )
        s"""<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="border-collapse:collapse;margin:0 0 16px">${(trs ++ tot).mkString}</table>"""
      case Block.Button(label, url) =>
        s"""<p style="margin:8px 0 24px"><a href="${esc(
            url
          )}" style="display:inline-block;padding:12px 20px;background:$accent;color:#ffffff;text-decoration:none;border-radius:6px;font-weight:600;font-size:15px">${esc(
            label
          )}</a></p>"""
    }
    val footer = signOff.map(s =>
      s"""<p style="margin:0 0 8px;font-size:14px;line-height:1.5;color:$muted;white-space:pre-line">${esc(s)}</p>"""
    )
    s"""<!doctype html>
       |<html lang="${lang.code}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${esc(
        mail.subject
      )}</title></head>
       |<body style="margin:0;padding:0;background:#f3f4f6;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif">
       |<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background:#f3f4f6"><tr><td align="center" style="padding:24px 12px">
       |<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="max-width:600px;background:#ffffff;border-radius:8px;border:1px solid $line">
       |<tr><td style="padding:20px 28px;border-bottom:1px solid $line;font-size:18px;font-weight:700;color:$accent">${esc(
        shopName
      )}</td></tr>
       |<tr><td style="padding:28px">
       |<p style="$p">${esc(greeting)}</p>
       |<h1 style="margin:0 0 16px;font-size:22px;line-height:1.3;color:$ink">${esc(mail.heading)}</h1>
       |${body.mkString("\n")}
       |<div style="margin-top:24px;padding-top:16px;border-top:1px solid $line">${footer.mkString}</div>
       |</td></tr></table>
       |</td></tr></table>
       |</body></html>
       |""".stripMargin

  private def esc(s: String): String =
    val b = new StringBuilder(s.length + 16)
    s.foreach {
      case '&'  => b.append("&amp;")
      case '<'  => b.append("&lt;")
      case '>'  => b.append("&gt;")
      case '"'  => b.append("&quot;")
      case '\'' => b.append("&#39;")
      case c    => b.append(c)
    }
    b.toString

/** Money as customers read it in each language (`1 234,50 Kč` / `CZK 1,234.50`). */
object MoneyFormat:
  def apply(money: Money, currency: Currency, lang: Language): String =
    val rounded            = money.rounded.value.setScale(2, BigDecimal.RoundingMode.HALF_UP)
    val neg                = rounded < 0
    val parts              = rounded.abs.toString.split('.')
    val (groupSep, decSep) = if lang == Language.Cs then ("\u00a0", ",") else (",", ".")
    val grouped            = parts(0).reverse.grouped(3).mkString(groupSep).reverse
    val num                = s"${if neg then "−" else ""}$grouped$decSep${parts.lift(1).getOrElse("00")}"
    currency match
      case Currency.CZK => if lang == Language.Cs then s"$num\u00a0Kč" else s"CZK $num"
      case Currency.EUR => if lang == Language.Cs then s"$num\u00a0€" else s"€$num"
      case Currency.USD => s"$$$num"
      case Currency.GBP => s"£$num"
