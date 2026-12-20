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
		{"material", themeImportLine + "// @KoreTheme fun Fake()\nval s = \"@KoreTheme fun Other()\"", "androidx.compose.material3.MaterialTheme", "MaterialTheme"},
		{"without import", "@KoreTheme fun Unrelated() {}", "androidx.compose.material3.MaterialTheme", "MaterialTheme"},
		{"wildcard", "import com.keltam.kore.*\n@KoreTheme fun Brand() {}", "demo.design.Brand", "Brand"},
		{"hidden wildcard", "import other.KoreTheme\nimport com.keltam.kore.*\n@KoreTheme fun Unrelated() {}", "androidx.compose.material3.MaterialTheme", "MaterialTheme"},
		{"same name", "import other.KoreTheme\n@KoreTheme fun Unrelated() {}", "androidx.compose.material3.MaterialTheme", "MaterialTheme"},
		{"alias", "import com.keltam.kore.KoreTheme as Theme\r\n@Composable @Theme fun Brand(content: @Composable () -> Unit) {}", "demo.design.Brand", "Brand"},
		{"theme", themeImportLine + "@KoreTheme\n@Composable\npublic fun DemoTheme(content: @Composable () -> Unit) {}", "demo.design.DemoTheme", "DemoTheme"},
		{"qualified", "@Composable\n@com.keltam.kore.KoreTheme()\nfun Brand(content: @Composable () -> Unit) {}", "demo.design.Brand", "Brand"},
		{"collision", themeImportLine + "@KoreTheme @Composable fun Text(content: @Composable () -> Unit) {}", "demo.design.Text as TextTheme", "TextTheme"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			for _, dir := range []string{"core/build", ".cache", "core/.hidden"} {
				writeThemeSource(t, root, dir+"/src/commonMain/kotlin/Other.kt", themeImportLine+"@KoreTheme fun Ignored() {}")
			}
			writeDesignTheme(t, root, tc.source)
			invoke(t, root, "new", "screen", "notes", "Detail")
			const file = "features/notes/ui/src/commonMain/kotlin/com/example/notes/features/notes/ui/detail/DetailScreen.kt"
			body := string(read(t, root, file))
			if !strings.Contains(body, "import "+tc.themeImport+"\n") || !strings.Contains(body, "private fun DetailScreenPreview() = "+tc.call+" {\n") ||
				strings.Contains(body, "MaterialTheme.typography") || (tc.call != "MaterialTheme" && strings.Contains(body, "MaterialTheme")) {
				t.Errorf("%s: incorrect theme\n%s", file, body)
			}
		})
	}
}

func TestThemeSourceSets(t *testing.T) {
	for _, set := range []string{"commonTest", "androidMain", "desktopMain"} {
		t.Run(set, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			writeThemeSource(t, root, "core/design/src/"+set+"/kotlin/Other.kt", themeImportLine+"@KoreTheme @Composable fun Other() {}")
			check := func(want string) {
				t.Helper()
				g := generator{plan: makePlan(root)}
				if got := g.projectTheme(); got != want || g.err != nil {
					t.Fatalf("theme = %q, error = %v, want %q", got, g.err, want)
				}
			}
			check("androidx.compose.material3.MaterialTheme")
			writeDesignTheme(t, root, themeImportLine+"@KoreTheme @Composable fun Brand() {}")
			check("demo.design.Brand")
		})
	}
}

func TestDuplicateThemesLeaveProjectUnchanged(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	writeThemeSource(t, root, "a/src/commonMain/kotlin/A.kt", themeImportLine+"@KoreTheme @Composable fun A() {}")
	writeThemeSource(t, root, "b/src/commonMain/kotlin/B.kt", "import com.keltam.kore.*\n@Composable @KoreTheme fun B() {}")
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "Multiple @KoreTheme declarations: a/src/commonMain/kotlin/A.kt, b/src/commonMain/kotlin/B.kt", "new", "screen", "notes", "Detail")
	if snapshot(t, root, pathsIn(t, root)) != before {
		t.Fatal("new screen modified the project")
	}
}

const notesBuild = "features/notes/ui/build.gradle.kts"
const designDependency = `implementation(project(":core:design"))`

func writeDesignTheme(t *testing.T, root, source string) {
	t.Helper()
	writeThemeSource(t, root, "core/design/src/commonMain/kotlin/demo/design/Theme.kt", source)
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
		t.Fatalf("%s: expected a theme dependency in commonMain\n%s", file, body)
	}
}

