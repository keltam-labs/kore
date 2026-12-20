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

var update = flag.Bool("update", false, "update golden files")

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
		t.Fatalf("%v: exit code %d, stderr %s", args, code, stderr.String())
	}
	var r report
	if err := json.Unmarshal(stdout.Bytes(), &r); err != nil {
		t.Fatalf("invalid JSON output %q: %v", stdout.String(), err)
	}
	if r.Created == nil || r.Modified == nil || r.Next == nil {
		t.Fatalf("missing lists in output: %s", stdout.String())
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
		t.Fatalf("%v: exit code %d, stdout %q, stderr %q, want %q", args, code, stdout.String(), stderr.String(), want)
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
	fmt.Fprintf(&got, "Created: %d\nModified: %d\n", len(result.Created), len(result.Modified))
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
				t.Fatalf("%s differs starting at line %d: %q", file, i+1, line)
			}
		}
		t.Fatalf("%s differs in length", file)
	}
}

func initForTest(t *testing.T, root string, extra ...string) report {
	t.Helper()
	return invoke(t, root, append([]string{"init", "Notes", "--package", "com.example.notes", "--dir", "."}, extra...)...)
}

func TestInitGolden(t *testing.T) {
	for _, tc := range []struct {
		name  string
		flags []string
	}{
		{"init", []string{"--package", "com.my_company.app"}},
		{"init-no-shell", []string{"--package", "com.example.notes", "--no-shell"}},
		{"init-web", []string{"--package", "com.example.notes", "--web", "--maven-local", "--kore-version=0.0.0-local"}},
		{"init-web-subpath", []string{"--package", "com.example.notes", "--web", "--web-base-path", "/my-app/"}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			result := invoke(t, root, append([]string{"init", "Notes", "--dir", "."}, tc.flags...)...)
			golden(t, tc.name, root, result)
			if got := pathsIn(t, root); !slices.Equal(result.Created, got) || len(result.Modified) != 0 {
				t.Fatalf("report does not match files: %v", result)
			}
			if runtime.GOOS != "windows" {
				info, err := os.Stat(filepath.Join(root, "gradlew"))
				if err != nil || info.Mode().Perm()&0100 == 0 {
					t.Fatalf("gradlew must be executable: %v", err)
				}
			}
		})
	}
}

func TestGeneratedStyle(t *testing.T) {
	root := tempProject(t)
	result := invoke(t, root, "init", "Notes", "--package", "org.example.notes", "--web", "--dir", ".")
	generated := snapshot(t, root, result.Created)
	for _, want := range []string{
		"./gradlew spotlessCheck build",
		"fun mainViewController(): UIViewController",
		"MainViewControllerKt.mainViewController()",
		"KoreViewModel<UiState, UiIntent, UiEffect>",
		"modifier = Modifier\n            .fillMaxSize()\n            .padding(all = 24.dp),",
		"private fun NotesScreenPreview() = MaterialTheme {",
		"import org.example.notes.features.notes.fixture.buildNotesItems",
		"val repository = mock<NotesRepository>()",
		"val store = mock<NotesStore>()",
		"everySuspend { repository.list() } returns notes",
		"verifySuspend {",
	} {
		if !strings.Contains(generated, want) {
			t.Errorf("missing %q in generated project", want)
		}
	}
	if strings.Contains(generated, "koreNameArguments") || strings.Contains(generated, "@file:Suppress") {
		t.Error("sample app needs no migration or suppressions")
	}
}

func TestInitRejectsInvalidKoreVersionBeforeWriting(t *testing.T) {
	for _, version := range []string{"0.1", "v0.1.0", "stable"} {
		root := tempProject(t)
		failCommand(t, root, "invalid version", "init", "Notes", "--package", "com.example.notes",
			"--dir", ".", "--web", "--kore-version", version)
		if paths := pathsIn(t, root); len(paths) != 0 {
			t.Fatalf("init wrote files with Kore %s: %v", version, paths)
		}
	}
}

func TestInitRejectsOldKoreBeforeWriting(t *testing.T) {
	for _, v := range []string{"0.2.0", "0.2.99+build", "0.0.0", "0.0.0+build"} {
		root := tempProject(t)
		failCommand(t, root, "This CLI generates code for Kore 0.3.0 or later (requested "+v+").",
			"init", "Notes", "--package", "com.example.notes", "--dir", ".", "--kore-version", v)
		if paths := pathsIn(t, root); len(paths) != 0 {
			t.Fatalf("init wrote files with Kore %s: %v", v, paths)
		}
	}
}

func TestTemplateVersionCompatibility(t *testing.T) {
	original := version
	version = "0.3.0"
	t.Cleanup(func() { version = original })

	for _, v := range []string{"0.4.0", "0.10.0", "1.0.0"} {
		want := "Kore " + v + " is newer than this kore CLI (0.3.0). Update the kore CLI."
		t.Run("init rejects "+v, func(t *testing.T) {
			root := tempProject(t)
			failCommand(t, root, want, "init", "Notes", "--package", "com.example.notes", "--dir", ".", "--kore-version", v)
			if paths := pathsIn(t, root); len(paths) != 0 {
				t.Fatalf("init wrote files with Kore %s: %v", v, paths)
			}
		})
		t.Run("new rejects "+v, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			put(t, root, catalog, fmt.Sprintf("[versions]\nkore = %q\n", v))
			put(t, root, "kore.json", fmt.Sprintf(`{"basePackage":"com.example.notes","koreVersion":%q}`, v))
			before := snapshot(t, root, pathsIn(t, root))
			failCommand(t, root, want, "new", "screen", "notes", "Detail")
			if snapshot(t, root, pathsIn(t, root)) != before {
				t.Fatalf("new modified the project with Kore %s", v)
			}
		})
	}
	for _, v := range []string{"0.3.1", "0.0.0-local"} {
		t.Run("init and new accept "+v, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root, "--kore-version", v)
			invoke(t, root, "new", "screen", "notes", "Detail")
		})
	}
}

func TestNewRejectsOldKoreBeforeWriting(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	put(t, root, catalog, "[versions]\nkore = \"0.2.0\"\n")
	put(t, root, "kore.json", `{"basePackage":"com.example.notes","koreVersion":"0.2.0"}`)
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "The project uses Kore 0.2.0 and this CLI generates code for Kore 0.3.0 or later. "+
		"Update koreVersion in kore.json and the Kore version in gradle/libs.versions.toml.",
		"new", "screen", "notes", "Detail", "--force")
	if snapshot(t, root, pathsIn(t, root)) != before {
		t.Fatal("new modified the project with Kore 0.2.0")
	}
}

