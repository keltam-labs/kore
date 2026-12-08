package kore

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/modelcontextprotocol/go-sdk/mcp"
)

func runMCP(o options, cwd string, stdout, stderr io.Writer) error {
	if err := o.validate(1, "dir"); err != nil {
		return err
	}
	for _, flag := range []string{"dry-run", "json", "force"} {
		if o.has(flag) {
			return fmt.Errorf("--%s no corresponde a kore mcp", flag)
		}
	}
	root, project, err := findProject(docsPath(cwd, o.flags["dir"]))
	if err != nil {
		return err
	}
	projectID, err := bridgeProjectID(root, project.BasePackage)
	if err != nil {
		return fmt.Errorf("no se pudo identificar el proyecto MCP: %w", err)
	}
	home, err := os.UserHomeDir()
	if err != nil {
		return err
	}
	token, err := loadBridgeToken(filepath.Join(home, ".kore", "mcp"))
	if err != nil {
		return err
	}
	port := defaultMCPPort
	if project.MCP != nil && project.MCP.Port != nil {
		port = *project.MCP.Port
	}
	address := net.JoinHostPort("127.0.0.1", strconv.Itoa(port))
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	logger := log.New(stderr, "", 0)
	logMessage := func(message string) { logger.Println(message) }
	build, task := projectSpecPaths(root, project)
	bridge := &appBridge{
		ctx: ctx, projectID: projectID, key: bridgeProjectKey(token, projectID), root: root, build: build, timeout: 35 * time.Second,
		apps: make(map[string]*bridgeApp), log: logMessage,
	}
	server := newKoreMCP(bridge, task)
	httpServer := &http.Server{Handler: bridge, ReadHeaderTimeout: 5 * time.Second}
	defer httpServer.Close()
	go bridge.serveLocal(httpServer, func() (net.Listener, error) {
		return net.Listen("tcp4", address)
	}, 250*time.Millisecond)
	go startADBReverse(ctx, root, port, logMessage)
	return server.Run(ctx, &mcp.IOTransport{Reader: io.NopCloser(os.Stdin), Writer: writerWithoutClose{stdout}})
}

func (b *appBridge) serveLocal(server *http.Server, listen func() (net.Listener, error), delay time.Duration) {
	for b.ctx.Err() == nil {
		listener, err := listen()
		if err == nil {
			b.bindFailed.Store(false)
			b.log("MCP: WebSocket en " + listener.Addr().String())
			if err := server.Serve(listener); !errors.Is(err, http.ErrServerClosed) {
				b.log("MCP: terminó el listener local: " + err.Error())
			}
			return
		}
		if !b.bindFailed.Swap(true) {
			b.log("MCP: no se pudo abrir el puente local, se reintentará: " + err.Error())
		}
		timer := time.NewTimer(delay)
		select {
		case <-b.ctx.Done():
			timer.Stop()
			return
		case <-timer.C:
			delay = min(2*delay, 8*time.Second)
		}
	}
}

type writerWithoutClose struct{ io.Writer }

func (writerWithoutClose) Close() error { return nil }

const specURI = "kore://spec"

type mcpTool struct {
	name, description string
	properties        map[string]any
	required          []string
}

var stringInput = map[string]any{"type": "string"}
var objectInput = map[string]any{"type": "object"}

var appTools = []mcpTool{
	{"kore_screen", "Consulta las pantallas activas y sus intents.", nil, nil},
	{"kore_dispatch", "Ejecuta un intent de la pantalla activa del host.",
		map[string]any{"type": stringInput, "json": objectInput, "screen": stringInput, "host": stringInput}, []string{"type", "json", "screen"}},
	{"kore_navigate", "Abre un destino por nombre serial y argumentos.",
		map[string]any{"type": stringInput, "json": objectInput}, []string{"type", "json"}},
	{"kore_back", "Retrocede en el host indicado.", map[string]any{"host": stringInput}, nil},
	{"kore_history", "Consulta las últimas navegaciones del ámbito.", nil, nil},
}

