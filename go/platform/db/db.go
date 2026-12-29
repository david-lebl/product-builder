// Package db wraps pgx: a migrated connection pool, transactions, and the column codecs for the shared types.
package db

import (
	"context"
	"encoding/json/v2"
	"errors"
	"fmt"
	"log/slog"
	"net/url"
	"strings"
	"sync/atomic"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgtype"
	"github.com/jackc/pgx/v5/pgxpool"

	"mpbuilder/shared"
)

// Config holds connection settings. Credentials in the URL's user-info win over User and Password. The URL may carry
// a "jdbc:" prefix (the deployment files are shared with the JVM stacks).
type Config struct {
	Url         string
	User        string
	Password    string
	MaxPoolSize int // 0 means 10
}

// safeUrl is the URL without user-info and query, the two places a password can be in.
func (c Config) safeUrl() string {
	u, err := c.parse()
	if err != nil {
		return "(malformed URL)"
	}
	return u.Scheme + "://" + u.Host + u.Path
}

func (c Config) parse() (*url.URL, error) {
	raw := strings.TrimPrefix(strings.TrimSpace(c.Url), "jdbc:")
	// A password may contain an unescaped "@" or "/": the host starts after the last "@".
	scheme, rest, ok := strings.Cut(raw, "://")
	at := strings.LastIndexByte(rest, '@')
	if !ok || at < 0 {
		return url.Parse(raw)
	}
	u, err := url.Parse(scheme + "://" + rest[at+1:])
	if err != nil {
		return nil, err
	}
	name, password, hasPassword := strings.Cut(rest[:at], ":")
	u.User = url.User(unescape(name))
	if hasPassword {
		u.User = url.UserPassword(unescape(name), unescape(password))
	}
	return u, nil
}

func unescape(s string) string {
	if d, err := url.QueryUnescape(s); err == nil {
		return d
	}
	return s
}

func (c Config) String() string {
	return fmt.Sprintf("DbConfig(%s, user=%s, password=***, maxPoolSize=%d)", c.safeUrl(), c.User, c.poolSize())
}

func (c Config) GoString() string { return c.String() }

func (c Config) poolSize() int {
	if c.MaxPoolSize <= 0 {
		return 10
	}
	return c.MaxPoolSize
}

func (c Config) pool() (*pgxpool.Config, error) {
	u, err := c.parse()
	if err != nil {
		return nil, fmt.Errorf("invalid database URL %s", c.safeUrl())
	}
	user, password := c.User, c.Password
	if u.User != nil {
		user = u.User.Username()
		if p, ok := u.User.Password(); ok {
			password = p
		}
		u.User = nil
	}
	pc, err := pgxpool.ParseConfig(u.String())
	if err != nil {
		return nil, fmt.Errorf("invalid database URL %s", c.safeUrl())
	}
	if user != "" {
		pc.ConnConfig.User = user
	}
	if password != "" {
		pc.ConnConfig.Password = password
	}
	pc.MaxConns = int32(c.poolSize())
	pc.ConnConfig.ConnectTimeout = connectTimeout
	pc.PingTimeout = connectTimeout
	pc.ConnConfig.Tracer = deadlines{}
	pc.AfterConnect = func(_ context.Context, conn *pgx.Conn) error {
		registerTypes(conn.TypeMap())
		return nil
	}
	return pc, nil
}

const connectTimeout = 10 * time.Second

var statementTimeout = 30 * time.Second // a variable for the tests

// deadlines limits every statement and batch, inside transactions too, so that a server which stops answering cannot
// block requests forever. pgx runs a statement with the context its tracer returns. A deadline of the caller has
// precedence.
type deadlines struct{}

type cancelStatement struct{}

func (deadlines) start(ctx context.Context) context.Context {
	if _, set := ctx.Deadline(); set {
		return ctx
	}
	limited, cancel := context.WithTimeout(ctx, statementTimeout)
	return context.WithValue(limited, cancelStatement{}, cancel)
}

