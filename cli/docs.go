package kore

import (
	"bufio"
	"bytes"
	"context"
	"crypto/sha256"
	_ "embed"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"maps"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"time"

	"github.com/santhosh-tekuri/jsonschema/v6"
)

const docsUsage = `Usage:
  kore docs [--spec <file>] [--out <directory>] [--observed[=<file>]] [--check] [--force]

  --spec       Kore spec v4 (also reads v2 and v3). If omitted, run the koreSpec Gradle task and read the reported path.
  --out        Output directory. Defaults to docs/kore under the project root.
  --observed   Include navigation events from JSONL. Use --observed=<file> to specify the path.
               Without a value, read the app's build/kore/observed.jsonl if present.
  --check      Compare generated files and .kore-docs.json without writing changes.
  --force      Allow overwriting unrelated files, removing edited pages and rebuilding an invalid manifest.
`

//go:generate cp ../doc/kore-spec.schema.json kore-spec.schema.json
//go:embed kore-spec.schema.json
var specSchema []byte

type specDocument struct {
	raw     json.RawMessage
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
		Name          string
		NavigatesTo   []specRoute
		ReturnsResult []string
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
	if root, ok := value.(map[string]any); ok && upgradeLegacySpec(root) {
		data, err = json.Marshal(root)
		if err != nil {
			return document, err
		}
	}
	if err := compiled.Validate(value); err != nil {
		return document, err
	}
	err = json.Unmarshal(data, &document)
	document.raw = data
	return document, err
}

func upgradeLegacySpec(document map[string]any) bool {
	switch document["schemaVersion"] {
	case json.Number("2"):
		upgradeV2Clients(document)
		fallthrough
	case json.Number("3"):
		removeActionDescriptions(document)
		document["schemaVersion"] = 4
		return true
	}
	return false
}

func removeActionDescriptions(document map[string]any) {
	modules, _ := document["modules"].([]any)
	for _, item := range modules {
		module, _ := item.(map[string]any)
		models, _ := module["viewModels"].([]any)
		for _, item := range models {
			model, _ := item.(map[string]any)
			intents, _ := model["intents"].([]any)
			for _, item := range intents {
				intent, _ := item.(map[string]any)
				action, _ := intent["action"].(map[string]any)
				delete(action, "description")
			}
		}
	}
}

func upgradeV2Clients(document map[string]any) {
	modules, _ := document["modules"].([]any)
	for _, item := range modules {
		module, _ := item.(map[string]any)
		apis, _ := module["apis"].([]any)
		for _, item := range apis {
			api, _ := item.(map[string]any)
			if client, ok := api["ktorfit"]; ok {
				if _, exists := api["client"]; !exists {
					api["client"] = client
				}
				delete(api, "ktorfit")
			}
		}
	}
}

var errSpecWithoutJVM = errors.New("kore-spec: sin-jvm")

func runSpecGradle(ctx context.Context, root, task string) (string, error) {
	cmd := exec.CommandContext(ctx, filepath.Join(root, "gradlew"), task, "-q", "--console=plain")
	cmd.WaitDelay = time.Second
	cmd.Dir = root
	output, err := cmd.CombinedOutput()
	if ctx.Err() != nil {
		return "", ctx.Err()
	}
	if err != nil {
		return "", fmt.Errorf("./gradlew %s failed: %w\n%s\nPass the spec with --spec or connect the debuggable app to kore mcp to export it without a JVM", task, err, output)
	}
	var specPath string
	withoutJVM := false
	for line := range strings.SplitSeq(string(output), "\n") {
		path, ok := strings.CutPrefix(strings.TrimSuffix(line, "\r"), "kore-spec: ")
		if !ok {
			continue
		}
		// sin-jvm is a protocol token shared with every version of the Kore Gradle plugin: it does not change.
		if path == "sin-jvm" && specPath == "" && !withoutJVM {
			withoutJVM = true
			continue
		}
		if !filepath.IsAbs(path) || specPath != "" || withoutJVM {
			return "", fmt.Errorf("./gradlew %s reported an invalid or ambiguous kore-spec path: %q", task, path)
		}
		specPath = path
	}
	if withoutJVM {
		return "", errSpecWithoutJVM
	}
	if specPath == "" {
		return "", fmt.Errorf("./gradlew %s did not report the spec path (kore-spec: <absolute path>). Use --spec to specify the file", task)
	}
	return specPath, nil
}

