package kore

import (
	"bytes"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"runtime"
	"slices"
	"strings"
	"syscall"
	"testing"
	"unicode/utf8"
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
	if code := Run(append(args, "--json"), dir, &stdout, &stderr); code != 0 || stderr.Len() != 0 {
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
	code := Run(append(args, "--json"), dir, &stdout, &stderr)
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
		{"init", []string{"--package", "com.mi_empresa.app"}},
		{"init-no-shell", []string{"--package", "com.ejemplo.notas", "--no-shell"}},
		{"init-web", []string{"--package", "com.ejemplo.notas", "--web", "--maven-local", "--kore-version=0.0.0-local"}},
		{"init-web-subruta", []string{"--package", "com.ejemplo.notas", "--web", "--web-base-path", "/mi-app/"}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			result := invoke(t, root, append([]string{"init", "Notas", "--dir", "."}, tc.flags...)...)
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

func TestGeneratedStyle(t *testing.T) {
	root := tempProject(t)
	result := invoke(t, root, "init", "Notas", "--package", "org.ejemplo.notas", "--web", "--dir", ".")
	generated := snapshot(t, root, result.Created)
	for _, want := range []string{
		"./gradlew spotlessCheck build",
		"fun mainViewController(): UIViewController",
		"MainViewControllerKt.mainViewController()",
		"KoreViewModel<UiState, UiIntent, UiEffect>",
		"modifier = Modifier\n            .fillMaxSize()\n            .padding(all = 24.dp),",
		"private fun NotesScreenPreview() = MaterialTheme {",
		"import org.ejemplo.notas.features.notes.fixture.buildNotesItems",
		"val repository = mock<NotesRepository>()",
		"val store = mock<NotesStore>()",
		"everySuspend { repository.list() } returns notes",
		"verifySuspend {",
	} {
		if !strings.Contains(generated, want) {
			t.Errorf("falta %q en el proyecto generado", want)
		}
	}
	if strings.Contains(generated, "koreNameArguments") || strings.Contains(generated, "@file:Suppress") {
		t.Error("la app de ejemplo no necesita migración ni supresiones")
	}
}

func TestInitRejectsInvalidKoreVersionBeforeWriting(t *testing.T) {
	for _, version := range []string{"0.1", "v0.1.0", "estable"} {
		root := tempProject(t)
		failCommand(t, root, "versión inválida", "init", "Notas", "--package", "com.ejemplo.notas",
			"--dir", ".", "--web", "--kore-version", version)
		if paths := pathsIn(t, root); len(paths) != 0 {
			t.Fatalf("init escribe archivos con Kore %s: %v", version, paths)
		}
	}
}

func TestInitRejectsOldKoreBeforeWriting(t *testing.T) {
	for _, v := range []string{"0.2.0", "0.2.99+build", "0.0.0", "0.0.0+build"} {
		root := tempProject(t)
		failCommand(t, root, "Esta CLI genera código para Kore 0.3.0 o superior (pediste "+v+").",
			"init", "Notas", "--package", "com.ejemplo.notas", "--dir", ".", "--kore-version", v)
		if paths := pathsIn(t, root); len(paths) != 0 {
			t.Fatalf("init escribe archivos con Kore %s: %v", v, paths)
		}
	}
}

func TestNewRejectsOldKoreBeforeWriting(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	put(t, root, catalog, "[versions]\nkore = \"0.2.0\"\n")
	put(t, root, "kore.json", `{"basePackage":"com.ejemplo.notas","koreVersion":"0.2.0"}`)
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "El proyecto usa Kore 0.2.0 y esta CLI genera código para Kore 0.3.0 o superior. "+
		"Actualiza koreVersion en kore.json y la versión de Kore en gradle/libs.versions.toml.",
		"new", "screen", "notes", "Detalle", "--force")
	if snapshot(t, root, pathsIn(t, root)) != before {
		t.Fatal("new modifica el proyecto con Kore 0.2.0")
	}
}

func TestNewRejectsDifferentCatalogVersionBeforeWriting(t *testing.T) {
	for _, tc := range []struct{ header, key, version string }{
		{"[versions]", "kore", "0.2.0"},
		{"[versions]", "kore", "0.4.0"},
		{"[versions]", `"kore"`, "0.4.0"},
		{"[versions]", "'kore'", "0.4.0"},
		{"[ versions ]", "kore", "0.4.0"},
		{"[ versions ] # versiones", "'kore'", "0.4.0"},
	} {
		t.Run(tc.header+tc.key+tc.version, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root, "--kore-version", "0.3.0")
			data := strings.Replace(string(read(t, root, catalog)), "[versions]", tc.header, 1)
			put(t, root, catalog, strings.Replace(data, `kore = "0.3.0"`, fmt.Sprintf("%s = %q # Kore", tc.key, tc.version), 1))
			before := snapshot(t, root, pathsIn(t, root))
			failCommand(t, root, "kore.json dice 0.3.0 y gradle/libs.versions.toml dice "+tc.version,
				"new", "feature", "notas", "--force")
			if snapshot(t, root, pathsIn(t, root)) != before {
				t.Fatal("new modifica el proyecto con versiones distintas de Kore")
			}
		})
	}
}

func TestNewUsesJSONWithoutCatalogVersion(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root, "--kore-version", "0.3.0")
	put(t, root, catalog, strings.Replace(string(read(t, root, catalog)), `kore = "0.3.0"`, "", 1))
	invoke(t, root, "new", "feature", "notas")
}

func TestNewAPIRejectsKtorfitBeforeWriting(t *testing.T) {
	for _, marker := range []string{"// kore:ktorfit", "ktorfit()"} {
		root := tempProject(t)
		initForTest(t, root)
		const build = "features/notes/data/build.gradle.kts"
		original := string(read(t, root, build)) + "\n" + marker + "\n"
		put(t, root, build, original)
		paths := pathsIn(t, root)
		failCommand(t, root, "usa Ktorfit", "new", "api", "notes", "Catalogo")
		if !slices.Equal(paths, pathsIn(t, root)) || string(read(t, root, build)) != original {
			t.Fatal("new api cambia el módulo que usa Ktorfit")
		}
	}
}

func TestInitWebBasePath(t *testing.T) {
	for _, tc := range []struct {
		name     string
		flags    []string
		wantPath string
		wantBase string
	}{
		{"default", nil, "/", `<base href="/">`},
		{"subruta", []string{"--web-base-path", "/mi-app/"}, "/mi-app/", `<base href="/mi-app/">`},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root, append([]string{"--web"}, tc.flags...)...)
			var cfg config
			if err := json.Unmarshal(read(t, root, "kore.json"), &cfg); err != nil {
				t.Fatal(err)
			}
			if cfg.Web == nil || cfg.Web.BasePath == nil || *cfg.Web.BasePath != tc.wantPath {
				t.Fatalf("falta web.basePath = %q en kore.json", tc.wantPath)
			}
			for _, target := range []string{"jsMain", "wasmJsMain"} {
				index := string(read(t, root, app+"/src/"+target+"/resources/index.html"))
				if tc.wantBase == "" && strings.Contains(index, "<base") ||
					tc.wantBase != "" && !strings.Contains(index, tc.wantBase) {
					t.Fatalf("%s: base inesperada en index.html: %s", target, index)
				}
				if !strings.Contains(index, `<script src="main.js"></script>`) {
					t.Fatalf("%s: falta la referencia relativa a main.js", target)
				}
			}
		})
	}
	for _, invalid := range []string{"mi-app/", "/mi-app", "//otro.example/"} {
		failCommand(t, tempProject(t), "web.basePath", "init", "Notas", "--package", "com.ejemplo.notas",
			"--web", "--web-base-path", invalid)
	}
}

