package main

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
)

const settings = "settings.gradle.kts"
const app = "apps/main"

type generator struct {
	plan
	cfg  config
	next []string
}

type model struct {
	config
	Project, Feature, FeaturePackage, Function, Name, Package, Layer, Description string
	IOSBundleID                                                                   string
	Web, MavenLocal, Example, Params, Result                                      bool
}

func (g *generator) model(feature, layer, name string) model {
	m := model{
		config:  g.cfg,
		Web:     slices.Contains(g.cfg.Targets, "web"),
		Feature: feature,
		Layer:   layer,
		Name:    name,
	}
	if feature != "" {
		parts := strings.Split(feature, "-")
		for i := 1; i < len(parts); i++ {
			parts[i] = strings.ToUpper(parts[i][:1]) + parts[i][1:]
		}
		m.Function = identifier(strings.Join(parts, "")) + "Destinations"
		m.FeaturePackage = g.cfg.BasePackage + ".features." + identifier(strings.ReplaceAll(feature, "-", "_"))
		m.Package = m.FeaturePackage + "." + layer
	}
	return m
}

func source(module, set, pkg string) string {
	return path.Join(module, "src", set, "kotlin", strings.ReplaceAll(pkg, ".", "/"))
}

func (g *generator) kotlin(module, set, name, template string, m model) {
	g.render(path.Join(source(module, set, m.Package), name+".kt"), template, m)
}

func initProject(o options, cwd string) (generator, error) {
	var g generator
	if err := o.validate(2, "package", "dir", "web", "maven-local", "kore-version"); err != nil {
		return g, err
	}
	name := o.args[1]
	if !projectName.MatchString(name) {
		return g, errors.New("nombre de proyecto inválido, usa letras, números, guiones o guiones bajos y empieza con una letra")
	}
	if !o.has("package") {
		return g, errors.New("falta --package com.ejemplo.app")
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
		return g, fmt.Errorf("no se pudo resolver --dir: %w", err)
	}
	g.plan = makePlan(root)
	g.cfg = config{o.flags["package"], o.flags["kore-version"], []string{"android", "ios", "desktop"}}
	if g.cfg.KoreVersion == "" {
		g.cfg.KoreVersion = version
	}
	if o.has("web") {
		g.cfg.Targets = append(g.cfg.Targets, "web")
	}
	if err := g.cfg.validate(); err != nil {
		return g, err
	}
	data, err := json.MarshalIndent(g.cfg, "", "  ")
	if err != nil {
		return g, err
	}
	g.add("kore.json", append(data, '\n'), 0644)
	m := g.model("", "", "")
	m.Project, m.Package, m.MavenLocal = name, m.BasePackage, o.has("maven-local")
	m.IOSBundleID = strings.ReplaceAll(m.BasePackage, "_", "-")
	if !m.MavenLocal {
		g.render(".github/workflows/ci.yml", "ci", m)
	}
	for _, file := range []struct{ path, template string }{
		{settings, "settings"}, {"build.gradle.kts", "root-build"},
		{"gradle/libs.versions.toml", "versions"},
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
	g.kotlin(app, "iosMain", "MainViewController", "ios", m)
	g.kotlin(app+"/androidApp", "main", "MainActivity", "android", m)
	if m.Web {
		for _, target := range []string{"jsMain", "wasmJsMain"} {
			g.kotlin(app, target, "Main", "web", m)
			g.render(app+"/src/"+target+"/resources/index.html", "web-index", m)
		}
	}
	m.Package = m.BasePackage + ".navigation.routes"
	g.module("navigation/routes", "navigation", m)
	m.Package = m.BasePackage + ".core.network"
	g.module("core/network", "network", m)
	g.kotlin("core/network", "commonMain", "Network", "network", m)
	g.feature("notes")
	g.repository(g.model("notes", "data", "Notes"))
	example := g.model("notes", "domain", "AddNote")
	example.Example, example.Params, example.Result = true, true, true
	g.usecase(example)
	example = g.model("notes", "ui", "Notes")
	example.Example, example.Description = true, "Muestra las notas y permite agregar una nueva"
	g.screen(example)
	g.next = []string{"cd " + shellQuote(root), "./gradlew build"}
	return g, g.err
}

// Resuelve enlaces en la ruta elegida por el usuario, incluso si aún falta crear
// el directorio final. El plan rechaza enlaces dentro del árbol generado.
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
		return g, errors.New("falta el tipo de componente, consulta kore --help")
	}
	kind := o.args[1]
	count := 4
	var allowed []string
	switch kind {
	case "feature":
		count = 3
	case "screen":
		allowed = []string{"description"}
	case "usecase":
		allowed = []string{"params", "result"}
	case "datasource":
		allowed = []string{"remote", "local"}
	case "repository", "api", "test":
	default:
		return g, fmt.Errorf("tipo de componente desconocido %q", kind)
	}
	if err := o.validate(count, allowed...); err != nil {
		return g, err
	}
	feature := o.args[2]
	if !featureName.MatchString(feature) {
		return g, fmt.Errorf("nombre de feature inválido %q, usa minúsculas o kebab-case", feature)
	}
	var name string
	if count == 4 {
		name = o.args[3]
		if !className.MatchString(name) {
			return g, fmt.Errorf("nombre de clase inválido %q, usa PascalCase", name)
		}
	}
	if kind == "datasource" && o.has("remote") == o.has("local") {
		return g, errors.New("indica exactamente uno de --remote o --local")
	}
	cwd, err := resolveDir(cwd)
	if err != nil {
		return g, fmt.Errorf("no se pudo resolver el directorio actual: %w", err)
	}
	root, cfg, err := findProject(cwd)
	if err != nil {
		return g, err
	}
	g.plan, g.cfg = makePlan(root), cfg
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
	for _, layer := range []string{"domain", "data", "ui"} {
		file := filepath.Join(root, "features", feature, layer, "build.gradle.kts")
		if info, err := os.Stat(file); err != nil || !info.Mode().IsRegular() {
			return g, fmt.Errorf("falta features/%s/%s/build.gradle.kts, ejecuta kore new feature %s primero", feature, layer, feature)
		}
	}
	switch kind {
	case "screen":
		m := g.model(feature, "ui", name)
		m.Description = o.flags["description"]
		if m.Description == "" {
			m.Description = "Actualiza la pantalla " + name
		}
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
	if m.Web && slices.Contains([]string{"app", "data", "network", "ui"}, layer) {
		g.copy(dir+"/karma.config.d/import-meta.js", "project/karma.js", 0644)
	}
}

