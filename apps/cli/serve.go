//go:build unix

package main

// neo serve: the daemon under a supervisor that outlives it, for systemd (neo serve install).
// A daemon stopped for a restart is started again; one whose new code doesn't start is replaced
// by the last code that did, so the daemon is never left down, not even when the agent that
// restarted it was one of its own guests and stopped with it.
//
// Each start bundles the current source (bun build) into daemon/last-good/candidate.js and runs
// that. Once it answers and stays up for a while the bundle becomes daemon/last-good/main.js: the
// code that runs when a later build fails or its daemon doesn't come up. The bundle lives two
// levels under the repo, like daemon/src/main.ts, so what the daemon finds next to its own source
// (bin/neo-github, services/) it finds next to the bundle too.

import (
	"context"
	"fmt"
	"io"
	"os"
	osexec "os/exec"
	"os/signal"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
	"time"

	sdk "neoworks.dev/neo/sdk-go"
)

const (
	// serveReady bounds how long a started daemon has to answer.
	serveReady = 30 * time.Second
	// serveHealthy is how long it must stay up after answering for its code to become the last good.
	serveHealthy = 20 * time.Second
	// serveStop is how long a stopping daemon gets before it is killed.
	serveStop = 15 * time.Second
	// serveWait is how long neo up waits for the supervisor to bring a daemon up.
	serveWait = 90 * time.Second
)

var lastGoodDir = filepath.Join("daemon", "last-good")

// supervisor runs the daemon and starts it again whenever it stops.
type supervisor struct {
	root, dataDir, socket string
	runtime               string   // bun, under the daemon's own name
	env                   []string // the daemon's environment
	log                   io.Writer
	// build bundles the daemon's source into out. bun build, unless a test replaces it.
	build func(ctx context.Context, out string) error
	// ready, healthy and backoff are serveReady, serveHealthy and the longest wait between tries.
	ready, healthy, maxBackoff time.Duration
}

func (s *supervisor) logf(level, format string, a ...any) {
	fmt.Fprintf(s.log, "%s %s serve: %s\n", time.Now().UTC().Format("2006-01-02T15:04:05.000Z"), level, fmt.Sprintf(format, a...))
}

func (s *supervisor) lastGood() string  { return filepath.Join(s.root, lastGoodDir, "main.js") }
func (s *supervisor) candidate() string { return filepath.Join(s.root, lastGoodDir, "candidate.js") }

func (s *supervisor) bunBuild(ctx context.Context, out string) error {
	// --outdir and --entry-naming, not --outfile: with --sourcemap=linked, bun (1.3) writes an
	// --outfile next to the entry point instead of where it was asked to.
	cmd := osexec.CommandContext(ctx, s.runtime, "build", filepath.Join(s.root, daemonEntry), "--target=bun", "--sourcemap=linked",
		"--outdir", filepath.Dir(out), "--entry-naming", filepath.Base(out))
	cmd.Dir = s.root
	cmd.Env = s.env
	output, err := cmd.CombinedOutput()
	if err != nil {
		return fmt.Errorf("%w: %s", err, strings.TrimSpace(tailLines(output, logTailLines)))
	}
	return nil
}

// daemon is one started daemon: its process and the channel its exit arrives on.
type daemon struct {
	cmd    *osexec.Cmd
	exited chan error
}

func (s *supervisor) start(script string) (*daemon, error) {
	cmd := osexec.Command(s.runtime, "run", script)
	cmd.Dir = s.root
	cmd.Stdout, cmd.Stderr = s.log, s.log
	cmd.Env = append(s.env, "NEO_SOCKET="+s.socket)
	// Its own process group, so stopping it also stops what it started.
	cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
	if err := cmd.Start(); err != nil {
		return nil, err
	}
	d := &daemon{cmd: cmd, exited: make(chan error, 1)}
	go func() { d.exited <- cmd.Wait() }()
	return d, nil
}

// waitReady waits until the daemon answers. An error means it exited or never answered (and is killed).
func (s *supervisor) waitReady(ctx context.Context, d *daemon) error {
	deadline := time.NewTimer(s.ready)
	defer deadline.Stop()
	tick := time.NewTicker(pollEvery)
	defer tick.Stop()
	for {
		select {
		case err := <-d.exited:
			return fmt.Errorf("exited at startup (%v)", err)
		case <-deadline.C:
			killGroup(d.cmd.Process.Pid)
			<-d.exited
			return fmt.Errorf("did not answer within %s", s.ready)
		case <-ctx.Done():
			s.stop(d)
			return ctx.Err()
		case <-tick.C:
			if pid, err := probe(ctx, s.socket); err == nil && pid == d.cmd.Process.Pid {
				return nil
			}
		}
	}
}

// stop asks the daemon to shut down and kills its group if it takes too long.
func (s *supervisor) stop(d *daemon) {
	syscall.Kill(d.cmd.Process.Pid, syscall.SIGTERM)
	select {
	case <-d.exited:
	case <-time.After(serveStop):
		killGroup(d.cmd.Process.Pid)
		<-d.exited
	}
}

