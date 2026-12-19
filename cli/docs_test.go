package kore

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"runtime"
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
				args = append(args, "--observed="+observed)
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
	check(append(args, "--check"), 1, "falta index.md", "falta llms.txt", "falta .kore-docs.json")
	if _, err := os.Stat(out); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("--check creó el directorio de salida: %v", err)
	}
	check(args, 0)
	check(append(args, "--check"), 0)
	writeDocsFixture(t, filepath.Join(out, "README.md"), []byte("página manual"))
	writeDocsFixture(t, filepath.Join(out, ".DS_Store"), nil)
	check(append(args, "--check"), 0)
	manifest := filepath.Join(out, docsManifestName)
	content, err := os.ReadFile(manifest)
	if err != nil {
		t.Fatal(err)
	}
	writeDocsFixture(t, manifest, append(content, '\n'))
	check(append(args, "--check"), 1, "modificado .kore-docs.json")
	if err := os.Remove(filepath.Join(out, "llms.txt")); err != nil {
		t.Fatal(err)
	}
	writeDocsFixture(t, filepath.Join(out, "index.md"), []byte("edición manual"))
	check(append(args, "--check"), 1, "falta llms.txt", "modificado index.md")
	if data, err := os.ReadFile(filepath.Join(out, "index.md")); err != nil || string(data) != "edición manual" {
		t.Fatalf("--check alteró index.md: %q (%v)", data, err)
	}
}

func TestGivenSupportedVersions_whenReadingSpec_thenValidatesApiClients(t *testing.T) {
	for _, tc := range []struct {
		version int
		field   string
	}{{2, "ktorfit"}, {3, "client"}, {4, "client"}} {
		data := fmt.Appendf(nil, `{"schemaVersion":%d,"modules":[{
			"id":":feature:notes","screens":[],"shells":[],"graphs":[],"viewModels":[],
			"useCases":[],"repositories":[],"dataSources":[],"substates":[],
			"apis":[{"name":"notes.NotesRemoteDS","%s":"notes","endpoints":[]}]
		}]}`, tc.version, tc.field)
		spec, err := readSpec(data)
		if err != nil {
			t.Fatalf("spec v%d: %v", tc.version, err)
		}
		invalid := bytes.Replace(data, []byte(`"notes"`), []byte("42"), 1)
		if _, err := readSpec(invalid); err == nil {
			t.Fatalf("spec v%d: aceptó un cliente numérico", tc.version)
		}
		if tc.version == 2 {
			var root map[string]any
			if err := json.Unmarshal(spec.raw, &root); err != nil {
				t.Fatal(err)
			}
			module := root["modules"].([]any)[0].(map[string]any)
			api := module["apis"].([]any)[0].(map[string]any)
			if _, legacy := api["ktorfit"]; legacy || api["client"] != "notes" || root["schemaVersion"] != float64(4) {
				t.Fatalf("normalización v2: %v", root)
			}
		}
	}
}

func TestDocsMigratesLegacyActionDescription(t *testing.T) {
	data, err := os.ReadFile("testdata/docs/spec.json")
	if err != nil {
		t.Fatal(err)
	}
	invalidV4 := bytes.Replace(data, []byte(`"name": "open",`),
		[]byte(`"name": "open", "description": "Abre el detalle de la nota.",`), 1)
	if _, err := readSpec(invalidV4); err == nil {
		t.Fatal("v4 aceptó action.description")
	}
	for _, version := range []int{2, 3} {
		legacy := bytes.Replace(invalidV4, []byte(`"schemaVersion": 4`), fmt.Appendf(nil, `"schemaVersion": %d`, version), 1)
		spec, err := readSpec(legacy)
		if err != nil {
			t.Fatalf("spec v%d: %v", version, err)
		}
		if !bytes.Contains(spec.raw, []byte(`"schemaVersion":4`)) || bytes.Contains(spec.raw, []byte("Abre el detalle de la nota.")) {
			t.Fatalf("spec v%d: se esperaba v4 sin la descripción de la acción", version)
		}
		files, err := renderDocs(spec, nil)
		if err != nil {
			t.Fatal(err)
		}
		for _, name := range []string{"feature-notes.md", "index.jsonl"} {
			content := string(files[name])
			if !strings.Contains(content, "Selecciona la nota indicada.") || strings.Contains(content, "Abre el detalle de la nota.") {
				t.Errorf("%s debe usar solo la descripción del intent Open", name)
			}
		}
	}
}

