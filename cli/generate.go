package kore

import (
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"slices"
	"strings"

	"golang.org/x/mod/semver"
)

const catalog = "gradle/libs.versions.toml"
const settings = "settings.gradle.kts"
const app = "apps/main"

const minKoreVersion = "0.3.0"

func supportsTemplates(koreVersion string) bool {
	v := "v" + koreVersion
	// -0 is the earliest prerelease under SemVer.
	return semver.Compare(v, "v"+minKoreVersion+"-0") >= 0 ||
		(strings.HasPrefix(koreVersion, "0.0.0-") && semver.IsValid(v))
}

func checkCLIVersion(koreVersion string) error {
	if semver.Compare(semver.MajorMinor("v"+koreVersion), semver.MajorMinor("v"+version)) > 0 {
		return fmt.Errorf("Kore %s is newer than this kore CLI (%s). Update the kore CLI.", koreVersion, version)
	}
	return nil
}

var versionsHeader = regexp.MustCompile(`^\[\s*versions\s*\]$`)

// The generated catalog also declares kore under [plugins] as a version reference.
func catalogKoreVersion(root string) (string, error) {
	data, err := os.ReadFile(filepath.Join(root, catalog))
	if errors.Is(err, fs.ErrNotExist) {
		return "", nil
	}
	if err != nil {
		return "", fmt.Errorf("could not read %s: %w", catalog, err)
	}
	inVersions := false
	for line := range strings.SplitSeq(string(data), "\n") {
		line, _, _ = strings.Cut(line, "#")
		line = strings.TrimSpace(line)
		if strings.HasPrefix(line, "[") {
			inVersions = versionsHeader.MatchString(line)
			continue
		}
		key, value, ok := strings.Cut(line, "=")
		key = strings.TrimSpace(key)
		if inVersions && ok && (key == "kore" || key == `"kore"` || key == "'kore'") {
			value = strings.TrimSpace(value)
			if len(value) < 3 || (value[0] != '"' && value[0] != '\'') || value[len(value)-1] != value[0] {
				return "", fmt.Errorf("invalid Kore version in %s", catalog)
			}
			return value[1 : len(value)-1], nil
		}
	}
	return "", nil
}

type generator struct {
	plan
	maxLineLength int
	cfg           config
	next          []string
	warnings      []string
	themeProject  string
}

type sampleLiterals struct {
	Ready, Note string
}

// v2 introduced mocks and builders. v3 independently selects English sample text.
func (m model) Literals() sampleLiterals {
	if m.SpanishSamples {
		return sampleLiterals{Ready: "Listo", Note: "Comprar pan"}
	}
	return sampleLiterals{Ready: "Ready", Note: "Buy bread"}
}

type model struct {
	SpanishSamples bool
	config
	MaxLineLength                                                       int
	Project, Feature, FeaturePackage, Name, Package, Layer, Description string
	IOSBundleID, Theme, Graph, Shell, Host, DeepLink, WebBasePath       string
	LinkFields                                                          []linkField
	RouteArgs                                                           []string
	Web, MavenLocal, Example, Params, Result, ReceiveLinks              bool
}

func (g *generator) model(feature, layer, name string) model {
	m := model{
		MaxLineLength: g.maxLineLength,
		config:        g.cfg,
		Web:           slices.Contains(g.cfg.Targets, "web"),
		Feature:       feature,
		Layer:         layer,
		Name:          name,
	}
	if feature != "" {
		m.FeaturePackage = g.cfg.BasePackage + ".features." + featurePackageName(feature)
		m.Package = m.FeaturePackage + "." + layer
	}
	return m
}

func featurePackageName(feature string) string {
	return identifier(strings.ReplaceAll(feature, "-", "_"))
}

func source(module, set, pkg string) string {
	return path.Join(module, "src", set, "kotlin", strings.ReplaceAll(pkg, ".", "/"))
}

func (g *generator) kotlin(module, set, name, template string, m model) {
	g.render(path.Join(source(module, set, m.Package), name+".kt"), template, m)
}