func TestNewRejectsDifferentCatalogVersionBeforeWriting(t *testing.T) {
	for _, tc := range []struct{ header, key, version string }{
		{"[versions]", "kore", "0.2.0"},
		{"[versions]", "kore", "0.4.0"},
		{"[versions]", `"kore"`, "0.4.0"},
		{"[versions]", "'kore'", "0.4.0"},
		{"[ versions ]", "kore", "0.4.0"},
		{"[ versions ] # versions", "'kore'", "0.4.0"},
	} {
		t.Run(tc.header+tc.key+tc.version, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root, "--kore-version", "0.3.0")
			data := strings.Replace(string(read(t, root, catalog)), "[versions]", tc.header, 1)
			put(t, root, catalog, strings.Replace(data, `kore = "0.3.0"`, fmt.Sprintf("%s = %q # Kore", tc.key, tc.version), 1))
			before := snapshot(t, root, pathsIn(t, root))
			failCommand(t, root, "kore.json specifies 0.3.0 and gradle/libs.versions.toml specifies "+tc.version,
				"new", "feature", "profile", "--force")
			if snapshot(t, root, pathsIn(t, root)) != before {
				t.Fatal("new modified the project with mismatched Kore versions")
			}
		})
	}
}

func TestNewUsesJSONWithoutCatalogVersion(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root, "--kore-version", "0.3.0")
	put(t, root, catalog, strings.Replace(string(read(t, root, catalog)), `kore = "0.3.0"`, "", 1))
	invoke(t, root, "new", "feature", "profile")
}

func TestNewAPIRejectsKtorfitBeforeWriting(t *testing.T) {
	for _, marker := range []string{"// kore:ktorfit", "ktorfit()"} {
		root := tempProject(t)
		initForTest(t, root)
		const build = "features/notes/data/build.gradle.kts"
		original := string(read(t, root, build)) + "\n" + marker + "\n"
		put(t, root, build, original)
		paths := pathsIn(t, root)
		failCommand(t, root, "uses Ktorfit", "new", "api", "notes", "Catalog")
		if !slices.Equal(paths, pathsIn(t, root)) || string(read(t, root, build)) != original {
			t.Fatal("new api changed the module that uses Ktorfit")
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
		{"subpath", []string{"--web-base-path", "/my-app/"}, "/my-app/", `<base href="/my-app/">`},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root, append([]string{"--web"}, tc.flags...)...)
			var cfg config
			if err := json.Unmarshal(read(t, root, "kore.json"), &cfg); err != nil {
				t.Fatal(err)
			}
			if cfg.Web == nil || cfg.Web.BasePath == nil || *cfg.Web.BasePath != tc.wantPath {
				t.Fatalf("missing web.basePath = %q in kore.json", tc.wantPath)
			}
			for _, target := range []string{"jsMain", "wasmJsMain"} {
				index := string(read(t, root, app+"/src/"+target+"/resources/index.html"))
				if tc.wantBase == "" && strings.Contains(index, "<base") ||
					tc.wantBase != "" && !strings.Contains(index, tc.wantBase) {
					t.Fatalf("%s: unexpected base in index.html: %s", target, index)
				}
				if !strings.Contains(index, `<script src="main.js"></script>`) {
					t.Fatalf("%s: missing relative reference to main.js", target)
				}
			}
		})
	}
	for _, invalid := range []string{"my-app/", "/my-app", "//other.example/"} {
		failCommand(t, tempProject(t), "web.basePath", "init", "Notes", "--package", "com.example.notes",
			"--web", "--web-base-path", invalid)
	}
}

func TestInitDeepLinks(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root, "--link-scheme", "notes", "--link-domains", "notes.example,www.notes.example")
	_, cfg, err := findProject(root)
	if err != nil {
		t.Fatal(err)
	}
	if cfg.DeepLinks.Scheme != "notes" || !slices.Equal(cfg.DeepLinks.Domains, []string{"notes.example", "www.notes.example"}) {
		t.Fatalf("incorrect configuration: %+v", cfg.DeepLinks)
	}
	manifest := string(read(t, root, app+"/androidApp/src/main/AndroidManifest.xml"))
	if strings.Count(manifest, `android:autoVerify="true"`) != 2 {
		t.Fatalf("expected one verified filter per domain: %s", manifest)
	}
	for _, value := range []string{`android:scheme="notes"`, `android:host="notes.example"`, `android:host="www.notes.example"`} {
		if !strings.Contains(manifest, value) {
			t.Fatalf("missing %s in manifest", value)
		}
	}
	plist := string(read(t, root, app+"/iosApp/Info.plist"))
	if !strings.Contains(plist, "<string>notes</string>") {
		t.Fatal("missing selected scheme in Info.plist")
	}
	legacy := tempProject(t)
	put(t, legacy, "kore.json", `{"basePackage":"com.my_company.app","koreVersion":"0.1.0"}`)
	_, cfg, err = findProject(legacy)
	if err != nil || cfg.DeepLinks.Scheme != "com.my-company.app" {
		t.Fatalf("default scheme for older kore.json: %+v, %v", cfg.DeepLinks, err)
	}
}

func TestDeepLinkGenerationByVersion(t *testing.T) {
	const screenDir = "features/notes/ui/src/commonMain/kotlin/com/example/notes/features/notes/ui/"
	for _, version := range []string{"0.3.0", "0.3.0-rc1", "0.3.0+build", "0.3.0-rc1+build", "0.3.1", "0.0.0-local", "0.0.0-dev+build"} {
		t.Run(version, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root, "--kore-version", version)
			initial := read(t, root, screenDir+"notes/NotesScreen.kt")
			if !bytes.Contains(initial, []byte("fun NotesScreen() = Stateful<NotesViewModel> {")) ||
				!bytes.Contains(initial, []byte("        NotesScreen()")) || bytes.Contains(initial, []byte("NotesContent")) {
				t.Fatal("screen and preview must share NotesScreen()")
			}
			if !bytes.Contains(initial, []byte(`deepLink = "notes/notes"`)) {
				t.Fatal("missing deepLink in NotesScreen")
			}
			var cfg config
			if err := json.Unmarshal(read(t, root, "kore.json"), &cfg); err != nil {
				t.Fatal(err)
			}
			if cfg.DeepLinks == nil || cfg.DeepLinks.Scheme != "com.example.notes" {
				t.Fatalf("incorrect default scheme: %+v", cfg.DeepLinks)
			}
			invoke(t, root, "new", "screen", "notes", "NoteDetail", "--route-args", "id")
			if !bytes.Contains(read(t, root, screenDir+"notedetail/NoteDetailScreen.kt"),
				[]byte(`deepLink = "notes/note-detail/{id}"`)) {
				t.Fatal("missing parameterized NoteDetail pattern")
			}
		})
	}
}

