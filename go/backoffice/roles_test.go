package backoffice_test

import (
	"encoding/json/v2"
	"slices"
	"strings"
	"testing"

	"mpbuilder/apikernel"
	"mpbuilder/backoffice"
	"mpbuilder/modules/identity"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/testkit/httpreplay"
)

const (
	operator = identity.RoleOperator
	prepress = identity.RolePrepress
	manager  = identity.RoleManager
	admin    = identity.RoleAdmin
)

// Who may call a route, in the order a refusal lists the roles.
var (
	anyStaff = []identity.EmployeeRole{operator, prepress, manager, admin}
	intake   = []identity.EmployeeRole{operator, manager, admin}
	editors  = []identity.EmployeeRole{operator, manager, admin, prepress}
	managers = []identity.EmployeeRole{manager, admin}
	admins   = []identity.EmployeeRole{admin}
)

var requiredRoles = map[string][]identity.EmployeeRole{
	"GET /auth/session": anyStaff,
	"GET /dashboard":    anyStaff,

	"POST /orders/search":                    anyStaff,
	"GET /orders/{orderId}":                  anyStaff,
	"POST /orders/{orderId}/accept":          intake,
	"POST /orders/{orderId}/hold":            intake,
	"POST /orders/{orderId}/resume":          intake,
	"POST /orders/{orderId}/advance":         intake,
	"POST /orders/{orderId}/payment/confirm": intake,
	"POST /orders/{orderId}/payment/status":  managers,
	"POST /orders/line-edits":                editors,
	"POST /orders/{orderId}/cancel":          intake,
	"POST /orders/{orderId}/notes":           anyStaff,

	"POST /uploads":                                        anyStaff,
	"PUT /uploads/{uploadId}/parts/{part}":                 anyStaff,
	"GET /orders/{orderId}/artwork":                        anyStaff,
	"POST /orders/{orderId}/artwork":                       anyStaff,
	"POST /artwork/{artworkId}/approve":                    anyStaff,
	"POST /artwork/{artworkId}/reject":                     anyStaff,
	"POST /artwork/{artworkId}/request-changes":            anyStaff,
	"POST /orders/{orderId}/artwork/{artworkId}/revisions": anyStaff,
	"POST /orders/{orderId}/artwork/{artworkId}/preflight": anyStaff,
	"GET /production-profiles":                             anyStaff,
	"GET /orders/{orderId}/design-snapshots":               anyStaff,
	"GET /orders/{orderId}/production-outputs":             anyStaff,
	"POST /orders/{orderId}/production-outputs":            anyStaff,
	"GET /production-outputs/{outputId}/files/{role}":      anyStaff,

	"GET /catalog":                           anyStaff,
	"GET /catalog/ruleset":                   anyStaff,
	"PUT /catalog/categories":                managers,
	"DELETE /catalog/categories/{id}":        managers,
	"PUT /catalog/materials":                 managers,
	"DELETE /catalog/materials/{id}":         managers,
	"PUT /catalog/finishes":                  managers,
	"DELETE /catalog/finishes/{id}":          managers,
	"PUT /catalog/printing-methods":          managers,
	"DELETE /catalog/printing-methods/{id}":  managers,
	"PUT /catalog/showcases":                 managers,
	"DELETE /catalog/showcases/{categoryId}": managers,
	"PUT /catalog/rules":                     managers,
	"DELETE /catalog/rules/{id}":             managers,

	"GET /pricing/pricelists":               anyStaff,
	"PUT /pricing/pricelists":               managers,
	"GET /pricing/agreements":               anyStaff,
	"PUT /pricing/agreements":               managers,
	"POST /pricing/agreements/delete":       managers,
	"GET /pricing/promo-codes":              anyStaff,
	"PUT /pricing/promo-codes":              managers,
	"POST /pricing/promo-codes/{id}/active": managers,
	"DELETE /pricing/promo-codes/{id}":      managers,
	"GET /pricing/cost-sheets":              anyStaff,
	"PUT /pricing/cost-sheets":              managers,
	"POST /pricing/margin-simulation":       anyStaff,

	"POST /customers/search":                     anyStaff,
	"GET /customers/{customerId}":                anyStaff,
	"GET /company-registry/{query}":              anyStaff,
	"POST /customers":                            managers,
	"POST /customers/{customerId}/approve":       managers,
	"POST /customers/{customerId}/suspend":       managers,
	"POST /customers/{customerId}/deactivate":    managers,
	"POST /customers/{customerId}/tier":          managers,
	"POST /customers/{customerId}/payment-terms": managers,
	"PUT /customers/profile":                     managers,
	"POST /customers/{customerId}/notes":         anyStaff,

	"GET /staff":                      managers,
	"POST /staff":                     admins,
	"PUT /staff/{employeeId}/roles":   admins,
	"POST /staff/{employeeId}/active": admins,
	"POST /staff/password-reset":      admins,

	"GET /settings/delivery":                    anyStaff,
	"PUT /settings/pickup-locations":            managers,
	"DELETE /settings/pickup-locations/{id}":    managers,
	"PUT /settings/couriers":                    managers,
	"DELETE /settings/couriers/{currency}/{id}": managers,
	"PUT /settings/bank-accounts/{currency}":    managers,
}

