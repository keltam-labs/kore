package kore

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func writeThemeSource(t *testing.T, root, path, source string) {
	t.Helper()
	file := filepath.Join(root, path)
	if err := os.MkdirAll(filepath.Dir(file), 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(file, []byte("package demo.design\n"+source), 0644); err != nil {
		t.Fatal(err)
	}
}

const themeImportLine = "import com.keltam.kore.KoreTheme\n"

func TestProjectTheme(t *testing.T) {
	for _, tc := range []struct{ name, source, themeImport, call string }{
		{"material", themeImportLine + "// @KoreTheme fun Falso()\nval s = \"@KoreTheme fun Otro()\"", "androidx.compose.material3.MaterialTheme", "MaterialTheme"},
		{"sin import", "@KoreTheme fun Ajeno() {}", "androidx.compose.material3.MaterialTheme", "MaterialTheme"},
		{"comodín", "import com.keltam.kore.*\n@KoreTheme fun Marca() {}", "demo.design.Marca", "Marca"},
		{"comodín oculto", "import otro.KoreTheme\nimport com.keltam.kore.*\n@KoreTheme fun Ajeno() {}", "androidx.compose.material3.MaterialTheme", "MaterialTheme"},
		{"homónima", "import otro.KoreTheme\n@KoreTheme fun Ajeno() {}", "androidx.compose.material3.MaterialTheme", "MaterialTheme"},
		{"alias", "import com.keltam.kore.KoreTheme as Tema\r\n@Composable @Tema fun Marca(content: @Composable () -> Unit) {}", "demo.design.Marca", "Marca"},
		{"tema", themeImportLine + "@KoreTheme\n@Composable\npublic fun DemoTheme(content: @Composable () -> Unit) {}", "demo.design.DemoTheme", "DemoTheme"},
		{"calificado", "@Composable\n@com.keltam.kore.KoreTheme()\nfun Marca(content: @Composable () -> Unit) {}", "demo.design.Marca", "Marca"},
		{"raíz", themeImportLine + "@KoreTheme @Deprecated(\"ejemplo\") @Composable fun App(content: @Composable () -> Unit) {}", "demo.design.App", "App"},
		{"colisión", themeImportLine + "@KoreTheme @Composable fun Text(content: @Composable () -> Unit) {}", "demo.design.Text as TextTheme", "TextTheme"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			for _, dir := range []string{"core/build", ".cache", "core/.oculto"} {
				writeThemeSource(t, root, dir+"/src/commonMain/kotlin/Otro.kt", themeImportLine+"@KoreTheme fun Ignorado() {}")
			}
			writeDesignTheme(t, root, tc.source)
			initForTest(t, root, "--force")
			if tc.call != "MaterialTheme" {
				for _, file := range []string{"apps/main/build.gradle.kts", notesBuild} {
					checkThemeDependency(t, root, file)
				}
				if !strings.Contains(string(read(t, root, settings)), `include(":core:design")`) {
					t.Fatal("init perdió el módulo del tema")
				}
			}
			invoke(t, root, "new", "screen", "notes", "Detalle")
			const ui = "features/notes/ui/src/commonMain/kotlin/com/ejemplo/notas/features/notes/ui/"
			for _, file := range []string{"apps/main/src/commonMain/kotlin/com/ejemplo/notas/App.kt", ui + "notes/NotesScreen.kt", ui + "detalle/DetalleScreen.kt"} {
				body := string(read(t, root, file))
				imp, call := tc.themeImport, tc.call
				if strings.HasSuffix(file, "/App.kt") {
					switch tc.name {
					case "colisión":
						imp, call = "demo.design.Text", "Text"
					case "raíz":
						imp, call = "demo.design.App as AppTheme", "AppTheme"
					}
				}
				if !strings.Contains(body, "import "+imp+"\n") || !strings.Contains(body, "\n    "+call+" {\n") ||
					strings.Contains(body, "MaterialTheme.typography") || (tc.call != "MaterialTheme" && strings.Contains(body, "MaterialTheme")) {
					t.Errorf("%s: tema incorrecto\n%s", file, body)
				}
			}
		})
	}
}

