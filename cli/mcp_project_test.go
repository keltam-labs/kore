package kore

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"testing/synctest"
	"time"
)

func TestGivenValidatedSpec_whenIndexIsMissing_thenReusesDocumentWithoutRendering(t *testing.T) {
	file, err := statProjectFile("testdata/docs/spec.json")
	if err != nil {
		t.Fatal(err)
	}
	data, err := os.ReadFile(file.path)
	if err != nil {
		t.Fatal(err)
	}
	doc, err := readSpec(data)
	if err != nil {
		t.Fatal(err)
	}
	// Solo se conserva el documento validado para detectar una segunda lectura del JSON.
	load := &specLoad{file: file, spec: &projectSpec{doc: doc}}
	p := mcpProject{root: t.TempDir(), current: load}
	entries, err := p.index(t.Context(), false)
	if err != nil {
		t.Fatal(err)
	}
	golden, err := os.ReadFile("testdata/docs/declared-index.jsonl.golden")
	if err != nil {
		t.Fatal(err)
	}
	got, err := encodeDocsIndex(entries)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(got, golden) {
		t.Fatal("el índice de MCP difiere del de kore docs")
	}

	// Una entrada que no se puede serializar delata un paso por renderDocs o por JSONL.
	for _, module := range doc.Modules {
		if len(module.Screens) > 0 {
			module.Screens[0].InputSchema = json.RawMessage("{")
			load.index = nil
			entries, err = p.index(t.Context(), false)
			if err != nil {
				t.Fatal(err)
			}
			for _, entry := range entries {
				if string(entry.Schema) == "{" {
					return
				}
			}
			break
		}
	}
	t.Fatal("no se devolvió el esquema en memoria")
}

func TestGivenCachedJSONL_whenRestoredAfterSpecFallback_thenReadsNewIndex(t *testing.T) {
	file, err := statProjectFile("testdata/docs/spec.json")
	if err != nil {
		t.Fatal(err)
	}
	doc := specDocument{Modules: []specModule{{ID: ":app", Graphs: []specGraph{{Name: "Notas"}}}}}
	p := mcpProject{root: t.TempDir(), current: &specLoad{file: file, spec: &projectSpec{doc: doc}}}
	path := filepath.Join(p.root, "docs", "kore", "index.jsonl")
	if err := os.MkdirAll(filepath.Dir(path), 0755); err != nil {
		t.Fatal(err)
	}
	modified := time.Now().Truncate(time.Second)
	writeIndex := func(id string) {
		t.Helper()
		if err := os.WriteFile(path, []byte(`{"id":"`+id+`","text":"disco"}`), 0644); err != nil {
			t.Fatal(err)
		}
		if err := os.Chtimes(path, modified, modified); err != nil {
			t.Fatal(err)
		}
	}
	checkIndex := func(want string) {
		t.Helper()
		entries, err := p.index(t.Context(), false)
		if err != nil || len(entries) != 1 || entries[0].ID != want {
			t.Fatalf("índice esperado %q, obtenido %v, error %v", want, entries, err)
		}
	}

	writeIndex("A")
	checkIndex("A")
	if err := os.Remove(path); err != nil {
		t.Fatal(err)
	}
	checkIndex("graph:Notas")
	writeIndex("B")
	checkIndex("B")
}

