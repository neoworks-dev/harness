//go:build unix

package main

import (
	"context"
	"errors"
	"os"
	osexec "os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"sync/atomic"
	"syscall"
	"testing"
	"time"
)

// testSupervisor runs the real daemon (echo agent) from bundles of this repo's source in a temp root.
// broken makes the next builds fail, as a syntax error would.
func testSupervisor(t *testing.T) (s *supervisor, log *syncBuffer, broken *atomic.Bool) {
	t.Helper()
	bun, err := osexec.LookPath("bun")
	if err != nil {
		t.Skip("bun is not installed; cannot build the daemon")
	}
	repo := repoRoot(t)
	dir, err := os.MkdirTemp("", "neo-serve")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { os.RemoveAll(dir) })
	data := filepath.Join(dir, "data")
	log, broken = &syncBuffer{}, &atomic.Bool{}
	s = &supervisor{
		root:    filepath.Join(dir, "root"),
		dataDir: data,
		socket:  filepath.Join(dir, "bus.sock"),
		runtime: bun,
		env: append(os.Environ(), "NEO_DATA_DIR="+data, "XDG_CONFIG_HOME="+filepath.Join(dir, "config"),
			"NEO_AGENT=echo", "NEO_SERVICES=none", "NEO_GUESTS=none", "NEO_REMOTE=off", "NEO_PORT=0"),
		log:        log,
		ready:      20 * time.Second,
		healthy:    300 * time.Millisecond,
		maxBackoff: time.Second,
	}
	s.build = func(ctx context.Context, out string) error {
		if broken.Load() {
			return errors.New("error: Unexpected }")
		}
		cmd := osexec.CommandContext(ctx, bun, "build", filepath.Join(repo, daemonEntry), "--target=bun", "--outfile", out)
		if output, err := cmd.CombinedOutput(); err != nil {
			return errors.New(string(output))
		}
		return nil
	}
	return s, log, broken
}

// serve runs the supervisor until the test ends, then checks it stopped its daemon.
func serve(t *testing.T, s *supervisor) {
	t.Helper()
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan error, 1)
	go func() { done <- s.run(ctx) }()
	t.Cleanup(func() {
		cancel()
		select {
		case <-done:
		case <-time.After(30 * time.Second):
			t.Error("the supervisor didn't stop")
		}
		if _, err := probe(context.Background(), s.socket); err == nil {
			t.Error("a daemon still answers after the supervisor stopped")
		}
	})
}

// answering waits for a daemon other than not to answer and returns its pid.
func answering(t *testing.T, s *supervisor, not int) int {
	t.Helper()
	var pid int
	eventually(t, "a daemon to answer", func() bool {
		p, err := probe(context.Background(), s.socket)
		pid = p
		return err == nil && p != not
	})
	return pid
}

func TestServeFallsBackToTheLastGoodBuild(t *testing.T) {
	s, log, broken := testSupervisor(t)
	serve(t, s)
	first := answering(t, s, 0)
	eventually(t, "the build to become the last good one", func() bool {
		_, err := os.Stat(s.lastGood())
		return err == nil
	})

	// The source breaks and the daemon is restarted, as an agent working on it would.
	broken.Store(true)
	syscall.Kill(first, syscall.SIGTERM)
	second := answering(t, s, first)
	if !strings.Contains(log.String(), "running the last good build") {
		t.Errorf("the log doesn't say it fell back:\n%s", log.String())
	}

	// Fixed and restarted: the current code runs again.
	broken.Store(false)
	syscall.Kill(second, syscall.SIGTERM)
	answering(t, s, second)
	eventually(t, "a fresh start", func() bool {
		return strings.Count(log.String(), "serve: daemon started (pid") == 2
	})
}

func TestServeWithoutALastGoodBuildKeepsTrying(t *testing.T) {
	s, log, broken := testSupervisor(t)
	broken.Store(true)
	serve(t, s)
	eventually(t, "the failure in the log", func() bool {
		return strings.Contains(log.String(), "there is no last good build; trying again")
	})
	broken.Store(false)
	answering(t, s, 0)
}

func TestUpWaitsForTheSupervisor(t *testing.T) {
	u := newUpEnv(t)
	if err := os.MkdirAll(u.dataDir, 0o700); err != nil {
		t.Fatal(err)
	}
	// This test process stands in for neo serve; no daemon comes up for it.
	sleeper := osexec.Command("sleep", "30")
	if err := sleeper.Start(); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { sleeper.Process.Kill(); sleeper.Wait() })
	if err := os.WriteFile(pidFile(u.dataDir), []byte(strconv.Itoa(sleeper.Process.Pid)+"\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	if !supervised(u.dataDir) {
		t.Fatal("a live pid in serve.pid isn't taken as a supervisor")
	}
	// up must not start a daemon of its own: it would race the supervisor's for the socket.
	u.vars["NEO_DAEMON_CMD"] = writeScript(t, "touch "+filepath.Join(u.dataDir, "started")+"; sleep 30")
	ctx, cancel := context.WithTimeout(context.Background(), 300*time.Millisecond)
	defer cancel()
	if code := run(ctx, []string{"up"}, u.cli()); code == 0 {
		t.Error("up succeeded without a daemon")
	}
	if _, err := os.Stat(filepath.Join(u.dataDir, "started")); err == nil {
		t.Error("up started a daemon beside the supervisor")
	}
}
