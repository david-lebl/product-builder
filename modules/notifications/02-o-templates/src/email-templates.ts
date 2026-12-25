import type {
  DeliveryInfo,
  NotificationContent,
  OrderRef,
  PaymentInfo,
  Recipient,
  RenderedMessage,
} from '@mpb/notifications-core'
import { absurd, type Case, type Language } from '@mpb/shared'
import { BrandingSettings } from './branding.ts'
import { labels } from './labels.ts'
import { type Block, button, callout, type Frame, type Mail, para, renderHtml, renderText, table } from './mail.ts'
import { formatMoney } from './money-format.ts'

/** Customer e-mail templates in English and Czech. Each content becomes a small [[Mail]] (subject + blocks) rendered
 * twice: as plain text and as HTML. Plain code instead of a template engine: placeholders are compile-checked, every
 * kind must be handled, and the browser demo renders the same mails.
 */
export const EmailTemplates = {
  render(
    content: NotificationContent,
    recipient: Recipient,
    branding: BrandingSettings = BrandingSettings.default,
  ): Case<RenderedMessage, 'Email'> {
    const { shopName } = branding
    const lang = recipient.language
    const name = recipient.name.trim()
    const l = labels[lang]
    const mail = compose(content, lang, branding)
    const frame: Frame = {
      greeting: lang === 'Cs' ? 'Dobrý den,' : name ? `Hello ${name},` : 'Hello,',
      signOff: [l.questions, `${l.thanks}\n${l.team(shopName)}`],
      shopName,
      lang,
    }
    return {
      _tag: 'Email',
      subject: `${mail.subject} | ${shopName}`,
      text: renderText(mail, frame),
      html: renderHtml(mail, frame),
    }
  },
}

