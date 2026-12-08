package kore

import (
	"context"
	"errors"
	"os"
	"path/filepath"
	"reflect"
	"runtime"
	"strings"
	"testing"
	"time"
)

func TestADBReverseWatchesReadyDevices(t *testing.T) {
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	scans := []string{
		"emulator-5554 device\r\nphone unauthorized\r\nother offline\r\n",
		"emulator-5554 device\nphone device\n",
		"phone device\n",
		"emulator-5554 device\nphone device\n",
	}
	want := [][]string{
		{"-s", "emulator-5554", "reverse", "tcp:41234", "tcp:41234"},
		{"-s", "phone", "reverse", "tcp:41234", "tcp:41234"},
		{"-s", "phone", "reverse", "tcp:41234", "tcp:41234"},
		{"-s", "emulator-5554", "reverse", "tcp:41234", "tcp:41234"},
	}
	var scan int
	var commands [][]string
	var messages []string
	run := func(_ context.Context, args ...string) ([]byte, error) {
		if args[0] == "devices" {
			if scan == len(scans) {
				cancel()
				return nil, context.Canceled
			}
			scan++
			return []byte("List of devices attached\n" + scans[scan-1]), nil
		}
		commands = append(commands, args)
		if args[1] == "phone" && scan == 2 {
			return nil, errors.New("detalle privado")
		}
		return nil, nil
	}
	watchADB(ctx, 41234, time.Millisecond, run, func(message string) {
		messages = append(messages, message)
	})
	if !reflect.DeepEqual(commands, want) {
		t.Fatalf("comandos adb = %v, se esperaba %v", commands, want)
	}
	if len(messages) != len(want) || !strings.Contains(messages[1], "no se pudo") ||
		strings.Contains(strings.Join(messages, "\n"), "detalle privado") {
		t.Fatalf("diagnósticos adb inesperados: %v", messages)
	}
}

func TestADBReverseMissingExecutable(t *testing.T) {
	t.Setenv("PATH", t.TempDir())
	t.Setenv("ANDROID_HOME", "")
	t.Setenv("ANDROID_SDK_ROOT", "")
	var message string
	startADBReverse(t.Context(), t.TempDir(), 41234, func(line string) { message = line })
	if !strings.Contains(message, "adb no está disponible") {
		t.Fatalf("diagnóstico adb inesperado: %q", message)
	}
}

func TestFindADBFromLocalSDKDir(t *testing.T) {
	t.Setenv("PATH", t.TempDir())
	t.Setenv("ANDROID_HOME", "")
	t.Setenv("ANDROID_SDK_ROOT", "")
	root := t.TempDir()
	sdk := filepath.Join(root, "android sdk")
	tools := filepath.Join(sdk, "platform-tools")
	if err := os.MkdirAll(tools, 0o700); err != nil {
		t.Fatal(err)
	}
	name := "adb"
	if runtime.GOOS == "windows" {
		name += ".exe"
	}
	adb := filepath.Join(tools, name)
	if err := os.WriteFile(adb, nil, 0o700); err != nil {
		t.Fatal(err)
	}
	put(t, root, "local.properties", `sdk.dir = android\ sdk`+"\n")
	var logs []string
	log := func(line string) { logs = append(logs, line) }
	if got := findADB(root, log); got != "" || len(logs) != 1 || !strings.Contains(logs[0], "ruta debe ser absoluta") {
		t.Fatalf("sdk.dir relativo: adb=%q, avisos=%v", got, logs)
	}
	put(t, root, "local.properties", "sdk.dir = "+filepath.ToSlash(sdk)+"\n")
	if got := findADB(root, log); got != adb || len(logs) != 1 {
		t.Fatalf("sdk.dir absoluto: adb=%q, se esperaba %q, avisos=%v", got, adb, logs)
	}
}