func TestGeneratedRemoteSourceUsesNetworking(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "api", "notes", "Catalog")
	invoke(t, root, "new", "api", "notes", "Prices")
	build := read(t, root, "features/notes/data/build.gradle.kts")
	for _, call := range []string{"networking()", "testing()"} {
		if bytes.Count(build, []byte(call)) != 1 {
			t.Fatalf("expected one call to %s in data", call)
		}
	}
	const test = "features/notes/data/src/commonTest/kotlin/com/example/notes/features/notes/data/api/CatalogRemoteDSIntegrationTest.kt"
	original := read(t, root, test)
	if err := os.Remove(filepath.Join(root, test)); err != nil {
		t.Fatal(err)
	}
	invoke(t, root, "new", "test", "notes", "CatalogRemoteDS")
	if !bytes.Equal(original, read(t, root, test)) {
		t.Fatal("regenerated test differs from original")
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
			t.Errorf("%s references Ktorfit", path)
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
	invoke(t, root, "new", "feature", "profile")
	invoke(t, root, "new", "repository", "profile", "User")
	build := string(read(t, root, "features/profile/fixture/build.gradle.kts"))
	if !strings.Contains(build, "implementation(libs.kore.output)") {
		t.Fatal("fixture does not depend on libs.kore.output")
	}
	updated := string(read(t, root, catalog))
	if strings.Count(updated, alias) != 1 || strings.Replace(updated, alias+"\n", "", 1) != previous {
		t.Fatal("catalog should preserve its contents and add only kore-output")
	}
	invoke(t, root, "new", "repository", "profile", "Contact")
	if string(read(t, root, catalog)) != updated {
		t.Fatal("second repository modified the catalog")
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

	plan := invoke(t, root, "new", "repository", "notes", "Catalog", "--dry-run")
	if !slices.Contains(plan.Modified, build) || string(read(t, root, build)) != legacy {
		t.Fatal("plan should report the fixture edit without writing it")
	}
	invoke(t, root, "new", "repository", "notes", "Catalog")
	if string(read(t, root, build)) != current {
		t.Fatal("fixture should restore kore-output after domain and preserve line breaks")
	}
	result := invoke(t, root, "new", "repository", "notes", "Prices")
	if slices.Contains(result.Modified, build) || string(read(t, root, build)) != current {
		t.Fatal("second repository modified fixture again")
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
	invoke(t, root, "new", "repository", "notes", "Catalog")
	want := strings.Replace(original, output, output+"\n            "+other, 1)
	if string(read(t, root, build)) != want {
		t.Fatal("a comment or commonTest dependency does not cover commonMain")
	}
}

func TestRepositoryRejectsUnexpectedFixture(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	const build = "features/notes/fixture/build.gradle.kts"
	put(t, root, build, strings.Replace(string(read(t, root, build)), "commonMain.dependencies", "commonTest.dependencies", 1))
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, build, "new", "repository", "notes", "Catalog")
	if snapshot(t, root, pathsIn(t, root)) != before {
		t.Fatal("project changed despite missing commonMain.dependencies in fixture")
	}
}

func TestRepositoryReusesFixtureDependencyBeforeKtorMock(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "repository", "notes", "Catalog")
	const build = "features/notes/data/build.gradle.kts"
	const dependency = `implementation(project(":features:notes:fixture"))`
	original := string(read(t, root, build))
	put(t, root, build, strings.Replace(original, dependency, dependency+"\n            implementation(libs.ktor.client.mock)", 1))
	invoke(t, root, "new", "repository", "notes", "Prices")
	if count := strings.Count(string(read(t, root, build)), dependency); count != 1 {
		t.Fatalf("fixture dependency appears %d times", count)
	}
}

func TestNamedCallLength(t *testing.T) {
	const prefix = "    @SerialName"
	// The accented letter takes one UTF-16 code unit and the emoji takes two.
	value := strings.Repeat("á", 120-len(prefix+`(value = "")`)-2) + "🌍"
	arg := "value = " + kotlinString(value)
	if got := namedCall(120, prefix, "", arg); got != prefix+"("+arg+")" {
		t.Errorf("split a 120-character line: %s", got)
	}
	arg = "value = " + kotlinString(value+"x")
	if got := namedCall(120, prefix, "", arg); got != prefix+"(\n        "+arg+",\n    )" {
		t.Errorf("expected the argument on its own line: %s", got)
	}
}

func TestProjectLineLength(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	put(t, root, ".editorconfig", "root = true\n[*]\nmax_line_length = 80\n[*.{kt,kts}]\nmax_line_length = 140\n[*.md]\nmax_line_length = 90\n")
	invoke(t, root, "new", "feature", "profile")
	invoke(t, root, "new", "screen", "profile", "CustomerPaymentItems")
	invoke(t, root, "new", "api", "profile", "CustomerPaymentDetailHistory")
	invoke(t, root, "new", "usecase", "profile", "CustomerPayment", "--params", "--result")
	const base = "features/profile/"
	const pkg = "/kotlin/com/example/notes/features/profile/"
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
			t.Errorf("expected %s in %s", tc.want, got)
		}
	}
}

func TestShortExpressions(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "feature", "profile")
	const data = "features/profile/data/src/commonMain/kotlin/com/example/notes/features/profile/data/api/"
	const ui = "features/profile/ui/src/commonTest/kotlin/com/example/notes/features/profile/ui/"
	for _, tc := range []struct {
		kind, name, path, want string
	}{
		{"api", "Profile", data + "ProfileDto.kt",
			"internal fun ProfileDto.toProfile() = Profile(text = text)"},
		{"api", "CustomerPaymentDetailHistory", data + "CustomerPaymentDetailHistoryDto.kt",
			"internal fun CustomerPaymentDetailHistoryDto.toCustomerPaymentDetailHistory() =\n" +
				"    CustomerPaymentDetailHistory(text = text)"},
		{"screen", "Other", ui + "other/OtherViewModelTest.kt",
			"internal fun otherViewModel() = OtherViewModel(savedStateHandle = SavedStateHandle()).also {"},
		// With the suffix .also { the first line is exactly 120 characters long.
		{"screen", "CustomerPaymentInfo", ui + "customerpaymentinfo/CustomerPaymentInfoViewModelTest.kt",
			"internal fun customerPaymentInfoViewModel() = CustomerPaymentInfoViewModel(savedStateHandle = SavedStateHandle()).also {"},
		{"screen", "CustomerPaymentItems", ui + "customerpaymentitems/CustomerPaymentItemsViewModelTest.kt",
			"internal fun customerPaymentItemsViewModel() = CustomerPaymentItemsViewModel(\n" +
				"    savedStateHandle = SavedStateHandle(),\n).also {"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			invoke(t, root, "new", tc.kind, "profile", tc.name)
			if got := string(read(t, root, tc.path)); !strings.Contains(got, "\n"+tc.want+"\n") {
				t.Errorf("expected %s in %s", tc.want, got)
			}
		})
	}
}

func TestNewLongComponentNames(t *testing.T) {
	// The short package name lets us check even the aliased imports from E11.
	t.Run("all lines", func(t *testing.T) {
		checkComponentLines(t, "a.b", "customer-payment-overview", "CustomerPaymentOverviewUI", true)
	})
	t.Run("typical package", func(t *testing.T) {
		checkComponentLines(t, "com.example.notes", "customer-payment-detail-history", "CustomerPaymentDetailHistory", false)
	})
}