func (t mcpTool) mutates() bool {
	switch t.name {
	case "kore_dispatch", "kore_navigate", "kore_back":
		return true
	default:
		return false
	}
}

func (t mcpTool) schema() map[string]any {
	properties := make(map[string]any)
	for key, value := range t.properties {
		properties[key] = value
	}
	schema := map[string]any{"type": "object", "properties": properties, "additionalProperties": false}
	if len(t.required) > 0 {
		schema["required"] = t.required
	}
	return schema
}

func (t mcpTool) appSchema(apps []*bridgeApp) map[string]any {
	schema := t.schema()
	if len(apps) == 1 {
		if _, published := apps[0].toolCatalog(t.name); published != nil {
			schema = published
		}
	}
	addAppInput(schema, t.mutates() || len(apps) > 1)
	if len(apps) <= 1 {
		return schema
	}
	var conditions []map[string]any
	for _, app := range apps {
		_, published := app.toolCatalog(t.name)
		if published == nil {
			continue
		}
		addAppInput(published, true)
		conditions = append(conditions, map[string]any{
			"if": map[string]any{
				"required":   []string{"app"},
				"properties": map[string]any{"app": map[string]any{"const": app.ID}},
			},
			"then": published,
		})
	}
	if len(conditions) > 0 {
		schema["allOf"] = conditions
	}
	return schema
}

func addAppInput(schema map[string]any, required bool) {
	properties, ok := schema["properties"].(map[string]any)
	if !ok {
		properties = make(map[string]any)
		schema["properties"] = properties
	}
	properties["app"] = stringInput
	if required {
		var names []string
		switch existing := schema["required"].(type) {
		case []string:
			names = append(names, existing...)
		case []any:
			for _, name := range existing {
				if field, ok := name.(string); ok {
					names = append(names, field)
				}
			}
		}
		schema["required"] = append(names, "app")
	}
}

func (a *bridgeApp) toolCatalog(name string) (*bridgeTool, map[string]any) {
	a.mu.Lock()
	defer a.mu.Unlock()
	for _, tool := range a.tools {
		if tool.Name == name {
			var schema map[string]any
			if json.Unmarshal(tool.InputSchema, &schema) == nil && schema["type"] == "object" {
				return &tool, schema
			}
			return &tool, nil
		}
	}
	return nil, nil
}