func initProject(o options, cwd string) (generator, error) {
	var g generator
	if err := o.validate(2, "package", "dir", "web", "no-shell", "maven-local", "kore-version", "link-scheme", "link-domains", "web-base-path"); err != nil {
		return g, err
	}
	name := o.args[1]
	if !projectName.MatchString(name) {
		return g, errors.New("invalid project name, start with a letter and use only letters, digits, hyphens or underscores")
	}
	if !o.has("package") {
		return g, errors.New("missing --package com.example.app")
	}
	dir := o.flags["dir"]
	if dir == "" {
		dir = name
	}
	if !filepath.IsAbs(dir) {
		dir = filepath.Join(cwd, dir)
	}
	root, err := resolveDir(dir)
	if err != nil {
		return g, fmt.Errorf("could not resolve --dir: %w", err)
	}
	g.plan = makePlan(root)
	g.maxLineLength = kotlinLineLength(root)
	g.cfg = config{BasePackage: o.flags["package"], KoreVersion: o.flags["kore-version"], Targets: []string{"android", "ios", "desktop"}}
	if g.cfg.KoreVersion == "" {
		g.cfg.KoreVersion = version
	}
	if o.has("web") {
		g.cfg.Targets = append(g.cfg.Targets, "web")
		basePath := defaultWebBasePath
		if o.has("web-base-path") {
			basePath = o.flags["web-base-path"]
		}
		g.cfg.Web = &webConfig{BasePath: &basePath}
	} else if o.has("web-base-path") {
		return g, errors.New("--web-base-path requires --web")
	}
	if err := g.cfg.validate(); err != nil {
		return g, err
	}
	if !supportsTemplates(g.cfg.KoreVersion) {
		return g, fmt.Errorf("This CLI generates code for Kore %s or later (requested %s).", minKoreVersion, g.cfg.KoreVersion)
	}
	if err := checkCLIVersion(g.cfg.KoreVersion); err != nil {
		return g, err
	}
	g.cfg.DeepLinks = &deepLinksConfig{Scheme: o.flags["link-scheme"]}
	if o.has("link-domains") {
		g.cfg.DeepLinks.Domains = strings.Split(o.flags["link-domains"], ",")
	}
	if err := g.cfg.DeepLinks.validate(); err != nil {
		return g, err
	}
	g.cfg.setDeepLinkDefaults()
	data, err := json.MarshalIndent(g.cfg, "", "  ")
	if err != nil {
		return g, err
	}
	g.add("kore.json", append(data, '\n'), 0644)
	m := g.model("", "", "")
	m.Project, m.Package, m.MavenLocal = name, m.BasePackage, o.has("maven-local")
	m.ReceiveLinks = true
	g.render(app+"/iosApp/Info.plist", "ios-plist", m)
	m.IOSBundleID = strings.ReplaceAll(m.BasePackage, "_", "-")
	if !m.MavenLocal {
		g.render(".github/workflows/ci.yml", "ci", m)
	}
	for _, file := range []struct{ path, template string }{
		{settings, "settings"}, {"build.gradle.kts", "root-build"},
		{catalog, "versions"},
		{"gradle.properties", "properties"}, {".gitignore", "gitignore"},
		{"README.md", "project-readme"}, {"AGENTS.md", "agents"},
		{app + "/androidApp/build.gradle.kts", "android-build"},
		{app + "/androidApp/src/main/AndroidManifest.xml", "android-manifest"},
		{app + "/iosApp/iosApp.xcodeproj/project.pbxproj", "xcode-project"},
		{app + "/iosApp/iosApp.swift", "ios-swift"},
		{app + "/iosApp/iosApp.xcodeproj/xcshareddata/xcschemes/iosApp.xcscheme", "xcode-scheme"},
	} {
		g.render(file.path, file.template, m)
	}
	for _, file := range []string{"gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties"} {
		mode := fs.FileMode(0644)
		if file == "gradlew" {
			mode = 0755
		}
		g.copy(file, "wrapper/"+file, mode)
	}
	g.module(app, "app", m)
	g.kotlin(app, "commonMain", "App", "app", m)
	g.kotlin(app, "desktopMain", "Main", "desktop", m)
	g.kotlin(app, "androidHostTest", "AndroidAppTest", "android-app-test", m)
	g.kotlin(app, "desktopTest", "AppTest", "app-test", m)
	g.kotlin(app, "iosMain", "MainViewController", "ios", m)
	g.kotlin(app+"/androidApp", "main", "MainActivity", "android", m)
	if m.Web {
		if m.ReceiveLinks {
			m.WebBasePath = *g.cfg.Web.BasePath
		}
		g.render(app+"/webpack.config.d/history-api-fallback.js", "history-api-fallback", m)
		for _, target := range []string{"jsMain", "wasmJsMain"} {
			g.kotlin(app, target, "Main", "web", m)
			g.render(app+"/src/"+target+"/resources/index.html", "web-index", m)
		}
	}
	m.Package = g.routesPackage()
	g.module(routes, "navigation", m)
	startGraph := navigationPackage + ".Main"
	if !o.has("no-shell") {
		g.shell("SessionShell")
		g.graph("Public", "", "")
		g.graph("Session", g.routesPackage()+".SessionShell", "")
		startGraph = g.routesPackage() + ".Session"
	}
	m.Package = m.BasePackage + ".core.network"
	g.module("core/network", "network", m)
	g.kotlin("core/network", "commonMain", "Network", "network", m)
	g.feature("notes")
	g.repository(g.model("notes", "data", "Notes"))
	example := g.model("notes", "domain", "AddNote")
	example.Example, example.Params, example.Result = true, true, true
	g.usecase(example)
	example = g.model("notes", "ui", "Notes")
	example.Example, example.Description = true, "Lists notes and lets you add a new one"
	example.Graph = startGraph
	g.screen(example)
	g.next = []string{"cd " + shellQuote(root), "./gradlew build"}
	return g, g.err
}

