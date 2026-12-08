package kore

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"
	"github.com/coder/websocket/wsjson"
	"github.com/modelcontextprotocol/go-sdk/mcp"
)

func testBridge(t *testing.T) *appBridge {
	t.Helper()
	root := t.TempDir()
	return &appBridge{ctx: t.Context(), root: root, build: filepath.Join(root, "build", "kore"),
		token: strings.Repeat("ab", 32), apps: make(map[string]*bridgeApp), timeout: time.Second,
		log: func(message string) { t.Error(message) }}
}

func testSpec(t *testing.T) json.RawMessage {
	t.Helper()
	data, err := os.ReadFile("testdata/docs/spec.json")
	if err != nil {
		t.Fatal(err)
	}
	return data
}

func connectTestMCP(t *testing.T, server *mcp.Server) *mcp.ClientSession {
	t.Helper()
	clientTransport, serverTransport := mcp.NewInMemoryTransports()
	ss, err := server.Connect(t.Context(), serverTransport, nil)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { ss.Close() })
	client := mcp.NewClient(&mcp.Implementation{Name: "test", Version: "1"}, nil)
	session, err := client.Connect(t.Context(), clientTransport, nil)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { session.Close() })
	return session
}

func callTestMCP(t *testing.T, session *mcp.ClientSession, name string, args map[string]any) (string, bool) {
	t.Helper()
	result, err := session.CallTool(t.Context(), &mcp.CallToolParams{Name: name, Arguments: args})
	if err != nil {
		t.Fatal(err)
	}
	return result.Content[0].(*mcp.TextContent).Text, result.IsError
}

func TestMCPProjectWithoutApp(t *testing.T) {
	bridge := testBridge(t)
	if err := bridge.writeEvent("kore-spec.json", testSpec(t)); err != nil {
		t.Fatal(err)
	}
	session := connectTestMCP(t, newKoreMCP(bridge, ":koreSpec"))
	for _, tool := range []struct {
		name   string
		args   map[string]any
		expect string
	}{
		{"kore_spec", nil, "\"modules\""},
		{"kore_apps", nil, "[]"},
		{"kore_find", map[string]any{"query": "note"}, "screen:"},
		{"kore_explain", map[string]any{"id": "screen:com.ejemplo.routes.DetailRoute"}, "\"kind\":\"screen\""},
	} {
		got, failed := callTestMCP(t, session, tool.name, tool.args)
		if failed || !strings.Contains(got, tool.expect) {
			t.Errorf("%s: %s", tool.name, got)
		}
	}
	resource, err := session.ReadResource(t.Context(), &mcp.ReadResourceParams{URI: specURI})
	if err != nil || !json.Valid([]byte(resource.Contents[0].Text)) {
		t.Fatalf("recurso spec: %v", err)
	}
	got, failed := callTestMCP(t, session, "kore_screen", nil)
	if !failed || !strings.Contains(got, "no hay una app conectada") {
		t.Fatal(got)
	}
	indexDir := filepath.Join(bridge.root, "docs", "kore")
	if err := os.MkdirAll(indexDir, 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(indexDir, "index.jsonl"), []byte("{\"id\":\"custom\",\"text\":\"desde disco\"}\n"), 0644); err != nil {
		t.Fatal(err)
	}
	got, failed = callTestMCP(t, session, "kore_explain", map[string]any{"id": "custom"})
	if failed || !strings.Contains(got, "desde disco") {
		t.Fatal(got)
	}
}

// El handshake y los frames usan HTTP/WebSocket reales, incluso cuando el sandbox prohíbe bind.
type testPipeListener struct {
	connections chan net.Conn
	done        chan struct{}
}

func (l *testPipeListener) Accept() (net.Conn, error) {
	select {
	case conn := <-l.connections:
		return conn, nil
	case <-l.done:
		return nil, net.ErrClosed
	}
}

func (l *testPipeListener) Addr() net.Addr { return &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1)} }
func (l *testPipeListener) Close() error   { close(l.done); return nil }

