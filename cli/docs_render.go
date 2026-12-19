package kore

import (
	"bytes"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"maps"
	"regexp"
	"slices"
	"strings"
)

type docsEntry struct {
	ID     string          `json:"id"`
	Kind   string          `json:"kind"`
	Module string          `json:"module"`
	Title  string          `json:"title"`
	Text   string          `json:"text"`
	Links  []string        `json:"links"`
	Schema json.RawMessage `json:"schema,omitempty"`
}

type docsScreen struct {
	specScreen
	module, id string
}

type docsGraph struct {
	specGraph
	module, id string
}

type docsFeature struct {
	modules []specModule
	screens []*docsScreen
}

func docsFeatureName(module string) string {
	parts := strings.Split(strings.Trim(module, ":"), ":")
	for i, part := range parts[:len(parts)-1] {
		if part == "features" || part == "feature" {
			return parts[i+1]
		}
	}
	if module == ":" || module == "" {
		return "app"
	}
	return strings.Join(parts, ".")
}

func featureFile(feature string) string {
	// El prefijo reserva los nombres de los índices y protege los nombres de dispositivo en Windows.
	if !projectName.MatchString(strings.ReplaceAll(feature, ".", "-")) || strings.ToLower(feature) != feature {
		feature = "~" + hex.EncodeToString([]byte(feature))
	}
	return "feature-" + feature + ".md"
}

func shortName(name string) string {
	return name[strings.LastIndexByte(name, '.')+1:]
}

func oneLine(text string) string {
	return strings.Join(strings.Fields(text), " ")
}

func md(text string) string {
	return strings.NewReplacer("&", "&amp;", "<", "&lt;", ">", "&gt;", "\\", "&#92;",
		"|", "&#124;", "`", "&#96;", "*", "&#42;", "_", "&#95;", "[", "&#91;", "]", "&#93;",
		"#", "&#35;", "~", "&#126;").Replace(oneLine(text))
}

var paragraphMarker = regexp.MustCompile(`^([-+=]|[0-9]+[.)])`)

func mdParagraph(text string) string {
	text = md(text)
	if marker := paragraphMarker.FindString(text); marker != "" {
		last := len(marker) - 1
		return marker[:last] + fmt.Sprintf("&#%d;", marker[last]) + text[len(marker):]
	}
	return text
}

func mdCode(value string) string {
	value = oneLine(value)
	fence, run := "`", ""
	for _, char := range value {
		if char != '`' {
			run = ""
			continue
		}
		run += "`"
		if len(run) == len(fence) {
			fence += "`"
		}
	}
	if strings.HasPrefix(value, "`") || strings.HasSuffix(value, "`") {
		value = " " + value + " "
	}
	return fence + value + fence
}

func listedNames(names []string) string {
	if len(names) == 0 {
		return "—"
	}
	var references []string
	for _, name := range names {
		reference := md(shortName(name))
		if shortName(name) != name {
			reference += " (" + mdCode(name) + ")"
		}
		references = append(references, reference)
	}
	return strings.Join(references, ", ")
}

func listed(values []string) string {
	if len(values) == 0 {
		return "—"
	}
	var escaped []string
	for _, value := range values {
		escaped = append(escaped, md(value))
	}
	return strings.Join(escaped, ", ")
}

func byName[T any](items []T, name func(T) string) {
	slices.SortStableFunc(items, func(a, b T) int { return strings.Compare(name(a), name(b)) })
}

