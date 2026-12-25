import { ThemeMode } from '../theme/theme-controller.ts'
import type { Locale } from './app-i18n.ts'

/** Built-in copy of the kit components (data table chrome, language / theme switches), one pack per locale, so hosts
 * need no Fluent bundle for the kit. An unknown locale falls back to English.
 */
const en = {
  language: 'Language',
  theme: 'Theme',
  themeSystem: 'System',
  themeLight: 'Light',
  themeDark: 'Dark',
  themeSystemLong: 'Theme: match system',
  themeLightLong: 'Theme: light',
  themeDarkLong: 'Theme: dark',
  filterGroup: (group: string) => `Filter ${group.toLowerCase()}...`,
  filterAdd: 'Add...',
  noOptions: 'No matching options',
  clear: 'Clear',
  done: 'Done',
  clearFilters: 'Clear filters',
  showing: (from: number, to: number, total: number) => `Showing ${from}–${to} of ${total}`,
  perPage: 'Per page:',
  prev: '← Prev',
  next: 'Next →',
  resizePanes: 'Resize master and detail panes',
  back: 'Back',
  close: 'Close',
  detail: 'Detail',
  fullView: '⤢ Full View',
}

export type KitLabels = typeof en

const cs: KitLabels = {
  language: 'Jazyk',
  theme: 'Motiv',
  themeSystem: 'Systém',
  themeLight: 'Světlý',
  themeDark: 'Tmavý',
  themeSystemLong: 'Motiv: podle systému',
  themeLightLong: 'Motiv: světlý',
  themeDarkLong: 'Motiv: tmavý',
  filterGroup: group => `Filtrovat ${group.toLowerCase()}...`,
  filterAdd: 'Přidat...',
  noOptions: 'Žádné možnosti',
  clear: 'Vymazat',
  done: 'Hotovo',
  clearFilters: 'Zrušit filtry',
  showing: (from, to, total) => `Zobrazeno ${from}–${to} z ${total}`,
  perPage: 'Na stránku:',
  prev: '← Předchozí',
  next: 'Další →',
  resizePanes: 'Změnit šířku panelů',
  back: 'Zpět',
  close: 'Zavřít',
  detail: 'Detail',
  fullView: '⤢ Celá stránka',
}

export const KitLabels = {
  en,
  cs,
  of: (locale: Locale): KitLabels => (locale === 'cs' ? cs : en),
  themeLabel: (labels: KitLabels, mode: ThemeMode): string => {
    switch (mode) {
      case ThemeMode.System:
        return labels.themeSystemLong
      case ThemeMode.Light:
        return labels.themeLightLong
      case ThemeMode.Dark:
        return labels.themeDarkLong
    }
  },
}
