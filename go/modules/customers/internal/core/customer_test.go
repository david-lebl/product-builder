package core

import (
	"testing"

	"mpbuilder/modules/customers"
	"mpbuilder/shared"
)

func TestChangesOfOneViewDoNotShareTheirLogs(t *testing.T) {
	at := shared.MustInstant("2026-03-10T10:00:00Z")
	c := customers.View{
		AuditLog: make([]customers.AuditEntry, 1, 4),
		Notes:    make([]customers.AccountNote, 1, 4),
	}
	first := addNote(c, "first", nil, at)
	addNote(c, "second", nil, at)
	changeTier(c, shared.TierGold, customers.SystemActor, at)
	if first.Notes[1].Text != "first" || first.AuditLog[1].Action != "NoteAdded" {
		t.Errorf("a later change overwrote %+v", first)
	}
}
