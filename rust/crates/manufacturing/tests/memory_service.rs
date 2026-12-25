//! `memory::service` end to end: job lifecycle, events, capacity numbers and speed policies (the behaviour of
//! `ManufacturingServiceLive` over the `02-o-memory` repositories).

use std::collections::BTreeSet;

use mp_manufacturing::*;
use mp_shared::*;
use pretty_assertions::assert_eq;
use rust_decimal_macros::dec;

fn t0() -> Instant {
    "2025-06-15T12:00:00Z".parse().unwrap()
}

fn flyer_spec(order: &str, line: i32, speed: ManufacturingSpeed) -> ProductionSpec {
    ProductionSpec {
        order_id: OrderId::unchecked(order),
        order_line_index: line,
        category_id: CategoryId::unchecked("cat-flyers"),
        product_label: "Flyer A5".to_string(),
        quantity: Quantity::unchecked(100),
        speed,
        components: NonEmptyVec::of(ProductionComponentSpec {
            key: ComponentKey::main(),
            material_name: "Coated 130g".to_string(),
            print_job: Some(ComponentPrintJob {
                station_kind: PrintStationKind::Digital,
                ink_notation: "4/4".to_string(),
                sheets_to_print: 50,
                requires_guillotine_cut: true,
            }),
            finishing_operations: vec![],
        }),
        has_folding: false,
        binding_label: None,
        customer_instructions: None,
    }
}

fn employees() -> Vec<Employee> {
    vec![
        Employee::new(
            EmployeeId::unchecked("emp-all"),
            NonEmptyString::unchecked("Anna"),
            StationType::ALL.iter().copied(),
            true,
        ),
        Employee::new(
            EmployeeId::unchecked("emp-off"),
            NonEmptyString::unchecked("Karel"),
            StationType::ALL.iter().copied(),
            false,
        ),
    ]
}

fn machines() -> Vec<Machine> {
    vec![
        Machine::new(
            MachineId::unchecked("m-digital"),
            NonEmptyString::unchecked("Xerox"),
            StationType::DigitalPrinter,
            MachineStatus::Online,
        ),
        Machine::new(
            MachineId::unchecked("m-cutter"),
            NonEmptyString::unchecked("Polar"),
            StationType::Cutter,
            MachineStatus::Offline,
        ),
        Machine::new(
            MachineId::unchecked("m-prepress"),
            NonEmptyString::unchecked("Workstation"),
            StationType::Prepress,
            MachineStatus::Online,
        ),
    ]
}

fn ids(view: &ProductionJobView, wf: usize) -> (WorkflowId, Vec<StepId>) {
    let w = &view.workflows[wf];
    (w.id.clone(), w.steps.iter().map(|s| s.id.clone()).collect())
}