func checkComponentLines(t *testing.T, pkg, feature, name string, checkImports bool) {
	t.Helper()
	root := tempProject(t)
	invoke(t, root, "init", "Notes", "--package", pkg, "--dir", ".")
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
			// ktlint excludes imports because they cannot wrap.
			if !checkImports && strings.HasPrefix(line, "import ") {
				continue
			}
			if width := utf8.RuneCountInString(line); width > 120 {
				t.Errorf("%s:%d (%d characters): %s", path, i+1, width, line)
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
		{"feature", []string{"feature", "my-profile"}},
		{"screen", []string{"screen", "my-profile", "Detail", "--description", "Line 1\nLine \"2\" and $value"}},
		{"shell", []string{"shell", "Profile"}},
		{"graph", []string{"graph", "Account", "--shell", "SessionShell", "--host", "MainHost"}},
		{"screen-shell", []string{"screen", "my-profile", "Account", "--graph", "Account", "--shell", "ProfileShell"}},
		{"screen-feature-graph", []string{"screen", "notes", "History"}},
		{"usecase", []string{"usecase", "my-profile", "Save", "--params", "--result"}},
		{"usecase-simple", []string{"usecase", "notes", "Read"}},
		{"usecase-params", []string{"usecase", "notes", "Edit", "--params"}},
		{"usecase-result", []string{"usecase", "notes", "Load", "--result"}},
		{"repository", []string{"repository", "my-profile", "Profile"}},
		{"datasource-local", []string{"datasource", "my-profile", "Cache", "--local"}},
		{"datasource-remote", []string{"datasource", "my-profile", "Profile", "--remote"}},
		{"api", []string{"api", "my-profile", "Profile"}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			result := invoke(t, root, append([]string{"new"}, tc.args...)...)
			golden(t, tc.name, root, result)
		})
	}
	t.Run("test", func(t *testing.T) {
		file := "features/my-profile/ui/src/commonTest/kotlin/com/example/notes/features/my_profile/ui/detail/DetailViewModelTest.kt"
		original := read(t, root, file)
		if err := os.Remove(filepath.Join(root, file)); err != nil {
			t.Fatal(err)
		}
		nested := filepath.Join(root, "apps", "main")
		result := invoke(t, nested, "new", "test", "my-profile", "DetailViewModel")
		golden(t, "test", root, result)
		if !bytes.Equal(read(t, root, file), original) {
			t.Fatal("new test did not reproduce the test")
		}
	})
	t.Run("custom test", func(t *testing.T) {
		file := "features/my-profile/domain/src/commonMain/kotlin/CustomCase.kt"
		put(t, root, file, "package other.pkg\n\n@com.keltam.kore.UseCase\nclass CustomCaseUC(private val input: String)\n")
		result := invoke(t, root, "new", "test", "my-profile", "CustomCaseUC")
		golden(t, "test-custom", root, result)
	})
}

func TestScreenDefaultDeepLinkGolden(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "feature", "my-profile")

	result := invoke(t, root, "new", "screen", "my-profile", "NoteDetail", "--route-args", "id,note-title")
	golden(t, "screen-default-deep-link", root, result)
	failCommand(t, root, "duplicate route argument: id", "new", "screen", "my-profile", "Other",
		"--route-args", "id,note-title,id")
}

func TestScreenDeepLinkGolden(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)

	result := invoke(t, root, "new", "screen", "notes", "Detail", "--deep-link", "notes/detail/{id}/{note-title}/{class}")
	golden(t, "screen-deep-link", root, result)
	failCommand(t, root, "invalid --deep-link pattern", "new", "screen", "notes", "Other", "--deep-link", "/notes")
	failCommand(t, root, "invalid --deep-link pattern", "new", "screen", "notes", "Other", "--deep-link", "notes/{id}/{id}")
	failCommand(t, root, "missing value for --deep-link", "new", "screen", "notes", "Other", "--deep-link=")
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
	result := invoke(t, root, "init", "Notes", "--package=com.example.notes", "--dry-run", "--web")
	if len(result.Created) == 0 || len(result.Next) == 0 || len(pathsIn(t, root)) != 0 {
		t.Fatalf("unexpected plan: %v", result)
	}
	invoke(t, root, "init", "Notes", "--package=com.example.notes", "--web")
	dir := filepath.Join(root, "Notes")
	if got := pathsIn(t, dir); !slices.Equal(result.Created, got) {
		t.Fatalf("plan differs from execution: %v", got)
	}
	before := snapshot(t, dir, pathsIn(t, dir))
	feature := invoke(t, dir, "new", "feature", "my-profile", "--dry-run")
	if !slices.Contains(feature.Modified, settings) || len(feature.Created) == 0 {
		t.Fatalf("incomplete plan: %v", feature)
	}
	if got := snapshot(t, dir, pathsIn(t, dir)); got != before {
		t.Fatal("new --dry-run modified the project")
	}
	if got := invoke(t, root, "version").Version; got != version {
		t.Fatalf("unexpected version: %s", got)
	}
}

func TestNewFeatureRejectsExistingDirectoryOrRegistration(t *testing.T) {
	const dir = "features/profile"
	for _, tc := range []struct {
		name, file, registration string
	}{
		{"empty directory", "", ""},
		{"settings", settings, `include(":features:profile:domain")`},
		{"app dependency", app + "/build.gradle.kts", `implementation(project(":features:profile:ui"))`},
		{"app import", source(app, "commonMain", "com.example.notes") + "/App.kt",
			"import com.example.notes.features.profile.ui.profileDestinations"},
		{"app destination", source(app, "commonMain", "com.example.notes") + "/App.kt",
			"profileDestinations (nav)"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			want := "already exists in " + dir
			if tc.file == "" {
				if err := os.Mkdir(filepath.Join(root, dir), 0755); err != nil {
					t.Fatal(err)
				}
			} else {
				put(t, root, tc.file, string(read(t, root, tc.file))+"\n"+tc.registration+"\n")
				want = "is already registered in " + tc.file
			}
			before := snapshot(t, root, pathsIn(t, root))
			failCommand(t, root, want, "new", "feature", "profile")
			failCommand(t, root, want, "new", "feature", "profile", "--force")
			if got := snapshot(t, root, pathsIn(t, root)); got != before {
				t.Fatal("wrote files despite existing feature")
			}
			if tc.file != "" {
				if _, err := os.Lstat(filepath.Join(root, dir)); !os.IsNotExist(err) {
					t.Fatalf("expected %s to remain absent: %v", dir, err)
				}
			}
		})
	}
}

func TestRollbackPreservesExternalEdits(t *testing.T) {
	root := tempProject(t)
	p := makePlan(root)
	written := []string{"edited.kt", "new.kt", "intact.kt", "new-intact.kt"}
	for _, path := range written {
		p.add(path, []byte("generated"), 0644)
	}
	for _, path := range []string{"edited.kt", "intact.kt"} {
		put(t, root, path, "original")
	}
	var r report
	if err := p.prepare(true, &r); err != nil {
		t.Fatal(err)
	}
	if err := p.write(&r); err != nil {
		t.Fatal(err)
	}
	for _, path := range []string{"edited.kt", "new.kt"} {
		put(t, root, path, "external edit")
	}
	err := p.rollback(written, nil, &r)
	if err == nil || !strings.Contains(err.Error(), "edited.kt") || !strings.Contains(err.Error(), "new.kt") {
		t.Fatalf("rollback error: %v", err)
	}
	if !slices.Equal(r.RollbackSkipped, []string{"new.kt", "edited.kt"}) {
		t.Fatalf("skipped paths: %v", r.RollbackSkipped)
	}
	for _, path := range []string{"edited.kt", "new.kt"} {
		if got := string(read(t, root, path)); got != "external edit" {
			t.Errorf("%s lost the external edit: %q", path, got)
		}
	}
	if got := string(read(t, root, "intact.kt")); got != "original" {
		t.Errorf("original content was not restored: %q", got)
	}
	if _, err := os.Lstat(filepath.Join(root, "new-intact.kt")); !os.IsNotExist(err) {
		t.Errorf("unchanged new file was not deleted: %v", err)
	}
}

