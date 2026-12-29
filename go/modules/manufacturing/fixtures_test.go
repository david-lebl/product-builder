package manufacturing_test

import (
	"os"
	"testing"

	"mpbuilder/modules/manufacturing"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestFixtures(t *testing.T) {
	testkit.RoundTrips(t, "manufacturing", map[string]testkit.Codec{
		"FinishingOperation": testkit.Of[manufacturing.FinishingOperation](),
		"MachineStatus":      testkit.Of[manufacturing.MachineStatus](),
		"ManufacturingError": testkit.Of[wire.Sum[manufacturing.Error]](),
		"PackagingType":      testkit.Of[manufacturing.PackagingType](),
		"PrintStationKind":   testkit.Of[manufacturing.PrintStationKind](),
		"Priority":           testkit.Of[manufacturing.Priority](),
		"StationType":        testkit.Of[manufacturing.StationType](),
		"StepId":             testkit.Of[manufacturing.StepId](),
		"StepStatus":         testkit.Of[manufacturing.StepStatus](),
		"WorkflowId":         testkit.Of[manufacturing.WorkflowId](),
		"WorkflowStatus":     testkit.Of[manufacturing.WorkflowStatus](),
	})
}

func TestErrorMessages(t *testing.T) {
	testkit.Messages[manufacturing.Error](t, "manufacturing/ManufacturingError.messages.json")
}

func roundTrip[T any](t *testing.T, name string, in, want []byte) {
	t.Helper()
	v, err := wire.Decode[T](in)
	if err != nil {
		t.Errorf("%s: %v", name, err)
		return
	}
	testkit.EqualJSON(t, name, want, testkit.Encode(t, v))
}

func TestSeedAndDemoFilesRoundTrip(t *testing.T) {
	check := func(file string, rt func(t *testing.T, name string, in, want []byte)) {
		b, err := os.ReadFile("../../" + file)
		if err != nil {
			t.Fatal(err)
		}
		rt(t, file, b, b)
	}
	check("seed/data/speed-policies.json", roundTrip[[]manufacturing.SpeedAvailabilityPolicy])
	check("demodata/data/employees.json", roundTrip[[]manufacturing.Employee])
	check("demodata/data/machines.json", roundTrip[[]manufacturing.Machine])
	check("demodata/data/working-hours.json", roundTrip[manufacturing.WorkingHours])
}

func TestMissingFieldsTakeTheirDefaults(t *testing.T) {
	roundTrip[manufacturing.SpeedAvailabilityPolicy](t, "policy", []byte(`{"categoryId":"c","speed":"Express"}`),
		[]byte(`{"categoryId":"c","speed":"Express","enabled":true,"blockedFinishOps":[],"blockedMaterialIds":[],"additionalLeadTimeDays":0}`))
	roundTrip[manufacturing.Machine](t, "machine", []byte(`{"id":"m","name":"M","stationType":"Cutter","status":"Offline"}`),
		[]byte(`{"id":"m","name":"M","stationType":"Cutter","status":"Offline","notes":""}`))
}