func (deadlines) end(ctx context.Context) {
	if cancel, ok := ctx.Value(cancelStatement{}).(context.CancelFunc); ok {
		cancel()
	}
}

func (d deadlines) TraceQueryStart(ctx context.Context, _ *pgx.Conn, _ pgx.TraceQueryStartData) context.Context {
	return d.start(ctx)
}

func (d deadlines) TraceQueryEnd(ctx context.Context, _ *pgx.Conn, _ pgx.TraceQueryEndData) {
	d.end(ctx)
}

func (d deadlines) TraceBatchStart(ctx context.Context, _ *pgx.Conn, _ pgx.TraceBatchStartData) context.Context {
	return d.start(ctx)
}

func (deadlines) TraceBatchQuery(context.Context, *pgx.Conn, pgx.TraceBatchQueryData) {}

func (d deadlines) TraceBatchEnd(ctx context.Context, _ *pgx.Conn, _ pgx.TraceBatchEndData) {
	d.end(ctx)
}

// Querier runs statements: a pool ([Database]) or a transaction.
type Querier interface {
	Exec(ctx context.Context, sql string, args ...any) (pgconn.CommandTag, error)
	Query(ctx context.Context, sql string, args ...any) (pgx.Rows, error)
	QueryRow(ctx context.Context, sql string, args ...any) pgx.Row
}

// Database is a connection pool. Repositories return its errors unchanged: a database failure is not a business
// failure, and it reaches the client as a 500.
type Database struct {
	pool   *pgxpool.Pool
	blocks atomic.Int64
}

// Connect opens a pool and applies the platform migrations, then sets.
func Connect(ctx context.Context, c Config, sets ...MigrationSet) (*Database, error) {
	pc, err := c.pool()
	if err != nil {
		return nil, err
	}
	pool, err := pgxpool.NewWithConfig(ctx, pc)
	if err != nil {
		return nil, fmt.Errorf("cannot connect to %s: %w", c.safeUrl(), err)
	}
	pingCtx, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	if err := pool.Ping(pingCtx); err != nil {
		pool.Close()
		return nil, fmt.Errorf("cannot connect to %s: %w", c.safeUrl(), err)
	}
	slog.Info("opened connection pool", "url", c.safeUrl())
	d := &Database{pool: pool}
	// Another server may hold the migration lock for a while.
	migrateCtx, cancel := context.WithTimeout(ctx, 10*time.Minute)
	defer cancel()
	if err := migrate(migrateCtx, pool, append([]MigrationSet{platformMigrations}, sets...)); err != nil {
		pool.Close()
		return nil, err
	}
	return d, nil
}

func (d *Database) Close() { d.pool.Close() }

// Blocks counts statements outside a transaction plus transactions (≈ round trips), for query-budget tests.
func (d *Database) Blocks() int64 { return d.blocks.Load() }

func (d *Database) Exec(ctx context.Context, sql string, args ...any) (pgconn.CommandTag, error) {
	d.blocks.Add(1)
	return d.pool.Exec(ctx, sql, args...)
}

func (d *Database) Query(ctx context.Context, sql string, args ...any) (pgx.Rows, error) {
	d.blocks.Add(1)
	return d.pool.Query(ctx, sql, args...)
}

func (d *Database) QueryRow(ctx context.Context, sql string, args ...any) pgx.Row {
	d.blocks.Add(1)
	return d.pool.QueryRow(ctx, sql, args...)
}

// Tx commits when f returns nil and rolls back otherwise.
func (d *Database) Tx(ctx context.Context, f func(pgx.Tx) error) error {
	d.blocks.Add(1)
	return pgx.BeginFunc(ctx, d.pool, f)
}

// IsUniqueViolation reports SQLSTATE 23505.
func IsUniqueViolation(err error) bool {
	pg, ok := errors.AsType[*pgconn.PgError](err)
	return ok && pg.Code == "23505"
}

