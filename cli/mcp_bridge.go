package kore

import (
	"context"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"runtime"
	"slices"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/coder/websocket"
	"github.com/coder/websocket/wsjson"
)

const defaultMCPPort = 37941
const bridgeProtocol = 3
const bridgeSpecTimeout = 5 * time.Second

type mcpConfig struct {
	Port   *int   `json:"port,omitempty"`
	Module string `json:"module,omitempty"`
}

func (c mcpConfig) validate() error {
	if c.Port != nil && (*c.Port < 1 || *c.Port > 65535) {
		return errors.New("mcp.port debe estar entre 1 y 65535")
	}
	if c.Module != "" {
		for part := range strings.SplitSeq(c.Module, "/") {
			if part == "." || part == ".." || !projectName.MatchString(part) {
				return errors.New("mcp.module debe ser una ruta relativa de módulo, por ejemplo apps/main")
			}
		}
	}
	return nil
}

func loadBridgeToken(dir string) (string, error) {
	if err := os.MkdirAll(dir, 0700); err != nil {
		return "", err
	}
	info, err := os.Lstat(dir)
	if err != nil || !info.IsDir() || !bridgePermissionsOK(info.Mode(), 0700, runtime.GOOS) {
		return "", errors.New("el directorio del token MCP debe tener permisos 0700")
	}
	path := filepath.Join(dir, "token")
	if _, err := os.Lstat(path); errors.Is(err, os.ErrNotExist) {
		var random [32]byte
		rand.Read(random[:])
		tmp, err := os.CreateTemp(dir, ".token-")
		if err != nil {
			return "", err
		}
		defer os.Remove(tmp.Name())
		_, err = tmp.WriteString(hex.EncodeToString(random[:]) + "\n")
		closeErr := tmp.Close()
		if err = errors.Join(err, closeErr); err != nil {
			return "", err
		}
		if err := os.Link(tmp.Name(), path); err != nil && !errors.Is(err, os.ErrExist) {
			return "", err
		}
	}
	info, err = os.Lstat(path)
	if err != nil || !info.Mode().IsRegular() || !bridgePermissionsOK(info.Mode(), 0600, runtime.GOOS) {
		return "", errors.New("el token MCP debe ser un archivo regular con permisos 0600")
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return "", err
	}
	token := strings.TrimSpace(string(data))
	if decoded, err := hex.DecodeString(token); err != nil || len(decoded) < 32 {
		return "", errors.New("el token MCP debe contener al menos 32 bytes en hexadecimal")
	}
	return token, nil
}

func bridgePermissionsOK(mode, want os.FileMode, goos string) bool {
	return goos == "windows" || mode.Perm() == want
}

type bridgeError struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}

func (e bridgeError) Error() string { return e.Code + ": " + e.Message }

type bridgeMessage struct {
	Type      string          `json:"type,omitempty"`
	Protocol  int             `json:"protocol,omitempty"`
	Nonce     string          `json:"nonce,omitempty"`
	Project   string          `json:"project,omitempty"`
	Proof     string          `json:"proof,omitempty"`
	Name      string          `json:"name,omitempty"`
	Platform  string          `json:"platform,omitempty"`
	Version   string          `json:"version,omitempty"`
	HasJVM    bool            `json:"hasJvm,omitempty"`
	ID        string          `json:"id,omitempty"`
	Arguments json.RawMessage `json:"arguments,omitempty"`
	Result    json.RawMessage `json:"result,omitempty"`
	Error     *bridgeError    `json:"error,omitempty"`
	Spec      json.RawMessage `json:"spec,omitempty"`
	Event     json.RawMessage `json:"event,omitempty"`
	Tools     []bridgeTool    `json:"tools,omitempty"`
}

func bridgeProjectID(basePackage, name string) string {
	digest := sha256.Sum256([]byte(basePackage + "\x00" + name))
	return hex.EncodeToString(digest[:16])
}

func bridgeProjectKey(token, projectID string) []byte {
	mac := hmac.New(sha256.New, []byte(token))
	mac.Write([]byte("kore-mcp|" + projectID))
	return mac.Sum(nil)
}

func bridgeProof(key []byte, role, first, second string) string {
	mac := hmac.New(sha256.New, key)
	mac.Write([]byte(role + "|" + first + "|" + second))
	return hex.EncodeToString(mac.Sum(nil))
}

func validBridgeNonce(nonce string) bool {
	_, err := hex.DecodeString(nonce)
	return len(nonce) == 64 && err == nil
}

type bridgeTool struct {
	Name        string          `json:"name"`
	Description string          `json:"description"`
	InputSchema json.RawMessage `json:"inputSchema"`
}

type bridgeApp struct {
	ID       string `json:"id"`
	Name     string `json:"name"`
	Platform string `json:"platform"`
	Version  string `json:"version"`
	conn     *websocket.Conn
	done     chan struct{}
	mu       sync.Mutex
	pending  map[string]chan bridgeMessage
	spec     json.RawMessage
	specErr  *bridgeError
	tools    []bridgeTool
}

