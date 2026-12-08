package kore

import (
	"bufio"
	"context"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"time"
)

func findADB(root string, log func(string)) string {
	if adb, err := exec.LookPath("adb"); err == nil {
		return adb
	}
	if adb := findSDKADB(os.Getenv("ANDROID_HOME"), os.Getenv("ANDROID_SDK_ROOT")); adb != "" {
		return adb
	}
	return findSDKADB(localSDKDir(root, log))
}

func localSDKDir(root string, log func(string)) string {
	file, err := os.Open(filepath.Join(root, "local.properties"))
	if err != nil {
		return ""
	}
	defer file.Close()

	scanner := bufio.NewScanner(file)
	for scanner.Scan() {
		key, value, ok := strings.Cut(scanner.Text(), "=")
		if ok && strings.TrimSpace(key) == "sdk.dir" {
			dir := strings.NewReplacer(`\\`, `\`, `\:`, ":", `\ `, " ").Replace(strings.TrimSpace(value))
			if dir != "" && !filepath.IsAbs(dir) {
				log("MCP: se ignora sdk.dir en local.properties porque la ruta debe ser absoluta.")
				return ""
			}
			return dir
		}
	}
	return ""
}

func findSDKADB(dirs ...string) string {
	name := "adb"
	if runtime.GOOS == "windows" {
		name += ".exe"
	}
	for _, dir := range dirs {
		if dir == "" {
			continue
		}
		candidate := filepath.Join(dir, "platform-tools", name)
		if path, err := filepath.Abs(candidate); err == nil {
			if adb, err := exec.LookPath(path); err == nil {
				return adb
			}
		}
	}
	return ""
}

type adbCommand func(context.Context, ...string) ([]byte, error)

func watchADB(ctx context.Context, port int, interval time.Duration, run adbCommand, log func(string)) {
	address := "tcp:" + strconv.Itoa(port)
	mapped := make(map[string]bool)
	ticker := time.NewTicker(interval)
	defer ticker.Stop()
	for ctx.Err() == nil {
		mapped = reverseADB(ctx, address, mapped, run, log)
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
		}
	}
}

func reverseADB(ctx context.Context, address string, mapped map[string]bool, run adbCommand, log func(string)) map[string]bool {
	output, err := run(ctx, "devices")
	if err != nil {
		if ctx.Err() == nil {
			log("MCP: no se pudo consultar adb devices.")
		}
		return mapped
	}
	current := make(map[string]bool)
	for _, line := range strings.Split(string(output), "\n") {
		fields := strings.Fields(line)
		if len(fields) < 2 || fields[1] != "device" || ctx.Err() != nil {
			continue
		}
		serial := fields[0]
		if mapped[serial] || current[serial] {
			current[serial] = true
			continue
		}
		if _, err := run(ctx, "-s", serial, "reverse", address, address); err != nil {
			if ctx.Err() == nil {
				log(fmt.Sprintf("MCP: no se pudo configurar adb reverse %s para %s.", address, serial))
			}
			continue
		}
		current[serial] = true
		log(fmt.Sprintf("MCP: adb reverse %s configurado para %s.", address, serial))
	}
	return current
}

func startADBReverse(ctx context.Context, root string, port int, log func(string)) {
	adb := findADB(root, log)
	if adb == "" {
		log("MCP: adb no está disponible para configurar la conexión Android.")
		return
	}
	watchADB(ctx, port, 5*time.Second, func(ctx context.Context, args ...string) ([]byte, error) {
		ctx, cancel := context.WithTimeout(ctx, 3*time.Second)
		defer cancel()
		return exec.CommandContext(ctx, adb, args...).Output()
	}, log)
}