func runDocs(o options, cwd string, r report) (report, error) {
	if err := o.validate(1, "spec", "out", "observed", "check"); err != nil {
		return r, err
	}
	for _, flag := range []string{"dry-run", "json"} {
		if o.has(flag) {
			return r, fmt.Errorf("--%s is not valid for kore docs", flag)
		}
	}
	root, project, projectErr := findProject(cwd)
	if projectErr != nil {
		if !o.has("spec") || !errors.Is(projectErr, errProjectNotFound) {
			return r, projectErr
		}
		root = cwd
	}
	build, task := projectSpecPaths(root, project)
	specPath := docsPath(cwd, o.flags["spec"])
	if !o.has("spec") {
		var err error
		specPath, err = projectSpecPath(context.Background(), root, build, task)
		if err != nil {
			return r, err
		}
	}
	data, err := os.ReadFile(specPath)
	if err != nil {
		return r, fmt.Errorf("could not read spec %s: %w", specPath, err)
	}
	spec, err := readSpec(data)
	if err != nil {
		return r, fmt.Errorf("invalid spec (%s): %w", specPath, err)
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
	out, err = resolveDocsOutput(out)
	if err != nil {
		return r, err
	}
	next := docsManifest{
		Version: 2,
		Files:   slices.Sorted(maps.Keys(files)),
		Hashes:  make(map[string]string, len(files)),
	}
	for name, content := range files {
		next.Hashes[name] = fmt.Sprintf("%x", sha256.Sum256(content))
	}
	content, err := json.MarshalIndent(next, "", "  ")
	if err != nil {
		return r, err
	}
	files[docsManifestName] = append(content, '\n')
	previous, manifest, err := readDocsManifest(out)
	if err != nil {
		if !errors.Is(err, errInvalidDocsManifest) {
			return r, err
		}
		if !o.has("force") || o.has("check") {
			return r, fmt.Errorf("%w. Run kore docs with --force or delete %s", err, filepath.Join(out, docsManifestName))
		}
		previous = docsManifest{}
	}
	if o.has("check") {
		return r, checkDocs(out, files, previous.Files)
	}
	p := makePlan(out)
	for name, content := range files {
		p.add(name, content, 0644)
		p.changes[name].replace = slices.Contains(previous.Files, name)
	}
	p.changes[docsManifestName].replace = false
	if manifest != nil {
		p.changes[docsManifestName].edit = true
		p.changes[docsManifestName].old = manifest
	}
	for _, name := range previous.Files {
		if _, keep := files[name]; !keep {
			p.changes[name] = &change{remove: true, generatedHash: previous.Hashes[name]}
		}
	}
	if err := p.prepare(o.has("force"), &r); err != nil {
		return r, err
	}
	// Publish the manifest after updating the pages it tracks.
	if i := slices.Index(p.paths, docsManifestName); i >= 0 {
		p.paths = append(slices.Delete(p.paths, i, i+1), docsManifestName)
	}
	err = p.write(&r)
	return r, err
}

func projectSpecPaths(root string, project config) (build, task string) {
	module := ""
	for _, script := range []string{"build.gradle.kts", "build.gradle"} {
		if _, err := os.Stat(filepath.Join(root, app, script)); err == nil {
			module = app
			break
		}
	}
	if project.MCP != nil && project.MCP.Module != "" {
		module = project.MCP.Module
	}
	task = ":koreSpec"
	if module != "" {
		task = ":" + strings.ReplaceAll(module, "/", ":") + task
	}
	return filepath.Join(root, module, "build", "kore"), task
}

func projectSpecPath(ctx context.Context, root, build, task string) (string, error) {
	path, err := runSpecGradle(ctx, root, task)
	if !errors.Is(err, errSpecWithoutJVM) {
		return path, err
	}
	captured := filepath.Join(build, "kore-spec-captured.json")
	if _, statErr := os.Stat(captured); statErr != nil {
		return "", fmt.Errorf("%w. Connect the debuggable app to kore mcp to capture the spec: %w", err, statErr)
	}
	return captured, nil
}

func docsPath(cwd, path string) string {
	if filepath.IsAbs(path) {
		return filepath.Clean(path)
	}
	return filepath.Join(cwd, path)
}

// resolveDocsOutput resolves system aliases such as /var on macOS before planning writes.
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

const docsManifestName = ".kore-docs.json"

var encodedFeatureFile = regexp.MustCompile(`^feature-~([a-f0-9]{2})*\.md$`)

var errInvalidDocsManifest = errors.New("invalid manifest")
var docsHash = regexp.MustCompile(`^[a-f0-9]{64}$`)

type docsManifest struct {
	Version int               `json:"version"`
	Files   []string          `json:"files"`
	Hashes  map[string]string `json:"sha256,omitempty"`
}

func readDocsManifest(out string) (docsManifest, []byte, error) {
	path := filepath.Join(out, docsManifestName)
	var manifest docsManifest
	info, err := os.Lstat(path)
	if errors.Is(err, fs.ErrNotExist) {
		return manifest, nil, nil
	}
	if err != nil {
		return manifest, nil, err
	}
	if !info.Mode().IsRegular() {
		return manifest, nil, fmt.Errorf("%s must be a regular file", path)
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return manifest, nil, err
	}
	invalid := fmt.Errorf("%w %s", errInvalidDocsManifest, path)
	if err := json.Unmarshal(data, &manifest); err != nil {
		return manifest, data, fmt.Errorf("%w: %v", invalid, err)
	}
	if (manifest.Version != 1 && manifest.Version != 2) || manifest.Files == nil {
		return manifest, data, fmt.Errorf("%w: invalid version or file list", invalid)
	}
	if manifest.Version == 2 && (manifest.Hashes == nil || len(manifest.Hashes) != len(manifest.Files)) {
		return manifest, data, fmt.Errorf("%w: expected one hash per file", invalid)
	}
	if manifest.Version == 1 {
		manifest.Hashes = nil
	}
	seen := make(map[string]bool)
	for _, name := range manifest.Files {
		if seen[name] {
			return manifest, data, fmt.Errorf("%w: duplicate path %q", invalid, name)
		}
		seen[name] = true
		if manifest.Version == 2 && !docsHash.MatchString(manifest.Hashes[name]) {
			return manifest, data, fmt.Errorf("%w: invalid hash for %q", invalid, name)
		}
		switch name {
		case "index.md", "llms.txt", "index.jsonl":
			continue
		}
		feature := strings.TrimSuffix(strings.TrimPrefix(name, "feature-"), ".md")
		if name == featureFile(feature) || encodedFeatureFile.MatchString(name) {
			continue
		}
		return manifest, data, fmt.Errorf("%w: invalid generated path %q", invalid, name)
	}
	return manifest, data, nil
}

func checkDocs(out string, files map[string][]byte, previous []string) error {
	var differences []string
	for name, expected := range files {
		path := filepath.Join(out, name)
		info, err := os.Lstat(path)
		if errors.Is(err, fs.ErrNotExist) {
			differences = append(differences, "missing "+name)
			continue
		}
		if err != nil {
			return err
		}
		if info.Mode().IsRegular() {
			actual, err := os.ReadFile(path)
			if err != nil {
				return err
			}
			if bytes.Equal(expected, actual) {
				continue
			}
		}
		differences = append(differences, "modified "+name)
	}
	for _, name := range previous {
		if _, keep := files[name]; keep {
			continue
		}
		if _, err := os.Lstat(filepath.Join(out, name)); err == nil {
			differences = append(differences, "extra "+name)
		} else if !errors.Is(err, fs.ErrNotExist) {
			return err
		}
	}
	if len(differences) > 0 {
		slices.Sort(differences)
		return fmt.Errorf("documentation in %s differs:\n%s", out, strings.Join(differences, "\n"))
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
		if !validObserved(event) {
			return nil, fmt.Errorf("%s:%d: incomplete navigation event", path, line)
		}
		events = append(events, event)
	}
	if err := scanner.Err(); err != nil {
		return nil, fmt.Errorf("%s:%d: %w", path, line+1, err)
	}
	return events, nil
}

func validObserved(event observedEvent) bool {
	return !(event.Host == "" || event.Cause == "" || event.Moment.IsZero() ||
		event.To == nil || event.To.Type == "" || event.To.Arguments == nil ||
		(event.From != nil && (event.From.Type == "" || event.From.Arguments == nil)))
}