func TestDocsInvalidSpec(t *testing.T) {
	for _, invalid := range []string{
		`{"schemaVersion":1,"modules":[]}`,
		`{"schemaVersion":5,"modules":[]}`,
		`{"schemaVersion":2,"modules":[{"id":":app"}]}`,
		`{"schemaVersion":4,"modules":[], "extra":true}`,
		`{"schemaVersion":4,"modules":[]} null`,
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

func TestDocsOwnership(t *testing.T) {
	root := tempProject(t)
	spec, err := os.ReadFile("testdata/docs/spec.json")
	if err != nil {
		t.Fatal(err)
	}
	specPath := filepath.Join(root, "spec.json")
	writeDocsFixture(t, specPath, spec)
	out := filepath.Join(root, "docs", "kore")
	index := filepath.Join(out, "index.md")
	writeDocsFixture(t, index, []byte("índice manual"))
	args := []string{"docs", "--spec", "spec.json"}
	var stdout, stderr bytes.Buffer
	if Run(args, root, &stdout, &stderr) == 0 ||
		!strings.Contains(stderr.String(), "index.md") || !strings.Contains(stderr.String(), "--force") {
		t.Fatalf("faltó el error de colisión: %s", stderr.String())
	}
	entries, err := os.ReadDir(out)
	if err != nil || len(entries) != 1 || entries[0].Name() != "index.md" {
		t.Fatalf("la colisión alteró la salida: %v (%v)", entries, err)
	}
	if data, err := os.ReadFile(index); err != nil || string(data) != "índice manual" {
		t.Fatalf("la colisión alteró index.md: %q (%v)", data, err)
	}

	stderr.Reset()
	if Run(append(args, "--force"), root, &stdout, &stderr) != 0 {
		t.Fatal(stderr.String())
	}
	if data, err := os.ReadFile(index); err != nil || string(data) == "índice manual" {
		t.Fatalf("--force debe reemplazar index.md: %q (%v)", data, err)
	}
	manual := filepath.Join(out, "feature-manual.md")
	writeDocsFixture(t, manual, []byte("página manual"))
	writeDocsFixture(t, specPath, []byte(`{"schemaVersion":4,"modules":[]}`))
	stderr.Reset()
	if Run(append(args, "--check"), root, &stdout, &stderr) == 0 ||
		!strings.Contains(stderr.String(), "sobra feature-notes.md") ||
		strings.Contains(stderr.String(), "sobra feature-manual.md") {
		t.Fatalf("faltó el aviso de feature retirada: %s", stderr.String())
	}
	stderr.Reset()
	stdout.Reset()
	if Run(args, root, &stdout, &stderr) != 0 || !strings.Contains(stdout.String(), "Eliminar: feature-notes.md") {
		t.Fatalf("faltó informar la eliminación: %s %s", stdout.String(), stderr.String())
	}
	if _, err := os.Stat(filepath.Join(out, "feature-notes.md")); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("la página retirada sigue presente: %v", err)
	}
	if data, err := os.ReadFile(manual); err != nil || string(data) != "página manual" {
		t.Fatalf("se alteró la página manual: %q (%v)", data, err)
	}
}

func TestDocsProjectSpec(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("el wrapper simulado requiere sh")
	}
	root := tempProject(t)
	writeDocsFixture(t, filepath.Join(root, "kore.json"), []byte(`{"basePackage":"com.ejemplo.app","koreVersion":"0.1.0"}`))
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
	writeDocsFixture(t, filepath.Join(build, "kore-spec.json"), []byte("spec viejo"))
	writeDocsFixture(t, filepath.Join(root, "otra salida", "kore-spec.json"), spec)
	gradle := filepath.Join(root, "gradlew")
	if err := os.WriteFile(gradle, []byte(`#!/bin/sh
test "$1" = ":apps:main:koreSpec" || exit 1
printf 'llamada\n' >> llamadas
printf 'aviso\nkore-spec: %s/otra salida/kore-spec.json\n' "$PWD"
`), 0755); err != nil {
		t.Fatal(err)
	}
	var stdout, stderr bytes.Buffer
	args := []string{"--observed", "docs"}
	if Run(args, module, &stdout, &stderr) != 0 ||
		Run(append(args, "--check"), module, &stdout, &stderr) != 0 {
		t.Fatal(stderr.String())
	}
	index, err := os.ReadFile(filepath.Join(root, "docs", "kore", "index.md"))
	if err != nil || !bytes.Contains(index, []byte("GuardRedirect")) {
		t.Fatalf("faltan los eventos observados: %s (%v)", index, err)
	}
	stderr.Reset()
	if Run(append(args, "--spec", "ausente.json"), module, &stdout, &stderr) == 0 ||
		!strings.Contains(stderr.String(), "ausente.json") {
		t.Fatalf("faltó el error por el spec explícito ausente: %s", stderr.String())
	}
	calls, err := os.ReadFile(filepath.Join(root, "llamadas"))
	if err != nil || string(calls) != "llamada\nllamada\n" {
		t.Fatalf("Gradle debe ejecutarse cada vez que se omite --spec: %q (%v)", calls, err)
	}

	if err := os.WriteFile(gradle, []byte("#!/bin/sh\necho 'fallo simulado' >&2\nexit 3\n"), 0755); err != nil {
		t.Fatal(err)
	}
	stderr.Reset()
	if Run(args, module, &stdout, &stderr) == 0 ||
		!strings.Contains(stderr.String(), "./gradlew :apps:main:koreSpec falló") ||
		!strings.Contains(stderr.String(), "fallo simulado") ||
		!strings.Contains(stderr.String(), "Pasa el spec con --spec") || !strings.Contains(stderr.String(), "kore mcp") {
		t.Fatalf("faltó el error de Gradle: %s", stderr.String())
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

func TestDocsProtectsRetiredPages(t *testing.T) {
	for _, legacy := range []bool{false, true} {
		name := "editada"
		if legacy {
			name = "sin hash"
		}
		t.Run(name, func(t *testing.T) {
			root := tempProject(t)
			spec, err := os.ReadFile("testdata/docs/spec.json")
			if err != nil {
				t.Fatal(err)
			}
			put(t, root, "spec.json", string(spec))
			args := []string{"docs", "--spec", "spec.json"}
			runDocsOK(t, root, args...)
			out := filepath.Join(root, "docs", "kore")
			page := "feature-notes.md"
			if legacy {
				page = "feature-access.md"
				manifest, _, err := readDocsManifest(out)
				if err != nil {
					t.Fatal(err)
				}
				manifest.Version, manifest.Hashes = 1, nil
				data, err := json.Marshal(manifest)
				if err != nil {
					t.Fatal(err)
				}
				put(t, out, docsManifestName, string(data))
			} else {
				put(t, out, page, "edición manual")
			}
			put(t, root, "spec.json", `{"schemaVersion":4,"modules":[]}`)
			before := snapshot(t, out, pathsIn(t, out))
			runDocsError(t, root, "no se pudo eliminar "+page, args...)
			runDocsError(t, root, "--force", args...)
			if got := snapshot(t, out, pathsIn(t, out)); got != before {
				t.Fatal("se modificó la salida pese al conflicto")
			}
			runDocsOK(t, root, append(args, "--force")...)
			if _, err := os.Stat(filepath.Join(out, page)); !errors.Is(err, os.ErrNotExist) {
				t.Fatalf("la página retirada sigue presente: %v", err)
			}
			runDocsOK(t, root, append(args, "--check")...)
		})
	}
}

func TestDocsInvalidManifestRecovery(t *testing.T) {
	for _, invalid := range []string{
		"{",
		`{"version":1,"files":["../README.md"]}`,
		`{"version":2,"files":["feature-ajena.md"],"sha256":{}}`,
	} {
		root := tempProject(t)
		put(t, root, "spec.json", `{"schemaVersion":4,"modules":[]}`)
		args := []string{"docs", "--spec", "spec.json"}
		runDocsOK(t, root, args...)
		out := filepath.Join(root, "docs", "kore")
		put(t, out, docsManifestName, invalid)
		put(t, out, "feature-ajena.md", "página manual")
		runDocsError(t, root, "manifiesto inválido", args...)
		runDocsError(t, root, "--force o borra", args...)
		if got := string(read(t, out, docsManifestName)); got != invalid {
			t.Fatalf("se alteró el manifiesto inválido: %s", got)
		}
		runDocsOK(t, root, append(args, "--force")...)
		runDocsOK(t, root, append(args, "--check")...)
		if got := string(read(t, out, "feature-ajena.md")); got != "página manual" {
			t.Fatalf("se alteró un archivo ajeno: %s", got)
		}
	}
}

func TestDocsExplicitSpecReturnsProjectErrors(t *testing.T) {
	root := tempProject(t)
	put(t, root, "spec.json", `{"schemaVersion":4,"modules":[]}`)
	args := []string{"docs", "--spec", "spec.json"}
	runDocsOK(t, root, args...)
	put(t, root, "kore.json", "{")
	runDocsError(t, root, "kore.json inválido", args...)
	put(t, root, "kore.json", `{"basePackage":"inválido","koreVersion":"0.1.0"}`)
	runDocsError(t, root, "paquete inválido", args...)
	if err := os.Remove(filepath.Join(root, "kore.json")); err != nil {
		t.Fatal(err)
	}
	if err := os.Mkdir(filepath.Join(root, "kore.json"), 0755); err != nil {
		t.Fatal(err)
	}
	runDocsError(t, root, "no se pudo leer kore.json", args...)
}

func TestDocsObservedRequiresEqualsForPath(t *testing.T) {
	root := tempProject(t)
	runDocsError(t, root, "cantidad de argumentos incorrecta", "docs", "--observed", "observed.jsonl")
	runDocsError(t, root, "falta el valor de --observed", "docs", "--observed=")
}

func TestDocsMarkdownParagraphMarkers(t *testing.T) {
	for input, want := range map[string]string{
		" - lista":    "&#45; lista",
		"+ lista":     "&#43; lista",
		"> cita":      "&gt; cita",
		"===":         "&#61;==",
		"# título":    "&#35; título",
		"12. lista":   "12&#46; lista",
		"12) lista":   "12&#41; lista",
		"---":         "&#45;--",
		"texto - fin": "texto - fin",
	} {
		if got := mdParagraph(input); got != want {
			t.Errorf("mdParagraph(%q) = %q, se esperaba %q", input, got, want)
		}
	}
}

func runDocsOK(t *testing.T, root string, args ...string) {
	t.Helper()
	var stdout, stderr bytes.Buffer
	if Run(args, root, &stdout, &stderr) != 0 {
		t.Fatalf("%v: %s", args, stderr.String())
	}
}

func runDocsError(t *testing.T, root, want string, args ...string) {
	t.Helper()
	var stdout, stderr bytes.Buffer
	if Run(args, root, &stdout, &stderr) == 0 || stdout.Len() != 0 || !strings.Contains(stderr.String(), want) {
		t.Fatalf("%v: salida %q, error %q, se esperaba %q", args, stdout.String(), stderr.String(), want)
	}
}
