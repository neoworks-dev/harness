//go:build !unix

package main

import (
	"context"
	"errors"
	"fmt"
)

func runServe(_ context.Context, _ []string, e cliEnv) int {
	fmt.Fprintln(e.Stderr, "neo: serve is not supported on this platform")
	return 1
}

func supervised(string) bool { return false }

func waitSupervised(context.Context, string) (int, error) {
	return 0, errors.New("not supported on this platform")
}