func TestInitDeepLinks(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root, "--link-scheme", "notas", "--link-domains", "notas.example,www.notas.example")
	_, cfg, err := findProject(root)
	if err != nil {
		t.Fatal(err)
	}
	if cfg.DeepLinks.Scheme != "notas" || !slices.Equal(cfg.DeepLinks.Domains, []string{"notas.example", "www.notas.example"}) {
		t.Fatalf("configuración incorrecta: %+v", cfg.DeepLinks)
	}
	manifest := string(read(t, root, app+"/androidApp/src/main/AndroidManifest.xml"))
	if strings.Count(manifest, `android:autoVerify="true"`) != 2 {
		t.Fatalf("debe haber un filtro verificado por dominio: %s", manifest)
	}
	for _, value := range []string{`android:scheme="notas"`, `android:host="notas.example"`, `android:host="www.notas.example"`} {
		if !strings.Contains(manifest, value) {
			t.Fatalf("falta %s en el manifiesto", value)
		}
	}
	plist := string(read(t, root, app+"/iosApp/Info.plist"))
	if !strings.Contains(plist, "<string>notas</string>") {
		t.Fatal("falta el esquema elegido en Info.plist")
	}
	legacy := tempProject(t)
	put(t, legacy, "kore.json", `{"basePackage":"com.mi_empresa.app","koreVersion":"0.1.0"}`)
	_, cfg, err = findProject(legacy)
	if err != nil || cfg.DeepLinks.Scheme != "com.mi-empresa.app" {
		t.Fatalf("esquema predeterminado para kore.json anterior: %+v, %v", cfg.DeepLinks, err)
	}
}

func TestDeepLinkGenerationByVersion(t *testing.T) {
	const screenDir = "features/notes/ui/src/commonMain/kotlin/com/ejemplo/notas/features/notes/ui/"
	for _, version := range []string{"0.3.0", "0.3.0-rc1", "0.3.0+build", "0.3.0-rc1+build", "0.10.0", "1.0.0", "0.0.0-local", "0.0.0-dev+build"} {
		t.Run(version, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root, "--kore-version", version)
			initial := read(t, root, screenDir+"notes/NotesScreen.kt")
			if !bytes.Contains(initial, []byte("fun NotesScreen() = Stateful<NotesViewModel> {")) ||
				!bytes.Contains(initial, []byte("        NotesScreen()")) || bytes.Contains(initial, []byte("NotesContent")) {
				t.Fatal("la pantalla y la preview deben compartir NotesScreen()")
			}
			if !bytes.Contains(initial, []byte(`deepLink = "notes/notes"`)) {
				t.Fatal("falta deepLink en NotesScreen")
			}
			var cfg config
			if err := json.Unmarshal(read(t, root, "kore.json"), &cfg); err != nil {
				t.Fatal(err)
			}
			if cfg.DeepLinks == nil || cfg.DeepLinks.Scheme != "com.ejemplo.notas" {
				t.Fatalf("esquema predeterminado incorrecto: %+v", cfg.DeepLinks)
			}
			invoke(t, root, "new", "screen", "notes", "NoteDetail", "--route-args", "id")
			if !bytes.Contains(read(t, root, screenDir+"notedetail/NoteDetailScreen.kt"),
				[]byte(`deepLink = "notes/note-detail/{id}"`)) {
				t.Fatal("falta el patrón parametrizado de NoteDetail")
			}
		})
	}
}

func TestGeneratedRemoteSourceUsesNetworking(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "api", "notes", "Catalogo")
	invoke(t, root, "new", "api", "notes", "Precios")
	build := read(t, root, "features/notes/data/build.gradle.kts")
	for _, call := range []string{"networking()", "testing()"} {
		if bytes.Count(build, []byte(call)) != 1 {
			t.Fatalf("se esperaba una sola llamada a %s en data", call)
		}
	}
	const test = "features/notes/data/src/commonTest/kotlin/com/ejemplo/notas/features/notes/data/api/CatalogoRemoteDSIntegrationTest.kt"
	original := read(t, root, test)
	if err := os.Remove(filepath.Join(root, test)); err != nil {
		t.Fatal(err)
	}
	invoke(t, root, "new", "test", "notes", "CatalogoRemoteDS")
	if !bytes.Equal(original, read(t, root, test)) {
		t.Fatal("la prueba regenerada difiere de la original")
	}
	err := filepath.WalkDir(root, func(path string, entry os.DirEntry, err error) error {
		if err != nil || entry.IsDir() {
			return err
		}
		if !strings.HasSuffix(path, ".kt") && !strings.HasSuffix(path, ".kts") && !strings.HasSuffix(path, ".toml") {
			return nil
		}
		content, err := os.ReadFile(path)
		if err == nil && bytes.Contains(bytes.ToLower(content), []byte("ktorfit")) {
			t.Errorf("%s contiene una referencia a Ktorfit", path)
		}
		return err
	})
	if err != nil {
		t.Fatal(err)
	}
}

func TestRepositoryAddsOutputToLegacyCatalog(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	const alias = `kore-output = { module = "com.keltam.kore:kore-output", version.ref = "kore" }`
	previous := strings.Replace(string(read(t, root, catalog)), alias+"\n", "", 1)
	put(t, root, catalog, previous)
	invoke(t, root, "new", "feature", "perfil")
	invoke(t, root, "new", "repository", "perfil", "Usuario")
	build := string(read(t, root, "features/perfil/fixture/build.gradle.kts"))
	if !strings.Contains(build, "implementation(libs.kore.output)") {
		t.Fatal("el fixture no depende de libs.kore.output")
	}
	updated := string(read(t, root, catalog))
	if strings.Count(updated, alias) != 1 || strings.Replace(updated, alias+"\n", "", 1) != previous {
		t.Fatal("el catálogo debe conservar su contenido y agregar solo kore-output")
	}
	invoke(t, root, "new", "repository", "perfil", "Contacto")
	if string(read(t, root, catalog)) != updated {
		t.Fatal("el segundo repositorio modifica el catálogo")
	}
}

