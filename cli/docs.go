package kore

import (
	"bufio"
	"bytes"
	_ "embed"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"maps"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strings"
	"time"

	"github.com/santhosh-tekuri/jsonschema/v6"
)

const docsUsage = `Uso:
  kore docs [--spec <archivo>] [--out <directorio>] [--observed [<archivo>]] [--check]

  --spec       Kore spec v2. Por defecto, build/kore/kore-spec.json del módulo de la app.
  --out        Directorio de salida. Por defecto, docs/kore en la raíz del proyecto.
  --observed   Agrega navegaciones JSONL. Sin valor, usa build/kore/observed.jsonl de la app si existe.
  --check      Compara la salida con la generada desde el spec elegido, sin escribir.
               Si el spec ya existe, lo reutiliza. En CI, ejecuta ./gradlew koreSpec
               antes de kore docs --check para comparar con el spec actualizado.
`

//go:generate cp ../doc/kore-spec.schema.json kore-spec.schema.json
//go:embed kore-spec.schema.json
var specSchema []byte

type specDocument struct {
	Modules []specModule
}

type specModule struct {
	ID         string
	Graphs     []specGraph
	Screens    []specScreen
	ViewModels []specViewModel
	UseCases   []specUseCase
}

type specGraph struct {
	Name, Shell, Host, CompactHost, Transition string
	Guards                                     []string
}

type specRoute struct {
	Name, Type string
}

type specScreen struct {
	Route                                                     specRoute
	Graph, Kind, DeepLink, Description, ViewModel, Transition string
	Guards                                                    []string
	Shell                                                     json.RawMessage
	InputSchema                                               json.RawMessage
}

type specField struct {
	Name, Type, Description string
}

type specViewModel struct {
	Name, Description string
	UiState           struct{ Fields []specField }
	Intents           []specIntent
}

type specIntent struct {
	Name, Type, Description string
	InputSchema             json.RawMessage
	Action                  struct {
		Name, Description string
		NavigatesTo       []specRoute
		ReturnsResult     []string
	}
}

type specUseCase struct {
	Name, Result string
	Params       []specField
}

func readSpec(data []byte) (specDocument, error) {
	var document specDocument
	const name = "kore-spec.schema.json"
	compiler := jsonschema.NewCompiler()
	schema, err := jsonschema.UnmarshalJSON(bytes.NewReader(specSchema))
	if err != nil {
		return document, err
	}
	if err := compiler.AddResource(name, schema); err != nil {
		return document, err
	}
	compiled, err := compiler.Compile(name)
	if err != nil {
		return document, err
	}
	value, err := jsonschema.UnmarshalJSON(bytes.NewReader(data))
	if err != nil {
		return document, err
	}
	if err := compiled.Validate(value); err != nil {
		return document, err
	}
	err = json.Unmarshal(data, &document)
	return document, err
}

func runSpecGradle(root, task string) error {
	cmd := exec.Command(filepath.Join(root, "gradlew"), task)
	cmd.Dir = root
	output, err := cmd.CombinedOutput()
	if err != nil {
		return fmt.Errorf("./gradlew %s falló: %w\n%s\nSi la app no tiene target JVM, obtén el spec con kore mcp (fase siguiente) y pásalo con --spec", task, err, output)
	}
	return nil
}

