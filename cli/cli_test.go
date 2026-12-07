package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/json"
	"flag"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"runtime"
	"slices"
	"strings"
	"testing"
)

var update = flag.Bool("update", false, "actualizar archivos golden")

func tempProject(t *testing.T) string {
	t.Helper()
	dir, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	return dir
}

func invoke(t *testing.T, dir string, args ...string) report {
	t.Helper()
	var stdout, stderr bytes.Buffer
	if code := run(append(args, "--json"), dir, &stdout, &stderr); code != 0 || stderr.Len() != 0 {
		t.Fatalf("%v: código %d, stderr %s", args, code, stderr.String())
	}
	var r report
	if err := json.Unmarshal(stdout.Bytes(), &r); err != nil {
		t.Fatalf("salida JSON inválida %q: %v", stdout.String(), err)
	}
	if r.Created == nil || r.Modified == nil || r.Next == nil {
		t.Fatalf("faltan listas en la salida: %s", stdout.String())
	}
	return r
}

func failCommand(t *testing.T, dir, want string, args ...string) {
	t.Helper()
	var stdout, stderr bytes.Buffer
	code := run(append(args, "--json"), dir, &stdout, &stderr)
	var result struct{ Error string }
	err := json.Unmarshal(stderr.Bytes(), &result)
	if code == 0 || stdout.Len() != 0 || err != nil || !strings.Contains(result.Error, want) {
		t.Fatalf("%v: código %d, stdout %q, stderr %q, esperado %q", args, code, stdout.String(), stderr.String(), want)
	}
}

func read(t *testing.T, dir, file string) []byte {
	t.Helper()
	data, err := os.ReadFile(filepath.Join(dir, file))
	if err != nil {
		t.Fatal(err)
	}
	return data
}

func pathsIn(t *testing.T, dir string) []string {
	t.Helper()
	var paths []string
	if err := filepath.WalkDir(dir, func(file string, entry fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if !entry.IsDir() {
			relative, err := filepath.Rel(dir, file)
			if err != nil {
				return err
			}
			paths = append(paths, filepath.ToSlash(relative))
		}
		return nil
	}); err != nil {
		t.Fatal(err)
	}
	slices.Sort(paths)
	return paths
}

func snapshot(t *testing.T, dir string, paths []string) string {
	t.Helper()
	var result strings.Builder
	for _, file := range paths {
		fmt.Fprintf(&result, "=== %s ===\n", file)
		data := read(t, dir, file)
		switch file {
		case "gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar":
			fmt.Fprintf(&result, "SHA-256 %x\n", sha256.Sum256(data))
		default:
			result.Write(data)
		}
	}
	return result.String()
}

func golden(t *testing.T, name, dir string, result report) {
	t.Helper()
	var got strings.Builder
	fmt.Fprintf(&got, "Creados: %d\nModificados: %d\n", len(result.Created), len(result.Modified))
	got.WriteString(snapshot(t, dir, result.Created))
	got.WriteString(snapshot(t, dir, result.Modified))

	file := filepath.Join("testdata", name+".golden")
	if *update {
		if err := os.MkdirAll("testdata", 0755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(file, []byte(got.String()), 0644); err != nil {
			t.Fatal(err)
		}
		return
	}
	want := string(read(t, ".", file))
	if want != got.String() {
		lines := strings.Split(want, "\n")
		for i, line := range strings.Split(got.String(), "\n") {
			if i >= len(lines) || line != lines[i] {
				t.Fatalf("%s difiere desde la línea %d: %q", file, i+1, line)
			}
		}
		t.Fatalf("%s difiere en longitud", file)
	}
}

func initForTest(t *testing.T, root string, extra ...string) report {
	t.Helper()
	return invoke(t, root, append([]string{"init", "Notas", "--package", "com.ejemplo.notas", "--dir", "."}, extra...)...)
}

func TestInitGolden(t *testing.T) {
	for _, tc := range []struct {
		name  string
		flags []string
	}{
		{"init", nil},
		{"init-web", []string{"--web", "--maven-local", "--kore-version=0.0.0-local"}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			result := initForTest(t, root, tc.flags...)
			golden(t, tc.name, root, result)
			if got := pathsIn(t, root); !slices.Equal(result.Created, got) || len(result.Modified) != 0 {
				t.Fatalf("el informe no concuerda con los archivos: %v", result)
			}
			if runtime.GOOS != "windows" {
				info, err := os.Stat(filepath.Join(root, "gradlew"))
				if err != nil || info.Mode().Perm()&0100 == 0 {
					t.Fatalf("gradlew debe ser ejecutable: %v", err)
				}
			}
		})
	}
}

