import type { ArtworkStatus } from '@mpb/artwork-core'
import type {
  BindingMethod,
  CatalogGroup,
  DeliveryFormat,
  FinishCategory,
  FinishSide,
  FoilColor,
  FoldType,
  MaterialFamily,
  MaterialProperty,
  SurfaceCoating,
} from '@mpb/catalog-core'
import type { OrderPriority, OrderStatus, OrderStatusKind, PaymentMethod, PaymentStatus } from '@mpb/ordering-core'
import type { CustomerTier, Language, ManufacturingSpeed } from '@mpb/shared'
import type { BadgeTone } from '@mpb/ui-kit'

/** Localized labels and badge tones of domain enums. */

type Labels<K extends string> = Record<K, readonly [en: string, cs: string]>
const labelOf =
  <K extends string>(labels: Labels<K>) =>
  (value: K, lang: Language): string =>
    labels[value][lang === 'Cs' ? 1 : 0]

export const catalogGroupLabel = labelOf<CatalogGroup>({
  Sheet: ['Sheet Print', 'Archový tisk'],
  LargeFormat: ['Large Format', 'Velkoformát'],
  Bound: ['Bound & Books', 'Vazby a brožury'],
  Specialty: ['Specialty & Packaging', 'Speciální a obaly'],
  Promotional: ['Promotional', 'Reklamní předměty'],
})

export const speedLabel = labelOf<ManufacturingSpeed>({
  Express: ['Express', 'Expresní'],
  Standard: ['Standard', 'Standardní'],
  Economy: ['Economy', 'Ekonomická'],
})

export const foldTypeLabel = labelOf<FoldType>({
  Half: ['Half Fold', 'Na půl (V-sklad)'],
  Tri: ['Tri-Fold', 'Zavinovací (Tri-fold)'],
  Gate: ['Gate Fold', 'Okenicový (Gate)'],
  Accordion: ['Accordion Fold', 'Harmonika'],
  ZFold: ['Z-Fold', 'Z-sklad'],
  RollFold: ['Roll Fold', 'Rolovací sklad'],
  FrenchFold: ['French Fold', 'Francouzský sklad'],
  CrossFold: ['Cross Fold', 'Křížový sklad'],
})

export const bindingMethodLabel = labelOf<BindingMethod>({
  SaddleStitch: ['Saddle Stitch (V1)', 'Vazba V1 (sešitá skobkami)'],
  PerfectBinding: ['Perfect Binding (V2)', 'Vazba V2 (lepená)'],
  SpiralBinding: ['Spiral Binding', 'Kroužková spirála'],
  WireOBinding: ['Wire-O Binding', 'Kovová vazba Twin-Wire (Wire-O)'],
  CaseBinding: ['Hardcover Case Binding (V8)', 'Pevná knižní vazba (V8)'],
})

const deliveryLabel = labelOf<Exclude<DeliveryFormat['_tag'], 'RollLabels'>>({
  CutSingles: ['Cut Singles', 'Jednotlivě oříznuté kusy'],
  KissCutSheets: ['Kiss-Cut Sheets', 'Archy s násekem (Kiss-Cut)'],
  PackedUnits: ['Packed Units', 'Balené kusy'],
})
export const deliveryFormatLabel = (format: DeliveryFormat, lang: Language): string => {
  if (format._tag !== 'RollLabels') return deliveryLabel(format._tag, lang)
  const core = format.coreDiameterMm
  return lang === 'Cs' ? `Etikety na roli (dutinka ${core} mm)` : `Roll Labels (${core}mm core)`
}

export const materialFamilyLabel = labelOf<MaterialFamily>({
  Paper: ['Paper', 'Papír'],
  Synthetic: ['Synthetic', 'Syntetika'],
  Adhesive: ['Adhesive', 'Samolepicí'],
  Vinyl: ['Vinyl & PVC', 'Vinyl & PVC'],
  Cardboard: ['Cardboard', 'Lepenka'],
  RigidBoard: ['Rigid Board', 'Tuhé desky'],
  Fabric: ['Fabric', 'Textil'],
  Ceramic: ['Ceramic', 'Keramika'],
  Metal: ['Metal', 'Kov'],
  Wood: ['Wood', 'Dřevo'],
  Hardware: ['Hardware', 'Hardware'],
})

export const surfaceCoatingLabel = labelOf<SurfaceCoating>({
  Uncoated: ['Uncoated', 'Nenatíraný'],
  CoatedGloss: ['Gloss', 'Lesklý'],
  CoatedSilk: ['Silk', 'Hedvábný'],
  CoatedMatte: ['Matte', 'Matný'],
  NaturalTextured: ['Natural textured', 'Přírodní struktura'],
  TransparentFilm: ['Transparent film', 'Průhledná fólie'],
  Metallic: ['Metallic', 'Metalický'],
  Glazed: ['Glazed', 'Glazovaný'],
})

