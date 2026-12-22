import { ComponentKey, MachineId, NonEmptyString, Result } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { type ProductionSpec, type StationType, Workflow, WorkflowId } from '../src/index.ts'
import { WorkflowEngine } from '../src/workflow-engine.ts'
import { generateWorkflow } from '../src/workflow-generator.ts'
import { anna, now, packer, printer, rollup } from './fixtures.ts'

const generate = (spec: ProductionSpec, id = 'wf') => generateWorkflow(spec, WorkflowId.unsafe(id), undefined, now)
const at = (wf: Workflow, station: StationType) => wf.steps.find(s => s.stationType === station)!

describe('workflow generator', () => {
  it('routes the printed part through prepress / print / laminate and the unprinted stand straight to assembly', () => {
    const wf = generate(rollup)
    const stations = (key: ComponentKey) => wf.steps.filter(s => s.componentKey === key).map(s => s.stationType)
    expect(wf.priority).toBe('Rush')
    expect(stations(ComponentKey.Main)).toEqual(['LargeFormatPrinter', 'Laminator'])
    expect(stations(ComponentKey.Stand)).toEqual(['Assembly'])
    expect(at(wf, 'Assembly')).toMatchObject({ status: 'Ready', dependsOn: [] })
    // Quality control waits for the last step of each part.
    expect(at(wf, 'QualityControl').dependsOn).toEqual([at(wf, 'Laminator').id, at(wf, 'Assembly').id])
  })

  it("surfaces the customer's production instructions on the prepress step", () => {
    const noted = generate({ ...rollup, customerInstructions: 'Logo side is the front' })
    expect(at(noted, 'Prepress').notes).toContain('Customer instructions: Logo side is the front')
    expect(at(generate(rollup), 'Prepress').notes).not.toContain('Customer instructions')
  })

  it('chains every finishing station, folding and binding in order', () => {
    const wf = generate({
      ...rollup,
      hasFolding: true,
      bindingLabel: 'Saddle stitch',
      components: [
        {
          ...rollup.components[0]!,
          printJob: { ...rollup.components[0]!.printJob!, stationKind: 'Offset', requiresGuillotineCut: true },
          finishingOperations: ['LargeFormatHardware', 'Embroidery', 'EmbossingOrFoil', 'UVOrAqueousCoating'],
        },
      ],
    })
    expect(wf.steps.map(s => s.stationType)).toEqual([
      'Prepress',
      'OffsetPress',
      'UVCoater',
      'EmbossingFoil',
      'Embroidery',
      'Cutter',
      'Folder',
      'LargeFormatFinishing',
      'Binder',
      'QualityControl',
      'Packaging',
    ])
    expect(wf.steps.map(s => s.id)).toEqual(wf.steps.map((_, i) => `wf-${i + 1}`))
    for (const [i, s] of wf.steps.entries()) expect(s.dependsOn).toEqual(i === 0 ? [] : [wf.steps[i - 1]!.id])
  })
})

describe('workflow engine', () => {
  it('checks capability and machine, unlocks downstream steps and re-wires the DAG on rework', () => {
    const wf = generate(rollup)
    const prepress = at(wf, 'Prepress').id
    const print = at(wf, 'LargeFormatPrinter').id
    const broken = { ...printer, id: MachineId.unsafe('m-lf-2'), status: 'Maintenance' as const }

    expect(WorkflowEngine.claimStep(wf, prepress, packer, undefined, now)).toEqual({
      ok: false,
      error: { _tag: 'EmployeeNotCapable', employeeId: packer.id, stationType: 'Prepress' },
    })
    expect(WorkflowEngine.claimStep(wf, prepress, { ...anna, isActive: false }, undefined, now)).toMatchObject({
      error: { _tag: 'EmployeeInactive' },
    })
    expect(WorkflowEngine.claimStep(wf, prepress, anna, printer, now)).toMatchObject({
      error: { _tag: 'MachineStationMismatch', expected: 'Prepress', actual: 'LargeFormatPrinter' },
    })
    expect(WorkflowEngine.claimStep(wf, print, anna, printer, now)).toMatchObject({
      error: { _tag: 'StepNotReady', actualStatus: 'Waiting' },
    })

    const claimed = Result.orThrow(WorkflowEngine.claimStep(wf, prepress, anna, undefined, now))
    const prepared = Result.orThrow(WorkflowEngine.completeStep(claimed, prepress, 'Preflight OK', now))
    expect(at(prepared, 'Prepress')).toMatchObject({ status: 'Completed', notes: 'Preflight OK', completedAt: now })
    expect(at(prepared, 'LargeFormatPrinter').status).toBe('Ready')
    expect(Workflow.completionRatio(prepared)).toBeCloseTo(1 / 6)
    expect(WorkflowEngine.claimStep(prepared, print, anna, broken, now)).toEqual({
      ok: false,
      error: { _tag: 'MachineUnavailable', machineId: broken.id, status: 'Maintenance' },
    })

    const printing = Result.orThrow(WorkflowEngine.claimStep(prepared, print, anna, printer, now))
    const failed = Result.orThrow(
      WorkflowEngine.failAndScheduleRework(printing, print, NonEmptyString.unsafe('Head strike banding')),
    )
    const rework = failed.steps.find(s => s.isRework)!
    expect(failed.status).toBe('OnHold')
    expect(failed.steps.find(s => s.id === print)?.status).toBe('Failed')
    expect(rework).toMatchObject({ status: 'Ready', stationType: 'LargeFormatPrinter' })
    // The laminator now waits for the rework instead of the failed print.
    expect(at(failed, 'Laminator').dependsOn).toEqual([rework.id])
    expect(WorkflowEngine.completeStep(failed, print, '', now)).toMatchObject({
      error: { _tag: 'StepNotInProgress', actualStatus: 'Failed' },
    })
  })
})
