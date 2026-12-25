package feedback

import (
	"context"
	"errors"
	"fmt"
	"strings"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	statusField = "Status"
	noteField   = "Note"
)

var columns = map[string]protocol.FeedbackReportStatus{
	"Received":    protocol.FeedbackReportStatusReceived,
	"Planned":     protocol.FeedbackReportStatusPlanned,
	"In progress": protocol.FeedbackReportStatusInProgress,
	"Done":        protocol.FeedbackReportStatusDone,
	"Won't do":    protocol.FeedbackReportStatusWontDo,
}

const (
	receivedColumn = "Received"
	doneColumn     = "Done"
	wontDoColumn   = "Won't do"
)

type board struct {
	id          string
	statusField string
	options     map[string]string
}

const boardQuery = `query($owner: String!, $number: Int!) {
  user(login: $owner) {
    projectV2(number: $number) {
      id
      field(name: "` + statusField + `") { ... on ProjectV2SingleSelectField { id options { id name } } }
    }
  }
}`

func (s *Syncer) loadBoard(ctx context.Context) (*board, error) {
	var out struct {
		User struct {
			ProjectV2 *struct {
				ID    string `json:"id"`
				Field struct {
					ID      string `json:"id"`
					Options []struct {
						ID   string `json:"id"`
						Name string `json:"name"`
					} `json:"options"`
				} `json:"field"`
			} `json:"projectV2"`
		} `json:"user"`
	}
	vars := map[string]any{"owner": s.cfg.ProjectOwner, "number": s.cfg.ProjectNumber}
	if err := s.graphql(ctx, boardQuery, vars, &out); err != nil {
		return nil, err
	}
	p := out.User.ProjectV2
	if p == nil {
		return nil, fmt.Errorf("project %s/%d not found", s.cfg.ProjectOwner, s.cfg.ProjectNumber)
	}
	b := &board{id: p.ID, statusField: p.Field.ID, options: map[string]string{}}
	for _, o := range p.Field.Options {
		b.options[o.Name] = o.ID
	}
	if b.statusField == "" {
		return nil, fmt.Errorf("project has no %s field", statusField)
	}
	for _, column := range []string{receivedColumn, doneColumn, wontDoColumn} {
		if b.options[column] == "" {
			return nil, fmt.Errorf("project %s field has no %q option", statusField, column)
		}
	}
	return b, nil
}

func (s *Syncer) setColumn(ctx context.Context, itemID, column string) error {
	vars := map[string]any{"project": s.board.id, "item": itemID, "field": s.board.statusField, "option": s.board.options[column]}
	return s.graphql(ctx, setStatusMutation, vars, nil)
}

const addItemMutation = `mutation($project: ID!, $content: ID!) {
  addProjectV2ItemById(input: {projectId: $project, contentId: $content}) { item { id } }
}`

const setStatusMutation = `mutation($project: ID!, $item: ID!, $field: ID!, $option: String!) {
  updateProjectV2ItemFieldValue(input: {projectId: $project, itemId: $item, fieldId: $field, value: {singleSelectOptionId: $option}}) {
    projectV2Item { id }
  }
}`

const itemsQuery = `query($project: ID!, $after: String) {
  node(id: $project) {
    ... on ProjectV2 {
      items(first: 100, after: $after) {
        pageInfo { hasNextPage endCursor }
        nodes {
          id
          status: fieldValueByName(name: "` + statusField + `") { ... on ProjectV2ItemFieldSingleSelectValue { name } }
          note: fieldValueByName(name: "` + noteField + `") { ... on ProjectV2ItemFieldTextValue { text } }
          content {
            ... on Issue {
              state
              stateReason
              timelineItems(itemTypes: [CLOSED_EVENT], last: 1) {
                nodes { ... on ClosedEvent { closer { ... on Commit { oid } ... on PullRequest { mergeCommit { oid } } } } }
              }
            }
          }
        }
      }
    }
  }
}`

type boardItem struct {
	ID     string `json:"id"`
	Status *struct {
		Name string `json:"name"`
	} `json:"status"`
	Note *struct {
		Text string `json:"text"`
	} `json:"note"`
	Content struct {
		State         string `json:"state"`
		StateReason   string `json:"stateReason"`
		TimelineItems struct {
			Nodes []struct {
				Closer *struct {
					OID         string `json:"oid"`
					MergeCommit *struct {
						OID string `json:"oid"`
					} `json:"mergeCommit"`
				} `json:"closer"`
			} `json:"nodes"`
		} `json:"timelineItems"`
	} `json:"content"`
}