// Resolve symlinks in the user-supplied path even if the final directory
// does not exist yet. The plan rejects symlinks inside the generated tree.
func resolveDir(dir string) (string, error) {
	resolved, err := filepath.EvalSymlinks(dir)
	if err == nil || !errors.Is(err, os.ErrNotExist) {
		return resolved, err
	}
	parent := filepath.Dir(dir)
	if parent == dir {
		return "", err
	}
	resolved, err = resolveDir(parent)
	return filepath.Join(resolved, filepath.Base(dir)), err
}

func shellQuote(value string) string {
	return "'" + strings.ReplaceAll(value, "'", `'\''`) + "'"
}

func newComponent(o options, cwd string) (generator, error) {
	var g generator
	if len(o.args) < 2 {
		return g, errors.New("missing component type, see kore --help")
	}
	kind := o.args[1]
	count := 4
	var allowed []string
	switch kind {
	case "feature":
		count = 3
	case "screen":
		allowed = []string{"description", "graph", "shell", "deep-link", "route-args"}
	case "graph":
		count = 3
		allowed = []string{"shell", "host"}
	case "shell":
		count = 3
	case "usecase":
		allowed = []string{"params", "result"}
	case "datasource":
		allowed = []string{"remote", "local"}
	case "repository", "api", "test":
	default:
		return g, fmt.Errorf("unknown component type %q", kind)
	}
	if err := o.validate(count, allowed...); err != nil {
		return g, err
	}
	var feature, name string
	switch kind {
	case "graph", "shell":
		name = o.args[2]
	default:
		feature = o.args[2]
		if !featureName.MatchString(feature) {
			return g, fmt.Errorf("invalid feature name %q, use lowercase or kebab-case", feature)
		}
		if count == 4 {
			name = o.args[3]
		}
	}
	if kind != "feature" && !className.MatchString(name) {
		return g, fmt.Errorf("invalid class name %q, use PascalCase", name)
	}
	if kind == "datasource" && o.has("remote") == o.has("local") {
		return g, errors.New("specify exactly one of --remote or --local")
	}
	cwd, err := resolveDir(cwd)
	if err != nil {
		return g, fmt.Errorf("could not resolve the current directory: %w", err)
	}
	root, cfg, err := findProject(cwd)
	if err != nil {
		return g, err
	}
	catalogVersion, err := catalogKoreVersion(root)
	if err != nil {
		return g, err
	}
	if catalogVersion != "" && catalogVersion != cfg.KoreVersion {
		return g, fmt.Errorf("kore.json specifies %s and %s specifies %s. Use the same Kore version in both files (%s or later).",
			cfg.KoreVersion, catalog, catalogVersion, minKoreVersion)
	}
	if !supportsTemplates(cfg.KoreVersion) {
		return g, fmt.Errorf("The project uses Kore %s and this CLI generates code for Kore %s or later. "+
			"Update koreVersion in kore.json and the Kore version in gradle/libs.versions.toml.", cfg.KoreVersion, minKoreVersion)
	}
	if err := checkCLIVersion(cfg.KoreVersion); err != nil {
		return g, err
	}
	g.plan, g.cfg = makePlan(root), cfg
	g.maxLineLength = kotlinLineLength(root)
	if kind == "graph" || kind == "shell" {
		if err := g.checkNavigationName(name, kind); err != nil {
			return g, err
		}
	}
	g.next = []string{"./gradlew build"}
	if cwd != root {
		g.next = append([]string{"cd " + shellQuote(root)}, g.next...)
	}
	if kind == "feature" {
		if err := g.checkNewFeature(feature); err != nil {
			return g, err
		}
		g.feature(feature)
		return g, g.err
	}
	if kind == "shell" {
		if !strings.HasSuffix(name, "Shell") {
			name += "Shell"
		}
		g.shell(name)
		return g, g.err
	}
	if kind == "graph" {
		shell := g.navigationRef(o.flags["shell"], "KoreShellKey")
		host := g.navigationRef(o.flags["host"], "KoreHostKey")
		g.graph(name, shell, host)
		return g, g.err
	}
	for _, layer := range []string{"domain", "data", "ui"} {
		file := filepath.Join(root, "features", feature, layer, "build.gradle.kts")
		if info, err := os.Stat(file); err != nil || !info.Mode().IsRegular() {
			return g, fmt.Errorf("missing features/%s/%s/build.gradle.kts, run kore new feature %s first", feature, layer, feature)
		}
	}
	switch kind {
	case "screen":
		m := g.model(feature, "ui", name)
		m.Theme = g.projectTheme()
		if g.err != nil {
			return g, g.err
		}
		m.Description = o.flags["description"]
		m.DeepLink = o.flags["deep-link"]
		if o.has("route-args") {
			if o.has("deep-link") {
				return g, errors.New("choose either --route-args or --deep-link")
			}
			for _, name := range strings.Split(o.flags["route-args"], ",") {
				if !linkParameter.MatchString("{" + name + "}") {
					return g, fmt.Errorf("invalid route argument: %q", name)
				}
				if slices.Contains(m.RouteArgs, name) {
					return g, fmt.Errorf("duplicate route argument: %s", name)
				}
				m.RouteArgs = append(m.RouteArgs, name)
			}
		}
		if !o.has("description") {
			m.Description = "Updates the screen named " + name
		}
		graph := o.flags["graph"]
		if graph == "" {
			m.Graph = g.featureGraph(m.Feature)
		} else {
			m.Graph = g.navigationRef(graph, "KoreGraph")
		}
		m.Shell = g.navigationRef(o.flags["shell"], "KoreShellKey")
		g.screen(m)
	case "usecase":
		m := g.model(feature, "domain", name)
		m.Params, m.Result = o.has("params"), o.has("result")
		g.usecase(m)
	case "repository":
		g.repository(g.model(feature, "data", name))
	case "datasource":
		m := g.model(feature, "data", name)
		annotation := "LocalDS"
		if o.has("remote") {
			annotation = "RemoteDS"
		}
		m.Description = annotation
		m.Name += annotation
		m.Package += ".datasource"
		g.component(m, "datasource")
	case "api":
		g.api(g.model(feature, "data", name))
	case "test":
		g.existingTest(feature, name)
	}
	return g, g.err
}