func (g *generator) checkNewFeature(name string) error {
	dir := "features/" + name
	if _, err := os.Lstat(filepath.Join(g.root, dir)); err == nil {
		return fmt.Errorf("la feature %q ya existe en %s", name, dir)
	} else if !errors.Is(err, os.ErrNotExist) {
		return fmt.Errorf("no se pudo revisar %s: %w", dir, err)
	}

	m := g.model(name, "ui", "")
	module := regexp.MustCompile(`"` + regexp.QuoteMeta(":features:"+name) + `[":]`)
	navigation := regexp.MustCompile(regexp.QuoteMeta(m.FeaturePackage) + `\.|\b` + regexp.QuoteMeta(m.Function) + `\s*\(`)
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
			return fmt.Errorf("no se pudo revisar %s: %w", registration.path, err)
		}
		if registration.pattern.Match(body) {
			return fmt.Errorf("la feature %q ya está registrada en %s", name, registration.path)
		}
	}
	return nil
}

func (g *generator) feature(name string) {
	dir := "features/" + name
	for _, layer := range []string{"domain", "data", "ui"} {
		g.module(dir+"/"+layer, layer, g.model(name, layer, ""))
	}
	m := g.model(name, "ui", "")
	g.kotlin(dir+"/ui", "commonMain", "Navigation", "navigation", m)
	id := ":features:" + name + ":"
	g.insert(settings, "// kore:features", fmt.Sprintf("include(%q, %q, %q)", id+"domain", id+"data", id+"ui"))
	g.insert(app+"/build.gradle.kts", "// kore:features", fmt.Sprintf("implementation(project(%q))\nimplementation(project(%q))\nimplementation(project(%q))", id+"domain", id+"data", id+"ui"))
	appSource := source(app, "commonMain", g.cfg.BasePackage) + "/App.kt"
	g.insert(appSource, "// kore:imports", "import "+m.Package+"."+m.Function)
	g.insert(appSource, "// kore:destinations", m.Function+"(nav)")
}

