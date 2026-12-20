package kore

import (
	"fmt"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
)

const materialTheme = "androidx.compose.material3.MaterialTheme"
const themeAnnotation = "com.keltam.kore.KoreTheme"

// Allow only annotations and modifiers between @KoreTheme and the function.
func themeFunction(code string) *regexp.Regexp {
	names := []string{regexp.QuoteMeta(themeAnnotation)}
	wildcard, shadowed := false, false
	for _, imp := range kotlinImport.FindAllStringSubmatch(code, -1) {
		switch {
		case imp[1] == "com.keltam.kore.*":
			wildcard = true
		case imp[1] == themeAnnotation:
			names = append(names, regexp.QuoteMeta(importedName(imp)))
		case importedName(imp) == "KoreTheme":
			shadowed = true
		}
	}
	if wildcard && !shadowed {
		names = append(names, "KoreTheme")
	}
	return regexp.MustCompile(`@(?:` + strings.Join(names, "|") + `)\b\s*(?:\(\s*\)\s*)?` +
		`(?:@[\w.]+\s*(?:\((?:[^()]|\([^()]*\))*\)\s*)?|(?:public|inline|actual|expect|internal|private)\s+)*` +
		`fun\s+([\pL_][\pL\pN_]*)\s*\(`)
}

func (g *generator) projectTheme() string {
	theme := materialTheme
	var files []string
	g.scanCommonMainKotlin(".", func(file, body string) {
		if !strings.Contains(body, "KoreTheme") {
			return
		}
		code := kotlinCode(body)
		for _, match := range themeFunction(code).FindAllStringSubmatch(code, -1) {
			theme = match[1]
			if pkg := kotlinPackage.FindStringSubmatch(code); pkg != nil {
				theme = pkg[1] + "." + theme
			}
			files = append(files, file)
		}
	})
	if g.err == nil && len(files) > 1 {
		g.err = fmt.Errorf("Multiple @KoreTheme declarations: %s", strings.Join(files, ", "))
	}
	if g.err == nil && len(files) == 1 {
		g.themeProject, g.err = g.themeModule(files[0])
	}
	return theme
}

func projectPath(dir string) string {
	return ":" + strings.ReplaceAll(dir, "/", ":")
}

func (g *generator) themeModule(file string) (string, error) {
	for dir := path.Dir(file); dir != "."; dir = path.Dir(dir) {
		info, err := os.Stat(filepath.Join(g.root, dir, "build.gradle.kts"))
		if os.IsNotExist(err) {
			continue
		}
		if err != nil {
			return "", err
		}
		if !info.Mode().IsRegular() {
			return "", fmt.Errorf("%s/build.gradle.kts must be a regular file", dir)
		}
		id := projectPath(dir)
		if id != ":core:design" {
			ok, err := g.isDesignModule(dir, id)
			if err != nil {
				return "", err
			}
			if !ok {
				return "", fmt.Errorf("@KoreTheme must be in a design module (%s). Move it to :core:design or declare kore { design() } or kore { layer(KoreLayer.Design) } in its module.", file)
			}
		}
		entry := g.editable(settings, "include("+kotlinString(id)+")")
		if entry == nil {
			return "", g.err
		}
		if !includesProject(string(entry.data), id) {
			return "", fmt.Errorf("@KoreTheme module %s is missing from %s: add include(%s)", id, settings, kotlinString(id))
		}
		return id, nil
	}
	return "", fmt.Errorf("could not find a module with build.gradle.kts for @KoreTheme in %s", file)
}

var koreBlock = regexp.MustCompile(`\bkore\s*\{`)
var designCall = regexp.MustCompile(`(?:^|[\s;{}])(?:design\s*\(\s*\)|layer\s*\(\s*(?:com\.keltam\.kore\.gradle\.)?KoreLayer\.Design\s*\))`)

func (g *generator) isDesignModule(dir, id string) (bool, error) {
	props, err := os.ReadFile(filepath.Join(g.root, "gradle.properties"))
	if err != nil && !os.IsNotExist(err) {
		return false, err
	}
	var modules string
	for line := range strings.SplitSeq(string(props), "\n") {
		key, value, ok := strings.Cut(line, "=")
		if ok && strings.TrimSpace(key) == "kore.designModules" {
			modules = strings.TrimSpace(value)
		}
	}
	for module := range strings.SplitSeq(modules, ",") {
		if strings.TrimSpace(module) == id {
			return true, nil
		}
	}
	build, err := os.ReadFile(filepath.Join(g.root, dir, "build.gradle.kts"))
	if err != nil {
		return false, err
	}
	code := kotlinCode(string(build))
	for _, match := range koreBlock.FindAllStringIndex(code, -1) {
		start := match[1]
		if end := blockEnd(code, start); end >= 0 && designCall.MatchString(code[start:end]) {
			return true, nil
		}
	}
	return false, nil
}

// start points just past the opening brace.
func blockEnd(code string, start int) int {
	depth := 1
	for i, ch := range code[start:] {
		switch ch {
		case '{':
			depth++
		case '}':
			depth--
			if depth == 0 {
				return start + i
			}
		}
	}
	return -1
}

// Preserve the project's literal without treating comments or examples as code.
func projectCode(body, id string) string {
	literal := kotlinString(id)
	return kotlinNonCode.ReplaceAllStringFunc(body, func(match string) string {
		if match == literal {
			return match
		}
		return kotlinCode(match)
	})
}

func includesProject(body, id string) bool {
	include := regexp.MustCompile(`\binclude\s*\(\s*(?:,\s*)*` + regexp.QuoteMeta(kotlinString(id)) + `\s*[,)]`)
	return include.MatchString(projectCode(body, id))
}

func (g *generator) ensureThemeDependency(dir string) {
	id := g.themeProject
	if id == "" || id == projectPath(dir) {
		return
	}
	file := dir + "/build.gradle.kts"
	entry := g.editable(file, "commonMain.dependencies")
	if entry == nil {
		return
	}
	body := string(entry.data)
	code := projectCode(body, id)
	start, err := commonMainStart(file, code)
	if err != nil {
		g.err = err
		return
	}
	end := blockEnd(code, start)
	if end < 0 {
		g.err = fmt.Errorf("missing closing brace for commonMain.dependencies in %s", file)
		return
	}
	literal := kotlinString(id)
	declared := regexp.MustCompile(`\b(?:api|implementation)\s*\(\s*project\s*\(\s*` + regexp.QuoteMeta(literal) + `\s*\)\s*\)`)
	if declared.MatchString(code[start:end]) {
		return
	}
	lines := strings.Split(body, "\n")
	line := strings.Count(code[:start], "\n")
	indent := lines[line][:len(lines[line])-len(strings.TrimLeft(lines[line], " \t"))]
	dependency := indent + "    implementation(project(" + literal + "))"
	if strings.HasSuffix(lines[line], "\r") {
		dependency += "\r"
	}
	entry.data = []byte(strings.Join(slices.Insert(lines, line+1, dependency), "\n"))
	g.changes[file] = entry
}
