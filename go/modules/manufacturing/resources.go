// Package manufacturing is the public API of the manufacturing context: production jobs and their workflow steps, the
// load of the shop floor, and the limits of each turnaround speed.
package manufacturing

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"fmt"
	"time"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type StationType string

const (
	Prepress             StationType = "Prepress"
	DigitalPrinter       StationType = "DigitalPrinter"
	OffsetPress          StationType = "OffsetPress"
	LargeFormatPrinter   StationType = "LargeFormatPrinter"
	Letterpress          StationType = "Letterpress"
	ScreenPrinter        StationType = "ScreenPrinter"
	GarmentPrinter       StationType = "GarmentPrinter"
	Cutter               StationType = "Cutter"
	Laminator            StationType = "Laminator"
	UVCoater             StationType = "UVCoater"
	EmbossingFoil        StationType = "EmbossingFoil"
	Embroidery           StationType = "Embroidery"
	Folder               StationType = "Folder"
	Binder               StationType = "Binder"
	LargeFormatFinishing StationType = "LargeFormatFinishing"
	Assembly             StationType = "Assembly"
	QualityControl       StationType = "QualityControl"
	Packaging            StationType = "Packaging"
)

var StationTypes = []StationType{
	Prepress, DigitalPrinter, OffsetPress, LargeFormatPrinter, Letterpress, ScreenPrinter, GarmentPrinter, Cutter,
	Laminator, UVCoater, EmbossingFoil, Embroidery, Folder, Binder, LargeFormatFinishing, Assembly, QualityControl,
	Packaging,
}

func (x *StationType) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "StationType", b, StationTypes)
}

type MachineStatus string

const (
	MachineOnline      MachineStatus = "Online"
	MachineOffline     MachineStatus = "Offline"
	MachineMaintenance MachineStatus = "Maintenance"
)

var MachineStatuses = []MachineStatus{MachineOnline, MachineOffline, MachineMaintenance}

func (x *MachineStatus) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "MachineStatus", b, MachineStatuses)
}

type Employee struct {
	Id                  shared.EmployeeId     `json:"id"`
	Name                shared.NonEmptyString `json:"name"`
	StationCapabilities []StationType         `json:"stationCapabilities"`
	IsActive            bool                  `json:"isActive"`
}

type Machine struct {
	Id          shared.MachineId      `json:"id"`
	Name        shared.NonEmptyString `json:"name"`
	StationType StationType           `json:"stationType"`
	Status      MachineStatus         `json:"status"`
	Notes       string                `json:"notes" wire:"default"`
}

// FinishingOperation is what the shop floor does for a finish, however many catalog finishes map to it.
type FinishingOperation string

const (
	Lamination           FinishingOperation = "Lamination"
	UVOrAqueousCoating   FinishingOperation = "UVOrAqueousCoating"
	EmbossingOrFoil      FinishingOperation = "EmbossingOrFoil"
	EmbroideryStitching  FinishingOperation = "Embroidery"
	DieOrContourCut      FinishingOperation = "DieOrContourCut"
	ScoringOrPerforation FinishingOperation = "ScoringOrPerforation"
	LargeFormatHardware  FinishingOperation = "LargeFormatHardware"
	HardwareAssembly     FinishingOperation = "HardwareAssembly"
)

var FinishingOperations = []FinishingOperation{
	Lamination, UVOrAqueousCoating, EmbossingOrFoil, EmbroideryStitching, DieOrContourCut, ScoringOrPerforation,
	LargeFormatHardware, HardwareAssembly,
}

func (x *FinishingOperation) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "FinishingOperation", b, FinishingOperations)
}

// SpeedAvailabilityPolicy limits the orders of one category that a turnaround speed accepts. The zero Enabled turns the
// speed off; in JSON it defaults to true.
type SpeedAvailabilityPolicy struct {
	CategoryId             shared.CategoryId         `json:"categoryId"`
	Speed                  shared.ManufacturingSpeed `json:"speed"`
	Enabled                bool                      `json:"enabled" wire:"default"`
	MaxQuantity            *int                      `json:"maxQuantity,omitzero"`
	MaxComponents          *int                      `json:"maxComponents,omitzero"`
	BlockedFinishOps       []FinishingOperation      `json:"blockedFinishOps"`
	BlockedMaterialIds     []shared.MaterialId       `json:"blockedMaterialIds"`
	AdditionalLeadTimeDays int                       `json:"additionalLeadTimeDays" wire:"default"`
}

func (x *SpeedAvailabilityPolicy) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain SpeedAvailabilityPolicy
	v := plain{Enabled: true}
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	*x = SpeedAvailabilityPolicy(v)
	return nil
}

type DayOfWeek string

var DaysOfWeek = []DayOfWeek{"MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"}

func (x *DayOfWeek) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "DayOfWeek", b, DaysOfWeek)
}

// LocalTime is a time of day, "HH:MM".
type LocalTime string

func NewLocalTime(raw string) (LocalTime, error) {
	t, err := time.Parse("15:04", raw)
	if err != nil {
		return "", fmt.Errorf("'%s' is not a time of day", raw)
	}
	return LocalTime(t.Format("15:04")), nil
}

func (x *LocalTime) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "LocalTime", b, NewLocalTime)
}

type WorkingHours struct {
	WorkingDays []DayOfWeek `json:"workingDays"`
	OpenTime    LocalTime   `json:"openTime"`
	CloseTime   LocalTime   `json:"closeTime"`
}