func (g *generator) module(dir, layer string, m model) {
	m.Layer = layer
	g.render(dir+"/build.gradle.kts", "module", m)
	if layer == "ui" {
		g.ensureDesktopTest(dir)
	}
	if m.Web && slices.Contains([]string{"app", "data", "network", "ui"}, layer) {
		g.copy(dir+"/karma.config.d/import-meta.js", "project/karma.js", 0644)
	}
}

// Older CLI versions added catalog aliases to UI modules, but only the app uses ui-test.
func (g *generator) ensureDesktopTest(dir string) {
	build := dir + "/build.gradle.kts"
	entry := g.editable(build, "desktopTest dependencies")
	if entry == nil {
		return
	}
	original := string(entry.data)
	code := projectCode(original, "desktopTest")
	header := regexp.MustCompile(`(?m)^([ \t]*)(?:getByName\s*\(\s*"desktopTest"\s*\)|desktopTest)\s*\.\s*dependencies\s*\{`)
	blocks := header.FindAllStringSubmatchIndex(code, -1)
	var desktop strings.Builder
	invalid := false
	for _, match := range blocks {
		end := blockEnd(code, match[1])
		if end < 0 {
			invalid = true
			break
		}
		desktop.WriteString(code[match[1]:end])
		desktop.WriteByte('\n')
	}
	var missing []string
	for _, dep := range []string{"compose.desktop.currentOs", "libs.compose.ui.test", "libs.kotlin.test.junit"} {
		call := regexp.MustCompile(`\bimplementation\s*\(\s*` + regexp.QuoteMeta(dep) + `\s*\)`)
		if !call.MatchString(desktop.String()) {
			missing = append(missing, "implementation("+dep+")")
		}
	}
	if len(missing) == 0 {
		return
	}
	lines := strings.Split(original, "\n")
	newline := "\n"
	if strings.Contains(original, "\r\n") {
		newline = "\r\n"
	}
	warn := func() {
		g.warnings = append(g.warnings, fmt.Sprintf(
			"Could not identify a safe block in %s. Add the following to desktopTest.dependencies manually: %s",
			build, strings.Join(missing, ", ")))
	}
	if invalid || len(blocks) > 1 {
		warn()
		return
	}
	dependencies := func(indent string) string {
		prefix := newline + indent + "    "
		return prefix + strings.Join(missing, prefix)
	}
	if len(blocks) == 0 {
		line, indent, ok := commonTestLine(original)
		// Avoid inserting before a line that starts inside a comment.
		if !ok || !strings.HasPrefix(lines[line], indent) {
			warn()
			return
		}
		lines[line] = indent + `getByName("desktopTest").dependencies {` + dependencies(indent) +
			newline + indent + "}" + newline + lines[line]
	} else {
		match := blocks[0]
		line := strings.Count(code[:match[1]], "\n")
		indent := code[match[2]:match[3]]
		before, after, _ := strings.Cut(lines[line], "{")
		if strings.TrimSpace(after) != "" {
			after = newline + indent + "    " + strings.TrimLeft(after, " \t")
		}
		lines[line] = before + "{" + dependencies(indent) + after
	}
	entry.data = []byte(strings.Join(lines, "\n"))
	g.changes[build] = entry
}