func TestRepositoryUpdatesLegacyFixture(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	const build = "features/notes/fixture/build.gradle.kts"
	const output = "            implementation(libs.kore.output)\r\n"
	current := strings.ReplaceAll(string(read(t, root, build)), "\n", "\r\n")
	legacy := strings.Replace(current, output, "", 1)
	put(t, root, build, legacy)

	plan := invoke(t, root, "new", "repository", "notes", "Catalogo", "--dry-run")
	if !slices.Contains(plan.Modified, build) || string(read(t, root, build)) != legacy {
		t.Fatal("el plan debe anunciar la edición del fixture sin escribirla")
	}
	invoke(t, root, "new", "repository", "notes", "Catalogo")
	if string(read(t, root, build)) != current {
		t.Fatal("el fixture debe recuperar kore-output después de domain y conservar los saltos de línea")
	}
	result := invoke(t, root, "new", "repository", "notes", "Precios")
	if slices.Contains(result.Modified, build) || string(read(t, root, build)) != current {
		t.Fatal("el segundo repositorio volvió a modificar el fixture")
	}
}

func TestRepositoryScopesOutputToCommonMain(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	const build = "features/notes/fixture/build.gradle.kts"
	const output = "implementation(libs.kore.output)"
	const other = "// " + output + "\n        }\n        commonTest.dependencies {\n            " + output
	original := string(read(t, root, build))
	put(t, root, build, strings.Replace(original, output, other, 1))
	invoke(t, root, "new", "repository", "notes", "Catalogo")
	want := strings.Replace(original, output, output+"\n            "+other, 1)
	if string(read(t, root, build)) != want {
		t.Fatal("un comentario o una dependencia de commonTest no cubre commonMain")
	}
}

func TestRepositoryRejectsUnexpectedFixture(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	const build = "features/notes/fixture/build.gradle.kts"
	put(t, root, build, strings.Replace(string(read(t, root, build)), "commonMain.dependencies", "commonTest.dependencies", 1))
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, build, "new", "repository", "notes", "Catalogo")
	if snapshot(t, root, pathsIn(t, root)) != before {
		t.Fatal("el proyecto cambió pese a faltar commonMain.dependencies en el fixture")
	}
}

func TestRepositoryReusesFixtureDependencyBeforeKtorMock(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "repository", "notes", "Catalogo")
	const build = "features/notes/data/build.gradle.kts"
	const dependency = `implementation(project(":features:notes:fixture"))`
	original := string(read(t, root, build))
	put(t, root, build, strings.Replace(original, dependency, dependency+"\n            implementation(libs.ktor.client.mock)", 1))
	invoke(t, root, "new", "repository", "notes", "Precios")
	if count := strings.Count(string(read(t, root, build)), dependency); count != 1 {
		t.Fatalf("la dependencia de fixture aparece %d veces", count)
	}
}

func TestNamedCallLength(t *testing.T) {
	const prefix = "    @SerialName"
	// La tilde ocupa una unidad UTF-16 y el emoji, dos.
	value := strings.Repeat("á", 120-len(prefix+`(value = "")`)-2) + "🌍"
	arg := "value = " + kotlinString(value)
	if got := namedCall(120, prefix, "", arg); got != prefix+"("+arg+")" {
		t.Errorf("se partió una línea de 120 caracteres: %s", got)
	}
	arg = "value = " + kotlinString(value+"x")
	if got := namedCall(120, prefix, "", arg); got != prefix+"(\n        "+arg+",\n    )" {
		t.Errorf("se esperaba el argumento en su propia línea: %s", got)
	}
}

func TestProjectLineLength(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	put(t, root, ".editorconfig", "root = true\n[*]\nmax_line_length = 80\n[*.{kt,kts}]\nmax_line_length = 140\n[*.md]\nmax_line_length = 90\n")
	invoke(t, root, "new", "feature", "perfil")
	invoke(t, root, "new", "screen", "perfil", "CustomerPaymentItems")
	invoke(t, root, "new", "api", "perfil", "CustomerPaymentDetailHistory")
	invoke(t, root, "new", "usecase", "perfil", "CustomerPayment", "--params", "--result")
	const base = "features/perfil/"
	const pkg = "/kotlin/com/ejemplo/notas/features/perfil/"
	for _, tc := range []struct{ path, want string }{
		{base + "ui/src/commonTest" + pkg + "ui/customerpaymentitems/CustomerPaymentItemsViewModelTest.kt",
			"CustomerPaymentItemsViewModel(savedStateHandle = SavedStateHandle()).also {"},
		{base + "data/src/commonMain" + pkg + "data/api/CustomerPaymentDetailHistoryDto.kt",
			"toCustomerPaymentDetailHistory() = CustomerPaymentDetailHistory(text = text)"},
		{base + "domain/src/commonTest" + pkg + "domain/usecase/CustomerPaymentUCTest.kt",
			".Params = CustomerPaymentUC.Params(text = text)"},
		{base + "domain/src/commonTest" + pkg + "domain/usecase/CustomerPaymentUCTest.kt",
			".Result = CustomerPaymentUC.Result(text = text)"},
	} {
		if got := string(read(t, root, tc.path)); !strings.Contains(got, tc.want) {
			t.Errorf("se esperaba %s en %s", tc.want, got)
		}
	}
}

func TestShortExpressions(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "feature", "perfil")
	const data = "features/perfil/data/src/commonMain/kotlin/com/ejemplo/notas/features/perfil/data/api/"
	const ui = "features/perfil/ui/src/commonTest/kotlin/com/ejemplo/notas/features/perfil/ui/"
	for _, tc := range []struct {
		kind, name, path, want string
	}{
		{"api", "Perfil", data + "PerfilDto.kt",
			"internal fun PerfilDto.toPerfil() = Perfil(text = text)"},
		{"api", "CustomerPaymentDetailHistory", data + "CustomerPaymentDetailHistoryDto.kt",
			"internal fun CustomerPaymentDetailHistoryDto.toCustomerPaymentDetailHistory() =\n" +
				"    CustomerPaymentDetailHistory(text = text)"},
		{"screen", "Otra", ui + "otra/OtraViewModelTest.kt",
			"internal fun otraViewModel() = OtraViewModel(savedStateHandle = SavedStateHandle()).also {"},
		// Con el sufijo «.also {», la primera línea ocupa exactamente 120 caracteres.
		{"screen", "CustomerPaymentInfo", ui + "customerpaymentinfo/CustomerPaymentInfoViewModelTest.kt",
			"internal fun customerPaymentInfoViewModel() = CustomerPaymentInfoViewModel(savedStateHandle = SavedStateHandle()).also {"},
		{"screen", "CustomerPaymentItems", ui + "customerpaymentitems/CustomerPaymentItemsViewModelTest.kt",
			"internal fun customerPaymentItemsViewModel() = CustomerPaymentItemsViewModel(\n" +
				"    savedStateHandle = SavedStateHandle(),\n).also {"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			invoke(t, root, "new", tc.kind, "perfil", tc.name)
			if got := string(read(t, root, tc.path)); !strings.Contains(got, "\n"+tc.want+"\n") {
				t.Errorf("se esperaba %s en %s", tc.want, got)
			}
		})
	}
}