func runDocs(o options, cwd string, generateSpec func(root, task string) error, r report) (report, error) {
	if err := o.validate(1, "spec", "out", "observed", "check"); err != nil {
		return r, err
	}
	for _, flag := range []string{"dry-run", "json", "force"} {
		if o.has(flag) {
			return r, fmt.Errorf("--%s no corresponde a kore docs", flag)
		}
	}
	root, _, projectErr := findProject(cwd)
	if projectErr != nil {
		if !o.has("spec") {
			return r, projectErr
		}
		root = cwd
	}
	build := filepath.Join(root, "build", "kore")
	task := ":koreSpec"
	for _, script := range []string{"build.gradle.kts", "build.gradle"} {
		if _, err := os.Stat(filepath.Join(root, app, script)); err == nil {
			build = filepath.Join(root, app, "build", "kore")
			task = ":apps:main:koreSpec"
			break
		}
	}
	specPath := filepath.Join(build, "kore-spec.json")
	if o.has("spec") {
		specPath = docsPath(cwd, o.flags["spec"])
	}
	data, err := os.ReadFile(specPath)
	if errors.Is(err, fs.ErrNotExist) && !o.has("spec") {
		if err := generateSpec(root, task); err != nil {
			return r, err
		}
		data, err = os.ReadFile(specPath)
	}
	if err != nil {
		return r, fmt.Errorf("no se pudo leer el spec %s: %w", specPath, err)
	}
	spec, err := readSpec(data)
	if err != nil {
		return r, fmt.Errorf("spec inválido (%s): %w", specPath, err)
	}
	var observed []observedEvent
	if o.has("observed") {
		path := docsPath(cwd, o.flags["observed"])
		optional := o.flags["observed"] == ""
		if optional {
			path = filepath.Join(build, "observed.jsonl")
		}
		observed, err = readObserved(path)
		if err != nil && !(optional && errors.Is(err, fs.ErrNotExist)) {
			return r, err
		}
	}
	out := filepath.Join(root, "docs", "kore")
	if o.has("out") {
		out = docsPath(cwd, o.flags["out"])
	}
	files, err := renderDocs(spec, observed)
	if err != nil {
		return r, err
	}
	if o.has("check") {
		return r, checkDocs(out, files)
	}
	out, err = resolveDocsOutput(out)
	if err != nil {
		return r, err
	}
	p := makePlan(out)
	for name, content := range files {
		p.add(name, content, 0644)
	}
	if err := p.prepare(true, &r); err != nil {
		return r, err
	}
	return r, p.write(&r)
}

func docsPath(cwd, path string) string {
	if filepath.IsAbs(path) {
		return filepath.Clean(path)
	}
	return filepath.Join(cwd, path)
}

// resolveDocsOutput resuelve los alias del sistema, como /var en macOS, antes de planificar escrituras.
func resolveDocsOutput(path string) (string, error) {
	resolved, err := filepath.EvalSymlinks(path)
	if err == nil {
		return resolved, nil
	}
	if !errors.Is(err, fs.ErrNotExist) || filepath.Dir(path) == path {
		return "", err
	}
	parent, err := resolveDocsOutput(filepath.Dir(path))
	if err != nil {
		return "", err
	}
	return filepath.Join(parent, filepath.Base(path)), nil
}

func checkDocs(out string, files map[string][]byte) error {
	var differences []string
	seen := make(map[string]bool)
	err := fs.WalkDir(os.DirFS(out), ".", func(path string, entry fs.DirEntry, err error) error {
		if path == "." && errors.Is(err, fs.ErrNotExist) {
			return nil
		}
		if err != nil {
			return err
		}
		expected, ok := files[path]
		if !ok {
			if !entry.IsDir() {
				differences = append(differences, "sobra "+path)
			}
			return nil
		}
		seen[path] = true
		if entry.Type().IsRegular() {
			actual, err := os.ReadFile(filepath.Join(out, path))
			if err != nil {
				return err
			}
			if bytes.Equal(expected, actual) {
				return nil
			}
		}
		differences = append(differences, "modificado "+path)
		return nil
	})
	if err != nil {
		return err
	}
	for _, path := range slices.Sorted(maps.Keys(files)) {
		if !seen[path] {
			differences = append(differences, "falta "+path)
		}
	}
	if len(differences) > 0 {
		slices.Sort(differences)
		return fmt.Errorf("la documentación en %s difiere:\n%s", out, strings.Join(differences, "\n"))
	}
	return nil
}

type observedRoute struct {
	Type      string
	Arguments map[string]json.RawMessage
}

type observedEvent struct {
	Host, Cause       string
	From, To          *observedRoute
	Moment            time.Time
	ViewModel, Action string
}

func readObserved(path string) ([]observedEvent, error) {
	file, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer file.Close()
	var events []observedEvent
	scanner := bufio.NewScanner(file)
	scanner.Buffer(make([]byte, 64*1024), 16*1024*1024)
	line := 0
	for scanner.Scan() {
		line++
		if len(bytes.TrimSpace(scanner.Bytes())) == 0 {
			continue
		}
		var event observedEvent
		if err := json.Unmarshal(scanner.Bytes(), &event); err != nil {
			return nil, fmt.Errorf("%s:%d: %w", path, line, err)
		}
		if event.Host == "" || event.Cause == "" || event.Moment.IsZero() ||
			event.To == nil || event.To.Type == "" || event.To.Arguments == nil ||
			(event.From != nil && (event.From.Type == "" || event.From.Arguments == nil)) {
			return nil, fmt.Errorf("%s:%d: evento de navegación incompleto", path, line)
		}
		events = append(events, event)
	}
	if err := scanner.Err(); err != nil {
		return nil, fmt.Errorf("%s:%d: %w", path, line+1, err)
	}
	return events, nil
}
