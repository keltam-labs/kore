package kore

import (
	"fmt"
	"maps"
	"slices"
)

// docsPages reúne los datos que solo necesita el renderizado de páginas y diagramas.
type docsPages struct {
	features     map[string]*docsFeature
	graphs       map[string]docsGraph
	models       map[string]specViewModel
	serialRoutes map[string]*docsScreen
	edges        []docsEdge
}

// buildDocsIndex también prepara las páginas cuando se pide la documentación completa.
func buildDocsIndex(spec specDocument, pages *docsPages) ([]docsEntry, error) {
	spec.Modules = slices.Clone(spec.Modules)
	byName(spec.Modules, func(m specModule) string { return m.ID })
	features := make(map[string]*docsFeature)
	graphs := make(map[string]docsGraph)
	models := make(map[string]specViewModel)
	screens := make(map[string]*docsScreen)
	serialRoutes := make(map[string]*docsScreen)
	modelScreens := make(map[string][]*docsScreen)
	for _, module := range spec.Modules {
		if pages != nil {
			for _, vm := range module.ViewModels {
				models[vm.Name] = vm
			}
		}
		for _, graph := range module.Graphs {
			if _, exists := graphs[graph.Name]; !exists {
				graphs[graph.Name] = docsGraph{graph, module.ID, "graph:" + graph.Name}
			}
		}
	}
	for _, module := range spec.Modules {
		feature := docsFeatureName(module.ID)
		if len(module.Screens)+len(module.ViewModels)+len(module.UseCases) == 0 {
			continue
		}
		if features[feature] == nil {
			features[feature] = &docsFeature{}
		}
		f := features[feature]
		f.modules = append(f.modules, module)
		for _, screen := range module.Screens {
			s := &docsScreen{screen, module.ID, "screen:" + screen.Route.Name}
			if screens[screen.Route.Name] != nil || serialRoutes[screen.Route.Type] != nil {
				return nil, fmt.Errorf("ruta duplicada en el spec: %s (%s)", screen.Route.Name, screen.Route.Type)
			}
			if pages != nil {
				f.screens = append(f.screens, s)
			}
			screens[screen.Route.Name] = s
			serialRoutes[screen.Route.Type] = s
			modelScreens[screen.ViewModel] = append(modelScreens[screen.ViewModel], s)
			if _, exists := graphs[screen.Graph]; !exists {
				graphs[screen.Graph] = docsGraph{specGraph: specGraph{Name: screen.Graph}, module: module.ID, id: "graph:" + screen.Graph}
			}
		}
	}

	var entries []docsEntry
	screenActions := make(map[string][]string)
	for _, feature := range slices.Sorted(maps.Keys(features)) {
		f := features[feature]
		for _, module := range f.modules {
			for _, model := range module.ViewModels {
				for _, intent := range model.Intents {
					action := intent.Action
					id := "action:" + model.Name + "." + action.Name + ":" + intent.Name
					text := docsText(action.Description, fmt.Sprintf("%s ejecuta la acción %s.", model.Name, action.Name))
					text += fmt.Sprintf(" Atiende el intent %s.", intent.Name)
					if intent.Description != "" && oneLine(intent.Description) != oneLine(action.Description) {
						text += " " + oneLine(intent.Description)
					}
					entry := docsEntry{ID: id, Kind: "action", Module: module.ID, Title: action.Name,
						Text: text, Schema: intent.InputSchema}
					for _, from := range modelScreens[model.Name] {
						screenActions[from.id] = append(screenActions[from.id], id)
						entry.Links = append(entry.Links, from.id)
						if pages != nil {
							for _, target := range action.NavigatesTo {
								pages.edges = append(pages.edges, docsEdge{from: from.Route.Type, to: target.Type, label: action.Name})
							}
						}
					}
					for _, target := range action.NavigatesTo {
						if pages != nil && len(modelScreens[model.Name]) == 0 {
							pages.edges = append(pages.edges, docsEdge{from: model.Name, to: target.Type, label: action.Name, fromModel: true})
						}
						if screen := screens[target.Name]; screen != nil {
							entry.Links = append(entry.Links, screen.id)
						}
					}
					entries = append(entries, entry)
				}
			}
			for _, uc := range module.UseCases {
				entries = append(entries, docsEntry{
					ID: "usecase:" + uc.Name, Kind: "usecase", Module: module.ID,
					Title: shortName(uc.Name), Text: fmt.Sprintf("El caso de uso %s recibe %s y devuelve %s.",
						shortName(uc.Name), useCaseParams(uc.Params), uc.Result),
				})
			}
		}
	}
	graphScreens := make(map[string][]string)
	for _, s := range screens {
		graph := graphs[s.Graph]
		graphScreens[s.Graph] = append(graphScreens[s.Graph], s.id)
		links := append([]string{graph.id}, screenActions[s.id]...)
		entries = append(entries, docsEntry{ID: s.id, Kind: "screen", Module: s.module, Title: shortName(s.Route.Name),
			Text:  docsText(s.Description, fmt.Sprintf("La ruta %s abre un destino de tipo %s en el grafo %s.", s.Route.Name, s.Kind, s.Graph)),
			Links: links, Schema: s.InputSchema})
	}

	for name, graph := range graphs {
		entries = append(entries, docsEntry{ID: graph.id, Kind: "graph", Module: graph.module, Title: shortName(name),
			Text: graphText(graph), Links: graphScreens[name]})
	}
	byName(entries, func(entry docsEntry) string { return entry.ID })
	for i := range entries {
		entry := &entries[i]
		slices.Sort(entry.Links)
		entry.Links = slices.Compact(entry.Links)
		if entry.Links == nil {
			entry.Links = []string{}
		}
	}
	if pages != nil {
		pages.features, pages.graphs, pages.models, pages.serialRoutes = features, graphs, models, serialRoutes
	}
	return entries, nil
}