#[tokio::test]
async fn job_lifecycle_publishes_events_and_completes() {
    ManualClock::run(t0(), |clock| async move {
        let bus = EventBus::new();
        let sub = bus.subscribe();
        let svc = memory::service(bus.clone(), employees(), machines(), vec![]);
        let job_id = JobId::unchecked("job-7");
        let emp = EmployeeId::unchecked("emp-all");

        let view = svc
            .create_job(
                job_id.clone(),
                NonEmptyVec::with_tail(
                    flyer_spec("ord-1", 0, ManufacturingSpeed::Express),
                    [flyer_spec("ord-1", 1, ManufacturingSpeed::Economy)],
                ),
                None,
            )
            .await
            .unwrap();
        assert_eq!(view.priority, Priority::Rush);
        assert_eq!(
            view.fulfilment,
            FulfilmentChecklist::new(BTreeSet::new(), 2)
        );
        assert_eq!(view.workflows.len(), 2);
        assert_eq!(view.workflows[1].priority, Priority::Low);
        let (wf0, steps) = ids(&view, 0);
        assert_eq!(wf0.value(), "job-7-wf-0");
        assert_eq!(
            steps.iter().map(|s| s.value()).collect::<Vec<_>>(),
            vec![
                "job-7-wf-0-1",
                "job-7-wf-0-2",
                "job-7-wf-0-3",
                "job-7-wf-0-4",
                "job-7-wf-0-5"
            ]
        );
        assert_eq!(
            view.workflows[0]
                .steps
                .iter()
                .map(|s| (s.station_type, s.status, s.notes.as_str()))
                .collect::<Vec<_>>(),
            vec![
                (
                    StationType::Prepress,
                    StepStatus::Ready,
                    "Prepress for Flyer A5"
                ),
                (
                    StationType::DigitalPrinter,
                    StepStatus::Waiting,
                    "Print main (Coated 130g, 4/4)"
                ),
                (StationType::Cutter, StepStatus::Waiting, "Cut main"),
                (
                    StationType::QualityControl,
                    StepStatus::Waiting,
                    "Final quality inspection"
                ),
                (
                    StationType::Packaging,
                    StepStatus::Waiting,
                    "Package and prepare for dispatch"
                ),
            ]
        );
        let created = sub.drain_of::<ProductionJobCreated>();
        assert_eq!(
            created,
            vec![ProductionJobCreated {
                job_id: job_id.clone(),
                order_id: OrderId::unchecked("ord-1"),
                workflow_count: 2,
                occurred_at: t0()
            }]
        );

        // Typed errors, in the Scala order of checks.
        let missing = JobId::unchecked("nope");
        assert_eq!(
            svc.claim_step(&missing, &wf0, &steps[0], &emp, None).await,
            Err(ManufacturingError::JobNotFound {
                job_id: missing.clone()
            })
        );
        let bad_wf = WorkflowId::unchecked("wf-x");
        assert_eq!(
            svc.claim_step(&job_id, &bad_wf, &steps[0], &emp, None)
                .await,
            Err(ManufacturingError::WorkflowNotFound {
                workflow_id: bad_wf.clone()
            })
        );
        let ghost = EmployeeId::unchecked("ghost");
        assert_eq!(
            svc.claim_step(&job_id, &wf0, &steps[0], &ghost, None).await,
            Err(ManufacturingError::EmployeeInactive { employee_id: ghost })
        );
        assert_eq!(
            svc.claim_step(
                &job_id,
                &wf0,
                &steps[0],
                &EmployeeId::unchecked("emp-off"),
                None
            )
            .await,
            Err(ManufacturingError::EmployeeInactive {
                employee_id: EmployeeId::unchecked("emp-off")
            })
        );
        let unknown_machine = MachineId::unchecked("m-none");
        assert_eq!(
            svc.claim_step(&job_id, &wf0, &steps[0], &emp, Some(&unknown_machine))
                .await,
            Err(ManufacturingError::MachineUnavailable {
                machine_id: unknown_machine.clone(),
                status: MachineStatus::Offline
            })
        );
        assert_eq!(
            svc.claim_step(
                &job_id,
                &wf0,
                &steps[0],
                &emp,
                Some(&MachineId::unchecked("m-digital"))
            )
            .await,
            Err(ManufacturingError::MachineStationMismatch {
                machine_id: MachineId::unchecked("m-digital"),
                expected: StationType::Prepress,
                actual: StationType::DigitalPrinter
            })
        );
        assert_eq!(
            svc.claim_step(&job_id, &wf0, &steps[1], &emp, None).await,
            Err(ManufacturingError::StepNotReady {
                step_id: steps[1].clone(),
                actual_status: StepStatus::Waiting
            })
        );
        assert_eq!(
            svc.complete_step(&job_id, &wf0, &steps[0], "").await,
            Err(ManufacturingError::StepNotInProgress {
                step_id: steps[0].clone(),
                actual_status: StepStatus::Ready
            })
        );
        let ghost_step = StepId::unchecked("ghost-step");
        assert_eq!(
            svc.complete_step(&job_id, &wf0, &ghost_step, "").await,
            Err(ManufacturingError::StepNotFound {
                step_id: ghost_step
            })
        );

        // Walk workflow 0 to completion.
        clock.advance(chrono::Duration::minutes(5));
        let claimed = svc
            .claim_step(
                &job_id,
                &wf0,
                &steps[0],
                &emp,
                Some(&MachineId::unchecked("m-prepress")),
            )
            .await
            .unwrap();
        let s0 = &claimed.workflows[0].steps[0];
        assert_eq!(s0.status, StepStatus::InProgress);
        assert_eq!(s0.assigned_to, Some(emp.clone()));
        assert_eq!(
            s0.assigned_machine,
            Some(MachineId::unchecked("m-prepress"))
        );
        assert_eq!(s0.started_at, Some(t0() + chrono::Duration::minutes(5)));
        assert_eq!(claimed.workflows[0].status, WorkflowStatus::InProgress);

        let mut last = claimed;
        for (i, step) in steps.iter().enumerate() {
            if i > 0 {
                svc.claim_step(&job_id, &wf0, step, &emp, None)
                    .await
                    .unwrap();
            }
            last = svc
                .complete_step(
                    &job_id,
                    &wf0,
                    step,
                    if i == 0 { "Preflight OK" } else { "" },
                )
                .await
                .unwrap();
        }
        let w0 = &last.workflows[0];
        assert_eq!(w0.status, WorkflowStatus::Completed);
        assert_eq!(w0.completion_ratio(), 1.0);
        assert_eq!(w0.steps[0].notes, "Preflight OK");
        assert_eq!(w0.steps[2].notes, "Cut main");
        assert_eq!(last.workflows[1].status, WorkflowStatus::Pending);
        assert_eq!(last.workflows[1].completion_ratio(), 0.0);
        let completed = sub.drain_of::<WorkflowStepCompleted>();
        assert_eq!(completed.len(), 5);
        assert_eq!(completed[2].station_type, StationType::Cutter);
        assert!(sub.drain_of::<ProductionJobCompleted>().is_empty());

        // Workflow 1 → the whole job completes.
        let (wf1, steps1) = ids(&last, 1);
        for step in &steps1 {
            svc.claim_step(&job_id, &wf1, step, &emp, None)
                .await
                .unwrap();
            last = svc.complete_step(&job_id, &wf1, step, "").await.unwrap();
        }
        assert!(
            last.workflows
                .iter()
                .all(|w| w.status == WorkflowStatus::Completed)
        );
        assert_eq!(
            sub.drain_of::<ProductionJobCompleted>(),
            vec![ProductionJobCompleted {
                job_id: job_id.clone(),
                order_id: OrderId::unchecked("ord-1"),
                occurred_at: t0() + chrono::Duration::minutes(5)
            }]
        );
        // Completed jobs leave the capacity snapshot.
        let cap = svc.current_capacity().await;
        assert!(
            cap.by_station
                .values()
                .all(|u| u.active_steps == 0 && u.queued_steps == 0)
        );
    })
    .await;
}

