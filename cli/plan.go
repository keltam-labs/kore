package kore

import (
	"bytes"
	"crypto/sha256"
	"embed"
	"errors"
	"fmt"
	"html"
	"io/fs"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"sort"
	"strconv"
	"strings"
	"syscall"
	"text/template"
	"unicode"
	"unicode/utf16"
)

//go:embed templates
var files embed.FS

var templates = template.Must(template.New("").Funcs(template.FuncMap{
	"lower":              strings.ToLower,
	"lowerFirst":         func(name string) string { return strings.ToLower(name[:1]) + name[1:] },
	"shortName":          shortName,
	"htmlEscape":         html.EscapeString,
	"quote":              kotlinString,
	"namedCall":          namedCall,
	"split":              strings.Fields,
	"featurePackageName": featurePackageName,
	"usecaseBase":        func(name string) string { return strings.TrimSuffix(name, "UC") },
	"apiBase":            func(name string) string { return strings.TrimSuffix(name, "RemoteDS") },
}).ParseFS(files, "templates/project/*.tmpl", "templates/component/*.tmpl"))

// E1 splits two or more arguments. For one, short-expression measures the entire
// line (including indentation and trailing content) in UTF-16 code units.
func namedCall(limit int, prefix, tail string, args ...string) string {
	args = slices.DeleteFunc(args, func(arg string) bool { return arg == "" })
	if len(args) == 0 {
		return prefix + "()" + tail
	}
	if len(args) == 1 {
		line := prefix + "(" + args[0] + ")" + tail
		if len(utf16.Encode([]rune(line))) <= limit {
			return line
		}
	}
	indent := prefix[:len(prefix)-len(strings.TrimLeft(prefix, " "))]
	next := "\n" + indent + "    "
	return prefix + "(" + next + strings.Join(args, ","+next) + ",\n" + indent + ")" + tail
}

func kotlinString(value string) string {
	var result strings.Builder
	result.WriteByte('"')
	for _, char := range value {
		switch char {
		case '"', '\\', '$':
			result.WriteByte('\\')
			result.WriteRune(char)
		case '\n':
			result.WriteString(`\n`)
		case '\r':
			result.WriteString(`\r`)
		case '\t':
			result.WriteString(`\t`)
		default:
			if unicode.IsControl(char) {
				fmt.Fprintf(&result, `\u%04x`, char)
			} else {
				result.WriteRune(char)
			}
		}
	}
	result.WriteByte('"')
	return result.String()
}

type change struct {
	data          []byte
	old           []byte
	mode          fs.FileMode
	oldMode       fs.FileMode
	exists        bool
	edit          bool
	replace       bool
	remove        bool
	generatedHash string
}

const defaultLineLength = 120

// The CLI uses shared Kotlin sections from the root. ktlint also resolves
// path patterns and files in each subdirectory.
func kotlinLineLength(root string) int {
	data, err := os.ReadFile(filepath.Join(root, ".editorconfig"))
	if err != nil {
		return defaultLineLength
	}
	limit := defaultLineLength
	kotlin := false
	for line := range strings.SplitSeq(string(data), "\n") {
		line = strings.TrimSpace(line)
		if strings.HasPrefix(line, "[") {
			switch line {
			case "[*]", "[*.kt]", "[*.{kt,kts}]", "[*.{kts,kt}]":
				kotlin = true
			default:
				kotlin = false
			}
			continue
		}
		key, value, ok := strings.Cut(line, "=")
		if kotlin && ok && strings.EqualFold(strings.TrimSpace(key), "max_line_length") {
			value = strings.TrimSpace(value)
			if n, err := strconv.Atoi(value); err == nil && n > 0 {
				limit = n
			} else if strings.EqualFold(value, "unset") {
				limit = defaultLineLength
			}
		}
	}
	return limit
}

type plan struct {
	root    string
	changes map[string]*change
	paths   []string
	err     error
	link    func(string, string) error
}

func makePlan(root string) plan {
	return plan{root: root, changes: make(map[string]*change), link: os.Link}
}

func (p *plan) add(path string, data []byte, mode fs.FileMode) {
	if p.err != nil {
		return
	}
	if _, ok := p.changes[path]; ok {
		p.err = fmt.Errorf("path generated twice: %s", path)
		return
	}
	p.changes[path] = &change{data: data, mode: mode}
}