func TestPlanRestoresRemovedFileOnFailure(t *testing.T) {
	root := tempProject(t)
	put(t, root, "previous.md", "original")
	p := makePlan(root)
	p.changes["previous.md"] = &change{remove: true}
	p.add("new.md", []byte("generated"), 0644)
	var r report
	if err := p.prepare(true, &r); err != nil {
		t.Fatal(err)
	}
	put(t, root, "new.md", "unrelated file")
	if err := p.write(&r); !errors.Is(err, os.ErrExist) {
		t.Fatalf("expected a write conflict: %v", err)
	}
	if got := string(read(t, root, "previous.md")); got != "original" {
		t.Fatalf("removed file was not restored: %q", got)
	}
	if got := string(read(t, root, "new.md")); got != "unrelated file" {
		t.Fatalf("unrelated file changed: %q", got)
	}
}

func TestScreenCollision(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "feature", "profile")
	invoke(t, root, "new", "screen", "profile", "Detail")
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "already exist", "new", "screen", "profile", "Detail")
	if got := snapshot(t, root, pathsIn(t, root)); got != before {
		t.Fatal("wrote files despite existing screen")
	}
	invoke(t, root, "new", "screen", "profile", "Detail", "--force")
}

func TestNavigationPlansAndReferences(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root, "--no-shell")
	const routeDir = "navigation/routes/src/commonMain/kotlin/"
	put(t, root, routeDir+"other/pkg/SideHost.kt",
		"package other.pkg\nimport com.keltam.kore.navigation.KoreHostKey\nobject SideHost : KoreHostKey\n")
	for _, args := range [][]string{
		{"new", "shell", "Profile"},
		{"new", "graph", "Account", "--shell", "ProfileShell", "--host", "SideHost"},
		{"new", "screen", "notes", "Detail", "--graph", "Account", "--shell", "ProfileShell"},
	} {
		before := snapshot(t, root, pathsIn(t, root))
		planned := invoke(t, root, append(slices.Clone(args), "--dry-run")...)
		if got := snapshot(t, root, pathsIn(t, root)); got != before {
			t.Fatalf("%v modified the project during --dry-run", args)
		}
		written := invoke(t, root, args...)
		if len(written.Created) == 0 || !slices.Equal(planned.Created, written.Created) ||
			len(planned.Modified) != 0 || len(written.Modified) != 0 {
			t.Fatalf("%v: plan %v, execution %v", args, planned, written)
		}
	}
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "KoreGraph", "new", "screen", "notes", "Error", "--graph", "Missing")
	failCommand(t, root, "KoreShellKey", "new", "screen", "notes", "Error", "--shell", "Main")
	failCommand(t, root, "KoreShellKey", "new", "graph", "Error", "--shell", "Missing")
	failCommand(t, root, "KoreHostKey", "new", "graph", "Error", "--host", "Missing")
	if got := snapshot(t, root, pathsIn(t, root)); got != before {
		t.Fatal("wrote files despite invalid reference")
	}
}

func TestInvalidArguments(t *testing.T) {
	root := tempProject(t)
	for _, tc := range []struct {
		want string
		args []string
	}{
		{"missing --package", []string{"init", "Notes"}},
		{"missing value for --package", []string{"init", "Notes", "--package"}},
		{"invalid package", []string{"init", "Notes", "--package", "com.class.app"}},
		{"deepLinks.scheme", []string{"init", "Notes", "--package", "com.example.app", "--link-scheme", "https"}},
		{"deepLinks.domains", []string{"init", "Notes", "--package", "com.example.app", "--link-domains", "https://notes.example"}},
		{"duplicate domain", []string{"init", "Notes", "--package", "com.example.app", "--link-domains", "notes.example,notes.example"}},
		{"invalid version", []string{"init", "Notes", "--package", "com.example.app", "--kore-version", "a"}},
		{"invalid project name", []string{"init", "../Notes", "--package", "com.example.app"}},
		{"invalid feature name", []string{"new", "feature", "My_Feature"}},
		{"invalid feature name", []string{"new", "feature", "my--feature"}},
		{"invalid class name", []string{"new", "screen", "notes", "detail"}},
		{"invalid class name", []string{"new", "screen", "notes", "../Detail"}},
		{"exactly one", []string{"new", "datasource", "notes", "Detail"}},
		{"exactly one", []string{"new", "datasource", "notes", "Detail", "--remote", "--local"}},
		{"is not valid", []string{"new", "feature", "notes", "--params"}},
		{"kore.json not found", []string{"new", "feature", "notes"}},
	} {
		failCommand(t, root, tc.want, tc.args...)
	}
	if len(pathsIn(t, root)) != 0 {
		t.Fatal("wrote files with invalid arguments")
	}
}

func TestAPIReusesNetworkingAndFixture(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "api", "notes", "Catalog")
	next := invoke(t, root, "new", "api", "notes", "Users")
	if len(next.Modified) != 0 || len(next.Created) != 4 {
		t.Fatalf("second API reconfigured the module: %v", next)
	}
	invoke(t, root, "new", "feature", "profile")
	next = invoke(t, root, "new", "repository", "notes", "Users")
	if len(next.Modified) != 0 || len(next.Created) != 5 {
		t.Fatalf("second repository reconfigured fixture: %v", next)
	}
}

func TestEmptyTestRecipe(t *testing.T) {
	for _, suffix := range []string{"   \n", " \r\n"} {
		root := tempProject(t)
		initForTest(t, root)
		put(t, root, "features/notes/domain/src/commonMain/kotlin/Case.kt",
			"package other.pkg\n// kore:test"+suffix+"@UseCase\nclass Case\n")
		result := invoke(t, root, "new", "test", "notes", "Case")
		if len(result.Created) != 1 || !bytes.Contains(read(t, root, result.Created[0]), []byte("@Ignore")) {
			t.Fatalf("expected a skipped test: %v", result)
		}
	}
}

func TestInsertRequiresAdjacentBlock(t *testing.T) {
	root := tempProject(t)
	const path = "build.gradle.kts"
	const original = "otherSection {\r\n    implementation(dep)\r\n}\r\ncommonTest.dependencies {\r\n    // kore:test-dependencies\r\n}\r\n"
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
		t.Fatalf("unexpected insertion: %q", got)
	}
}

