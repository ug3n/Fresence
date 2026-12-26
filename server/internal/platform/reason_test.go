package platform

import (
	"go/ast"
	"go/parser"
	"go/token"
	"io/fs"
	"path/filepath"
	"strconv"
	"strings"
	"testing"

	"connectrpc.com/connect/v2"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
)

func TestAReasonOutsideTheContractAddsNoDetail(t *testing.T) {
	t.Parallel()
	for _, reason := range []errorsv1.ErrorReason{errorsv1.ErrorReason_ERROR_REASON_UNSPECIFIED, 9999} {
		err := ErrorWithReason(connect.CodeInternal, "refused", reason, nil)
		if WireReason(reason) != "" || len(err.Details()) != 0 {
			t.Errorf("reason %d: wire %q, %d details", reason, WireReason(reason), len(err.Details()))
		}
	}
}

func TestAReasonOfTheContractIsItsNameInLowerCase(t *testing.T) {
	t.Parallel()
	err := ErrorWithReason(connect.CodeResourceExhausted, "refused", errorsv1.ErrorReason_ERROR_REASON_ROOM_LOG_QUOTA, nil)
	if got := errorReason(err); got != "room_log_quota" {
		t.Fatalf("reason %q", got)
	}
}

// A refusal reaches a client through three string sinks: an ErrorInfo, a tus error code and an http.Error body.
func TestTheServerWritesNoReasonAsAStringLiteral(t *testing.T) {
	t.Parallel()
	files := token.NewFileSet()
	err := filepath.WalkDir("../..", func(path string, d fs.DirEntry, err error) error {
		if err != nil || d.IsDir() || !strings.HasSuffix(path, ".go") || strings.HasSuffix(path, "_test.go") {
			return err
		}
		file, err := parser.ParseFile(files, path, nil, 0)
		if err != nil {
			return err
		}
		ast.Inspect(file, func(n ast.Node) bool {
			if n != nil {
				if problem := stringReason(n, filepath.Base(path)); problem != "" {
					t.Errorf("%s: %s", files.Position(n.Pos()), problem)
				}
			}
			return true
		})
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
}

func stringReason(n ast.Node, file string) string {
	switch n := n.(type) {
	case *ast.CallExpr:
		switch calledName(n.Fun) {
		case "tus.NewError":
			if !isWireReason(n.Args[0]) {
				return "a tus error code is WireReason(...)"
			}
		case "http.Error":
			if !isProse(n.Args[1]) && !isWireReason(n.Args[1]) {
				return "an http.Error body is prose or WireReason(...)"
			}
		}
	case *ast.CompositeLit:
		if calledName(n.Type) == "errdetails.ErrorInfo" && file != "reason.go" {
			return "build a refusal with ErrorWithReason"
		}
	}
	return ""
}

func calledName(e ast.Expr) string {
	switch e := e.(type) {
	case *ast.Ident:
		return e.Name
	case *ast.SelectorExpr:
		return calledName(e.X) + "." + e.Sel.Name
	}
	return ""
}

func isWireReason(e ast.Expr) bool {
	call, ok := e.(*ast.CallExpr)
	return ok && strings.TrimPrefix(calledName(call.Fun), "platform.") == "WireReason"
}

// isProse is false for a single word literal and for a named constant, which may hide one.
func isProse(e ast.Expr) bool {
	switch e := e.(type) {
	case *ast.BasicLit:
		s, err := strconv.Unquote(e.Value)
		return err == nil && (strings.Contains(s, " ") || s == "forbidden")
	case *ast.Ident:
		return false
	}
	return true
}
