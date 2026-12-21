package kore

import (
	"bytes"
	"context"
	"encoding/hex"
	"encoding/json"
	"errors"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"runtime"
	"slices"
	"strconv"
	"strings"
	"syscall"
	"testing"
	"time"

	"github.com/coder/websocket"
	"github.com/coder/websocket/wsjson"
	"github.com/modelcontextprotocol/go-sdk/mcp"
)

func testBridge(t *testing.T) *appBridge {
	t.Helper()
	root := t.TempDir()
	projectID := bridgeProjectID("com.example.app", "")
	return &appBridge{ctx: t.Context(), root: root, build: filepath.Join(root, "build", "kore"),
		projectID: projectID, key: bridgeProjectKey(strings.Repeat("ab", 32), projectID), apps: make(map[string]*bridgeApp), timeout: time.Second,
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
	if runtime.GOOS == "windows" {
		t.Skip("requires a mock gradlew with sh")
	}
	bridge := testBridge(t)
	if err := bridge.writeEvent("kore-spec-captured.json", testSpec(t)); err != nil {
		t.Fatal(err)
	}
	writeSpecGradle(t, bridge.root, "echo 'kore-spec: sin-jvm'")
	session := connectTestMCP(t, newKoreMCP(bridge, ":koreSpec"))
	for _, tool := range []struct {
		name   string
		args   map[string]any
		expect string
	}{
		{"kore_spec", nil, "\"modules\""},
		{"kore_apps", nil, "[]"},
		{"kore_find", map[string]any{"query": "note"}, "screen:"},
		{"kore_explain", map[string]any{"id": "screen:com.example.routes.DetailRoute"}, "\"kind\":\"screen\""},
	} {
		got, failed := callTestMCP(t, session, tool.name, tool.args)
		if failed || !strings.Contains(got, tool.expect) {
			t.Errorf("%s: %s", tool.name, got)
		}
	}
	resource, err := session.ReadResource(t.Context(), &mcp.ReadResourceParams{URI: specURI})
	if err != nil || !json.Valid([]byte(resource.Contents[0].Text)) {
		t.Fatalf("spec resource: %v", err)
	}
	got, failed := callTestMCP(t, session, "kore_screen", nil)
	if !failed || !strings.Contains(got, "no app connected") {
		t.Fatal(got)
	}
	indexDir := filepath.Join(bridge.root, "docs", "kore")
	if err := os.MkdirAll(indexDir, 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(indexDir, "index.jsonl"), []byte("{\"id\":\"custom\",\"text\":\"from disk\"}\n"), 0644); err != nil {
		t.Fatal(err)
	}
	got, failed = callTestMCP(t, session, "kore_explain", map[string]any{"id": "custom"})
	if failed || !strings.Contains(got, "from disk") {
		t.Fatal(got)
	}
}

// Use real HTTP/WebSocket handshakes and frames even when the sandbox blocks bind.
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

func testWebSocket(t *testing.T, bridge *appBridge, port int) func(func(bridgeMessage) bridgeMessage) (*websocket.Conn, bridgeMessage) {
	t.Helper()
	listener, err := net.Listen("tcp4", net.JoinHostPort("127.0.0.1", strconv.Itoa(port)))
	var options *websocket.DialOptions
	if errors.Is(err, os.ErrPermission) {
		t.Logf("sandbox blocks local bind, using net.Pipe: %v", err)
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
	return func(hello func(bridgeMessage) bridgeMessage) (*websocket.Conn, bridgeMessage) {
		t.Helper()
		ctx, cancel := context.WithTimeout(t.Context(), 2*time.Second)
		defer cancel()
		conn, _, err := websocket.Dial(ctx, url, options)
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { conn.CloseNow() })
		challenge := readTestMessage(t, conn)
		if challenge.Type != "challenge" || challenge.Protocol != bridgeProtocol || !validBridgeNonce(challenge.Nonce) {
			t.Fatalf("invalid challenge: %+v", challenge)
		}
		writeTestMessage(t, conn, hello(challenge))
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
			t.Fatal("timed out waiting for test condition")
		case <-tick.C:
		}
	}
}