func TestThemeSourceSets(t *testing.T) {
	for _, set := range []string{"commonTest", "androidMain", "desktopMain"} {
		t.Run(set, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			writeThemeSource(t, root, "core/design/src/"+set+"/kotlin/Otro.kt", themeImportLine+"@KoreTheme @Composable fun Otro() {}")
			check := func(want string) {
				t.Helper()
				g := generator{plan: makePlan(root)}
				if got := g.projectTheme(); got != want || g.err != nil {
					t.Fatalf("tema = %q, error = %v, se esperaba %q", got, g.err, want)
				}
			}
			check("androidx.compose.material3.MaterialTheme")
			writeDesignTheme(t, root, themeImportLine+"@KoreTheme @Composable fun Marca() {}")
			check("demo.design.Marca")
		})
	}
}

func TestDuplicateThemesLeaveProjectUnchanged(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	writeThemeSource(t, root, "a/src/commonMain/kotlin/A.kt", themeImportLine+"@KoreTheme @Composable fun A() {}")
	writeThemeSource(t, root, "b/src/commonMain/kotlin/B.kt", "import com.keltam.kore.*\n@Composable @KoreTheme fun B() {}")
	before := snapshot(t, root, pathsIn(t, root))
	for _, args := range [][]string{
		{"new", "screen", "notes", "Detalle"},
		{"init", "Notas", "--package", "com.ejemplo.notas", "--dir", ".", "--force"},
	} {
		failCommand(t, root, "Hay más de un @KoreTheme: a/src/commonMain/kotlin/A.kt, b/src/commonMain/kotlin/B.kt", args...)
		if snapshot(t, root, pathsIn(t, root)) != before {
			t.Fatalf("%v modifica el proyecto", args)
		}
	}
}

const notesBuild = "features/notes/ui/build.gradle.kts"
const designDependency = `implementation(project(":core:design"))`

func writeDesignTheme(t *testing.T, root, source string) {
	t.Helper()
	writeThemeSource(t, root, "core/design/src/commonMain/kotlin/demo/design/Tema.kt", source)
	if err := os.WriteFile(filepath.Join(root, "core/design/build.gradle.kts"), nil, 0644); err != nil {
		t.Fatal(err)
	}
	data, err := os.ReadFile(filepath.Join(root, settings))
	if err != nil && !os.IsNotExist(err) {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(root, settings), append(data, []byte("include(\":core:design\")\n")...), 0644); err != nil {
		t.Fatal(err)
	}
}

func checkThemeDependency(t *testing.T, root, file string) {
	t.Helper()
	body := string(read(t, root, file))
	_, block, found := strings.Cut(body, "commonMain.dependencies {")
	block, _, _ = strings.Cut(block, "}")
	if !found || !strings.Contains(block, designDependency) || strings.Count(body, designDependency) != 1 {
		t.Fatalf("%s: se esperaba una dependencia al tema en commonMain\n%s", file, body)
	}
}

func TestScreenThemeDependency(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	writeDesignTheme(t, root, themeImportLine+"@KoreTheme @Composable fun Marca() {}")
	for _, name := range []string{"Detalle", "Resumen"} {
		invoke(t, root, "new", "screen", "notes", name)
		checkThemeDependency(t, root, notesBuild)
	}
}

