package kore

import (
	"encoding/json"
	"go/ast"
	"go/parser"
	"go/token"
	"os"
	"path/filepath"
	"reflect"
	"slices"
	"strconv"
	"strings"
	"testing"
)

// Solo el contenido de las anotaciones es traducible. La propiedad "description"
// del spec es un objeto de esquema y su nombre también forma parte del contrato.
func maskDescriptions(value any) {
	switch v := value.(type) {
	case map[string]any:
		for key, child := range v {
			if _, ok := child.(string); ok && (key == "description" || key == "title") {
				v[key] = ""
			} else {
				maskDescriptions(child)
			}
		}
	case []any:
		for _, child := range v {
			maskDescriptions(child)
		}
	}
}

// Referencias independientes de go generate y de la actualización de textos del driver.
func TestSerializedContracts(t *testing.T) {
	for _, path := range []string{"kore-spec.schema.json", "testdata/driver-tools.json"} {
		t.Run(path, func(t *testing.T) {
			read := func(name string) any {
				t.Helper()
				data, err := os.ReadFile(name)
				if err != nil {
					t.Fatal(err)
				}
				var value any
				if err := json.Unmarshal(data, &value); err != nil {
					t.Fatal(err)
				}
				return value
			}
			got := read(path)
			maskDescriptions(got)
			want := read(filepath.Join("testdata", "contracts", filepath.Base(path)))
			if !reflect.DeepEqual(got, want) {
				t.Fatalf("cambió el contrato serializado de %s. Revisa las claves, tipos, required, enums y discriminadores", path)
			}
		})
	}
}

// Inspecciona los constructores del puente, incluidos los rechazos anteriores
// a la conexión. No se cuentan los códigos que llegan de la app y se reenvían.
func TestBridgeErrorCodes(t *testing.T) {
	want := []string{"forbidden", "invalid_arguments", "invalid_hello", "invalid_spec", "unauthorized", "unsupported_protocol", "wrong_project"}
	files, err := filepath.Glob("*.go")
	if err != nil {
		t.Fatal(err)
	}
	var got []string
	for _, path := range files {
		if strings.HasSuffix(path, "_test.go") {
			continue
		}
		file, err := parser.ParseFile(token.NewFileSet(), path, nil, 0)
		if err != nil {
			t.Fatal(err)
		}
		ast.Inspect(file, func(n ast.Node) bool {
			lit, ok := n.(*ast.CompositeLit)
			if !ok || len(lit.Elts) == 0 {
				return true
			}
			if name, ok := lit.Type.(*ast.Ident); !ok || name.Name != "bridgeError" {
				return true
			}
			for i, field := range lit.Elts {
				if pair, ok := field.(*ast.KeyValueExpr); ok {
					if pair.Key.(*ast.Ident).Name != "Code" {
						continue
					}
					field = pair.Value
				} else if i != 0 {
					continue
				}
				value, ok := field.(*ast.BasicLit)
				if !ok || value.Kind != token.STRING {
					t.Fatalf("%s: código del puente sin literal verificable", path)
				}
				code, err := strconv.Unquote(value.Value)
				if err != nil {
					t.Fatal(err)
				}
				got = append(got, code)
			}
			return true
		})
	}
	slices.Sort(got)
	if !slices.Equal(slices.Compact(got), want) {
		t.Fatalf("códigos del puente: %v, esperados: %v", got, want)
	}
}