func TestNewLongComponentNames(t *testing.T) {
	// Con el paquete corto se comprueban incluso los imports con alias de E11.
	t.Run("todas las líneas", func(t *testing.T) {
		checkComponentLines(t, "a.b", "customer-payment-overview", "CustomerPaymentOverviewUI", true)
	})
	t.Run("paquete habitual", func(t *testing.T) {
		checkComponentLines(t, "com.ejemplo.notas", "customer-payment-detail-history", "CustomerPaymentDetailHistory", false)
	})
}

func checkComponentLines(t *testing.T, pkg, feature, name string, checkImports bool) {
	t.Helper()
	root := tempProject(t)
	invoke(t, root, "init", "Notas", "--package", pkg, "--dir", ".")
	for _, args := range [][]string{
		{"feature", feature},
		{"shell", name},
		{"graph", name, "--shell", name + "Shell"},
		{"screen", feature, name, "--graph", name, "--shell", name + "Shell"},
		{"usecase", feature, name, "--params", "--result"},
		{"repository", feature, name},
		{"datasource", feature, name, "--local"},
		{"datasource", feature, name + "Service", "--remote"},
		{"api", feature, name},
		{"api", feature, "CustomerPaymentDetailHistoryService"},
		{"test", feature, name + "ViewModel", "--force"},
	} {
		invoke(t, root, append([]string{"new"}, args...)...)
	}
	for _, path := range pathsIn(t, root) {
		if !strings.HasSuffix(path, ".kt") && !strings.HasSuffix(path, ".kts") {
			continue
		}
		for i, line := range strings.Split(string(read(t, root, path)), "\n") {
			// ktlint excluye los imports, que no admiten saltos de línea.
			if !checkImports && strings.HasPrefix(line, "import ") {
				continue
			}
			if width := utf8.RuneCountInString(line); width > 120 {
				t.Errorf("%s:%d (%d caracteres): %s", path, i+1, width, line)
			}
		}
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
		{"shell", []string{"shell", "Perfil"}},
		{"graph", []string{"graph", "Cuenta", "--shell", "SessionShell", "--host", "MainHost"}},
		{"screen-shell", []string{"screen", "mi-perfil", "Cuenta", "--graph", "Cuenta", "--shell", "PerfilShell"}},
		{"screen-feature-graph", []string{"screen", "notes", "Historial"}},
		{"usecase", []string{"usecase", "mi-perfil", "Guardar", "--params", "--result"}},
		{"usecase-simple", []string{"usecase", "notes", "Leer"}},
		{"usecase-params", []string{"usecase", "notes", "Editar", "--params"}},
		{"usecase-result", []string{"usecase", "notes", "Cargar", "--result"}},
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
		put(t, root, file, "package otro.paquete\n\n@com.keltam.kore.UseCase\nclass CasoPropioUC(private val input: String)\n")
		result := invoke(t, root, "new", "test", "mi-perfil", "CasoPropioUC")
		golden(t, "test-propio", root, result)
	})
}

func TestScreenDefaultDeepLinkGolden(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "feature", "mi-perfil")

	result := invoke(t, root, "new", "screen", "mi-perfil", "NoteDetail", "--route-args", "id,note-title")
	golden(t, "screen-default-deep-link", root, result)
	failCommand(t, root, "argumento de ruta repetido: id", "new", "screen", "mi-perfil", "Otra",
		"--route-args", "id,note-title,id")
}

func TestScreenDeepLinkGolden(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)

	result := invoke(t, root, "new", "screen", "notes", "Detalle", "--deep-link", "notes/detalle/{id}/{note-title}/{class}")
	golden(t, "screen-deep-link", root, result)
	failCommand(t, root, "patrón --deep-link inválido", "new", "screen", "notes", "Otra", "--deep-link", "/notes")
	failCommand(t, root, "patrón --deep-link inválido", "new", "screen", "notes", "Otra", "--deep-link", "notes/{id}/{id}")
	failCommand(t, root, "falta el valor de --deep-link", "new", "screen", "notes", "Otra", "--deep-link=")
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

func TestNewFeatureRejectsExistingDirectoryOrRegistration(t *testing.T) {
	const dir = "features/perfil"
	for _, tc := range []struct {
		name, file, registration string
	}{
		{"directorio vacío", "", ""},
		{"settings", settings, `include(":features:perfil:domain")`},
		{"dependencia en app", app + "/build.gradle.kts", `implementation(project(":features:perfil:ui"))`},
		{"import en app", source(app, "commonMain", "com.ejemplo.notas") + "/App.kt",
			"import com.ejemplo.notas.features.perfil.ui.perfilDestinations"},
		{"destino en app", source(app, "commonMain", "com.ejemplo.notas") + "/App.kt",
			"perfilDestinations (nav)"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			want := "ya existe en " + dir
			if tc.file == "" {
				if err := os.Mkdir(filepath.Join(root, dir), 0755); err != nil {
					t.Fatal(err)
				}
			} else {
				put(t, root, tc.file, string(read(t, root, tc.file))+"\n"+tc.registration+"\n")
				want = "ya está registrada en " + tc.file
			}
			before := snapshot(t, root, pathsIn(t, root))
			failCommand(t, root, want, "new", "feature", "perfil")
			failCommand(t, root, want, "new", "feature", "perfil", "--force")
			if got := snapshot(t, root, pathsIn(t, root)); got != before {
				t.Fatal("se escribió pese a la feature existente")
			}
			if tc.file != "" {
				if _, err := os.Lstat(filepath.Join(root, dir)); !os.IsNotExist(err) {
					t.Fatalf("se esperaba que %s siguiera sin existir: %v", dir, err)
				}
			}
		})
	}
}

func TestRollbackPreservesExternalEdits(t *testing.T) {
	root := tempProject(t)
	p := makePlan(root)
	written := []string{"editado.kt", "nuevo.kt", "intacto.kt", "nuevo-intacto.kt"}
	for _, path := range written {
		p.add(path, []byte("generado"), 0644)
	}
	for _, path := range []string{"editado.kt", "intacto.kt"} {
		put(t, root, path, "original")
	}
	var r report
	if err := p.prepare(true, &r); err != nil {
		t.Fatal(err)
	}
	if err := p.write(&r); err != nil {
		t.Fatal(err)
	}
	for _, path := range []string{"editado.kt", "nuevo.kt"} {
		put(t, root, path, "edición ajena")
	}
	err := p.rollback(written, nil, &r)
	if err == nil || !strings.Contains(err.Error(), "editado.kt") || !strings.Contains(err.Error(), "nuevo.kt") {
		t.Fatalf("error de rollback: %v", err)
	}
	if !slices.Equal(r.RollbackSkipped, []string{"nuevo.kt", "editado.kt"}) {
		t.Fatalf("rutas omitidas: %v", r.RollbackSkipped)
	}
	for _, path := range []string{"editado.kt", "nuevo.kt"} {
		if got := string(read(t, root, path)); got != "edición ajena" {
			t.Errorf("%s perdió la edición ajena: %q", path, got)
		}
	}
	if got := string(read(t, root, "intacto.kt")); got != "original" {
		t.Errorf("no se restauró el contenido original: %q", got)
	}
	if _, err := os.Lstat(filepath.Join(root, "nuevo-intacto.kt")); !os.IsNotExist(err) {
		t.Errorf("no se eliminó el archivo nuevo intacto: %v", err)
	}
}