#[tokio::test]
async fn rework_puts_the_workflow_on_hold_and_rewires_dependants() {
    let svc = memory::service(EventBus::new(), employees(), machines(), vec![]);
    let job_id = JobId::unchecked("job-r");
    let emp = EmployeeId::unchecked("emp-all");
    let view = svc
        .create_job(
            job_id.clone(),
            NonEmptyVec::of(flyer_spec("ord-r", 0, ManufacturingSpeed::Standard)),
            None,
        )
        .await
        .unwrap();
    let (wf, steps) = ids(&view, 0);
    svc.claim_step(&job_id, &wf, &steps[0], &emp, None)
        .await
        .unwrap();
    svc.complete_step(&job_id, &wf, &steps[0], "")
        .await
        .unwrap();
    svc.claim_step(&job_id, &wf, &steps[1], &emp, None)
        .await
        .unwrap();
    let reason = NonEmptyString::unchecked("Banding");
    assert_eq!(
        svc.fail_step_and_schedule_rework(&job_id, &wf, &steps[2], &reason)
            .await,
        Err(ManufacturingError::StepNotInProgress {
            step_id: steps[2].clone(),
            actual_status: StepStatus::Waiting
        })
    );
    let failed = svc
        .fail_step_and_schedule_rework(&job_id, &wf, &steps[1], &reason)
        .await
        .unwrap();
    let w = &failed.workflows[0];
    assert_eq!(w.status, WorkflowStatus::OnHold);
    assert_eq!(w.steps.len(), 6);
    let rework = w.steps.last();
    assert_eq!(rework.id.value(), "job-r-wf-0-2-rework-6");
    assert_eq!(rework.notes, "Rework for job-r-wf-0-2: Banding");
    assert_eq!(rework.depends_on, BTreeSet::from([steps[0].clone()]));
    assert!(rework.is_rework);
    assert_eq!(w.steps[1].status, StepStatus::Failed);
    assert_eq!(w.steps[1].notes, "Banding");
    assert_eq!(w.steps[2].depends_on, BTreeSet::from([rework.id.clone()]));
    assert_eq!(w.ready_steps().len(), 1);

    // The rework step runs like any other and unlocks the cut.
    let rework_id = rework.id.clone();
    svc.claim_step(&job_id, &wf, &rework_id, &emp, None)
        .await
        .unwrap();
    let after = svc
        .complete_step(&job_id, &wf, &rework_id, "")
        .await
        .unwrap();
    assert_eq!(after.workflows[0].steps[2].status, StepStatus::Ready);
    assert_eq!(after.workflows[0].status, WorkflowStatus::InProgress);
}