func TestCreateWithoutHardLinks(t *testing.T) {
	for _, collision := range []bool{false, true} {
		root := tempProject(t)
		p := makePlan(root)
		p.link = func(_, target string) error {
			if collision && filepath.Base(target) == "second" {
				put(t, root, "second", "unrelated file")
			}
			return &os.LinkError{Op: "link", New: target, Err: syscall.ENOTSUP}
		}
		p.add("first", []byte("content"), 0755)
		p.add("second", []byte("content"), 0644)
		var r report
		if err := p.prepare(false, &r); err != nil {
			t.Fatal(err)
		}
		err := p.write(&r)
		if collision {
			if !errors.Is(err, os.ErrExist) {
				t.Fatalf("expected a collision: %v", err)
			}
			if got := string(read(t, root, "second")); got != "unrelated file" {
				t.Fatalf("overwrote an unrelated file: %q", got)
			}
			if got := pathsIn(t, root); !slices.Equal(got, []string{"second"}) {
				t.Fatalf("files left after rollback: %v", got)
			}
			continue
		}
		if err != nil {
			t.Fatal(err)
		}
		if got := string(read(t, root, "first")); got != "content" {
			t.Fatalf("unexpected content: %q", got)
		}
		if runtime.GOOS != "windows" {
			info, err := os.Stat(filepath.Join(root, "first"))
			if err != nil || info.Mode().Perm() != 0755 {
				t.Fatalf("unexpected permissions: %v, %v", info, err)
			}
		}
	}
}

func TestInitMCPHostVersion(t *testing.T) {
	for _, version := range []string{"0.0.0-local", "0.3.0", "0.3.1"} {
		t.Run(version, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root, "--kore-version", version)
			script := read(t, root, "apps/main/androidApp/build.gradle.kts")
			if !bytes.Contains(script, []byte("androidHost(")) {
				t.Fatal("missing androidHost registration")
			}
		})
	}
}

func TestGraphInferenceInBuildPackage(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "feature", "profile")
	put(t, root, routes+"/src/commonMain/kotlin/demo/build/Profile.kt", "package demo.build\nobject Profile : KoreGraph()\n")
	put(t, root, "features/profile/ui/src/commonMain/kotlin/demo/build/Home.kt", `package demo.build
@KoreScreen(Home::class, graph = Profile::class)
fun HomeScreen() {}`)
	result := invoke(t, root, "new", "screen", "profile", "Detail")
	checkScreenGraph(t, root, result, "demo.build.Profile")
}

func TestFeatureGraphInference(t *testing.T) {
	const main = "com.keltam.kore.navigation.Main"
	const session = "com.example.notes.navigation.routes.Session"
	for _, tc := range []struct {
		name, annotations, graph string
	}{
		{"named", `@KoreScreen(deepLink = "a comma, and a closing parenthesis )", graph = Session::class, route = First::class)
fun First() {}
@KoreScreen(route = Second::class, graph = SessionAlias::class)
fun Second() {}
@KoreScreen(route = Third::class, graph = com.example.notes.navigation.routes.Session::class)
fun Third() {}`, session},
		{"positional", `@KoreScreen(First::class, Session::class)
fun First() {}
@com.keltam.kore.KoreScreen(Second::class, graph = SessionAlias::class)
fun Second() {}`, session},
		{"default", `@KoreScreen(First::class)
fun First() {}
@KoreScreen(route = Second::class, deepLink = "second")
fun Second() {}
@KoreScreen(Third::class, com.keltam.kore.navigation.Main::class)
fun Third() {}`, main},
		{"mix with implicit Main", `@KoreScreen(First::class, Session::class)
fun First() {}
@KoreScreen(Second::class)
fun Second() {}`, main},
		{"same name in two packages", `@KoreScreen(First::class, Session::class)
fun First() {}
@KoreScreen(Second::class, OtherSession::class)
fun Second() {}`, main},
		{"annotation in comment", `// @KoreScreen(First::class, OtherSession::class)
@KoreScreen(Second::class, Session::class)
fun Second() {}`, session},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			invoke(t, root, "new", "feature", "profile")
			put(t, root, routes+"/src/commonMain/kotlin/other/Session.kt", "package other\nobject Session : KoreGraph()\n")
			put(t, root, "features/profile/ui/src/commonMain/kotlin/ExistingScreens.kt", `package example

import com.example.notes.navigation.routes.Session
import com.example.notes.navigation.routes.Session as SessionAlias
import other.Session as OtherSession

`+tc.annotations+"\n")
			result := invoke(t, root, "new", "screen", "profile", "Detail")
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
				t.Fatalf("%s should use graph %s", file, graph)
			}
			return
		}
	}
	t.Fatal("missing generated screen")
}

func TestScreenImportCollisions(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	invoke(t, root, "new", "graph", "DetailTags")
	put(t, root, routes+"/src/commonMain/kotlin/Keys.kt", `package example.nav

object Button : KoreGraph()
object UiIntent : KoreGraph()
object Graphs {
    object Account : KoreGraph()
}
object Panels {
    object Account : KoreShellKey
}
`)
	for _, tc := range []struct {
		name, graph, shell string
		expected           []string
	}{
		{"Detail", "DetailTags", "", []string{
			"import com.example.notes.navigation.routes.DetailTags as DetailTagsGraph\n",
			"graph = DetailTagsGraph::class,",
			"object DetailTags {",
		}},
		{"Contract", "UiIntent", "", []string{
			"import example.nav.UiIntent as UiIntentGraph\n",
			"ContractUiIntent as UiIntent\n",
			"graph = UiIntentGraph::class,",
			"execUiIntent(intent = UiIntent.Increment)",
		}},
		{"Compose", "Button", "", []string{
			"import androidx.compose.material3.Button\n",
			"import example.nav.Button as ButtonGraph\n",
			"graph = ButtonGraph::class,",
		}},
		{"Nested", "Graphs.Account", "Panels.Account", []string{
			"import example.nav.Graphs.Account\n",
			"import example.nav.Panels.Account as AccountShell\n",
			"graph = Account::class,",
			"@InShell(key = AccountShell::class)",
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
					t.Errorf("missing %q in generated screen", want)
				}
			}
		})
	}
}

func TestNestedNavigationObjects(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	put(t, root, routes+"/src/commonMain/kotlin/Keys.kt", `package example.nav

object Container {
    object Graphs {
        data object Account : KoreGraph(
            shell = Container.PanelShell,
        )
    }
    data object PanelShell : KoreShellKey
}
object Other : KoreGraph()
`)
	result := invoke(t, root, "new", "screen", "notes", "Detail",
		"--graph", "Container.Graphs.Account", "--shell", "example.nav.Container.PanelShell")
	checkScreenGraph(t, root, result, "example.nav.Container.Graphs.Account")
	generated := snapshot(t, root, result.Created)
	if !strings.Contains(generated, "import example.nav.Container.PanelShell\n") ||
		!strings.Contains(generated, "@InShell(key = PanelShell::class)") {
		t.Fatal("screen must import the nested shell")
	}
	invoke(t, root, "new", "feature", "profile")
	put(t, root, "features/profile/ui/src/commonMain/kotlin/Existing.kt", `package example

import example.nav.Container.Graphs

@KoreScreen(FirstRoute::class, Graphs.Account::class)
fun First() {}
`)
	checkScreenGraph(t, root, invoke(t, root, "new", "screen", "profile", "Other"), "example.nav.Container.Graphs.Account")
	checkScreenGraph(t, root, invoke(t, root, "new", "screen", "notes", "Other", "--graph", "Other"), "example.nav.Other")
	failCommand(t, root, "use the fully qualified name", "new", "screen", "notes", "Error", "--graph", "Account")
}