func (i boardItem) completed() bool {
	return i.Content.State == "CLOSED" && i.Content.StateReason == "COMPLETED"
}

func (i boardItem) notPlanned() bool {
	return i.Content.State == "CLOSED" && i.Content.StateReason == "NOT_PLANNED"
}

// fixCommit is the commit or merged pull request that closed the issue as completed, empty when it was
// closed by hand.
func (i boardItem) fixCommit() string {
	nodes := i.Content.TimelineItems.Nodes
	if !i.completed() || len(nodes) == 0 || nodes[len(nodes)-1].Closer == nil {
		return ""
	}
	closer := nodes[len(nodes)-1].Closer
	if closer.MergeCommit != nil {
		return closer.MergeCommit.OID
	}
	return closer.OID
}

func (i boardItem) status() protocol.FeedbackReportStatus {
	switch {
	case i.completed():
		return protocol.FeedbackReportStatusDone
	case i.notPlanned():
		return protocol.FeedbackReportStatusWontDo
	}
	if i.Status != nil {
		if st, ok := columns[i.Status.Name]; ok {
			return st
		}
	}
	return protocol.FeedbackReportStatusReceived
}

func (i boardItem) closedColumn() string {
	switch {
	case i.completed():
		return doneColumn
	case i.notPlanned():
		return wontDoColumn
	}
	return ""
}

func (i boardItem) note() string {
	if i.Note == nil {
		return ""
	}
	return strings.TrimSpace(i.Note.Text)
}

func (s *Syncer) pullBoard(ctx context.Context, reports []Feedback) error {
	items, err := s.boardItems(ctx)
	if err != nil {
		return fmt.Errorf("read board: %w", err)
	}
	var tags *releases
	var errs []error
	for i, f := range reports {
		item, ok := items[f.ItemID]
		if !ok {
			continue
		}
		if column := item.closedColumn(); column != "" && (item.Status == nil || item.Status.Name != column) {
			if err := s.setColumn(ctx, f.ItemID, column); err != nil {
				errs = append(errs, fmt.Errorf("move %s to %s: %w", f.SentryID, column, err))
			} else {
				s.log.InfoContext(ctx, "feedback_board_column_moved", "sentry_issue_id", f.SentryID, "code", shortCode(f.Code), "column", column)
			}
		}
		before := f
		f.Status, f.Note = item.status(), item.note()
		if commit := item.fixCommit(); commit != f.FixCommit {
			f.FixCommit, f.FixedIn = commit, ""
		}
		if f.FixCommit != "" && f.FixedIn == "" {
			if tags == nil {
				tags = &releases{syncer: s}
			}
			version, err := tags.firstContaining(ctx, f.FixCommit)
			if err != nil {
				errs = append(errs, fmt.Errorf("find release of %s: %w", f.FixCommit, err))
			}
			f.FixedIn = version
		}
		reports[i] = f
		if f.Status == before.Status && f.Note == before.Note && f.FixCommit == before.FixCommit && f.FixedIn == before.FixedIn {
			continue
		}
		f.UpdatedAt = s.now()
		if err := s.store.PutFeedback(ctx, f); err != nil {
			return errors.Join(append(errs, err)...)
		}
		s.log.InfoContext(ctx, "feedback_status_changed", "sentry_issue_id", f.SentryID, "code", shortCode(f.Code),
			"status", string(f.Status), "fix_commit", f.FixCommit, "fixed_in", f.FixedIn)
	}
	return errors.Join(errs...)
}

func (s *Syncer) boardItems(ctx context.Context) (map[string]boardItem, error) {
	items := map[string]boardItem{}
	var after *string
	for {
		var out struct {
			Node struct {
				Items struct {
					PageInfo struct {
						HasNextPage bool   `json:"hasNextPage"`
						EndCursor   string `json:"endCursor"`
					} `json:"pageInfo"`
					Nodes []boardItem `json:"nodes"`
				} `json:"items"`
			} `json:"node"`
		}
		if err := s.graphql(ctx, itemsQuery, map[string]any{"project": s.board.id, "after": after}, &out); err != nil {
			return nil, err
		}
		for _, item := range out.Node.Items.Nodes {
			items[item.ID] = item
		}
		page := out.Node.Items.PageInfo
		if !page.HasNextPage {
			return items, nil
		}
		after = &page.EndCursor
	}
}
