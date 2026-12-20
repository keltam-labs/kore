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
			return nil, errors.New("private detail")
		}
		return nil, nil
	}
	watchADB(ctx, 41234, time.Millisecond, run, func(message string) {
		messages = append(messages, message)
	})
	if !reflect.DeepEqual(commands, want) {
		t.Fatalf("adb commands = %v, want %v", commands, want)
	}
	if len(messages) != len(want) || !strings.Contains(messages[1], "could not") ||
		strings.Contains(strings.Join(messages, "\n"), "private detail") {
		t.Fatalf("unexpected adb diagnostics: %v", messages)
	}
}

func TestADBReverseMissingExecutable(t *testing.T) {
	t.Setenv("PATH", t.TempDir())
	t.Setenv("ANDROID_HOME", "")
	t.Setenv("ANDROID_SDK_ROOT", "")
	var message string
	startADBReverse(t.Context(), t.TempDir(), 41234, func(line string) { message = line })
	if !strings.Contains(message, "adb is unavailable") {
		t.Fatalf("unexpected adb diagnostic: %q", message)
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
	if got := findADB(root, log); got != "" || len(logs) != 1 || !strings.Contains(logs[0], "path must be absolute") {
		t.Fatalf("relative sdk.dir: adb=%q, warnings=%v", got, logs)
	}
	put(t, root, "local.properties", "sdk.dir = "+filepath.ToSlash(sdk)+"\n")
	if got := findADB(root, log); got != adb || len(logs) != 1 {
		t.Fatalf("absolute sdk.dir: adb=%q, want %q, warnings=%v", got, adb, logs)
	}
}
