package kore

import (
	"encoding/json"
	"os"
	"reflect"
	"testing"
)

func driverCatalog(t *testing.T, path string) map[string]bridgeTool {
	t.Helper()
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	var catalog []bridgeTool
	if err := json.Unmarshal(data, &catalog); err != nil {
		t.Fatal(err)
	}
	// The CLI handles kore_spec separately and adds app when publishing the schema.
	byName := make(map[string]bridgeTool)
	for _, tool := range catalog {
		if tool.Name != "kore_spec" {
			byName[tool.Name] = tool
		}
	}
	return byName
}

func TestDriverFallbackDescriptions(t *testing.T) {
	byName := driverCatalog(t, "testdata/driver-tools.json")
	for _, fallback := range appTools {
		if byName[fallback.name].Description != fallback.description {
			t.Errorf("description mismatch: %s", fallback.name)
		}
	}
}

func TestGivenDriverCatalog_whenUsingFallback_thenAppToolsMatch(t *testing.T) {
	byName := driverCatalog(t, "testdata/driver-tools.json")
	if len(byName) != len(appTools) {
		t.Fatalf("catalog: %v", byName)
	}
	for _, fallback := range appTools {
		tool, ok := byName[fallback.name]
		if !ok {
			t.Fatalf("tool mismatch: %s", fallback.name)
		}
		delete(byName, fallback.name)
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
			if tool.Name != "kore_navigate" || name != "json" {
				delete(field, "description")
			}
			// Available routes depend on the connected app.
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