func TestPlanRestoresRemovedFileOnFailure(t *testing.T) {
	root := tempProject(t)
	put(t, root, "anterior.md", "original")
	p := makePlan(root)
	p.changes["anterior.md"] = &change{remove: true}
	p.add("nuevo.md", []byte("generado"), 0644)
	var r report
	if err := p.prepare(true, &r); err != nil {
		t.Fatal(err)
	}
	put(t, root, "nuevo.md", "archivo ajeno")
	if err := p.write(&r); !errors.Is(err, os.ErrExist) {
		t.Fatalf("se esperaba un conflicto al escribir: %v", err)
	}
	if got := string(read(t, root, "anterior.md")); got != "original" {
		t.Fatalf("no se restauró el archivo retirado: %q", got)
	}
	if got := string(read(t, root, "nuevo.md")); got != "archivo ajeno" {
		t.Fatalf("se alteró el archivo ajeno: %q", got)
	}
}

func TestScreenCollision(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "feature", "perfil")
	invoke(t, root, "new", "screen", "perfil", "Detalle")
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "ya existen", "new", "screen", "perfil", "Detalle")
	if got := snapshot(t, root, pathsIn(t, root)); got != before {
		t.Fatal("se escribió pese a la pantalla existente")
	}
	invoke(t, root, "new", "screen", "perfil", "Detalle", "--force")
}

func TestNavigationPlansAndReferences(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root, "--no-shell")
	const routeDir = "navigation/routes/src/commonMain/kotlin/"
	put(t, root, routeDir+"otro/paquete/SideHost.kt",
		"package otro.paquete\nimport com.keltam.kore.navigation.KoreHostKey\nobject SideHost : KoreHostKey\n")
	for _, args := range [][]string{
		{"new", "shell", "Perfil"},
		{"new", "graph", "Cuenta", "--shell", "PerfilShell", "--host", "SideHost"},
		{"new", "screen", "notes", "Detalle", "--graph", "Cuenta", "--shell", "PerfilShell"},
	} {
		before := snapshot(t, root, pathsIn(t, root))
		planned := invoke(t, root, append(slices.Clone(args), "--dry-run")...)
		if got := snapshot(t, root, pathsIn(t, root)); got != before {
			t.Fatalf("%v modificó el proyecto durante --dry-run", args)
		}
		written := invoke(t, root, args...)
		if len(written.Created) == 0 || !slices.Equal(planned.Created, written.Created) ||
			len(planned.Modified) != 0 || len(written.Modified) != 0 {
			t.Fatalf("%v: plan %v, ejecución %v", args, planned, written)
		}
	}
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "KoreGraph", "new", "screen", "notes", "Error", "--graph", "Inexistente")
	failCommand(t, root, "KoreShellKey", "new", "screen", "notes", "Error", "--shell", "Main")
	failCommand(t, root, "KoreShellKey", "new", "graph", "Error", "--shell", "Inexistente")
	failCommand(t, root, "KoreHostKey", "new", "graph", "Error", "--host", "Inexistente")
	if got := snapshot(t, root, pathsIn(t, root)); got != before {
		t.Fatal("se escribió pese a la referencia inválida")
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
		{"deepLinks.scheme", []string{"init", "Notas", "--package", "com.ejemplo.app", "--link-scheme", "https"}},
		{"deepLinks.domains", []string{"init", "Notas", "--package", "com.ejemplo.app", "--link-domains", "https://notas.example"}},
		{"dominio repetido", []string{"init", "Notas", "--package", "com.ejemplo.app", "--link-domains", "notas.example,notas.example"}},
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

func TestAPIReusesNetworkingAndFixture(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "api", "notes", "Catalogo")
	next := invoke(t, root, "new", "api", "notes", "Usuarios")
	if len(next.Modified) != 0 || len(next.Created) != 4 {
		t.Fatalf("la segunda API reconfiguró el módulo: %v", next)
	}
	invoke(t, root, "new", "feature", "perfil")
	next = invoke(t, root, "new", "repository", "notes", "Usuarios")
	if len(next.Modified) != 0 || len(next.Created) != 5 {
		t.Fatalf("el segundo repositorio reconfiguró fixture: %v", next)
	}
}

func TestEmptyTestRecipe(t *testing.T) {
	for _, suffix := range []string{"   \n", " \r\n"} {
		root := tempProject(t)
		initForTest(t, root)
		put(t, root, "features/notes/domain/src/commonMain/kotlin/Caso.kt",
			"package otro.paquete\n// kore:test"+suffix+"@UseCase\nclass Caso\n")
		result := invoke(t, root, "new", "test", "notes", "Caso")
		if len(result.Created) != 1 || !bytes.Contains(read(t, root, result.Created[0]), []byte("@Ignore")) {
			t.Fatalf("se esperaba un test ignorado: %v", result)
		}
	}
}

func TestInsertRequiresAdjacentBlock(t *testing.T) {
	root := tempProject(t)
	const path = "build.gradle.kts"
	const original = "otraSeccion {\r\n    implementation(dep)\r\n}\r\ncommonTest.dependencies {\r\n    // kore:test-dependencies\r\n}\r\n"
	put(t, root, path, original)
	p := makePlan(root)
	p.insert(path, "// kore:test-dependencies", "implementation(dep)")
	p.insert(path, "// kore:test-dependencies", "implementation(dep)")
	var r report
	if err := p.prepare(false, &r); err != nil {
		t.Fatal(err)
	}
	if err := p.write(&r); err != nil {
		t.Fatal(err)
	}
	want := strings.Replace(original, "    // kore:test-dependencies", "    implementation(dep)\r\n    // kore:test-dependencies", 1)
	if got := string(read(t, root, path)); got != want {
		t.Fatalf("inserción inesperada: %q", got)
	}
}

func TestCreateWithoutHardLinks(t *testing.T) {
	for _, collision := range []bool{false, true} {
		root := tempProject(t)
		p := makePlan(root)
		p.link = func(_, target string) error {
			if collision && filepath.Base(target) == "segundo" {
				put(t, root, "segundo", "archivo ajeno")
			}
			return &os.LinkError{Op: "link", New: target, Err: syscall.ENOTSUP}
		}
		p.add("primero", []byte("contenido"), 0755)
		p.add("segundo", []byte("contenido"), 0644)
		var r report
		if err := p.prepare(false, &r); err != nil {
			t.Fatal(err)
		}
		err := p.write(&r)
		if collision {
			if !errors.Is(err, os.ErrExist) {
				t.Fatalf("se esperaba una colisión: %v", err)
			}
			if got := string(read(t, root, "segundo")); got != "archivo ajeno" {
				t.Fatalf("se sobrescribió el archivo ajeno: %q", got)
			}
			if got := pathsIn(t, root); !slices.Equal(got, []string{"segundo"}) {
				t.Fatalf("quedaron archivos después de revertir: %v", got)
			}
			continue
		}
		if err != nil {
			t.Fatal(err)
		}
		if got := string(read(t, root, "primero")); got != "contenido" {
			t.Fatalf("contenido inesperado: %q", got)
		}
		if runtime.GOOS != "windows" {
			info, err := os.Stat(filepath.Join(root, "primero"))
			if err != nil || info.Mode().Perm() != 0755 {
				t.Fatalf("permisos inesperados: %v, %v", info, err)
			}
		}
	}
}

