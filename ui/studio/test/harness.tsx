import type { ImageAsset } from '@mpb/design-core'
import { AssetId, AssetStorage } from '@mpb/design-core'
import type { Language } from '@mpb/shared'
import { renderHtml } from '@mpb/ui-testkit'
import { expect } from 'vitest'
import {
  createInMemoryDesignStore,
  EditorApp,
  EditorController,
  type EditorHost,
  type EditorLaunch,
  editorI18n,
} from '../src/index.ts'

export async function boot(launch: EditorLaunch = {}, host: Partial<EditorHost> = {}, lang: Language = 'En') {
  const store = host.store ?? createInMemoryDesignStore()
  const ctrl = await EditorController.init(editorI18n(lang), { deviceId: 'device-test', ...host, store }, launch)
  return { ctrl, store }
}

/** The whole editor's markup, checked for untranslated keys. */
export function html(ctrl: EditorController): string {
  const markup = renderHtml(() => <EditorApp ctrl={ctrl} />)
  expect(markup).not.toMatch(/[‹›]/)
  return markup
}

export const photo = (id: string, rest: Partial<ImageAsset> = {}): ImageAsset => ({
  id: AssetId.unsafe(id),
  fileName: `${id}.jpg`,
  mimeType: 'image/jpeg',
  pixelWidth: 3000,
  pixelHeight: 2000,
  sizeBytes: 1000,
  storage: AssetStorage.DeviceOnly,
  ...rest,
})