func TestMCPWebSocketBridge(t *testing.T) {
	bridge := testBridge(t)
	rejections := make(chan string, 4)
	bridge.log = func(message string) {
		select {
		case rejections <- message:
		default:
			t.Error("unexpected bridge log")
		}
	}
	session := connectTestMCP(t, newKoreMCP(bridge, ":koreSpec"))
	connect := testWebSocket(t, bridge, 0)
	var previousChallenge, previousProof string
	hello := func(challenge bridgeMessage) bridgeMessage {
		previousChallenge = challenge.Nonce
		nonce := strings.Repeat("cd", 32)
		previousProof = bridgeProof(bridge.key, "app", challenge.Nonce, nonce)
		return bridgeMessage{Type: "hello", Protocol: bridgeProtocol, Nonce: nonce, Project: bridge.projectID,
			Proof: previousProof, Name: "demo", Platform: "desktop", Version: "1"}
	}
	_, reply := connect(func(challenge bridgeMessage) bridgeMessage {
		bad := hello(challenge)
		bad.Protocol = 3
		return bad
	})
	if reply.Error == nil || reply.Error.Code != "unsupported_protocol" {
		t.Fatal("accepted another version")
	}
	_, reply = connect(func(challenge bridgeMessage) bridgeMessage {
		bad := hello(challenge)
		bad.Proof = strings.Repeat("0", 64)
		return bad
	})
	if reply.Error == nil || reply.Error.Code != "unauthorized" {
		t.Fatal("accepted an invalid proof")
	}
	_, reply = connect(func(challenge bridgeMessage) bridgeMessage {
		bad := hello(challenge)
		bad.Nonce = challenge.Nonce
		bad.Proof = bridgeProof(bridge.key, "app", challenge.Nonce, bad.Nonce)
		return bad
	})
	if reply.Error == nil || reply.Error.Code != "unauthorized" {
		t.Fatal("accepted the same nonce on both sides")
	}
	first, reply := connect(hello)
	if reply.Proof != bridgeProof(bridge.key, "cli", strings.Repeat("cd", 32), previousChallenge) {
		t.Fatal("invalid CLI proof")
	}
	oldProof, oldChallenge := previousProof, previousChallenge
	firstID := reply.ID
	_, replay := connect(func(challenge bridgeMessage) bridgeMessage {
		if challenge.Nonce == oldChallenge {
			t.Fatal("reused challenge")
		}
		bad := hello(challenge)
		bad.Proof = oldProof
		return bad
	})
	if replay.Error == nil || replay.Error.Code != "unauthorized" {
		t.Fatal("accepted a hello from a previous session")
	}
	for _, reason := range []string{"expected hello with protocol 4", "invalid MCP proof", "invalid MCP proof", "invalid MCP proof"} {
		select {
		case message := <-rejections:
			if message != "MCP: handshake rejected: "+reason {
				t.Error("rejection log does not match the expected reason")
			}
		default:
			t.Fatal("missing rejected handshake log")
		}
	}
	if reply.Type != "hello_ok" {
		t.Fatal("hello failed")
	}
	if got, failed := callTestMCP(t, session, "kore_apps", nil); failed || got != "[]" {
		t.Fatalf("published an app without a catalog: %s", got)
	}
	for _, id := range []string{"", firstID} {
		if _, err := bridge.selectApp(id); err == nil {
			t.Fatal("selected an app without a catalog")
		}
	}

	spec := testSpec(t)
	writeTestMessage(t, first, bridgeMessage{Type: "spec", Spec: spec, Tools: []bridgeTool{{
		Name: "kore_navigate", Description: "Navigate", InputSchema: json.RawMessage(
			`{"type":"object","properties":{"type":{"type":"string","enum":["note"],"description":"note: Look up the note"}}}`),
	}}})
	awaitBridge(t, func() bool { return len(bridge.listApps()) == 1 })
	app, err := bridge.selectApp("")
	if err != nil || app.ID != firstID {
		t.Fatal("implicit selection failed")
	}
	if tool, _ := app.toolCatalog("kore_navigate"); tool == nil {
		t.Fatal("published an app without its tools")
	}
	events, err := os.ReadFile("testdata/docs/observed.jsonl")
	if err != nil {
		t.Fatal(err)
	}
	writeTestMessage(t, first, bridgeMessage{Type: "navigation", Event: bytes.Split(events, []byte("\n"))[0]})
	awaitBridge(t, func() bool {
		rows, err := readObserved(filepath.Join(bridge.build, "observed.jsonl"))
		return err == nil && len(rows) == 1
	})
	onDisk, err := os.ReadFile(filepath.Join(bridge.build, "kore-spec-captured.json"))
	if err != nil || !json.Valid(onDisk) {
		t.Fatalf("saved spec: %v", err)
	}
	tools, err := session.ListTools(t.Context(), nil)
	if err != nil {
		t.Fatal(err)
	}
	for _, tool := range tools.Tools {
		if tool.Name == "kore_navigate" {
			schema, _ := json.Marshal(tool.InputSchema)
			if tool.Description != "Navigate" || !bytes.Contains(schema, []byte(`"note: Look up the note"`)) || !bytes.Contains(schema, []byte(`"enum":["note"]`)) {
				t.Fatal(string(schema))
			}
		}
	}

	second, other := connect(hello)
	if chosen, err := bridge.selectApp(""); err != nil || chosen.ID != firstID {
		t.Fatal("an app without a catalog blocked implicit selection")
	}
	if _, err := bridge.selectApp(other.ID); err == nil {
		t.Fatal("selected the second app without a catalog")
	}
	writeTestMessage(t, second, bridgeMessage{Type: "spec", Tools: []bridgeTool{{Name: "kore_screen"}},
		Error: &bridgeError{"forbidden", "spec denied"}})
	awaitBridge(t, func() bool { return len(bridge.listApps()) == 2 })
	t.Run("project resource with two connected apps", func(t *testing.T) {
		if runtime.GOOS == "windows" {
			t.Skip("requires a mock gradlew with sh")
		}
		writeSpecGradle(t, bridge.root, "echo 'kore-spec: sin-jvm'")
		resource, err := session.ReadResource(t.Context(), &mcp.ReadResourceParams{URI: specURI})
		if err != nil {
			t.Fatal(err)
		}
		if got := resource.Contents[0].Text; got != string(onDisk) {
			t.Fatalf("expected project spec, got %s", got)
		}
	})
	awaitBridge(t, func() bool {
		tools, err = session.ListTools(t.Context(), nil)
		if err != nil {
			t.Fatal(err)
		}
		for _, tool := range tools.Tools {
			if tool.Name == "kore_navigate" {
				schema, _ := json.Marshal(tool.InputSchema)
				return bytes.Contains(schema, []byte(`"enum":["note"]`))
			}
		}
		return false
	})
	got, failed := callTestMCP(t, session, "kore_screen", nil)
	if !failed || !strings.Contains(got, "app is required") {
		t.Fatal(got)
	}
	if chosen, err := bridge.selectApp(other.ID); err != nil || chosen.ID == app.ID {
		t.Fatal("explicit selection failed")
	}
	chosen, err := bridge.selectApp(other.ID)
	if err != nil {
		t.Fatal(err)
	}
	awaitBridge(t, func() bool {
		tool, _ := chosen.toolCatalog("kore_screen")
		return tool != nil
	})
	for _, name := range []string{"kore_history", "kore_spec"} {
		got, failed = callTestMCP(t, session, name, map[string]any{"app": other.ID})
		if !failed || !strings.Contains(got, `"code":"forbidden"`) {
			t.Fatalf("%s: %s", name, got)
		}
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
	if result := <-mcpReply; result == nil || result.IsError ||
		!strings.Contains(result.Content[0].(*mcp.TextContent).Text, `"app":"`+other.ID+`"`) {
		t.Fatal(result)
	}

	writeTestMessage(t, second, bridgeMessage{Type: "spec", Spec: json.RawMessage(`{"schemaVersion":1}`),
		Tools: []bridgeTool{{Name: "kore_screen"}, {Name: "kore_history"}}})
	awaitBridge(t, func() bool {
		tool, _ := chosen.toolCatalog("kore_history")
		return tool != nil
	})
	got, failed = callTestMCP(t, session, "kore_spec", map[string]any{"app": other.ID})
	if !failed || !strings.Contains(got, `"code":"forbidden"`) {
		t.Fatal(got)
	}
	if msg := <-rejections; !strings.Contains(msg, "invalid spec") {
		t.Fatal(msg)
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
	if got := <-disconnected; got.err == nil || !strings.Contains(got.err.Error(), "disconnected") {
		t.Fatal(got)
	}
	app.mu.Lock()
	pending := len(app.pending)
	app.mu.Unlock()
	if pending != 0 {
		t.Fatal("calls still pending")
	}
	if _, err := bridge.selectApp(firstID); err == nil {
		t.Fatal("closed session is still selectable")
	}
	go func() {
		result, _ := session.CallTool(t.Context(), &mcp.CallToolParams{Name: "kore_screen"})
		mcpReply <- result
	}()
	request = readTestMessage(t, second)
	writeTestMessage(t, second, bridgeMessage{ID: request.ID, Result: json.RawMessage(`{"screens":[]}`)})
	if result := <-mcpReply; result == nil || result.IsError ||
		!strings.Contains(result.Content[0].(*mcp.TextContent).Text, `"app":"`+other.ID+`"`) {
		t.Fatal(result)
	}
	second.CloseNow()
	awaitBridge(t, func() bool { return len(bridge.listApps()) == 0 })
	reconnected, replacement := connect(hello)
	writeTestMessage(t, reconnected, bridgeMessage{Type: "spec", Spec: spec})
	awaitBridge(t, func() bool { return len(bridge.listApps()) == 1 })
	for _, name := range []string{"kore_dispatch", "kore_navigate", "kore_back"} {
		got, failed := callTestMCP(t, session, name, nil)
		if !failed || !strings.Contains(got, "app is required") {
			t.Fatalf("%s: %s", name, got)
		}
		got, failed = callTestMCP(t, session, name, map[string]any{"app": other.ID})
		if !failed || !strings.Contains(got, "disconnected or unknown app") || replacement.ID == other.ID {
			t.Fatalf("%s: %s", name, got)
		}
	}
}

func TestMCPBridgeCapturesV3WithoutExposingItAsATool(t *testing.T) {
	bridge := testBridge(t)
	session := connectTestMCP(t, newKoreMCP(bridge, ":koreSpec"))
	connect := testWebSocket(t, bridge, 0)
	conn, reply := connect(func(challenge bridgeMessage) bridgeMessage {
		nonce := strings.Repeat("cd", 32)
		return bridgeMessage{Type: "hello", Protocol: bridgeProtocol, Nonce: nonce, Project: bridge.projectID,
			Proof: bridgeProof(bridge.key, "app", challenge.Nonce, nonce), Name: "demo", Platform: "desktop", Version: "1"}
	})
	if reply.Type != "hello_ok" {
		t.Fatal("hello failed")
	}
	legacy := bytes.Replace(testSpec(t), []byte(`"schemaVersion": 4`), []byte(`"schemaVersion": 3`), 1)
	legacy = bytes.Replace(legacy, []byte(`"name": "open",`),
		[]byte(`"name": "open", "description": "Opens the note details.",`), 1)
	writeTestMessage(t, conn, bridgeMessage{Type: "spec", Spec: legacy})

	var captured []byte
	awaitBridge(t, func() bool {
		var err error
		captured, err = os.ReadFile(filepath.Join(bridge.build, "kore-spec-captured.json"))
		return err == nil
	})
	if !bytes.Contains(captured, []byte(`"schemaVersion":3`)) || !bytes.Contains(captured, []byte(`"description":"Opens the note details."`)) {
		t.Error("capture must preserve the v3 spec with action.description")
	}
	got, failed := callTestMCP(t, session, "kore_spec", nil)
	if !failed || !strings.Contains(got, `"code":"forbidden"`) || strings.Contains(got, "schemaVersion") {
		t.Fatalf("a capture must never substitute for a missing kore_spec tool: %s", got)
	}
}

func TestMCPBridgeClosesAppWithoutSpec(t *testing.T) {
	bridge := testBridge(t)
	logged := make(chan string, 1)
	bridge.log = func(message string) { logged <- message }
	connect := testWebSocket(t, bridge, 0)
	conn, reply := connect(func(challenge bridgeMessage) bridgeMessage {
		nonce := strings.Repeat("cd", 32)
		return bridgeMessage{Type: "hello", Protocol: bridgeProtocol, Nonce: nonce, Project: bridge.projectID,
			Proof: bridgeProof(bridge.key, "app", challenge.Nonce, nonce), Name: "demo", Platform: "desktop", Version: "1"}
	})
	if reply.Type != "hello_ok" {
		t.Fatal("hello failed")
	}
	ctx, cancel := context.WithTimeout(t.Context(), bridgeSpecTimeout+2*time.Second)
	defer cancel()
	if _, _, err := conn.Read(ctx); err == nil || ctx.Err() != nil {
		t.Fatalf("expected the bridge to close the connection: %v", err)
	}
	select {
	case message := <-logged:
		if !strings.Contains(message, "no initial spec") {
			t.Fatal(message)
		}
	case <-ctx.Done():
		t.Fatal("missing log for session closed without a spec")
	}
	if len(bridge.listApps()) != 0 {
		t.Fatal("published an app without a catalog")
	}
}

func TestMCPBridgePermissions(t *testing.T) {
	for _, goos := range []string{"windows", "linux", "darwin"} {
		for _, want := range []os.FileMode{0600, 0700} {
			if !bridgePermissionsOK(want, want, goos) ||
				bridgePermissionsOK(0777, want, goos) != (goos == "windows") {
				t.Errorf("permissions %04o on %s", want, goos)
			}
		}
	}
}

func TestMCPBridgeRetriesOccupiedPort(t *testing.T) {
	bridge := testBridge(t)
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	bridge.ctx = ctx
	occupied, err := net.Listen("tcp4", "127.0.0.1:0")
	var listen func() (net.Listener, error)
	var release func() error
	switch {
	case errors.Is(err, os.ErrPermission):
		t.Logf("sandbox blocks local bind, simulating an occupied port: %v", err)
		released := make(chan struct{})
		listen = func() (net.Listener, error) {
			select {
			case <-released:
				return &testPipeListener{connections: make(chan net.Conn), done: make(chan struct{})}, nil
			default:
				return nil, syscall.EADDRINUSE
			}
		}
		release = func() error { close(released); return nil }
	case err != nil:
		t.Fatal(err)
	default:
		defer occupied.Close()
		address := occupied.Addr().String()
		listen = func() (net.Listener, error) { return net.Listen("tcp4", address) }
		release = occupied.Close
	}
	logged := make(chan string, 2)
	bridge.log = func(message string) { logged <- message }
	session := connectTestMCP(t, newKoreMCP(bridge, ":koreSpec"))

	server := &http.Server{Handler: bridge}
	defer server.Close()
	done := make(chan struct{})
	go func() {
		defer close(done)
		bridge.serveLocal(server, listen, time.Millisecond)
	}()
	select {
	case message := <-logged:
		if !strings.Contains(message, "retrying") {
			t.Fatal(message)
		}
	case <-time.After(time.Second):
		t.Fatal("missing bind failure log")
	}
	for _, tool := range []string{"kore_dispatch", "kore_apps"} {
		got, failed := callTestMCP(t, session, tool, nil)
		if !failed || !strings.Contains(got, "bridge unavailable: retrying the local listener") {
			t.Fatalf("%s: %s", tool, got)
		}
	}
	index := filepath.Join(bridge.root, "docs", "kore")
	if err := os.MkdirAll(index, 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(index, "index.jsonl"), []byte(`{"id":"project","text":"project available"}`+"\n"), 0644); err != nil {
		t.Fatal(err)
	}
	got, failed := callTestMCP(t, session, "kore_explain", map[string]any{"id": "project"})
	if failed || !strings.Contains(got, "project available") {
		t.Fatal(got)
	}
	if err := release(); err != nil {
		t.Fatal(err)
	}
	awaitBridge(t, func() bool { return !bridge.bindFailed.Load() })
	got, failed = callTestMCP(t, session, "kore_screen", nil)
	if !failed || !strings.Contains(got, "no app connected") {
		t.Fatal(got)
	}
	cancel()
	if err := server.Close(); err != nil {
		t.Fatal(err)
	}
	select {
	case <-done:
	case <-time.After(time.Second):
		t.Fatal("listener did not stop on server shutdown")
	}
}

func TestMCPToken(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "mcp")
	first, err := loadBridgeToken(dir)
	if err != nil || len(first) != 64 {
		t.Fatalf("token creation: %v", err)
	}
	next, err := loadBridgeToken(dir)
	if err != nil || next != first {
		t.Fatalf("token read: %v", err)
	}
}

func writeSpecGradle(t *testing.T, root, script string) {
	t.Helper()
	if err := os.WriteFile(filepath.Join(root, "gradlew"), []byte("#!/bin/sh\n"+script+"\n"), 0755); err != nil {
		t.Fatal(err)
	}
}

func TestMCPProjectSpecTransition(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("requires a mock gradlew with sh")
	}
	bridge := testBridge(t)
	captured := bytes.ReplaceAll(testSpec(t), []byte("DetailRoute"), []byte("CapturedRoute"))
	if err := bridge.writeEvent("kore-spec-captured.json", captured); err != nil {
		t.Fatal(err)
	}
	writeSpecGradle(t, bridge.root, "echo 'kore-spec: sin-jvm'")
	session := connectTestMCP(t, newKoreMCP(bridge, ":koreSpec"))
	check := func(tool string, args map[string]any, expected string) {
		t.Helper()
		got, failed := callTestMCP(t, session, tool, args)
		if failed || !strings.Contains(got, expected) {
			t.Fatalf("%s: %s", tool, got)
		}
	}
	check("kore_spec", nil, "CapturedRoute")

	app := &bridgeApp{ID: "app-1"}
	bridge.mu.Lock()
	bridge.apps[app.ID] = app
	bridge.mu.Unlock()
	check("kore_find", map[string]any{"query": "CapturedRoute"}, "CapturedRoute")
	path := filepath.Join(bridge.build, "kore-spec.json")
	if err := os.WriteFile(path, testSpec(t), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(bridge.build, "mcp-spec"), nil, 0600); err != nil {
		t.Fatal(err)
	}
	writeSpecGradle(t, bridge.root, `echo "kore-spec: $PWD/build/kore/kore-spec.json"`)
	check("kore_find", map[string]any{"query": "DetailRoute", "refresh": true}, "DetailRoute")

	writeSpecGradle(t, bridge.root, "echo 'build failed'; exit 1")
	check("kore_find", map[string]any{"query": "DetailRoute"}, "DetailRoute")
	updated := time.Now().Add(time.Second)
	if err := os.Chtimes(path, updated, updated); err != nil {
		t.Fatal(err)
	}
	got, failed := callTestMCP(t, session, "kore_find", map[string]any{"query": "DetailRoute"})
	if !failed || !strings.Contains(got, "build failed") {
		t.Fatal(got)
	}
}

