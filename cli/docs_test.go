package kore

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestDocsGolden(t *testing.T) {
	root := tempProject(t)
	spec := filepath.Join("testdata", "docs", "spec.json")
	observed := filepath.Join("testdata", "docs", "observed.jsonl")
	cwd, err := os.Getwd()
	if err != nil {
		t.Fatal(err)
	}
	for _, variant := range []string{"declared", "observed"} {
		t.Run(variant, func(t *testing.T) {
			out := filepath.Join(root, variant)
			args := []string{"docs", "--spec", spec, "--out", out}
			if variant == "observed" {
				args = append(args, "--observed", observed)
			}
			var stdout, stderr bytes.Buffer
			if code := Run(args, cwd, &stdout, &stderr); code != 0 {
				t.Fatal(stderr.String())
			}
			names := []string{"index.md", "feature-access.md", "feature-apps.main.md", "feature-notes.md", "llms.txt", "index.jsonl"}
			if variant == "observed" {
				names = []string{"index.md"}
			}
			for _, name := range names {
				actual, err := os.ReadFile(filepath.Join(out, name))
				if err != nil {
					t.Fatal(err)
				}
				goldenPath := filepath.Join("testdata", "docs", variant+"-"+name+".golden")
				if *update {
					if err := os.WriteFile(goldenPath, actual, 0644); err != nil {
						t.Fatal(err)
					}
				}
				expected, err := os.ReadFile(goldenPath)
				if err != nil {
					t.Fatal(err)
				}
				if !bytes.Equal(actual, expected) {
					t.Errorf("%s difiere de %s:\n%s", name, goldenPath, actual)
				}
			}
		})
	}
}

func TestDocsIDsStayStableWhenAddingDeclarations(t *testing.T) {
	data, err := os.ReadFile("testdata/docs/spec.json")
	if err != nil {
		t.Fatal(err)
	}
	spec, err := readSpec(data)
	if err != nil {
		t.Fatal(err)
	}
	renderIDs := func() map[string]bool {
		t.Helper()
		files, err := renderDocs(spec, nil)
		if err != nil {
			t.Fatal(err)
		}
		ids := make(map[string]bool)
		decoder := json.NewDecoder(bytes.NewReader(files["index.jsonl"]))
		for decoder.More() {
			var entry docsEntry
			if err := decoder.Decode(&entry); err != nil {
				t.Fatal(err)
			}
			if ids[entry.ID] {
				t.Fatalf("ID duplicado: %s", entry.ID)
			}
			ids[entry.ID] = true
		}
		return ids
	}
	before := renderIDs()

	for i := range spec.Modules {
		module := &spec.Modules[i]
		switch module.ID {
		case ":features:notes:ui":
			model := &module.ViewModels[0]
			intent := model.Intents[0]
			intent.Name, intent.Type = "com.ejemplo.notes.NotesIntent.Reopen", "reopen_note"
			otherModel := *model
			otherModel.Name = "com.ejemplo.other.NotesViewModel"
			model.Intents = append(model.Intents, intent)
			module.ViewModels = append(module.ViewModels, otherModel)

			screen := module.Screens[0]
			screen.Route = specRoute{Name: "com.ejemplo.other.NotesRoute", Type: "other_notes"}
			screen.ViewModel = otherModel.Name
			module.Screens = append(module.Screens, screen)
		case ":features:notes:domain":
			useCase := module.UseCases[0]
			useCase.Name = "com.ejemplo.other.LoadNote"
			module.UseCases = append(module.UseCases, useCase)
		}
	}

	after := renderIDs()
	if len(after) != len(before)+4 {
		t.Fatalf("se esperaban cuatro entradas nuevas, había %d IDs y ahora hay %d", len(before), len(after))
	}
	for id := range before {
		if !after[id] {
			t.Errorf("cambió el ID existente %s", id)
		}
	}
}

