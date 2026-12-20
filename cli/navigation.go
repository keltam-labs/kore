package kore

import (
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"regexp"
	"strings"
)

const routes = "navigation/routes"
const navigationPackage = "com.keltam.kore.navigation"

func (g *generator) routesPackage() string {
	return g.cfg.BasePackage + ".navigation.routes"
}

type navigationImports struct {
	Fixed   string
	aliases map[string]string
	used    map[string]bool
}

// Reserva los nombres de los imports que realmente emite la plantilla, incluidos los opcionales.
func (m model) NavigationImports(kind string) (*navigationImports, error) {
	var fixed strings.Builder
	if err := templates.ExecuteTemplate(&fixed, kind+"-imports", m); err != nil {
		return nil, err
	}
	imports := &navigationImports{Fixed: fixed.String(), aliases: map[string]string{}, used: map[string]bool{}}
	for _, match := range kotlinImport.FindAllStringSubmatch(imports.Fixed, -1) {
		imports.used[shortName(match[1])] = true
	}
	if kind == "screen" {
		imports.used["UiIntent"] = true
		imports.used["UiState"] = true
		for _, suffix := range []string{"Screen", "ScreenPreview", "Tags", "ViewModel", "UiIntent", "UiState"} {
			imports.used[m.Name+suffix] = true
		}
	} else {
		imports.used[m.Name] = true
	}
	return imports, nil
}

func (i *navigationImports) Add(path, suffix string) string {
	name := shortName(path)
	if !i.used[name] {
		i.used[name] = true
		return "import " + path
	}
	alias := name + suffix
	for n := 2; i.used[alias]; n++ {
		alias = fmt.Sprintf("%s%s%d", name, suffix, n)
	}
	i.used[alias] = true
	i.aliases[path] = alias
	return "import " + path + " as " + alias
}

func (i *navigationImports) Alias(path string) string {
	return i.aliases[path]
}

func (g *generator) graph(name, shell, host string) {
	m := g.model("", "", name)
	m.Package, m.Shell, m.Host = g.routesPackage(), shell, host
	g.kotlin(routes, "commonMain", name, "graph", m)
}

func (g *generator) shell(name string) {
	m := g.model("", "", name)
	m.Package = g.routesPackage()
	g.kotlin(routes, "commonMain", name, "shell-key", m)
	m.Package = g.cfg.BasePackage
	g.kotlin(app, "commonMain", name+"Frame", "shell", m)
}

// Se ocultan comentarios y literales para que sus llaves, comas y anotaciones no cuenten.
var kotlinNonCode = regexp.MustCompile(`(?s)//[^\r\n]*|/\*.*?\*/|""".*?"""|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'`)
var kotlinScope = regexp.MustCompile(`\b(object|class|interface)[ 	]+([A-Za-z_]\w*)|[{}]`)
var kotlinSupertype = regexp.MustCompile(`^\s*:\s*(?:com\.keltam\.kore\.navigation\.)?(KoreGraph|KoreShellKey|KoreHostKey)\b`)
var kotlinImport = regexp.MustCompile(`(?m)^\s*import[ 	]+([\w.]+\*?)(?:[ 	]+as[ 	]+(\w+))?[ 	]*;?[ 	]*\r?$`)
var screenAnnotation = regexp.MustCompile(`@(?:com\.keltam\.kore\.)?KoreScreen\s*\(`)
var graphArgument = regexp.MustCompile(`^\s*(?:(\w+)\s*=\s*)?(\w+(?:\s*\.\s*\w+)*)\s*::\s*class\s*$`)

func kotlinCode(body string) string {
	return kotlinNonCode.ReplaceAllStringFunc(body, func(match string) string {
		return strings.Map(func(r rune) rune {
			if r == '\n' || r == '\r' {
				return r
			}
			return ' '
		}, match)
	})
}

type routeObject struct {
	name, path, qualified, kind string
}

