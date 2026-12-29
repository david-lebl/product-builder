package design

import (
	"fmt"
	"strings"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Error is a refusal by the design context. Any other error it returns is an infrastructure failure.
type Error interface {
	error
	designError()
}

type (
	NotFound struct {
		Id shared.DesignId `json:"id"`
	}
	AlreadyExists struct {
		Id shared.DesignId `json:"id"`
	}
	AccessDenied struct {
		Id shared.DesignId `json:"id"`
	}
	RevisionConflict struct {
		Id       shared.DesignId `json:"id"`
		Expected int64           `json:"expected"`
		Actual   int64           `json:"actual"`
	}
	NotEditable struct {
		Id shared.DesignId `json:"id"`
	}
	InvalidDocument struct {
		Errors []string `json:"errors"`
	}
	InvalidName struct {
		Name string `json:"name"`
	}
	PendingAssetUploads struct {
		DesignId shared.DesignId `json:"designId"`
		AssetIds []AssetId       `json:"assetIds"`
	}
	AssetNotFound struct {
		AssetId AssetId `json:"assetId"`
	}
	SnapshotNotFound struct {
		SnapshotId shared.DesignSnapshotId `json:"snapshotId"`
	}
	ProfileNotFound struct {
		ProfileId ProductionProfileId `json:"profileId"`
	}
	OutputNotFound struct {
		OutputId ProductionOutputId `json:"outputId"`
	}
	OutputFileNotFound struct {
		OutputId ProductionOutputId `json:"outputId"`
		Role     ProductionFileRole `json:"role"`
	}
	StorageUnavailable struct {
		Detail string `json:"detail"`
	}
)

var _ = wire.Register(
	wire.Case[NotFound, Error]("NotFound"),
	wire.Case[AlreadyExists, Error]("AlreadyExists"),
	wire.Case[AccessDenied, Error]("AccessDenied"),
	wire.Case[RevisionConflict, Error]("RevisionConflict"),
	wire.Case[NotEditable, Error]("NotEditable"),
	wire.Case[InvalidDocument, Error]("InvalidDocument"),
	wire.Case[InvalidName, Error]("InvalidName"),
	wire.Case[PendingAssetUploads, Error]("PendingAssetUploads"),
	wire.Case[AssetNotFound, Error]("AssetNotFound"),
	wire.Case[SnapshotNotFound, Error]("SnapshotNotFound"),
	wire.Case[ProfileNotFound, Error]("ProfileNotFound"),
	wire.Case[OutputNotFound, Error]("OutputNotFound"),
	wire.Case[OutputFileNotFound, Error]("OutputFileNotFound"),
	wire.Case[StorageUnavailable, Error]("StorageUnavailable"),
)

func (NotFound) designError()            {}
func (AlreadyExists) designError()       {}
func (AccessDenied) designError()        {}
func (RevisionConflict) designError()    {}
func (NotEditable) designError()         {}
func (InvalidDocument) designError()     {}
func (InvalidName) designError()         {}
func (PendingAssetUploads) designError() {}
func (AssetNotFound) designError()       {}
func (SnapshotNotFound) designError()    {}
func (ProfileNotFound) designError()     {}
func (OutputNotFound) designError()      {}
func (OutputFileNotFound) designError()  {}
func (StorageUnavailable) designError()  {}

func (e NotFound) Error() string { return fmt.Sprintf("Design '%s' not found", e.Id) }

func (e AlreadyExists) Error() string { return fmt.Sprintf("Design '%s' already exists", e.Id) }

func (e AccessDenied) Error() string { return fmt.Sprintf("Design '%s' belongs to someone else", e.Id) }

func (e RevisionConflict) Error() string {
	return fmt.Sprintf("Design '%s' was changed elsewhere (expected revision %d, found %d)", e.Id, e.Expected, e.Actual)
}

func (e NotEditable) Error() string {
	return fmt.Sprintf("Design '%s' was already submitted and can no longer be edited", e.Id)
}

func (e InvalidDocument) Error() string { return "Invalid design: " + strings.Join(e.Errors, "; ") }

func (e InvalidName) Error() string { return "Design name must be 1–120 characters" }

func (e PendingAssetUploads) Error() string {
	return fmt.Sprintf("Design '%s' still has %d photo(s) not uploaded to the server", e.DesignId, len(e.AssetIds))
}

func (e AssetNotFound) Error() string { return fmt.Sprintf("Design asset '%s' not found", e.AssetId) }

func (e SnapshotNotFound) Error() string {
	return fmt.Sprintf("Design snapshot '%s' not found", e.SnapshotId)
}

func (e ProfileNotFound) Error() string {
	return fmt.Sprintf("Production profile '%s' not found", e.ProfileId)
}

func (e OutputNotFound) Error() string {
	return fmt.Sprintf("Production output '%s' not found", e.OutputId)
}

func (e OutputFileNotFound) Error() string {
	return fmt.Sprintf("Production output '%s' has no %s file", e.OutputId, e.Role.Slug())
}

func (e StorageUnavailable) Error() string { return "Design storage is unavailable: " + e.Detail }