export const materialPropertyLabel = labelOf<MaterialProperty>({
  Recyclable: ['Recyclable', 'Recyklovatelný'],
  WaterResistant: ['Water resistant', 'Voděodolný'],
  TearResistant: ['Tear resistant', 'Neroztrhnutelný'],
  SelfAdhesive: ['Self-adhesive', 'Samolepicí'],
  Transparent: ['Transparent', 'Průhledný'],
  SmoothSurface: ['Smooth surface', 'Hladký povrch'],
  Textured: ['Textured', 'Strukturovaný'],
  Writable: ['Writable', 'Popisovatelný'],
  OutdoorRated: ['Outdoor rated', 'Do exteriéru'],
  FoodSafe: ['Food safe', 'Zdravotně nezávadný'],
  Carbonless: ['Carbonless', 'Samopropisovací'],
})

export const finishCategoryLabel = labelOf<FinishCategory>({
  Surface: ['Surface', 'Povrchová úprava'],
  Decorative: ['Decorative', 'Zušlechtění'],
  Structural: ['Structural', 'Konstrukční'],
  LargeFormat: ['Large Format', 'Velkoformátové prvky'],
  Assembly: ['Assembly', 'Kompletace'],
  Packaging: ['Packaging', 'Balení'],
})

export const finishSideLabel = labelOf<FinishSide>({
  Front: ['Front', 'Přední'],
  Back: ['Back', 'Zadní'],
  Both: ['Both sides', 'Obě strany'],
})

export const foilColorLabel = labelOf<FoilColor>({
  Gold: ['Gold', 'Zlatá'],
  Silver: ['Silver', 'Stříbrná'],
  Copper: ['Copper', 'Měděná'],
  RoseGold: ['Rose Gold', 'Růžové zlato'],
  Holographic: ['Holographic', 'Holografická'],
})

const orderStatusLabels = labelOf<OrderStatusKind>({
  Placed: ['Placed', 'Odeslána'],
  AwaitingPayment: ['Awaiting Payment', 'Čeká na platbu'],
  Confirmed: ['Confirmed', 'Potvrzena'],
  Accepted: ['Accepted', 'Přijata'],
  InProduction: ['In Progress', 'Ve výrobě'],
  ReadyForDispatch: ['Ready for Dispatch', 'Připravena k expedici'],
  Dispatched: ['Dispatched', 'Expedována'],
  Completed: ['Completed', 'Dokončena'],
  OnHold: ['On Hold', 'Pozastavena'],
  Cancelled: ['Cancelled', 'Zrušena'],
})
export const orderStatusLabel = (s: OrderStatus, lang: Language): string => orderStatusLabels(s._tag, lang)

const orderStatusTones: Record<OrderStatusKind, BadgeTone> = {
  Placed: 'Brand',
  AwaitingPayment: 'Amber',
  Confirmed: 'Emerald',
  Accepted: 'Emerald',
  InProduction: 'Brand',
  ReadyForDispatch: 'Brand',
  Dispatched: 'Emerald',
  Completed: 'Emerald',
  OnHold: 'Amber',
  Cancelled: 'Rose',
}
export const orderStatusTone = (s: OrderStatus): BadgeTone => orderStatusTones[s._tag]

export const tierLabel = (tier: CustomerTier): string => tier

export const priorityLabel = labelOf<OrderPriority>({
  Urgent: ['⚡ Urgent', '⚡ Urgentní'],
  Standard: ['Standard', 'Standardní'],
  Economy: ['Economy', 'Ekonomická'],
})

export const paymentStatusLabel = labelOf<PaymentStatus>({
  Confirmed: ['Paid', 'Zaplaceno'],
  Pending: ['Unpaid', 'Nezaplaceno'],
  Authorized: ['Authorized', 'Autorizováno'],
  Failed: ['Failed', 'Platba selhala'],
  Refunded: ['Refunded', 'Vráceno'],
})

export const paymentMethodLabel = labelOf<PaymentMethod>({
  BankTransferQR: ['Bank transfer (QR)', 'Bankovní převod (QR)'],
  Card: ['Card', 'Platební karta'],
  InvoiceOnAccount: ['Invoice on account', 'Faktura na účet'],
})

const artworkStatusLabels = labelOf<ArtworkStatus['_tag']>({
  Uploaded: ['Uploaded', 'Nahráno'],
  PreflightPassed: ['Preflight Passed', 'Preflight OK'],
  PreflightFailed: ['Preflight Issues', 'Preflight chyby'],
  ChangesRequested: ['Re-upload Requested', 'Vyžaduje opravu'],
  OperatorApproved: ['Approved', 'Schváleno'],
  Rejected: ['Rejected', 'Zamítnuto'],
})
export const artworkStatusLabel = (s: ArtworkStatus, lang: Language): string => artworkStatusLabels(s._tag, lang)