func (g *generator) routeObjects() []routeObject {
	var objects []routeObject
	g.scanCommonMainKotlin(routes+"/src/commonMain/kotlin", func(_ string, body string) {
		body = kotlinCode(body)
		pkg := kotlinPackage.FindStringSubmatch(body)
		if pkg == nil {
			return
		}
		scopes := map[int]string{}
		var parents []string
		for _, token := range kotlinScope.FindAllStringSubmatchIndex(body, -1) {
			switch body[token[0]] {
			case '{':
				parents = append(parents, scopes[token[0]])
			case '}':
				if len(parents) > 0 {
					parents = parents[:len(parents)-1]
				}
			default:
				name := body[token[4]:token[5]]
				header := body[token[1]:]
				kind := ""
				if match := kotlinSupertype.FindStringSubmatch(header); match != nil {
					kind = match[1]
				}
				if offset := declarationBody(header); offset >= 0 {
					scopes[token[1]+offset] = name
				}
				if body[token[2]:token[3]] == "object" {
					path := name
					for i := len(parents) - 1; i >= 0; i-- {
						if parents[i] != "" {
							path = parents[i] + "." + path
						}
					}
					objects = append(objects, routeObject{name, path, pkg[1] + "." + path, kind})
				}
			}
		}
	})
	return objects
}

// Salta la lista de supertipos y sus argumentos antes de buscar la llave del cuerpo.
var declarationHeader = regexp.MustCompile(`^\s*(?::\s*[\w.]+|,\s*[\w.]+|[({])`)

func declarationBody(header string) int {
	offset := 0
	for {
		match := declarationHeader.FindStringIndex(header[offset:])
		if match == nil {
			return -1
		}
		offset += match[1]
		switch header[offset-1] {
		case '{':
			return offset - 1
		case '(':
			depth := 1
			for depth > 0 && offset < len(header) {
				switch header[offset] {
				case '(':
					depth++
				case ')':
					depth--
				}
				offset++
			}
		}
	}
}

func (g *generator) checkNavigationName(name, kind string) error {
	switch name {
	case "KoreGraph", "KoreShellKey", "KoreHostKey", "KoreGuardKey", "KoreTransitionKey",
		"Main", "MainHost", "Fade", "SlideHorizontal", "SlideVertical", "None":
		return fmt.Errorf("el nombre %q está reservado por Kore", name)
	}
	generated := name
	if kind == "shell" && !strings.HasSuffix(name, "Shell") {
		generated += "Shell"
	}
	for _, object := range g.routeObjects() {
		if object.name == name || object.name == generated {
			return fmt.Errorf("el objeto %q ya existe en %s", object.qualified, routes)
		}
	}
	return g.err
}

func (g *generator) scanCommonMainKotlin(dir string, visit func(file, body string)) {
	if g.err != nil {
		return
	}
	root := filepath.Join(g.root, dir)
	g.err = filepath.WalkDir(root, func(file string, entry fs.DirEntry, err error) error {
		if file == root && os.IsNotExist(err) {
			return nil
		}
		if err != nil {
			return err
		}
		if file != root && entry.IsDir() {
			if strings.HasPrefix(entry.Name(), ".") {
				return fs.SkipDir
			}
			if entry.Name() == "build" {
				relative, err := filepath.Rel(g.root, file)
				if err != nil {
					return err
				}
				if !strings.Contains("/"+filepath.ToSlash(relative), "/src/") {
					return fs.SkipDir
				}
			}
		}
		if !entry.Type().IsRegular() || filepath.Ext(file) != ".kt" {
			return nil
		}
		relative, err := filepath.Rel(g.root, file)
		if err != nil {
			return err
		}
		relative = filepath.ToSlash(relative)
		if !strings.Contains("/"+relative, "/src/commonMain/kotlin/") {
			return nil
		}
		body, err := os.ReadFile(file)
		if err != nil {
			return err
		}
		visit(relative, string(body))
		return nil
	})
}

func (g *generator) navigationRef(name, kind string) string {
	if name == "" || g.err != nil {
		return ""
	}
	objects := g.routeObjects()
	if g.err != nil {
		return ""
	}
	ref, err := resolveNavigationRef(objects, name, kind)
	g.err = err
	return ref
}