// Use the entire source set line to insert a sibling block even when dependencies
// is nested. Masked comments may occupy more bytes in the original.
func commonTestLine(original string) (int, string, bool) {
	code := projectCode(original, "commonTest")
	header := regexp.MustCompile(`(?m)^([ \t]*)(?:val\s+commonTest\s+by\s+getting|(?:commonTest|getByName\s*\(\s*"commonTest"\s*\))(?:\s*\.\s*dependencies)?)\s*\{`)
	matches := header.FindAllStringSubmatchIndex(code, -1)
	if len(matches) != 1 || blockEnd(code, matches[0][1]) < 0 {
		return 0, "", false
	}
	match := matches[0]
	line := strings.Count(code[:match[0]], "\n")
	indent := code[match[2]:match[3]]
	return line, indent, true
}

func (g *generator) checkNewFeature(name string) error {
	dir := "features/" + name
	if _, err := os.Lstat(filepath.Join(g.root, dir)); err == nil {
		return fmt.Errorf("feature %q already exists in %s", name, dir)
	} else if !errors.Is(err, os.ErrNotExist) {
		return fmt.Errorf("could not inspect %s: %w", dir, err)
	}

	m := g.model(name, "ui", "")
	module := regexp.MustCompile(`"` + regexp.QuoteMeta(":features:"+name) + `[":]`)
	// Also detect registrations left by an older CLI.
	parts := strings.Split(name, "-")
	for i := 1; i < len(parts); i++ {
		parts[i] = strings.ToUpper(parts[i][:1]) + parts[i][1:]
	}
	legacyFunction := identifier(strings.Join(parts, "")) + "Destinations"
	navigation := regexp.MustCompile(regexp.QuoteMeta(m.FeaturePackage) + `\.|\b` + regexp.QuoteMeta(legacyFunction) + `\s*\(`)
	for _, registration := range []struct {
		path    string
		pattern *regexp.Regexp
	}{
		{settings, module},
		{app + "/build.gradle.kts", module},
		{source(app, "commonMain", g.cfg.BasePackage) + "/App.kt", navigation},
	} {
		body, err := os.ReadFile(filepath.Join(g.root, registration.path))
		if err != nil {
			return fmt.Errorf("could not inspect %s: %w", registration.path, err)
		}
		if registration.pattern.Match(body) {
			return fmt.Errorf("feature %q is already registered in %s", name, registration.path)
		}
	}
	return nil
}