// startNewest builds the current source and starts it, else starts the last good build. It returns
// the running daemon and whether it is the new code.
func (s *supervisor) startNewest(ctx context.Context) (*daemon, bool, error) {
	var why error
	if err := os.MkdirAll(filepath.Dir(s.candidate()), 0o755); err != nil {
		why = err
	} else if err := s.build(ctx, s.candidate()); err != nil {
		why = fmt.Errorf("build failed: %w", err)
	} else if d, err := s.start(s.candidate()); err != nil {
		why = err
	} else if err := s.waitReady(ctx, d); err != nil {
		why = err
	} else {
		return d, true, nil
	}
	if ctx.Err() != nil {
		return nil, false, ctx.Err()
	}
	if _, err := os.Stat(s.lastGood()); err != nil {
		return nil, false, fmt.Errorf("the current code didn't start (%v), and there is no last good build", why)
	}
	s.logf("warn", "the current code didn't start (%v); running the last good build", why)
	d, err := s.start(s.lastGood())
	if err != nil {
		return nil, false, err
	}
	if err := s.waitReady(ctx, d); err != nil {
		return nil, false, fmt.Errorf("neither the current code (%v) nor the last good build (%v) started", why, err)
	}
	return d, false, nil
}

// waitForOthers waits while a daemon the supervisor didn't start answers on the socket.
func (s *supervisor) waitForOthers(ctx context.Context) error {
	logged := false
	for {
		pid, err := probe(ctx, s.socket)
		if err != nil {
			return nil
		}
		if !logged {
			s.logf("info", "a daemon is already running (pid %d); taking over when it stops", pid)
			logged = true
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(time.Second):
		}
	}
}

// run keeps a daemon running until ctx ends, then stops it.
func (s *supervisor) run(ctx context.Context) error {
	failures := 0
	for {
		if err := s.waitForOthers(ctx); err != nil {
			return nil
		}
		d, fresh, err := s.startNewest(ctx)
		if ctx.Err() != nil {
			return nil
		}
		if err != nil {
			failures++
			wait := min(s.maxBackoff, time.Second<<min(failures, 6))
			s.logf("error", "%v; trying again in %s", err, wait)
			select {
			case <-ctx.Done():
				return nil
			case <-time.After(wait):
			}
			continue
		}
		failures = 0
		pid := d.cmd.Process.Pid
		if fresh {
			s.logf("info", "daemon started (pid %d)", pid)
		} else {
			s.logf("info", "daemon started from the last good build (pid %d)", pid)
		}
		healthy := time.NewTimer(s.healthy)
		if !fresh {
			healthy.Stop()
		}
	running:
		for {
			select {
			case <-healthy.C:
				if err := os.Rename(s.candidate(), s.lastGood()); err != nil {
					s.logf("warn", "keeping the build as the last good one: %v", err)
				} else {
					os.Rename(s.candidate()+".map", s.lastGood()+".map")
				}
			case err := <-d.exited:
				healthy.Stop()
				s.logf("info", "daemon (pid %d) stopped (%v); starting it again", pid, err)
				break running
			case <-ctx.Done():
				healthy.Stop()
				s.logf("info", "stopping the daemon (pid %d)", pid)
				s.stop(d)
				return nil
			}
		}
	}
}

// pidFile is where the supervisor writes its pid, so neo up and neo down know about it.
func pidFile(dataDir string) string { return filepath.Join(dataDir, "serve.pid") }

// supervised says whether a supervisor is running for this data directory.
func supervised(dataDir string) bool {
	data, err := os.ReadFile(pidFile(dataDir))
	if err != nil {
		return false
	}
	pid, err := strconv.Atoi(strings.TrimSpace(string(data)))
	return err == nil && pid > 0 && pid != os.Getpid() && syscall.Kill(pid, 0) == nil
}

// waitSupervised waits for the supervisor's daemon to answer.
func waitSupervised(ctx context.Context, socket string) (int, error) {
	deadline := time.Now().Add(serveWait)
	for {
		if pid, err := probe(ctx, socket); err == nil {
			return pid, nil
		}
		if time.Now().After(deadline) {
			return 0, fmt.Errorf("the supervisor (neo serve) brought no daemon up within %s", serveWait)
		}
		select {
		case <-ctx.Done():
			return 0, ctx.Err()
		case <-time.After(pollEvery * 5):
		}
	}
}