func testWebSocket(t *testing.T, bridge *appBridge) func(bridgeMessage) (*websocket.Conn, bridgeMessage) {
	t.Helper()
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	var options *websocket.DialOptions
	if errors.Is(err, os.ErrPermission) {
		t.Logf("sandbox sin bind local, usando net.Pipe: %v", err)
		pipes := &testPipeListener{connections: make(chan net.Conn), done: make(chan struct{})}
		client := &http.Client{Transport: &http.Transport{
			DialContext: func(ctx context.Context, _, _ string) (net.Conn, error) {
				client, server := net.Pipe()
				select {
				case pipes.connections <- server:
					return client, nil
				case <-ctx.Done():
					client.Close()
					server.Close()
					return nil, ctx.Err()
				}
			},
		}}
		options = &websocket.DialOptions{HTTPClient: client}
		listener = pipes
	} else if err != nil {
		t.Fatal(err)
	}
	server := &http.Server{Handler: bridge}
	go server.Serve(listener)
	t.Cleanup(func() { server.Close() })
	url := "ws://" + listener.Addr().String()
	return func(hello bridgeMessage) (*websocket.Conn, bridgeMessage) {
		t.Helper()
		ctx, cancel := context.WithTimeout(t.Context(), 2*time.Second)
		defer cancel()
		conn, _, err := websocket.Dial(ctx, url, options)
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { conn.CloseNow() })
		writeTestMessage(t, conn, hello)
		return conn, readTestMessage(t, conn)
	}
}

func writeTestMessage(t *testing.T, conn *websocket.Conn, message bridgeMessage) {
	t.Helper()
	ctx, cancel := context.WithTimeout(t.Context(), 2*time.Second)
	defer cancel()
	if err := wsjson.Write(ctx, conn, message); err != nil {
		t.Fatal(err)
	}
}

func readTestMessage(t *testing.T, conn *websocket.Conn) (message bridgeMessage) {
	t.Helper()
	ctx, cancel := context.WithTimeout(t.Context(), 2*time.Second)
	defer cancel()
	if err := wsjson.Read(ctx, conn, &message); err != nil {
		t.Fatal(err)
	}
	return message
}

func awaitBridge(t *testing.T, ready func() bool) {
	t.Helper()
	timer := time.NewTimer(2 * time.Second)
	defer timer.Stop()
	tick := time.NewTicker(time.Millisecond)
	defer tick.Stop()
	for !ready() {
		select {
		case <-timer.C:
			t.Fatal("venció el plazo de la condición de prueba")
		case <-tick.C:
		}
	}
}

