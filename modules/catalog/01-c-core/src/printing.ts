import { deepEqual, LocalizedString, list, PrintingMethodId, tagged, variant } from '@mpb/shared'
import { z } from 'zod'

const printingProcessType = z.enum([
  'Offset',
  'Digital',
  'Letterpress',
  'ScreenPrint',
  'UVCurableInkjet',
  'LatexInkjet',
  'SolventInkjet',
  'DTG',
  'Sublimation',
  'HeatTransfer',
])
export type PrintingProcessType = z.infer<typeof printingProcessType>
export const PrintingProcessType = Object.assign(printingProcessType, {
  isLargeFormatInkjet: (p: PrintingProcessType): boolean =>
    p === 'UVCurableInkjet' || p === 'LatexInkjet' || p === 'SolventInkjet',
})

const processInk = tagged(
  variant('None'),
  variant('Grayscale'),
  variant('CMYK'),
  variant('ExtendedGamut', { channels: z.int() }),
)
export type ProcessInk = z.infer<typeof processInk>
export const ProcessInk = Object.assign(processInk, {
  channelCount: (p: ProcessInk): number => {
    switch (p._tag) {
      case 'None':
        return 0
      case 'Grayscale':
        return 1
      case 'CMYK':
        return 4
      case 'ExtendedGamut':
        return p.channels
    }
  },
})

export const SpecialInk = z.enum(['White', 'MetallicGold', 'MetallicSilver', 'ClearSpotVarnish', 'Fluorescent'])
export type SpecialInk = z.infer<typeof SpecialInk>

const SPECIAL_INK_CODES: Record<SpecialInk, string> = {
  White: 'W',
  MetallicGold: 'Au',
  MetallicSilver: 'Ag',
  ClearSpotVarnish: 'V',
  Fluorescent: 'Fl',
}

const sideInk = z.object({ process: ProcessInk, spotColors: z.int().default(0), specialInks: list(SpecialInk) })
/** Ink channels printed on one side of a substrate, so `4+W/0`, `4+W/4+W` and `4+2PMS/4+0` are all unambiguous. */
export type SideInk = z.infer<typeof sideInk>

const side = (process: ProcessInk, spotColors = 0, specialInks: SpecialInk[] = []): SideInk => ({
  process,
  spotColors,
  specialInks,
})
const baseChannels = (i: SideInk): number => ProcessInk.channelCount(i.process) + Math.max(0, i.spotColors)
const totalChannels = (i: SideInk): number => baseChannels(i) + new Set(i.specialInks).size

export const SideInk = Object.assign(sideInk, {
  blank: side({ _tag: 'None' }),
  grayscale: side({ _tag: 'Grayscale' }),
  cmyk: side({ _tag: 'CMYK' }),
  cmykWhite: side({ _tag: 'CMYK' }, 0, ['White']),
  pms: (spots: number): SideInk => side({ _tag: 'None' }, spots),
  totalChannels,
  isBlank: (i: SideInk): boolean => totalChannels(i) === 0,
  /** E.g. `4`, `4+W`. */
  notation: (i: SideInk): string =>
    [baseChannels(i), ...SpecialInk.options.filter(s => i.specialInks.includes(s)).map(s => SPECIAL_INK_CODES[s])].join(
      '+',
    ),
})

const inkConfiguration = z.object({ front: SideInk, back: SideInk })
export type InkConfiguration = z.infer<typeof inkConfiguration>
export const InkConfiguration = Object.assign(inkConfiguration, {
  unprinted: { front: SideInk.blank, back: SideInk.blank } as InkConfiguration,
  cmyk4_0: { front: SideInk.cmyk, back: SideInk.blank } as InkConfiguration,
  cmyk4_4: { front: SideInk.cmyk, back: SideInk.cmyk } as InkConfiguration,
  cmyk4_1: { front: SideInk.cmyk, back: SideInk.grayscale } as InkConfiguration,
  cmyk4W_0: { front: SideInk.cmykWhite, back: SideInk.blank } as InkConfiguration,
  cmyk4W_4W: { front: SideInk.cmykWhite, back: SideInk.cmykWhite } as InkConfiguration,
  mono1_0: { front: SideInk.grayscale, back: SideInk.blank } as InkConfiguration,
  mono1_1: { front: SideInk.grayscale, back: SideInk.grayscale } as InkConfiguration,
  /** `front/back`, e.g. `4+W/0`. */
  notation: (i: InkConfiguration): string => `${SideInk.notation(i.front)}/${SideInk.notation(i.back)}`,
  isSingleSided: (i: InkConfiguration): boolean => SideInk.isBlank(i.back),
  isDoubleSided: (i: InkConfiguration): boolean => !SideInk.isBlank(i.back),
  maxChannelsPerSide: (i: InkConfiguration): number => Math.max(totalChannels(i.front), totalChannels(i.back)),
  allSpecialInks: (i: InkConfiguration): SpecialInk[] => [...new Set([...i.front.specialInks, ...i.back.specialInks])],
  usesProcess: (i: InkConfiguration, p: ProcessInk): boolean =>
    deepEqual(i.front.process, p) || deepEqual(i.back.process, p),
})

export const PrintingMethod = z.object({
  id: PrintingMethodId,
  name: LocalizedString,
  processType: PrintingProcessType,
  maxColorsPerSide: z.int().optional(),
  supportsDoubleSided: z.boolean(),
  supportedSpecialInks: list(SpecialInk),
  description: LocalizedString.optional(),
  enabled: z.boolean().default(true),
})
export type PrintingMethod = z.infer<typeof PrintingMethod>
