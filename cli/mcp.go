package kore

import (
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
	"reflect"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/modelcontextprotocol/go-sdk/mcp"
	"github.com/santhosh-tekuri/jsonschema/v6"
)

func runMCP(o options, cwd string, stdout, stderr io.Writer) error {
	if err := o.validate(1, "dir"); err != nil {
		return err
	}
	for _, flag := range []string{"dry-run", "json", "force"} {
		if o.has(flag) {
			return fmt.Errorf("--%s is not valid for kore mcp", flag)
		}
	}
	root, project, err := findProject(docsPath(cwd, o.flags["dir"]))
	if err != nil {
		return err
	}
	projectID := bridgeProjectID(project.BasePackage, project.Name)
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
	bridge.bindFailed.Store(true)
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
	reported := false
	for b.ctx.Err() == nil {
		listener, err := listen()
		if err == nil {
			b.bindFailed.Store(false)
			reported = false
			b.log("MCP: WebSocket at " + listener.Addr().String())
			err = server.Serve(listener)
			b.bindFailed.Store(true)
			if errors.Is(err, http.ErrServerClosed) {
				return
			}
			b.log("MCP: local listener stopped, retrying: " + err.Error())
		} else {
			b.bindFailed.Store(true)
			if !reported {
				b.log("MCP: could not open the local bridge, retrying: " + err.Error())
				reported = true
			}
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
	{"kore_screen", "Query active screens, their descriptions, intents and destinations.", nil, nil},
	{"kore_dispatch", "Dispatch an intent on the host's active screen.",
		map[string]any{"type": stringInput, "json": objectInput, "screen": stringInput, "host": stringInput}, []string{"type", "json", "screen"}},
	{"kore_route", "Find how to reach a destination: directly with kore_navigate or through intents from the host's active screen.",
		map[string]any{"to": stringInput, "host": stringInput}, []string{"to"}},
	{"kore_navigate", "Open a destination by serial name and arguments. See type for the list of destinations.",
		map[string]any{"type": stringInput, "json": map[string]any{"type": "object", "description": "Arguments for the destination; kore_route returns its inputSchema."}}, []string{"type", "json"}},
	{"kore_back", "Go back on the specified host.", map[string]any{"host": stringInput}, nil},
	{"kore_history", "Query the most recent navigations in the scope.", nil, nil},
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
	properties := make(map[string]any)
	alternatives := make(map[string][]any)
	requiredCounts := make(map[string]int)
	schemaCount := 0
	// The CLI handles kore_spec with its own arguments.
	if t.name != "kore_spec" {
		for _, app := range apps {
			_, published := app.toolCatalog(t.name)
			if published == nil {
				continue
			}
			schemaCount++
			fields, _ := published["properties"].(map[string]any)
			for name, field := range fields {
				if !slices.ContainsFunc(alternatives[name], func(existing any) bool {
					return reflect.DeepEqual(existing, field)
				}) {
					alternatives[name] = append(alternatives[name], field)
				}
			}
			required, _ := published["required"].([]any)
			for _, field := range required {
				if name, ok := field.(string); ok {
					requiredCounts[name]++
				}
			}
		}
	}
	if schemaCount == 0 {
		for name, field := range t.properties {
			properties[name] = field
		}
		for _, name := range t.required {
			requiredCounts[name] = 1
		}
		schemaCount = 1
	}
	for name, fields := range alternatives {
		properties[name] = fields[0]
		if len(fields) > 1 {
			properties[name] = map[string]any{"anyOf": fields}
		}
	}
	properties["app"] = stringInput
	var required []string
	for name := range properties {
		if name != "app" && requiredCounts[name] == schemaCount {
			required = append(required, name)
		}
	}
	if t.mutates() || len(apps) > 1 {
		required = append(required, "app")
	}
	slices.Sort(required)
	return (mcpTool{properties: properties, required: required}).schema()
}

func validateAppArguments(schema map[string]any, payload json.RawMessage) error {
	if schema == nil {
		return nil
	}
	const uri = "urn:kore:tool"
	compiler := jsonschema.NewCompiler()
	compiler.UseLoader(jsonschema.SchemeURLLoader{})
	if err := compiler.AddResource(uri, schema); err != nil {
		return fmt.Errorf("invalid app schema: %w", err)
	}
	compiled, err := compiler.Compile(uri)
	if err != nil {
		return fmt.Errorf("invalid app schema: %w", err)
	}
	value, err := jsonschema.UnmarshalJSON(bytes.NewReader(payload))
	if err != nil {
		return err
	}
	if err := compiled.Validate(value); err != nil {
		return &bridgeError{"invalid_arguments", "arguments do not match the app schema: " + err.Error()}
	}
	return nil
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
	project := &mcpProject{root: bridge.root, build: bridge.build, task: task}
	spec := func(ctx context.Context, id string, refresh bool) (json.RawMessage, error) {
		if id != "" || len(bridge.listApps()) != 0 {
			if err := bridge.unavailable(); err != nil {
				return nil, err
			}
			app, err := bridge.selectApp(id)
			if err != nil {
				return nil, err
			}
			// A connected driver can revoke access after publishing its catalog.
			if tool, _ := app.toolCatalog("kore_spec"); tool != nil {
				raw, err := bridge.call(ctx, app, tool.Name, json.RawMessage(`{}`))
				if err != nil {
					return nil, err
				}
				doc, err := readSpec(raw)
				if err != nil {
					return nil, &bridgeError{"invalid_spec", "invalid spec: " + err.Error()}
				}
				return doc.raw, nil
			}
			// Catalogs without a callable spec only supply the connection snapshot.
			app.mu.Lock()
			defer app.mu.Unlock()
			if app.specErr != nil {
				return nil, app.specErr
			}
			if len(app.spec) == 0 {
				return nil, errors.New("the app has not published its spec yet")
			}
			return app.spec, nil
		}
		load, err := project.diskSpec(ctx, refresh)
		if err != nil {
			return nil, err
		}
		return load.spec.data, nil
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
					return nil, errors.New("app is required for this tool, see kore_screen")
				}
				app, err := bridge.selectApp(id)
				if err != nil {
					return nil, err
				}
				published, appSchema := app.toolCatalog(tool.name)
				if published == nil {
					return nil, &bridgeError{"forbidden", "the app " + app.ID + " does not provide " + tool.name}
				}
				delete(args, "app")
				if args == nil {
					args = make(map[string]json.RawMessage)
				}
				payload, err := json.Marshal(args)
				if err != nil {
					return nil, err
				}
				if err := validateAppArguments(appSchema, payload); err != nil {
					return nil, err
				}
				result, err := bridge.call(ctx, app, tool.name, payload)
				if err != nil || tool.name != "kore_screen" {
					return result, err
				}
				var screen map[string]json.RawMessage
				if err := json.Unmarshal(result, &screen); err != nil || screen == nil {
					return nil, errors.New("invalid kore_screen response")
				}
				screen["app"], _ = json.Marshal(app.ID)
				return screen, nil
			})
		}
		tool := mcpTool{name: "kore_spec", description: "Query the Kore spec for the app or project.", properties: map[string]any{"refresh": booleanInput}}
		add(tool, tool.appSchema(apps),
			func(ctx context.Context, args map[string]json.RawMessage) (any, error) {
				id, err := mcpString(args, "app")
				if err != nil {
					return nil, err
				}
				refresh, err := mcpRefresh(args)
				if err != nil {
					return nil, err
				}
				return spec(ctx, id, refresh)
			})
	}
	bridge.changed()
	add(mcpTool{name: "kore_apps", description: "List connected app sessions."}, nil,
		func(context.Context, map[string]json.RawMessage) (any, error) {
			if err := bridge.unavailable(); err != nil {
				return nil, err
			}
			return bridge.listApps(), nil
		})
	for _, tool := range []mcpTool{
		{"kore_find", "Search the project index.", map[string]any{"query": stringInput, "refresh": booleanInput}, []string{"query"}},
		{"kore_explain", "Read a project index entry by ID.", map[string]any{"id": stringInput}, []string{"id"}},
	} {
		add(tool, nil, func(ctx context.Context, args map[string]json.RawMessage) (any, error) {
			key := tool.required[0]
			value, err := mcpString(args, key)
			if err != nil {
				return nil, err
			}
			if strings.TrimSpace(value) == "" {
				return nil, fmt.Errorf("%s is required", key)
			}
			refresh, err := mcpRefresh(args)
			if err != nil {
				return nil, err
			}
			entries, err := project.index(ctx, refresh)
			if err != nil {
				return nil, err
			}
			if key == "id" {
				for _, entry := range entries {
					if entry.ID == value {
						return entry, nil
					}
				}
				return nil, fmt.Errorf("unknown entry: %s", value)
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
		func(ctx context.Context, _ *mcp.ReadResourceRequest) (*mcp.ReadResourceResult, error) {
			load, err := project.diskSpec(ctx, false)
			if err != nil {
				return nil, err
			}
			return &mcp.ReadResourceResult{Contents: []*mcp.ResourceContents{
				{URI: specURI, MIMEType: "application/json", Text: string(load.spec.data)},
			}}, nil
		})
	return server
}

var booleanInput = map[string]any{"type": "boolean"}

func mcpRefresh(args map[string]json.RawMessage) (bool, error) {
	raw, ok := args["refresh"]
	if !ok {
		return false, nil
	}
	var value *bool
	if err := json.Unmarshal(raw, &value); err != nil || value == nil {
		return false, errors.New("refresh must be a boolean")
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
		return "", fmt.Errorf("%s must be a nonempty string", key)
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
