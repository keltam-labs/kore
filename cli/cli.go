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

const usage = `Usage:
  kore init <name> --package <com.example.app> [--web [--web-base-path <path>]] [--no-shell] [--dir <path>] [--kore-version <v>] [--maven-local] [--link-scheme <scheme>] [--link-domains <domain,...>]
    Use --web-base-path to deploy the web app under a subpath (such as a project site on GitHub Pages).
  kore new feature <name>
  kore new screen <feature> <Name> [--graph <Graph>] [--shell <Key>] [--description <text>] [--deep-link <pattern> | --route-args <field,...>]
    Each {field} placeholder in --deep-link generates a required route argument.
  kore new graph <Name> [--shell <Key>] [--host <Key>]
  kore new shell <Name>
  kore new usecase <feature> <Name> [--params] [--result]
  kore new repository <feature> <Name>
  kore new datasource <feature> <Name> --remote|--local
  kore new api <feature> <Name>
  kore new test <feature> <Class>
  kore docs [--spec <file>] [--out <directory>] [--observed[=<file>]] [--check] [--force]
  kore mcp [--dir <path>]
  kore version

init and new options: --dry-run, --json, --force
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
			return o, fmt.Errorf("unknown option %q", arg)
		}
		flag, value, inline := strings.Cut(strings.TrimPrefix(arg, "--"), "=")
		if o.has(flag) {
			return o, fmt.Errorf("duplicate option --%s", flag)
		}
		switch flag {
		case "check", "dry-run", "json", "force", "web", "no-shell", "maven-local", "params", "result", "local", "remote", "help":
			if inline {
				return o, fmt.Errorf("--%s does not take a value", flag)
			}
		case "spec", "out", "package", "dir", "kore-version", "description", "graph", "shell", "host", "deep-link", "route-args", "link-scheme", "link-domains", "web-base-path":
			if !inline {
				i++
				if i == len(args) || strings.HasPrefix(args[i], "--") {
					return o, fmt.Errorf("missing value for --%s", flag)
				}
				value = args[i]
			}
			if value == "" && flag != "description" {
				return o, fmt.Errorf("missing value for --%s", flag)
			}
		case "observed":
			if inline && value == "" {
				return o, errors.New("missing value for --observed")
			}
		default:
			return o, fmt.Errorf("unknown option --%s", flag)
		}
		o.flags[flag] = value
	}
	return o, nil
}

func (o options) validate(count int, allowed ...string) error {
	if len(o.args) != count {
		return errors.New("wrong number of arguments, see kore --help")
	}
	for _, flag := range []string{"dry-run", "json", "force"} {
		allowed = append(allowed, flag)
	}
	for flag := range o.flags {
		if !slices.Contains(allowed, flag) {
			return fmt.Errorf("--%s is not valid for this command", flag)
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
	// Kotlin and Java keywords that cannot appear in an Android package name.
	const reserved = " as break class continue do else false for fun if in interface is null object package return super this throw true try typealias typeof val var when while abstract assert boolean byte case catch char const default double enum extends final finally float goto implements import instanceof int long native new private protected public record short static strictfp switch synchronized throws transient void volatile "
	if strings.Contains(reserved, " "+name+" ") {
		return name + "_"
	}
	return name
}

func (c config) validate() error {
	if c.Web != nil && c.Web.BasePath != nil && !webBasePath.MatchString(*c.Web.BasePath) {
		return fmt.Errorf("web.basePath must be a site path starting and ending with /: %q", *c.Web.BasePath)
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
		return errors.New("invalid package, use the format --package com.example.app")
	}
	for _, part := range strings.Split(c.BasePackage, ".") {
		if identifier(part) != part {
			return fmt.Errorf("invalid package, %q is a reserved word", part)
		}
	}
	if !versionName.MatchString(c.KoreVersion) {
		return errors.New("invalid version, use --kore-version with a version such as 0.3.0")
	}
	return nil
}

var errProjectNotFound = errors.New("kore.json not found, run kore init first")

func findProject(dir string) (string, config, error) {
	for {
		file := filepath.Join(dir, "kore.json")
		data, err := os.ReadFile(file)
		if err == nil {
			var c config
			if err := json.Unmarshal(data, &c); err != nil {
				return "", c, fmt.Errorf("invalid kore.json: %w", err)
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
			return "", config{}, fmt.Errorf("could not read kore.json: %w", err)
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

// Run executes a CLI command and returns its exit code.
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
		fmt.Fprintln(stdout, "Dry run")
	}
	for _, path := range result.Created {
		fmt.Fprintln(stdout, "Create:", path)
	}
	for _, path := range result.Modified {
		fmt.Fprintln(stdout, "Modify:", path)
	}
	for _, path := range result.Removed {
		fmt.Fprintln(stdout, "Delete:", path)
	}
	for _, warning := range result.Warnings {
		fmt.Fprintln(stderr, "Warning:", warning)
	}
	for _, cmd := range result.Next {
		fmt.Fprintln(stdout, "Next:", cmd)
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
		return r, errors.New("missing command, see kore --help")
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
		err = fmt.Errorf("unknown command %q, see kore --help", o.args[0])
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