func (g *generator) feature(name string) {
	dir := "features/" + name
	for _, layer := range []string{"domain", "data", "ui"} {
		g.module(dir+"/"+layer, layer, g.model(name, layer, ""))
	}
	id := ":features:" + name + ":"
	g.insert(settings, "// kore:features", fmt.Sprintf("include(%q)\ninclude(%q)\ninclude(%q)", id+"domain", id+"data", id+"ui"))
	g.insert(app+"/build.gradle.kts", "// kore:features", fmt.Sprintf("implementation(project(%q))\nimplementation(project(%q))\nimplementation(project(%q))", id+"domain", id+"data", id+"ui"))
}

type linkField struct {
	Name, SerialName string
}

var linkLiteral = regexp.MustCompile(`^[A-Za-z0-9_~-][A-Za-z0-9._~-]*$`)
var linkParameter = regexp.MustCompile(`^\{([A-Za-z0-9_][A-Za-z0-9_.~-]*)\}$`)
var kotlinLinkName = regexp.MustCompile(`^[A-Za-z][A-Za-z0-9_]*$`)

var linkAcronymBoundary = regexp.MustCompile(`([A-Z])([A-Z][a-z])`)
var linkWordBoundary = regexp.MustCompile(`([a-z0-9])([A-Z])`)

func (m model) NeedsSerialName() bool {
	return slices.ContainsFunc(m.LinkFields, func(field linkField) bool { return field.SerialName != "" })
}

func (g *generator) screen(m model) {
	if m.DeepLink == "" {
		name := linkAcronymBoundary.ReplaceAllString(m.Name, "${1}-${2}")
		name = linkWordBoundary.ReplaceAllString(name, "${1}-${2}")
		m.DeepLink = m.Feature + "/" + strings.ToLower(name)
		for _, field := range m.RouteArgs {
			m.DeepLink += "/{" + field + "}"
		}
	}
	if m.DeepLink != "" {
		seen := map[string]bool{}
		for _, segment := range strings.Split(m.DeepLink, "/") {
			if linkLiteral.MatchString(segment) {
				continue
			}
			match := linkParameter.FindStringSubmatch(segment)
			if match == nil || seen[match[1]] {
				g.err = fmt.Errorf("invalid --deep-link pattern: %q", m.DeepLink)
				return
			}
			name := match[1]
			seen[name] = true
			field := linkField{Name: name}
			if identifier(name) != name || !kotlinLinkName.MatchString(name) {
				field = linkField{Name: fmt.Sprintf("_arg%d", len(m.LinkFields)+1), SerialName: name}
			}
			m.LinkFields = append(m.LinkFields, field)
		}
	}

	dir := "features/" + m.Feature + "/ui"
	g.ensureDesktopTest(dir)
	if m.Theme == "" {
		m.Theme = materialTheme
	} else {
		g.ensureThemeDependency(dir)
	}
	m.Package += "." + identifier(strings.ToLower(m.Name))
	g.kotlin(dir, "commonMain", m.Name+"Screen", "screen", m)
	g.kotlin(dir, "commonMain", m.Name+"ViewModel", "viewmodel", m)
	g.kotlin(dir, "commonMain", m.Name+"Contract", "contract", m)
	g.test(m, m.Name+"ViewModel", "viewmodel-test")
	g.kotlin(dir, "desktopTest", m.Name+"ScreenTest", "screen-test", m)

	route := m
	route.Package = m.BasePackage + ".navigation.routes." + featurePackageName(m.Feature)
	g.kotlin(routes, "commonMain", m.Name+"Route", "route", route)
}