func newKoreMCP(bridge *appBridge, task string) *mcp.Server {
	server := mcp.NewServer(&mcp.Implementation{Name: "kore", Version: version}, nil)
	var cache sync.Mutex
	var specFile, indexFile projectFile
	var specBytes json.RawMessage
	var indexEntries []docsEntry
	diskSpec := func(refresh bool) (json.RawMessage, error) {
		if !refresh && specFile.current() {
			return specBytes, nil
		}
		if indexFile == specFile {
			indexFile = projectFile{}
		}
		specFile = projectFile{}
		path, err := projectSpecPath(bridge.root, bridge.build, task)
		if err != nil {
			return nil, err
		}
		file, err := statProjectFile(path)
		if err != nil {
			return nil, err
		}
		data, err := os.ReadFile(path)
		if err != nil {
			return nil, err
		}
		if _, err := readSpec(data); err != nil {
			return nil, fmt.Errorf("spec inválido: %w", err)
		}
		specFile, specBytes = file, data
		return data, nil
	}
	spec := func(id string, refresh bool) (json.RawMessage, error) {
		if id != "" || len(bridge.listApps()) != 0 {
			if err := bridge.unavailable(); err != nil {
				return nil, err
			}
			app, err := bridge.selectApp(id)
			if err != nil {
				return nil, err
			}
			app.mu.Lock()
			defer app.mu.Unlock()
			if app.specErr != nil {
				return nil, app.specErr
			}
			if len(app.spec) == 0 {
				return nil, errors.New("la app aún no publicó su spec")
			}
			return app.spec, nil
		}
		cache.Lock()
		defer cache.Unlock()
		return diskSpec(refresh)
	}
	add := func(tool mcpTool, schema map[string]any, call func(context.Context, map[string]json.RawMessage) (any, error)) {
		if schema == nil {
			schema = tool.schema()
		}
		server.AddTool(&mcp.Tool{Name: tool.name, Description: tool.description, InputSchema: schema},
			func(ctx context.Context, request *mcp.CallToolRequest) (*mcp.CallToolResult, error) {
				args := make(map[string]json.RawMessage)
				if len(request.Params.Arguments) > 0 {
					if err := json.Unmarshal(request.Params.Arguments, &args); err != nil {
						return mcpResult(nil, err), nil
					}
				}
				value, err := call(ctx, args)
				return mcpResult(value, err), nil
			})
	}
	var refresh sync.Mutex
	bridge.changed = func() {
		refresh.Lock()
		defer refresh.Unlock()
		apps := bridge.listApps()
		for _, tool := range appTools {
			schema := tool.appSchema(apps)
			for _, app := range apps {
				if published, _ := app.toolCatalog(tool.name); published != nil && published.Description != "" {
					tool.description = published.Description
					break
				}
			}
			add(tool, schema, func(ctx context.Context, args map[string]json.RawMessage) (any, error) {
				if err := bridge.unavailable(); err != nil {
					return nil, err
				}
				id, err := mcpString(args, "app")
				if err != nil {
					return nil, err
				}
				if tool.mutates() && id == "" {
					return nil, errors.New("app es obligatorio para esta herramienta, consulta kore_screen")
				}
				app, err := bridge.selectApp(id)
				if err != nil {
					return nil, err
				}
				if published, _ := app.toolCatalog(tool.name); published == nil {
					return nil, &bridgeError{"forbidden", "la app " + app.ID + " no ofrece " + tool.name}
				}
				delete(args, "app")
				if args == nil {
					args = make(map[string]json.RawMessage)
				}
				payload, err := json.Marshal(args)
				if err != nil {
					return nil, err
				}
				result, err := bridge.call(ctx, app, tool.name, payload)
				if err != nil || tool.name != "kore_screen" {
					return result, err
				}
				var screen map[string]json.RawMessage
				if err := json.Unmarshal(result, &screen); err != nil || screen == nil {
					return nil, errors.New("respuesta inválida de kore_screen")
				}
				screen["app"], _ = json.Marshal(app.ID)
				return screen, nil
			})
		}
		tool := mcpTool{name: "kore_spec", description: "Consulta el Kore spec de la app o el proyecto.", properties: map[string]any{"refresh": booleanInput}}
		add(tool, tool.appSchema(apps),
			func(_ context.Context, args map[string]json.RawMessage) (any, error) {
				id, err := mcpString(args, "app")
				if err != nil {
					return nil, err
				}
				refresh, err := mcpRefresh(args)
				if err != nil {
					return nil, err
				}
				return spec(id, refresh)
			})
	}
	bridge.changed()
	add(mcpTool{name: "kore_apps", description: "Lista las sesiones de apps conectadas."}, nil,
		func(context.Context, map[string]json.RawMessage) (any, error) {
			if err := bridge.unavailable(); err != nil {
				return nil, err
			}
			return bridge.listApps(), nil
		})
	projectIndex := func(refresh bool) ([]docsEntry, error) {
		path := filepath.Join(bridge.root, "docs", "kore", "index.jsonl")
		file, err := statProjectFile(path)
		fromSpec := errors.Is(err, os.ErrNotExist)
		var data []byte
		cache.Lock()
		defer cache.Unlock()
		if fromSpec {
			if _, err := diskSpec(refresh); err != nil {
				return nil, err
			}
			file = specFile
			err = nil
		} else if err != nil {
			return nil, err
		}
		if !refresh && file == indexFile {
			return indexEntries, nil
		}
		if fromSpec {
			doc, err := readSpec(specBytes)
			if err != nil {
				return nil, err
			}
			files, err := renderDocs(doc, nil)
			if err != nil {
				return nil, err
			}
			data = files["index.jsonl"]
		} else {
			data, err = os.ReadFile(path)
		}
		if err != nil {
			return nil, err
		}
		entries, err := readProjectIndex(data)
		if err == nil {
			indexFile, indexEntries = file, entries
		}
		return entries, err
	}
	for _, tool := range []mcpTool{
		{"kore_find", "Busca en el índice del proyecto.", map[string]any{"query": stringInput, "refresh": booleanInput}, []string{"query"}},
		{"kore_explain", "Lee una entrada del índice por ID.", map[string]any{"id": stringInput}, []string{"id"}},
	} {
		add(tool, nil, func(_ context.Context, args map[string]json.RawMessage) (any, error) {
			key := tool.required[0]
			value, err := mcpString(args, key)
			if err != nil {
				return nil, err
			}
			if strings.TrimSpace(value) == "" {
				return nil, fmt.Errorf("%s es obligatorio", key)
			}
			refresh, err := mcpRefresh(args)
			if err != nil {
				return nil, err
			}
			entries, err := projectIndex(refresh)
			if err != nil {
				return nil, err
			}
			if key == "id" {
				for _, entry := range entries {
					if entry.ID == value {
						return entry, nil
					}
				}
				return nil, fmt.Errorf("entrada desconocida: %s", value)
			}
			matches := make([]docsEntry, 0)
			query := strings.ToLower(strings.TrimSpace(value))
			for _, entry := range entries {
				if strings.Contains(strings.ToLower(entry.ID+" "+entry.Title+" "+entry.Text), query) {
					matches = append(matches, entry)
				}
			}
			return matches, nil
		})
	}
	server.AddResource(&mcp.Resource{URI: specURI, Name: "Kore spec", MIMEType: "application/json"},
		func(context.Context, *mcp.ReadResourceRequest) (*mcp.ReadResourceResult, error) {
			cache.Lock()
			defer cache.Unlock()
			data, err := diskSpec(false)
			if err != nil {
				return nil, err
			}
			return &mcp.ReadResourceResult{Contents: []*mcp.ResourceContents{
				{URI: specURI, MIMEType: "application/json", Text: string(data)},
			}}, nil
		})
	return server
}

