import type { Language } from '@mpb/shared'

/** Wording shared by several mails. */
type Labels = {
  viewOrder: string
  uploadArtwork: string
  keepLink: string
  totalInclVat: string
  pcs: string
  reason: string
  prepressNotes: string
  pickupAt: string
  openingHours: string
  deliveredBy: string
  to: string
  questions: string
  thanks: string
  team(shop: string): string
}

export const labels: Record<Language, Labels> = {
  En: {
    viewOrder: 'View your order',
    uploadArtwork: 'Upload a corrected file',
    keepLink:
      'Keep this e-mail: the button below opens your order, where you can follow its progress and upload print files. Anyone with the link can see the order, so do not share it.',
    totalInclVat: 'Total incl. VAT & delivery',
    pcs: 'pcs',
    reason: 'Reason',
    prepressNotes: 'Notes from our prepress team',
    pickupAt: 'Pickup at',
    openingHours: 'Opening hours',
    deliveredBy: 'Delivery by',
    to: 'to',
    questions: 'Questions? Just reply to this e-mail.',
    thanks: 'Thank you,',
    team: shop => `the ${shop} team`,
  },
  Cs: {
    viewOrder: 'Zobrazit objednávku',
    uploadArtwork: 'Nahrát upravený soubor',
    keepLink:
      'Tento e-mail si uschovejte: tlačítko níže otevře vaši objednávku, kde můžete sledovat její průběh a nahrávat tisková data. Objednávku uvidí každý, kdo má odkaz, proto jej nikomu nepřeposílejte.',
    totalInclVat: 'Celkem vč. DPH a dopravy',
    pcs: 'ks',
    reason: 'Důvod',
    prepressNotes: 'Poznámka z předtiskové přípravy',
    pickupAt: 'Vyzvednutí:',
    openingHours: 'Otevírací doba',
    deliveredBy: 'Doručí',
    to: 'na adresu',
    questions: 'Máte dotaz? Stačí odpovědět na tento e-mail.',
    thanks: 'Děkujeme,',
    team: shop => `tým ${shop}`,
  },
}