func (g *generator) screen(m model) {
	dir := "features/" + m.Feature + "/ui"
	navPkg := m.Package
	m.Package += "." + identifier(strings.ToLower(m.Name))
	g.kotlin(dir, "commonMain", m.Name+"Screen", "screen", m)
	g.kotlin(dir, "commonMain", m.Name+"ViewModel", "viewmodel", m)
	g.kotlin(dir, "commonMain", m.Name+"Contract", "contract", m)
	g.test(m, m.Name+"ViewModel", "viewmodel-test")

	route := m
	route.Package = m.BasePackage + ".navigation.routes." + identifier(strings.ReplaceAll(m.Feature, "-", "_"))
	g.kotlin("navigation/routes", "commonMain", m.Name+"Route", "route", route)
	navFile := source(dir, "commonMain", navPkg) + "/Navigation.kt"
	g.insert(navFile, "// kore:imports", fmt.Sprintf("import %s.%sRoute\nimport %s.%sScreen", route.Package, m.Name, m.Package, m.Name))
	g.insert(navFile, "// kore:destinations", fmt.Sprintf("composable<%sRoute> { %sScreen() }", m.Name, m.Name))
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

func (g *generator) repository(m model) {
	dir := "features/" + m.Feature
	domain := g.model(m.Feature, "domain", m.Name)
	domain.Package += ".repository"
	g.kotlin(dir+"/domain", "commonMain", m.Name+"Repository", "repository", domain)
	fixture := g.model(m.Feature, "fixture", m.Name)
	if _, pending := g.changes[dir+"/fixture/build.gradle.kts"]; !pending {
		_, err := os.Stat(filepath.Join(g.root, dir, "fixture", "build.gradle.kts"))
		if errors.Is(err, os.ErrNotExist) {
			g.module(dir+"/fixture", "fixture", fixture)
		} else if err != nil {
			g.err = fmt.Errorf("no se pudo revisar el módulo fixture: %w", err)
			return
		}
	}
	id := ":features:" + m.Feature + ":fixture"
	g.insertInBlock(settings, "// kore:features", fmt.Sprintf("include(%q)", id), featureIncludes)
	dependency := fmt.Sprintf("implementation(project(%q))", id)
	g.insertInBlock(dir+"/data/build.gradle.kts", "// kore:test-dependencies", dependency, dataTestDependencies)
	g.insert(dir+"/ui/build.gradle.kts", "// kore:test-dependencies", dependency)
	g.kotlin(dir+"/fixture", "commonMain", "Fake"+m.Name+"Repository", "fake-repository", fixture)
	m.Package += ".repository"
	g.kotlin(dir+"/data", "commonMain", m.Name+"RepositoryImpl", "repository-impl", m)
	g.test(m, m.Name+"RepositoryImpl", "repository-test")
}

func (g *generator) api(m model) {
	dir := "features/" + m.Feature + "/data"
	build := dir + "/build.gradle.kts"
	data, err := os.ReadFile(filepath.Join(g.root, build))
	if err != nil {
		g.err = fmt.Errorf("no se pudo leer %s: %w", build, err)
		return
	}
	if !regexp.MustCompile(`(?m)(?:^[ \t]*|\{[ \t]*)ktorfit\(\)[ \t]*(?:$|[};]|//)`).Match(data) {
		g.insert(build, "// kore:ktorfit", "ktorfit()")
	}
	g.insert(build, "// kore:plugins", "alias(libs.plugins.kotlin.serialization)")
	g.insert(build, "// kore:dependencies", `implementation(libs.ktor.client.content.negotiation)
implementation(libs.kotlinx.serialization.json)
implementation(libs.ktor.serialization.kotlinx.json)`)
	g.insertInBlock(build, "// kore:test-dependencies", "implementation(libs.ktor.client.mock)", dataTestDependencies)
	m.Package += ".api"
	g.kotlin(dir, "commonMain", m.Name+"Dto", "dto", m)
	m.Name += "Api"
	g.component(m, "api")
}