func TestNavigationNameCollisions(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	put(t, root, routes+"/src/commonMain/kotlin/Keys.kt", `package other.pkg
object Account
data object PanelShell
`)
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "already exists", "new", "graph", "Account", "--force")
	failCommand(t, root, "already exists", "new", "shell", "Panel", "--force")
	for _, name := range []string{"KoreGraph", "KoreShellKey", "KoreHostKey", "KoreGuardKey",
		"KoreTransitionKey", "Main", "MainHost", "Fade", "SlideHorizontal", "SlideVertical", "None"} {
		for _, kind := range []string{"graph", "shell"} {
			failCommand(t, root, "Kore reserves the name", "new", kind, name)
		}
	}
	if snapshot(t, root, pathsIn(t, root)) != before {
		t.Fatal("wrote files despite a collision")
	}
}

func TestNewFeatureWithoutSettingsMarker(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	body := strings.ReplaceAll(string(read(t, root, settings)), "// kore:features", "")
	put(t, root, settings, body)
	before := snapshot(t, root, pathsIn(t, root))
	failCommand(t, root, "// kore:features", "new", "feature", "profile")
	if snapshot(t, root, pathsIn(t, root)) != before {
		t.Fatal("wrote files without the marker in settings.gradle.kts")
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
			t.Fatalf("%s: expected a single test: %v", name, files)
		}
		file := files[0]
		original := read(t, root, file)
		put(t, root, file, "// replace\n")
		invoke(t, root, "new", "test", "notes", name, "--force")
		if !bytes.Equal(original, read(t, root, file)) || !bytes.Contains(original, []byte("verifySuspend {")) {
			t.Errorf("new test did not reproduce the Mokkery test for %s", name)
		}
	}
	for _, file := range pathsIn(t, root) {
		if strings.Contains(file, "/fixture/") && strings.HasSuffix(file, ".kt") {
			source := string(read(t, root, file))
			if strings.Contains(source, "Repository") || !strings.Contains(source, "fun build") {
				t.Errorf("fixture should contain only data builders: %s", file)
			}
		}
	}
}

// These sources come from the init, usecase and api goldens before v3.
func TestRegeneratePreV3Tests(t *testing.T) {
	for _, tc := range []struct {
		feature, layer, name string
		want                 []string
	}{
		{"notes", "domain", "LeerUC", []string{`expected = "Listo"`}},
		{"notes", "domain", "EditarUC", []string{`buildEditarParams(text: String = " Listo ")`, `expected = "Listo"`}},
		{"notes", "domain", "CargarUC", []string{`expected = buildCargarResult()`, `buildCargarResult(text: String = "Listo")`}},
		{"mi-perfil", "domain", "GuardarUC", []string{`buildGuardarParams(text: String = " Listo ")`, `buildGuardarResult(text: String = "Listo")`}},
		{"notes", "domain", "AddNoteUC", []string{
			`repository.add(text = "Comprar pan")`, `buildAddNoteParams(text = " Comprar pan ")`,
			`buildAddNoteParams(text: String = "Comprar pan")`, `buildAddNoteResult(text: String? = "Comprar pan")`,
		}},
		{"notes", "data", "NotesRepositoryImpl", []string{"val items = buildNotesItems()", "expected = items"}},
		{"notes", "ui", "NotesViewModel", []string{"val notes = buildNotesItems()", "expected = notes"}},
		{"mi-perfil", "data", "PerfilRemoteDS", []string{`[{"text":"Comprar pan"}]`, `Perfil(text = "Comprar pan")`}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			root := tempProject(t)
			body := string(read(t, "testdata/pre-v3", tc.name+".kt"))
			pkg := string(kotlinPackage.FindSubmatch([]byte(body))[1])
			base, _, _ := strings.Cut(pkg, ".features.")
			invoke(t, root, "init", "Notes", "--package", base, "--dir", ".")
			if tc.feature != "notes" {
				invoke(t, root, "new", "feature", tc.feature)
			}
			dir := "features/" + tc.feature + "/" + tc.layer
			put(t, root, source(dir, "commonMain", pkg)+"/"+tc.name+".kt", body)
			testName := tc.name + "Test.kt"
			if tc.name == "PerfilRemoteDS" {
				testName = tc.name + "IntegrationTest.kt"
			}
			test := source(dir, "commonTest", pkg) + "/" + testName
			put(t, root, test, "// replace\n")
			invoke(t, root, "new", "test", tc.feature, tc.name, "--force")
			got := string(read(t, root, test))
			for _, want := range tc.want {
				if !strings.Contains(got, want) {
					t.Errorf("missing %q in regenerated test:\n%s", want, got)
				}
			}
			if strings.Contains(got, "Ready") || strings.Contains(got, "Buy bread") {
				t.Errorf("unexpected English sample in regenerated test:\n%s", got)
			}
		})
	}
}

// testdata/legacy preserves the pre-Mokkery sources and tests from init.golden and usecase.golden.
func TestRegenerateLegacyTests(t *testing.T) {
	root := tempProject(t)
	invoke(t, root, "init", "Notes", "--package", "com.mi_empresa.app", "--dir", ".")
	invoke(t, root, "new", "feature", "mi-perfil")
	// Keep historical inputs and compare the entire test after translating only its name.
	translated := strings.NewReplacer(
		"Dado un borrador cuando se agrega entonces aparece la nota", "Given a draft when added then the note appears",
		"Dado un texto con espacios cuando se prepara entonces se devuelve limpio", "Given padded text when prepared then the result is trimmed",
		"Dado un caso de uso cuando se ejecuta entonces devuelve el texto", "Given a use case when invoked then it returns the text",
		"Dado un repositorio vacio cuando se agrega un texto entonces aparece en la lista", "Given an empty repository when adding text then it appears in the list",
	)
	for _, tc := range []struct{ feature, layer, name string }{
		{"notes", "data", "NotesRepositoryImpl"},
		{"notes", "domain", "AddNoteUC"},
		{"notes", "ui", "NotesViewModel"},
		{"mi-perfil", "domain", "GuardarUC"},
		{"notes", "domain", "LeerUC"},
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
			put(t, root, test, "// replace\n")
			invoke(t, root, "new", "test", tc.feature, tc.name, "--force")
			if got := string(read(t, root, test)); got != translated.Replace(legacy(tc.name+"Test")) {
				t.Errorf("regenerated test does not match the translated legacy template:\n%s", got)
			}
		})
	}
}

func TestRegenerateUseCaseWithBuilders(t *testing.T) {
	for _, flags := range [][]string{{}, {"--params"}, {"--result"}, {"--params", "--result"}} {
		t.Run(strings.Join(flags, "_"), func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			invoke(t, root, "new", "feature", "profile")
			invoke(t, root, append([]string{"new", "usecase", "profile", "Save"}, flags...)...)
			const file = "features/profile/domain/src/commonTest/kotlin/com/example/notes/features/profile/domain/usecase/SaveUCTest.kt"
			original := read(t, root, file)
			put(t, root, file, "// replace\n")
			invoke(t, root, "new", "test", "profile", "SaveUC", "--force")
			if !bytes.Contains(original, []byte("Ready")) || !bytes.Equal(original, read(t, root, file)) {
				t.Fatal("new test did not reproduce the English SaveUC test")
			}
		})
	}
}