// recordedRequest is a well-formed request of the route.
func recordedRequest(t *testing.T, exchanges []httpreplay.Exchange, route string) httpreplay.Exchange {
	t.Helper()
	method, template, _ := strings.Cut(route, " ")
	want := strings.Split(backoffice.BasePath+template, "/")
	for _, e := range exchanges {
		got := strings.Split(e.Path, "/")
		if e.Method == method && e.Status < 300 && len(got) == len(want) && !slices.ContainsFunc(want, func(s string) bool {
			i := slices.Index(want, s)
			return !strings.HasPrefix(s, "{") && s != got[i]
		}) {
			return e
		}
	}
	t.Fatalf("no recorded request for %s", route)
	return httpreplay.Exchange{}
}

func TestEveryRouteChecksSessionAndRoles(t *testing.T) {
	a := newApp(t)
	exchanges := httpreplay.Load(t, "http/backoffice")
	tokens := map[identity.EmployeeRole]string{}
	for _, role := range anyStaff {
		name := strings.ToLower(string(role))
		email := shared.EmailAddress("only-" + name + "@printshop.cz")
		must(a.Identity.CreateStaffMember(a.ctx, identity.CreateStaffCmd{
			EmployeeId: shared.EmployeeId("emp-only-" + name), DisplayName: shared.NonEmptyString(name), Email: email,
			Roles: []identity.EmployeeRole{role}, InitialPassword: staffPassword,
		}))(t)
		tokens[role] = string(a.staff(t, email))
	}
	customer := string(a.customer(t))
	guest := string(must(a.Identity.StartGuestSession(a.ctx))(t).Token)

	for route, allowed := range requiredRoles {
		t.Run(route, func(t *testing.T) {
			request := recordedRequest(t, exchanges, route)
			var token string
			p := &httpreplay.Replayer{
				Handler: handlerOf(a.routes), Context: a.ctx, Token: func(httpreplay.Exchange) string { return token },
			}
			send := func(as string) (int, backoffice.Error) {
				token = as
				got := p.Send(t, request)
				var envelope apikernel.ApiError[backoffice.Error]
				if got.Status < 400 {
					return got.Status, nil
				}
				if err := json.Unmarshal(got.Body, &envelope); err != nil {
					t.Fatalf("status %d: %v: %s", got.Status, err, got.Body)
				}
				return got.Status, envelope.Error.V
			}
			refused := func(as string, status int, want backoffice.Error) {
				t.Helper()
				gotStatus, got := send(as)
				testkit.Equal(t, status, gotStatus)
				testkit.Equal(t, want, got)
			}
			refused("", 401, backoffice.Unauthenticated{Reason: "Authentication required"})
			refused("unknown", 401, backoffice.Unauthenticated{Reason: "Session not found or has been revoked"})
			refused(customer, 403, backoffice.NotAnEmployeeSession{})
			refused(guest, 403, backoffice.NotAnEmployeeSession{})
			for _, role := range anyStaff {
				if !slices.Contains(allowed, role) {
					refused(tokens[role], 403, backoffice.Forbidden{
						RequiredRoles: allowed, ActualRoles: []identity.EmployeeRole{role},
					})
					continue
				}
				// The recorded ids need not exist here, so any answer after the checks will do.
				if status, err := send(tokens[role]); status == 401 || status == 403 || status >= 500 {
					t.Errorf("%s was refused: %d %v", role, status, err)
				}
			}
		})
	}
}

func TestLoginAndLogoutNeedNoRole(t *testing.T) {
	a := newApp(t)
	p := &httpreplay.Replayer{Handler: handlerOf(a.routes), Context: a.ctx}
	exchanges := httpreplay.Load(t, "http/backoffice")
	testkit.Equal(t, 200, p.Send(t, recordedRequest(t, exchanges, "POST /auth/login")).Status)

	logout := recordedRequest(t, exchanges, "POST /auth/logout")
	token := ""
	p.Token = func(httpreplay.Exchange) string { return token }
	testkit.Equal(t, 401, p.Send(t, logout).Status)
	for _, token = range []string{string(a.staff(t, prepressEmail)), "unknown"} {
		testkit.Equal(t, 204, p.Send(t, logout).Status)
	}
}

// The recorded OpenAPI document lists every route but the file download.
func TestRoleTableIsComplete(t *testing.T) {
	var document struct {
		Paths map[string]map[string]any `json:"paths"`
	}
	if err := json.Unmarshal(testkit.Fixture(t, "http/openapi.json"), &document); err != nil {
		t.Fatal(err)
	}
	documented := 0
	for path, operations := range document.Paths {
		route, ours := strings.CutPrefix(path, backoffice.BasePath)
		for method := range operations {
			if !ours || method == "description" {
				continue
			}
			documented++
			key := strings.ToUpper(method) + " " + route
			if key != "POST /auth/login" && key != "POST /auth/logout" && requiredRoles[key] == nil {
				t.Errorf("%s is not in the table", key)
			}
		}
	}
	testkit.Equal(t, documented+1, len(requiredRoles)+2)
}