#[tokio::test]
async fn capacity_ratios_follow_the_scala_formula() {
    let svc = memory::service(EventBus::new(), employees(), machines(), vec![]);
    let empty = svc.current_capacity().await;
    assert_eq!(empty.by_station.len(), StationType::ALL.len());
    assert_eq!(empty.global_utilisation.to_string(), "0.00");

    // 5 flyer jobs → 5 Ready prepress steps on 1 online prepress machine (capped at 1.00).
    for i in 0..5 {
        svc.create_job(
            JobId::unchecked(format!("job-{i}")),
            NonEmptyVec::of(flyer_spec("ord", 0, ManufacturingSpeed::Standard)),
            None,
        )
        .await
        .unwrap();
    }
    let cap = svc.current_capacity().await;
    let prepress = &cap.by_station[&StationType::Prepress];
    assert_eq!(
        (
            prepress.active_steps,
            prepress.queued_steps,
            prepress.online_machines
        ),
        (0, 5, 1)
    );
    assert_eq!(prepress.utilisation_ratio.to_string(), "1.00");
    let digital = &cap.by_station[&StationType::DigitalPrinter];
    assert_eq!(digital.utilisation_ratio.to_string(), "0.00");
    // Offline cutter → no online machine → ratio 0 (scale 0), excluded from the global mean.
    let cutter = &cap.by_station[&StationType::Cutter];
    assert_eq!(
        (
            cutter.online_machines,
            cutter.utilisation_ratio.to_string().as_str()
        ),
        (0, "0")
    );
    assert_eq!(cap.global_utilisation, dec!(0.50));
    assert_eq!(cap.global_utilisation.to_string(), "0.50");

    // One prepress claimed: 1 active + 4 queued on 1 machine, still capped; claim keeps the totals.
    let emp = EmployeeId::unchecked("emp-all");
    let job = JobId::unchecked("job-0");
    let wf = WorkflowId::unchecked("job-0-wf-0");
    let step = StepId::unchecked("job-0-wf-0-1");
    svc.claim_step(&job, &wf, &step, &emp, None).await.unwrap();
    svc.complete_step(&job, &wf, &step, "").await.unwrap();
    let cap = svc.current_capacity().await;
    assert_eq!(cap.by_station[&StationType::Prepress].queued_steps, 4);
    assert_eq!(cap.by_station[&StationType::DigitalPrinter].queued_steps, 1);
    assert_eq!(
        cap.by_station[&StationType::DigitalPrinter]
            .utilisation_ratio
            .to_string(),
        "0.25"
    );
    assert_eq!(
        cap.by_station[&StationType::Prepress]
            .utilisation_ratio
            .to_string(),
        "1.00"
    );
    assert_eq!(cap.global_utilisation.to_string(), "0.63"); // (1.00 + 0.25) / 2 = 0.625 → HALF_UP
}