type appBridge struct {
	ctx        context.Context
	projectID  string
	key        []byte
	root       string
	build      string
	timeout    time.Duration
	log        func(string)
	mu         sync.Mutex
	files      sync.Mutex
	apps       map[string]*bridgeApp
	changed    func()
	next       atomic.Uint64
	bindFailed atomic.Bool
}

func (b *appBridge) unavailable() error {
	if b.bindFailed.Load() {
		return errors.New("puente no disponible: reintentando el listener local")
	}
	return nil
}

func (b *appBridge) selectApp(id string) (*bridgeApp, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if len(b.apps) == 0 {
		return nil, errors.New("no hay una app conectada")
	}
	if id != "" {
		if app := b.apps[id]; app != nil {
			return app, nil
		}
		return nil, errors.New("app desconectada o desconocida, consulta kore_apps")
	}
	if len(b.apps) > 1 {
		return nil, errors.New("app es obligatorio cuando hay varias apps conectadas, consulta kore_apps")
	}
	for _, app := range b.apps {
		return app, nil
	}
	panic("lista de apps vacía")
}

func (b *appBridge) listApps() []*bridgeApp {
	b.mu.Lock()
	defer b.mu.Unlock()
	apps := make([]*bridgeApp, 0, len(b.apps))
	for _, app := range b.apps {
		apps = append(apps, app)
	}
	slices.SortFunc(apps, func(a, b *bridgeApp) int { return strings.Compare(a.ID, b.ID) })
	return apps
}

func (b *appBridge) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if r.URL.Path != "/" {
		b.log("MCP: handshake rechazado: ruta distinta de /")
		http.NotFound(w, r)
		return
	}
	// El cliente Web puede tener otro origen. La autenticación se hace antes de registrar la sesión.
	conn, err := websocket.Accept(w, r, &websocket.AcceptOptions{InsecureSkipVerify: true})
	if err != nil {
		b.log("MCP: handshake rechazado: no se pudo negociar el upgrade WebSocket")
		return
	}
	defer conn.CloseNow()
	conn.SetReadLimit(16 << 20)
	ctx, cancel := context.WithTimeout(b.ctx, 5*time.Second)
	defer cancel()
	var random [32]byte
	rand.Read(random[:])
	nonce := hex.EncodeToString(random[:])
	if err := wsjson.Write(ctx, conn, bridgeMessage{Type: "challenge", Protocol: bridgeProtocol, Nonce: nonce}); err != nil {
		b.log("MCP: handshake rechazado: no se pudo enviar challenge")
		return
	}
	var hello bridgeMessage
	if err := wsjson.Read(ctx, conn, &hello); err != nil {
		b.log("MCP: handshake rechazado: no se recibió un hello válido dentro del plazo")
		return
	}
	var rejection *bridgeError
	switch {
	case hello.Type != "hello" || hello.Protocol != bridgeProtocol:
		rejection = &bridgeError{"unsupported_protocol", "se requiere hello con protocol 3"}
	case hello.Project != b.projectID:
		rejection = &bridgeError{"wrong_project", "la app pertenece a otro proyecto"}
	case !validBridgeNonce(hello.Nonce) || strings.EqualFold(hello.Nonce, nonce) ||
		!hmac.Equal([]byte(hello.Proof), []byte(bridgeProof(b.key, "app", nonce, hello.Nonce))):
		rejection = &bridgeError{"unauthorized", "prueba MCP inválida"}
	case hello.Name == "" || hello.Platform == "" || hello.Version == "":
		rejection = &bridgeError{"invalid_hello", "hello requiere name, platform y version"}
	}
	if rejection != nil {
		b.log("MCP: handshake rechazado: " + rejection.Message)
		_ = wsjson.Write(ctx, conn, bridgeMessage{Type: "hello_error", Protocol: bridgeProtocol, Error: rejection})
		return
	}
	app := &bridgeApp{
		ID:   "app-" + strconv.FormatUint(b.next.Add(1), 10),
		Name: hello.Name, Platform: hello.Platform, Version: hello.Version,
		conn: conn, done: make(chan struct{}), pending: make(map[string]chan bridgeMessage),
	}
	if err := wsjson.Write(ctx, conn, bridgeMessage{Type: "hello_ok", Protocol: bridgeProtocol, ID: app.ID, Proof: bridgeProof(b.key, "cli", hello.Nonce, nonce)}); err != nil {
		b.log("MCP: handshake rechazado: no se pudo enviar hello_ok")
		return
	}
	cancel()
	specCtx, cancelSpec := context.WithTimeout(b.ctx, bridgeSpecTimeout)
	var catalog bridgeMessage
	err = wsjson.Read(specCtx, conn, &catalog)
	timedOut := errors.Is(specCtx.Err(), context.DeadlineExceeded)
	cancelSpec()
	switch {
	case b.ctx.Err() != nil:
		return
	case err != nil && timedOut:
		b.log(fmt.Sprintf("MCP: sesión %s cerrada: no llegó el primer spec en %s", app.ID, bridgeSpecTimeout))
		return
	case err != nil || catalog.Type != "spec":
		b.log("MCP: sesión " + app.ID + " cerrada: se esperaba un mensaje spec después de hello_ok")
		return
	}
	b.setAppCatalog(app, &catalog)
	b.mu.Lock()
	b.apps[app.ID] = app
	b.mu.Unlock()
	defer func() {
		b.mu.Lock()
		delete(b.apps, app.ID)
		close(app.done)
		b.mu.Unlock()
		if b.changed != nil {
			b.changed()
		}
	}()
	if b.changed != nil {
		b.changed()
	}
	if !hello.HasJVM && catalog.Error == nil {
		b.persist("kore-spec-captured.json", catalog.Spec)
	}
	heartbeat, stop := context.WithCancel(b.ctx)
	defer stop()
	go func() {
		ticker := time.NewTicker(20 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-heartbeat.Done():
				return
			case <-ticker.C:
				ping, cancel := context.WithTimeout(heartbeat, 5*time.Second)
				err := conn.Ping(ping)
				cancel()
				if err != nil {
					conn.CloseNow()
					return
				}
			}
		}
	}()
	for {
		var msg bridgeMessage
		if err := wsjson.Read(b.ctx, conn, &msg); err != nil {
			return
		}
		switch msg.Type {
		case "spec":
			b.setAppCatalog(app, &msg)
			if b.changed != nil {
				b.changed()
			}
			if !hello.HasJVM && msg.Error == nil {
				b.persist("kore-spec-captured.json", msg.Spec)
			}
		case "navigation":
			var event observedEvent
			if json.Unmarshal(msg.Event, &event) == nil && validObserved(event) {
				b.persist("observed.jsonl", msg.Event)
			}
		case "":
			app.mu.Lock()
			if reply := app.pending[msg.ID]; reply != nil && (msg.Error != nil || len(msg.Result) != 0) {
				delete(app.pending, msg.ID)
				reply <- msg
			}
			app.mu.Unlock()
		}
	}
}

