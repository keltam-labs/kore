package kore

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
)

var version = "0.3.0"

const usage = `Uso:
  kore init <nombre> --package <com.ejemplo.app> [--web [--web-base-path <ruta>]] [--no-shell] [--dir <ruta>] [--kore-version <v>] [--maven-local] [--link-scheme <esquema>] [--link-domains <dominio,...>]
    Para desplegar Web en una subruta (como GitHub Pages de proyecto), usa --web-base-path.
  kore new feature <nombre>
  kore new screen <feature> <Nombre> [--graph <Grafo>] [--shell <Clave>] [--description <texto>] [--deep-link <patrón> | --route-args <campo,...>]
    Cada marcador {campo} de --deep-link genera un argumento obligatorio de la ruta.
  kore new graph <Nombre> [--shell <Clave>] [--host <Clave>]
  kore new shell <Nombre>
  kore new usecase <feature> <Nombre> [--params] [--result]
  kore new repository <feature> <Nombre>
  kore new datasource <feature> <Nombre> --remote|--local
  kore new api <feature> <Nombre>
  kore new test <feature> <Clase>
  kore docs [--spec <archivo>] [--out <directorio>] [--observed[=<archivo>]] [--check] [--force]
  kore mcp [--dir <ruta>]
  kore version

Opciones de init y new: --dry-run, --json, --force
`

type options struct {
	args  []string
	flags map[string]string
}

func (o options) has(flag string) bool {
	_, ok := o.flags[flag]
	return ok
}

func parse(args []string) (options, error) {
	o := options{flags: make(map[string]string)}
	for i := 0; i < len(args); i++ {
		arg := args[i]
		if !strings.HasPrefix(arg, "-") {
			o.args = append(o.args, arg)
			continue
		}
		if !strings.HasPrefix(arg, "--") {
			return o, fmt.Errorf("opción desconocida %q", arg)
		}
		flag, value, inline := strings.Cut(strings.TrimPrefix(arg, "--"), "=")
		if o.has(flag) {
			return o, fmt.Errorf("opción repetida --%s", flag)
		}
		switch flag {
		case "check", "dry-run", "json", "force", "web", "no-shell", "maven-local", "params", "result", "local", "remote", "help":
			if inline {
				return o, fmt.Errorf("--%s no recibe un valor", flag)
			}
		case "spec", "out", "package", "dir", "kore-version", "description", "graph", "shell", "host", "deep-link", "route-args", "link-scheme", "link-domains", "web-base-path":
			if !inline {
				i++
				if i == len(args) || strings.HasPrefix(args[i], "--") {
					return o, fmt.Errorf("falta el valor de --%s", flag)
				}
				value = args[i]
			}
			if value == "" && flag != "description" {
				return o, fmt.Errorf("falta el valor de --%s", flag)
			}
		case "observed":
			if inline && value == "" {
				return o, errors.New("falta el valor de --observed")
			}
		default:
			return o, fmt.Errorf("opción desconocida --%s", flag)
		}
		o.flags[flag] = value
	}
	return o, nil
}

func (o options) validate(count int, allowed ...string) error {
	if len(o.args) != count {
		return errors.New("cantidad de argumentos incorrecta, consulta kore --help")
	}
	for _, flag := range []string{"dry-run", "json", "force"} {
		allowed = append(allowed, flag)
	}
	for flag := range o.flags {
		if !slices.Contains(allowed, flag) {
			return fmt.Errorf("--%s no corresponde a este comando", flag)
		}
	}
	return nil
}

type config struct {
	Name        string           `json:"name,omitempty"`
	BasePackage string           `json:"basePackage"`
	KoreVersion string           `json:"koreVersion"`
	Targets     []string         `json:"targets"`
	Web         *webConfig       `json:"web,omitempty"`
	DeepLinks   *deepLinksConfig `json:"deepLinks,omitempty"`
	MCP         *mcpConfig       `json:"mcp,omitempty"`
}

type webConfig struct {
	BasePath *string `json:"basePath,omitempty"`
}

const defaultWebBasePath = "/"

var (
	webBasePath = regexp.MustCompile(`^/([^/?#\\[:cntrl:]][^?#\\[:cntrl:]]*/)?$`)
	projectName = regexp.MustCompile(`^[A-Za-z][A-Za-z0-9_-]*$`)
	featureName = regexp.MustCompile(`^[a-z][a-z0-9]*(-[a-z][a-z0-9]*)*$`)
	className   = regexp.MustCompile(`^[A-Z][A-Za-z0-9]*$`)
	basePackage = regexp.MustCompile(`^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$`)
	versionName = regexp.MustCompile(`^[0-9]+\.[0-9]+\.[0-9]+([-+][A-Za-z0-9.+-]+)?$`)
)

func identifier(name string) string {
	// Palabras reservadas de Kotlin y Java que no pueden formar parte de un paquete Android.
	const reserved = " as break class continue do else false for fun if in interface is null object package return super this throw true try typealias typeof val var when while abstract assert boolean byte case catch char const default double enum extends final finally float goto implements import instanceof int long native new private protected public record short static strictfp switch synchronized throws transient void volatile "
	if strings.Contains(reserved, " "+name+" ") {
		return name + "_"
	}
	return name
}

