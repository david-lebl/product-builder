package wiring

import (
	"context"
	"errors"
	"sync/atomic"
	"testing"
	"testing/synctest"
	"time"

	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/notifications"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

type outboxStub struct {
	notifications.Service
	dispatch func(context.Context)
}

func (o outboxStub) DispatchDue(ctx context.Context) (notifications.DispatchReport, error) {
	o.dispatch(ctx)
	return notifications.DispatchReport{}, nil
}

type pdfQueueStub struct {
	design.ProductionService
	rounds *atomic.Int64
}

func (pdfQueueStub) RecoverStaleGenerating(context.Context, shared.Instant) (int, error) {
	return 0, nil
}

func (q pdfQueueStub) ProcessQueued(context.Context, int) (design.DispatchReport, error) {
	q.rounds.Add(1)
	return design.DispatchReport{}, nil
}

func TestBackgroundWorkRunsOnItsSchedule(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		c, _ := showcase(t, Options{})
		var mailRounds, pdfRounds atomic.Int64
		c.Notifications = outboxStub{dispatch: func(context.Context) { mailRounds.Add(1) }}
		c.Design.Production = pdfQueueStub{rounds: &pdfRounds}

		endSession := func() {
			t.Helper()
			session := must[identity.AuthSession](t)(c.Identity.StartGuestSession(t.Context()))
			if err := c.Identity.Logout(t.Context(), session.Token); err != nil {
				t.Fatal(err)
			}
		}
		left := func() int { return must[int](t)(c.Identity.PurgeEndedSessions(t.Context())) }

		endSession()
		ctx, cancel := context.WithCancel(t.Context())
		stopped := make(chan struct{})
		go func() { c.RunBackground(ctx); close(stopped) }()
		synctest.Wait()
		testkit.Equal(t, 0, left()) // purged at the start

		time.Sleep(10*time.Second + time.Millisecond)
		synctest.Wait()
		testkit.Equal(t, int64(6), mailRounds.Load())
		testkit.Equal(t, int64(11), pdfRounds.Load())

		endSession()
		time.Sleep(time.Hour)
		synctest.Wait()
		testkit.Equal(t, 0, left())

		cancel()
		<-stopped
	})
}

func TestBackgroundWorkIsWaitedFor(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		c, _ := showcase(t, Options{})
		finished := false
		c.Notifications = outboxStub{dispatch: func(ctx context.Context) {
			<-ctx.Done()
			time.Sleep(time.Minute) // the mail server is slow
			finished = true
		}}
		ctx, cancel := context.WithCancel(t.Context())
		time.AfterFunc(time.Second, cancel)
		c.RunBackground(ctx)
		if !finished {
			t.Error("returned while a mail was being sent")
		}
	})
}

func TestHousekeepingSurvivesFailures(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		ctx, cancel := context.WithTimeout(t.Context(), 150*time.Minute)
		defer cancel()
		runs := 0
		housekeep(ctx, "things", func(context.Context) (int, error) {
			runs++
			if runs == 1 {
				panic("broken")
			}
			return 0, errors.New("database down")
		})
		testkit.Equal(t, 3, runs)
	})
}