function compose(content: NotificationContent, lang: Language, branding: BrandingSettings): Mail {
  const l = labels[lang]
  const t = (en: string, cs: string): string => (lang === 'Cs' ? cs : en)
  const link = (order: OrderRef): Block[] => {
    const url = BrandingSettings.orderUrl(branding, order.page)
    return url === undefined ? [] : [button(l.viewOrder, url)]
  }

  switch (content._tag) {
    case 'OrderReceived': {
      const { order, lines, delivery, payment } = content
      const n = order.number
      const total = formatMoney(content.totalGross, content.currency, lang)
      const rows = lines.map(({ description, quantity, copies }): [string, string] => [
        description,
        copies > 1 ? `${copies} × ${quantity} ${l.pcs}` : `${quantity} ${l.pcs}`,
      ])
      // A guest's link is the only way back to the order: say so, and that it opens the order for anyone holding it.
      const keepLink = order.page._tag === 'Guest' && branding.storefrontUrl !== undefined ? [para(l.keepLink)] : []
      return {
        subject: t(`We received your order ${n}`, `Přijali jsme vaši objednávku ${n}`),
        heading: t(`Thank you for your order ${n}`, `Děkujeme za objednávku ${n}`),
        blocks: [
          para(
            t(
              'We have received your order. Before it goes to production we check your print files — if anything needs fixing, we will get in touch.',
              'Vaši objednávku jsme přijali. Než ji pošleme do výroby, zkontrolujeme tiskové podklady — pokud bude něco potřeba upravit, ozveme se.',
            ),
          ),
          table(rows, [l.totalInclVat, total]),
          para(deliveryText(delivery, lang)),
          ...paymentBlocks(payment, total, lang),
          ...keepLink,
          ...link(order),
        ],
      }
    }

    case 'PaymentReceived': {
      const { order } = content
      const n = order.number
      const amount = formatMoney(content.amount, content.currency, lang)
      return {
        subject: t(`Payment received for order ${n}`, `Platba za objednávku ${n} přijata`),
        heading: t('Payment received', 'Platba přijata'),
        blocks: [
          para(
            t(
              `We have received your payment of ${amount} for order ${n}. Thank you!`,
              `Obdrželi jsme platbu ${amount} za objednávku ${n}. Děkujeme!`,
            ),
          ),
          ...link(order),
        ],
      }
    }

    case 'OrderAccepted': {
      const n = content.order.number
      return {
        subject: t(`Order ${n} accepted`, `Objednávka ${n} je přijata ke zpracování`),
        heading: t('Your order is accepted', 'Objednávku jsme přijali ke zpracování'),
        blocks: [
          para(
            t(
              `The print files for order ${n} are fine and the order is heading into production.`,
              `Podklady k objednávce ${n} jsou v pořádku a objednávka míří do výroby.`,
            ),
          ),
          ...link(content.order),
        ],
      }
    }

    case 'OrderOnHold': {
      const n = content.order.number
      return {
        subject: t(`Order ${n} is on hold`, `Objednávka ${n} je pozastavena`),
        heading: t('Your order is on hold', 'Objednávku jsme pozastavili'),
        blocks: [
          para(
            t(
              `We had to put order ${n} on hold. We need your input to continue:`,
              `Objednávku ${n} jsme museli pozastavit. Abychom mohli pokračovat, potřebujeme od vás reakci:`,
            ),
          ),
          callout(l.reason, content.reason),
          para(t('Simply reply to this e-mail.', 'Stačí odpovědět na tento e-mail.')),
          ...link(content.order),
        ],
      }
    }

    case 'OrderResumed': {
      const n = content.order.number
      return {
        subject: t(`Order ${n} resumed`, `Objednávka ${n} pokračuje`),
        heading: t('We are back on it', 'Pokračujeme ve zpracování'),
        blocks: [
          para(
            t(
              `Order ${n} is no longer on hold and we are processing it again.`,
              `Objednávka ${n} už není pozastavená a pokračujeme v jejím zpracování.`,
            ),
          ),
          ...link(content.order),
        ],
      }
    }

    case 'ReadyForPickup': {
      const { order, place } = content
      const n = order.number
      const where = place ? `${place.name}, ${place.address}` : t('at our shop', 'na naší provozovně')
      return {
        subject: t(`Order ${n} is ready for pickup`, `Objednávka ${n} je připravena k vyzvednutí`),
        heading: t('Ready for pickup', 'Připraveno k vyzvednutí'),
        blocks: [
          para(
            t(
              `Order ${n} is done and waiting for you: ${where}.`,
              `Objednávka ${n} je hotová a čeká na vás: ${where}.`,
            ),
          ),
          ...(place?.openingHours === undefined ? [] : [table([[l.openingHours, place.openingHours]])]),
          ...link(order),
        ],
      }
    }

    case 'OrderDispatched': {
      const { order, service } = content
      const n = order.number
      const via = service === undefined ? '' : t(` with ${service}`, ` přepravní službou ${service}`)
      return {
        subject: t(`Order ${n} is on its way`, `Objednávka ${n} je na cestě`),
        heading: t('Your order is on its way', 'Objednávka je na cestě'),
        blocks: [
          para(t(`We have dispatched order ${n}${via}.`, `Objednávku ${n} jsme odeslali${via}.`)),
          ...link(order),
        ],
      }
    }

    case 'OrderCancelled': {
      const n = content.order.number
      return {
        subject: t(`Order ${n} was cancelled`, `Objednávka ${n} byla zrušena`),
        heading: t('Order cancelled', 'Objednávka zrušena'),
        blocks: [
          para(t(`Order ${n} was cancelled.`, `Objednávka ${n} byla zrušena.`)),
          callout(l.reason, content.reason),
          para(
            t(
              'If you have already paid, we will refund you. If this is a mistake, please reply to this e-mail.',
              'Pokud jste již platili, peníze vám vrátíme. Pokud jde o omyl, odpovězte prosím na tento e-mail.',
            ),
          ),
          ...link(content.order),
        ],
      }
    }

    case 'ArtworkChangesRequested': {
      const { order, item, notes } = content
      const n = order.number
      const url = BrandingSettings.orderUrl(branding, order.page)
      return {
        subject: t(`Order ${n}: please upload new artwork`, `Objednávka ${n}: potřebujeme upravené podklady`),
        heading: t('We need updated artwork', 'Potřebujeme upravené tiskové podklady'),
        blocks: [
          para(
            t(
              `While checking the print file for “${item}” in order ${n} we found a problem. Please upload a corrected file.`,
              `Při kontrole podkladů k položce „${item}“ objednávky ${n} jsme narazili na problém. Nahrajte prosím upravený soubor.`,
            ),
          ),
          callout(l.prepressNotes, notes),
          url === undefined
            ? para(
                t(
                  'You can send the corrected file by replying to this e-mail.',
                  'Upravený soubor nám můžete poslat odpovědí na tento e-mail.',
                ),
              )
            : button(l.uploadArtwork, url),
        ],
      }
    }

    case 'ArtworkRejected': {
      const { order, item, reason } = content
      const n = order.number
      return {
        subject: t(`Order ${n}: artwork rejected`, `Objednávka ${n}: podklady nelze použít`),
        heading: t('We cannot print this artwork', 'Tiskové podklady nelze použít'),
        blocks: [
          para(
            t(
              `We cannot use the file for “${item}” in order ${n} for printing.`,
              `Soubor k položce „${item}“ objednávky ${n} nemůžeme použít pro tisk.`,
            ),
          ),
          callout(l.reason, reason),
          para(
            t(
              'Please reply to this e-mail so we can agree on how to proceed.',
              'Odpovězte prosím na tento e-mail a domluvíme se, jak dál.',
            ),
          ),
          ...link(order),
        ],
      }
    }

    case 'LoginOtp': {
      const { code, expiresInMinutes: min } = content
      const minutesCs = min === 1 ? '1 minutu' : min >= 2 && min <= 4 ? `${min} minuty` : `${min} minut`
      const minutesEn = min === 1 ? '1 minute' : `${min} minutes`
      return {
        subject: t(`Your sign-in code: ${code}`, `Váš přihlašovací kód: ${code}`),
        heading: t('Your sign-in code', 'Přihlašovací kód'),
        blocks: [
          para(
            t(
              `Use this one-time code to sign in to your account. It expires in ${minutesEn}.`,
              `Pro přihlášení do svého účtu zadejte tento jednorázový kód. Kód je platný ${minutesCs}.`,
            ),
          ),
          callout(t('One-time code', 'Jednorázový kód'), code),
          para(
            t(
              'If you did not request this code, you can safely ignore this e-mail.',
              'Pokud jste o přihlášení nežádali, můžete tento e-mail bezpečně ignorovat.',
            ),
          ),
        ],
      }
    }

    default:
      return absurd(content)
  }
}