func TestThemeMissingFromSettings(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	original := read(t, root, settings)
	writeDesignTheme(t, root, themeImportLine+"@KoreTheme @Composable fun Marca() {}")
	if err := os.WriteFile(filepath.Join(root, settings), append(original, []byte("// include(\":core:design\")\n")...), 0644); err != nil {
		t.Fatal(err)
	}
	before := snapshot(t, root, pathsIn(t, root))
	for _, args := range [][]string{
		{"new", "screen", "notes", "Detalle"},
		{"init", "Notas", "--package", "com.ejemplo.notas", "--dir", ".", "--force"},
	} {
		failCommand(t, root, ":core:design no está incluido en settings.gradle.kts", args...)
		if snapshot(t, root, pathsIn(t, root)) != before {
			t.Fatalf("%v modifica el proyecto", args)
		}
	}
}

func TestThemeOutsideDesignLeavesProjectUnchanged(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	const file = "apps/main/src/commonMain/kotlin/Tema.kt"
	writeThemeSource(t, root, file, themeImportLine+"@KoreTheme @Composable fun Marca() {}")
	const build = "apps/main/build.gradle.kts"
	put(t, root, build, string(read(t, root, build))+`
kore { /* design() */ }
other { design() }
val example = "kore { design() }"
`)
	put(t, root, "gradle.properties", "# kore.designModules=:apps:main\nkore.designModules=:apps:main2\n")
	before := snapshot(t, root, pathsIn(t, root))
	for _, args := range [][]string{
		{"new", "screen", "notes", "Detalle"},
		{"init", "Notas", "--package", "com.ejemplo.notas", "--dir", ".", "--force"},
	} {
		failCommand(t, root, "@KoreTheme debe estar en un módulo design ("+file+"). Muévelo a :core:design o declara kore { design() } en su módulo.", args...)
		if snapshot(t, root, pathsIn(t, root)) != before {
			t.Fatalf("%v modifica el proyecto", args)
		}
	}
}

func TestCustomDesignModule(t *testing.T) {
	for _, tc := range []struct{ name, script, properties string }{
		{"bloque", "kore {\n    design()\n}", ""},
		{"propiedad", "", "kore.designModules = :otro, :marca:tema, :tercero\n"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			writeThemeSource(t, root, "marca/tema/src/commonMain/kotlin/Tema.kt", themeImportLine+"@KoreTheme @Composable fun Marca() {}")
			put(t, root, settings, `include(":marca:tema")`)
			put(t, root, "marca/tema/build.gradle.kts", tc.script)
			put(t, root, "gradle.properties", tc.properties)
			initForTest(t, root, "--force")
			invoke(t, root, "new", "screen", "notes", "Detalle")
			for _, file := range []string{"apps/main/build.gradle.kts", notesBuild} {
				if !strings.Contains(string(read(t, root, file)), `implementation(project(":marca:tema"))`) {
					t.Fatalf("falta la dependencia al tema en %s", file)
				}
			}
		})
	}
}

func TestScreenThemeInSameModule(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	writeThemeSource(t, root, "features/notes/ui/src/commonMain/kotlin/Tema.kt", themeImportLine+"@KoreTheme @Composable fun Marca() {}")
	put(t, root, notesBuild, string(read(t, root, notesBuild))+"\nkore { design() }\n")
	before := string(read(t, root, notesBuild))
	invoke(t, root, "new", "screen", "notes", "Detalle")
	if string(read(t, root, notesBuild)) != before {
		t.Fatal("se modificó el módulo que ya contiene el tema")
	}
}

func TestScreenKeepsExistingThemeAPI(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	writeDesignTheme(t, root, themeImportLine+"@KoreTheme @Composable fun Marca() {}")
	before := strings.Replace(string(read(t, root, notesBuild)), "commonMain.dependencies {",
		`commonMain.dependencies {
            api(project(":core:design")) // Ya se exporta el tema.`, 1)
	if err := os.WriteFile(filepath.Join(root, notesBuild), []byte(before), 0644); err != nil {
		t.Fatal(err)
	}
	invoke(t, root, "new", "screen", "notes", "Detalle")
	if string(read(t, root, notesBuild)) != before {
		t.Fatal("se modificó una dependencia ya declarada con api")
	}
}
