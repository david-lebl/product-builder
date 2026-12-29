package core

import (
	"slices"

	"mpbuilder/modules/artwork"
	"mpbuilder/shared"
)

// newSubmission starts a submission with one revision holding file.
func newSubmission(cmd artwork.UploadArtworkCmd, file artwork.AssetFileMetadata, now shared.Instant) (*artwork.Submission, error) {
	if cmd.VersionIndex < 1 {
		return nil, artwork.InvalidVersionIndex{VersionIndex: cmd.VersionIndex}
	}
	if cmd.Source.V == nil {
		cmd.Source.V = artwork.CustomerUpload{}
	}
	revision := newRevision(1, file, cmd.ExtractedSpecs, cmd.Requirement, now)
	return &artwork.Submission{
		Id: cmd.ArtworkId, Owner: cmd.Owner, ComponentKey: cmd.ComponentKey, VersionIndex: cmd.VersionIndex,
		Status: statusAfter(revision.Preflight), Revisions: []artwork.Revision{revision}, Source: cmd.Source,
	}, nil
}

func newRevision(number int, file artwork.AssetFileMetadata, specs artwork.ExtractedFileSpecs, req *artwork.PreflightRequirement, now shared.Instant) artwork.Revision {
	r := artwork.Revision{RevisionNumber: number, File: file, ExtractedSpecs: specs, UploadedAt: now}
	if req != nil {
		r.Preflight = evaluatePreflight(specs, *req, now)
	}
	return r
}

func statusAfter(report *artwork.PreflightReport) artwork.Status {
	switch {
	case report == nil:
		return artwork.Status{V: artwork.StatusUploaded{}}
	case report.HasFailures():
		return artwork.Status{V: artwork.StatusPreflightFailed{}}
	}
	return artwork.Status{V: artwork.StatusPreflightPassed{}}
}

// checkRevisable refuses another revision of an approved artwork, or beyond what the policy allows the uploader.
func checkRevisable(s *artwork.Submission, policy *artwork.StoragePolicy, uploader artwork.Uploader) error {
	if isApproved(s) {
		return artwork.AlreadyFinalized{Id: s.Id, Status: s.Status}
	}
	if limit, capped := policy.RevisionCap(uploader); capped && len(s.Revisions) >= limit {
		return artwork.TooManyRevisions{Id: s.Id, Max: limit}
	}
	return nil
}

func isApproved(s *artwork.Submission) bool {
	_, ok := s.Status.V.(artwork.StatusOperatorApproved)
	return ok
}

func withRevision(s *artwork.Submission, r artwork.Revision) *artwork.Submission {
	changed := *s
	changed.Revisions = append(slices.Clone(s.Revisions), r)
	changed.Status = statusAfter(r.Preflight)
	return &changed
}

// withPreflight evaluates the latest revision again.
func withPreflight(s *artwork.Submission, req artwork.PreflightRequirement, now shared.Instant) *artwork.Submission {
	changed := *s
	changed.Revisions = slices.Clone(s.Revisions)
	latest := changed.Latest()
	latest.Preflight = evaluatePreflight(latest.ExtractedSpecs, req, now)
	changed.Status = statusAfter(latest.Preflight)
	return &changed
}

func withStatus(s *artwork.Submission, status artwork.StatusCase) *artwork.Submission {
	changed := *s
	changed.Status = artwork.Status{V: status}
	return &changed
}

func approve(s *artwork.Submission, operator shared.EmployeeId, override bool, now shared.Instant) (*artwork.Submission, error) {
	switch s.Status.V.(type) {
	case artwork.StatusPreflightFailed:
		if !override {
			return nil, artwork.CannotApproveFailedPreflight{Id: s.Id}
		}
	case artwork.StatusRejected:
		return nil, artwork.AlreadyFinalized{Id: s.Id, Status: s.Status}
	}
	return withStatus(s, artwork.StatusOperatorApproved{ApprovedBy: operator, ApprovedAt: now}), nil
}

func requestChanges(s *artwork.Submission, notes shared.NonEmptyString) (*artwork.Submission, error) {
	if isApproved(s) {
		return nil, artwork.AlreadyFinalized{Id: s.Id, Status: s.Status}
	}
	return withStatus(s, artwork.StatusChangesRequested{Notes: notes}), nil
}

func reject(s *artwork.Submission, reason shared.NonEmptyString) (*artwork.Submission, error) {
	if isApproved(s) {
		return nil, artwork.AlreadyFinalized{Id: s.Id, Status: s.Status}
	}
	return withStatus(s, artwork.StatusRejected{Reason: reason}), nil
}

func withOwner(s *artwork.Submission, owner artwork.Owner) *artwork.Submission {
	changed := *s
	changed.Owner = owner
	return &changed
}

func withDesignSnapshot(s *artwork.Submission, snapshot shared.DesignSnapshotId) *artwork.Submission {
	studio, ok := s.Source.V.(artwork.DesignStudio)
	if !ok {
		return s
	}
	changed := *s
	changed.Source.V = artwork.DesignStudio{DesignId: studio.DesignId, SnapshotId: &snapshot}
	return &changed
}

func view(s *artwork.Submission) *artwork.SubmissionView {
	return &artwork.SubmissionView{
		Id:             s.Id,
		Owner:          s.Owner,
		ComponentKey:   s.ComponentKey,
		VersionIndex:   s.VersionIndex,
		Status:         s.Status,
		LatestRevision: *s.Latest(),
		RevisionCount:  len(s.Revisions),
		Revisions:      s.Revisions,
		CreatedAt:      s.Revisions[0].UploadedAt,
		Source:         s.Source,
	}
}

func viewed(s *artwork.Submission, err error) (*artwork.SubmissionView, error) {
	if err != nil {
		return nil, err
	}
	return view(s), nil
}