func renderDocs(spec specDocument, observed []observedEvent) (map[string][]byte, error) {
	var pages docsPages
	entries, err := buildDocsIndex(spec, &pages)
	if err != nil {
		return nil, err
	}
	edges := pages.edges
	for _, event := range observed {
		from := ""
		if event.From != nil {
			from = event.From.Type
		}
		edges = append(edges, docsEdge{from: from, to: event.To.Type, observed: true, label: event.Cause + " (" + event.Host + ")"})
	}
	var index, llms strings.Builder
	index.WriteString("# Documentación de Kore\n\n## Features\n\n")
	llms.WriteString("# Documentación de Kore\n\n> Pantallas, navegación y contratos de la app generados a partir del Kore spec.\n\n## Páginas\n\n- [Índice](index.md): Features y grafos de navegación.\n")
	files := make(map[string][]byte)
	for _, feature := range slices.Sorted(maps.Keys(pages.features)) {
		name := featureFile(feature)
		fmt.Fprintf(&index, "- [%s](%s)\n", md(feature), name)
		fmt.Fprintf(&llms, "- [%s](%s): Pantallas, intents y casos de uso de %s.\n", md(feature), name, md(feature))
		files[name] = renderFeature(feature, pages.features[feature], pages.graphs, pages.models)
	}
	index.WriteString("\n## Grafos\n\n")
	for _, name := range slices.Sorted(maps.Keys(pages.graphs)) {
		graph := pages.graphs[name]
		fmt.Fprintf(&index, "### %s\n\n%s\n\n", md(shortName(name)), mdCode(name))
		fmt.Fprintf(&index, "- Shell: %s\n- Guards: %s\n- Host: %s\n- Host compacto: %s\n- Transición: %s\n\n",
			listedNames(nonempty(graph.Shell)), listedNames(graph.Guards), listed(nonempty(graph.Host)),
			listed(nonempty(graph.CompactHost)), listed(nonempty(graph.Transition)))
	}
	index.WriteString("## Navegación general\n\n")
	index.WriteString(renderDiagram("", pages.serialRoutes, edges))
	for _, name := range slices.Sorted(maps.Keys(pages.graphs)) {
		fmt.Fprintf(&index, "\n### Flujo de %s\n\n%s\n\n", md(shortName(name)), mdCode(name))
		index.WriteString(renderDiagram(name, pages.serialRoutes, edges))
	}

	jsonl, err := encodeDocsIndex(entries)
	if err != nil {
		return nil, err
	}
	files["index.md"], files["llms.txt"], files["index.jsonl"] = []byte(index.String()), []byte(llms.String()), jsonl
	return files, nil
}

func encodeDocsIndex(entries []docsEntry) ([]byte, error) {
	var jsonl bytes.Buffer
	encoder := json.NewEncoder(&jsonl)
	encoder.SetEscapeHTML(false)
	for _, entry := range entries {
		if err := encoder.Encode(entry); err != nil {
			return nil, err
		}
	}
	return jsonl.Bytes(), nil
}

func nonempty(text string) []string {
	if text == "" {
		return nil
	}
	return []string{text}
}

func docsText(text, fallback string) string {
	if s := oneLine(text); s != "" {
		return s
	}
	return fallback
}

func graphText(graph docsGraph) string {
	text := fmt.Sprintf("El grafo %s agrupa destinos de navegación.", graph.Name)
	if graph.Shell != "" {
		text += fmt.Sprintf(" Usa la Shell %s.", graph.Shell)
	}
	if len(graph.Guards) > 0 {
		text += fmt.Sprintf(" Aplica los guards %s.", strings.Join(graph.Guards, ", "))
	}
	return text
}

func useCaseParams(params []specField) string {
	if len(params) == 0 {
		return "ningún parámetro"
	}
	var parts []string
	for _, param := range params {
		parts = append(parts, param.Name+" de tipo "+param.Type)
	}
	return strings.Join(parts, ", ")
}