func TestMCPDefaultPortRejectsAppFromAnotherProject(t *testing.T) {
	bridge := testBridge(t)
	other := testBridge(t)
	other.projectID = bridgeProjectID("com.example.app", "Other")
	other.key = bridgeProjectKey(strings.Repeat("ab", 32), other.projectID)
	logs := make(chan string, 2)
	bridge.log = func(message string) { logs <- message }
	connect := testWebSocket(t, bridge, defaultMCPPort)
	nonce := strings.Repeat("cd", 32)
	for _, tc := range []struct {
		projectID string
		key       []byte
		code      string
		log       string
	}{
		{other.projectID, other.key, "wrong_project", "the app belongs to another project"},
		{bridge.projectID, other.key, "unauthorized", "invalid MCP proof"},
	} {
		_, reply := connect(func(challenge bridgeMessage) bridgeMessage {
			return bridgeMessage{Type: "hello", Protocol: bridgeProtocol, Project: tc.projectID, Nonce: nonce,
				Proof: bridgeProof(tc.key, "app", challenge.Nonce, nonce), Name: "demo", Platform: "desktop", Version: "1"}
		})
		if reply.Type != "hello_error" || reply.Error == nil || reply.Error.Code != tc.code {
			t.Fatalf("expected %s, got %+v", tc.code, reply)
		}
		select {
		case got := <-logs:
			if got != "MCP: handshake rejected: "+tc.log {
				t.Fatalf("unexpected log: %q", got)
			}
		default:
			t.Fatal("missing rejection log")
		}
	}
	if bridge.next.Load() != 0 || len(bridge.listApps()) != 0 {
		t.Fatal("registered a rejected session")
	}
	if _, err := os.Stat(bridge.build); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("persistence directory was created or could not be checked: %v", err)
	}
}

