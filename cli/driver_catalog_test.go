package kore

import (
	"encoding/json"
	"os"
	"reflect"
	"testing"
)

func TestGivenDriverCatalog_whenUsingFallback_thenAppToolsMatch(t *testing.T) {
	data, err := os.ReadFile("testdata/driver-tools.json")
	if err != nil {
		t.Fatal(err)
	}
	var catalog []bridgeTool
	if err := json.Unmarshal(data, &catalog); err != nil {
		t.Fatal(err)
	}
	// La CLI atiende kore_spec por separado y añade app al publicar el esquema.
	byName := make(map[string]bridgeTool)
	for _, tool := range catalog {
		if tool.Name != "kore_spec" {
			byName[tool.Name] = tool
		}
	}
	if len(byName) != len(appTools) {
		t.Fatalf("catálogo: %v", byName)
	}
	for _, fallback := range appTools {
		tool, ok := byName[fallback.name]
		if !ok || tool.Description != fallback.description {
			t.Fatalf("herramienta distinta: %s", fallback.name)
		}
		var schema map[string]any
		if err := json.Unmarshal(tool.InputSchema, &schema); err != nil {
			t.Fatal(err)
		}
		delete(schema, "$schema")
		if len(schema["required"].([]any)) == 0 {
			delete(schema, "required")
		}
		for name, raw := range schema["properties"].(map[string]any) {
			field := raw.(map[string]any)
			delete(field, "description")
			// Las rutas disponibles dependen de la app conectada.
			if tool.Name == "kore_navigate" && name == "type" {
				delete(field, "enum")
			}
		}
		encoded, err := json.Marshal(fallback.schema())
		if err != nil {
			t.Fatal(err)
		}
		var got map[string]any
		if err := json.Unmarshal(encoded, &got); err != nil {
			t.Fatal(err)
		}
		if !reflect.DeepEqual(schema, got) {
			t.Errorf("%s: driver=%v, CLI=%v", tool.Name, schema, got)
		}
	}
}