#[tokio::test]
async fn speed_policies_reject_with_the_scala_reasons() {
    let cat = CategoryId::unchecked("cat-x");
    let blocked_mat = MaterialId::unchecked("mat-kraft");
    let policies = vec![
        SpeedAvailabilityPolicy {
            enabled: false,
            ..SpeedAvailabilityPolicy::new(cat.clone(), ManufacturingSpeed::Economy)
        },
        SpeedAvailabilityPolicy {
            max_quantity: Some(500),
            max_components: Some(1),
            blocked_material_ids: BTreeSet::from([blocked_mat.clone()]),
            blocked_finish_ops: BTreeSet::from([FinishingOperation::Lamination]),
            ..SpeedAvailabilityPolicy::new(cat.clone(), ManufacturingSpeed::Express)
        },
    ];
    let svc = memory::service(EventBus::new(), vec![], vec![], policies);
    let none_m = BTreeSet::new();
    let none_f = BTreeSet::new();
    let check = |speed,
                 qty: i32,
                 comps: i32,
                 mats: BTreeSet<MaterialId>,
                 ops: BTreeSet<FinishingOperation>| {
        let svc = svc.clone();
        let cat = cat.clone();
        async move {
            svc.check_speed_availability(&cat, speed, Quantity::unchecked(qty), comps, &mats, &ops)
                .await
                .map_err(|e| e.message())
        }
    };
    use ManufacturingSpeed::*;
    assert_eq!(
        check(Standard, 99_999, 9, none_m.clone(), none_f.clone()).await,
        Ok(())
    );
    assert_eq!(
        check(Economy, 1, 1, none_m.clone(), none_f.clone()).await,
        Err(
            "Speed Economy unavailable for 'cat-x': Economy tier is disabled for this category"
                .into()
        )
    );
    assert_eq!(
        check(Express, 501, 9, none_m.clone(), none_f.clone()).await,
        Err("Speed Express unavailable for 'cat-x': Quantity 501 exceeds max 500".into())
    );
    assert_eq!(
        check(Express, 500, 2, none_m.clone(), none_f.clone()).await,
        Err("Speed Express unavailable for 'cat-x': Component count 2 exceeds max 1".into())
    );
    assert_eq!(
        check(Express, 500, 1, BTreeSet::from([blocked_mat.clone()]), BTreeSet::from([FinishingOperation::Lamination])).await,
        Err("Speed Express unavailable for 'cat-x': Selected material is not eligible for this speed tier".into())
    );
    assert_eq!(
        check(
            Express,
            500,
            1,
            none_m.clone(),
            BTreeSet::from([FinishingOperation::Lamination])
        )
        .await,
        Err(
            "Speed Express unavailable for 'cat-x': Selected finishing operation cannot be rushed"
                .into()
        )
    );
    assert_eq!(check(Express, 500, 1, none_m, none_f).await, Ok(()));
}