func TestMCPBridgeProof(t *testing.T) {
	key := bridgeProjectKey(strings.Repeat("ab", 32), "0123456789abcdef0123456789abcdef")
	if hex.EncodeToString(key) != "70865f3cef00e07c7a82c5f27b578b1ec8d4c9089391ab077c2bb2e1d270c229" {
		t.Fatal("key derivation incompatible with the plugin")
	}
	proof := bridgeProof(key, "app", strings.Repeat("01", 32), strings.Repeat("02", 32))
	if proof != "99b4c10830480c018a3b2f73b85f198a5d573fc8f7d3e68cba0d592fcdf5d541" {
		t.Fatal("HMAC incompatible with protocol 4")
	}
}

func TestMCPProjectID(t *testing.T) {
	for name, want := range map[string]string{
		"Notas": "e71b271ed7e4189e400b15e5ea20ef46",
		"":      "adc0ad60dd43ed84d84ae8e1ea140565",
	} {
		if got := bridgeProjectID("com.ejemplo.config", name); got != want {
			t.Errorf("projectId for %q = %s, want %s", name, got, want)
		}
	}
}

func TestMCPPublishedSchemas(t *testing.T) {
	bridge := testBridge(t)
	server := newKoreMCP(bridge, ":koreSpec")
	session := connectTestMCP(t, server)
	for count := range 3 {
		t.Run(strconv.Itoa(count), func(t *testing.T) {
			if count > 0 {
				id := strconv.Itoa(count)
				app := &bridgeApp{ID: id}
				bridge.setAppCatalog(app, &bridgeMessage{Spec: testSpec(t)})
				for _, tool := range appTools {
					raw := json.RawMessage(`{"type":"object","allOf":[{}]}`)
					if tool.name == "kore_navigate" {
						raw = json.RawMessage(`{"type":"object","properties":{"route` + id + `":{"type":"string"}},"required":["route` + id + `"]}`)
					}
					app.tools = append(app.tools, bridgeTool{Name: tool.name, InputSchema: raw})
				}
				bridge.mu.Lock()
				bridge.apps[id] = app
				bridge.mu.Unlock()
				bridge.changed()
			}
			result, err := session.ListTools(t.Context(), nil)
			if err != nil {
				t.Fatal(err)
			}
			if len(result.Tools) != len(appTools)+4 {
				t.Fatalf("published tools: %d", len(result.Tools))
			}
			for _, tool := range result.Tools {
				data, err := json.Marshal(tool.InputSchema)
				if err != nil {
					t.Fatal(err)
				}
				var schema struct {
					Type       string
					Properties map[string]json.RawMessage
					Required   []string
				}
				var root map[string]json.RawMessage
				if err := json.Unmarshal(data, &root); err != nil {
					t.Fatal(err)
				}
				for _, key := range []string{"oneOf", "allOf", "anyOf", "if", "then", "not"} {
					if _, exists := root[key]; exists {
						t.Errorf("%s contains %s at the root", tool.Name, key)
					}
				}
				if err := json.Unmarshal(data, &schema); err != nil || schema.Type != "object" {
					t.Fatalf("%s: %s (%v)", tool.Name, data, err)
				}
				for _, appTool := range append(append([]mcpTool(nil), appTools...), mcpTool{name: "kore_spec"}) {
					if appTool.name == tool.Name {
						if schema.Properties["app"] == nil || slices.Contains(schema.Required, "app") != (count > 1 || appTool.mutates()) {
							t.Errorf("%s: incorrect app schema: %s", tool.Name, data)
						}
					}
				}
				if tool.Name == "kore_navigate" && count == 2 && (schema.Properties["route1"] == nil || schema.Properties["route2"] == nil) {
					t.Errorf("missing union properties: %s", data)
				}
				if tool.Name == "kore_spec" && schema.Properties["refresh"] == nil {
					t.Errorf("missing refresh: %s", data)
				}
			}
			if count > 0 {
				got, failed := callTestMCP(t, session, "kore_spec", map[string]any{"app": "1", "refresh": true})
				if !failed || !strings.Contains(got, `"code":"forbidden"`) || strings.Contains(got, "schemaVersion") {
					t.Fatal(got)
				}
			}
			if count == 2 {
				got, failed := callTestMCP(t, session, "kore_navigate", map[string]any{"app": "1", "route2": "note"})
				if !failed || !strings.Contains(got, "invalid_arguments") {
					t.Fatal(got)
				}
			}
		})
	}
}