func TestGivenLargeEntry_whenLoadingIndexFromSpecOrDisk_thenSameLimit(t *testing.T) {
	file, err := statProjectFile("testdata/docs/spec.json")
	if err != nil {
		t.Fatal(err)
	}
	graphs := []specGraph{{Name: "Notas", Shell: "A"}}
	doc := specDocument{Modules: []specModule{{ID: ":app", Graphs: graphs}}}
	encode := func() []byte {
		t.Helper()
		entries, err := buildDocsIndex(doc, nil)
		if err != nil {
			t.Fatal(err)
		}
		data, err := encodeDocsIndex(entries)
		if err != nil {
			t.Fatal(err)
		}
		return data
	}
	// El salto de línea también ocupa un byte del búfer del scanner.
	graphs[0].Shell += strings.Repeat("a", (16<<20)-len(encode()))
	for _, want := range []error{nil, bufio.ErrTooLong} {
		root := t.TempDir()
		p := mcpProject{root: root, current: &specLoad{file: file, spec: &projectSpec{doc: doc}}}
		_, specErr := p.index(t.Context(), false)
		dir := filepath.Join(root, "docs", "kore")
		if err := os.MkdirAll(dir, 0755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(filepath.Join(dir, "index.jsonl"), encode(), 0644); err != nil {
			t.Fatal(err)
		}
		_, diskErr := p.index(t.Context(), false)
		if specErr != want || diskErr != want {
			t.Fatalf("spec: %v, index.jsonl: %v, esperado: %v", specErr, diskErr, want)
		}
		graphs[0].Shell += "a"
	}
}

func TestGivenSlowIndex_whenConcurrentRefreshes_thenShareNextBuild(t *testing.T) {
	file, err := statProjectFile("testdata/docs/declared-index.jsonl.golden")
	if err != nil {
		t.Fatal(err)
	}
	synctest.Test(t, func(t *testing.T) {
		var p mcpProject
		release := make(chan struct{})
		go func() {
			_, err := p.cachedIndex(t.Context(), file, nil, true, func() ([]docsEntry, error) {
				<-release
				return []docsEntry{{ID: "anterior"}}, nil
			})
			if err != nil {
				t.Error(err)
			}
		}()
		synctest.Wait()

		// Si se cancela quien reservó la recarga, otro debe poder iniciarla.
		ctx, cancel := context.WithCancel(t.Context())
		go func() {
			_, err := p.cachedIndex(ctx, file, nil, true, func() ([]docsEntry, error) {
				t.Error("el refresco cancelado construyó el índice")
				return nil, nil
			})
			if err != context.Canceled {
				t.Errorf("error al cancelar el refresco: %v", err)
			}
		}()
		synctest.Wait()
		cancel()
		synctest.Wait()

		calls := 0
		refresh := func() {
			entries, err := p.cachedIndex(t.Context(), file, nil, true, func() ([]docsEntry, error) {
				calls++
				return []docsEntry{{ID: "nuevo"}}, nil
			})
			if err != nil || len(entries) != 1 || entries[0].ID != "nuevo" {
				t.Errorf("índice: %v, error: %v", entries, err)
			}
		}
		for range 8 {
			go refresh()
			synctest.Wait()
		}
		if calls != 0 {
			t.Errorf("empezaron %d refrescos mientras se construía el índice anterior", calls)
		}
		close(release)
		synctest.Wait()
		if calls != 1 {
			t.Errorf("se reconstruyó el índice %d veces", calls)
		}
		if p.jsonlIndex == nil || len(p.jsonlIndex.entries) != 1 || p.jsonlIndex.entries[0].ID != "nuevo" {
			t.Fatalf("índice obsoleto: %v", p.jsonlIndex)
		}
	})
}

func TestGivenPendingIndex_whenSpecIsReplaced_thenDoesNotPublishOldEntries(t *testing.T) {
	file, err := statProjectFile("testdata/docs/spec.json")
	if err != nil {
		t.Fatal(err)
	}
	load := &specLoad{file: file}
	p := mcpProject{current: load}
	_, err = p.cachedIndex(t.Context(), file, load, false, func() ([]docsEntry, error) {
		if !p.mu.TryLock() {
			t.Fatal("el cálculo del índice retiene el mutex")
		}
		p.current = &specLoad{file: file}
		p.mu.Unlock()
		return []docsEntry{{ID: "anterior"}}, nil
	})
	if err != nil {
		t.Fatal(err)
	}
	if p.current.index != nil || p.jsonlIndex != nil {
		t.Fatal("se publicó el índice de un spec sustituido")
	}
}

func TestProjectIndexColdCache(t *testing.T) {
	for _, source := range []string{"jsonl", "spec", "spec sustituido"} {
		t.Run(source, func(t *testing.T) {
			file, err := statProjectFile("testdata/docs/spec.json")
			if err != nil {
				t.Fatal(err)
			}
			var p mcpProject
			if source != "jsonl" {
				p.current = &specLoad{file: file}
			}
			load := p.current
			if source == "spec sustituido" {
				// El refresco ocurre entre diskSpec y la primera consulta del índice.
				p.current = &specLoad{file: file}
			}
			synctest.Test(t, func(t *testing.T) {
				release := make(chan struct{})
				calls := 0
				query := func() {
					entries, err := p.cachedIndex(t.Context(), file, load, false, func() ([]docsEntry, error) {
						calls++
						<-release
						return []docsEntry{{ID: "compartido"}}, nil
					})
					if err != nil || len(entries) != 1 || entries[0].ID != "compartido" {
						t.Errorf("índice: %v, error: %v", entries, err)
					}
				}
				for range 8 {
					go query()
					synctest.Wait()
				}
				close(release)
				synctest.Wait()
				query()
				if load != p.current && (p.current.index != nil || p.jsonlIndex != nil) {
					t.Error("se publicó el índice de la generación anterior")
				}
				if calls != 1 {
					t.Fatalf("se construyó el índice %d veces", calls)
				}
			})
		})
	}
}

func TestProjectIndexCanceledWaiter(t *testing.T) {
	file, err := statProjectFile("testdata/docs/spec.json")
	if err != nil {
		t.Fatal(err)
	}
	synctest.Test(t, func(t *testing.T) {
		var p mcpProject
		release := make(chan struct{})
		build := func() ([]docsEntry, error) {
			<-release
			return []docsEntry{{ID: "compartido"}}, nil
		}
		query := func() {
			entries, err := p.cachedIndex(t.Context(), file, nil, false, build)
			if err != nil || len(entries) != 1 || entries[0].ID != "compartido" {
				t.Errorf("índice: %v, error: %v", entries, err)
			}
		}
		go query()
		synctest.Wait()
		go query()
		ctx, cancel := context.WithCancel(t.Context())
		done := make(chan error, 1)
		go func() {
			_, err := p.cachedIndex(ctx, file, nil, false, build)
			done <- err
		}()
		synctest.Wait()
		cancel()
		synctest.Wait()
		select {
		case err := <-done:
			if err != context.Canceled {
				t.Errorf("error al cancelar la espera: %v", err)
			}
		default:
			t.Error("la espera siguió bloqueada tras cancelar el contexto")
		}
		close(release)
		synctest.Wait()
	})
}
