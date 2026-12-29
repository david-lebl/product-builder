package backoffice

import (
	"context"

	"mpbuilder/modules/identity"
	"mpbuilder/shared"
)

func (f *Facade) ListStaffMembers(ctx context.Context, token identity.SessionToken) ([]identity.StaffMemberView, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return f.deps.Identity.ListStaffMembers(ctx)
}

func (f *Facade) CreateStaffMember(ctx context.Context, token identity.SessionToken, cmd identity.CreateStaffCmd) (identity.StaffMemberView, error) {
	if _, err := f.authorize(ctx, token, administrators); err != nil {
		return identity.StaffMemberView{}, err
	}
	return wrap(f.deps.Identity.CreateStaffMember(ctx, cmd))
}

func (f *Facade) UpdateStaffRoles(ctx context.Context, token identity.SessionToken, id shared.EmployeeId, roles []identity.EmployeeRole) (identity.StaffMemberView, error) {
	if _, err := f.authorize(ctx, token, administrators); err != nil {
		return identity.StaffMemberView{}, err
	}
	return wrap(f.deps.Identity.UpdateStaffRoles(ctx, id, roles))
}

func (f *Facade) SetStaffActive(ctx context.Context, token identity.SessionToken, id shared.EmployeeId, active bool) (identity.StaffMemberView, error) {
	if _, err := f.authorize(ctx, token, administrators); err != nil {
		return identity.StaffMemberView{}, err
	}
	return wrap(f.deps.Identity.SetStaffActive(ctx, id, active))
}

func (f *Facade) ResetStaffPassword(ctx context.Context, token identity.SessionToken, cmd PasswordResetRequest) error {
	if _, err := f.authorize(ctx, token, administrators); err != nil {
		return err
	}
	return wrapError(f.deps.Identity.ResetPassword(ctx, cmd.Email, cmd.NewPassword))
}