func TestDocsCheck(t *testing.T) {
	root := tempProject(t)
	spec, err := filepath.Abs("testdata/docs/spec.json")
	if err != nil {
		t.Fatal(err)
	}
	args := []string{"docs", "--spec", spec}
	var stdout, stderr bytes.Buffer
	check := func(args []string, code int, messages ...string) {
		t.Helper()
		stdout.Reset()
		stderr.Reset()
		if got := Run(args, root, &stdout, &stderr); got != code {
			t.Fatalf("código %d, se esperaba %d: %s", got, code, stderr.String())
		}
		for _, message := range messages {
			if !strings.Contains(stderr.String(), message) {
				t.Errorf("falta %q en %s", message, stderr.String())
			}
		}
	}
	out := filepath.Join(root, "docs", "kore")
	check(append(args, "--check"), 1, "falta index.md", "falta llms.txt")
	if _, err := os.Stat(out); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("--check creó el directorio de salida: %v", err)
	}
	check(args, 0)
	check(append(args, "--check"), 0)
	if err := os.Remove(filepath.Join(out, "llms.txt")); err != nil {
		t.Fatal(err)
	}
	writeDocsFixture(t, filepath.Join(out, "index.md"), []byte("edición manual"))
	writeDocsFixture(t, filepath.Join(out, "anterior.md"), []byte("sobrante"))
	check(append(args, "--check"), 1, "falta llms.txt", "modificado index.md", "sobra anterior.md")
	if data, err := os.ReadFile(filepath.Join(out, "index.md")); err != nil || string(data) != "edición manual" {
		t.Fatalf("--check alteró index.md: %q (%v)", data, err)
	}
}

func TestDocsInvalidSpec(t *testing.T) {
	for _, invalid := range []string{
		`{"schemaVersion":1,"modules":[]}`,
		`{"schemaVersion":2,"modules":[{"id":":app"}]}`,
		`{"schemaVersion":2,"modules":[], "extra":true}`,
		`{"schemaVersion":2,"modules":[]} null`,
	} {
		root := tempProject(t)
		writeDocsFixture(t, filepath.Join(root, "spec.json"), []byte(invalid))
		var stdout, stderr bytes.Buffer
		if Run([]string{"docs", "--spec", "spec.json"}, root, &stdout, &stderr) == 0 ||
			!strings.Contains(stderr.String(), "spec inválido") {
			t.Fatalf("se aceptó %s: %s", invalid, stderr.String())
		}
	}
}

func TestDocsProjectSpec(t *testing.T) {
	root := tempProject(t)
	writeDocsFixture(t, filepath.Join(root, "kore.json"), []byte(`{"basePackage":"com.ejemplo.app","koreVersion":"0.7.0"}`))
	module := filepath.Join(root, app)
	writeDocsFixture(t, filepath.Join(module, "build.gradle.kts"), nil)
	build := filepath.Join(module, "build", "kore")
	event, err := os.ReadFile("testdata/docs/observed.jsonl")
	if err != nil {
		t.Fatal(err)
	}
	writeDocsFixture(t, filepath.Join(build, "observed.jsonl"), event)
	spec, err := os.ReadFile("testdata/docs/spec.json")
	if err != nil {
		t.Fatal(err)
	}
	calls := 0
	generate := func(dir, task string) error {
		calls++
		if dir != root || task != ":apps:main:koreSpec" {
			return fmt.Errorf("Gradle recibió %q, %q", dir, task)
		}
		writeDocsFixture(t, filepath.Join(build, "kore-spec.json"), spec)
		return nil
	}
	o, err := parse([]string{"docs", "--observed"})
	if err != nil {
		t.Fatal(err)
	}
	for range 2 {
		if _, err := runDocs(o, module, generate, report{}); err != nil {
			t.Fatal(err)
		}
	}
	if calls != 1 {
		t.Fatalf("se esperaba una llamada al ejecutor, hubo %d", calls)
	}
	index, err := os.ReadFile(filepath.Join(root, "docs", "kore", "index.md"))
	if err != nil || !bytes.Contains(index, []byte("GuardRedirect")) {
		t.Fatalf("faltan los eventos observados: %s (%v)", index, err)
	}
	o.flags["spec"] = "ausente.json"
	if _, err := runDocs(o, module, generate, report{}); !errors.Is(err, os.ErrNotExist) || calls != 1 {
		t.Fatalf("un --spec explícito ausente debe fallar sin ejecutar Gradle: %v (%d llamadas)", err, calls)
	}
}

func TestDocsEmbeddedSchema(t *testing.T) {
	current, err := os.ReadFile("../doc/kore-spec.schema.json")
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(current, specSchema) {
		t.Fatal("el esquema integrado difiere del original, ejecuta go generate en cli/")
	}
}

func writeDocsFixture(t *testing.T, path string, data []byte) {
	t.Helper()
	if err := os.MkdirAll(filepath.Dir(path), 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, data, 0644); err != nil {
		t.Fatal(err)
	}
}