#[test]
fn workflow_generator_covers_binding_folding_and_hardware_only_specs() {
    // Exercised through the service: a booklet with folding + binding, and a hardware-only line.
    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .unwrap();
    rt.block_on(async {
        let svc = memory::service(EventBus::new(), vec![], vec![], vec![]);
        let mut booklet = flyer_spec("ord-b", 0, ManufacturingSpeed::Standard);
        booklet.has_folding = true;
        booklet.binding_label = Some("Saddle stitch".to_string());
        booklet.components = NonEmptyVec::with_tail(
            ProductionComponentSpec {
                key: ComponentKey::cover(),
                material_name: "Silk 300g".to_string(),
                print_job: Some(ComponentPrintJob {
                    station_kind: PrintStationKind::Offset,
                    ink_notation: "4/4".to_string(),
                    sheets_to_print: 10,
                    requires_guillotine_cut: false,
                }),
                finishing_operations: vec![
                    FinishingOperation::LargeFormatHardware,
                    FinishingOperation::Lamination,
                    FinishingOperation::UVOrAqueousCoating,
                    FinishingOperation::EmbossingOrFoil,
                    FinishingOperation::Embroidery,
                    FinishingOperation::DieOrContourCut,
                ],
            },
            [ProductionComponentSpec {
                key: ComponentKey::body(),
                material_name: "Offset 90g".to_string(),
                print_job: Some(ComponentPrintJob {
                    station_kind: PrintStationKind::Sublimation,
                    ink_notation: "1/1".to_string(),
                    sheets_to_print: 10,
                    requires_guillotine_cut: false,
                }),
                finishing_operations: vec![],
            }],
        );
        let mut hardware = flyer_spec("ord-b", 1, ManufacturingSpeed::Standard);
        hardware.components = NonEmptyVec::of(ProductionComponentSpec {
            key: ComponentKey::stand(),
            material_name: "Alu".to_string(),
            print_job: None,
            finishing_operations: vec![],
        });
        let view = svc
            .create_job(
                JobId::unchecked("j"),
                NonEmptyVec::with_tail(booklet, [hardware]),
                None,
            )
            .await
            .unwrap();
        let w = &view.workflows[0];
        let summary: Vec<_> = w
            .steps
            .iter()
            .map(|s| {
                (
                    s.id.value().to_string(),
                    s.station_type,
                    s.depends_on
                        .iter()
                        .map(|d| d.value().to_string())
                        .collect::<Vec<_>>(),
                )
            })
            .collect();
        let st = |s: &str| s.to_string();
        assert_eq!(
            summary,
            vec![
                (st("j-wf-0-1"), StationType::Prepress, vec![]),
                (
                    st("j-wf-0-2"),
                    StationType::OffsetPress,
                    vec![st("j-wf-0-1")]
                ),
                (st("j-wf-0-3"), StationType::Laminator, vec![st("j-wf-0-2")]),
                (st("j-wf-0-4"), StationType::UVCoater, vec![st("j-wf-0-3")]),
                (
                    st("j-wf-0-5"),
                    StationType::EmbossingFoil,
                    vec![st("j-wf-0-4")]
                ),
                (
                    st("j-wf-0-6"),
                    StationType::Embroidery,
                    vec![st("j-wf-0-5")]
                ),
                (st("j-wf-0-7"), StationType::Cutter, vec![st("j-wf-0-6")]),
                (st("j-wf-0-8"), StationType::Folder, vec![st("j-wf-0-7")]),
                (
                    st("j-wf-0-9"),
                    StationType::LargeFormatFinishing,
                    vec![st("j-wf-0-8")]
                ),
                (
                    st("j-wf-0-10"),
                    StationType::GarmentPrinter,
                    vec![st("j-wf-0-1")]
                ),
                (st("j-wf-0-11"), StationType::Folder, vec![st("j-wf-0-10")]),
                (
                    st("j-wf-0-12"),
                    StationType::Binder,
                    vec![st("j-wf-0-11"), st("j-wf-0-9")]
                ),
                (
                    st("j-wf-0-13"),
                    StationType::QualityControl,
                    vec![st("j-wf-0-12")]
                ),
                (
                    st("j-wf-0-14"),
                    StationType::Packaging,
                    vec![st("j-wf-0-13")]
                ),
            ]
        );
        assert_eq!(w.steps[11].notes, "Bind: Saddle stitch");
        let hw = &view.workflows[1];
        assert_eq!(
            hw.steps
                .iter()
                .map(|s| (s.station_type, s.status))
                .collect::<Vec<_>>(),
            vec![
                (StationType::Assembly, StepStatus::Ready),
                (StationType::QualityControl, StepStatus::Waiting),
                (StationType::Packaging, StepStatus::Waiting),
            ]
        );
        assert_eq!(hw.steps[0].notes, "Prepare/assemble hardware stand (Alu)");
    });
}
