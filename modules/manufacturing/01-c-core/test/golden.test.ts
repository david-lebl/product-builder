import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { checkRoundTrip, golden, goldenFiles } from '@mpb/golden'
import { describe, expect, it } from 'vitest'
import { z } from 'zod'
import * as Manufacturing from '../src/index.ts'

const { Employee, Machine, ManufacturingError, SpeedAvailabilityPolicy } = Manufacturing

describe('manufacturing golden values', () => {
  it.each(goldenFiles('manufacturing').filter(f => !f.endsWith('.messages')))('%s round-trips', name => {
    const schema = (Manufacturing as unknown as Record<string, z.ZodType>)[name]!
    expect(checkRoundTrip(`manufacturing/${name}`, schema).mismatches).toEqual([])
  })
  it('error messages match', () => {
    for (const { value, message } of golden<{ value: unknown; message: string }[]>(
      'manufacturing/ManufacturingError.messages',
    ))
      expect(ManufacturingError.message(ManufacturingError.parse(value))).toBe(message)
  })
})

describe('demo and seed data', () => {
  const read = (path: string): unknown =>
    JSON.parse(readFileSync(join(import.meta.dirname, '../../../../apps/runtime', path), 'utf8'))
  it.each([
    ['demo-data/src/data/employees.json', z.array(Employee)],
    ['demo-data/src/data/machines.json', z.array(Machine)],
    ['seed/src/data/speed-policies.json', z.array(SpeedAvailabilityPolicy)],
  ] as [string, z.ZodType][])('%s decodes', (path, schema) => {
    expect(schema.parse(read(path))).toEqual(read(path))
  })
})
