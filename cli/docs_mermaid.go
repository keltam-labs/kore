package kore

import (
	"fmt"
	"maps"
	"slices"
	"strings"
)

type docsEdge struct {
	from, to, label     string
	observed, fromModel bool
}

func (e docsEdge) sourceNode() string {
	if e.fromModel {
		return "model:" + e.from
	}
	return "route:" + e.from
}

func renderDiagram(graph string, screens map[string]*docsScreen, edges []docsEdge) string {
	nodes := make(map[string]string)
	for serial, screen := range screens {
		if graph == "" || screen.Graph == graph {
			nodes["route:"+serial] = shortName(screen.Route.Name)
		}
	}
	var selected []docsEdge
	seen := make(map[docsEdge]bool)
	for _, edge := range edges {
		from, to := screens[edge.from], screens[edge.to]
		if graph != "" && (edge.fromModel || from == nil || from.Graph != graph) && (to == nil || to.Graph != graph) {
			continue
		}
		if seen[edge] {
			continue
		}
		seen[edge] = true
		selected = append(selected, edge)
		if edge.fromModel {
			nodes[edge.sourceNode()] = edge.from
		} else {
			nodes[edge.sourceNode()] = routeNodeLabel(edge.from, from)
		}
		nodes["route:"+edge.to] = routeNodeLabel(edge.to, to)
	}
	if len(nodes) == 0 {
		return "No destinations.\n"
	}
	var out strings.Builder
	out.WriteString("```mermaid\nflowchart LR\n")
	ids := make(map[string]int, len(nodes))
	for id, key := range slices.Sorted(maps.Keys(nodes)) {
		ids[key] = id
		fmt.Fprintf(&out, "  n%d[\"%s\"]\n", id, mermaidLabel(nodes[key]))
	}
	slices.SortFunc(selected, func(a, b docsEdge) int {
		if c := strings.Compare(a.sourceNode(), b.sourceNode()); c != 0 {
			return c
		}
		if c := strings.Compare(a.to, b.to); c != 0 {
			return c
		}
		if a.observed != b.observed {
			if a.observed {
				return 1
			}
			return -1
		}
		return strings.Compare(a.label, b.label)
	})
	for _, edge := range selected {
		arrow := " --> "
		if edge.observed {
			arrow = " -.-> "
		}
		fmt.Fprintf(&out, "  n%d%s|\"%s\"| n%d\n", ids[edge.sourceNode()], arrow, mermaidLabel(edge.label), ids["route:"+edge.to])
	}
	out.WriteString("```\n")
	return out.String()
}

func routeNodeLabel(serial string, screen *docsScreen) string {
	if screen != nil {
		return shortName(screen.Route.Name)
	}
	if serial == "" {
		return "Start"
	}
	return serial
}

func mermaidLabel(label string) string {
	return strings.NewReplacer("#", "#35;", "\"", "#quot;", "|", "#124;", "<", "#60;", ">", "#62;",
		"&", "#38;", "`", "#96;", "\\", "#92;").Replace(oneLine(label))
}