func (g *generator) component(m model, kind string) {
	dir := "features/" + m.Feature + "/" + m.Layer
	g.kotlin(dir, "commonMain", m.Name, kind, m)
	g.test(m, m.Name, kind+"-test")
}

func (g *generator) test(m model, class, template string) {
	g.kotlin("features/"+m.Feature+"/"+m.Layer, "commonTest", class+"Test", template, m)
}

func (g *generator) usecase(m model) {
	m.Package += ".usecase"
	m.Name += "UC"
	g.component(m, "usecase")
}

var featureIncludes = regexp.MustCompile(`^include\(":features:[^"]+"(?:, ":features:[^"]+")*\)$`)
var dataTestDependencies = regexp.MustCompile(`^implementation\((?:project\(":features:[^"]+:fixture"\)|libs\.ktor\.client\.mock)\)$`)

var outputAlias = regexp.MustCompile(`^["']?kore[-_.]output["']?\s*=`)

// Projects with the old catalog also need libs.kore.output in fixture.
func (g *generator) ensureOutputAlias() {
	entry := g.editable(catalog, "[libraries]")
	if entry == nil {
		return
	}
	original := string(entry.data)
	newline := "\n"
	if strings.Contains(original, "\r\n") {
		newline = "\r\n"
	}
	lines := strings.Split(original, newline)
	start := -1
	for i, line := range lines {
		line, _, _ = strings.Cut(line, "#")
		line = strings.TrimSpace(line)
		if line == "[libraries]" {
			start = i + 1
		} else if start >= 0 {
			if strings.HasPrefix(line, "[") {
				break
			}
			if outputAlias.MatchString(line) {
				return
			}
		}
	}
	if start < 0 {
		g.err = fmt.Errorf("missing [libraries] in %s", catalog)
		return
	}
	const alias = `kore-output = { module = "com.keltam.kore:kore-output", version.ref = "kore" }`
	entry.data = []byte(strings.Join(slices.Insert(lines, start, alias), newline))
	g.changes[catalog] = entry
}

var commonMainBlock = regexp.MustCompile(`(?m)^[ \t]*commonMain\.dependencies[ \t]*\{[ \t]*\r?$`)
var fixtureOutput = regexp.MustCompile(`^(?:implementation|api)\s*\(\s*libs\.kore\.output\s*\)\s*;?$`)

func commonMainStart(file, code string) (int, error) {
	blocks := commonMainBlock.FindAllStringIndex(code, 2)
	if len(blocks) != 1 {
		return 0, fmt.Errorf("expected a single commonMain.dependencies block in %s", file)
	}
	return blocks[0][1], nil
}

// Edit only the flat block generated by the previous CLI.
func (g *generator) ensureFixtureOutput(path, feature string) {
	entry := g.editable(path, "commonMain.dependencies")
	if entry == nil {
		return
	}
	original := string(entry.data)
	code := kotlinCode(original)
	offset, err := commonMainStart(path, code)
	if err != nil {
		g.err = err
		return
	}
	domain := fmt.Sprintf(`implementation(project(":features:%s:domain"))`, feature)
	lines := strings.Split(original, "\n")
	start := strings.Count(code[:offset], "\n") + 1
	anchor := -1
	closed, declared := false, false
	codeLines := strings.Split(code, "\n")
	for i := start; i < len(codeLines); i++ {
		line := strings.TrimSpace(codeLines[i])
		if line == "}" {
			closed = true
			break
		}
		if fixtureOutput.MatchString(line) {
			declared = true
		} else if strings.ContainsAny(line, "{}") || strings.Contains(line, "libs.kore.output") {
			break
		} else if line != "" && strings.TrimSpace(lines[i]) == domain {
			if anchor >= 0 {
				break
			}
			anchor = i
		}
	}
	if closed && declared {
		return
	}
	if !closed || anchor < 0 {
		g.err = fmt.Errorf("could not add libs.kore.output to %s: check %s in commonMain.dependencies", path, domain)
		return
	}
	dependency := strings.Replace(lines[anchor], domain, "implementation(libs.kore.output)", 1)
	entry.data = []byte(strings.Join(slices.Insert(lines, anchor+1, dependency), "\n"))
	g.changes[path] = entry
}

