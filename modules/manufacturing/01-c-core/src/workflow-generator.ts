import type { Instant } from '@mpb/shared'
import {
  type PrintStationKind,
  Priority,
  type ProductionComponentSpec,
  type ProductionSpec,
  StepId,
  type Workflow,
  type WorkflowId,
  type WorkflowStep,
} from './production.ts'
import type { FinishingOperation, StationType } from './resources.ts'

const printStations: Record<PrintStationKind, StationType> = {
  Digital: 'DigitalPrinter',
  Offset: 'OffsetPress',
  Letterpress: 'Letterpress',
  LargeFormatInkjet: 'LargeFormatPrinter',
  ScreenPrint: 'ScreenPrinter',
  DTG: 'GarmentPrinter',
  Sublimation: 'GarmentPrinter',
}

type StepSpec = Pick<WorkflowStep, 'stationType' | 'componentKey' | 'dependsOn' | 'notes'>
type NewStep = (spec: StepSpec) => WorkflowStep

/** Builds the workflow DAG of one order line: prepress → per component print / finish / cut → binding → quality control
 * → packaging. Unprinted parts (e.g. a roll-up stand) go straight to assembly.
 */
export function generateWorkflow(
  spec: ProductionSpec,
  workflowId: WorkflowId,
  deadline: Instant | undefined,
  now: Instant,
): Workflow {
  const steps: WorkflowStep[] = []
  const add: NewStep = s => {
    const step: WorkflowStep = {
      ...s,
      id: StepId.unsafe(`${workflowId}-${steps.length + 1}`),
      status: s.dependsOn.length === 0 ? 'Ready' : 'Waiting',
      isRework: false,
    }
    steps.push(step)
    return step
  }

  const prepress = spec.components.some(c => c.printJob)
    ? add({
        stationType: 'Prepress',
        dependsOn: [],
        notes:
          `Prepress for ${spec.productLabel}` +
          (spec.customerInstructions === undefined ? '' : ` · Customer instructions: ${spec.customerInstructions}`),
      })
    : undefined
  let last = spec.components.map(c => addComponentSteps(add, c, prepress, spec.hasFolding ?? false).id)
  if (spec.bindingLabel !== undefined)
    last = [add({ stationType: 'Binder', dependsOn: last, notes: `Bind: ${spec.bindingLabel}` }).id]
  const qc = add({ stationType: 'QualityControl', dependsOn: last, notes: 'Final quality inspection' })
  add({ stationType: 'Packaging', dependsOn: [qc.id], notes: 'Package and prepare for dispatch' })

  return {
    id: workflowId,
    orderId: spec.orderId,
    orderLineIndex: spec.orderLineIndex,
    steps,
    status: 'Pending',
    priority: Priority.fromSpeed(spec.speed),
    deadline,
    createdAt: now,
  }
}

/** Adds a component's chain of steps and returns the last one. */
function addComponentSteps(
  add: NewStep,
  comp: ProductionComponentSpec,
  prepress: WorkflowStep | undefined,
  hasFolding: boolean,
): WorkflowStep {
  const { key, printJob } = comp
  if (!printJob)
    return add({
      stationType: 'Assembly',
      componentKey: key,
      dependsOn: [],
      notes: `Prepare/assemble hardware ${key} (${comp.materialName})`,
    })

  const has = (op: FinishingOperation) => comp.finishingOperations?.includes(op) ?? false
  const chain: [boolean, StationType, string][] = [
    [has('Lamination'), 'Laminator', `Laminate ${key}`],
    [has('UVOrAqueousCoating'), 'UVCoater', `Coat ${key}`],
    [has('EmbossingOrFoil'), 'EmbossingFoil', `Emboss/Foil ${key}`],
    [has('Embroidery'), 'Embroidery', `Embroider ${key}`],
    [printJob.requiresGuillotineCut || has('DieOrContourCut'), 'Cutter', `Cut ${key}`],
    [hasFolding || has('ScoringOrPerforation'), 'Folder', `Fold/Score ${key}`],
    [has('LargeFormatHardware'), 'LargeFormatFinishing', `Large-format finishing ${key}`],
  ]
  let last = add({
    stationType: printStations[printJob.stationKind],
    componentKey: key,
    dependsOn: prepress ? [prepress.id] : [],
    notes: `Print ${key} (${comp.materialName}, ${printJob.inkNotation})`,
  })
  for (const [needed, stationType, notes] of chain)
    if (needed) last = add({ stationType, componentKey: key, dependsOn: [last.id], notes })
  return last
}