func TestNewGolden(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root, "--web")
	for _, tc := range []struct {
		name string
		args []string
	}{
		{"feature", []string{"feature", "mi-perfil"}},
		{"screen", []string{"screen", "mi-perfil", "Detalle", "--description", "Línea 1\nLínea \"2\" y $valor"}},
		{"usecase", []string{"usecase", "mi-perfil", "Guardar", "--params", "--result"}},
		{"repository", []string{"repository", "mi-perfil", "Perfil"}},
		{"datasource-local", []string{"datasource", "mi-perfil", "Cache", "--local"}},
		{"datasource-remote", []string{"datasource", "mi-perfil", "Perfil", "--remote"}},
		{"api", []string{"api", "mi-perfil", "Perfil"}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			result := invoke(t, root, append([]string{"new"}, tc.args...)...)
			golden(t, tc.name, root, result)
		})
	}
	t.Run("test", func(t *testing.T) {
		file := "features/mi-perfil/ui/src/commonTest/kotlin/com/ejemplo/notas/features/mi_perfil/ui/detalle/DetalleViewModelTest.kt"
		original := read(t, root, file)
		if err := os.Remove(filepath.Join(root, file)); err != nil {
			t.Fatal(err)
		}
		nested := filepath.Join(root, "apps", "main")
		result := invoke(t, nested, "new", "test", "mi-perfil", "DetalleViewModel")
		golden(t, "test", root, result)
		if !bytes.Equal(read(t, root, file), original) {
			t.Fatal("new test no reprodujo el test")
		}
	})
	t.Run("test propio", func(t *testing.T) {
		file := "features/mi-perfil/domain/src/commonMain/kotlin/CasoPropio.kt"
		put(t, root, file, "package otro.paquete\n\n@com.gucodero.kore.UseCase\nclass CasoPropioUC(private val input: String)\n")
		result := invoke(t, root, "new", "test", "mi-perfil", "CasoPropioUC")
		golden(t, "test-propio", root, result)
	})
}

