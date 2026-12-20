package kore

import (
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
)

var kotlinPackage = regexp.MustCompile(`(?m)^\s*package\s+([A-Za-z_][A-Za-z0-9_.]*)\s*;?\s*$`)
var kotlinAnnotation = regexp.MustCompile(`@(?:[A-Za-z_][A-Za-z0-9_]*\.)*([A-Za-z_][A-Za-z0-9_]*)`)
var recipe = regexp.MustCompile(`(?m)^// kore:test (.+)$`)

// Busca una declaración anotada de nivel superior. Las firmas y los constructores
// pertenecen al proyecto del usuario; solo las plantillas de Kore tienen una receta de prueba.
func (g *generator) existingTest(feature, name string) {
	declaration := regexp.MustCompile(`(?m)^[ \t]*((?:@[\w.]+(?:\((?:[^()"']|"(?:\\.|[^"\\])*"|\([^()]*\))*\))?[ \t\r\n]+)+)(?:(?:public|internal|data|sealed|enum|abstract|open|final|value|fun|expect|actual)[ \t]+)*(?:class|interface|object)[ \t]+` + name + `\b`)
	var found bool
	for _, layer := range []string{"domain", "data", "ui"} {
		dir := filepath.Join(g.root, "features", feature, layer, "src", "commonMain", "kotlin")
		if err := filepath.WalkDir(dir, func(file string, entry fs.DirEntry, err error) error {
			if err != nil {
				if file == dir && os.IsNotExist(err) {
					return nil
				}
				return err
			}
			if entry.IsDir() || entry.Type()&os.ModeSymlink != 0 || filepath.Ext(file) != ".kt" {
				return nil
			}
			source, err := os.ReadFile(file)
			if err != nil {
				return err
			}
			match := declaration.FindSubmatch(source)
			if match == nil {
				return nil
			}
			kind := testKind(match[1])
			if kind == "" {
				return nil
			}
			if found {
				return fmt.Errorf("hay más de una clase anotada con el nombre %s", name)
			}
			pkg := kotlinPackage.FindSubmatch(source)
			if pkg == nil {
				return fmt.Errorf("declara un paquete para %s en %s", name, file)
			}
			found = true
			m := g.model(feature, layer, name)
			m.Package = string(pkg[1])
			recipeMatch := recipe.FindSubmatch(source)
			if recipeMatch == nil {
				m.Description = kind
				g.test(m, name, "existing-test")
				return nil
			}
			flags := strings.Fields(string(recipeMatch[1]))
			if kind == "datasource" && len(flags) > 0 && flags[0] == "api" {
				kind = "api"
			}
			if len(flags) == 0 || flags[0] != kind {
				m.Description = kind
				g.test(m, name, "existing-test")
				return nil
			}
			m.Example = slices.Contains(flags, "example")
			m.Params = slices.Contains(flags, "params")
			m.Result = slices.Contains(flags, "result")
			switch kind {
			case "api":
				g.apiTest(m)
				return nil
			case "viewmodel":
				m.Name = strings.TrimSuffix(name, "ViewModel")
			case "repository":
				m.Name = strings.TrimSuffix(name, "RepositoryImpl")
			}
			// Las recetas anteriores a los mocks no disponen de los nuevos constructores ni builders.
			template := kind + "-test"
			if !slices.Contains(flags, "v2") && (kind == "repository" || kind == "usecase" || kind == "viewmodel" && m.Example) {
				template = "legacy-" + template
			}
			g.test(m, name, template)
			return nil
		}); err != nil {
			g.err = fmt.Errorf("no se pudo buscar el componente %s: %w", name, err)
			return
		}
	}
	if !found {
		g.err = fmt.Errorf("no se encontró %s con una anotación compatible en el código commonMain de %s", name, feature)
	}
}

func testKind(annotations []byte) string {
	for _, annotation := range kotlinAnnotation.FindAllSubmatch(annotations, -1) {
		switch string(annotation[1]) {
		case "KoreModel":
			return "viewmodel"
		case "UseCase":
			return "usecase"
		case "Repository":
			return "repository"
		case "RemoteDS", "LocalDS", "DataSource":
			return "datasource"
		}
	}
	return ""
}