// Rows collects every row into a struct by `db` tag or column name (see pgx.RowToStructByName).
func Rows[R any](ctx context.Context, q Querier, sql string, args ...any) ([]R, error) {
	rows, err := q.Query(ctx, sql, args...)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowToStructByName[R])
}

// Row returns the only row, or nil when there is none.
func Row[R any](ctx context.Context, q Querier, sql string, args ...any) (*R, error) {
	rows, err := q.Query(ctx, sql, args...)
	if err != nil {
		return nil, err
	}
	r, err := pgx.CollectOneRow(rows, pgx.RowToAddrOfStructByName[R])
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	return r, err
}

// Scalar returns the first column of the only row, or nil when there is none.
func Scalar[A any](ctx context.Context, q Querier, sql string, args ...any) (*A, error) {
	rows, err := q.Query(ctx, sql, args...)
	if err != nil {
		return nil, err
	}
	a, err := pgx.CollectOneRow(rows, pgx.RowTo[A])
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	return &a, err
}

type ids struct{ db *Database }

// NewIds is an IdSequence backed by platform.id_sequence, which starts at 10000.
func NewIds(d *Database) shared.IdSequence { return ids{d} }

func (s ids) Next(ctx context.Context) (n int64, err error) {
	err = s.db.QueryRow(ctx, "SELECT nextval('platform.id_sequence')").Scan(&n)
	return n, err
}

func registerTypes(m *pgtype.Map) {
	utc := &pgtype.TimestamptzCodec{ScanLocation: time.UTC}
	m.RegisterType(&pgtype.Type{Name: "timestamptz", OID: pgtype.TimestamptzOID, Codec: utc})
	marshal := func(v any) ([]byte, error) { return json.Marshal(v) }
	unmarshal := func(b []byte, v any) error { return json.Unmarshal(b, v) }
	m.RegisterType(&pgtype.Type{Name: "json", OID: pgtype.JSONOID, Codec: &pgtype.JSONCodec{Marshal: marshal, Unmarshal: unmarshal}})
	m.RegisterType(&pgtype.Type{Name: "jsonb", OID: pgtype.JSONBOID, Codec: &pgtype.JSONBCodec{Marshal: marshal, Unmarshal: unmarshal}})
	m.RegisterType(&pgtype.Type{Name: "numeric", OID: pgtype.NumericOID, Codec: decimalCodec{}})
}

// decimalCodec reads and writes NUMERIC as text for shared.Decimal and every type over it. pgtype.Numeric would drop
// trailing zeros, and with them the scale that is visible in JSON ("99.00").
type decimalCodec struct{ pgtype.NumericCodec }

func (decimalCodec) PreferredFormat() int16 { return pgtype.TextFormatCode }

type decimalValuer interface{ DecimalValue() shared.Decimal }
type decimalSetter interface{ SetDecimal(shared.Decimal) error }

func (c decimalCodec) PlanEncode(m *pgtype.Map, oid uint32, format int16, value any) pgtype.EncodePlan {
	if _, ok := value.(decimalValuer); ok {
		if format != pgtype.TextFormatCode {
			return nil
		}
		return encodeDecimal{}
	}
	return c.NumericCodec.PlanEncode(m, oid, format, value)
}

func (c decimalCodec) PlanScan(m *pgtype.Map, oid uint32, format int16, target any) pgtype.ScanPlan {
	if _, ok := target.(decimalSetter); ok {
		if format != pgtype.TextFormatCode {
			return nil
		}
		return scanDecimal{}
	}
	return c.NumericCodec.PlanScan(m, oid, format, target)
}

type encodeDecimal struct{}

func (encodeDecimal) Encode(value any, buf []byte) ([]byte, error) {
	return append(buf, value.(decimalValuer).DecimalValue().String()...), nil
}

type scanDecimal struct{}

func (scanDecimal) Scan(src []byte, target any) error {
	if src == nil {
		return errors.New("cannot scan NULL into a decimal")
	}
	d, err := shared.ParseDecimal(string(src))
	if err != nil {
		return err
	}
	return target.(decimalSetter).SetDecimal(d)
}
