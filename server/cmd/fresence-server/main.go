package main

import (
	"context"
	"encoding/hex"
	"errors"
	"fmt"
	"log/slog"
	"os"

	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/catalog"
	"github.com/ug3n/Fresence/server/internal/delivery"
	"github.com/ug3n/Fresence/server/internal/health"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/media"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/rooms"
	"github.com/ug3n/Fresence/server/internal/stats"
)

var modules = []fx.Option{
	platform.Module,
	health.Module,
	identity.Module,
	rooms.Module,
	media.Module,
	delivery.Module,
	catalog.Module,
	stats.Module,
	fx.Provide(
		func(d identity.DeviceDirectory) delivery.Devices { return d },
		func(d identity.DeviceDirectory) rooms.Devices { return d },
		func(d identity.DeviceDirectory) catalog.Devices { return d },
		func(d rooms.Directory) identity.Rooms { return d },
		func(d rooms.Directory) delivery.Rooms { return d },
		func(d rooms.Directory) media.Members { return d },
		func(d identity.DeviceDirectory) media.Devices { return d },
		func(c identity.ChainHeads) delivery.Chains { return c },
		func(c identity.Census) stats.Accounts { return c },
		func(c rooms.Census) stats.Rooms { return c },
		func(c media.Census) stats.Media { return c },
	),
}

const (
	eraseCommand  = "erase-account"
	noticeCommand = "notice"
)

var errUsage = errors.New("usage: fresence-server [" + eraseCommand + " <account_id hex> | " +
	noticeCommand + " [set <duration> <text> | clear]]")

func main() {
	if len(os.Args) > 1 {
		if err := runCommand(os.Args[1:]); err != nil {
			slog.Error("command_failed", "command", os.Args[1], "error", err.Error())
			os.Exit(1)
		}
		return
	}
	fx.New(append(modules, fx.WithLogger(platform.FxLogger))...).Run()
}

func runCommand(args []string) error {
	command, operand, flags := args[0], "", args[1:]
	if len(flags) > 0 {
		operand, flags = flags[0], flags[1:]
	}
	switch {
	case command == eraseCommand && operand != "" && len(flags) == 0:
		// Populate builds only what the command needs: no listener, no bus, no migrations.
		var eraser identity.AccountEraser
		if err := populate(&eraser); err != nil {
			return err
		}
		return eraseAccount(context.Background(), eraser, operand)
	case command == noticeCommand:
		var board delivery.NoticeBoard
		if err := populate(&board); err != nil {
			return err
		}
		return runNotice(context.Background(), board, os.Stdout, args[1:])
	default:
		return errUsage
	}
}

func populate(target any) error {
	app := fx.New(append(modules, fx.NopLogger, fx.Populate(target))...)
	if err := app.Err(); err != nil {
		return fmt.Errorf("build: %w", err)
	}
	return nil
}

func eraseAccount(ctx context.Context, eraser identity.AccountEraser, accountID string) error {
	id, err := hex.DecodeString(accountID)
	if err != nil {
		return fmt.Errorf("account id %q is not hex: %w", accountID, err)
	}
	if err := eraser.Erase(ctx, id); err != nil {
		return fmt.Errorf("erase account %s: %w", accountID, err)
	}
	return nil
}
