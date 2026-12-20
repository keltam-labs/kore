package kore

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"sync"
	"time"
)

type projectSpec struct {
	data json.RawMessage
	doc  specDocument
}

type specLoad struct {
	done  chan struct{}
	file  projectFile
	spec  *projectSpec
	err   error
	index *indexLoad
}

type indexLoad struct {
	file     projectFile
	done     chan struct{}
	previous <-chan struct{}
	entries  []docsEntry
	err      error
}

type mcpProject struct {
	root, build, task string
	mu                sync.Mutex
	loading, current  *specLoad
	jsonlIndex        *indexLoad
}

func (p *mcpProject) diskSpec(ctx context.Context, refresh bool) (*specLoad, error) {
	p.mu.Lock()
	if load := p.loading; load != nil {
		p.mu.Unlock()
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-load.done:
			return load, load.err
		}
	}
	if load := p.current; !refresh && load != nil && load.file.current() {
		p.mu.Unlock()
		return load, nil
	}
	load := &specLoad{done: make(chan struct{})}
	p.loading = load
	p.current = nil
	p.mu.Unlock()

	// Concurrent calls wait for the result without holding the mutex.
	buildCtx, cancel := context.WithTimeout(ctx, 10*time.Minute)
	defer cancel()
	load.file, load.spec, load.err = loadProjectSpec(buildCtx, p.root, p.build, p.task)

	p.mu.Lock()
	if load.err == nil {
		p.current = load
	}
	p.loading = nil
	close(load.done)
	p.mu.Unlock()
	return load, load.err
}

func (p *mcpProject) index(ctx context.Context, refresh bool) ([]docsEntry, error) {
	path := filepath.Join(p.root, "docs", "kore", "index.jsonl")
	file, err := statProjectFile(path)
	if errors.Is(err, os.ErrNotExist) {
		// JSONL content can change without a change in size or timestamp. In-flight loads
		// keep their own channel and do not reinstall themselves on completion.
		p.mu.Lock()
		p.jsonlIndex = nil
		p.mu.Unlock()

		load, err := p.diskSpec(ctx, refresh)
		if err != nil {
			return nil, err
		}
		// diskSpec already assigned a new generation on refresh.
		return p.cachedIndex(ctx, load.file, load, false, func() ([]docsEntry, error) {
			entries, err := buildDocsIndex(load.spec.doc, nil)
			if err != nil {
				return nil, err
			}
			for i, entry := range entries {
				if err := checkProjectEntrySize(entry); err != nil {
					return entries[:i], err
				}
			}
			return entries, nil
		})
	}
	if err != nil {
		return nil, err
	}
	return p.cachedIndex(ctx, file, nil, refresh, func() ([]docsEntry, error) {
		data, err := os.ReadFile(path)
		if err != nil {
			return nil, err
		}
		return readProjectIndex(data)
	})
}

func (p *mcpProject) cachedIndex(ctx context.Context, file projectFile, load *specLoad, refresh bool, build func() ([]docsEntry, error)) ([]docsEntry, error) {
	p.mu.Lock()
	cache := &p.jsonlIndex
	if load != nil {
		// Callers with the same generation share the index even after a refresh.
		cache = &load.index
	}
	index := *cache
	switch {
	case index == nil || index.file != file:
		index = &indexLoad{file: file, done: make(chan struct{})}
		*cache = index
	case index.previous != nil:
		// The pending reload has not started yet and can serve this refresh.
	case refresh:
		index = &indexLoad{file: file, done: make(chan struct{}), previous: index.done}
		*cache = index
	default:
		p.mu.Unlock()
		return index.wait(ctx)
	}

	if index.previous != nil {
		previous := index.previous
		p.mu.Unlock()
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-previous:
		}
		p.mu.Lock()
		if index.previous == nil {
			p.mu.Unlock()
			return index.wait(ctx)
		}
		// The first caller to wake up builds the index even if another caller canceled.
		index.previous = nil
	}
	p.mu.Unlock()

	index.entries, index.err = build()
	valid := index.err == nil && (load != nil || file.current())

	p.mu.Lock()
	if *cache == index && !valid {
		*cache = nil
	}
	close(index.done)
	p.mu.Unlock()
	return index.entries, index.err
}

func (index *indexLoad) wait(ctx context.Context) ([]docsEntry, error) {
	select {
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-index.done:
		return index.entries, index.err
	}
}

func loadProjectSpec(ctx context.Context, root, build, task string) (projectFile, *projectSpec, error) {
	path, err := projectSpecPath(ctx, root, build, task)
	if err != nil {
		return projectFile{}, nil, err
	}
	file, err := statProjectFile(path)
	if err != nil {
		return projectFile{}, nil, err
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return projectFile{}, nil, err
	}
	doc, err := readSpec(data)
	if err != nil {
		return projectFile{}, nil, fmt.Errorf("invalid spec: %w", err)
	}
	return file, &projectSpec{data: doc.raw, doc: doc}, nil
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

const maxProjectEntrySize = 16 << 20

func checkProjectEntrySize(entry docsEntry) error {
	// Reserve 128 bytes for keys and punctuation. Each text byte takes up to
	// six bytes when escaped (\uXXXX). The schema is already JSON.
	textBytes := len(entry.ID) + len(entry.Kind) + len(entry.Module) + len(entry.Title) + len(entry.Text)
	for _, link := range entry.Links {
		textBytes += len(link) + 3 // Quotes and comma.
	}
	if 128+6*int64(textBytes)+int64(len(entry.Schema)) <= maxProjectEntrySize {
		return nil
	}
	// Only entries that could reach the limit need an exact measurement.
	line, err := encodeDocsIndex([]docsEntry{entry})
	if err != nil {
		return err
	}
	if len(line) > maxProjectEntrySize {
		return bufio.ErrTooLong
	}
	return nil
}

func readProjectIndex(data []byte) ([]docsEntry, error) {
	var entries []docsEntry
	scanner := bufio.NewScanner(bytes.NewReader(data))
	scanner.Buffer(make([]byte, 64*1024), maxProjectEntrySize)
	for scanner.Scan() {
		var entry docsEntry
		if err := json.Unmarshal(scanner.Bytes(), &entry); err != nil {
			return nil, fmt.Errorf("invalid index.jsonl: %w", err)
		}
		entries = append(entries, entry)
	}
	return entries, scanner.Err()
}
