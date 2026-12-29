package db

import (
	"testing"
	"time"
)

func SetStatementTimeout(t *testing.T, d time.Duration) {
	previous := statementTimeout
	statementTimeout = d
	t.Cleanup(func() { statementTimeout = previous })
}