// E4 groups platform packages after other imports.
func importKey(line string) string {
	for index, prefix := range []string{"java.", "javax.", "kotlin."} {
		if strings.HasPrefix(line, "import "+prefix) {
			return string(rune('1'+index)) + line
		}
	}
	return "0" + line
}

func (p *plan) render(path, name string, data any) {
	if p.err != nil {
		return
	}
	var buf bytes.Buffer
	if err := templates.ExecuteTemplate(&buf, name+".tmpl", data); err != nil {
		p.err = fmt.Errorf("could not generate %s: %w", path, err)
		return
	}
	var lines []string
	for line := range strings.SplitSeq(buf.String(), "\n") {
		trimmed := strings.TrimRight(line, " \t")
		if trimmed != "" || line == "" {
			lines = append(lines, trimmed)
		}
	}
	if strings.HasSuffix(path, ".kt") {
		// Preserve the selected package and convert hyphenated features (my-profile → my_profile).
		if m, ok := data.(model); ok && strings.Contains(m.Package, "_") {
			suppression := `@file:Suppress("ktlint:standard:package-name")`
			if strings.HasPrefix(lines[0], "@file:") {
				lines = append([]string{suppression}, lines...)
			} else {
				lines = append([]string{suppression, ""}, lines...)
			}
		}
		// The app package can sort before or after Kore imports.
		for i, line := range lines {
			if strings.HasPrefix(line, "import ") {
				end := i + 1
				for end < len(lines) && strings.HasPrefix(lines[end], "import ") {
					end++
				}
				slices.SortFunc(lines[i:end], func(a, b string) int {
					return strings.Compare(importKey(a), importKey(b))
				})
				break
			}
		}
	}
	body := strings.TrimRight(strings.Join(lines, "\n"), "\n") + "\n"
	p.add(path, []byte(body), 0644)
}

func (p *plan) copy(path, asset string, mode fs.FileMode) {
	data, err := files.ReadFile("templates/" + asset)
	if err != nil {
		p.err = fmt.Errorf("missing resource %s: %w", asset, err)
		return
	}
	p.add(path, data, mode)
}

// insert retains the marker for future insertions and requires it on a single line.
func (p *plan) insert(path, marker, content string) {
	p.insertInBlock(path, marker, content, nil)
}

// editable returns the pending file or a copy the plan can modify.
func (p *plan) editable(path, marker string) *change {
	if p.err != nil {
		return nil
	}
	entry, pending := p.changes[path]
	if !pending {
		absolute := filepath.Join(p.root, path)
		if err := checkParents(filepath.Dir(absolute)); err != nil {
			p.err = err
			return nil
		}
		info, err := os.Lstat(absolute)
		if err != nil {
			p.err = fmt.Errorf("add %s to %s: %w", marker, path, err)
			return nil
		}
		if !info.Mode().IsRegular() {
			p.err = fmt.Errorf("%s must be a regular file", path)
			return nil
		}
		data, err := os.ReadFile(absolute)
		if err != nil {
			p.err = fmt.Errorf("could not read %s: %w", path, err)
			return nil
		}
		entry = &change{data: data, old: data, mode: info.Mode().Perm(), edit: true}
	}
	return entry
}

// peers allows declarations to be reused within the same contiguous block.
func (p *plan) insertInBlock(path, marker, content string, peers *regexp.Regexp) {
	entry := p.editable(path, marker)
	if entry == nil {
		return
	}
	original := string(entry.data)
	newline := "\n"
	if strings.Contains(original, "\r\n") {
		newline = "\r\n"
	}
	lines := strings.Split(strings.ReplaceAll(original, "\r\n", "\n"), "\n")
	index := -1
	for i, line := range lines {
		if strings.TrimSpace(line) == marker {
			if index != -1 {
				p.err = fmt.Errorf("keep only one %s marker in %s", marker, path)
				return
			}
			index = i
		}
	}
	if index == -1 {
		p.err = fmt.Errorf("missing marker %s in %s, add it at the insertion point", marker, path)
		return
	}
	indent := lines[index][:len(lines[index])-len(strings.TrimLeft(lines[index], " \t"))]
	block := strings.Split(content, "\n")
	for i, line := range block {
		block[i] = indent + line
	}
	for end := index; end >= len(block); end-- {
		if slices.Equal(lines[end-len(block):end], block) {
			return
		}
		line, sameIndent := strings.CutPrefix(lines[end-1], indent)
		if peers == nil || !sameIndent || !peers.MatchString(line) {
			break
		}
	}
	lines = append(lines[:index:index], append(block, lines[index:]...)...)
	entry.data = []byte(strings.Join(lines, newline))
	if !entry.edit || !bytes.Equal(entry.data, entry.old) {
		p.changes[path] = entry
	}
}