type projectFile struct {
	path     string
	modified time.Time
	size     int64
}

func statProjectFile(path string) (projectFile, error) {
	info, err := os.Stat(path)
	if err != nil {
		return projectFile{}, err
	}
	return projectFile{path, info.ModTime(), info.Size()}, nil
}

func (file projectFile) current() bool {
	current, err := statProjectFile(file.path)
	return err == nil && current == file
}

func readProjectIndex(data []byte) ([]docsEntry, error) {
	var entries []docsEntry
	scanner := bufio.NewScanner(bytes.NewReader(data))
	scanner.Buffer(make([]byte, 64*1024), 16<<20)
	for scanner.Scan() {
		var entry docsEntry
		if err := json.Unmarshal(scanner.Bytes(), &entry); err != nil {
			return nil, fmt.Errorf("index.jsonl inválido: %w", err)
		}
		entries = append(entries, entry)
	}
	return entries, scanner.Err()
}

var booleanInput = map[string]any{"type": "boolean"}

func mcpRefresh(args map[string]json.RawMessage) (bool, error) {
	raw, ok := args["refresh"]
	if !ok {
		return false, nil
	}
	var value *bool
	if err := json.Unmarshal(raw, &value); err != nil || value == nil {
		return false, errors.New("refresh debe ser booleano")
	}
	return *value, nil
}

func mcpString(args map[string]json.RawMessage, key string) (string, error) {
	raw, ok := args[key]
	if !ok {
		return "", nil
	}
	var value *string
	if err := json.Unmarshal(raw, &value); err != nil || value == nil || *value == "" {
		return "", fmt.Errorf("%s debe ser un texto no vacío", key)
	}
	return *value, nil
}

func mcpResult(value any, err error) *mcp.CallToolResult {
	var data []byte
	if err == nil {
		data, err = json.Marshal(value)
	}
	if err != nil {
		var appError *bridgeError
		if errors.As(err, &appError) {
			data, _ = json.Marshal(appError)
		} else {
			data = []byte(err.Error())
		}
	}
	return &mcp.CallToolResult{IsError: err != nil, Content: []mcp.Content{&mcp.TextContent{Text: string(data)}}}
}
