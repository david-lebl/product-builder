import { golden } from '@mpb/golden'
import {
  type NotificationContent,
  NotificationKind,
  type OrderRef,
  type PickupPlace,
  type Recipient,
  RenderedMessage,
} from '@mpb/notifications-core'
import { EmailAddress, err, type Language, Money, NonEmptyString } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { createEmailNotificationRenderer, EmailTemplates, formatMoney } from '../src/index.ts'

const renderer = createEmailNotificationRenderer({
  shopName: 'PrintCraft Studio',
  storefrontUrl: 'https://shop.test',
})
const shop = (storefrontUrl?: string) => ({ shopName: 'PrintCraft Studio', storefrontUrl })
const alice = (language: Language, name = 'Alice Novak'): Recipient => ({
  name,
  language,
  address: { _tag: 'Email', address: EmailAddress.unsafe('alice@example.com') },
})
const accountOrder: OrderRef = { number: 'ORD-2026-0042', page: { _tag: 'Account' } }
const guestOrder: OrderRef = {
  number: 'ORD-2026-0043',
  page: { _tag: 'Guest', accessKey: 'guest-order-link-key-43' },
}
const place: PickupPlace = { name: 'Prague Flagship', address: 'Spálená 12, Praha', openingHours: 'Mon–Fri 9–18' }
const amount = Money.unsafe('1234.50')

const allContents: NotificationContent[] = [
  {
    _tag: 'OrderReceived',
    order: accountOrder,
    lines: [
      { description: 'Business Cards', quantity: 500, copies: 1 },
      { description: 'A4 Flyers', quantity: 1000, copies: 2 },
    ],
    totalGross: amount,
    currency: 'CZK',
    delivery: { _tag: 'Pickup', place },
    payment: {
      _tag: 'BankTransfer',
      iban: 'CZ6508000000192000145399',
      bic: 'GIBACZPX',
      accountHolder: 'PrintCraft Studio s.r.o.',
      variableSymbol: '20260042',
    },
  },
  { _tag: 'PaymentReceived', order: accountOrder, amount, currency: 'CZK' },
  { _tag: 'OrderAccepted', order: accountOrder },
  { _tag: 'OrderOnHold', order: accountOrder, reason: 'Missing 3 mm bleed on cover' },
  { _tag: 'OrderResumed', order: accountOrder },
  { _tag: 'ReadyForPickup', order: accountOrder, place },
  { _tag: 'OrderDispatched', order: accountOrder, service: 'PPL' },
  { _tag: 'OrderCancelled', order: accountOrder, reason: 'Cancelled on customer request' },
  {
    _tag: 'ArtworkChangesRequested',
    order: accountOrder,
    item: 'Business Cards',
    notes: 'Low image resolution (72 DPI)',
  },
  { _tag: 'ArtworkRejected', order: accountOrder, item: 'A4 Flyers', reason: 'Corrupted PDF file' },
  { _tag: 'LoginOtp', code: '482910', expiresInMinutes: 5 },
]

