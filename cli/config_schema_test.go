package kore

import (
	"bytes"
	"encoding/json"
	"os"
	"testing"

	"github.com/santhosh-tekuri/jsonschema/v6"
)

func TestGivenProjectConfig_whenValidated_thenSchemaAndCLIAgree(t *testing.T) {
	data, err := os.ReadFile("../doc/kore.schema.json")
	if err != nil {
		t.Fatal(err)
	}
	schema, err := jsonschema.UnmarshalJSON(bytes.NewReader(data))
	if err != nil {
		t.Fatal(err)
	}
	compiler := jsonschema.NewCompiler()
	if err := compiler.AddResource("kore.schema.json", schema); err != nil {
		t.Fatal(err)
	}
	compiled, err := compiler.Compile("kore.schema.json")
	if err != nil {
		t.Fatal(err)
	}
	for _, tc := range []struct {
		pkg, module, path string
		valid             bool
	}{
		{"com.example.app", "", "/", true},
		{"com.class_.app", "apps/main-ui", "/", true},
		{"com.class.app", "", "/", false},
		{"when.example", "app", "/", false},
		{"com.example.int", "app", "/", false},
		{"com.example", "../app", "/", false},
		{"com.example", "app/", "/", false},
		{"com.example", "app", "/notas/", true},
		{"com.example", "app", "/a\x00/", false},
		{"com.example", "app", "/a\\/", false},
	} {
		value := map[string]any{"basePackage": tc.pkg, "koreVersion": "0.1.0", "mcp": map[string]any{"module": tc.module}, "web": map[string]any{"basePath": tc.path}}
		raw, err := json.Marshal(value)
		if err != nil {
			t.Fatal(err)
		}
		var c config
		if err := json.Unmarshal(raw, &c); err != nil {
			t.Fatal(err)
		}
		schemaErr, cliErr := compiled.Validate(value), c.validate()
		if (schemaErr == nil) != tc.valid || (cliErr == nil) != tc.valid {
			t.Errorf("%s: esquema=%v, CLI=%v", raw, schemaErr, cliErr)
		}
	}
}