func checkParents(dir string) error {
	next := filepath.Dir(dir)
	if next != dir {
		if err := checkParents(next); err != nil {
			return err
		}
	}
	info, err := os.Lstat(dir)
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	if err != nil {
		return fmt.Errorf("could not inspect %s: %w", dir, err)
	}
	if !info.IsDir() {
		return fmt.Errorf("%s must be a real directory", dir)
	}
	return nil
}

func (p *plan) prepare(force bool, r *report) error {
	if p.err != nil {
		return p.err
	}
	for path := range p.changes {
		p.paths = append(p.paths, path)
	}
	sort.Strings(p.paths)
	writes := make([]string, 0, len(p.paths))
	var conflicts []string
	for _, path := range p.paths {
		entry := p.changes[path]
		absolute := filepath.Join(p.root, path)
		if err := checkParents(filepath.Dir(absolute)); err != nil {
			return err
		}
		info, err := os.Lstat(absolute)
		if errors.Is(err, os.ErrNotExist) && entry.remove {
			continue
		}
		if errors.Is(err, os.ErrNotExist) && !entry.edit {
			r.Created = append(r.Created, path)
			writes = append(writes, path)
			continue
		}
		if err != nil {
			return fmt.Errorf("could not inspect %s: %w", path, err)
		}
		if !info.Mode().IsRegular() {
			return fmt.Errorf("%s must be a regular file", path)
		}
		if !entry.edit && !force && !entry.replace && !entry.remove {
			conflicts = append(conflicts, path)
			continue
		}
		old, err := os.ReadFile(absolute)
		if err != nil {
			return fmt.Errorf("could not read %s: %w", path, err)
		}
		if entry.edit && !bytes.Equal(old, entry.old) {
			return fmt.Errorf("%s changed during planning", path)
		}
		entry.old, entry.exists, entry.oldMode = old, true, info.Mode().Perm()
		if entry.remove {
			if !force && entry.generatedHash != fmt.Sprintf("%x", sha256.Sum256(old)) {
				return fmt.Errorf("could not delete %s: content changed or no hash recorded. Use --force to delete it", path)
			}
			r.Removed = append(r.Removed, path)
			writes = append(writes, path)
		} else if !bytes.Equal(old, entry.data) || entry.oldMode != entry.mode {
			r.Modified = append(r.Modified, path)
			writes = append(writes, path)
		}
	}
	if len(conflicts) != 0 {
		return fmt.Errorf("these files already exist: %s. Use --force to overwrite them", strings.Join(conflicts, ", "))
	}
	p.paths = writes
	return nil
}

func (p *plan) write(r *report) (err error) {
	var dirs, written []string
	staged := make(map[string]string)
	defer func() {
		if err != nil {
			err = errors.Join(err, p.rollback(written, staged, r))
		}
		for _, path := range staged {
			os.Remove(path)
		}
		if err != nil {
			for i := len(dirs) - 1; i >= 0; i-- {
				os.Remove(dirs[i])
			}
		}
	}()

	for _, path := range p.paths {
		entry := p.changes[path]
		absolute := filepath.Join(p.root, path)
		if err := makeDirs(filepath.Dir(absolute), &dirs); err != nil {
			return fmt.Errorf("could not create the directory for %s: %w", path, err)
		}
		file, err := os.CreateTemp(filepath.Dir(absolute), ".kore-*")
		if err != nil {
			return fmt.Errorf("could not stage %s: %w", path, err)
		}
		staged[path] = file.Name()
		data, mode := entry.data, entry.mode
		if entry.remove {
			data, mode = entry.old, entry.oldMode
		}
		_, writeErr := file.Write(data)
		if err := errors.Join(writeErr, file.Chmod(mode), file.Close()); err != nil {
			return fmt.Errorf("could not stage %s: %w", path, err)
		}
	}
	for _, path := range p.paths {
		entry := p.changes[path]
		absolute := filepath.Join(p.root, path)
		if entry.exists {
			info, statErr := os.Lstat(absolute)
			if statErr != nil || !info.Mode().IsRegular() {
				return fmt.Errorf("%s changed during write", path)
			}
			current, err := os.ReadFile(absolute)
			if err != nil || !bytes.Equal(current, entry.old) {
				return fmt.Errorf("%s changed during write", path)
			}
			if entry.remove {
				if err := os.Remove(absolute); err != nil {
					return fmt.Errorf("could not delete %s: %w", path, err)
				}
			} else if err := os.Rename(staged[path], absolute); err != nil {
				return fmt.Errorf("could not replace %s: %w", path, err)
			}
		} else if err := p.create(staged[path], absolute, entry); err != nil {
			return fmt.Errorf("could not create %s: %w", path, err)
		}
		written = append(written, path)
	}
	return nil
}