func resolveNavigationRef(objects []routeObject, name, kind string) (string, error) {
	if (kind == "KoreGraph" && (name == "Main" || name == navigationPackage+".Main")) ||
		(kind == "KoreHostKey" && (name == "MainHost" || name == navigationPackage+".MainHost")) {
		return navigationPackage + "." + name[strings.LastIndex(name, ".")+1:], nil
	}
	var refs []string
	var nested bool
	for _, object := range objects {
		if object.kind != kind {
			continue
		}
		if name == object.path || name == object.qualified {
			refs = append(refs, object.qualified)
		} else if name == object.name {
			nested = true
		}
	}
	switch {
	case len(refs) == 1:
		return refs[0], nil
	case len(refs) > 1:
		return "", fmt.Errorf("%s %q es ambiguo en %s, usa el nombre calificado", kind, name, routes)
	case nested:
		return "", fmt.Errorf("%s %q está anidado en %s, usa el nombre calificado", kind, name, routes)
	default:
		return "", fmt.Errorf("no se encontró %s %q en %s", kind, name, routes)
	}
}

// Los argumentos de la anotación pueden incluir arrays y llamadas con sus propias comas.
func screenGraphName(args string) string {
	depth, start, index := 0, 0, 0
	positional := ""
	for i, r := range args {
		switch r {
		case '(', '[', '{':
			depth++
		case ')', ']', '}':
			if depth > 0 {
				depth--
				continue
			}
			if r != ')' {
				continue
			}
			fallthrough
		case ',':
			if depth != 0 {
				continue
			}
			if match := graphArgument.FindStringSubmatch(args[start:i]); match != nil {
				if match[1] == "graph" {
					return strings.Join(strings.Fields(match[2]), "")
				}
				if index == 1 && match[1] == "" {
					positional = strings.Join(strings.Fields(match[2]), "")
				}
			}
			if r == ')' {
				return positional
			}
			start, index = i+1, index+1
		}
	}
	return positional
}

func importedName(imp []string) string {
	if imp[2] != "" {
		return imp[2]
	}
	return shortName(imp[1])
}

func screenGraphRef(objects []routeObject, body, name string) (string, error) {
	head, _, _ := strings.Cut(name, ".")
	imports := kotlinImport.FindAllStringSubmatch(body, -1)
	for _, imp := range imports {
		if importedName(imp) == head {
			return resolveNavigationRef(objects, imp[1]+name[len(head):], "KoreGraph")
		}
	}
	if pkg := kotlinPackage.FindStringSubmatch(body); pkg != nil {
		if ref, err := resolveNavigationRef(objects, pkg[1]+"."+name, "KoreGraph"); err == nil {
			return ref, nil
		}
	}
	var wildcard string
	for _, imp := range imports {
		if prefix, ok := strings.CutSuffix(imp[1], "*"); ok {
			if ref, err := resolveNavigationRef(objects, prefix+name, "KoreGraph"); err == nil {
				if wildcard != "" && wildcard != ref {
					return "", fmt.Errorf("KoreGraph %q es ambiguo, usa el nombre calificado", name)
				}
				wildcard = ref
			}
		}
	}
	if wildcard != "" {
		return wildcard, nil
	}
	return resolveNavigationRef(objects, name, "KoreGraph")
}

func (g *generator) featureGraph(feature string) string {
	objects := g.routeObjects()
	const main = navigationPackage + ".Main"
	graphs := make(map[string]bool)
	var resolveErr error
	g.scanCommonMainKotlin("features/"+feature+"/ui/src/commonMain/kotlin", func(_ string, body string) {
		body = kotlinCode(body)
		for _, match := range screenAnnotation.FindAllStringIndex(body, -1) {
			graph := main
			if name := screenGraphName(body[match[1]:]); name != "" {
				ref, err := screenGraphRef(objects, body, name)
				if err != nil {
					resolveErr = err
					continue
				}
				graph = ref
			}
			graphs[graph] = true
		}
	})
	if g.err == nil {
		g.err = resolveErr
	}
	if len(graphs) == 1 {
		for graph := range graphs {
			return graph
		}
	}
	return main
}