type failingMCPListener struct{ net.Listener }

func (failingMCPListener) Accept() (net.Conn, error) {
	return nil, errors.New("Accept failed")
}

func TestMCPRetriesAfterServeFailure(t *testing.T) {
	bridge := testBridge(t)
	server := &http.Server{Handler: bridge}
	t.Cleanup(func() { server.Close() })
	logged := make(chan string, 4)
	bridge.log = func(message string) { logged <- message }
	listener := func() *testPipeListener {
		return &testPipeListener{connections: make(chan net.Conn), done: make(chan struct{})}
	}
	attempts := 0
	retrying := make(chan bool, 1)
	done := make(chan struct{})
	go func() {
		defer close(done)
		bridge.serveLocal(server, func() (net.Listener, error) {
			attempts++
			if attempts == 1 {
				return failingMCPListener{Listener: listener()}, nil
			}
			retrying <- bridge.unavailable() != nil
			return listener(), nil
		}, time.Millisecond)
	}()
	select {
	case unavailable := <-retrying:
		if !unavailable {
			t.Fatal("bridge reported availability before the second bind")
		}
	case <-time.After(time.Second):
		t.Fatal("listener did not reopen after Serve failed")
	}
	awaitBridge(t, func() bool { return bridge.unavailable() == nil })
	if err := server.Close(); err != nil {
		t.Fatal(err)
	}
	select {
	case <-done:
	case <-time.After(time.Second):
		t.Fatal("listener did not stop on server shutdown")
	}
}