func (p *plan) create(staged, absolute string, entry *change) error {
	err := p.link(staged, absolute)
	if !errors.Is(err, errors.ErrUnsupported) && !errors.Is(err, syscall.ENOTSUP) &&
		!errors.Is(err, syscall.EPERM) &&
		!errors.Is(err, syscall.EXDEV) && !errors.Is(err, syscall.ENOSYS) {
		return err
	}

	file, err := os.OpenFile(absolute, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
	if err != nil {
		return err
	}
	_, writeErr := file.Write(entry.data)
	info, statErr := file.Stat()
	err = errors.Join(writeErr, file.Chmod(entry.mode), statErr, file.Close())
	if err != nil && statErr == nil {
		current, lookupErr := os.Lstat(absolute)
		if lookupErr == nil && os.SameFile(info, current) {
			err = errors.Join(err, os.Remove(absolute))
		}
	}
	return err
}

func (p *plan) rollback(written []string, staged map[string]string, r *report) error {
	var err error
	for i := len(written) - 1; i >= 0; i-- {
		path := written[i]
		entry := p.changes[path]
		absolute := filepath.Join(p.root, path)
		if checkErr := checkParents(filepath.Dir(absolute)); checkErr != nil {
			r.RollbackSkipped = append(r.RollbackSkipped, path)
			err = errors.Join(err, fmt.Errorf("could not roll back %s: %w", path, checkErr))
			continue
		}
		if entry.remove {
			original := &change{data: entry.old, mode: entry.oldMode}
			if restoreErr := p.create(staged[path], absolute, original); restoreErr != nil {
				r.RollbackSkipped = append(r.RollbackSkipped, path)
				err = errors.Join(err, fmt.Errorf("could not restore %s: %w", path, restoreErr))
			}
			continue
		}
		info, statErr := os.Lstat(absolute)
		if statErr != nil || !info.Mode().IsRegular() {
			r.RollbackSkipped = append(r.RollbackSkipped, path)
			err = errors.Join(err, fmt.Errorf("could not roll back %s: no longer an accessible regular file", path))
			continue
		}
		current, readErr := os.ReadFile(absolute)
		if readErr != nil || sha256.Sum256(current) != sha256.Sum256(entry.data) {
			r.RollbackSkipped = append(r.RollbackSkipped, path)
			if readErr != nil {
				err = errors.Join(err, fmt.Errorf("could not roll back %s: %w", path, readErr))
			} else {
				err = errors.Join(err, fmt.Errorf("could not roll back %s: content changed after the write", path))
			}
			continue
		}
		if entry.exists {
			if writeErr := os.WriteFile(absolute, entry.old, entry.oldMode); writeErr != nil {
				err = errors.Join(err, fmt.Errorf("could not restore %s: %w", path, writeErr))
			} else if chmodErr := os.Chmod(absolute, entry.oldMode); chmodErr != nil {
				err = errors.Join(err, fmt.Errorf("could not restore permissions for %s: %w", path, chmodErr))
			}
		} else if removeErr := os.Remove(absolute); removeErr != nil {
			err = errors.Join(err, fmt.Errorf("could not delete %s: %w", path, removeErr))
		}
	}
	return err
}

func makeDirs(dir string, created *[]string) error {
	info, err := os.Lstat(dir)
	if err == nil {
		if !info.IsDir() {
			return fmt.Errorf("%s must be a real directory", dir)
		}
		return nil
	}
	if !errors.Is(err, os.ErrNotExist) {
		return err
	}
	if err := makeDirs(filepath.Dir(dir), created); err != nil {
		return err
	}
	if err := os.Mkdir(dir, 0755); err != nil {
		return err
	}
	*created = append(*created, dir)
	return nil
}