func TestForceUseCaseChangesBuildersWithFlags(t *testing.T) {
	root := tempProject(t)
	initForTest(t, root)
	const fixture = "features/notes/fixture/build.gradle.kts"
	put(t, root, fixture, "// Manual configuration\n")
	const domain = "features/notes/domain/"
	if bytes.Contains(read(t, root, domain+"build.gradle.kts"), []byte(":notes:fixture")) {
		t.Fatal("domain depends on fixture")
	}
	const pkg = "/kotlin/com/example/notes/features/notes/domain/usecase/"
	main := domain + "src/commonMain" + pkg + "SaveUC.kt"
	test := domain + "src/commonTest" + pkg + "SaveUCTest.kt"
	for i, flags := range [][]string{{"--params", "--result"}, {}, {"--params", "--result"}, {"--params"}, {"--result"}} {
		args := []string{"new", "usecase", "notes", "Save"}
		if i > 0 {
			args = append(args, "--force")
		}
		report := invoke(t, root, append(args, flags...)...)
		if files := append(report.Created, report.Modified...); !slices.Equal(files, []string{main, test}) {
			t.Fatalf("%v: unexpected files %v", flags, files)
		}
		source, tests := string(read(t, root, main)), string(read(t, root, test))
		for _, kind := range []string{"Params", "Result"} {
			want := slices.Contains(flags, "--"+strings.ToLower(kind))
			builder := "buildSave" + kind
			if strings.Contains(source, "data class "+kind) != want ||
				strings.Contains(tests, "private fun "+builder+"(") != want ||
				strings.Contains(tests, builder+"()") != want ||
				strings.Contains(tests, "SaveUC."+kind) != want {
				t.Fatalf("%v: use case and test disagree for %s", flags, kind)
			}
		}
	}
}

func TestRepositoryStoreNamesInEitherOrder(t *testing.T) {
	for _, names := range [][]string{{"Profile", "MemoryProfile"}, {"MemoryProfile", "Profile"}} {
		t.Run(names[0], func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			invoke(t, root, "new", "feature", "profile")
			for _, name := range names {
				invoke(t, root, "new", "repository", "profile", name)
			}
			const dir = "features/profile/data/src/commonMain/kotlin/com/example/notes/features/profile/data/repository/"
			for _, name := range names {
				source := string(read(t, root, dir+name+"RepositoryImpl.kt"))
				store := name + "Store"
				for _, want := range []string{
					"interface " + store + " {",
					"@Single(binds = [" + store + "::class])",
					"class " + store + "Impl : " + store + " {",
				} {
					if !strings.Contains(source, want) {
						t.Errorf("missing %q in %sRepositoryImpl", want, name)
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
		t.Fatal("missing desktop test block")
	}
	put(t, root, build, original[:start]+original[end:])
	for _, name := range []string{"Detail", "History"} {
		invoke(t, root, "new", "screen", "notes", name)
		if string(read(t, root, build)) != original {
			t.Fatal("new screen must restore desktop dependencies exactly once")
		}
	}
}

func TestScreenCompletesDesktopDependencies(t *testing.T) {
	const build = "features/notes/ui/build.gradle.kts"
	const header = `        getByName("desktopTest").dependencies {`
	for _, test := range []struct{ name, block string }{
		{"another source set", ""},
		{"partial block", header + "\n            implementation(libs.compose.ui.test)\n        }\n"},
		{"single-line block", header + " implementation(libs.kotlin.test.junit) }\n"},
	} {
		t.Run(test.name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			original := string(read(t, root, build))
			start := strings.Index(original, header)
			end := strings.Index(original, "        commonTest.dependencies {")
			other := strings.Replace(original[end:], "commonTest.dependencies {", "commonTest.dependencies {\n            implementation(libs.compose.ui.test)", 1)
			put(t, root, build, original[:start]+test.block+other)
			for _, name := range []string{"Detail", "History"} {
				invoke(t, root, "new", "screen", "notes", name)
				result := string(read(t, root, build))
				if !strings.HasSuffix(result, other) || strings.Count(result, header) != 1 {
					t.Fatal("changed another source set or duplicated desktopTest")
				}
				desktop := strings.TrimSuffix(result, other)[start:]
				for _, dep := range []string{"compose.desktop.currentOs", "libs.compose.ui.test", "libs.kotlin.test.junit"} {
					if strings.Count(desktop, "implementation("+dep+")") != 1 {
						t.Fatalf("expected a single %s dependency in %s", dep, desktop)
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
			invoke(t, root, "new", "api", "notes", "Catalog")
		}
		invoke(t, root, "new", "repository", "notes", "CatalogApi")
		if !first {
			invoke(t, root, "new", "api", "notes", "Catalog")
		}
	}
}

func TestAPIIntegrationImportCollisions(t *testing.T) {
	for _, name := range []string{"NetworkError", "HttpMethod", "HttpStatusCode"} {
		t.Run(name, func(t *testing.T) {
			root := tempProject(t)
			initForTest(t, root)
			invoke(t, root, "new", "api", "notes", name)
			file := "features/notes/data/src/commonTest/kotlin/com/example/notes/features/notes/data/api/" + name + "RemoteDSIntegrationTest.kt"
			body := string(read(t, root, file))
			for _, want := range []string{
				"import com.example.notes.features.notes.domain.model." + name + " as DomainModel\n",
				"import com.keltam.kore.networking.NetworkError\n",
				"import io.ktor.http.HttpMethod\n",
				"import io.ktor.http.HttpStatusCode\n",
				`val item = DomainModel(text = "Buy bread")`,
			} {
				if !strings.Contains(body, want) {
					t.Errorf("missing %q in %s", want, file)
				}
			}
		})
	}
}

func TestScreenDesktopTestAnchor(t *testing.T) {
	const build = "features/notes/ui/build.gradle.kts"
	const comment = "        /* comparison\n        commonTest.dependencies {\n        }\n        */\n"
	for _, tc := range []struct {
		name, block string
		warn        bool
	}{
		{"direct", "commonTest.dependencies { }", false},
		{"nested", "commonTest { dependencies { } }", false},
		{"delegated", "val commonTest by getting { dependencies { } }", false},
		{"by name", `getByName("commonTest").dependencies { }`, false},
		{"comment only", "", true},
		{"ambiguous", "commonTest.dependencies { }\n        commonTest { }", true},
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
			for _, name := range []string{"Detail", "History"} {
				result := invoke(t, root, "new", "screen", "notes", name)
				got := string(read(t, root, build))
				if tc.warn {
					if got != before || len(result.Warnings) != 1 || !strings.Contains(snapshot(t, root, result.Created), "class "+name+"ScreenTest") {
						t.Fatalf("expected screen generation with a warning and no build edits: %v", result)
					}
					for _, want := range []string{build, "desktopTest", "compose.desktop.currentOs", "libs.compose.ui.test", "libs.kotlin.test.junit"} {
						if !strings.Contains(result.Warnings[0], want) {
							t.Errorf("missing %s in warning", want)
						}
					}
				} else if got != prefix+original[start:end]+suffix || len(result.Warnings) != 0 {
					t.Fatalf("unexpected insertion with %q: %s", tc.block, got)
				}
			}
		})
	}
}