func TestScreenThemeDependency(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	writeDesignTheme(t, root, themeImportLine+"@KoreTheme @Composable fun Brand() {}")
	for _, name := range []string{"Detail", "Summary"} {
		invoke(t, root, "new", "screen", "notes", name)
		checkThemeDependency(t, root, notesBuild)
	}
}

func TestThemeMissingFromSettings(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	original := read(t, root, settings)
	writeDesignTheme(t, root, themeImportLine+"@KoreTheme @Composable fun Brand() {}")
	if err := os.WriteFile(filepath.Join(root, settings), append(original, []byte("// include(\":core:design\")\n")...), 0644); err != nil {
		t.Fatal(err)
	}
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, ":core:design is missing from settings.gradle.kts", "new", "screen", "notes", "Detail")
	if snapshot(t, root, pathsIn(t, root)) != before {
		t.Fatal("new screen modified the project")
	}
}

func TestThemeOutsideDesignLeavesProjectUnchanged(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	const file = "apps/main/src/commonMain/kotlin/Theme.kt"
	writeThemeSource(t, root, file, themeImportLine+"@KoreTheme @Composable fun Brand() {}")
	const build = "apps/main/build.gradle.kts"
	put(t, root, build, string(read(t, root, build))+`
kore { /* design() */ layer(KoreLayer.Ui) /* layer(KoreLayer.Design) */ }
other { design() }
val example = "kore { design() }"
`)
	put(t, root, "gradle.properties", "# kore.designModules=:apps:main\nkore.designModules=:apps:main2\n")
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "@KoreTheme must be in a design module ("+file+"). Move it to :core:design or declare kore { design() } or kore { layer(KoreLayer.Design) } in its module.", "new", "screen", "notes", "Detail")
	if snapshot(t, root, pathsIn(t, root)) != before {
		t.Fatal("new screen modified the project")
	}
}

func TestCustomDesignModule(t *testing.T) {
	for _, tc := range []struct{ name, script, properties string }{
		{"block", "kore {\n    design()\n}", ""},
		{"layer", "import com.keltam.kore.gradle.KoreLayer\n\nkore { layer(KoreLayer.Design) }", ""},
		{"qualified layer", "kore { layer(com.keltam.kore.gradle.KoreLayer.Design) }", ""},
		{"property", "", "kore.designModules = :other, :brand:theme, :third\n"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			writeThemeSource(t, root, "brand/theme/src/commonMain/kotlin/Theme.kt", themeImportLine+"@KoreTheme @Composable fun Brand() {}")
			put(t, root, settings, string(read(t, root, settings))+`include(":brand:theme")`)
			put(t, root, "brand/theme/build.gradle.kts", tc.script)
			put(t, root, "gradle.properties", tc.properties)
			invoke(t, root, "new", "screen", "notes", "Detail")
			if !strings.Contains(string(read(t, root, notesBuild)), `implementation(project(":brand:theme"))`) {
				t.Fatalf("missing theme dependency in %s", notesBuild)
			}
		})
	}
}

func TestScreenThemeInSameModule(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	writeThemeSource(t, root, "features/notes/ui/src/commonMain/kotlin/Theme.kt", themeImportLine+"@KoreTheme @Composable fun Brand() {}")
	put(t, root, notesBuild, string(read(t, root, notesBuild))+"\nkore { design() }\n")
	before := string(read(t, root, notesBuild))
	invoke(t, root, "new", "screen", "notes", "Detail")
	if string(read(t, root, notesBuild)) != before {
		t.Fatal("changed the module that already contains the theme")
	}
}

func TestScreenKeepsExistingThemeAPI(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	writeDesignTheme(t, root, themeImportLine+"@KoreTheme @Composable fun Brand() {}")
	before := strings.Replace(string(read(t, root, notesBuild)), "commonMain.dependencies {",
		`commonMain.dependencies {
            api(project(":core:design")) // The theme is already exported.`, 1)
	if err := os.WriteFile(filepath.Join(root, notesBuild), []byte(before), 0644); err != nil {
		t.Fatal(err)
	}
	invoke(t, root, "new", "screen", "notes", "Detail")
	if string(read(t, root, notesBuild)) != before {
		t.Fatal("changed a dependency already declared with api")
	}
}