func TestInitMCPHostVersion(t *testing.T) {
	for _, version := range []string{"0.0.0-local", "0.3.0", "1.0.0"} {
		t.Run(version, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root, "--kore-version", version)
			script := read(t, root, "apps/main/androidApp/build.gradle.kts")
			if !bytes.Contains(script, []byte("androidHost(")) {
				t.Fatal("falta el registro androidHost")
			}
		})
	}
}

func TestGraphInferenceInBuildPackage(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "feature", "perfil")
	put(t, root, routes+"/src/commonMain/kotlin/demo/build/Perfil.kt", "package demo.build\nobject Perfil : KoreGraph()\n")
	put(t, root, "features/perfil/ui/src/commonMain/kotlin/demo/build/Inicio.kt", `package demo.build
@KoreScreen(Inicio::class, graph = Perfil::class)
fun InicioScreen() {}`)
	result := invoke(t, root, "new", "screen", "perfil", "Detalle")
	checkScreenGraph(t, root, result, "demo.build.Perfil")
}

func TestFeatureGraphInference(t *testing.T) {
	const main = "com.keltam.kore.navigation.Main"
	const session = "com.ejemplo.notas.navigation.routes.Session"
	for _, tc := range []struct {
		name, annotations, graph string
	}{
		{"nombrados", `@KoreScreen(deepLink = "una coma, y un cierre )", graph = Session::class, route = First::class)
fun Primera() {}
@KoreScreen(route = Second::class, graph = Sesion::class)
fun Segunda() {}
@KoreScreen(route = Third::class, graph = com.ejemplo.notas.navigation.routes.Session::class)
fun Tercera() {}`, session},
		{"posicionales", `@KoreScreen(First::class, Session::class)
fun Primera() {}
@com.keltam.kore.KoreScreen(Second::class, graph = Sesion::class)
fun Segunda() {}`, session},
		{"predeterminado", `@KoreScreen(First::class)
fun Primera() {}
@KoreScreen(route = Second::class, deepLink = "segundo")
fun Segunda() {}
@KoreScreen(Third::class, com.keltam.kore.navigation.Main::class)
fun Tercera() {}`, main},
		{"mezcla con Main implícito", `@KoreScreen(First::class, Session::class)
fun Primera() {}
@KoreScreen(Second::class)
fun Segunda() {}`, main},
		{"mismo nombre en dos paquetes", `@KoreScreen(First::class, Session::class)
fun Primera() {}
@KoreScreen(Second::class, OtroSession::class)
fun Segunda() {}`, main},
		{"anotación en comentario", `// @KoreScreen(First::class, OtroSession::class)
@KoreScreen(Second::class, Session::class)
fun Segunda() {}`, session},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			invoke(t, root, "new", "feature", "perfil")
			put(t, root, routes+"/src/commonMain/kotlin/otro/Session.kt", "package otro\nobject Session : KoreGraph()\n")
			put(t, root, "features/perfil/ui/src/commonMain/kotlin/Existentes.kt", `package ejemplo

import com.ejemplo.notas.navigation.routes.Session
import com.ejemplo.notas.navigation.routes.Session as Sesion
import otro.Session as OtroSession

`+tc.annotations+"\n")
			result := invoke(t, root, "new", "screen", "perfil", "Detalle")
			checkScreenGraph(t, root, result, tc.graph)
		})
	}
}

func checkScreenGraph(t *testing.T, root string, result report, graph string) {
	t.Helper()
	for _, file := range result.Created {
		if strings.HasSuffix(file, "Screen.kt") {
			body := string(read(t, root, file))
			if !strings.Contains(body, "import "+graph+"\n") ||
				!strings.Contains(body, "graph = "+shortName(graph)+"::class,") {
				t.Fatalf("%s debe usar el grafo %s", file, graph)
			}
			return
		}
	}
	t.Fatal("falta la pantalla generada")
}

func TestScreenImportCollisions(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "graph", "DetalleTags")
	put(t, root, routes+"/src/commonMain/kotlin/Claves.kt", `package ejemplo.nav

object Button : KoreGraph()
object UiIntent : KoreGraph()
object Grafos {
    object Cuenta : KoreGraph()
}
object Paneles {
    object Cuenta : KoreShellKey
}
`)
	for _, tc := range []struct {
		name, graph, shell string
		expected           []string
	}{
		{"Detalle", "DetalleTags", "", []string{
			"import com.ejemplo.notas.navigation.routes.DetalleTags as DetalleTagsGraph\n",
			"graph = DetalleTagsGraph::class,",
			"object DetalleTags {",
		}},
		{"Contrato", "UiIntent", "", []string{
			"import ejemplo.nav.UiIntent as UiIntentGraph\n",
			"ContratoUiIntent as UiIntent\n",
			"graph = UiIntentGraph::class,",
			"execUiIntent(intent = UiIntent.Increment)",
		}},
		{"Compose", "Button", "", []string{
			"import androidx.compose.material3.Button\n",
			"import ejemplo.nav.Button as ButtonGraph\n",
			"graph = ButtonGraph::class,",
		}},
		{"Anidadas", "Grafos.Cuenta", "Paneles.Cuenta", []string{
			"import ejemplo.nav.Grafos.Cuenta\n",
			"import ejemplo.nav.Paneles.Cuenta as CuentaShell\n",
			"graph = Cuenta::class,",
			"@InShell(key = CuentaShell::class)",
		}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			args := []string{"new", "screen", "notes", tc.name, "--graph", tc.graph}
			if tc.shell != "" {
				args = append(args, "--shell", tc.shell)
			}
			result := invoke(t, root, args...)
			generated := snapshot(t, root, result.Created)
			for _, want := range tc.expected {
				if !strings.Contains(generated, want) {
					t.Errorf("falta %q en la pantalla generada", want)
				}
			}
		})
	}
}