function deliveryText(delivery: DeliveryInfo, lang: Language): string {
  const l = labels[lang]
  if (delivery._tag === 'Courier') return `${l.deliveredBy} ${delivery.service} ${l.to} ${delivery.address}.`
  const { name, address, openingHours } = delivery.place
  return `${l.pickupAt} ${name}, ${address}${openingHours === undefined ? '' : ` (${l.openingHours}: ${openingHours})`}.`
}

function paymentBlocks(payment: PaymentInfo, total: string, lang: Language): Block[] {
  const t = (en: string, cs: string): string => (lang === 'Cs' ? cs : en)
  switch (payment._tag) {
    case 'BankTransfer':
      return [
        para(
          t(
            'Please pay by bank transfer. We will let you know as soon as the payment arrives.',
            'Objednávku prosím uhraďte bankovním převodem. Jakmile platbu přijmeme, dáme vám vědět.',
          ),
        ),
        table(
          [
            [t('Account (IBAN)', 'Účet (IBAN)'), payment.iban],
            ...(payment.bic === undefined ? [] : [['BIC', payment.bic] as const]),
            [t('Account holder', 'Majitel účtu'), payment.accountHolder],
            [t('Variable symbol', 'Variabilní symbol'), payment.variableSymbol],
          ],
          [t('Amount', 'Částka'), total],
        ),
      ]
    case 'Card':
      return [
        para(
          t(
            'Card payment: we will confirm the payment separately.',
            'Platba kartou: potvrzení platby vám pošleme zvlášť.',
          ),
        ),
      ]
    case 'OnAccount': {
      const days = payment.dueDays
      const due = days === undefined ? '' : t(`, due in ${days} days`, ` se splatností ${days} dní`)
      return [para(t(`We will invoice your account${due}.`, `Fakturu vystavíme na váš účet${due}.`))]
    }
    default:
      return absurd(payment)
  }
}
