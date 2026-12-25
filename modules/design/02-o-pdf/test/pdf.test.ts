import { StubPdfRenderer } from '@mpb/design-core'
import { expect, it } from 'vitest'
import { createPdfRenderer } from '../src/index.ts'

it('the manufacturing renderer is the stub until a real engine is plugged in', () => {
  expect(createPdfRenderer()).toBe(StubPdfRenderer)
})