func TestNestedNavigationObjects(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	put(t, root, routes+"/src/commonMain/kotlin/Claves.kt", `package ejemplo.nav

object Contenedor {
    object Graphs {
        data object Cuenta : KoreGraph(
            shell = Contenedor.PanelShell,
        )
    }
    data object PanelShell : KoreShellKey
}
object Otro : KoreGraph()
`)
	result := invoke(t, root, "new", "screen", "notes", "Detalle",
		"--graph", "Contenedor.Graphs.Cuenta", "--shell", "ejemplo.nav.Contenedor.PanelShell")
	checkScreenGraph(t, root, result, "ejemplo.nav.Contenedor.Graphs.Cuenta")
	generated := snapshot(t, root, result.Created)
	if !strings.Contains(generated, "import ejemplo.nav.Contenedor.PanelShell\n") ||
		!strings.Contains(generated, "@InShell(key = PanelShell::class)") {
		t.Fatal("la pantalla debe importar la Shell anidada")
	}
	invoke(t, root, "new", "feature", "perfil")
	put(t, root, "features/perfil/ui/src/commonMain/kotlin/Existente.kt", `package ejemplo

import ejemplo.nav.Contenedor.Graphs

@KoreScreen(PrimeraRoute::class, Graphs.Cuenta::class)
fun Primera() {}
`)
	checkScreenGraph(t, root, invoke(t, root, "new", "screen", "perfil", "Otra"), "ejemplo.nav.Contenedor.Graphs.Cuenta")
	checkScreenGraph(t, root, invoke(t, root, "new", "screen", "notes", "Otra", "--graph", "Otro"), "ejemplo.nav.Otro")
	failCommand(t, root, "usa el nombre calificado", "new", "screen", "notes", "Error", "--graph", "Cuenta")
}

func TestNavigationNameCollisions(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	put(t, root, routes+"/src/commonMain/kotlin/Claves.kt", `package otro.paquete
object Cuenta
data object PanelShell
`)
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "ya existe", "new", "graph", "Cuenta", "--force")
	failCommand(t, root, "ya existe", "new", "shell", "Panel", "--force")
	for _, name := range []string{"KoreGraph", "KoreShellKey", "KoreHostKey", "KoreGuardKey",
		"KoreTransitionKey", "Main", "MainHost", "Fade", "SlideHorizontal", "SlideVertical", "None"} {
		for _, kind := range []string{"graph", "shell"} {
			failCommand(t, root, "reservado por Kore", "new", kind, name)
		}
	}
	if snapshot(t, root, pathsIn(t, root)) != before {
		t.Fatal("se escribió pese a una colisión")
	}
}

func TestNewFeatureWithoutSettingsMarker(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	body := strings.ReplaceAll(string(read(t, root, settings)), "// kore:features", "")
	put(t, root, settings, body)
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "// kore:features", "new", "feature", "perfil")
	if snapshot(t, root, pathsIn(t, root)) != before {
		t.Fatal("se escribió sin el marcador en settings.gradle.kts")
	}
}

func TestRegenerateMockTests(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	for _, name := range []string{"NotesRepositoryImpl", "NotesViewModel", "AddNoteUC"} {
		files := slices.DeleteFunc(pathsIn(t, root), func(path string) bool {
			return !strings.HasSuffix(path, "/"+name+"Test.kt")
		})
		if len(files) != 1 {
			t.Fatalf("%s: se espera un solo test: %v", name, files)
		}
		file := files[0]
		original := read(t, root, file)
		put(t, root, file, "// reemplazar\n")
		invoke(t, root, "new", "test", "notes", name, "--force")
		if !bytes.Equal(original, read(t, root, file)) || !bytes.Contains(original, []byte("verifySuspend {")) {
			t.Errorf("new test no reproduce el test con Mokkery de %s", name)
		}
	}
	for _, file := range pathsIn(t, root) {
		if strings.Contains(file, "/fixture/") && strings.HasSuffix(file, ".kt") {
			source := string(read(t, root, file))
			if strings.Contains(source, "Repository") || !strings.Contains(source, "fun build") {
				t.Errorf("fixture debe contener solo builders de datos: %s", file)
			}
		}
	}
}

// testdata/legacy conserva las fuentes y los tests de init.golden y usecase.golden anteriores a Mokkery.
func TestRegenerateLegacyTests(t *testing.T) {
	root := tempProject(t)
	invoke(t, root, "init", "Notas", "--package", "com.mi_empresa.app", "--dir", ".")
	invoke(t, root, "new", "feature", "mi-perfil")
	for _, tc := range []struct{ feature, layer, name string }{
		{"notes", "data", "NotesRepositoryImpl"},
		{"notes", "domain", "AddNoteUC"},
		{"notes", "ui", "NotesViewModel"},
		{"mi-perfil", "domain", "GuardarUC"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			legacy := func(name string) string {
				return string(read(t, "testdata/legacy", name+".kt"))
			}
			body := legacy(tc.name)
			pkg := string(kotlinPackage.FindSubmatch([]byte(body))[1])
			dir := "features/" + tc.feature + "/" + tc.layer
			put(t, root, source(dir, "commonMain", pkg)+"/"+tc.name+".kt", body)
			test := source(dir, "commonTest", pkg) + "/" + tc.name + "Test.kt"
			put(t, root, test, "// reemplazar\n")
			invoke(t, root, "new", "test", tc.feature, tc.name, "--force")
			if got := string(read(t, root, test)); got != legacy(tc.name+"Test") {
				t.Errorf("el test regenerado no coincide con la plantilla anterior:\n%s", got)
			}
		})
	}
}

func TestRegenerateUseCaseWithBuilders(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "feature", "perfil")
	invoke(t, root, "new", "usecase", "perfil", "Guardar", "--params", "--result")
	const file = "features/perfil/domain/src/commonTest/kotlin/com/ejemplo/notas/features/perfil/domain/usecase/GuardarUCTest.kt"
	original := read(t, root, file)
	put(t, root, file, "// reemplazar\n")
	invoke(t, root, "new", "test", "perfil", "GuardarUC", "--force")
	if !bytes.Equal(original, read(t, root, file)) {
		t.Fatal("new test no reproduce el test con los builders de GuardarUC")
	}
}

func TestForceUseCaseChangesBuildersWithFlags(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	const fixture = "features/notes/fixture/build.gradle.kts"
	put(t, root, fixture, "// Configuración manual\n")
	const domain = "features/notes/domain/"
	if bytes.Contains(read(t, root, domain+"build.gradle.kts"), []byte(":notes:fixture")) {
		t.Fatal("domain depende de fixture")
	}
	const pkg = "/kotlin/com/ejemplo/notas/features/notes/domain/usecase/"
	main := domain + "src/commonMain" + pkg + "GuardarUC.kt"
	test := domain + "src/commonTest" + pkg + "GuardarUCTest.kt"
	for i, flags := range [][]string{{"--params", "--result"}, {}, {"--params", "--result"}, {"--params"}, {"--result"}} {
		args := []string{"new", "usecase", "notes", "Guardar"}
		if i > 0 {
			args = append(args, "--force")
		}
		report := invoke(t, root, append(args, flags...)...)
		if files := append(report.Created, report.Modified...); !slices.Equal(files, []string{main, test}) {
			t.Fatalf("%v: archivos inesperados %v", flags, files)
		}
		source, tests := string(read(t, root, main)), string(read(t, root, test))
		for _, kind := range []string{"Params", "Result"} {
			want := slices.Contains(flags, "--"+strings.ToLower(kind))
			builder := "buildGuardar" + kind
			if strings.Contains(source, "data class "+kind) != want ||
				strings.Contains(tests, "private fun "+builder+"(") != want ||
				strings.Contains(tests, builder+"()") != want ||
				strings.Contains(tests, "GuardarUC."+kind) != want {
				t.Fatalf("%v: el caso de uso y el test no concuerdan para %s", flags, kind)
			}
		}
	}
}

