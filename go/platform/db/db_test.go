package db_test

import (
	"context"
	"errors"
	"strings"
	"sync"
	"testing"
	"testing/fstest"
	"time"

	"github.com/jackc/pgx/v5"

	"mpbuilder/platform/db"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func set(sql string) db.MigrationSet {
	return db.MigrationSet{Schema: "sample", Scripts: fstest.MapFS{"V1__sample.sql": {Data: []byte(sql)}}}
}

const table = `CREATE TABLE sample.t (
  id TEXT PRIMARY KEY, amount NUMERIC NOT NULL, fee NUMERIC(12,2), at TIMESTAMPTZ NOT NULL,
  due DATE, owner JSONB NOT NULL, tags TEXT[] NOT NULL)`

type row struct {
	Id     shared.CategoryId
	Amount shared.Money
	Fee    *shared.Decimal
	At     shared.Instant
	Due    *shared.LocalDate
	Owner  shared.Shopper
	Tags   []shared.FinishId
}

func TestColumnTypes(t *testing.T) {
	ctx, d := t.Context(), testkit.Database(t, set(table))
	at := shared.MustInstant("2025-06-15T12:00:00.123456Z")
	due, _ := shared.ParseLocalDate("2025-02-28")
	insert := "INSERT INTO sample.t (id, amount, fee, at, due, owner, tags) VALUES ($1,$2,$3,$4,$5,$6,$7)"
	rows := []row{
		{"a", shared.MoneyOf("0.00"), shared.Ptr(shared.MustDec("5")), at, &due, shared.GuestShopper("g-1"), []shared.FinishId{"f1", "f2"}},
		{"b", shared.MoneyOf("1234567890.1230"), nil, at, nil, shared.CustomerShopper("c-1"), []shared.FinishId{}},
	}
	for _, r := range rows {
		if _, err := d.Exec(ctx, insert, r.Id, r.Amount, r.Fee, r.At, r.Due, r.Owner, r.Tags); err != nil {
			t.Fatal(err)
		}
	}
	got, err := db.Rows[row](ctx, d, "SELECT * FROM sample.t ORDER BY id")
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, rows, got)
	// Scales are visible in JSON, so they must survive.
	if s := got[0].Amount.String() + " " + got[0].Fee.String() + " " + got[1].Amount.String(); s != "0.00 5.00 1234567890.1230" {
		t.Error(s)
	}
	if got[0].At.String() != at.String() {
		t.Error(got[0].At)
	}
	missing, err := db.Row[row](ctx, d, "SELECT * FROM sample.t WHERE id = $1", "zzz")
	if missing != nil || err != nil {
		t.Error(missing, err)
	}
	var w db.Where
	w.And("amount > ?", shared.MoneyInt(1))
	w.AndContains("B", "id", "owner::text")
	n, err := db.Scalar[int64](ctx, d, "SELECT count(*) FROM sample.t"+w.Sql(), w.Args...)
	if err != nil || *n != 1 {
		t.Error(n, err)
	}
	_, err = d.Exec(ctx, insert, "a", shared.Zero, nil, at, nil, rows[0].Owner, []string{})
	if !db.IsUniqueViolation(err) {
		t.Error(err)
	}
}

func TestTransactionsRollBack(t *testing.T) {
	ctx, d := t.Context(), testkit.Database(t, set("CREATE TABLE sample.n (n INT)"))
	boom := errors.New("boom")
	err := d.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, "INSERT INTO sample.n VALUES (1)"); err != nil {
			return err
		}
		return boom
	})
	if !errors.Is(err, boom) {
		t.Fatal(err)
	}
	if n, _ := db.Scalar[int64](ctx, d, "SELECT count(*) FROM sample.n"); *n != 0 {
		t.Error("not rolled back")
	}
	first, _ := db.NewIds(d).Next(ctx)
	if first != 10000 {
		t.Error(first)
	}
}

func TestMigrations(t *testing.T) {
	ctx, c := t.Context(), testkit.DatabaseConfig(t)
	connect := func(s db.MigrationSet) error {
		d, err := db.Connect(ctx, c, s)
		if err == nil {
			d.Close()
		}
		return err
	}
	for range 2 { // the second run finds everything applied
		if err := connect(set("CREATE TABLE sample.n (n INT)")); err != nil {
			t.Fatal(err)
		}
	}
	err := connect(set("CREATE TABLE sample.n (n BIGINT)"))
	if err == nil || !strings.Contains(err.Error(), "applied migration V1__sample.sql was modified after it ran") {
		t.Error(err)
	}
	for _, bad := range []db.MigrationSet{
		{Schema: "Bad-Name", Scripts: fstest.MapFS{}},
		{Schema: "ok", Scripts: fstest.MapFS{"V1_x.sql": {}}},
	} {
		if connect(bad) == nil {
			t.Errorf("%v accepted", bad)
		}
	}
}

func TestConfigHidesPassword(t *testing.T) {
	for _, raw := range []string{
		"postgresql://u:hidden@h/db", "postgresql://u:p@hidden@h/db", "postgresql://:hidden@h/db",
		"jdbc:postgresql://h/db?user=u&password=hidden", "postgresql://u:hidden/x@h/db",
	} {
		c := db.Config{Url: raw, User: "x", Password: "hidden"}
		if s := c.String(); s != "DbConfig(postgresql://h/db, user=x, password=***, maxPoolSize=10)" {
			t.Error(s)
		}
	}
}

// Instances starting together must not run a script twice.
func TestConcurrentStarts(t *testing.T) {
	c := testkit.DatabaseConfig(t)
	var wg sync.WaitGroup
	for range 4 {
		wg.Go(func() {
			d, err := db.Connect(t.Context(), c, set("SELECT pg_sleep(0.1); CREATE TABLE sample.n (n INT)"))
			if err != nil {
				t.Error(err)
				return
			}
			d.Close()
		})
	}
	wg.Wait()
}

func TestStatementsHaveADeadline(t *testing.T) {
	d := testkit.Database(t)
	db.SetStatementTimeout(t, 50*time.Millisecond)
	const slow = "SELECT pg_sleep(20)"
	batch := &pgx.Batch{}
	batch.Queue(slow)
	for name, run := range map[string]func() error{
		"exec":  func() error { _, err := d.Exec(t.Context(), slow); return err },
		"query": func() error { _, err := db.Rows[struct{}](t.Context(), d, slow); return err },
		"in transaction": func() error {
			return d.Tx(t.Context(), func(tx pgx.Tx) error { _, err := tx.Exec(t.Context(), slow); return err })
		},
		"batch": func() error {
			return d.Tx(t.Context(), func(tx pgx.Tx) error { return tx.SendBatch(t.Context(), batch).Close() })
		},
	} {
		started := time.Now()
		if err := run(); !errors.Is(err, context.DeadlineExceeded) || time.Since(started) > 10*time.Second {
			t.Errorf("%s: %v after %s", name, err, time.Since(started))
		}
	}
	if n, err := db.Scalar[int](t.Context(), d, "SELECT 1"); err != nil || *n != 1 {
		t.Errorf("afterwards: %v", err)
	}
}
