package main

import (
	"bytes"
	"os"
	"path/filepath"
	"testing"
)

func TestKotlinTypesAreFresh(t *testing.T) {
	protocolDir := filepath.Join("..", "..")
	generated := map[string]func(string) ([]byte, error){
		outputPath:          generate,
		tileRulesOutputPath: generateTileRules,
	}
	for path, build := range generated {
		want, err := build(protocolDir)
		if err != nil {
			t.Fatal(err)
		}
		got, err := os.ReadFile(filepath.Join(protocolDir, path))
		if err != nil {
			t.Fatal(err)
		}
		if !bytes.Equal(got, want) {
			t.Fatalf("%s is stale, run go generate ./protocol/go", path)
		}
	}
}