func renderFeature(name string, feature *docsFeature, graphs map[string]docsGraph, models map[string]specViewModel) []byte {
	var out strings.Builder
	fmt.Fprintf(&out, "# %s\n", md(name))
	byName(feature.screens, func(s *docsScreen) string { return s.Route.Name })
	for _, s := range feature.screens {
		fmt.Fprintf(&out, "\n## %s\n\n%s\n\n", md(shortName(s.Route.Name)), mdCode(s.Route.Name))
		if s.Description != "" {
			fmt.Fprintf(&out, "%s\n\n", mdParagraph(s.Description))
		}
		graph := graphs[s.Graph]
		shell := graph.Shell
		if s.Kind != "Screen" {
			shell = ""
		}
		if s.Shell != nil {
			shell = ""
			_ = json.Unmarshal(s.Shell, &shell)
		}
		guards := s.Guards
		if guards == nil {
			guards = graph.Guards
		}
		transition := s.Transition
		if transition == "" && s.Kind == "Screen" {
			transition = graph.Transition
		}
		if s.Route.Type != s.Route.Name {
			fmt.Fprintf(&out, "- Ruta serializada: %s\n", mdCode(s.Route.Type))
		}
		fmt.Fprintf(&out, "- Tipo: %s\n- Grafo: %s\n- Shell: %s\n- Guards: %s\n- Transición: %s\n- Deep link: %s\n",
			md(s.Kind), listedNames(nonempty(s.Graph)), listedNames(nonempty(shell)), listedNames(guards),
			listed(nonempty(transition)), listed(nonempty(s.DeepLink)))
		out.WriteString("\n### Argumentos\n\n")
		renderInputTable(&out, s.InputSchema)
		if model, ok := models[s.ViewModel]; ok {
			fmt.Fprintf(&out, "\n### Estado de %s\n\n", md(model.Name))
			renderFields(&out, model.UiState.Fields)
		}
	}
	for _, module := range feature.modules {
		byName(module.ViewModels, func(vm specViewModel) string { return vm.Name })
		for _, model := range module.ViewModels {
			fmt.Fprintf(&out, "\n## Intents de %s\n\n", md(model.Name))
			if model.Description != "" {
				fmt.Fprintf(&out, "%s\n\n", mdParagraph(model.Description))
			}
			byName(model.Intents, func(intent specIntent) string { return intent.Type })
			for _, intent := range model.Intents {
				fmt.Fprintf(&out, "### %s\n\n%s\n\n", md(shortName(intent.Name)), mdCode(intent.Name))
				if intent.Description != "" {
					fmt.Fprintf(&out, "%s\n\n", mdParagraph(intent.Description))
				}
				var targets []string
				for _, target := range intent.Action.NavigatesTo {
					targets = append(targets, target.Name)
				}
				if intent.Type != intent.Name {
					fmt.Fprintf(&out, "- Tipo serializado: %s\n", mdCode(intent.Type))
				}
				fmt.Fprintf(&out, "- Acción: %s\n", md(intent.Action.Name))
				if intent.Action.Description != "" {
					fmt.Fprintf(&out, "- Descripción de la acción: %s\n", md(intent.Action.Description))
				}
				fmt.Fprintf(&out, "- Destinos declarados: %s\n- Resultados: %s\n\n", listedNames(targets), listed(intent.Action.ReturnsResult))
				renderInputTable(&out, intent.InputSchema)
				out.WriteByte('\n')
			}
		}
		byName(module.UseCases, func(uc specUseCase) string { return uc.Name })
		for _, uc := range module.UseCases {
			fmt.Fprintf(&out, "\n## Caso de uso %s\n\nDevuelve %s.\n\n", md(uc.Name), md(uc.Result))
			renderFields(&out, uc.Params)
		}
	}
	return []byte(strings.TrimRight(out.String(), "\n") + "\n")
}

func renderFields(out *strings.Builder, fields []specField) {
	if len(fields) == 0 {
		out.WriteString("Sin campos.\n")
		return
	}
	out.WriteString("| Campo | Tipo Kotlin | Descripción |\n| --- | --- | --- |\n")
	for _, field := range fields {
		fmt.Fprintf(out, "| %s | %s | %s |\n", md(field.Name), md(field.Type), md(field.Description))
	}
}

func renderInputTable(out *strings.Builder, schema json.RawMessage) {
	var input struct {
		Properties map[string]json.RawMessage
		Required   []string
	}
	_ = json.Unmarshal(schema, &input)
	if len(input.Properties) == 0 {
		out.WriteString("Sin argumentos.\n")
		return
	}
	out.WriteString("| Campo | Tipo o restricción JSON | Obligatorio | Descripción |\n| --- | --- | --- | --- |\n")
	for _, key := range slices.Sorted(maps.Keys(input.Properties)) {
		var property map[string]json.RawMessage
		raw := input.Properties[key]
		_ = json.Unmarshal(raw, &property)
		var description string
		_ = json.Unmarshal(property["description"], &description)
		display := string(raw)
		// Conserva las restricciones junto al tipo, incluso cuando el campo usa referencias o variantes.
		if property != nil {
			delete(property, "description")
			if len(property) == 1 && property["type"] != nil {
				display = strings.Trim(string(property["type"]), `"`)
			} else {
				compact, _ := json.Marshal(property)
				display = string(compact)
			}
		}
		required := "No"
		if slices.Contains(input.Required, key) {
			required = "Sí"
		}
		fmt.Fprintf(out, "| %s | %s | %s | %s |\n", md(key), md(display), required, md(description))
	}
}
