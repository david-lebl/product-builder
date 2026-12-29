package apikernel

import (
	"net/http"
	"reflect"
	"slices"
	"strings"

	"mpbuilder/wire"
)

// StatusOf is the HTTP status of a typed error. A case holding nothing but another error, such as
// ArtworkFailure(FileRejected(TooLarge)), has the status of the innermost one.
func StatusOf[E error](err wire.Sum[E]) int { return statusOf(err) }

type sum interface{ CaseName() string }

func statusOf(s sum) int {
	fields := reflect.ValueOf(s).FieldByName("V").Elem()
	if fields.Kind() == reflect.Struct && fields.NumField() == 1 && fields.Type().Field(0).IsExported() {
		if inner, ok := fields.Field(0).Interface().(sum); ok && holdsError(inner) {
			return statusOf(inner)
		}
	}
	return StatusOfCase(s.CaseName())
}

func holdsError(s sum) bool {
	v := reflect.ValueOf(s)
	if v.Kind() != reflect.Struct {
		return false
	}
	_, ok := v.FieldByName("V").Interface().(error)
	return ok
}

// The first rule that matches the case name wins; order matters (SessionNotFound is 401, not 404).
var statusRules = []struct {
	status   int
	contains []string
	equals   []string
}{
	{status: http.StatusUnauthorized, contains: []string{
		"Unauthenticated", "InvalidCredentials", "SessionExpired", "SessionNotFound", "SessionRevoked"}},
	{status: http.StatusForbidden, contains: []string{
		"Forbidden", "AccessDenied", "NotOwned", "NotACustomerSession", "NotAShopperSession", "NotAnEmployeeSession", "AccountNotActive"}},
	{status: http.StatusGone, equals: []string{"UploadExpired"}},
	{status: http.StatusTooManyRequests, equals: []string{"TooManyOpenUploads"}},
	{status: http.StatusNotFound, contains: []string{"NotFound"}},
	{status: http.StatusRequestEntityTooLarge, contains: []string{"TooLarge"}},
	{status: http.StatusUnsupportedMediaType, equals: []string{"UnsupportedFormat"}},
	{status: http.StatusUnprocessableEntity, equals: []string{"UnsafeContent"}},
	{status: http.StatusConflict, contains: []string{
		"Already", "InUse", "Conflict", "Exists", "Locked", "NotEditable", "PendingAssetUploads", "UploadNotReceived",
		"PurposeMismatch", "UnexpectedPart", "TransferMismatch"}},
	{status: http.StatusServiceUnavailable, equals: []string{"StorageUnavailable", "RegistryUnavailable"}},
}

// StatusOfCase applies the naming rules to one case name.
func StatusOfCase(name string) int {
	within := func(part string) bool { return strings.Contains(name, part) }
	for _, rule := range statusRules {
		if slices.Contains(rule.equals, name) || slices.ContainsFunc(rule.contains, within) {
			return rule.status
		}
	}
	return http.StatusBadRequest
}