func put(t *testing.T, root, path, data string) {
	t.Helper()
	file := filepath.Join(root, path)
	if err := os.MkdirAll(filepath.Dir(file), 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(file, []byte(data), 0644); err != nil {
		t.Fatal(err)
	}
}

func TestDryRunAndVersion(t *testing.T) {
	root := tempProject(t)
	result := invoke(t, root, "init", "Notas", "--package=com.ejemplo.notas", "--dry-run", "--web")
	if len(result.Created) == 0 || len(result.Next) == 0 || len(pathsIn(t, root)) != 0 {
		t.Fatalf("plan inesperado: %v", result)
	}
	invoke(t, root, "init", "Notas", "--package=com.ejemplo.notas", "--web")
	dir := filepath.Join(root, "Notas")
	if got := pathsIn(t, dir); !slices.Equal(result.Created, got) {
		t.Fatalf("el plan difiere de la ejecución: %v", got)
	}
	before := snapshot(t, dir, pathsIn(t, dir))
	feature := invoke(t, dir, "new", "feature", "mi-perfil", "--dry-run")
	if !slices.Contains(feature.Modified, settings) || len(feature.Created) == 0 {
		t.Fatalf("plan incompleto: %v", feature)
	}
	if got := snapshot(t, dir, pathsIn(t, dir)); got != before {
		t.Fatal("new --dry-run modificó el proyecto")
	}
	if got := invoke(t, root, "version").Version; got != version {
		t.Fatalf("versión inesperada: %s", got)
	}
}

func TestCollisionsAndMarkers(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	featurePath := "features/perfil/ui/build.gradle.kts"
	put(t, root, featurePath, "// archivo del usuario\n")
	args := []string{"new", "feature", "perfil"}
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "--force", args...)
	if got := snapshot(t, root, pathsIn(t, root)); got != before {
		t.Fatal("se escribió pese a la colisión")
	}
	invoke(t, root, append(args, "--force")...)
	invoke(t, root, append(args, "--force")...)
	if count := strings.Count(string(read(t, root, settings)), `include(":features:perfil:domain"`); count != 1 {
		t.Fatalf("se esperaban includes únicos, hay %d", count)
	}

	nav := "features/perfil/ui/src/commonMain/kotlin/com/ejemplo/notas/features/perfil/ui/Navigation.kt"
	data := string(read(t, root, nav))
	put(t, root, nav, strings.ReplaceAll(data, "// kore:destinations", "// destinos"))
	before = snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "// kore:destinations", "new", "screen", "perfil", "Detalle", "--force")
	if got := snapshot(t, root, pathsIn(t, root)); got != before {
		t.Fatal("se escribió pese al marcador ausente")
	}
	put(t, root, nav, data)
	invoke(t, root, "new", "screen", "perfil", "Detalle")
	before = snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "ya existen", "new", "screen", "perfil", "Detalle")
	if got := snapshot(t, root, pathsIn(t, root)); got != before {
		t.Fatal("se escribió pese a la pantalla existente")
	}
	invoke(t, root, "new", "feature", "perfil", "--force")
	if got := snapshot(t, root, pathsIn(t, root)); got != before {
		t.Fatal("se perdieron registros de la feature")
	}
}

func TestInvalidArguments(t *testing.T) {
	root := tempProject(t)
	for _, tc := range []struct {
		want string
		args []string
	}{
		{"falta --package", []string{"init", "Notas"}},
		{"falta el valor de --package", []string{"init", "Notas", "--package"}},
		{"paquete inválido", []string{"init", "Notas", "--package", "com.class.app"}},
		{"versión inválida", []string{"init", "Notas", "--package", "com.ejemplo.app", "--kore-version", "a"}},
		{"nombre de proyecto inválido", []string{"init", "../Notas", "--package", "com.ejemplo.app"}},
		{"nombre de feature inválido", []string{"new", "feature", "Mi_Feature"}},
		{"nombre de feature inválido", []string{"new", "feature", "mi--feature"}},
		{"nombre de clase inválido", []string{"new", "screen", "notas", "detalle"}},
		{"nombre de clase inválido", []string{"new", "screen", "notas", "../Detalle"}},
		{"exactamente uno", []string{"new", "datasource", "notas", "Detalle"}},
		{"exactamente uno", []string{"new", "datasource", "notas", "Detalle", "--remote", "--local"}},
		{"no corresponde", []string{"new", "feature", "notas", "--params"}},
		{"no se encontró kore.json", []string{"new", "feature", "notas"}},
	} {
		failCommand(t, root, tc.want, tc.args...)
	}
	if len(pathsIn(t, root)) != 0 {
		t.Fatal("se escribieron archivos con argumentos inválidos")
	}
}

func TestAPIReusesKtorfitAndFixture(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "api", "notes", "Catalogo")
	next := invoke(t, root, "new", "api", "notes", "Usuarios")
	if len(next.Modified) != 0 || len(next.Created) != 3 {
		t.Fatalf("la segunda API reconfiguró el módulo: %v", next)
	}
	next = invoke(t, root, "new", "repository", "notes", "Usuarios")
	if len(next.Modified) != 0 || len(next.Created) != 4 {
		t.Fatalf("el segundo repositorio reconfiguró fixture: %v", next)
	}
}