func runServe(ctx context.Context, args []string, e cliEnv) int {
	if len(args) > 0 && args[0] == "install" {
		return runServeInstall(args[1:], e)
	}
	fs, socket := commandFlags("serve", e)
	positional, err := parseFlags(fs, args)
	if err != nil {
		return 2
	}
	if len(positional) > 0 {
		fmt.Fprint(e.Stderr, "usage: neo serve [install]\n")
		return 2
	}
	if e.Getenv("NEO_DAEMON_CMD") != "" {
		fmt.Fprint(e.Stderr, "neo: serve runs the daemon from the repo; unset NEO_DAEMON_CMD\n")
		return 2
	}
	root, err := daemonRoot(e.Getenv, e.Executable)
	if err != nil {
		fmt.Fprintf(e.Stderr, "neo: %v\n", err)
		return 1
	}
	dir := dataDir(e.Getenv)
	if err := os.MkdirAll(dir, 0o700); err != nil {
		fmt.Fprintf(e.Stderr, "neo: %v\n", err)
		return 1
	}
	if supervised(dir) {
		fmt.Fprintf(e.Stderr, "neo: another neo serve runs for %s\n", dir)
		return 1
	}
	logf, err := os.OpenFile(filepath.Join(dir, "daemon.log"), os.O_WRONLY|os.O_CREATE|os.O_APPEND, 0o600)
	if err != nil {
		fmt.Fprintf(e.Stderr, "neo: %v\n", err)
		return 1
	}
	defer logf.Close()
	if err := os.WriteFile(pidFile(dir), []byte(strconv.Itoa(os.Getpid())+"\n"), 0o600); err != nil {
		fmt.Fprintf(e.Stderr, "neo: %v\n", err)
		return 1
	}
	defer os.Remove(pidFile(dir))

	ctx, cancel := signal.NotifyContext(ctx, syscall.SIGTERM, syscall.SIGINT)
	defer cancel()
	s := &supervisor{
		root:       root,
		dataDir:    dir,
		socket:     sdk.SocketPath(*socket, e.Getenv, e.UID),
		runtime:    namedRuntime(dir, "bun", e.LookPath),
		env:        e.environ(),
		log:        logf,
		ready:      serveReady,
		healthy:    serveHealthy,
		maxBackoff: 30 * time.Second,
	}
	s.build = s.bunBuild
	s.logf("info", "supervising the daemon from %s", root)
	if err := s.run(ctx); err != nil {
		fmt.Fprintf(e.Stderr, "neo: %v\n", err)
		return 1
	}
	return 0
}

// unitFile is the systemd user unit that runs neo serve. The login shell gives the daemon the
// environment a terminal would (PATH with bun, keys set in the shell's profile).
func unitFile(shell, neo string) string {
	return fmt.Sprintf(`[Unit]
Description=neo daemon (supervised: a failed restart falls back to the last good build)
After=network-online.target

[Service]
ExecStart=%s -l -c 'exec %s serve'
Restart=always
RestartSec=2
# The supervisor stops the daemon itself; whatever is left after that is killed.
KillMode=mixed
TimeoutStopSec=30

[Install]
WantedBy=default.target
`, shell, neo)
}

// loginShell is uid's shell in /etc/passwd ("" if not found). $SHELL may be another one: the
// shell a tool or a terminal runs, not the one whose profile the user keeps their setup in.
func loginShell(uid int) string {
	data, err := os.ReadFile("/etc/passwd")
	if err != nil {
		return ""
	}
	for line := range strings.SplitSeq(string(data), "\n") {
		fields := strings.Split(line, ":")
		if len(fields) == 7 && fields[2] == strconv.Itoa(uid) {
			return fields[6]
		}
	}
	return ""
}

func runServeInstall(args []string, e cliEnv) int {
	if len(args) > 0 {
		fmt.Fprint(e.Stderr, "usage: neo serve install\n")
		return 2
	}
	exe, err := os.Executable()
	if e.Executable != nil {
		exe, err = e.Executable()
	}
	if err == nil {
		exe, err = filepath.EvalSymlinks(exe)
	}
	if err != nil {
		fmt.Fprintf(e.Stderr, "neo: cannot locate neo: %v\n", err)
		return 1
	}
	shell := loginShell(e.UID)
	if shell == "" {
		shell = e.Getenv("SHELL")
	}
	if shell == "" {
		shell = "/bin/sh"
	}
	config := e.Getenv("XDG_CONFIG_HOME")
	if config == "" {
		config = filepath.Join(e.Getenv("HOME"), ".config")
	}
	unit := filepath.Join(config, "systemd", "user", "neo.service")
	if err := os.MkdirAll(filepath.Dir(unit), 0o755); err != nil {
		fmt.Fprintf(e.Stderr, "neo: %v\n", err)
		return 1
	}
	if err := os.WriteFile(unit, []byte(unitFile(shell, exe)), 0o644); err != nil {
		fmt.Fprintf(e.Stderr, "neo: %v\n", err)
		return 1
	}
	for _, args := range [][]string{{"--user", "daemon-reload"}, {"--user", "enable", "--now", "neo.service"}} {
		if out, err := osexec.Command("systemctl", args...).CombinedOutput(); err != nil {
			fmt.Fprintf(e.Stderr, "neo: systemctl %s: %v\n%s", strings.Join(args, " "), err, out)
			return 1
		}
	}
	fmt.Fprintf(e.Stdout, "wrote %s and started it; a daemon already running stays until it stops, then neo serve takes over\n", unit)
	return 0
}