func (b *appBridge) setAppCatalog(app *bridgeApp, msg *bridgeMessage) {
	// La captura conserva msg.Spec en la versión que envió la app.
	var normalized json.RawMessage
	if msg.Error == nil {
		if doc, err := readSpec(msg.Spec); err != nil {
			msg.Error = &bridgeError{"invalid_spec", "spec inválido: " + err.Error()}
			b.log("MCP: la app envió un spec inválido")
		} else {
			normalized = doc.raw
		}
	}
	app.mu.Lock()
	app.spec = normalized
	app.specErr = msg.Error
	app.tools = msg.Tools
	app.mu.Unlock()
}

func (b *appBridge) call(ctx context.Context, app *bridgeApp, name string, args json.RawMessage) (json.RawMessage, error) {
	ctx, cancel := context.WithTimeout(ctx, b.timeout)
	defer cancel()
	id := strconv.FormatUint(b.next.Add(1), 10)
	reply := make(chan bridgeMessage, 1)
	app.mu.Lock()
	app.pending[id] = reply
	app.mu.Unlock()
	defer func() {
		app.mu.Lock()
		delete(app.pending, id)
		app.mu.Unlock()
	}()
	if err := wsjson.Write(ctx, app.conn, bridgeMessage{ID: id, Name: name, Arguments: args}); err != nil {
		return nil, errors.New("no se pudo enviar la llamada a la app")
	}
	select {
	case msg := <-reply:
		if msg.Error != nil {
			return nil, msg.Error
		}
		return msg.Result, nil
	case <-app.done:
		return nil, errors.New("la app se desconectó durante la llamada")
	case <-ctx.Done():
		return nil, fmt.Errorf("llamada a la app interrumpida: %w", ctx.Err())
	}
}

func (b *appBridge) persist(name string, data json.RawMessage) {
	b.files.Lock()
	defer b.files.Unlock()
	if err := b.writeEvent(name, data); err != nil {
		b.log("MCP: no se pudo guardar " + name + ": " + err.Error())
	}
}

func (b *appBridge) writeEvent(name string, data json.RawMessage) error {
	rel, err := filepath.Rel(b.root, b.build)
	if err != nil {
		return err
	}
	root, err := os.OpenRoot(b.root)
	if err != nil {
		return err
	}
	defer root.Close()
	if err := root.MkdirAll(rel, 0755); err != nil {
		return err
	}
	path := filepath.Join(rel, name)
	if name == "observed.jsonl" {
		file, err := root.OpenFile(path, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0600)
		if err != nil {
			return err
		}
		line, err := json.Marshal(data)
		if err == nil {
			_, err = file.Write(append(line, '\n'))
		}
		return errors.Join(err, file.Close())
	}
	tmp := filepath.Join(rel, ".mcp-spec-"+rand.Text())
	file, err := root.OpenFile(tmp, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
	if err != nil {
		return err
	}
	defer root.Remove(tmp)
	_, err = file.Write(append(data, '\n'))
	if err := errors.Join(err, file.Close()); err != nil {
		return err
	}
	if err := root.Rename(tmp, path); err != nil {
		return err
	}
	return nil
}