func TestRepositoryStoreNamesInEitherOrder(t *testing.T) {
	for _, names := range [][]string{{"Perfil", "MemoryPerfil"}, {"MemoryPerfil", "Perfil"}} {
		t.Run(names[0], func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			invoke(t, root, "new", "feature", "perfil")
			for _, name := range names {
				invoke(t, root, "new", "repository", "perfil", name)
			}
			const dir = "features/perfil/data/src/commonMain/kotlin/com/ejemplo/notas/features/perfil/data/repository/"
			for _, name := range names {
				source := string(read(t, root, dir+name+"RepositoryImpl.kt"))
				store := name + "Store"
				for _, want := range []string{
					"interface " + store + " {",
					"@Single(binds = [" + store + "::class])",
					"class " + store + "Impl : " + store + " {",
				} {
					if !strings.Contains(source, want) {
						t.Errorf("falta %q en %sRepositoryImpl", want, name)
					}
				}
			}
		})
	}
}

func TestScreenAddsDesktopTestsToPreviousUIOnce(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	const build = "features/notes/ui/build.gradle.kts"
	original := string(read(t, root, build))
	start := strings.Index(original, `        getByName("desktopTest").dependencies {`)
	end := strings.Index(original, "        commonTest.dependencies {")
	if start < 0 || start >= end {
		t.Fatal("falta el bloque de pruebas de escritorio")
	}
	put(t, root, build, original[:start]+original[end:])
	for _, name := range []string{"Detalle", "Historial"} {
		invoke(t, root, "new", "screen", "notes", name)
		if string(read(t, root, build)) != original {
			t.Fatal("new screen debe restaurar las dependencias de escritorio una sola vez")
		}
	}
}

func TestScreenCompletesDesktopDependencies(t *testing.T) {
	const build = "features/notes/ui/build.gradle.kts"
	const header = `        getByName("desktopTest").dependencies {`
	for _, test := range []struct{ name, block string }{
		{"otro source set", ""},
		{"bloque parcial", header + "\n            implementation(libs.compose.ui.test)\n        }\n"},
		{"bloque en una línea", header + " implementation(libs.kotlin.test.junit) }\n"},
	} {
		t.Run(test.name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			original := string(read(t, root, build))
			start := strings.Index(original, header)
			end := strings.Index(original, "        commonTest.dependencies {")
			other := strings.Replace(original[end:], "commonTest.dependencies {", "commonTest.dependencies {\n            implementation(libs.compose.ui.test)", 1)
			put(t, root, build, original[:start]+test.block+other)
			for _, name := range []string{"Detalle", "Historial"} {
				invoke(t, root, "new", "screen", "notes", name)
				result := string(read(t, root, build))
				if !strings.HasSuffix(result, other) || strings.Count(result, header) != 1 {
					t.Fatal("se modificó otro source set o se duplicó desktopTest")
				}
				desktop := strings.TrimSuffix(result, other)[start:]
				for _, dep := range []string{"compose.desktop.currentOs", "libs.compose.ui.test", "libs.kotlin.test.junit"} {
					if strings.Count(desktop, "implementation("+dep+")") != 1 {
						t.Fatalf("se esperaba una sola dependencia %s en %s", dep, desktop)
					}
				}
			}
		})
	}
}

func TestAPIAndRepositoryHaveIndependentNames(t *testing.T) {
	for _, first := range []bool{true, false} {
		root := tempProject(t)
		initForTest(t, root)
		if first {
			invoke(t, root, "new", "api", "notes", "Catalogo")
		}
		invoke(t, root, "new", "repository", "notes", "CatalogoApi")
		if !first {
			invoke(t, root, "new", "api", "notes", "Catalogo")
		}
	}
}

func TestAPIIntegrationImportCollisions(t *testing.T) {
	for _, name := range []string{"NetworkError", "HttpMethod", "HttpStatusCode"} {
		t.Run(name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			invoke(t, root, "new", "api", "notes", name)
			file := "features/notes/data/src/commonTest/kotlin/com/ejemplo/notas/features/notes/data/api/" + name + "RemoteDSIntegrationTest.kt"
			body := string(read(t, root, file))
			for _, want := range []string{
				"import com.ejemplo.notas.features.notes.domain.model." + name + " as DomainModel\n",
				"import com.keltam.kore.networking.NetworkError\n",
				"import io.ktor.http.HttpMethod\n",
				"import io.ktor.http.HttpStatusCode\n",
				`val item = DomainModel(text = "Comprar pan")`,
			} {
				if !strings.Contains(body, want) {
					t.Errorf("falta %q en %s", want, file)
				}
			}
		})
	}
}

func TestScreenDesktopTestAnchor(t *testing.T) {
	const build = "features/notes/ui/build.gradle.kts"
	const comment = "        /* comparación\n        commonTest.dependencies {\n        }\n        */\n"
	for _, tc := range []struct {
		name, block string
		warn        bool
	}{
		{"directo", "commonTest.dependencies { }", false},
		{"anidado", "commonTest { dependencies { } }", false},
		{"delegado", "val commonTest by getting { dependencies { } }", false},
		{"por nombre", `getByName("commonTest").dependencies { }`, false},
		{"solo comentario", "", true},
		{"ambiguo", "commonTest.dependencies { }\n        commonTest { }", true},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			original := string(read(t, root, build))
			start := strings.Index(original, `        getByName("desktopTest").dependencies {`)
			end := strings.Index(original, "        commonTest.dependencies {")
			prefix := original[:start] + comment
			suffix := "        " + tc.block + "\n    }\n}\n"
			before := prefix + suffix
			put(t, root, build, before)
			for _, name := range []string{"Detalle", "Historial"} {
				result := invoke(t, root, "new", "screen", "notes", name)
				got := string(read(t, root, build))
				if tc.warn {
					if got != before || len(result.Warnings) != 1 || !strings.Contains(snapshot(t, root, result.Created), "class "+name+"ScreenTest") {
						t.Fatalf("se esperaba generar la pantalla con aviso sin editar el build: %v", result)
					}
					for _, want := range []string{build, "desktopTest", "compose.desktop.currentOs", "libs.compose.ui.test", "libs.kotlin.test.junit"} {
						if !strings.Contains(result.Warnings[0], want) {
							t.Errorf("falta %s en el aviso", want)
						}
					}
				} else if got != prefix+original[start:end]+suffix || len(result.Warnings) != 0 {
					t.Fatalf("inserción inesperada con %q: %s", tc.block, got)
				}
			}
		})
	}
}
