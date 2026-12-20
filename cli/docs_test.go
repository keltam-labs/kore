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

func TestKotlinSpecFixtures(t *testing.T) {
	files, err := filepath.Glob(filepath.Join("testdata", "kotlin-spec", "*.json"))
	if err != nil {
		t.Fatal(err)
	}
	if len(files) == 0 {
		t.Fatal("no Kotlin spec fixtures found")
	}
	for _, file := range files {
		t.Run(filepath.Base(file), func(t *testing.T) {
			data, err := os.ReadFile(file)
			if err != nil {
				t.Fatal(err)
			}
			if _, err := readSpec(data); err != nil {
				t.Fatal(err)
			}
		})
	}
}

func TestKotlinSpecVersions(t *testing.T) {
	for _, name := range []string{"valid", "invalid"} {
		data, err := os.ReadFile(filepath.Join("testdata", "kotlin-spec", "versions", name+".jsonl"))
		if err != nil {
			t.Fatal(err)
		}
		for _, document := range strings.Split(strings.TrimSpace(string(data)), "\n") {
			t.Run(name+"/"+document, func(t *testing.T) {
				_, err := readSpec([]byte(document))
				if (err == nil) != (name == "valid") {
					t.Fatalf("unexpected validation result for %s: %v", document, err)
				}
			})
		}
	}
}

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
					t.Errorf("%s differs from %s:\n%s", name, goldenPath, actual)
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
				t.Fatalf("duplicate ID: %s", entry.ID)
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
			intent.Name, intent.Type = "com.example.notes.NotesIntent.Reopen", "reopen_note"
			otherModel := *model
			otherModel.Name = "com.example.other.NotesViewModel"
			model.Intents = append(model.Intents, intent)
			module.ViewModels = append(module.ViewModels, otherModel)

			screen := module.Screens[0]
			screen.Route = specRoute{Name: "com.example.other.NotesRoute", Type: "other_notes"}
			screen.ViewModel = otherModel.Name
			module.Screens = append(module.Screens, screen)
		case ":features:notes:domain":
			useCase := module.UseCases[0]
			useCase.Name = "com.example.other.LoadNote"
			module.UseCases = append(module.UseCases, useCase)
		}
	}

	after := renderIDs()
	if len(after) != len(before)+4 {
		t.Fatalf("expected four new entries, had %d IDs and now have %d", len(before), len(after))
	}
	for id := range before {
		if !after[id] {
			t.Errorf("existing ID changed: %s", id)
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
			t.Fatalf("exit code %d, want %d: %s", got, code, stderr.String())
		}
		for _, message := range messages {
			if !strings.Contains(stderr.String(), message) {
				t.Errorf("missing %q in %s", message, stderr.String())
			}
		}
	}
	out := filepath.Join(root, "docs", "kore")
	check(append(args, "--check"), 1, "missing index.md", "missing llms.txt", "missing .kore-docs.json")
	if _, err := os.Stat(out); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("--check created the output directory: %v", err)
	}
	check(args, 0)
	check(append(args, "--check"), 0)
	writeDocsFixture(t, filepath.Join(out, "README.md"), []byte("manual page"))
	writeDocsFixture(t, filepath.Join(out, ".DS_Store"), nil)
	check(append(args, "--check"), 0)
	manifest := filepath.Join(out, docsManifestName)
	content, err := os.ReadFile(manifest)
	if err != nil {
		t.Fatal(err)
	}
	writeDocsFixture(t, manifest, append(content, '\n'))
	check(append(args, "--check"), 1, "modified .kore-docs.json")
	if err := os.Remove(filepath.Join(out, "llms.txt")); err != nil {
		t.Fatal(err)
	}
	writeDocsFixture(t, filepath.Join(out, "index.md"), []byte("manual edit"))
	check(append(args, "--check"), 1, "missing llms.txt", "modified index.md")
	if data, err := os.ReadFile(filepath.Join(out, "index.md")); err != nil || string(data) != "manual edit" {
		t.Fatalf("--check changed index.md: %q (%v)", data, err)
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
			t.Fatalf("spec v%d: accepted a numeric client", tc.version)
		}
		if tc.version == 2 {
			var root map[string]any
			if err := json.Unmarshal(spec.raw, &root); err != nil {
				t.Fatal(err)
			}
			module := root["modules"].([]any)[0].(map[string]any)
			api := module["apis"].([]any)[0].(map[string]any)
			if _, legacy := api["ktorfit"]; legacy || api["client"] != "notes" || root["schemaVersion"] != float64(4) {
				t.Fatalf("v2 normalization: %v", root)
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
		[]byte(`"name": "open", "description": "Opens the note details.",`), 1)
	if _, err := readSpec(invalidV4); err == nil {
		t.Fatal("v4 accepted action.description")
	}
	for _, version := range []int{2, 3} {
		legacy := bytes.Replace(invalidV4, []byte(`"schemaVersion": 4`), fmt.Appendf(nil, `"schemaVersion": %d`, version), 1)
		spec, err := readSpec(legacy)
		if err != nil {
			t.Fatalf("spec v%d: %v", version, err)
		}
		if !bytes.Contains(spec.raw, []byte(`"schemaVersion":4`)) || bytes.Contains(spec.raw, []byte("Opens the note details.")) {
			t.Fatalf("spec v%d: expected v4 without the action description", version)
		}
		files, err := renderDocs(spec, nil)
		if err != nil {
			t.Fatal(err)
		}
		for _, name := range []string{"feature-notes.md", "index.jsonl"} {
			content := string(files[name])
			if !strings.Contains(content, "Selects the specified note.") || strings.Contains(content, "Opens the note details.") {
				t.Errorf("%s should use only the Open intent description", name)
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
			!strings.Contains(stderr.String(), "invalid spec") {
			t.Fatalf("accepted %s: %s", invalid, stderr.String())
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
	writeDocsFixture(t, index, []byte("manual index"))
	args := []string{"docs", "--spec", "spec.json"}
	var stdout, stderr bytes.Buffer
	if Run(args, root, &stdout, &stderr) == 0 ||
		!strings.Contains(stderr.String(), "index.md") || !strings.Contains(stderr.String(), "--force") {
		t.Fatalf("missing collision error: %s", stderr.String())
	}
	entries, err := os.ReadDir(out)
	if err != nil || len(entries) != 1 || entries[0].Name() != "index.md" {
		t.Fatalf("collision changed output: %v (%v)", entries, err)
	}
	if data, err := os.ReadFile(index); err != nil || string(data) != "manual index" {
		t.Fatalf("collision changed index.md: %q (%v)", data, err)
	}

	stderr.Reset()
	if Run(append(args, "--force"), root, &stdout, &stderr) != 0 {
		t.Fatal(stderr.String())
	}
	if data, err := os.ReadFile(index); err != nil || string(data) == "manual index" {
		t.Fatalf("--force should replace index.md: %q (%v)", data, err)
	}
	manual := filepath.Join(out, "feature-manual.md")
	writeDocsFixture(t, manual, []byte("manual page"))
	writeDocsFixture(t, specPath, []byte(`{"schemaVersion":4,"modules":[]}`))
	stderr.Reset()
	if Run(append(args, "--check"), root, &stdout, &stderr) == 0 ||
		!strings.Contains(stderr.String(), "extra feature-notes.md") ||
		strings.Contains(stderr.String(), "extra feature-manual.md") {
		t.Fatalf("missing warning for removed feature: %s", stderr.String())
	}
	stderr.Reset()
	stdout.Reset()
	if Run(args, root, &stdout, &stderr) != 0 || !strings.Contains(stdout.String(), "Delete: feature-notes.md") {
		t.Fatalf("deletion was not reported: %s %s", stdout.String(), stderr.String())
	}
	if _, err := os.Stat(filepath.Join(out, "feature-notes.md")); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("removed page still present: %v", err)
	}
	if data, err := os.ReadFile(manual); err != nil || string(data) != "manual page" {
		t.Fatalf("manual page changed: %q (%v)", data, err)
	}
}

func TestDocsProjectSpec(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("mock wrapper requires sh")
	}
	root := tempProject(t)
	writeDocsFixture(t, filepath.Join(root, "kore.json"), []byte(`{"basePackage":"com.example.app","koreVersion":"0.1.0"}`))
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
	writeDocsFixture(t, filepath.Join(build, "kore-spec.json"), []byte("old spec"))
	writeDocsFixture(t, filepath.Join(root, "other output", "kore-spec.json"), spec)
	gradle := filepath.Join(root, "gradlew")
	if err := os.WriteFile(gradle, []byte(`#!/bin/sh
test "$1" = ":apps:main:koreSpec" || exit 1
printf 'call\n' >> calls
printf 'warning\nkore-spec: %s/other output/kore-spec.json\n' "$PWD"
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
		t.Fatalf("missing observed events: %s (%v)", index, err)
	}
	stderr.Reset()
	if Run(append(args, "--spec", "absent.json"), module, &stdout, &stderr) == 0 ||
		!strings.Contains(stderr.String(), "absent.json") {
		t.Fatalf("missing error for absent explicit spec: %s", stderr.String())
	}
	calls, err := os.ReadFile(filepath.Join(root, "calls"))
	if err != nil || string(calls) != "call\ncall\n" {
		t.Fatalf("Gradle must run whenever --spec is omitted: %q (%v)", calls, err)
	}

	if err := os.WriteFile(gradle, []byte("#!/bin/sh\necho 'simulated failure' >&2\nexit 3\n"), 0755); err != nil {
		t.Fatal(err)
	}
	stderr.Reset()
	if Run(args, module, &stdout, &stderr) == 0 ||
		!strings.Contains(stderr.String(), "./gradlew :apps:main:koreSpec failed") ||
		!strings.Contains(stderr.String(), "simulated failure") ||
		!strings.Contains(stderr.String(), "Pass the spec with --spec") || !strings.Contains(stderr.String(), "kore mcp") {
		t.Fatalf("missing Gradle error: %s", stderr.String())
	}
}

func TestDocsEmbeddedSchema(t *testing.T) {
	current, err := os.ReadFile("../doc/kore-spec.schema.json")
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(current, specSchema) {
		t.Fatal("embedded schema differs from the original, run go generate in cli/")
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
		name := "edited"
		if legacy {
			name = "without hash"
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
				put(t, out, page, "manual edit")
			}
			put(t, root, "spec.json", `{"schemaVersion":4,"modules":[]}`)
			before := snapshot(t, out, pathsIn(t, out))
			runDocsError(t, root, "could not delete "+page, args...)
			runDocsError(t, root, "--force", args...)
			if got := snapshot(t, out, pathsIn(t, out)); got != before {
				t.Fatal("output changed despite conflict")
			}
			runDocsOK(t, root, append(args, "--force")...)
			if _, err := os.Stat(filepath.Join(out, page)); !errors.Is(err, os.ErrNotExist) {
				t.Fatalf("removed page still present: %v", err)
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
		put(t, out, "feature-ajena.md", "manual page")
		runDocsError(t, root, "invalid manifest", args...)
		runDocsError(t, root, "--force or delete", args...)
		if got := string(read(t, out, docsManifestName)); got != invalid {
			t.Fatalf("invalid manifest changed: %s", got)
		}
		runDocsOK(t, root, append(args, "--force")...)
		runDocsOK(t, root, append(args, "--check")...)
		if got := string(read(t, out, "feature-ajena.md")); got != "manual page" {
			t.Fatalf("unrelated file changed: %s", got)
		}
	}
}

func TestDocsExplicitSpecReturnsProjectErrors(t *testing.T) {
	root := tempProject(t)
	put(t, root, "spec.json", `{"schemaVersion":4,"modules":[]}`)
	args := []string{"docs", "--spec", "spec.json"}
	runDocsOK(t, root, args...)
	put(t, root, "kore.json", "{")
	runDocsError(t, root, "invalid kore.json", args...)
	put(t, root, "kore.json", `{"basePackage":"invalid","koreVersion":"0.1.0"}`)
	runDocsError(t, root, "invalid package", args...)
	if err := os.Remove(filepath.Join(root, "kore.json")); err != nil {
		t.Fatal(err)
	}
	if err := os.Mkdir(filepath.Join(root, "kore.json"), 0755); err != nil {
		t.Fatal(err)
	}
	runDocsError(t, root, "could not read kore.json", args...)
}

func TestDocsObservedRequiresEqualsForPath(t *testing.T) {
	root := tempProject(t)
	runDocsError(t, root, "wrong number of arguments", "docs", "--observed", "observed.jsonl")
	runDocsError(t, root, "missing value for --observed", "docs", "--observed=")
}

func TestDocsMarkdownParagraphMarkers(t *testing.T) {
	for input, want := range map[string]string{
		" - list":    "&#45; list",
		"+ list":     "&#43; list",
		"> quote":    "&gt; quote",
		"===":        "&#61;==",
		"# heading":  "&#35; heading",
		"12. list":   "12&#46; list",
		"12) list":   "12&#41; list",
		"---":        "&#45;--",
		"text - end": "text - end",
	} {
		if got := mdParagraph(input); got != want {
			t.Errorf("mdParagraph(%q) = %q, want %q", input, got, want)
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
		t.Fatalf("%v: output %q, error %q, want %q", args, stdout.String(), stderr.String(), want)
	}
}