describe('EmailNotificationRenderer', () => {
  it('has a sample of every kind', () => {
    expect(allContents.map(c => c._tag).sort()).toEqual([...NotificationKind.options].sort())
  })

  it.each(allContents.flatMap(c => (['En', 'Cs'] as const).map(lang => ({ kind: c._tag, lang, content: c }))))(
    'renders $kind in $lang',
    async ({ kind, lang, content }) => {
      const r = await renderer.render(content, alice(lang))
      if (!r.ok || r.value._tag !== 'Email') throw new Error('expected an e-mail')
      const { subject, text, html } = r.value
      expect(subject).toContain(kind === 'LoginOtp' ? '482910' : 'ORD-2026-0042')
      expect(subject.endsWith('| PrintCraft Studio')).toBe(true)
      expect(text.trim()).not.toBe('')
      expect(html).toContain(`<html lang="${lang.toLowerCase()}">`)
    },
  )

  it('escapes HTML special characters in user-supplied strings', () => {
    const { html } = EmailTemplates.render(
      { _tag: 'OrderOnHold', order: accountOrder, reason: `<script>alert("xss" & 'boom')</script>` },
      alice('En', 'Bob <b>"Admin"</b> & Co'),
      { shopName: 'Print & <Craft>', storefrontUrl: 'https://shop.test/?a=1&b=2' },
    )
    expect(html).not.toContain('<script>')
    expect(html).toContain('&lt;script&gt;alert(&quot;xss&quot; &amp; &#39;boom&#39;)&lt;/script&gt;')
    expect(html).toContain('Bob &lt;b&gt;&quot;Admin&quot;&lt;/b&gt; &amp; Co')
    expect(html).toContain('Print &amp; &lt;Craft&gt;')
    expect(html).toContain('https://shop.test/?a=1&amp;b=2')
  })

  it('links account orders to My account and guest orders to their own page, only with a storefront URL', () => {
    const account = 'https://shop.test/#/account'
    const guest = 'https://shop.test/#/order/guest-order-link-key-43'
    const render = (order: OrderRef, url?: string) =>
      EmailTemplates.render({ _tag: 'OrderAccepted', order }, alice('En'), shop(url))

    const m1 = render(accountOrder, 'https://shop.test/')
    expect(m1.text).toContain(account)
    expect(m1.html).toContain(account)
    expect(m1.text).not.toContain('#/order/')
    const m2 = render(guestOrder, 'https://shop.test/')
    expect(m2.text).toContain(guest)
    expect(m2.html).toContain(guest)
    expect(m2.text).not.toContain(account)
    for (const m of [render(accountOrder), render(guestOrder)]) {
      expect(m.text).not.toContain('https://')
      expect(m.html).not.toContain('shop.test')
    }
  })

  it("a guest's order mail says to keep its private link; their artwork request links to the upload page", () => {
    const received = (order: OrderRef): NotificationContent => ({
      _tag: 'OrderReceived',
      order,
      lines: [{ description: 'Flyers', quantity: 100, copies: 1 }],
      totalGross: Money.unsafe(100),
      currency: 'CZK',
      delivery: { _tag: 'Pickup', place },
      payment: { _tag: 'Card' },
    })
    const changes: NotificationContent = {
      _tag: 'ArtworkChangesRequested',
      order: guestOrder,
      item: 'Flyers',
      notes: 'Missing bleed',
    }
    const url = shop('https://shop.test')
    expect(EmailTemplates.render(received(guestOrder), alice('En'), url).text).toContain('Keep this e-mail')
    expect(EmailTemplates.render(received(accountOrder), alice('En'), url).text).not.toContain('Keep this e-mail')
    expect(EmailTemplates.render(received(guestOrder), alice('Cs'), url).text).toContain('uschovejte')
    const linked = EmailTemplates.render(changes, alice('En'), url).text
    expect(linked).toContain('Upload a corrected file: https://shop.test/#/order/guest-order-link-key-43')
    expect(linked).not.toContain('replying to this e-mail')
    expect(EmailTemplates.render(changes, alice('En'), shop()).text).toContain('replying to this e-mail')
  })

  it('fails with UnsupportedChannel for non-email recipients', async () => {
    const bob: Recipient = {
      name: 'Bob',
      language: 'Cs',
      address: { _tag: 'Sms', phone: NonEmptyString.unsafe('+420777123456') },
    }
    expect(await renderer.render({ _tag: 'OrderAccepted', order: accountOrder }, bob)).toEqual(
      err({ _tag: 'UnsupportedChannel', channel: 'Sms' }),
    )
  })

  it('formats Money in EN and CS', () => {
    expect(formatMoney(amount, 'CZK', 'En')).toBe('CZK 1,234.50')
    expect(formatMoney(amount, 'CZK', 'Cs')).toBe('1\u00a0234,50\u00a0Kč')
    expect(formatMoney(amount, 'EUR', 'En')).toBe('€1,234.50')
    expect(formatMoney(amount, 'EUR', 'Cs')).toBe('1\u00a0234,50\u00a0€')
    expect(formatMoney(amount, 'USD', 'En')).toBe('$1,234.50')
    expect(formatMoney(amount, 'GBP', 'En')).toBe('£1,234.50')
    expect(formatMoney(Money.unsafe('-99.95'), 'CZK', 'En')).toBe('CZK −99.95')
    expect(formatMoney(Money.unsafe('-99.95'), 'CZK', 'Cs')).toBe('−99,95\u00a0Kč')
    expect(formatMoney(Money.unsafe('1234567'), 'CZK', 'En')).toBe('CZK 1,234,567.00')
  })

  it('renders byte for byte the mails recorded from the Scala stack', () => {
    const order = (number: string): OrderRef => ({ number, page: { _tag: 'Account' } })
    const contents: NotificationContent[] = [
      { _tag: 'ArtworkRejected', order: order('ORD-2026-0901'), item: 'Vizitky', reason: 'Wrong file' },
      {
        _tag: 'ArtworkChangesRequested',
        order: order('ORD-2026-0902'),
        item: 'Letáky',
        notes: 'Please outline fonts',
      },
      {
        _tag: 'PaymentReceived',
        order: order('ORD-2026-0902'),
        amount: Money.unsafe('3265.79'),
        currency: 'CZK',
      },
      { _tag: 'OrderCancelled', order: order('ORD-2025-0070'), reason: 'Duplicate order' },
      {
        _tag: 'OrderReceived',
        order: order('ORD-2025-0070'),
        lines: [{ description: 'Vizitky', quantity: 100, copies: 1 }],
        totalGross: Money.unsafe('350.90'),
        currency: 'CZK',
        delivery: {
          _tag: 'Pickup',
          place: {
            name: 'Praha — Václavské náměstí 1',
            address: 'Václavské náměstí 1, 110 00 Praha 1',
            openingHours: 'Po–Pá 08:00–18:00',
          },
        },
        payment: {
          _tag: 'BankTransfer',
          iban: 'CZ6508000000192000145399',
          bic: 'GIBACZPX',
          accountHolder: 'MP PrintShop s.r.o.',
          variableSymbol: '20250070',
        },
      },
      { _tag: 'OrderDispatched', order: order('ORD-2025-0066') },
    ]
    const recorded = RenderedMessage.array().parse(golden('notifications/RenderedMessage'))
    expect(contents.map(c => EmailTemplates.render(c, alice('Cs')))).toEqual(recorded.slice(0, contents.length))
  })
})