func TestMCPWebSocketBridge(t *testing.T) {
	bridge := testBridge(t)
	session := connectTestMCP(t, newKoreMCP(bridge, ":koreSpec"))
	connect := testWebSocket(t, bridge)
	hello := bridgeMessage{Type: "hello", Protocol: 1, Token: bridge.token, Name: "demo", Platform: "desktop", Version: "1"}
	bad := hello
	bad.Protocol = 2
	_, reply := connect(bad)
	if reply.Error == nil || reply.Error.Code != "unsupported_protocol" {
		t.Fatal("se aceptó otra versión")
	}
	bad = hello
	bad.Token = "inválido"
	_, reply = connect(bad)
	if reply.Error == nil || reply.Error.Code != "unauthorized" {
		t.Fatal("se aceptó un token inválido")
	}

	first, reply := connect(hello)
	if reply.Type != "hello_ok" {
		t.Fatal("falló el hello")
	}
	awaitBridge(t, func() bool { return len(bridge.listApps()) == 1 })
	app, err := bridge.selectApp("")
	if err != nil || app.ID != reply.ID {
		t.Fatal("falló la selección implícita")
	}

	spec := testSpec(t)
	writeTestMessage(t, first, bridgeMessage{Type: "spec", Spec: spec, Tools: []bridgeTool{{
		Name: "kore_navigate", Description: "Navega", InputSchema: json.RawMessage(
			`{"type":"object","properties":{"type":{"type":"string","enum":["note"]}}}`),
	}}})
	events, err := os.ReadFile("testdata/docs/observed.jsonl")
	if err != nil {
		t.Fatal(err)
	}
	writeTestMessage(t, first, bridgeMessage{Type: "navigation", Event: bytes.Split(events, []byte("\n"))[0]})
	awaitBridge(t, func() bool {
		rows, err := readObserved(filepath.Join(bridge.build, "observed.jsonl"))
		return err == nil && len(rows) == 1
	})
	onDisk, err := os.ReadFile(filepath.Join(bridge.build, "kore-spec.json"))
	if err != nil || !json.Valid(onDisk) {
		t.Fatalf("spec guardado: %v", err)
	}
	tools, err := session.ListTools(t.Context(), nil)
	if err != nil {
		t.Fatal(err)
	}
	for _, tool := range tools.Tools {
		if tool.Name == "kore_navigate" {
			schema, _ := json.Marshal(tool.InputSchema)
			if !bytes.Contains(schema, []byte(`"enum":["note"]`)) {
				t.Fatal(string(schema))
			}
		}
	}

	second, other := connect(hello)
	awaitBridge(t, func() bool { return len(bridge.listApps()) == 2 })
	awaitBridge(t, func() bool {
		tools, err = session.ListTools(t.Context(), nil)
		if err != nil {
			t.Fatal(err)
		}
		for _, tool := range tools.Tools {
			if tool.Name == "kore_navigate" {
				schema, _ := json.Marshal(tool.InputSchema)
				return bytes.Contains(schema, []byte(`"const":"`+app.ID+`"`)) &&
					bytes.Contains(schema, []byte(`"enum":["note"]`))
			}
		}
		return false
	})
	got, failed := callTestMCP(t, session, "kore_screen", nil)
	if !failed || !strings.Contains(got, "app es obligatorio") {
		t.Fatal(got)
	}
	if chosen, err := bridge.selectApp(other.ID); err != nil || chosen.ID == app.ID {
		t.Fatal("falló la selección explícita")
	}
	var mcpReply = make(chan *mcp.CallToolResult, 1)
	go func() {
		result, _ := session.CallTool(t.Context(), &mcp.CallToolParams{
			Name: "kore_screen", Arguments: map[string]any{"app": other.ID},
		})
		mcpReply <- result
	}()
	request := readTestMessage(t, second)
	if string(request.Arguments) != "{}" {
		t.Fatal(string(request.Arguments))
	}
	writeTestMessage(t, second, bridgeMessage{ID: request.ID, Result: json.RawMessage(`{"screens":[]}`)})
	if result := <-mcpReply; result == nil || result.IsError {
		t.Fatal(result)
	}

	type outcome struct {
		result json.RawMessage
		err    error
	}
	call := func(name string) <-chan outcome {
		result := make(chan outcome, 1)
		go func() {
			data, err := bridge.call(t.Context(), app, name, json.RawMessage("{}"))
			result <- outcome{data, err}
		}()
		return result
	}
	firstCall := call("first")
	a := readTestMessage(t, first)
	secondCall := call("second")
	b := readTestMessage(t, first)
	writeTestMessage(t, first, bridgeMessage{ID: b.ID, Result: json.RawMessage(`"second"`)})
	writeTestMessage(t, first, bridgeMessage{ID: a.ID, Result: json.RawMessage(`"first"`)})
	if got := <-firstCall; string(got.result) != `"first"` {
		t.Fatal(got)
	}
	if got := <-secondCall; string(got.result) != `"second"` {
		t.Fatal(got)
	}
	timeout := call("timeout")
	readTestMessage(t, first)
	if got := <-timeout; !errors.Is(got.err, context.DeadlineExceeded) {
		t.Fatal(got)
	}
	disconnected := call("disconnect")
	readTestMessage(t, first)
	first.CloseNow()
	if got := <-disconnected; got.err == nil || !strings.Contains(got.err.Error(), "desconectó") {
		t.Fatal(got)
	}
	app.mu.Lock()
	defer app.mu.Unlock()
	if len(app.pending) != 0 {
		t.Fatal("quedaron llamadas pendientes")
	}
}

func TestMCPToken(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "mcp")
	first, err := loadBridgeToken(dir)
	if err != nil || len(first) != 64 {
		t.Fatalf("creación del token: %v", err)
	}
	next, err := loadBridgeToken(dir)
	if err != nil || next != first {
		t.Fatalf("lectura del token: %v", err)
	}
}