func (g *generator) ensureFixture(m model) model {
	g.ensureOutputAlias()
	dir := "features/" + m.Feature
	fixture := g.model(m.Feature, "fixture", m.Name)
	build := dir + "/fixture/build.gradle.kts"
	if _, pending := g.changes[build]; !pending {
		_, err := os.Stat(filepath.Join(g.root, build))
		if errors.Is(err, os.ErrNotExist) {
			g.module(dir+"/fixture", "fixture", fixture)
		} else if err != nil {
			g.err = fmt.Errorf("could not inspect the fixture module: %w", err)
			return fixture
		} else {
			g.ensureFixtureOutput(build, m.Feature)
		}
	}
	id := ":features:" + m.Feature + ":fixture"
	g.insertInBlock(settings, "// kore:features", fmt.Sprintf("include(%q)", id), featureIncludes)
	return fixture
}

func (g *generator) repository(m model) {
	dir := "features/" + m.Feature
	domain := g.model(m.Feature, "domain", m.Name)
	domain.Package += ".repository"
	g.kotlin(dir+"/domain", "commonMain", m.Name+"Repository", "repository", domain)
	fixture := g.ensureFixture(m)
	id := ":features:" + m.Feature + ":fixture"
	dependency := fmt.Sprintf("implementation(project(%q))", id)
	g.insertInBlock(dir+"/data/build.gradle.kts", "// kore:test-dependencies", dependency, dataTestDependencies)
	g.insert(dir+"/ui/build.gradle.kts", "// kore:test-dependencies", dependency)
	g.kotlin(dir+"/fixture", "commonMain", m.Name+"Items", "items", fixture)
	m.Package += ".repository"
	g.kotlin(dir+"/data", "commonMain", m.Name+"RepositoryImpl", "repository-impl", m)
	g.test(m, m.Name+"RepositoryImpl", "repository-test")
	g.test(m, m.Name+"RepositoryIntegration", "repository-integration-test")
}

var legacyKtorfit = regexp.MustCompile(`(?m)//[ \t]*kore:ktorfit\b|\bktorfit[ \t]*\([ \t]*\)`)

func (g *generator) api(m model) {
	dir := "features/" + m.Feature + "/data"
	build := dir + "/build.gradle.kts"
	data, err := os.ReadFile(filepath.Join(g.root, build))
	if err != nil {
		g.err = fmt.Errorf("could not read %s: %w", build, err)
		return
	}
	if legacyKtorfit.Match(data) {
		g.err = fmt.Errorf("%s uses Ktorfit. Migrate the module to networking() before running kore new api", build)
		return
	}
	for _, option := range []string{"networking", "testing"} {
		call := option + "()"
		pattern := `(?m)(?:^[ \t]*|\{[ \t]*)` + regexp.QuoteMeta(call) + `[ \t]*(?:$|[};]|//)`
		if !regexp.MustCompile(pattern).Match(data) {
			g.insert(build, "// kore:networking", call)
		}
	}
	g.insert(build, "// kore:plugins", "alias(libs.plugins.kotlin.serialization)")
	domain := g.model(m.Feature, "domain", m.Name)
	domain.Package += ".model"
	g.kotlin("features/"+m.Feature+"/domain", "commonMain", m.Name, "api-model", domain)
	m.Package += ".api"
	g.kotlin(dir, "commonMain", m.Name+"Dto", "dto", m)
	m.Name += "RemoteDS"
	g.kotlin(dir, "commonMain", m.Name, "api", m)
	g.apiTest(m)
}

func (g *generator) apiTest(m model) {
	g.test(m, m.Name+"Integration", "api-integration-test")
}
