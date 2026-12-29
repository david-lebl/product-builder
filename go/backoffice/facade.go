// Package backoffice is the backend of the staff application: it puts the contexts together for order intake, artwork
// review, manufacturing PDFs, and the administration of catalog, prices, customers, staff and store settings.
package backoffice

import (
	"context"
	"errors"
	"slices"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

type Deps struct {
	Catalog         catalog.Service
	Pricing         pricing.Service
	Customers       customers.Service
	Registry        customers.CompanyRegistry
	Identity        identity.Service
	Orders          ordering.OrderService
	CheckoutOptions ordering.CheckoutOptionsService
	Artwork         artwork.Service
	Designs         design.Service
	Production      design.ProductionService
	Ids             shared.IdSequence
}

// Facade is what staff can do. Every method but LoginStaff takes the token of a staff session and checks the roles of
// its employee; refusals are [Error]s. Returned values are shared and must not be modified.
type Facade struct{ deps Deps }

func New(deps Deps) *Facade { return &Facade{deps} }

// The roles that may call a method. A [Forbidden] lists them in this order.
var (
	anyStaff       = identity.EmployeeRoles
	intake         = []identity.EmployeeRole{identity.RoleOperator, identity.RoleManager, identity.RoleAdmin}
	lineEditors    = append(slices.Clone(intake), identity.RolePrepress)
	managers       = []identity.EmployeeRole{identity.RoleManager, identity.RoleAdmin}
	administrators = []identity.EmployeeRole{identity.RoleAdmin}
)

func (f *Facade) authorize(ctx context.Context, token identity.SessionToken, allowed []identity.EmployeeRole) (*identity.Employee, error) {
	auth, err := f.ValidateStaffSession(ctx, token)
	if err != nil {
		return nil, err
	}
	for _, role := range auth.Employee.Roles {
		if slices.Contains(allowed, role) {
			return &auth.Employee, nil
		}
	}
	return nil, Forbidden{RequiredRoles: allowed, ActualRoles: auth.Employee.Roles}
}

func (f *Facade) LoginStaff(ctx context.Context, cmd StaffLoginRequest) (*StaffAuthResult, error) {
	session, err := f.deps.Identity.LoginWithPassword(ctx, cmd.Email, cmd.Password)
	if err != nil {
		return nil, wrapError(err)
	}
	employee := session.Employee()
	if employee == nil {
		if err := f.deps.Identity.Logout(ctx, session.Token); err != nil {
			return nil, err
		}
		return nil, NotAnEmployeeSession{}
	}
	return &StaffAuthResult{session, *employee}, nil
}

func (f *Facade) ValidateStaffSession(ctx context.Context, token identity.SessionToken) (*StaffAuthResult, error) {
	session, err := f.deps.Identity.ValidateSession(ctx, token)
	if refusal, ok := errors.AsType[identity.Error](err); ok {
		return nil, Unauthenticated{refusal.Error()}
	}
	if err != nil {
		return nil, err
	}
	employee := session.Employee()
	if employee == nil {
		return nil, NotAnEmployeeSession{}
	}
	return &StaffAuthResult{session, *employee}, nil
}

// LogoutStaff revokes any session, also one that is not valid any more.
func (f *Facade) LogoutStaff(ctx context.Context, token identity.SessionToken) error {
	return f.deps.Identity.Logout(ctx, token)
}

func (f *Facade) GetDashboardSummary(ctx context.Context, token identity.SessionToken) (*DashboardSummary, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	orders, err := f.deps.Orders.ListOrders(ctx, ordering.OrderFilter{})
	if err != nil {
		return nil, err
	}
	accounts, err := f.deps.Customers.ListCustomers(ctx, customers.Filter{})
	if err != nil {
		return nil, err
	}
	promos, err := f.deps.Pricing.ListPromoCodes(ctx)
	if err != nil {
		return nil, err
	}
	products, err := f.deps.Catalog.GetCatalog(ctx)
	if err != nil {
		return nil, err
	}

	byStatus := map[ordering.OrderStatusKind]int{}
	for _, o := range orders {
		byStatus[ordering.KindOf(o.Status)]++
	}
	var pending []*customers.View
	for _, c := range accounts {
		if c.Status == customers.PendingApproval {
			pending = append(pending, c)
		}
	}
	activePromos := 0
	for _, p := range promos {
		if p.IsActive {
			activePromos++
		}
	}
	return &DashboardSummary{
		TotalOrders: len(orders),
		OrdersAwaitingIntake: byStatus[ordering.KindPlaced] + byStatus[ordering.KindAwaitingPayment] +
			byStatus[ordering.KindConfirmed],
		OrdersAwaitingPayment:  byStatus[ordering.KindAwaitingPayment],
		OrdersAccepted:         byStatus[ordering.KindAccepted],
		OrdersInProduction:     byStatus[ordering.KindInProduction],
		OrdersReadyForDispatch: byStatus[ordering.KindReadyForDispatch],
		OrdersOnHold:           byStatus[ordering.KindOnHold],
		OrdersCompleted:        byStatus[ordering.KindCompleted],
		PendingB2BCustomers:    len(pending),
		TotalCustomers:         len(accounts),
		ActivePromoCodes:       activePromos,
		CatalogCategoryCount:   len(products.Categories),
		CatalogMaterialCount:   len(products.Materials),
		RecentOrders:           orders[:min(10, len(orders))],
		PendingCustomers:       pending,
	}, nil
}
