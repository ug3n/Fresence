package main

import (
	"context"
	"fmt"
	"io"
	"time"

	"github.com/ug3n/Fresence/server/internal/delivery"
)

// runNotice does `notice`, `notice set <duration> <text>` and `notice clear`, printing the notice that results.
func runNotice(ctx context.Context, board delivery.NoticeBoard, out io.Writer, args []string) error {
	switch {
	case len(args) == 0:
		notice, err := board.Current(ctx)
		if err != nil {
			return fmt.Errorf("show notice: %w", err)
		}
		return printNotice(out, notice)
	case len(args) == 3 && args[0] == "set":
		lasts, err := time.ParseDuration(args[1])
		if err != nil {
			return fmt.Errorf("duration %q, want one like 90m or 48h: %w", args[1], err)
		}
		notice, err := board.Set(ctx, args[2], lasts)
		if err != nil {
			return fmt.Errorf("set notice: %w", err)
		}
		return printNotice(out, notice)
	case len(args) == 1 && args[0] == "clear":
		if err := board.Clear(ctx); err != nil {
			return fmt.Errorf("clear notice: %w", err)
		}
		return printNotice(out, delivery.Notice{})
	default:
		return errUsage
	}
}

func printNotice(out io.Writer, n delivery.Notice) error {
	text := "no notice\n"
	if len(n.ID) > 0 {
		text = fmt.Sprintf("%s\nsent %s, ends %s\n", n.Text, n.SentAt.UTC().Format(time.RFC3339), n.EndsAt.UTC().Format(time.RFC3339))
	}
	if _, err := io.WriteString(out, text); err != nil {
		return fmt.Errorf("print notice: %w", err)
	}
	return nil
}
