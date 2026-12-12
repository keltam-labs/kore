package main

import (
	"fmt"
	"os"

	"github.com/keltam-labs/kore/cli"
)

func main() {
	cwd, err := os.Getwd()
	if err != nil {
		fmt.Fprintln(os.Stderr, "Error al obtener el directorio actual:", err)
		os.Exit(1)
	}
	os.Exit(kore.Run(os.Args[1:], cwd, os.Stdout, os.Stderr))
}