func TestMCPSpecGradleCancellation(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("requires a mock gradlew with sh")
	}
	bridge := testBridge(t)
	writeSpecGradle(t, bridge.root, `touch started; exec sleep 10`)
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	done := make(chan error, 1)
	go func() {
		_, _, err := loadProjectSpec(ctx, bridge.root, bridge.build, ":koreSpec")
		done <- err
	}()
	awaitBridge(t, func() bool {
		_, err := os.Stat(filepath.Join(bridge.root, "started"))
		return err == nil
	})
	cancel()
	select {
	case err := <-done:
		if !errors.Is(err, context.Canceled) {
			t.Fatal(err)
		}
	case <-time.After(time.Second):
		t.Fatal("Gradle still running after call cancellation")
	}
}

func TestGivenBridgeResponses_whenCallingMCP_thenOnlyStandaloneErrorsFail(t *testing.T) {
	bridge := testBridge(t)
	session := connectTestMCP(t, newKoreMCP(bridge, ":koreSpec"))
	connect := testWebSocket(t, bridge, 0)
	conn, hello := connect(func(challenge bridgeMessage) bridgeMessage {
		nonce := strings.Repeat("cd", 32)
		return bridgeMessage{Type: "hello", Protocol: bridgeProtocol, Nonce: nonce, Project: bridge.projectID,
			Proof: bridgeProof(bridge.key, "app", challenge.Nonce, nonce), Name: "demo", Platform: "desktop", Version: "1"}
	})
	data, err := os.ReadFile("testdata/driver-tools.json")
	if err != nil {
		t.Fatal(err)
	}
	var tools []bridgeTool
	if err := json.Unmarshal(data, &tools); err != nil {
		t.Fatal(err)
	}
	full := bytes.Replace(testSpec(t), []byte(`"route": {`), []byte(`"driver":false,"route": {`), 1)
	writeTestMessage(t, conn, bridgeMessage{Type: "spec", Spec: full, Tools: tools})
	awaitBridge(t, func() bool {
		captured, err := os.ReadFile(filepath.Join(bridge.build, "kore-spec-captured.json"))
		return err == nil && bytes.Contains(captured, []byte(`"driver":false`))
	})
	// The connected tool must still return its live response, including revocations.
	for _, tc := range []struct {
		name    string
		failure *bridgeError
		result  string
	}{
		{"kore_route", nil, `{"to":"main","direct":false,"path":[]}`},
		{"kore_spec", nil, `{"schemaVersion":4,"modules":[]}`},
		{"kore_spec", &bridgeError{"forbidden", "Spec access revoked"}, ""},
		{"kore_navigate", &bridgeError{"unknown_route", "The requested route is not registered"}, ""},
		{"kore_navigate", &bridgeError{"validation", "/id: Must be positive"}, ""},
		{"kore_dispatch", nil, `{"stateAvailable":false,"state":null,"effects":[],"navigation":[],"error":{"code":"execution","message":"Action failed"}}`},
	} {
		args := map[string]any{"app": hello.ID, "type": "main", "json": map[string]any{"id": 0}}
		switch tc.name {
		case "kore_spec":
			args = map[string]any{"app": hello.ID, "refresh": true}
		case "kore_route":
			args = map[string]any{"to": "main"}
		case "kore_dispatch":
			args["screen"] = "1"
			args["type"] = "open"
		}
		replies := make(chan *mcp.CallToolResult, 1)
		go func() {
			result, err := session.CallTool(t.Context(), &mcp.CallToolParams{Name: tc.name, Arguments: args})
			if err != nil {
				t.Error(err)
			}
			replies <- result
		}()
		request := readTestMessage(t, conn)
		if request.Name != tc.name || (tc.name == "kore_spec" && string(request.Arguments) != "{}") {
			t.Fatalf("call: %+v", request)
		}
		writeTestMessage(t, conn, bridgeMessage{ID: request.ID, Error: tc.failure, Result: json.RawMessage(tc.result)})
		result := <-replies
		if result == nil || result.IsError != (tc.failure != nil) || len(result.Content) != 1 {
			t.Fatalf("response: %+v", result)
		}
		got := result.Content[0].(*mcp.TextContent).Text
		want := tc.result
		if tc.failure != nil {
			encoded, _ := json.Marshal(tc.failure)
			want = string(encoded)
		}
		if got != want {
			t.Fatalf("text: %s, want: %s", got, want)
		}
	}
}