func (c config) validate() error {
	if c.Web != nil && c.Web.BasePath != nil && !webBasePath.MatchString(*c.Web.BasePath) {
		return fmt.Errorf("web.basePath debe ser una ruta del sitio que empiece y termine en /: %q", *c.Web.BasePath)
	}
	if c.DeepLinks != nil {
		if err := c.DeepLinks.validate(); err != nil {
			return err
		}
	}
	if c.MCP != nil {
		if err := c.MCP.validate(); err != nil {
			return err
		}
	}
	if !basePackage.MatchString(c.BasePackage) {
		return errors.New("paquete inválido, usa el formato --package com.ejemplo.app")
	}
	for _, part := range strings.Split(c.BasePackage, ".") {
		if identifier(part) != part {
			return fmt.Errorf("paquete inválido, %q es una palabra reservada", part)
		}
	}
	if !versionName.MatchString(c.KoreVersion) {
		return errors.New("versión inválida, usa --kore-version con el formato 0.3.0")
	}
	return nil
}

var errProjectNotFound = errors.New("no se encontró kore.json, ejecuta kore init primero")

func findProject(dir string) (string, config, error) {
	for {
		file := filepath.Join(dir, "kore.json")
		data, err := os.ReadFile(file)
		if err == nil {
			var c config
			if err := json.Unmarshal(data, &c); err != nil {
				return "", c, fmt.Errorf("kore.json inválido: %w", err)
			}
			err := c.validate()
			if err == nil {
				c.setDeepLinkDefaults()
				if c.Web == nil && slices.Contains(c.Targets, "web") {
					c.Web = &webConfig{}
				}
				if c.Web != nil && c.Web.BasePath == nil {
					c.Web.BasePath = new(defaultWebBasePath)
				}
			}
			return dir, c, err
		}
		if !errors.Is(err, os.ErrNotExist) {
			return "", config{}, fmt.Errorf("no se pudo leer kore.json: %w", err)
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			return "", config{}, errProjectNotFound
		}
		dir = parent
	}
}

type report struct {
	RollbackSkipped []string `json:"-"`
	Created         []string `json:"created"`
	Modified        []string `json:"modified"`
	Removed         []string `json:"removed,omitempty"`
	Warnings        []string `json:"warnings,omitempty"`
	Next            []string `json:"next"`
	Version         string   `json:"version,omitempty"`
	Help            string   `json:"help,omitempty"`
}

// Run ejecuta un comando de la CLI y devuelve su código de salida.
func Run(args []string, cwd string, stdout, stderr io.Writer) int {
	o, err := parse(args)
	machine := o.has("json") || (err != nil && slices.Contains(args, "--json"))
	var result report
	if err == nil {
		if len(o.args) > 0 && o.args[0] == "mcp" && !o.has("help") {
			err = runMCP(o, cwd, stdout, stderr)
			if err == nil {
				return 0
			}
		} else {
			result, err = execute(o, cwd)
		}
	}
	if err != nil {
		if machine {
			json.NewEncoder(stderr).Encode(struct {
				Error           string   `json:"error"`
				RollbackSkipped []string `json:"rollbackSkipped,omitempty"`
			}{err.Error(), result.RollbackSkipped})
		} else {
			fmt.Fprintln(stderr, "Error:", err)
		}
		return 1
	}
	if machine {
		json.NewEncoder(stdout).Encode(result)
		return 0
	}
	if result.Help != "" {
		fmt.Fprint(stdout, result.Help)
		return 0
	}
	if result.Version != "" {
		fmt.Fprintln(stdout, "kore "+result.Version)
		return 0
	}
	if o.has("dry-run") {
		fmt.Fprintln(stdout, "Simulación")
	}
	for _, path := range result.Created {
		fmt.Fprintln(stdout, "Crear:", path)
	}
	for _, path := range result.Modified {
		fmt.Fprintln(stdout, "Modificar:", path)
	}
	for _, path := range result.Removed {
		fmt.Fprintln(stdout, "Eliminar:", path)
	}
	for _, warning := range result.Warnings {
		fmt.Fprintln(stderr, "Aviso:", warning)
	}
	for _, cmd := range result.Next {
		fmt.Fprintln(stdout, "Siguiente:", cmd)
	}
	return 0
}

func execute(o options, cwd string) (report, error) {
	r := report{Created: []string{}, Modified: []string{}, Next: []string{}}
	if o.has("help") || slices.Equal(o.args, []string{"help"}) {
		if len(o.args) > 0 && o.args[0] == "docs" {
			r.Help = docsUsage
			return r, nil
		}
		r.Help = usage
		return r, nil
	}
	if len(o.args) == 0 {
		return r, errors.New("falta un comando, consulta kore --help")
	}
	if o.args[0] == "version" {
		r.Version = version
		return r, o.validate(1)
	}

	var g generator
	var err error
	switch o.args[0] {
	case "docs":
		return runDocs(o, cwd, r)
	case "init":
		g, err = initProject(o, cwd)
	case "new":
		g, err = newComponent(o, cwd)
	default:
		err = fmt.Errorf("comando desconocido %q, consulta kore --help", o.args[0])
	}
	if err != nil {
		return r, err
	}
	if err := g.plan.prepare(o.has("force"), &r); err != nil {
		return r, err
	}
	r.Next = g.next
	r.Warnings = g.warnings
	if !o.has("dry-run") {
		err = g.plan.write(&r)
	}
	return r, err
}
